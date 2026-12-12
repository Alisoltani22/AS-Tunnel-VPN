package com.mlmvpn.scanner.quick

import android.content.Context
import com.mlmvpn.scanner.openvpn.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

object ProtocolFallbackPolicy {
    const val CONNECT_STALL_SINGLE_MS = 14_000L
    const val CONNECT_STALL_MULTIHOP_MS = 18_000L
    const val RECONNECT_STALL_MS = 8_000L
    const val STABILITY_RESET_MS = 6_000L
    const val MAX_FALLBACK_ATTEMPTS = 2
    val NON_RECOVERABLE_ERRORS = setOf("AUTH_FAILED", "PFS_UNSUPPORTED", "CORE_UNAVAILABLE", "ACCOUNT_UNAVAILABLE")

    fun stallTimeoutMs(isMultiHop: Boolean): Long =
        if (isMultiHop) CONNECT_STALL_MULTIHOP_MS else CONNECT_STALL_SINGLE_MS

    fun nextProtocol(currentMode: String, triedModes: Set<String>): String? {
        val order = when (currentMode.lowercase()) {
            "udp" -> listOf("tcp", "auto")
            "tcp" -> listOf("auto", "udp")
            else -> listOf("tcp", "udp")
        }
        return order.firstOrNull { it !in triedModes }
    }

    fun shouldTriggerOnError(error: String?, autoFallbackEnabled: Boolean, userDisconnected: Boolean): Boolean {
        if (!autoFallbackEnabled || userDisconnected) return false
        if (error.isNullOrBlank()) return true
        return error !in NON_RECOVERABLE_ERRORS
    }

    fun isValidMultiHopPair(enabled: Boolean, entryId: String?, exitId: String?): Boolean {
        return enabled && !entryId.isNullOrBlank() && !exitId.isNullOrBlank() && entryId != exitId
    }
}

/**
 * Smart connect for TunnelBear & OpenVPN servers, Multi-Hop orchestration, and Auto-Protocol Fallback.
 */
object SmartConnector {
    const val TUNNELBEAR = 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val busy = MutableStateFlow(false)
    val isFallbackSwitching = MutableStateFlow(false)
    /** Servers being pinged right now by smart connect (the page shows "…" on them). */
    val testing = MutableStateFlow<Set<String>>(emptySet())
    val message = MutableStateFlow<String?>(null)
    val manualDisconnectRequested = MutableStateFlow(false)
    val fallbackTransportMode = MutableStateFlow<String?>(null)

    @Volatile private var appContext: Context? = null
    @Volatile private var activeWorkspaceId: String? = null
    private var watchdogJob: Job? = null
    private var startJob: Job? = null
    private var stallJob: Job? = null
    private var reconnectJob: Job? = null
    private var stabilityResetJob: Job? = null
    private var connectedCacheWatchJob: Job? = null
    @Volatile private var lastConnectedCacheScanAtMs = 0L
    private val fallbackMutex = Mutex()
    @Volatile private var fallbackAttempts = 0
    @Volatile private var wasEngagedInSession = false
    private val triedProtocols = mutableSetOf<String>()
    private val failedProfileIdsInAttempt = mutableSetOf<String>()

    fun setActiveWorkspace(workspaceId: String?) {
        activeWorkspaceId = workspaceId?.takeIf { it.isNotBlank() }
    }

    fun effectiveTransportMode(wsId: String?): String {
        return fallbackTransportMode.value ?: if (wsId != null) CustomVpnStore.getById(wsId)?.transportMode ?: "auto" else VpnPrefs.transportMode.value
    }

    private fun setEffectiveTransportMode(c: Context, wsId: String?, mode: String) {
        fallbackTransportMode.value = mode
    }

    private fun isAutoFallbackEnabled(wsId: String?): Boolean =
        if (wsId != null) CustomVpnStore.getById(wsId)?.autoProtocolFallback == true
        else VpnPrefs.autoProtocolFallback.value

    private fun isMultiHopEnabledFor(wsId: String?): Boolean =
        wsId.isNullOrBlank() && VpnPrefs.hasValidMultiHopPair()

    private data class WatchSnapshot(
        val conn: OpenVpnConnection,
        val isBusy: Boolean,
        val scanning: Boolean,
        val switching: Boolean
    )

    fun ensureWatchdog(c: Context) {
        appContext = c.applicationContext
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            combine(
                OpenVpnRuntime.connection,
                busy,
                isScanning,
                isFallbackSwitching
            ) { conn, isBusy, scanning, switching ->
                WatchSnapshot(conn, isBusy, scanning, switching)
            }.collect { (conn, isBusy, scanning, switching) ->
                val ctx = appContext ?: return@collect
                VpnTileService.refresh(ctx)
                val wsId = conn.workspaceId?.takeIf { it.isNotBlank() } ?: activeWorkspaceId
                if (conn.workspaceId != null || conn.active) {
                    activeWorkspaceId = conn.workspaceId
                }
                when (conn.phase) {
                    ConnectionPhase.CONNECTED -> {
                        wasEngagedInSession = true
                        isFallbackSwitching.value = false
                        stallJob?.cancel()
                        reconnectJob?.cancel()
                        if (stabilityResetJob?.isActive != true) {
                            stabilityResetJob = scope.launch {
                                delay(ProtocolFallbackPolicy.STABILITY_RESET_MS)
                                if (OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTED) {
                                    fallbackAttempts = 0
                                    triedProtocols.clear()
                                    triedProtocols += effectiveTransportMode(wsId)
                                    failedProfileIdsInAttempt.clear()
                                }
                            }
                        }
                        startConnectedCacheRefreshLoop(ctx, wsId)
                    }
                    ConnectionPhase.CONNECTING -> {
                        wasEngagedInSession = true
                        connectedCacheWatchJob?.cancel()
                        reconnectJob?.cancel()
                        stabilityResetJob?.cancel()
                        val preflightInProgress = isBusy || scanning || switching || conn.profileId == null
                        if (!manualDisconnectRequested.value && !preflightInProgress) {
                            val modeNow = effectiveTransportMode(wsId)
                            val canFallback = isAutoFallbackEnabled(wsId) &&
                                fallbackAttempts < ProtocolFallbackPolicy.MAX_FALLBACK_ATTEMPTS &&
                                ProtocolFallbackPolicy.nextProtocol(modeNow, triedProtocols) != null
                            val stallMs = if (canFallback) {
                                ProtocolFallbackPolicy.stallTimeoutMs(isMultiHopEnabledFor(wsId))
                            } else {
                                if (isMultiHopEnabledFor(wsId)) 28_000L else 26_000L
                            }
                            if (stallJob?.isActive != true) {
                                stallJob = scope.launch {
                                    delay(stallMs)
                                    val cur = OpenVpnRuntime.connection.value
                                    if (cur.phase == ConnectionPhase.CONNECTING &&
                                        cur.profileId != null &&
                                        !busy.value &&
                                        !isScanning.value &&
                                        !isFallbackSwitching.value &&
                                        !manualDisconnectRequested.value
                                    ) {
                                        if (canFallback) {
                                            triggerProtocolFallback(ctx, "HANDSHAKE_STALL", wsId)
                                        } else {
                                            message.value = "CONNECTION_TIMEOUT"
                                            OpenVpnRuntime.release(ctx)
                                        }
                                    }
                                }
                            }
                        } else {
                            stallJob?.cancel()
                        }
                    }
                    ConnectionPhase.RECONNECTING -> {
                        wasEngagedInSession = true
                        connectedCacheWatchJob?.cancel()
                        stallJob?.cancel()
                        stabilityResetJob?.cancel()
                        if (isAutoFallbackEnabled(wsId) && !manualDisconnectRequested.value && !switching) {
                            if (reconnectJob?.isActive != true) {
                                reconnectJob = scope.launch {
                                    delay(ProtocolFallbackPolicy.RECONNECT_STALL_MS)
                                    val cur = OpenVpnRuntime.connection.value
                                    if (cur.phase == ConnectionPhase.RECONNECTING &&
                                        isAutoFallbackEnabled(wsId) &&
                                        !manualDisconnectRequested.value
                                    ) {
                                        triggerProtocolFallback(ctx, "RECONNECT_TIMEOUT", wsId)
                                    }
                                }
                            }
                        } else {
                            reconnectJob?.cancel()
                        }
                    }
                    ConnectionPhase.ERROR -> {
                        connectedCacheWatchJob?.cancel()
                        stallJob?.cancel()
                        reconnectJob?.cancel()
                        stabilityResetJob?.cancel()
                        val hadSession = wasEngagedInSession
                        wasEngagedInSession = false
                        val modeNow = effectiveTransportMode(wsId)
                        val canMoreFallback = fallbackAttempts < ProtocolFallbackPolicy.MAX_FALLBACK_ATTEMPTS &&
                            ProtocolFallbackPolicy.nextProtocol(modeNow, triedProtocols) != null
                        if (hadSession &&
                            !switching &&
                            !fallbackMutex.isLocked &&
                            canMoreFallback &&
                            ProtocolFallbackPolicy.shouldTriggerOnError(
                                conn.error,
                                isAutoFallbackEnabled(wsId),
                                manualDisconnectRequested.value
                            )
                        ) {
                            scope.launch {
                                triggerProtocolFallback(ctx, conn.error ?: "CONNECTION_ERROR", wsId)
                            }
                        }
                    }
                    ConnectionPhase.DISCONNECTED -> {
                        connectedCacheWatchJob?.cancel()
                        stallJob?.cancel()
                        reconnectJob?.cancel()
                        stabilityResetJob?.cancel()
                        val hadSession = wasEngagedInSession
                        wasEngagedInSession = false
                        val modeNow = effectiveTransportMode(wsId)
                        val canMoreFallback = fallbackAttempts < ProtocolFallbackPolicy.MAX_FALLBACK_ATTEMPTS &&
                            ProtocolFallbackPolicy.nextProtocol(modeNow, triedProtocols) != null
                        if (hadSession &&
                            !switching &&
                            !fallbackMutex.isLocked &&
                            canMoreFallback &&
                            !manualDisconnectRequested.value &&
                            !OpenVpnRuntime.blocking.value &&
                            isAutoFallbackEnabled(wsId)
                        ) {
                            scope.launch {
                                triggerProtocolFallback(ctx, "UNEXPECTED_DROP", wsId)
                            }
                        }
                    }
                    ConnectionPhase.DISCONNECTING -> {
                        connectedCacheWatchJob?.cancel()
                        stallJob?.cancel()
                        reconnectJob?.cancel()
                        stabilityResetJob?.cancel()
                    }
                }
            }
        }
    }

    private suspend fun triggerProtocolFallback(c: Context, reason: String, wsId: String?) {
        if (!isAutoFallbackEnabled(wsId) || manualDisconnectRequested.value) return
        if (fallbackAttempts >= ProtocolFallbackPolicy.MAX_FALLBACK_ATTEMPTS) return
        if (!fallbackMutex.tryLock()) return
        var dispatched = false
        try {
            if (!isAutoFallbackEnabled(wsId) || manualDisconnectRequested.value) return
            if (fallbackAttempts >= ProtocolFallbackPolicy.MAX_FALLBACK_ATTEMPTS) return
            val currentMode = effectiveTransportMode(wsId)
            triedProtocols += currentMode
            val nextMode = ProtocolFallbackPolicy.nextProtocol(currentMode, triedProtocols) ?: return
            fallbackAttempts++
            wasEngagedInSession = false
            isFallbackSwitching.value = true
            OpenVpnRuntime.connection.value.profileId?.let { failedProfileIdsInAttempt += it }

            val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(c) == "fa"
            message.value = if (isFa) {
                "🔄 اختلال در ${currentMode.uppercase()} • در حال تست و سوئیچ به ${nextMode.uppercase()}..."
            } else {
                "🔄 ${currentMode.uppercase()} stalled • Probing ${nextMode.uppercase()} nodes..."
            }

            OpenVpnRuntime.markConnectInitiated()
            OpenVpnRuntime.mutable.value = OpenVpnConnection(phase = ConnectionPhase.CONNECTING, workspaceId = wsId)

            setEffectiveTransportMode(c, wsId, nextMode)

            val repo = OpenVpnRepository.get(c)
            val candidates = openVpnCandidates(repo.data.value, wsId)
            if (candidates.isEmpty()) return

            val prioritized = candidates
                .filter { it.id !in failedProfileIdsInAttempt }
                .sortedWith(compareByDescending<Profile> { it.favorite }.thenBy { it.probe?.millis ?: Long.MAX_VALUE })
                .ifEmpty { candidates }
                .take(12)

            var target: Profile? = withTimeoutOrNull(4_500L) {
                scanAllServersAndReturnBest(c, prioritized, failedProfileIdsInAttempt, wsId)
            }

            if (target == null) {
                target = candidates
                    .filter { it.id !in failedProfileIdsInAttempt && (it.probe?.millis ?: -1L) > 0L }
                    .sortedWith(compareBy({ if (it.favorite) 0 else 1 }, { it.probe!!.millis!! }, { it.name })).firstOrNull()
                    ?: prioritized.firstOrNull()
                    ?: candidates.firstOrNull()
            }
            if (target == null || manualDisconnectRequested.value) return

            val acc = accountFor(repo.data.value, target) ?: return
            val place = OpenVpnPlaces.of(target, isFa)
            val entryId = if (wsId == null && VpnPrefs.multiHopEnabled.value && VpnPrefs.multiHopMode.value == "smart") {
                val smartPair = MultiHopPolicy.resolveSmartPair(openVpnCandidates(repo.data.value, null))
                if (smartPair != null && !smartPair.singleServerFallback && smartPair.entry.id != target.id) {
                    VpnPrefs.setMultiHopEntryId(c, smartPair.entry.id)
                    VpnPrefs.setMultiHopExitId(c, target.id)
                    smartPair.entry.id
                } else null
            } else if (wsId == null && VpnPrefs.hasValidMultiHopPair() && VpnPrefs.multiHopEntryId.value != target.id) {
                VpnPrefs.multiHopEntryId.value
            } else null

            ConnectionHistoryStore.logProtocolSwitch(
                c,
                currentMode.uppercase(),
                nextMode.uppercase(),
                place.name,
                place.flag,
                reason,
                wsId
            )

            val notice = if (isFa) {
                "🔄 پروتکل به دلیل اختلال از ${currentMode.uppercase()} به ${nextMode.uppercase()} تغییر یافت (${place.flag} ${place.name})"
            } else {
                "🔄 Auto-switched protocol ${currentMode.uppercase()} → ${nextMode.uppercase()} (${place.flag} ${place.name})"
            }
            message.value = notice
            withContext(Dispatchers.Main) {
                runCatching { android.widget.Toast.makeText(c, notice, android.widget.Toast.LENGTH_LONG).show() }
            }
            scope.launch {
                delay(7_000L)
                if (message.value == notice) message.value = null
            }

            if (!manualDisconnectRequested.value) {
                dispatched = true
                connectOpenVpnSuspend(c, target.id, acc, entryId, wsId)
            }
        } finally {
            isFallbackSwitching.value = false
            if (!dispatched && OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTING && OpenVpnRuntime.connection.value.profileId == null) {
                OpenVpnRuntime.mutable.value = if (manualDisconnectRequested.value) {
                    OpenVpnConnection()
                } else {
                    OpenVpnConnection(phase = ConnectionPhase.ERROR, error = reason, workspaceId = wsId)
                }
            }
            fallbackMutex.unlock()
        }
    }

    fun resetFallbackAttemptCycle() {
        fallbackAttempts = 0
        triedProtocols.clear()
        val currentEffective = effectiveTransportMode(activeWorkspaceId)
        triedProtocols += currentEffective
        fallbackTransportMode.value = null
        failedProfileIdsInAttempt.clear()
    }

    fun invalidatePingCache(c: Context? = null, workspaceId: String? = null) {
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        if (cleanWs != null && c != null) {
            CustomVpnStore.clearPingCache(c, cleanWs)
        } else if (c != null) {
            VpnPrefs.clearPingCache(c)
        } else {
            VpnPrefs.lastPingScanTimeMs.value = 0L
            VpnPrefs.lastPingNetworkKey.value = ""
        }
    }

    fun isPingCacheValid(c: Context, list: List<Profile>, workspaceId: String? = null): Boolean {
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        val (lastTime, savedNet, cacheMinutes) = if (cleanWs != null) {
            CustomVpnStore.load(c)
            val wsApp = CustomVpnStore.getById(cleanWs) ?: return false
            Triple(wsApp.lastPingScanTimeMs, wsApp.lastPingNetworkKey, wsApp.pingCacheMinutes)
        } else {
            VpnPrefs.load(c)
            Triple(VpnPrefs.lastPingScanTimeMs.value, VpnPrefs.lastPingNetworkKey.value, VpnPrefs.getPingCacheMinutes(c))
        }
        if (lastTime <= 0L) return false
        val curNet = NetworkWatch.currentNetworkKey()
        if (savedNet.isNotEmpty() && !curNet.isNullOrEmpty() && savedNet != curNet) return false
        val now = System.currentTimeMillis()
        val ttl = cacheMinutes * 60_000L
        if (now < lastTime || (now - lastTime) >= ttl) return false
        val validCount = list.count { (it.probe?.millis ?: -1L) > 0L }
        return validCount > 0
    }

    // ---------------- which OpenVPN servers can connect ----------------
    fun tbAccount(d: OpenVpnData, now: Long = System.currentTimeMillis()): Account? {
        val tb = WorkspaceIsolationPolicy.filterAccounts(d.accounts, null).filter { it.kind == AccountKind.TUNNELBEAR }
        val act = tb.firstOrNull { it.id == d.activeAccount } ?: tb.firstOrNull()
        return if (act != null && (act.usable(now) || !d.autoSwitch)) act else AccountPolicy.best(tb, now) ?: act
    }

    fun customAccount(d: OpenVpnData, p: Profile): String? {
        if (p.selfContained) return OpenVpnRuntime.SELF
        val wsId = p.workspaceId?.takeIf { it.isNotBlank() }
        val now = System.currentTimeMillis()
        if (wsId != null) {
            val wsAccounts = WorkspaceIsolationPolicy.filterAccounts(d.accounts, wsId)
            p.accountId?.let { id ->
                wsAccounts.firstOrNull { it.id == id && it.usable(now) }?.let { return it.id }
            }
            val wsApp = CustomVpnStore.getById(wsId)
            val act = wsAccounts.firstOrNull { it.id == wsApp?.activeAccountId } ?: wsAccounts.firstOrNull()
            return if (act != null && (act.usable(now) || wsApp?.autoSwitch != true)) act.id
            else AccountPolicy.best(wsAccounts, now)?.id ?: act?.id
        }
        p.accountId?.let { id ->
            if (d.accounts.any { it.id == id && it.workspaceId.isNullOrBlank() }) return id
        }
        return d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() && it.kind == AccountKind.CUSTOM }?.id
            ?: tbAccount(d)?.id
    }

    /** The account id to connect [p] with; null when it cannot connect. */
    fun accountFor(d: OpenVpnData, p: Profile): String? =
        if (p.workspaceId.isNullOrBlank() && ProfileRuntime.isTunnelBear(p)) tbAccount(d)?.id else customAccount(d, p)

    fun openVpnCandidates(d: OpenVpnData, workspaceId: String? = null): List<Profile> {
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        val mode = effectiveTransportMode(cleanWs)
        return WorkspaceIsolationPolicy.filterProfiles(d.profiles, cleanWs).filter { p ->
            accountFor(d, p) != null
        }.filter { p ->
            val hasUdp = p.config.contains("proto udp", ignoreCase = true)
            val hasTcp = p.config.contains("proto tcp", ignoreCase = true) || p.config.contains("tcp-client", ignoreCase = true)
            val isTb = cleanWs == null && ProfileRuntime.isTunnelBear(p)
            when (mode) {
                "udp" -> hasUdp || (!isTb && !hasTcp)
                "tcp" -> hasTcp || !isTb
                else -> true
            }
        }
    }

    val anyActive: Boolean get() = OpenVpnRuntime.connection.value.active || OpenVpnRuntime.blocking.value

    fun cancelOngoing(c: Context) {
        val app = c.applicationContext
        manualDisconnectRequested.value = true
        startJob?.cancel()
        startJob = null
        stallJob?.cancel()
        stallJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        stabilityResetJob?.cancel()
        stabilityResetJob = null
        connectedCacheWatchJob?.cancel()
        connectedCacheWatchJob = null
        busy.value = false
        isScanning.value = false
        isFallbackSwitching.value = false
        testing.value = emptySet()
        fallbackTransportMode.value = null
        wasEngagedInSession = false
        VpnTileService.refresh(app)
    }

    suspend fun stopForEngineSwitch(c: Context) {
        val app = c.applicationContext
        cancelOngoing(app)
        OpenVpnRuntime.release(app)
        VpnTileService.refresh(app)
    }

    fun disconnectAll(c: Context) {
        val app = c.applicationContext
        cancelOngoing(app)
        scope.launch {
            OpenVpnRuntime.release(app)
            com.mlmvpn.scanner.mozilla.MozillaManager.stopIfRunning(app)
            com.mlmvpn.scanner.urnetwork.UrnetworkManager.stopIfRunning(app)
            com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(app)
            VpnTileService.refresh(app)
            MozillaTileService.refresh(app)
            UrnetworkTileService.refresh(app)
            WindscribeTileService.refresh(app)
        }
    }

    /** Connects one OpenVPN server, closing DNS-only first. */
    fun connectOpenVpn(
        c: Context,
        profileId: String,
        account: String,
        entryProfileId: String? = null,
        workspaceId: String? = null
    ) {
        val app = c.applicationContext
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
            ?: OpenVpnRepository.get(app).data.value.profiles.firstOrNull { it.id == profileId }?.workspaceId
        setActiveWorkspace(cleanWs)
        manualDisconnectRequested.value = false
        ensureWatchdog(app)
        resetFallbackAttemptCycle()
        startJob?.cancel()
        startJob = scope.launch {
            connectOpenVpnSuspend(app, profileId, account, entryProfileId, cleanWs)
        }
    }

    private suspend fun connectOpenVpnSuspend(
        c: Context,
        profileId: String,
        account: String,
        entryProfileId: String? = null,
        workspaceId: String? = null
    ) {
        if (manualDisconnectRequested.value || !currentCoroutineContext().isActive) return
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
            ?: OpenVpnRepository.get(c).data.value.profiles.firstOrNull { it.id == profileId }?.workspaceId
        setActiveWorkspace(cleanWs)
        ensureWatchdog(c)
        stallJob?.cancel()
        stallJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        val effectiveEntry = if (cleanWs == null) {
            entryProfileId?.takeIf { it.isNotBlank() && it != profileId }
                ?: if (VpnPrefs.hasValidMultiHopPair() && VpnPrefs.multiHopExitId.value == profileId) VpnPrefs.multiHopEntryId.value else null
        } else null
        VpnPrefs.setLastVpnEngine(c, if (cleanWs != null) "custom" else "openvpn")
        VpnPrefs.setLastCustomWorkspaceId(c, cleanWs)
        OpenVpnRuntime.markConnectInitiated()
        OpenVpnRuntime.mutable.value = OpenVpnConnection(
            phase = ConnectionPhase.CONNECTING,
            profileId = profileId,
            accountId = account,
            multiHopEntryId = effectiveEntry,
            multiHopExitId = if (effectiveEntry != null) profileId else null,
            workspaceId = cleanWs
        )
        VpnTileService.refresh(c)
        DnsVpnService.stop(c)
        com.mlmvpn.scanner.mozilla.MozillaManager.stopIfRunning(c)
        com.mlmvpn.scanner.urnetwork.UrnetworkManager.stopIfRunning(c)
        com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(c)
        withContext(Dispatchers.IO) {
            runCatching { OpenVpnRepository.get(c).selectProfile(profileId) }
            if (VpnPrefs.autoTune.value) {
                try {
                    withTimeoutOrNull(1500L) { com.mlmvpn.scanner.openvpn.DualStackMtuEngine.scanMTU(c) }
                } catch (_: Exception) {}
            }
        }
        if (manualDisconnectRequested.value || !currentCoroutineContext().isActive) {
            if (OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTING) {
                OpenVpnRuntime.mutable.value = OpenVpnConnection()
            }
            return
        }
        OpenVpnRuntime.connect(c, profileId, account, effectiveEntry, cleanWs)
    }

    fun start(context: Context, workspaceId: String? = null, onDone: (Boolean) -> Unit = {}) {
        val c = context.applicationContext
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        val cur = OpenVpnRuntime.connection.value
        val activeInSameWs = cur.active && (cur.workspaceId?.takeIf { it.isNotBlank() } == cleanWs)
        if (busy.value || (activeInSameWs && !OpenVpnRuntime.blocking.value)) return
        setActiveWorkspace(cleanWs)
        ensureWatchdog(c)
        manualDisconnectRequested.value = false
        resetFallbackAttemptCycle()
        busy.value = true
        VpnTileService.refresh(c)
        startJob?.cancel()
        startJob = scope.launch {
            var ok = false
            try {
                DnsVpnService.stop(c)
                com.mlmvpn.scanner.mozilla.MozillaManager.stopIfRunning(c)
                com.mlmvpn.scanner.urnetwork.UrnetworkManager.stopIfRunning(c)
                com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(c)
                VpnPrefs.setLastVpnEngine(c, if (cleanWs != null) "custom" else "openvpn")
                VpnPrefs.setLastCustomWorkspaceId(c, cleanWs)
                if (anyActive) {
                    OpenVpnRuntime.release(c)
                }
                if (manualDisconnectRequested.value || !isActive) return@launch
                OpenVpnRuntime.markConnectInitiated()
                OpenVpnRuntime.mutable.value = OpenVpnConnection(phase = ConnectionPhase.CONNECTING, workspaceId = cleanWs)
                withContext(Dispatchers.IO) {
                    if (VpnPrefs.autoTune.value) {
                        try {
                            withTimeoutOrNull(1500L) { com.mlmvpn.scanner.openvpn.DualStackMtuEngine.scanMTU(c) }
                        } catch (_: Exception) {}
                    }
                }
                if (manualDisconnectRequested.value || !isActive) {
                    if (OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTING) {
                        OpenVpnRuntime.mutable.value = OpenVpnConnection()
                    }
                    return@launch
                }
                ok = smartOpenVpn(c, cleanWs)
                if (!ok && OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTING) {
                    OpenVpnRuntime.mutable.value = OpenVpnConnection(ConnectionPhase.DISCONNECTED)
                }
            } catch (e: CancellationException) {
                if (manualDisconnectRequested.value && OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTING) {
                    OpenVpnRuntime.mutable.value = OpenVpnConnection()
                }
                throw e
            }
            catch (_: Exception) {
                message.value = "TEST_FAILED"
                OpenVpnRuntime.mutable.value = OpenVpnConnection(ConnectionPhase.DISCONNECTED)
            }
            finally {
                busy.value = false
                testing.value = emptySet()
                isScanning.value = false
                VpnTileService.refresh(c)
                onDone(ok)
            }
        }
    }

    val isScanning = MutableStateFlow(false)

    private fun startConnectedCacheRefreshLoop(c: Context, wsId: String?) {
        if (connectedCacheWatchJob?.isActive == true) return
        val app = c.applicationContext
        connectedCacheWatchJob = scope.launch {
            while (isActive && OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTED) {
                delay(30_000L)
                if (OpenVpnRuntime.connection.value.phase != ConnectionPhase.CONNECTED) break
                val now = System.currentTimeMillis()
                if (now - lastConnectedCacheScanAtMs < 45_000L) continue
                if (isScanning.value || busy.value || isFallbackSwitching.value) continue
                val repo = OpenVpnRepository.get(app)
                val list = openVpnCandidates(repo.data.value, wsId)
                if (list.isNotEmpty() && !isPingCacheValid(app, list, wsId)) {
                    lastConnectedCacheScanAtMs = now
                    silentAutoScan(app, wsId)
                }
            }
        }
    }

    fun silentAutoScan(c: Context, workspaceId: String? = null) {
        if (isScanning.value || busy.value) return
        val repo = OpenVpnRepository.get(c)
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        val list = openVpnCandidates(repo.data.value, cleanWs)
        if (list.isEmpty()) return
        scope.launch {
            isScanning.value = true
            try {
                scanAllServersAndReturnBest(c, list, emptySet(), cleanWs)
            } finally {
                isScanning.value = false
            }
        }
    }

    fun triggerSingleFailover(c: Context, excludeIds: Set<String> = emptySet(), workspaceId: String? = null) {
        if (isScanning.value || busy.value) return
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        setActiveWorkspace(cleanWs)
        ensureWatchdog(c)
        manualDisconnectRequested.value = false
        val repo = OpenVpnRepository.get(c)
        val list = openVpnCandidates(repo.data.value, cleanWs)

        val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(c) == "fa"
        if (list.isEmpty()) {
            val modeStr = effectiveTransportMode(cleanWs).uppercase()
            val msg = if (isFa) "هیچ سروری با پروتکل $modeStr یافت نشد!" else "No $modeStr servers found!"
            android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
            return
        }

        scope.launch {
            isScanning.value = true
            busy.value = true
            message.value = if (isFa) "در حال یافتن بهترین سرور پشتیبان..." else "Finding best fallback server..."

            try {
                if (isPingCacheValid(c, list, cleanWs)) {
                    val validPings = list.filter { it.probe?.millis != null && it.probe!!.millis!! > 0 && it.id !in excludeIds }
                        .sortedBy { it.probe!!.millis!! }

                    if (validPings.isNotEmpty()) {
                        val fallback = validPings.first()
                        val acc = accountFor(repo.data.value, fallback)
                        if (acc != null) {
                            repo.selectProfile(fallback.id)
                            connectOpenVpnSuspend(c, fallback.id, acc, workspaceId = cleanWs)
                            return@launch
                        }
                    }
                }

                val fallback = scanAllServersAndReturnBest(c, list, excludeIds, cleanWs)

                if (fallback != null) {
                    val acc = accountFor(repo.data.value, fallback)
                    if (acc != null) {
                        repo.selectProfile(fallback.id)
                        connectOpenVpnSuspend(c, fallback.id, acc, workspaceId = cleanWs)
                    }
                } else {
                    OpenVpnRuntime.mutable.value = OpenVpnConnection(ConnectionPhase.DISCONNECTED)
                }
            } finally {
                isScanning.value = false
                busy.value = false
                testing.value = emptySet()
                message.value = null
            }
        }
    }

    private suspend fun smartOpenVpn(c: Context, workspaceId: String? = null): Boolean {
        val repo = OpenVpnRepository.get(c)
        val data = repo.data.value
        val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(c) == "fa"
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }

        if (cleanWs == null && VpnPrefs.multiHopEnabled.value) {
            if (VpnPrefs.multiHopMode.value == "smart") {
                val list = openVpnCandidates(data, null)
                if (list.isEmpty()) {
                    val modeStr = effectiveTransportMode(null).uppercase()
                    val msg = if (isFa) "هیچ سروری با پروتکل $modeStr یافت نشد!" else "No $modeStr servers found!"
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                    message.value = "NO_SERVER"
                    return false
                }
                if (!isPingCacheValid(c, list, null)) {
                    if (!busy.value || manualDisconnectRequested.value) return false
                    scanAllServersAndReturnBest(c, list, emptySet(), null)
                }
                if (manualDisconnectRequested.value || !currentCoroutineContext().isActive) return false
                val freshCandidates = openVpnCandidates(repo.data.value, null)
                val pair = MultiHopPolicy.resolveSmartPair(freshCandidates)
                if (pair == null) {
                    message.value = "NO_RESULT"
                    return false
                }
                VpnPrefs.setMultiHopEntryId(c, pair.entry.id)
                VpnPrefs.setMultiHopExitId(c, pair.exit.id)
                val acc = accountFor(repo.data.value, pair.exit)
                if (acc == null) {
                    val msg = if (isFa) "اکانت معتبر برای اتصال یافت نشد" else "No valid account available"
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                    message.value = "ACCOUNT_UNAVAILABLE"
                    return false
                }
                repo.selectProfile(pair.exit.id)
                val entryArg = if (pair.singleServerFallback || pair.entry.id == pair.exit.id) null else pair.entry.id
                connectOpenVpnSuspend(c, pair.exit.id, acc, entryArg, null)
                return true
            } else {
                val entryId = VpnPrefs.multiHopEntryId.value
                val exitId = VpnPrefs.multiHopExitId.value
                if (!ProtocolFallbackPolicy.isValidMultiHopPair(true, entryId, exitId)) {
                    val msg = if (isFa) "لطفاً سرور ورودی و خروجی متفاوت را در مسیردهی چندگانه انتخاب کنید" else "Please select distinct Entry & Exit servers in Multi-Hop settings"
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                    message.value = msg
                    return false
                }
                val entryP = data.profiles.firstOrNull { it.id == entryId && it.workspaceId.isNullOrBlank() }
                val exitP = data.profiles.firstOrNull { it.id == exitId && it.workspaceId.isNullOrBlank() }
                val acc = exitP?.let { accountFor(data, it) }
                if (entryP == null || exitP == null || acc == null) {
                    val msg = if (isFa) "سرورها یا اکانت مسیردهی چندگانه معتبر نیستند" else "Multi-Hop servers or account unavailable"
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                    message.value = msg
                    return false
                }
                connectOpenVpnSuspend(c, exitP.id, acc, entryP.id, null)
                return true
            }
        }

        val list = openVpnCandidates(data, cleanWs)
        if (list.isEmpty()) {
            val modeStr = effectiveTransportMode(cleanWs).uppercase()
            val msg = if (isFa) "هیچ سروری با پروتکل $modeStr یافت نشد!" else "No $modeStr servers found!"
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
            }
            message.value = "NO_SERVER"
            return false
        }

        val cacheValid = isPingCacheValid(c, list, cleanWs)
        if (cacheValid) {
            val best = list.filter { (it.probe?.millis ?: -1L) > 0L }
                .minByOrNull { it.probe!!.millis!! }
            if (best != null) {
                val acc = accountFor(repo.data.value, best)
                if (acc != null) {
                    repo.selectProfile(best.id)
                    connectOpenVpnSuspend(c, best.id, acc, workspaceId = cleanWs)
                    return true
                }
            }
        }

        if (!busy.value || manualDisconnectRequested.value) return false

        val freshBest = scanAllServersAndReturnBest(c, list, emptySet(), cleanWs)
        if (manualDisconnectRequested.value || !currentCoroutineContext().isActive) return false

        if (freshBest == null) { message.value = "NO_RESULT"; return false }

        val acc = accountFor(repo.data.value, freshBest) ?: return false
        repo.selectProfile(freshBest.id)
        connectOpenVpnSuspend(c, freshBest.id, acc, workspaceId = cleanWs)
        return true
    }

    private suspend fun scanAllServersAndReturnBest(
        c: Context,
        list: List<Profile>,
        excludeIds: Set<String>,
        workspaceId: String? = null
    ): Profile? {
        val repo = OpenVpnRepository.get(c)
        val gate = Semaphore(PARALLEL)
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        testing.value = list.map { it.id }.toSet()
        isScanning.value = true

        coroutineScope {
            list.map { p ->
                launch(Dispatchers.IO) {
                    gate.withPermit {
                        runCatching {
                            val r = OpenVpnLatency.measure(p)
                            repo.updateProfile(p.id) { it.withProbe(r) }
                        }
                        testing.value = testing.value - p.id
                    }
                }
            }.joinAll()
        }

        testing.value = emptySet()
        isScanning.value = false
        val netKey = NetworkWatch.currentNetworkKey()
        if (cleanWs != null) {
            CustomVpnStore.setPingScanResult(c, cleanWs, System.currentTimeMillis(), netKey)
        } else {
            VpnPrefs.setLastPingScanTimeMs(c, System.currentTimeMillis(), netKey)
        }

        if (DnsStore.config.value.mode == DnsMode.SMART) {
            runCatching { DnsBench.pick(DnsBench.measureAll())?.let { DnsStore.setSmart(it) } }
        }

        val freshList = openVpnCandidates(repo.data.value, cleanWs)
        if (cleanWs == null && VpnPrefs.multiHopEnabled.value && VpnPrefs.multiHopMode.value == "smart") {
            MultiHopPolicy.resolveSmartPair(freshList)?.let { pair ->
                VpnPrefs.setMultiHopEntryId(c, pair.entry.id)
                VpnPrefs.setMultiHopExitId(c, pair.exit.id)
            }
        }
        return freshList.filter { (it.probe?.millis ?: -1L) > 0L && it.id !in excludeIds }
            .sortedWith(compareBy({ if (it.favorite) 0 else 1 }, { it.probe!!.millis!! }, { it.name })).firstOrNull()
    }

    private const val FRESH_MS = 90_000L
    const val PARALLEL = 128
}
