package com.mlmvpn.scanner.mozilla

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.mlmvpn.scanner.openvpn.DnsStore
import com.mlmvpn.scanner.openvpn.DnsVpnService
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.MozillaTileService
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.quick.VpnTileService
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mobile.Mobile

@OptIn(FlowPreview::class)
object MozillaManager {
    private const val PING_WAVE_1_SIZE = 12
    private const val PING_WAVE_NEXT_SIZE = 14
    private const val CONNECT_FAILOVER_TIMEOUT_MS = 28_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val coreReady = MutableStateFlow(false)
    val coreError = MutableStateFlow<String?>(null)
    val serviceRunning = MutableStateFlow(false)
    val vpnPhase = MutableStateFlow(MozillaVpnPhase.DISCONNECTED)
    val status = MutableStateFlow(MozillaStatus())
    val locations = MutableStateFlow<List<MozillaLocation>>(emptyList())
    val pingedAt = MutableStateFlow("")
    val selectedCountry = MutableStateFlow("")
    val accounts = MutableStateFlow<List<MozillaAccount>>(emptyList())
    val switchThresholdPercent = MutableStateFlow(95.0)
    val busyAccounts = MutableStateFlow<Set<String>>(emptySet())
    val pingingLocations = MutableStateFlow(false)
    val pingSummary = MutableStateFlow<Pair<Int, Int>?>(null) // answered, total
    val pingProgress = MutableStateFlow<Pair<Int, Int>?>(null) // probed, total
    val livePingMs = MutableStateFlow<Long?>(null)
    val connectNotice = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    val sessionStartMs = MutableStateFlow(0L)
    val lastTestRunning = MutableStateFlow(false)

    @Volatile var manualDisconnectRequested: Boolean = false
    @Volatile private var appContext: Context? = null
    @Volatile private var activeService: MozillaVpnService? = null
    @Volatile private var retryingTunnel: Boolean = false
    @Volatile private var settingsObserverJob: Job? = null
    @Volatile private var pollJob: Job? = null
    @Volatile private var pingScanJob: Job? = null
    @Volatile private var livePingJob: Job? = null
    @Volatile private var connectFlowJob: Job? = null
    @Volatile private var initialLoadDone: Boolean = false
    @Volatile private var lastSpeedTestAtMs: Long = 0L
    @Volatile private var lastBgCacheRefreshAtMs: Long = 0L
    @Volatile private var activeTransportOverride: String? = null
    @Volatile private var activeHelloSplitOverride: String? = null
    @Volatile private var lastWorkingRelayCountry: String? = null

    fun isRetryingTunnel(): Boolean = retryingTunnel

    fun onServiceStarted(service: MozillaVpnService) {
        activeService = service
        serviceRunning.value = true
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        VpnPrefs.load(app)
        MozillaHistoryStore.load(app)
        MozillaDataUsageTracker.load(app)
        if (selectedCountry.value.isBlank() && VpnPrefs.mozillaSelectedCountry.value.isNotBlank()) {
            selectedCountry.value = VpnPrefs.mozillaSelectedCountry.value
        }
        observeTunnelBearSettings(app)
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                val ready = ensureCoreReady(app)
                if (ready) {
                    if (initialLoadDone) {
                        refreshStatusAndAccounts(app)
                        maybeRefreshConnectedPingCache(app)
                    }
                    delay(if (serviceRunning.value || vpnPhase.value == MozillaVpnPhase.CONNECTING) 1_000L else 3_000L)
                } else {
                    delay(1_500L)
                }
            }
        }
    }

    private fun maybeRefreshConnectedPingCache(app: Context) {
        if (!serviceRunning.value || vpnPhase.value != MozillaVpnPhase.CONNECTED) return
        if (pingingLocations.value || lastTestRunning.value) return
        val now = System.currentTimeMillis()
        if (now - lastBgCacheRefreshAtMs < 45_000L) return
        val locs = locations.value
        if (locs.isEmpty()) return
        VpnPrefs.load(app)
        val cacheValid = MozillaPingCache.isCacheValid(
            nowMs = now,
            lastScanTimeMs = VpnPrefs.mozillaLastPingScanTimeMs.value,
            cacheMinutes = VpnPrefs.mozillaPingCacheMinutes.value,
            currentNetworkKey = NetworkWatch.currentNetworkKey(),
            cachedNetworkKey = VpnPrefs.mozillaLastPingNetworkKey.value,
            locations = locs
        )
        if (!cacheValid) {
            lastBgCacheRefreshAtMs = now
            scope.launch {
                runCatching { pingAllLocations(app, fresh = true) }
            }
        }
    }

    suspend fun ensureCoreReady(context: Context): Boolean {
        val app = context.applicationContext
        val result = runCatching { MozillaCoreClient.ensureStarted(app, on = false) }
        val ready = result.getOrDefault(false)
        coreReady.value = ready
        if (ready) {
            coreError.value = null
            if (!initialLoadDone) {
                initialLoadDone = true
                syncSettingsInternal(app, reconnectIfRunning = false)
                refreshAll(app)
            }
        } else {
            val err = result.exceptionOrNull()
            val errMsg = when (err) {
                is UnsatisfiedLinkError -> "Mozilla native core incompatible with device ABI"
                else -> err?.message
                    ?: MozillaCoreClient.lastCoreError().ifBlank { null }
                    ?: "Core failed to start"
            }
            coreError.value = errMsg
        }
        return ready
    }

    private fun observeTunnelBearSettings(app: Context) {
        if (settingsObserverJob?.isActive == true) return
        settingsObserverJob = scope.launch {
            val coreSettingsFlow = combine(
                VpnPrefs.mtuMode,
                VpnPrefs.wifiMtu,
                VpnPrefs.mobileMtu,
                VpnPrefs.activeMtu,
                VpnPrefs.blockIpv6,
                VpnPrefs.webrtcProtect,
                VpnPrefs.stealthAntiDpi,
                VpnPrefs.dohEnabled,
                VpnPrefs.mozillaTransport,
                VpnPrefs.mozillaAutoSwitchAccounts,
                VpnPrefs.mozillaSwitchThreshold,
                DnsStore.config,
                DnsStore.smart
            ) { _ -> "core" }

            val tunRoutingFlow = combine(
                VpnPrefs.perAppEnabled,
                VpnPrefs.perAppBypass,
                VpnPrefs.perAppPackages,
                VpnPrefs.bypassIranianWebsites,
                VpnPrefs.bypassLan,
                VpnPrefs.leakProtection,
                VpnPrefs.strictTunnelDns,
                VpnPrefs.killSwitch
            ) { _ -> "tun" }

            launch {
                coreSettingsFlow.drop(1).debounce(250).collect {
                    val connecting = connectFlowJob?.isActive == true || retryingTunnel || vpnPhase.value == MozillaVpnPhase.CONNECTING
                    if (coreReady.value && !pingingLocations.value && !connecting) {
                        val tunRelatedChanged = serviceRunning.value
                        syncSettingsInternal(app, reconnectIfRunning = tunRelatedChanged)
                    }
                }
            }
            launch {
                tunRoutingFlow.drop(1).debounce(250).collect {
                    if (serviceRunning.value && connectFlowJob?.isActive != true && !retryingTunnel) {
                        reconnectTunnel(app)
                    }
                }
            }
            launch {
                // Keep Go core synced with underlying network changes even while VPN is disconnected
                // so Direct/Browser Sign-In, server fetching, and ping scans always bind fresh sockets.
                NetworkWatch.activeNetwork.drop(1).debounce(350).collect { net ->
                    val connecting = connectFlowJob?.isActive == true || retryingTunnel || vpnPhase.value == MozillaVpnPhase.CONNECTING
                    if (!coreReady.value || serviceRunning.value || pingingLocations.value || connecting) return@collect
                    activeTransportOverride = null
                    activeHelloSplitOverride = null
                    lastWorkingRelayCountry = null
                    val online = net != null
                    withContext(Dispatchers.IO) {
                        runCatching { Mobile.networkChanged(online) }
                    }
                    if (online) {
                        syncSettingsInternal(app, reconnectIfRunning = false)
                        if (locations.value.isEmpty()) {
                            refreshAll(app)
                        }
                    }
                }
            }
        }
    }

    suspend fun refreshAll(context: Context) {
        val app = context.applicationContext
        VpnPrefs.load(app)
        runCatching {
            val st = MozillaCoreClient.status(app)
            val accs = MozillaCoreClient.accounts(app)
            val locsRes = MozillaCoreClient.locations(app)
            val cfg = MozillaCoreClient.settings(app)

            val concrete = locsRes.locations.filter { MozillaPingCache.isConcreteCountry(it) }
            val hydrated = MozillaPingCache.applyCachedPings(
                concrete,
                VpnPrefs.mozillaCachedPingsJson.value
            )

            status.value = st
            accounts.value = accs.accounts
            switchThresholdPercent.value = accs.thresholdPercent
            locations.value = hydrated
            pingedAt.value = locsRes.pingedAt

            val cfgCountry = cfg.optJSONObject("proxy")?.optString("country", "").orEmpty()
            val chosen = when {
                VpnPrefs.mozillaSelectedCountry.value.length == 2 &&
                    !VpnPrefs.mozillaSelectedCountry.value.equals("REC", true) ->
                    VpnPrefs.mozillaSelectedCountry.value.uppercase()
                cfgCountry.length == 2 && !cfgCountry.equals("REC", true) -> cfgCountry.uppercase()
                else -> MozillaPingCache.pickBestServer(hydrated)?.code
                    ?: MozillaPingCache.prioritizePingOrder(hydrated).firstOrNull()?.code
                    ?: hydrated.firstOrNull()?.code.orEmpty()
            }
            selectedCountry.value = chosen
            if (chosen.length == 2 && chosen != VpnPrefs.mozillaSelectedCountry.value) {
                VpnPrefs.setMozillaSelectedCountry(app, chosen)
            }
            if (hydrated.any { it.pingMs > 0 }) {
                pingSummary.value = hydrated.count { it.answered } to hydrated.size
            }
            updateVpnPhaseFromStatus(app, st)
        }
    }

    private suspend fun refreshStatusAndAccounts(context: Context) {
        runCatching {
            val st = MozillaCoreClient.status(context)
            status.value = st
            updateVpnPhaseFromStatus(context, st)
            val accs = MozillaCoreClient.accounts(context)
            accounts.value = accs.accounts
            switchThresholdPercent.value = accs.thresholdPercent
            if (locations.value.isEmpty()) {
                val locsRes = MozillaCoreClient.locations(context)
                val concrete = locsRes.locations.filter { MozillaPingCache.isConcreteCountry(it) }
                if (concrete.isNotEmpty()) {
                    VpnPrefs.load(context)
                    val hydrated = MozillaPingCache.applyCachedPings(
                        concrete,
                        VpnPrefs.mozillaCachedPingsJson.value
                    )
                    locations.value = hydrated
                    pingedAt.value = locsRes.pingedAt
                    if (selectedCountry.value.isBlank()) {
                        val chosen = VpnPrefs.mozillaSelectedCountry.value
                            .takeIf { it.length == 2 && !it.equals("REC", true) }
                            ?: MozillaPingCache.pickBestServer(hydrated)?.code
                            ?: MozillaPingCache.prioritizePingOrder(hydrated).firstOrNull()?.code
                            ?: hydrated.firstOrNull()?.code.orEmpty()
                        if (chosen.length == 2) {
                            selectedCountry.value = chosen.uppercase()
                            VpnPrefs.setMozillaSelectedCountry(context, chosen.uppercase())
                        }
                    }
                    if (hydrated.any { it.pingMs > 0 }) {
                        pingSummary.value = hydrated.count { it.answered } to hydrated.size
                    }
                }
            }
        }
    }

    fun onServicePollStatus(context: Context, st: MozillaStatus, offline: Boolean) {
        scope.launch {
            status.value = st
            updateVpnPhaseFromStatus(context, st, offline)
        }
    }

    private fun updateVpnPhaseFromStatus(context: Context, st: MozillaStatus, offline: Boolean = false) {
        if (!serviceRunning.value) {
            livePingJob?.cancel()
            livePingJob = null
            if (vpnPhase.value != MozillaVpnPhase.CONNECTING &&
                vpnPhase.value != MozillaVpnPhase.ERROR &&
                vpnPhase.value != MozillaVpnPhase.DISCONNECTING
            ) {
                vpnPhase.value = MozillaVpnPhase.DISCONNECTED
                livePingMs.value = null
            }
            sessionStartMs.value = 0L
            return
        }

        val confirmed = st.confirmedByTest()
        val hasExit = !st.exit?.ipv4.isNullOrBlank() ||
            (!st.connectPending && st.state.phase == MozillaEnginePhases.RUNNING && !offline && st.proxy?.countryCode?.length == 2)

        if (confirmed || (hasExit && st.lastTest?.ok == true)) {
            if (vpnPhase.value != MozillaVpnPhase.CONNECTED) {
                vpnPhase.value = MozillaVpnPhase.CONNECTED
                val workingCode = st.proxy?.countryCode?.takeIf { it.length == 2 }
                    ?: st.selection.takeIf { it.length == 2 }
                if (!workingCode.isNullOrBlank()) {
                    lastWorkingRelayCountry = workingCode.uppercase()
                }
                if (sessionStartMs.value == 0L) sessionStartMs.value = System.currentTimeMillis()
                VpnTileService.refresh(context)
                MozillaTileService.refresh(context)
            }
            val currentTestMs = st.lastTest?.takeIf { st.isCurrentTest(it) && it.totalMs > 0 }?.totalMs?.toLong()
            if (currentTestMs != null) {
                livePingMs.value = currentTestMs
            } else if (livePingMs.value == null) {
                livePingMs.value = fallbackSeedPingMs()
            }
            startLivePingLoop(context)
        } else {
            if (vpnPhase.value != MozillaVpnPhase.DISCONNECTING) {
                vpnPhase.value = MozillaVpnPhase.CONNECTING
                if (livePingMs.value == null) {
                    livePingMs.value = fallbackSeedPingMs()
                }
            }
            val now = System.currentTimeMillis()
            if (st.state.phase == MozillaEnginePhases.RUNNING &&
                !st.connectPending &&
                !st.confirmedByTest() &&
                !lastTestRunning.value &&
                now - lastSpeedTestAtMs > 4_000L
            ) {
                lastSpeedTestAtMs = now
                scope.launch {
                    lastTestRunning.value = true
                    runCatching { MozillaCoreClient.testConnection(context) }
                    lastTestRunning.value = false
                }
            }
        }
    }

    private fun fallbackSeedPingMs(): Long? {
        val code = status.value.proxy?.countryCode?.takeIf { it.length == 2 } ?: selectedCountry.value
        val locPing = locations.value.firstOrNull { it.code.equals(code, ignoreCase = true) }?.pingMs
        if (locPing != null && locPing > 0) return locPing.toLong()
        return status.value.lastTest?.totalMs?.takeIf { it > 0 }?.toLong()
    }

    private fun startLivePingLoop(context: Context) {
        if (livePingJob?.isActive == true) return
        val app = context.applicationContext
        livePingJob = scope.launch {
            while (isActive && serviceRunning.value && vpnPhase.value == MozillaVpnPhase.CONNECTED) {
                val test = withContext(Dispatchers.IO) {
                    runCatching { MozillaCoreClient.refreshDelay(app) }.getOrNull()
                }
                val measured = test?.totalMs?.takeIf { it > 0 }?.toLong()
                if (measured != null) {
                    livePingMs.value = measured
                }
                delay(2_500L)
            }
        }
    }

    fun onServiceStopped(errorCode: String? = null, service: MozillaVpnService? = null) {
        if (service != null && activeService != null && service !== activeService) {
            return
        }
        if (service == null || service === activeService) {
            activeService = null
        }
        serviceRunning.value = false
        livePingJob?.cancel()
        livePingJob = null
        livePingMs.value = null
        sessionStartMs.value = 0L
        if (retryingTunnel) {
            return
        }
        if (connectFlowJob?.isActive != true) {
            activeTransportOverride = null
            activeHelloSplitOverride = null
        }
        if (!errorCode.isNullOrBlank()) {
            error.value = errorCode
            vpnPhase.value = MozillaVpnPhase.ERROR
        } else {
            val stFailure = status.value.connectFailure
            if (!manualDisconnectRequested && stFailure.isNotEmpty()) {
                error.value = stFailure
                vpnPhase.value = MozillaVpnPhase.ERROR
            } else {
                vpnPhase.value = MozillaVpnPhase.DISCONNECTED
            }
        }
        appContext?.let {
            VpnTileService.refresh(it)
            MozillaTileService.refresh(it)
        }
    }

    /**
     * Smart Connect:
     * 1. Uses Mozilla's own ping cache if valid on the current network and connects to the lowest-ping server.
     * 2. If cache expired, network changed, or no valid ping exists, scans locations first then connects to best server.
     * 3. If the chosen server fails to respond/connect, invalidates cache, re-scans excluding the failed server, and fails over automatically.
     */
    fun smartConnectVpn(context: Context) {
        val app = context.applicationContext
        if (VpnService.prepare(app) != null) {
            error.value = "VPN_PERMISSION"
            vpnPhase.value = MozillaVpnPhase.ERROR
            return
        }
        connectFlowJob?.cancel()
        manualDisconnectRequested = false
        retryingTunnel = false
        activeTransportOverride = null
        activeHelloSplitOverride = null
        error.value = null
        connectNotice.value = null
        vpnPhase.value = MozillaVpnPhase.CONNECTING

        connectFlowJob = scope.launch {
            val isFa = LocaleHelper.getLanguage(app) == "fa"
            VpnPrefs.setLastVpnEngine(app, "mozilla")
            stopOtherVpns(app)
            NetworkWatch.refreshNow(app)
            if (!ensureCoreReady(app)) {
                error.value = coreError.value ?: "CORE_START_FAILED"
                vpnPhase.value = MozillaVpnPhase.ERROR
                return@launch
            }
            withContext(Dispatchers.IO) { runCatching { Mobile.networkChanged(true) } }
            syncSettingsInternal(app, reconnectIfRunning = false)
            if (locations.value.isEmpty() || accounts.value.isEmpty()) {
                refreshAll(app)
            }
            if (accounts.value.isEmpty() && status.value.totalAccounts == 0) {
                error.value = MozillaFailureCodes.NO_ACCOUNT
                vpnPhase.value = MozillaVpnPhase.ERROR
                return@launch
            }

            VpnPrefs.load(app)
            val cacheValid = MozillaPingCache.isCacheValid(
                nowMs = System.currentTimeMillis(),
                lastScanTimeMs = VpnPrefs.mozillaLastPingScanTimeMs.value,
                cacheMinutes = VpnPrefs.mozillaPingCacheMinutes.value,
                currentNetworkKey = NetworkWatch.currentNetworkKey(),
                cachedNetworkKey = VpnPrefs.mozillaLastPingNetworkKey.value,
                locations = locations.value
            )

            if (!cacheValid) {
                connectNotice.value = if (isFa) {
                    "⚡ در حال اسکن سریع سرورهای موزیلا برای یافتن بهترین مسیر…"
                } else {
                    "⚡ Scanning Mozilla servers for the fastest route…"
                }
                val pingErr = pingAllLocations(app, fresh = false)
                if (pingErr != null || locations.value.none { it.pingMs > 0 }) {
                    activeTransportOverride = null
                    activeHelloSplitOverride = null
                }
            }

            val excluded = mutableSetOf<String>()
            var best = MozillaPingCache.pickBestServer(locations.value, excluded)
                ?: MozillaPingCache.prioritizePingOrder(locations.value).firstOrNull()
                ?: locations.value.firstOrNull { MozillaPingCache.isConcreteCountry(it) }

            if (best == null) {
                error.value = MozillaFailureCodes.UNREACHABLE
                vpnPhase.value = MozillaVpnPhase.ERROR
                connectNotice.value = null
                return@launch
            }

            val fallbackChain = buildFallbackPairs(
                isWifi = isWifiActive(app),
                stealthAntiDpi = VpnPrefs.stealthAntiDpi.value,
                mozillaTransport = VpnPrefs.mozillaTransport.value
            )
            val startPair = if (activeTransportOverride != null || activeHelloSplitOverride != null) {
                val t = activeTransportOverride ?: fallbackChain.first().first
                val s = activeHelloSplitOverride ?: fallbackChain.first().second
                t to s
            } else {
                fallbackChain.first()
            }
            val orderedPairs = listOf(startPair) + fallbackChain.filter { it != startPair }
            var pairIdx = 0
            activeTransportOverride = orderedPairs[0].first
            activeHelloSplitOverride = orderedPairs[0].second
            val maxSmartAttempts = 4

            repeat(maxSmartAttempts) { attempt ->
                if (manualDisconnectRequested) return@launch
                val target = best ?: return@launch
                livePingMs.value = target.pingMs.takeIf { it > 0 }?.toLong()
                connectNotice.value = if (isFa) {
                    "⚡ اتصال هوشمند به ${target.name.ifBlank { target.code }}"
                } else {
                    "⚡ Smart connecting to ${target.name.ifBlank { target.code }}"
                }
                selectLocation(app, target.code)
                launchTunnelNow(app)

                val ok = awaitConnectionOrFailure(CONNECT_FAILOVER_TIMEOUT_MS)
                if (ok || manualDisconnectRequested) {
                    connectNotice.value = null
                    return@launch
                }

                // Server did not respond or failed: fail over across unblocked countries first while keeping
                // the proven transport/hello_split, then rotate transport if needed.
                excluded.add(target.code.uppercase())
                if (attempt < maxSmartAttempts - 1) {
                    if (attempt >= 1 && pairIdx + 1 < orderedPairs.size) {
                        // Only rotate away from the primary/proven transport after 2 country failures
                        // (or if no working relay country is known yet).
                        if (attempt >= 2 || lastWorkingRelayCountry == null) {
                            pairIdx++
                            val nextPair = orderedPairs[pairIdx]
                            activeTransportOverride = nextPair.first
                            activeHelloSplitOverride = nextPair.second
                        }
                    }
                    connectNotice.value = if (isFa) {
                        "⚠️ سرور ${target.code} پاسخ نداد — در حال جابجایی خودکار…"
                    } else {
                        "⚠️ ${target.code} unresponsive — failing over…"
                    }
                    stopTunnelForRetry(app)
                    if (locations.value.none { it.pingMs > 0 }) {
                        VpnPrefs.clearMozillaPingCache(app)
                        pingAllLocations(app, fresh = true)
                    }
                    val provenRelay = lastWorkingRelayCountry?.takeIf { code ->
                        attempt == 0 && code !in excluded && locations.value.any { it.code.equals(code, ignoreCase = true) }
                    }
                    val provenLoc = provenRelay?.let { code ->
                        locations.value.firstOrNull { it.code.equals(code, ignoreCase = true) }
                    }
                    best = provenLoc
                        ?: MozillaPingCache.pickBestServer(locations.value, excluded)
                        ?: MozillaPingCache.prioritizePingOrder(locations.value).firstOrNull {
                            it.code.uppercase() !in excluded
                        }
                        ?: MozillaPingCache.pickBestServer(locations.value)
                    if (best == null) {
                        error.value = MozillaFailureCodes.UNREACHABLE
                        vpnPhase.value = MozillaVpnPhase.ERROR
                        connectNotice.value = null
                        return@launch
                    }
                    error.value = null
                    vpnPhase.value = MozillaVpnPhase.CONNECTING
                } else {
                    stopTunnelForRetry(app)
                    retryingTunnel = false
                    if (!manualDisconnectRequested) {
                        error.value = status.value.connectFailure.ifBlank { MozillaFailureCodes.UNREACHABLE }
                        vpnPhase.value = MozillaVpnPhase.ERROR
                    }
                }
            }
            connectNotice.value = null
        }
    }

    /**
     * Manual Connect:
     * Connects to the user-selected concrete country.
     * If the first handshake fails due to DPI/transport blocking, retries the chosen country with fallback
     * transport/hello-split, then scans & fails over to the best responding server if still unreachable.
     */
    fun manualConnectVpn(context: Context) {
        val app = context.applicationContext
        if (VpnService.prepare(app) != null) {
            error.value = "VPN_PERMISSION"
            vpnPhase.value = MozillaVpnPhase.ERROR
            return
        }
        connectFlowJob?.cancel()
        manualDisconnectRequested = false
        retryingTunnel = false
        activeTransportOverride = null
        activeHelloSplitOverride = null
        error.value = null
        connectNotice.value = null
        vpnPhase.value = MozillaVpnPhase.CONNECTING

        connectFlowJob = scope.launch {
            val isFa = LocaleHelper.getLanguage(app) == "fa"
            VpnPrefs.setLastVpnEngine(app, "mozilla")
            stopOtherVpns(app)
            NetworkWatch.refreshNow(app)
            if (!ensureCoreReady(app)) {
                error.value = coreError.value ?: "CORE_START_FAILED"
                vpnPhase.value = MozillaVpnPhase.ERROR
                return@launch
            }
            withContext(Dispatchers.IO) { runCatching { Mobile.networkChanged(true) } }
            syncSettingsInternal(app, reconnectIfRunning = false)
            if (locations.value.isEmpty() || accounts.value.isEmpty()) {
                refreshAll(app)
            }
            if (accounts.value.isEmpty() && status.value.totalAccounts == 0) {
                error.value = MozillaFailureCodes.NO_ACCOUNT
                vpnPhase.value = MozillaVpnPhase.ERROR
                return@launch
            }

            val chosenCode = selectedCountry.value.takeIf { it.length == 2 && !it.equals("REC", true) }
                ?: VpnPrefs.mozillaSelectedCountry.value.takeIf { it.length == 2 && !it.equals("REC", true) }
                ?: MozillaPingCache.pickBestServer(locations.value)?.code
                ?: MozillaPingCache.prioritizePingOrder(locations.value).firstOrNull()?.code
                ?: locations.value.firstOrNull { MozillaPingCache.isConcreteCountry(it) }?.code.orEmpty()

            if (chosenCode.isNotEmpty()) {
                selectLocation(app, chosenCode)
            }
            val fallbackChain = buildFallbackPairs(
                isWifi = isWifiActive(app),
                stealthAntiDpi = VpnPrefs.stealthAntiDpi.value,
                mozillaTransport = VpnPrefs.mozillaTransport.value
            )
            activeTransportOverride = fallbackChain.first().first
            activeHelloSplitOverride = fallbackChain.first().second
            livePingMs.value = fallbackSeedPingMs()
            launchTunnelNow(app)

            val ok = awaitConnectionOrFailure(CONNECT_FAILOVER_TIMEOUT_MS)
            if (ok || manualDisconnectRequested) {
                connectNotice.value = null
                return@launch
            }

            // If chosen server didn't explicitly refuse location and we have an alternate transport/hello_split,
            // retry the user's chosen country once before failing over to another country.
            val stNow = status.value
            val wakeCode = if (stNow.proxy?.wakeFailedAt.orEmpty() >= stNow.proxy?.startedAt.orEmpty()) {
                stNow.proxy?.wakeErrorCode.orEmpty()
            } else ""
            val firstFailCode = stNow.connectFailure.ifBlank { wakeCode }
            if (chosenCode.isNotEmpty() &&
                firstFailCode != MozillaFailureCodes.LOCATION_REFUSED &&
                fallbackChain.size > 1 &&
                !manualDisconnectRequested
            ) {
                val retryPair = fallbackChain[1]
                activeTransportOverride = retryPair.first
                activeHelloSplitOverride = retryPair.second
                connectNotice.value = if (isFa) {
                    "🔄 در حال تست مسیر جایگزین برای $chosenCode…"
                } else {
                    "🔄 Retrying $chosenCode with alternate transport…"
                }
                stopTunnelForRetry(app)
                error.value = null
                vpnPhase.value = MozillaVpnPhase.CONNECTING
                launchTunnelNow(app)
                val retryOk = awaitConnectionOrFailure(CONNECT_FAILOVER_TIMEOUT_MS)
                if (retryOk || manualDisconnectRequested) {
                    connectNotice.value = null
                    return@launch
                }
            }

            connectNotice.value = if (isFa) {
                "⚠️ سرور انتخابی پاسخ نداد — در حال یافتن بهترین سرور جایگزین…"
            } else {
                "⚠️ Selected server unresponsive — scanning for best alternative…"
            }
            stopTunnelForRetry(app)
            if (locations.value.none { it.pingMs > 0 }) {
                VpnPrefs.clearMozillaPingCache(app)
                val pingErr = pingAllLocations(app, fresh = true)
                if (pingErr != null || locations.value.none { it.pingMs > 0 }) {
                    activeTransportOverride = fallbackChain.first().first
                    activeHelloSplitOverride = fallbackChain.first().second
                }
            } else {
                activeTransportOverride = fallbackChain.first().first
                activeHelloSplitOverride = fallbackChain.first().second
            }

            val excluded = if (chosenCode.isNotEmpty()) mutableSetOf(chosenCode.uppercase()) else mutableSetOf()
            var connectedFallback = false
            repeat(3) { fbAttempt ->
                if (manualDisconnectRequested || connectedFallback) return@repeat
                val provenRelay = lastWorkingRelayCountry?.takeIf { code ->
                    fbAttempt == 0 && code !in excluded && locations.value.any { it.code.equals(code, ignoreCase = true) }
                }
                val provenLoc = provenRelay?.let { code ->
                    locations.value.firstOrNull { it.code.equals(code, ignoreCase = true) }
                }
                val fallback = provenLoc
                    ?: MozillaPingCache.pickBestServer(locations.value, excluded)
                    ?: MozillaPingCache.prioritizePingOrder(locations.value).firstOrNull {
                        it.code.uppercase() !in excluded
                    }
                if (fallback == null) return@repeat
                excluded.add(fallback.code.uppercase())
                error.value = null
                vpnPhase.value = MozillaVpnPhase.CONNECTING
                livePingMs.value = fallback.pingMs.takeIf { it > 0 }?.toLong()
                selectLocation(app, fallback.code)
                launchTunnelNow(app)
                val fallbackOk = awaitConnectionOrFailure(CONNECT_FAILOVER_TIMEOUT_MS)
                if (fallbackOk) {
                    connectedFallback = true
                } else if (!manualDisconnectRequested && fbAttempt < 2) {
                    stopTunnelForRetry(app)
                }
            }
            if (!connectedFallback && !manualDisconnectRequested) {
                stopTunnelForRetry(app)
                retryingTunnel = false
                error.value = status.value.connectFailure.ifBlank { MozillaFailureCodes.UNREACHABLE }
                vpnPhase.value = MozillaVpnPhase.ERROR
            } else if (manualDisconnectRequested) {
                retryingTunnel = false
            }
            connectNotice.value = null
        }
    }

    fun connectVpn(context: Context) {
        manualConnectVpn(context)
    }

    @Suppress("DEPRECATION")
    private fun hasForeignVpnTransport(context: Context): Boolean {
        if (serviceRunning.value) return false
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@any false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    private suspend fun stopOtherVpns(app: Context) {
        val hadOpenVpn = OpenVpnRuntime.connection.value.active
        val hadUr = com.mlmvpn.scanner.urnetwork.UrnetworkManager.serviceRunning.value
        val hadWs = com.mlmvpn.scanner.windscribe.WindscribeManager.serviceRunning.value
        val hadDns = DnsVpnService.running.value
        SmartConnector.stopForEngineSwitch(app)
        com.mlmvpn.scanner.urnetwork.UrnetworkManager.stopIfRunning(app)
        com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(app)
        if (hadDns) {
            DnsVpnService.stop(app)
        }
        if (hadOpenVpn || hadUr || hadWs || hadDns || hasForeignVpnTransport(app)) {
            val deadline = System.currentTimeMillis() + 3_500L
            while (System.currentTimeMillis() < deadline) {
                val openStillOn = OpenVpnRuntime.connection.value.active
                val dnsStillOn = DnsVpnService.running.value
                val foreignVpn = hasForeignVpnTransport(app)
                if (!openStillOn && !dnsStillOn && !foreignVpn) break
                delay(120)
            }
            delay(250)
            NetworkWatch.refreshNow(app)
        }
    }

    private suspend fun launchTunnelNow(app: Context) {
        retryingTunnel = false
        ensureCoreReady(app)
        syncSettingsInternal(app, reconnectIfRunning = false)
        withContext(Dispatchers.IO) {
            runCatching { Mobile.connect() }
        }
        ContextCompat.startForegroundService(
            app,
            Intent(app, MozillaVpnService::class.java).setAction(MozillaVpnService.ACTION_START)
        )
        MozillaTileService.refresh(app)
    }

    private suspend fun stopTunnelForRetry(app: Context) {
        retryingTunnel = true
        withContext(Dispatchers.IO) {
            runCatching { com.arman.firefoxvpn.Tun2Socks.stop() }
            runCatching { Mobile.stopTun() }
            runCatching { Mobile.setOn(false) }
        }
        runCatching { app.stopService(Intent(app, MozillaVpnService::class.java)) }
        serviceRunning.value = false
        val deadline = System.currentTimeMillis() + 1_500L
        while (activeService != null && System.currentTimeMillis() < deadline) {
            delay(50)
        }
        delay(150)
    }

    private suspend fun awaitConnectionOrFailure(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (manualDisconnectRequested) return false
            if (vpnPhase.value == MozillaVpnPhase.CONNECTED) return true
            val st = status.value
            val proxyWakeErr = st.proxy?.let { p ->
                if (p.wakeFailedAt.isEmpty() || p.startedAt.isEmpty() || p.wakeFailedAt >= p.startedAt) {
                    p.wakeErrorCode
                } else ""
            }.orEmpty()
            val failCode = st.connectFailure.ifBlank { proxyWakeErr }
            if (vpnPhase.value == MozillaVpnPhase.ERROR || failCode in setOf(
                    MozillaFailureCodes.LOCATION_REFUSED,
                    MozillaFailureCodes.UNREACHABLE,
                    MozillaFailureCodes.REFUSED,
                    MozillaFailureCodes.SERVER,
                    MozillaFailureCodes.NO_NETWORK
                )
            ) {
                return false
            }
            if (failCode == MozillaFailureCodes.NO_ACCOUNT ||
                failCode == MozillaFailureCodes.SIGN_IN ||
                failCode == MozillaFailureCodes.QUOTA
            ) {
                // Account errors shouldn't trigger server failover; surface immediately.
                error.value = failCode
                vpnPhase.value = MozillaVpnPhase.ERROR
                return true
            }
            delay(350)
        }
        return vpnPhase.value == MozillaVpnPhase.CONNECTED
    }

    fun disconnectVpn(context: Context) {
        val app = context.applicationContext
        connectFlowJob?.cancel()
        connectFlowJob = null
        retryingTunnel = false
        cancelPingScan()
        connectNotice.value = null
        activeTransportOverride = null
        activeHelloSplitOverride = null
        manualDisconnectRequested = true
        vpnPhase.value = MozillaVpnPhase.DISCONNECTING
        MozillaVpnService.turnOff(app, null)
        MozillaTileService.refresh(app)
    }

    suspend fun stopIfRunning(context: Context) {
        val app = context.applicationContext
        val wasRunning = serviceRunning.value || vpnPhase.value != MozillaVpnPhase.DISCONNECTED || connectFlowJob?.isActive == true
        if (!wasRunning) return
        connectFlowJob?.cancel()
        connectFlowJob = null
        retryingTunnel = false
        cancelPingScan()
        connectNotice.value = null
        activeTransportOverride = null
        activeHelloSplitOverride = null
        manualDisconnectRequested = true
        MozillaVpnService.turnOff(app, null)
        withContext(Dispatchers.IO) {
            repeat(30) {
                if (!serviceRunning.value) return@withContext
                delay(50)
            }
        }
        if (!serviceRunning.value) {
            vpnPhase.value = MozillaVpnPhase.DISCONNECTED
        }
        MozillaTileService.refresh(app)
    }

    fun reconnectTunnel(context: Context) {
        val app = context.applicationContext
        if (!serviceRunning.value) return
        runCatching {
            app.startService(
                Intent(app, MozillaVpnService::class.java).setAction(MozillaVpnService.ACTION_RECONNECT)
            )
        }
    }

    suspend fun syncSettingsInternal(
        context: Context,
        reconnectIfRunning: Boolean = false,
        transportOverride: String? = null
    ) {
        val app = context.applicationContext
        runCatching {
            VpnPrefs.load(app)
            DnsStore.load(app)
            val base = MozillaCoreClient.settings(app)
            val isWifi = isWifiActive(app)
            val mtu = resolveEffectiveMtu(app, isWifi)
            val updated = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
                baseConfig = base,
                activeMtu = mtu,
                blockIpv6 = VpnPrefs.blockIpv6.value,
                webrtcProtect = VpnPrefs.webrtcProtect.value,
                stealthAntiDpi = VpnPrefs.stealthAntiDpi.value,
                dnsConfig = DnsStore.config.value,
                smartPair = DnsStore.smart.value,
                dohEnabled = VpnPrefs.dohEnabled.value,
                mozillaTransport = VpnPrefs.mozillaTransport.value,
                autoSwitchAccounts = VpnPrefs.mozillaAutoSwitchAccounts.value,
                switchThresholdPercent = VpnPrefs.mozillaSwitchThreshold.value,
                isWifi = isWifi,
                transportOverride = transportOverride ?: activeTransportOverride,
                helloSplitOverride = activeHelloSplitOverride
            )
            if (updated.toString() != base.toString()) {
                MozillaCoreClient.saveSettings(app, updated)
            }
            switchThresholdPercent.value =
                if (VpnPrefs.mozillaAutoSwitchAccounts.value) VpnPrefs.mozillaSwitchThreshold.value.toDouble()
                else 100.0
            if (reconnectIfRunning && serviceRunning.value) {
                reconnectTunnel(app)
            }
        }
    }

    fun onUnderlyingNetworkChanged(context: Context, isWifi: Boolean) {
        val app = context.applicationContext
        scope.launch {
            if (!coreReady.value) return@launch
            if (connectFlowJob?.isActive != true && !pingingLocations.value) {
                activeTransportOverride = null
                activeHelloSplitOverride = null
            }
            val mtu = resolveEffectiveMtu(app, isWifi)
            VpnPrefs.activeMtu.value = mtu
            syncSettingsInternal(app, reconnectIfRunning = false)
        }
    }

    fun isWifiOrEthernet(context: Context): Boolean = isWifiActive(context)

    private fun isWifiActive(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm?.allNetworks?.any { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@any false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } ?: true
    }

    private fun resolveEffectiveMtu(context: Context, isWifi: Boolean = isWifiActive(context)): Int {
        val mtu = if (VpnPrefs.mtuMode.value == "manual") {
            if (isWifi) VpnPrefs.wifiMtu.value else VpnPrefs.mobileMtu.value
        } else {
            VpnPrefs.activeMtu.value ?: if (isWifi) VpnPrefs.wifiMtu.value else VpnPrefs.mobileMtu.value
        }
        return mtu.coerceIn(1280, 1500)
    }

    suspend fun selectLocation(context: Context, countryCode: String): String? {
        val app = context.applicationContext
        val clean = countryCode.trim().uppercase()
        if (clean.isEmpty() || clean == "REC" || clean == "FASTEST") return null
        return try {
            MozillaCoreClient.setLocation(app, clean)
            selectedCountry.value = clean
            VpnPrefs.setMozillaSelectedCountry(app, clean)
            refreshStatusAndAccounts(app)
            MozillaTileService.refresh(app)
            null
        } catch (e: Exception) {
            e.message ?: "Failed to select location"
        }
    }

    fun cancelPingScan() {
        pingScanJob?.cancel()
        pingScanJob = null
        pingingLocations.value = false
        pingProgress.value = null
        appContext?.let { MozillaTileService.refresh(it) }
    }

    private fun buildFallbackPairs(
        isWifi: Boolean,
        stealthAntiDpi: Boolean,
        mozillaTransport: String
    ): List<Pair<String, String?>> {
        val initial = MozillaSettingsSync.resolveEffectiveTransport(
            mozillaTransport = mozillaTransport,
            stealthAntiDpi = stealthAntiDpi,
            isWifi = isWifi
        )
        return when (mozillaTransport) {
            "auto" -> if (isWifi && !stealthAntiDpi) {
                listOf("h3" to null, "h2" to "sni", "h1" to "sni", "h2" to "auto")
            } else {
                listOf("h2" to "sni", "h1" to "sni", "h3" to null, "h2" to "auto")
            }
            "h2" -> if (!isWifi || stealthAntiDpi) {
                listOf("h2" to "sni", "h2" to "auto", "h1" to "sni", "h3" to null)
            } else {
                listOf("h2" to null, "h2" to "sni", "h3" to null, "h1" to "sni")
            }
            "h1" -> if (!isWifi || stealthAntiDpi) {
                listOf("h1" to "sni", "h1" to "auto", "h2" to "sni", "h3" to null)
            } else {
                listOf("h1" to null, "h1" to "sni", "h2" to "sni", "h3" to null)
            }
            "h3" -> listOf("h3" to null, "h2" to "sni", "h1" to "sni")
            else -> listOf(initial to "sni", initial to "auto")
        }.distinct()
    }

    private suspend fun ensurePingProxyOn(app: Context): Boolean {
        val wasOn = withContext(Dispatchers.IO) { runCatching { Mobile.isOn() }.getOrDefault(false) }
        val stNow = runCatching { MozillaCoreClient.status(app) }.getOrNull()
        if (!wasOn || stNow?.state?.phase == MozillaEnginePhases.OFF) {
            MozillaCoreClient.setPower(app, true)
            repeat(20) {
                val st = runCatching { MozillaCoreClient.status(app) }.getOrNull()
                if (st != null && st.state.phase != MozillaEnginePhases.OFF && st.state.phase != MozillaEnginePhases.STARTING) {
                    return !wasOn
                }
                delay(150)
            }
            return !wasOn
        }
        return false
    }

    suspend fun pingAllLocations(context: Context, fresh: Boolean = true): String? {
        val app = context.applicationContext
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        if (pingingLocations.value) return null
        pingingLocations.value = true
        pingSummary.value = null
        MozillaTileService.refresh(app)

        var scanJob: Job? = null
        var turnedOnProxyForPing = false
        var switchedAnchorForPing = false
        var originalCountry: String? = null
        var pingSucceeded = false
        return try {
            kotlinx.coroutines.coroutineScope {
                scanJob = coroutineContext[Job]
                pingScanJob = scanJob

                if (!serviceRunning.value && (OpenVpnRuntime.connection.value.active || hasForeignVpnTransport(app))) {
                    return@coroutineScope if (isFa) {
                        "یک VPN دیگر هم‌اکنون فعال است و پورت سرورهای موزیلا (2499) را مسدود می‌کند؛ برای تست دقیق پینگ، ابتدا اتصال دیگر را قطع کنید یا مستقیم دکمه اتصال موزیلا را بزنید."
                    } else {
                        "Another active VPN is blocking Mozilla relay port 2499; disconnect it first to ping, or tap Connect directly."
                    }
                }

                if (!ensureCoreReady(app)) {
                    return@coroutineScope coreError.value
                        ?: (if (isFa) "هسته موزیلا هنوز آماده نیست." else "Mozilla core not ready.")
                }

                NetworkWatch.refreshNow(app)
                withContext(Dispatchers.IO) { runCatching { Mobile.networkChanged(true) } }

                if (accounts.value.isEmpty() || locations.value.isEmpty()) {
                    refreshAll(app)
                }

                val hasEnabledAccount = accounts.value.any { it.enabled && !it.needsSignIn } ||
                    status.value.readyAccounts > 0 ||
                    serviceRunning.value
                if (!hasEnabledAccount && accounts.value.none { it.enabled }) {
                    return@coroutineScope if (isFa) {
                        "برای تست پینگ سرورهای موزیلا، ابتدا یک حساب موزیلا فعال اضافه کنید."
                    } else {
                        "Add an active Mozilla account first to ping servers."
                    }
                }

                val baseList = locations.value.ifEmpty {
                    MozillaCoreClient.locations(app).locations
                }.filter { MozillaPingCache.isConcreteCountry(it) }

                val ordered = MozillaPingCache.prioritizePingOrder(
                    locations = baseList,
                    favorites = VpnPrefs.mozillaFavoriteCountries.value
                )
                val total = ordered.size
                if (total == 0) {
                    pingProgress.value = null
                    return@coroutineScope if (isFa) {
                        "لیست سرورهای موزیلا هنوز از سرور دریافت نشده است؛ اینترنت را بررسی کرده و دوباره بزنید."
                    } else {
                        "Server list not fetched yet; check internet and retry."
                    }
                }

                originalCountry = selectedCountry.value
                    .takeIf { it.length == 2 && !it.equals("REC", true) }
                    ?: VpnPrefs.mozillaSelectedCountry.value.takeIf { it.length == 2 && !it.equals("REC", true) }

                val fallbackPairs = buildFallbackPairs(
                    isWifi = isWifiActive(app),
                    stealthAntiDpi = VpnPrefs.stealthAntiDpi.value,
                    mozillaTransport = VpnPrefs.mozillaTransport.value
                )
                val primaryPair = fallbackPairs.first()
                if (!serviceRunning.value) {
                    activeTransportOverride = primaryPair.first
                    activeHelloSplitOverride = primaryPair.second
                    syncSettingsInternal(app, reconnectIfRunning = false, transportOverride = primaryPair.first)
                }

                // Prefer non-blocked reliable anchor relays before GB/NL when disconnected
                val reliableAnchors = listOf("DE", "BG", "FI", "CH", "US", "FR", "NL", "GB")
                    .filter { code -> baseList.any { it.code.equals(code, ignoreCase = true) } }
                val seedCountry = originalCountry
                    ?.takeIf { !it.equals("GB", true) && !it.equals("NL", true) }
                    ?: reliableAnchors.firstOrNull()
                    ?: originalCountry
                    ?: ordered.first().code.uppercase()

                if (!serviceRunning.value) {
                    if (!seedCountry.equals(originalCountry, ignoreCase = true)) {
                        switchedAnchorForPing = true
                    }
                    runCatching { MozillaCoreClient.setLocation(app, seedCountry) }
                    if (originalCountry == null) {
                        selectedCountry.value = seedCountry
                        VpnPrefs.setMozillaSelectedCountry(app, seedCountry)
                    }
                    if (ensurePingProxyOn(app)) {
                        turnedOnProxyForPing = true
                    }
                }

                val mergedMap = baseList.associateBy { it.code.uppercase() }.toMutableMap()
                var probed = 0
                pingProgress.value = 0 to total

                val wave1 = ordered.take(PING_WAVE_1_SIZE)
                val remainingWaves = ordered.drop(PING_WAVE_1_SIZE).chunked(PING_WAVE_NEXT_SIZE)

                suspend fun runPingCall(codes: List<String>, callFresh: Boolean): MozillaLocationsResult {
                    return try {
                        MozillaCoreClient.pingLocations(app, codes, fresh = callFresh)
                    } catch (e: MozillaApiException) {
                        val m = e.message.lowercase()
                        if (e.statusCode == 409 && "not running" in m) {
                            if (ensurePingProxyOn(app)) turnedOnProxyForPing = true
                            MozillaCoreClient.pingLocations(app, codes, fresh = callFresh)
                        } else {
                            throw e
                        }
                    }
                }

                if (wave1.isNotEmpty()) {
                    val wave1Codes = wave1.map { it.code }
                    val wave1Attempts: List<Pair<String?, Pair<String, String?>>> = if (serviceRunning.value) {
                        listOf(null to primaryPair)
                    } else {
                        buildList {
                            add(seedCountry to primaryPair)
                            reliableAnchors
                                .filter { !it.equals(seedCountry, ignoreCase = true) }
                                .take(1)
                                .forEach { anchor -> add(anchor to primaryPair) }
                            val bestAnchor = reliableAnchors.firstOrNull() ?: seedCountry
                            fallbackPairs.drop(1).take(2).forEach { pair ->
                                add(bestAnchor to pair)
                            }
                        }
                    }

                    var wave1Res: MozillaLocationsResult? = null
                    var lastWaveError: Exception? = null

                    for ((idx, attemptTarget) in wave1Attempts.withIndex()) {
                        val (targetAnchor, targetPair) = attemptTarget
                        if (idx > 0 && !serviceRunning.value) {
                            activeTransportOverride = targetPair.first
                            activeHelloSplitOverride = targetPair.second
                            syncSettingsInternal(app, reconnectIfRunning = false, transportOverride = targetPair.first)
                            if (!targetAnchor.isNullOrBlank()) {
                                runCatching { MozillaCoreClient.setLocation(app, targetAnchor) }
                                switchedAnchorForPing = true
                            }
                            if (ensurePingProxyOn(app)) {
                                turnedOnProxyForPing = true
                            }
                        }
                        try {
                            val res = kotlinx.coroutines.withTimeoutOrNull(28_000L) {
                                runPingCall(wave1Codes, callFresh = if (idx == 0) fresh else true)
                            } ?: throw MozillaApiException(408, "Ping scan timed out on relay")
                            wave1Res = res
                            lastWaveError = null
                            if (res.locations.any { it.pingMs > 0 }) {
                                val workingAnchor = targetAnchor ?: seedCountry
                                if (workingAnchor.length == 2) {
                                    lastWorkingRelayCountry = workingAnchor.uppercase()
                                }
                                break
                            }
                        } catch (e: MozillaApiException) {
                            lastWaveError = e
                            val msg = e.message.lowercase()
                            if (e.statusCode == 409 && ("account" in msg || "enabled" in msg)) {
                                throw e
                            }
                        } catch (e: Exception) {
                            lastWaveError = e
                        }

                        if (!serviceRunning.value && (OpenVpnRuntime.connection.value.active || hasForeignVpnTransport(app))) {
                            return@coroutineScope if (isFa) {
                                "یک VPN دیگر هم‌اکنون فعال است و پورت سرورهای موزیلا (2499) را مسدود می‌کند؛ برای تست دقیق پینگ، ابتدا اتصال دیگر را قطع کنید یا مستقیم دکمه اتصال موزیلا را بزنید."
                            } else {
                                "Another active VPN is blocking Mozilla relay port 2499; disconnect it first to ping, or tap Connect directly."
                            }
                        }
                    }

                    if (wave1Res == null && lastWaveError != null) {
                        throw lastWaveError
                    }
                    val finalWave1 = wave1Res!!

                    finalWave1.locations.forEach { loc ->
                        if (MozillaPingCache.isConcreteCountry(loc)) {
                            mergedMap[loc.code.uppercase()] = loc
                        }
                    }
                    if (finalWave1.pingedAt.isNotEmpty()) {
                        pingedAt.value = finalWave1.pingedAt
                    }
                    probed += wave1.size
                    val updatedList = baseList.map { mergedMap[it.code.uppercase()] ?: it }
                    locations.value = updatedList
                    pingProgress.value = probed.coerceAtMost(total) to total
                    pingSummary.value = updatedList.count { it.answered } to updatedList.size
                }

                for (wave in remainingWaves) {
                    val codes = wave.map { it.code }
                    val res = runPingCall(codes, callFresh = fresh)
                    res.locations.forEach { loc ->
                        if (MozillaPingCache.isConcreteCountry(loc)) {
                            mergedMap[loc.code.uppercase()] = loc
                        }
                    }
                    if (res.pingedAt.isNotEmpty()) {
                        pingedAt.value = res.pingedAt
                    }
                    probed += wave.size
                    val updatedList = baseList.map { mergedMap[it.code.uppercase()] ?: it }
                    locations.value = updatedList
                    pingProgress.value = probed.coerceAtMost(total) to total
                    pingSummary.value = updatedList.count { it.answered } to updatedList.size
                }

                val finalList = locations.value
                if (finalList.any { it.pingMs > 0 }) {
                    pingSucceeded = true
                    VpnPrefs.setMozillaPingScanResult(
                        c = app,
                        timeMs = System.currentTimeMillis(),
                        networkKey = NetworkWatch.currentNetworkKey(),
                        pingsJson = MozillaPingCache.serialize(finalList)
                    )
                }
                null
            }
        } catch (_: CancellationException) {
            null
        } catch (e: MozillaApiException) {
            val msg = e.message.lowercase()
            when {
                e.statusCode == 409 && ("account" in msg || "enabled" in msg) -> {
                    if (isFa) "برای تست پینگ، حداقل یک حساب موزیلا فعال و معتبر لازم است."
                    else "An active Mozilla account is required to test latency."
                }
                e.statusCode == 409 && ("connecting" in msg || "not running" in msg) -> {
                    if (isFa) "برقراری نشست با رله موزیلا روی اینترنت فعلی ممکن نشد؛ اینترنت یا پروتکل ارتباطی را بررسی کنید."
                    else "Could not establish Mozilla relay session on this network; check internet or transport protocol."
                }
                else -> e.message
            }
        } catch (e: Exception) {
            e.message ?: "Delay test failed"
        } finally {
            withContext(NonCancellable) {
                if (!pingSucceeded && !serviceRunning.value && connectFlowJob?.isActive != true) {
                    activeTransportOverride = null
                    activeHelloSplitOverride = null
                }
                if (switchedAnchorForPing && !originalCountry.isNullOrBlank()) {
                    runCatching { MozillaCoreClient.setLocation(app, originalCountry!!) }
                }
                if (turnedOnProxyForPing && !serviceRunning.value && !isRetryingTunnel()) {
                    withContext(Dispatchers.IO) {
                        runCatching { MozillaCoreClient.setPower(app, false) }
                        runCatching { Mobile.setOn(false) }
                    }
                }
            }
            if (pingScanJob == scanJob) pingScanJob = null
            pingingLocations.value = false
            pingProgress.value = null
            MozillaTileService.refresh(app)
        }
    }

    suspend fun runAccountAction(
        context: Context,
        accountId: String,
        block: suspend () -> Unit
    ): String? {
        busyAccounts.value = busyAccounts.value + accountId
        return try {
            block()
            refreshAll(context)
            null
        } catch (e: Exception) {
            e.message ?: "Operation failed"
        } finally {
            busyAccounts.value = busyAccounts.value - accountId
        }
    }

    suspend fun moveAccount(context: Context, accountId: String, delta: Int): String? {
        val current = accounts.value.toMutableList()
        val idx = current.indexOfFirst { it.id == accountId }
        val target = idx + delta
        if (idx < 0 || target !in current.indices) return null
        val item = current.removeAt(idx)
        current.add(target, item)
        return runAccountAction(context, accountId) {
            MozillaCoreClient.setAccountOrder(context, current.map { it.id })
        }
    }

    fun clearError() {
        error.value = null
        if (!serviceRunning.value && vpnPhase.value == MozillaVpnPhase.ERROR) {
            vpnPhase.value = MozillaVpnPhase.DISCONNECTED
        }
    }

    fun clearNotice() {
        connectNotice.value = null
    }
}
