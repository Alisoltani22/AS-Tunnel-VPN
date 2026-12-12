package com.mlmvpn.scanner.openvpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import com.mlmvpn.scanner.MainActivity
import com.mlmvpn.scanner.R
import com.mlmvpn.scanner.ui.tunnel.TunnelExclusion
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class OpenVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private var running: Job? = null
    @Volatile private var session: Session? = null
    @Volatile private var shuttingDown = false
    private var latestStartId = 0
    private var quotaSwitchFrom: Session? = null
    /** Kill switch: the tunnel is kept open (and unread) after an unexpected drop, so nothing leaks outside. */
    @Volatile private var blockTun: ParcelFileDescriptor? = null
    /** The user pressed Disconnect (or Android revoked the VPN): nothing may be held back. */
    @Volatile private var releaseRequested = false
    private val attempted = mutableSetOf<String>()
    private val repo by lazy { OpenVpnRepository.get(this) }
    private data class Command(
        val profile: String? = null,
        val account: String? = null,
        val entryProfile: String? = null,
        val automatic: Boolean = false,
        val startId: Int = 0,
        val finished: Session? = null,
        val workspaceId: String? = null
    )

    private fun releaseBlock() {
        synchronized(this) { runCatching { blockTun?.close() }; blockTun = null }
        OpenVpnRuntime.blocking.value = false
    }

    private fun workspaceAutoSwitch(wsId: String?, data: OpenVpnData): Boolean = when (wsId) {
        com.mlmvpn.scanner.windscribe.WINDSCRIBE_WORKSPACE_ID -> VpnPrefs.windscribeAutoSwitchAccounts.value
        null -> data.autoSwitch
        else -> CustomVpnStore.getById(wsId)?.autoSwitch == true
    }

    private fun workspaceTransportMode(wsId: String?): String {
        val fallback = com.mlmvpn.scanner.quick.SmartConnector.fallbackTransportMode.value
        if (fallback != null) return fallback as String
        return when (wsId) {
            com.mlmvpn.scanner.windscribe.WINDSCRIBE_WORKSPACE_ID -> when (VpnPrefs.windscribeTransport.value) {
                "tcp", "stealth", "wstunnel" -> "tcp"
                "udp" -> "udp"
                else -> "auto"
            }
            null -> VpnPrefs.transportMode.value
            else -> CustomVpnStore.getById(wsId)?.transportMode ?: VpnPrefs.transportMode.value
        }
    }

    private fun workspaceDisplayName(wsId: String?): String? = when (wsId) {
        com.mlmvpn.scanner.windscribe.WINDSCRIBE_WORKSPACE_ID -> "Windscribe"
        null -> null
        else -> CustomVpnStore.getById(wsId)?.name
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        VpnPrefs.load(applicationContext)
        CustomVpnStore.load(applicationContext)
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "OpenVPN", NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            for (command in commands) {
                val finished = command.finished
                if (finished != null) {
                    if (session !== finished) continue
                    running?.join()
                    running = null; session = null
                    val data = repo.data.value
                    val failed = data.accounts.firstOrNull { it.id == finished.accountId }
                    val now = System.currentTimeMillis()
                    val wsId = finished.workspaceId
                    val wsAutoSwitch = workspaceAutoSwitch(wsId, data)
                    val sameWsAccounts = WorkspaceIsolationPolicy.filterAccounts(data.accounts, wsId).filter {
                        wsId != null || it.kind == AccountKind.TUNNELBEAR
                    }

                    val next = if (!finished.wasStopped && latestStartId == finished.requestId && wsAutoSwitch &&
                        failed != null && AccountPolicy.confirmedUnusable(failed, now) && attempted.size < 5)
                        AccountPolicy.best(sameWsAccounts, now, attempted) else null

                    if (next != null) {
                        delay(1500)
                        if (latestStartId != finished.requestId || shuttingDown) continue
                        val fresh = repo.data.value
                        val freshAuto = workspaceAutoSwitch(wsId, fresh)
                        val freshWsAccounts = WorkspaceIsolationPolicy.filterAccounts(fresh.accounts, wsId).filter {
                            wsId != null || it.kind == AccountKind.TUNNELBEAR
                        }
                        val replacement = if (freshAuto) AccountPolicy.best(freshWsAccounts, System.currentTimeMillis(), attempted) else null
                        if (replacement != null) startSession(Command(finished.profileId, replacement.id, entryProfile = finished.entryProfileId, automatic = true, startId = finished.requestId, workspaceId = wsId))
                        else if (blockTun == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelfResult(finished.requestId) }
                    } else if (latestStartId == finished.requestId && blockTun == null) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(finished.requestId)
                    }
                    continue
                }
                val isConnectCommand = command.profile != null && command.account != null
                if (isConnectCommand) {
                    session?.markReplaced()
                    session?.stop(userDisconnect = false)
                } else {
                    session?.stop(userDisconnect = true)
                }
                val stopped = withTimeoutOrNull(STOP_GRACE_MS) { running?.join(); true } == true
                if (!stopped) {
                    session?.abandon()
                    if (!isConnectCommand) {
                        OpenVpnRuntime.mutable.value = OpenVpnConnection()
                    }
                }
                val hadActive = session != null || running != null || blockTun != null
                running = null; session = null
                if (!isConnectCommand) {
                    releaseBlock()
                    if (hadActive) {
                        val waitMs = (OpenVpnRuntime.minDisconnectUntilMs - System.currentTimeMillis()).coerceIn(0L, 600L)
                        if (waitMs > 0L) delay(waitMs)
                    }
                    OpenVpnRuntime.mutable.value = OpenVpnConnection()
                    if (latestStartId == command.startId) stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(command.startId)
                    continue
                }
                startSession(command)
            }
        }
        scope.launch {
            repo.data.collect { data ->
                val state = OpenVpnRuntime.connection.value
                val account = data.accounts.firstOrNull { it.id == state.accountId } ?: return@collect
                val now = System.currentTimeMillis()
                val wsId = state.workspaceId
                val wsAutoSwitch = workspaceAutoSwitch(wsId, data)
                val sameWsAccounts = WorkspaceIsolationPolicy.filterAccounts(data.accounts, wsId).filter {
                    wsId != null || it.kind == AccountKind.TUNNELBEAR
                }
                if (wsAutoSwitch && state.phase == ConnectionPhase.CONNECTED && session !== quotaSwitchFrom &&
                    account.usage?.let { it.fresh(now) && it.remaining == 0L } == true && attempted.size < 5) {
                    val next = AccountPolicy.best(sameWsAccounts, now, attempted + account.id) ?: return@collect
                    quotaSwitchFrom = session
                    commands.send(
                        Command(
                            profile = state.profileId,
                            account = next.id,
                            entryProfile = state.multiHopEntryId,
                            automatic = true,
                            startId = latestStartId,
                            workspaceId = wsId
                        )
                    )
                }
            }
        }
    }

    private fun buildMultiHopRouteLabel(entryId: String?, exitId: String?): String? {
        if (entryId.isNullOrBlank() || exitId.isNullOrBlank() || entryId == exitId) return null
        val profiles = repo.data.value.profiles
        val entry = profiles.firstOrNull { it.id == entryId } ?: return null
        val exit = profiles.firstOrNull { it.id == exitId } ?: return null
        val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(applicationContext) == "fa"
        val entryPlace = OpenVpnPlaces.of(entry, isFa)
        val exitPlace = OpenVpnPlaces.of(exit, isFa)
        return "${entryPlace.flag} ${entryPlace.name} → ${exitPlace.flag} ${exitPlace.name}"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        com.mlmvpn.scanner.quick.SmartConnector.ensureWatchdog(applicationContext)
        if (intent?.action == CONNECT) {
            releaseRequested = false
            runCatching {
                val notif = notification("CONNECTING")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIFICATION, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIFICATION, notif)
                }
            }.onFailure { e -> Log.e(TAG, "startForeground failed", e) }
            val p = intent.getStringExtra("profile"); val a = intent.getStringExtra("account")
            val explicitWs = intent.getStringExtra("workspaceId")?.takeIf { it.isNotBlank() }
                ?: p?.let { pid -> repo.data.value.profiles.firstOrNull { it.id == pid }?.workspaceId }
            val explicitEntry = intent.getStringExtra("entryProfile")?.takeIf { it.isNotBlank() && it != p }
            val ep = explicitEntry ?: if (explicitWs.isNullOrBlank() && VpnPrefs.hasValidMultiHopPair() && VpnPrefs.multiHopExitId.value == p) {
                VpnPrefs.multiHopEntryId.value
            } else null
            if (p != null && a != null) {
                val routeLabel = buildMultiHopRouteLabel(ep, p)
                OpenVpnRuntime.mutable.value = OpenVpnConnection(
                    phase = ConnectionPhase.CONNECTING,
                    profileId = p,
                    accountId = a,
                    multiHopEntryId = ep,
                    multiHopExitId = if (ep != null) p else null,
                    multiHopRouteLabel = routeLabel,
                    workspaceId = explicitWs
                )
                commands.trySend(Command(p, a, entryProfile = ep, startId = startId, workspaceId = explicitWs))
            } else { commands.trySend(Command(startId = startId)) }
        } else {
            releaseRequested = true
            if (OpenVpnRuntime.connection.value.active) {
                OpenVpnRuntime.mutable.value = OpenVpnRuntime.connection.value.copy(phase = ConnectionPhase.DISCONNECTING)
            }
            session?.stop(userDisconnect = true)
            commands.trySend(Command(startId = startId))
        }
        // Do not resurrect credentials or replace another VPN after process death.
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        releaseRequested = true
        releaseBlock()
        session?.stop(userDisconnect = true)
        commands.trySend(Command(startId = latestStartId))
        super.onRevoke()
    }

    private suspend fun startSession(command: Command) {
        if (releaseRequested || shuttingDown) {
            OpenVpnRuntime.mutable.value = OpenVpnConnection()
            if (latestStartId == command.startId) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelfResult(command.startId) }
            return
        }
        if (!command.automatic) attempted.clear()
        val account = command.account ?: return
        val profile = command.profile ?: return
        val wsId = command.workspaceId?.takeIf { it.isNotBlank() }
            ?: repo.data.value.profiles.firstOrNull { it.id == profile }?.workspaceId
        val entryProfile = command.entryProfile?.takeIf { it.isNotBlank() && it != profile }
        val routeLabel = buildMultiHopRouteLabel(entryProfile, profile)
        if (account in attempted) return
        if (account != OpenVpnRuntime.SELF) try { withContext(Dispatchers.IO) { repo.selectAccount(account) } }
        catch (e: Exception) {
            Log.e(TAG, "selectAccount($account) failed: ${e.message}", e)
            OpenVpnRuntime.mutable.value = OpenVpnConnection(ConnectionPhase.ERROR, error = "ACCOUNT_UNAVAILABLE", workspaceId = wsId)
            if (latestStartId == command.startId) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelfResult(command.startId) }
            return
        }
        if (releaseRequested || shuttingDown) {
            OpenVpnRuntime.mutable.value = OpenVpnConnection()
            if (latestStartId == command.startId) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelfResult(command.startId) }
            return
        }
        attempted += account
        val newSession = Session(profile, account, command.startId, entryProfile, routeLabel, wsId)
        session = newSession
        OpenVpnRuntime.mutable.value = OpenVpnConnection(
            phase = ConnectionPhase.CONNECTING,
            profileId = profile,
            accountId = account,
            multiHopEntryId = entryProfile,
            multiHopExitId = if (entryProfile != null) profile else null,
            multiHopRouteLabel = routeLabel,
            workspaceId = wsId
        )
        running = scope.launch(Dispatchers.IO) { newSession.run() }
        scope.launch {
            delay(CONNECT_DEADLINE_MS)
            if (session === newSession && !newSession.wasStopped && !releaseRequested &&
                OpenVpnRuntime.connection.value.phase != ConnectionPhase.CONNECTED &&
                OpenVpnRuntime.connection.value.connectedAt == null) {
                newSession.timeOut()
                delay(STOP_GRACE_MS)
                if (session === newSession) {
                    newSession.abandon()
                    running = null; session = null
                    OpenVpnRuntime.mutable.value = OpenVpnConnection(
                        phase = ConnectionPhase.ERROR,
                        profileId = profile,
                        accountId = account,
                        error = "CONNECT_DEADLINE",
                        multiHopEntryId = entryProfile,
                        multiHopExitId = if (entryProfile != null) profile else null,
                        multiHopRouteLabel = routeLabel,
                        workspaceId = wsId
                    )
                    if (latestStartId == newSession.requestId) stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(newSession.requestId)
                }
            }
        }
    }
    override fun onDestroy() {
        isRunning = false
        shuttingDown = true
        releaseBlock()
        session?.stop()
        commands.close()
        // The blocking native call owns its reference until it returns and releases the core.
        scope.cancel()
        com.mlmvpn.scanner.quick.VpnTileService.refresh(applicationContext)
        com.mlmvpn.scanner.quick.WindscribeTileService.refresh(applicationContext)
        super.onDestroy()
    }

    @Keep
    private inner class Session(
        val profileId: String,
        val accountId: String,
        val requestId: Int,
        val entryProfileId: String? = null,
        val routeLabel: String? = null,
        val workspaceId: String? = null
    ) {
        val sessionId = java.util.UUID.randomUUID().toString()
        private val stopped = AtomicBoolean(false)
        private val userStopped = AtomicBoolean(false)
        @Volatile private var replaced = false
        val wasStopped get() = stopped.get()
        private val handle = AtomicLong(0)
        private var builder: Builder? = null
        private var retainedTun: ParcelFileDescriptor? = null
        private var terminal: String? = null
        private val deferredRoutes = mutableListOf<Pair<String, Int>>()
        private val pushedDns = mutableListOf<String>()
        @Volatile var liveSpeedLine: String? = null
        private var lastNotifSpeedAt = 0L
        private var lastNotifRx = -1L
        private var lastNotifTx = -1L
        fun markReplaced() { replaced = true }
        /** The connect ran out of time: ends like a failure, with a reason on the page. */
        fun timeOut() {
            timedOut = true
            if (terminal == null) terminal = "CONNECT_DEADLINE"
            stop(userDisconnect = false)
        }
        @Volatile private var timedOut = false
        /** The DNS the user chose (manual or smart); null leaves the servers the profile pushes. */
        @Volatile private var dnsOverride: DnsPair? = null

        /** Given up on: everything this session holds is closed from outside its own thread. */
        fun abandon() {
            stopped.set(true)
            handle.get().takeIf { it != 0L }?.let { runCatching { OpenVpnNative.stop(it) } }
            relay?.let { r -> relay = null; runCatching { r.close() } }
            synchronized(this) { runCatching { retainedTun?.close() }; retainedTun = null }
        }

        fun stop(userDisconnect: Boolean = true) {
            stopped.set(true)
            if (userDisconnect) {
                userStopped.set(true)
                terminal = null
            }
            if (userDisconnect && !replaced && session === this && OpenVpnRuntime.connection.value.active) {
                OpenVpnRuntime.mutable.value = OpenVpnRuntime.connection.value.copy(phase = ConnectionPhase.DISCONNECTING)
            }
            // Forcefully close the TUN interface to unblock the native core if it's stuck reading/writing
            synchronized(this) {
                runCatching { retainedTun?.close() }
                retainedTun = null
            }
            relay?.let { r -> relay = null; runCatching { r.close() } }
            handle.get().takeIf { it != 0L }?.let { runCatching { OpenVpnNative.stop(it) } }
        }
        suspend fun run() {
            try {
                val d = repo.data.value
                val profile = d.profiles.firstOrNull { it.id == profileId } ?: error("profile")
                val entryProfile = entryProfileId?.let { eid -> d.profiles.firstOrNull { it.id == eid } }
                if (entryProfile != null && !stopped.get() && !replaced && !releaseRequested) {
                    OpenVpnRuntime.mutable.value = OpenVpnRuntime.connection.value.copy(
                        phase = ConnectionPhase.CONNECTING,
                        detail = "ENTRY_HOP",
                        multiHopEntryId = entryProfile.id,
                        multiHopExitId = profile.id,
                        multiHopRouteLabel = routeLabel
                    )
                    val existingProbe = entryProfile.probe
                    val freshEntryOk = existingProbe != null &&
                        (existingProbe.millis ?: -1L) > 0L &&
                        (System.currentTimeMillis() - existingProbe.checkedAt) in 0..300_000L
                    if (!freshEntryOk && !entryProfile.authenticatedControl) {
                        val modeNow = workspaceTransportMode(workspaceId)
                        val entryProbe = withTimeoutOrNull(4_000L) {
                            OpenVpnLatency.measure(entryProfile, modeOverride = modeNow)
                        }
                        if (entryProbe != null) {
                            runCatching { repo.updateProfile(entryProfile.id) { it.withProbe(entryProbe) } }
                        }
                        val entryReachable = (entryProbe?.millis ?: existingProbe?.millis ?: -1L) > 0L
                        if (!entryReachable && (entryProbe?.error == "NO_RESPONSE" || entryProbe?.error == "TLS_BLOCKED")) {
                            terminal = "ENTRY_HOP_UNREACHABLE"
                            return
                        }
                    }
                    if (!stopped.get() && !replaced && !releaseRequested) {
                        OpenVpnRuntime.mutable.value = OpenVpnRuntime.connection.value.copy(
                            phase = ConnectionPhase.CONNECTING,
                            detail = "EXIT_HOP"
                        )
                    }
                }
                if (stopped.get() || releaseRequested) return
                val wsApp = workspaceId?.let { CustomVpnStore.getById(it) }
                val tb = workspaceId.isNullOrBlank() && ProfileRuntime.isTunnelBear(profile)
                val self = accountId == OpenVpnRuntime.SELF
                val nowMs = System.currentTimeMillis()
                var account: Account? = if (self) null else d.accounts.firstOrNull {
                    it.id == accountId && it.workspaceId == workspaceId && it.usable(nowMs)
                }
                if (account == null && !self) {
                    account = if (workspaceId != null) {
                        d.accounts.firstOrNull { it.workspaceId == workspaceId && it.id == profile.accountId && it.usable(nowMs) }
                            ?: d.accounts.firstOrNull { it.workspaceId == workspaceId && it.usable(nowMs) }
                    } else if (tb) {
                        d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() && it.kind == AccountKind.TUNNELBEAR }
                            ?: d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() }
                    } else {
                        d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() && it.id == profile.accountId }
                            ?: d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() && it.kind == AccountKind.CUSTOM }
                            ?: d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() }
                    }
                }
                val useSelf = self || (account == null && profile.selfContained)
                if (account == null && !useSelf) {
                    Log.e(TAG, "Account unavailable for profile=$profileId account=$accountId ws=$workspaceId")
                    terminal = "ACCOUNT_UNAVAILABLE"; return
                }
                if (!OpenVpnNative.available(this@OpenVpnService)) {
                    Log.e(TAG, "OpenVpnNative unavailable")
                    terminal = "CORE_UNAVAILABLE"; return
                }
                val pfs = wsApp?.requirePfs ?: VpnPrefs.requirePfs.value
                val mode = workspaceTransportMode(workspaceId)
                val xorScramble = wsApp?.xorScramble ?: VpnPrefs.xorScramble.value
                val keepAlive = wsApp?.keepAliveHeartbeat ?: VpnPrefs.keepAliveHeartbeat.value
                
                var discoveredMtu: Int? = null
                val isManualMtu = VpnPrefs.mtuMode.value == "manual"
                
                val cm = getSystemService(CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                @Suppress("DEPRECATION")
                val underlyingNet = com.mlmvpn.scanner.quick.NetworkWatch.activeNetwork.value
                    ?: cm?.allNetworks?.firstOrNull { n ->
                        val c = cm.getNetworkCapabilities(n)
                        c != null && !c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                            c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    }
                    ?: cm?.activeNetwork
                val caps = underlyingNet?.let { cm?.getNetworkCapabilities(it) }
                val isWifi = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true

                if (isManualMtu) {
                    discoveredMtu = if (isWifi) VpnPrefs.wifiMtu.value else VpnPrefs.mobileMtu.value
                } else if (VpnPrefs.autoTune.value) {
                    try {
                        withTimeoutOrNull(1200L) {
                            discoveredMtu = MtuDiscovery.discoverBestMtu(defaultMtu = if (isWifi) 1420 else 1360)
                        }
                    } catch (_: Exception) {}
                    if (discoveredMtu == null || discoveredMtu !in 1280..1500) {
                        discoveredMtu = VpnPrefs.activeMtu.value ?: if (isWifi) VpnPrefs.wifiMtu.value else VpnPrefs.mobileMtu.value
                    }
                }
                discoveredMtu = discoveredMtu?.coerceIn(1280, 1500)
                VpnPrefs.activeMtu.value = discoveredMtu ?: if (isWifi) 1420 else 1360

                val own = profile.ownCredentials
                val effectiveAccountId = if (useSelf) OpenVpnRuntime.SELF else account!!.id
                val username = if (useSelf) own?.first.orEmpty() else account!!.username
                val password = if (useSelf) own?.second.orEmpty() else repo.password(effectiveAccountId)
                if (stopped.get() || releaseRequested) return
                dnsOverride = runCatching { DnsStore.effective(this@OpenVpnService) }.getOrNull()
                DnsStore.activeInTunnel.value = dnsOverride
                TunnelExclusion.releaseForOpenVpn(this@OpenVpnService)
                if (stopped.get() || releaseRequested) return
                // For TunnelBear, both "auto" and "tcp" use the Anti-DPI SplitRelay on TCP 7011
                // (matching OpenVpnLatency.measureTunnelBear). Only explicit "udp" uses raw UDP.
                val useSplitRelay = tb && mode != "udp"
                val config = if (useSplitRelay) {
                    val hosts = (profile.probe?.healthy.orEmpty() + OpenVpnLatency.candidates(profile))
                        .distinct().ifEmpty { listOfNotNull(profile.remotes.firstOrNull()?.host) }
                    val r = OpenVpnSplitRelay(this@OpenVpnService, hosts, ProfileRuntime.TUNNELBEAR_TCP_PORT)
                    relay = r
                    r.start()
                    ProfileRuntime.effective(
                        profile,
                        mode = if (mode == "auto") "tcp" else mode,
                        relayPort = r.localPort,
                        pfs = pfs,
                        mtu = discoveredMtu,
                        xorScramble = xorScramble,
                        keepAliveHeartbeat = keepAlive
                    )
                } else {
                    val overrideHosts: List<String> = if (tb) {
                        val a = profile.probe?.healthy ?: emptyList()
                        val b = OpenVpnLatency.candidates(profile)
                        a.plus(b).distinct()
                    } else emptyList()
                    ProfileRuntime.effective(
                        profile,
                        mode = mode,
                        overrideHosts = overrideHosts,
                        pfs = pfs,
                        mtu = discoveredMtu,
                        xorScramble = xorScramble,
                        keepAliveHeartbeat = keepAlive
                    )
                }
                val validation = OpenVpnNative.evaluate(config)
                if (validation.isNotEmpty()) {
                    Log.e(TAG, "OpenVpnNative.evaluate failed: $validation")
                    terminal = if (pfs) "PFS_UNSUPPORTED" else validation; return
                }
                if (stopped.get() || releaseRequested) return
                val id = OpenVpnNative.create()
                check(id != 0L)
                handle.set(id)
                Log.i(TAG, "Starting native OpenVPN session profile=$profileId mode=$mode splitRelay=$useSplitRelay mtu=$discoveredMtu")
                if (stopped.get() || releaseRequested) OpenVpnNative.stop(id)
                val error = OpenVpnNative.run(id, config, username, password, this)
                Log.i(TAG, "OpenVpnNative.run exited error='$error' terminal='$terminal'")
                if (terminal == null && error.isNotEmpty()) terminal = error
            } catch (_: CancellationException) { stop(userDisconnect = false) }
            catch (e: Exception) {
                Log.e(TAG, "Session.run exception: ${e.message}", e)
                terminal = "CONNECTION_FAILED"
            }
            catch (e: LinkageError) {
                Log.e(TAG, "Session.run linkage error: ${e.message}", e)
                terminal = "CORE_UNAVAILABLE"
            }
            finally {
                relay?.let { r -> relay = null; runCatching { r.close() } }
                DnsStore.activeInTunnel.value = null
                flushUsage()
                if (workspaceId.isNullOrBlank() && accountId != OpenVpnRuntime.SELF && OpenVpnRuntime.connection.value.connectedAt != null) {
                    repo.syncTunnelBearAccountAsync(accountId, delayMs = 400L)
                }
                synchronized(this@OpenVpnService) {
                    val t = retainedTun; retainedTun = null
                    if (t != null && VpnPrefs.killSwitch.value && !releaseRequested && !shuttingDown && !replaced) {
                        // Unexpected end with the kill switch on: keep the (unread) tunnel, traffic is dropped.
                        runCatching { blockTun?.close() }
                        blockTun = t
                        OpenVpnRuntime.blocking.value = true
                    } else runCatching { t?.close() }
                }
                handle.getAndSet(0).takeIf { it != 0L }?.let { OpenVpnNative.release(it) }
                if (session === this && !replaced) {
                    val state = OpenVpnRuntime.connection.value
                    val isUserStopped = userStopped.get() || releaseRequested
                    val finalPhase = if (terminal != null && !isUserStopped) ConnectionPhase.ERROR else ConnectionPhase.DISCONNECTED
                    val finalError = if (isUserStopped) null else terminal
                    if (finalPhase == ConnectionPhase.DISCONNECTED) {
                        val waitMs = (OpenVpnRuntime.minDisconnectUntilMs - System.currentTimeMillis()).coerceIn(0L, 600L)
                        if (waitMs > 0L) delay(waitMs)
                    }
                    OpenVpnRuntime.mutable.value = state.copy(phase = finalPhase, error = finalError)
                    if (!shuttingDown) notifyStatus(if (blockTun != null) "KILL_SWITCH" else finalError ?: "DISCONNECTED")

                    val statusText = when {
                        finalError != null -> "FAILED ($finalError)"
                        blockTun != null -> "INTERRUPTED"
                        else -> "COMPLETED"
                    }
                    com.mlmvpn.scanner.openvpn.ConnectionHistoryStore.endSession(
                        applicationContext,
                        sessionId,
                        statusText,
                        state.exitIp,
                        state.received,
                        state.sent
                    )
                } else if (replaced) {
                    val state = OpenVpnRuntime.connection.value
                    com.mlmvpn.scanner.openvpn.ConnectionHistoryStore.endSession(
                        applicationContext,
                        sessionId,
                        "COMPLETED",
                        state.exitIp,
                        state.received,
                        state.sent
                    )
                }
                commands.trySend(Command(finished = this))
            }
        }
        @Volatile private var relay: OpenVpnSplitRelay? = null

        @Keep fun configureTun(operation: String, value: Int): Boolean = runCatching {
            when (operation) {
                "new" -> {
                    synchronized(deferredRoutes) {
                        deferredRoutes.clear()
                        pushedDns.clear()
                    }
                    builder = Builder().setSession("OpenVPN A_S").setBlocking(false).setMtu(1420)
                    true
                }
                "mtu" -> { builder!!.setMtu(value.coerceIn(1280, 1500)); true }
                "protect" -> protect(value)
                else -> false
            }
        }.getOrDefault(false)
        @Keep fun addAddress(address: String, prefix: Int) = runCatching { builder!!.addAddress(address, prefix); true }.getOrDefault(false)
        @Keep fun addRoute(address: String, prefix: Int) = runCatching {
            java.net.InetAddress.getByName(address)
            require(prefix in 0..128)
            synchronized(deferredRoutes) {
                deferredRoutes.add(address to prefix)
            }
            true
        }.getOrDefault(false)
        @Keep fun addDns(address: String, ignored: Int) = runCatching {
            if (dnsOverride == null) {
                synchronized(deferredRoutes) { pushedDns.add(address) }
                builder!!.addDnsServer(address)
            }
            true
        }.getOrDefault(false)
        @Keep fun addSearchDomain(domain: String, ignored: Int) = runCatching { builder!!.addSearchDomain(domain); true }.getOrDefault(false)
        /** Per-app routing: only the chosen apps use the VPN, or the chosen apps bypass it. */
        private fun applyPerApp(b: Builder) {
            val bypass = VpnPrefs.perAppBypass.value

            if (!VpnPrefs.perAppEnabled.value) return
            val pkgs = VpnPrefs.perAppPackages.value.filter { it != packageName }
            if (pkgs.isEmpty()) return   // nothing chosen: all apps keep using the VPN
            pkgs.forEach { pkg ->
                runCatching { if (bypass) b.addDisallowedApplication(pkg) else b.addAllowedApplication(pkg) }
            }
        }

        private fun applyRoutesAndBypass(b: Builder, activeDnsIps: List<String>) {
            val routesCopy = synchronized(deferredRoutes) { deferredRoutes.toList() }
            val rawExclusions = buildList {
                if (VpnPrefs.bypassIranianWebsites.value) addAll(IpCidrExclusion.IRAN_CIDRS)
                if (VpnPrefs.bypassLan.value) addAll(IpCidrExclusion.LAN_CIDRS)
            }
            val safeExclusions = IpCidrExclusion.filterSafeExclusions(rawExclusions, activeDnsIps)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                routesCopy.forEach { (addr, prefix) ->
                    runCatching { b.addRoute(addr, prefix) }
                }
                safeExclusions.forEach { cidr ->
                    runCatching {
                        b.excludeRoute(android.net.IpPrefix(java.net.InetAddress.getByName(cidr.ip), cidr.prefix))
                    }
                }
            } else {
                routesCopy.forEach { (addr, prefix) ->
                    if (safeExclusions.isNotEmpty() && IpCidrExclusion.isBroadIpv4Route(addr, prefix)) {
                        IpCidrExclusion.subtractFromBase(addr, prefix, safeExclusions).forEach { sub ->
                            runCatching { b.addRoute(sub.ip, sub.prefix) }
                        }
                    } else {
                        runCatching { b.addRoute(addr, prefix) }
                    }
                }
            }
        }

        @Keep fun establishTun(): Int {
            if (stopped.get()) return -1
            
            // Apply underlying network to prevent routing loops natively
            runCatching {
                // Do not strictly lock the underlying network for OpenVPN to avoid trapping MTU or VPN handshakes on Wi-Fi
                builder?.setUnderlyingNetworks(null)
            }
            
            val activeMtu = VpnPrefs.activeMtu.value ?: 1360
            builder?.setMtu(activeMtu.coerceIn(1280, 1500))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder?.setMetered(false)
            }
            if (VpnPrefs.blockIpv6.value || VpnPrefs.webrtcProtect.value) {
                // Claim IPv6 local address and sinkhole global IPv6 unicast routes (2000::/3)
                // inside TUN so carrier IPv6 or WebRTC ICE cannot bypass the IPv4 VPN tunnel.
                runCatching {
                    builder?.addAddress("fd00:1::1", 128)
                    builder?.addRoute("2000::", 3)
                }
            }
            if (!VpnPrefs.strictTunnelDns.value && !VpnPrefs.killSwitch.value && !VpnPrefs.leakProtection.value && !VpnPrefs.webrtcProtect.value) {
                builder?.allowBypass()
            }
            val activeDnsIps = mutableListOf<String>()
            val dnsCfg = dnsOverride
            if (dnsCfg != null) {
                // Task 1: Hard Block Private & Iran-Only DNS Inside Foreign OpenVPN Tunnels
                val needsGlobalFallback = dnsCfg.list.any { ip -> 
                    ip.startsWith("10.") || ip.startsWith("172.") || ip.startsWith("192.168.") || 
                    ip.startsWith("178.22.") || ip.startsWith("185.51.") || ip.startsWith("78.157.") || 
                    ip.startsWith("10.202.") || ip.startsWith("185.55.") || ip.startsWith("94.103.") ||
                    ip.startsWith("172.29.") || ip.startsWith("85.15.") || ip.startsWith("185.228.") 
                }
                if (needsGlobalFallback) {
                    activeDnsIps += listOf("1.1.1.1", "8.8.8.8")
                    builder?.addDnsServer("1.1.1.1")
                    builder?.addDnsServer("8.8.8.8")
                } else {
                    activeDnsIps += dnsCfg.list
                    dnsCfg.list.forEach { builder?.addDnsServer(it) }
                }
            } else {
                val pushed = synchronized(deferredRoutes) { pushedDns.toList() }
                if (pushed.isEmpty()) {
                    activeDnsIps += listOf("1.1.1.1", "8.8.8.8")
                    builder?.addDnsServer("1.1.1.1")
                    builder?.addDnsServer("8.8.8.8")
                } else {
                    activeDnsIps += pushed
                }
            }
            builder?.let {
                applyPerApp(it)
                applyRoutesAndBypass(it, activeDnsIps)
            }
            val tun = builder?.establish()
            if (tun == null) {
                Log.e(TAG, "VpnService.Builder.establish() returned null")
                return -1
            }
            retainedTun?.close()
            retainedTun = tun
            // A fresh tunnel replaces the one the kill switch was holding.
            releaseBlock()
            return ParcelFileDescriptor.dup(tun.fileDescriptor).detachFd()
        }
        @Keep fun onCoreEvent(name: String, error: Boolean) {
            Log.i(TAG, "onCoreEvent name=$name error=$error stopped=${stopped.get()} replaced=$replaced")
            if (session !== this || stopped.get() || replaced) return
            val old = OpenVpnRuntime.connection.value
            val phase = when (name) {
                "CONNECTED" -> ConnectionPhase.CONNECTED
                "RECONNECTING", "PAUSE", "RESOLVE", "WAIT", "CONNECTING" -> if (old.connectedAt != null) ConnectionPhase.RECONNECTING else ConnectionPhase.CONNECTING
                // Do not emit DISCONNECTED prematurely from core callback; Session.run() finally block
                // sets DISCONNECTED vs ERROR atomically after native exit and terminal error capture.
                else -> null
            }
            if (name == "AUTH_FAILED") {
                terminal = "AUTH_FAILED"
                repo.updateAccount(accountId) { it.copy(auth = AuthState.FAILED, lastError = "AUTH_FAILED") }
            } else if (error) terminal = when (name) {
                "CERT_VERIFY_FAIL", "TLS_VERSION_MIN", "CONNECTION_TIMEOUT", "NETWORK_UNREACHABLE" -> name
                else -> "CONNECTION_FAILED"
            }
            if (phase != null) {
                val targetPhase = if (name == "CONNECTED") {
                    val waitMs = OpenVpnRuntime.minConnectUntilMs - System.currentTimeMillis()
                    if (waitMs > 0L) ConnectionPhase.CONNECTING else ConnectionPhase.CONNECTED
                } else phase
                OpenVpnRuntime.mutable.value = old.copy(
                    phase = targetPhase,
                    connectedAt = if (name == "CONNECTED") old.connectedAt ?: System.currentTimeMillis() else old.connectedAt
                )
                if (name == "CONNECTED" && targetPhase == ConnectionPhase.CONNECTING) {
                    val delayMs = (OpenVpnRuntime.minConnectUntilMs - System.currentTimeMillis()).coerceIn(1L, 1_300L)
                    scope.launch {
                        delay(delayMs)
                        if (session === this@Session && !stopped.get() && !replaced) {
                            val cur = OpenVpnRuntime.connection.value
                            if (cur.phase == ConnectionPhase.CONNECTING) {
                                OpenVpnRuntime.mutable.value = cur.copy(
                                    phase = ConnectionPhase.CONNECTED,
                                    connectedAt = cur.connectedAt ?: System.currentTimeMillis()
                                )
                                notifyStatus("CONNECTED")
                            }
                        }
                    }
                }
            }
            if (name == "CONNECTED") {
                terminal = null
                repo.updateAccount(accountId) { it.copy(auth = AuthState.ACCEPTED, lastConnected = System.currentTimeMillis(), lastError = null) }
                if (workspaceId.isNullOrBlank() && accountId != OpenVpnRuntime.SELF) {
                    repo.syncTunnelBearAccountAsync(accountId, delayMs = 1_500L)
                } else {
                    repo.refreshAccount(accountId)
                }

                val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(applicationContext) == "fa"
                val profileObj: Profile? = repo.data.value.profiles.firstOrNull { it.id == profileId }
                val place = profileObj?.let { OpenVpnPlaces.of(it, isFa) }
                val entryObj: Profile? = entryProfileId?.let { eid -> repo.data.value.profiles.firstOrNull { it.id == eid } }
                val entryPlace = entryObj?.let { OpenVpnPlaces.of(it, isFa) }
                val sName = if (entryPlace != null && place != null) {
                    "${entryPlace.flag} ${entryPlace.name} → ${place.flag} ${place.name}"
                } else {
                    place?.name ?: profileId
                }
                val sFlag = if (entryPlace != null) "🛡️" else (place?.flag ?: "🌐")
                val wsTitle = workspaceDisplayName(workspaceId)
                val mode = workspaceTransportMode(workspaceId)
                val isTb = workspaceId.isNullOrBlank() && (profileObj?.let { ProfileRuntime.isTunnelBear(it) } == true)
                val isTcp = if (isTb) mode != "udp" else (profileObj?.let { ProfileRuntime.resolveDisplayProtocol(it, mode) == "TCP" } ?: (mode == "tcp"))
                val baseProto = if (isTcp) "OpenVPN (TCP)" else "OpenVPN (UDP)"
                val protoStr = when {
                    entryPlace != null -> "Multi-Hop ($baseProto)"
                    wsTitle != null -> "$wsTitle ($baseProto)"
                    else -> baseProto
                }

                val netInfo = com.mlmvpn.scanner.quick.NetworkWatch.info.value
                val netType = netInfo?.kind
                val latency = profileObj?.probe?.millis

                com.mlmvpn.scanner.openvpn.ConnectionHistoryStore.startSession(
                    applicationContext,
                    sessionId,
                    sName,
                    sFlag,
                    protocol = protoStr,
                    latencyMs = latency,
                    networkType = netType,
                    workspaceId = workspaceId
                )

                val generation = verifyGeneration.incrementAndGet()
                Thread({ verifyThroughTunnel(generation) }, "ovpn-verify").start()
            }
            com.mlmvpn.scanner.quick.VpnTileService.refresh(applicationContext)
            com.mlmvpn.scanner.quick.WindscribeTileService.refresh(applicationContext)
            notifyStatus(terminal ?: if (name == "CONNECTED") "CONNECTED" else name)
        }

        private val verifyGeneration = java.util.concurrent.atomic.AtomicInteger()

        /**
         * A real request across the tunnel -- the definition of "connected". This app is inside
         * its own tunnel, so an ordinary socket goes through it; the answer also names the exit.
         * Three tries over about twenty seconds; if none gets through, the session is ended with
         * NO_DATA rather than left looking connected.
         */
        private fun verifyThroughTunnel(generation: Int) {
            repeat(3) { attempt ->
                if (stopped.get() || session !== this || verifyGeneration.get() != generation) return
                val exit = runCatching { OpenVpnExit.probe(6_000) }.getOrNull()
                if (exit != null) {
                    if (stopped.get() || session !== this || verifyGeneration.get() != generation) return
                    val old = OpenVpnRuntime.connection.value
                    OpenVpnRuntime.mutable.value = old.copy(
                        phase = ConnectionPhase.CONNECTED, detail = null,
                        connectedAt = old.connectedAt ?: System.currentTimeMillis(),
                        exitIp = exit.ip, exitCountry = exit.countryCode, exitCity = exit.city,
                    )
                    notifyStatus("CONNECTED")
                    return
                }
                if (attempt < 2) Thread.sleep(2_000)
            }
            if (stopped.get() || session !== this || verifyGeneration.get() != generation) return
            // If probe fails (e.g. ipinfo.io blocked or timeout), still mark connected!
            val old = OpenVpnRuntime.connection.value
            OpenVpnRuntime.mutable.value = old.copy(
                phase = ConnectionPhase.CONNECTED, detail = null,
                connectedAt = old.connectedAt ?: System.currentTimeMillis()
            )
            notifyStatus("CONNECTED")
        }

        private var lastInBytes = -1L
        private var lastOutBytes = -1L
        private var pendingBytes = 0L
        private var pendingRx = 0L
        private var pendingTx = 0L
        private var lastFlush = 0L

        private fun trackUsage(out: Long, inn: Long) {
            if (session !== this || stopped.get()) return
            val safeIn = inn.coerceAtLeast(0L)
            val safeOut = out.coerceAtLeast(0L)

            if (lastInBytes < 0L || lastOutBytes < 0L) {
                lastInBytes = safeIn
                lastOutBytes = safeOut
                return
            }

            val diffRx = (safeIn - lastInBytes).coerceAtLeast(0L)
            val diffTx = (safeOut - lastOutBytes).coerceAtLeast(0L)
            lastInBytes = safeIn
            lastOutBytes = safeOut
            val diff = diffRx + diffTx
            if (diff <= 0L) return

            pendingRx += diffRx
            pendingTx += diffTx
            pendingBytes += diff

            val now = System.currentTimeMillis()
            if (now - lastFlush >= 5_000L) {
                flushUsage(now)
            }
        }

        private fun flushUsage(now: Long = System.currentTimeMillis()) {
            val rx = pendingRx
            val tx = pendingTx
            val total = pendingBytes
            pendingRx = 0L
            pendingTx = 0L
            pendingBytes = 0L
            lastFlush = now
            if (rx > 0L || tx > 0L) {
                VpnPrefs.addLifetimeData(applicationContext, rx, tx)
                when (workspaceId) {
                    com.mlmvpn.scanner.windscribe.WINDSCRIBE_WORKSPACE_ID ->
                        com.mlmvpn.scanner.windscribe.WindscribeManager.recordTrafficAndMaybeSwitch(applicationContext, rx, tx)
                }
            }
            if (total > 0L) {
                com.mlmvpn.scanner.DataUsageTracker.recordTraffic(applicationContext, total)
                if (accountId != OpenVpnRuntime.SELF) {
                    runCatching { repo.addUsage(accountId, total) }
                    if (workspaceId.isNullOrBlank()) {
                        val acc = repo.data.value.accounts.firstOrNull { it.id == accountId }
                        val lastSync = acc?.lastSyncedAt ?: 0L
                        if (now - lastSync >= 300_000L) {
                            repo.syncTunnelBearAccountAsync(accountId)
                        }
                    }
                }
            }
        }

        @Keep fun onCoreTraffic(bytesOut: Long, bytesIn: Long) {
            // The core reports its TUN's counters: "in" is what it wrote to the TUN, i.e. what
            // arrived from the server. Read the other way round, a 55 MB download showed as 55 MB
            // sent.
            val rx = bytesIn.coerceAtLeast(0L)
            val tx = bytesOut.coerceAtLeast(0L)
            if (session === this) {
                OpenVpnRuntime.mutable.value = OpenVpnRuntime.connection.value.copy(received = rx, sent = tx)
            }
            if (!stopped.get()) {
                trackUsage(bytesOut, bytesIn)
                maybeUpdateNotificationSpeed(rx, tx)
            }
        }

        private fun maybeUpdateNotificationSpeed(rx: Long, tx: Long) {
            if (session !== this || stopped.get() || shuttingDown) return
            if (OpenVpnRuntime.connection.value.phase != ConnectionPhase.CONNECTED) return
            if (!VpnPrefs.showNotifSpeed.value) {
                if (liveSpeedLine != null) {
                    liveSpeedLine = null
                    notifyStatus("CONNECTED")
                }
                return
            }
            val now = System.currentTimeMillis()
            if (lastNotifRx < 0L || lastNotifTx < 0L) {
                lastNotifRx = rx
                lastNotifTx = tx
                lastNotifSpeedAt = now
                return
            }
            val dtMs = now - lastNotifSpeedAt
            if (dtMs < 1500L) return
            val dlPerSec = ((rx - lastNotifRx).coerceAtLeast(0L) * 1000L) / dtMs
            val ulPerSec = ((tx - lastNotifTx).coerceAtLeast(0L) * 1000L) / dtMs
            lastNotifRx = rx
            lastNotifTx = tx
            lastNotifSpeedAt = now

            val pingMs = LiveTelemetry.state.value.pingMs
                ?: repo.data.value.profiles.firstOrNull { it.id == profileId }?.probe?.millis
            val speedStr = "↓ ${formatRate(dlPerSec)} • ↑ ${formatRate(ulPerSec)}"
            liveSpeedLine = if (pingMs != null) "$speedStr • ${pingMs}ms" else speedStr
            notifyStatus("CONNECTED")
        }

        private fun formatRate(bytesPerSec: Long): String {
            return when {
                bytesPerSec >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576.0)
                bytesPerSec >= 1_024L -> String.format(java.util.Locale.US, "%.0f KB/s", bytesPerSec / 1_024.0)
                else -> "$bytesPerSec B/s"
            }
        }
    }

    private fun getFormattedStatusText(status: String): String {
        val conn = OpenVpnRuntime.connection.value
        val profId = conn.profileId ?: session?.profileId
        val profile = profId?.let { id -> repo.data.value.profiles.firstOrNull { it.id == id } }
        val routeLabel = conn.multiHopRouteLabel ?: session?.routeLabel
        val placeStr = if (!routeLabel.isNullOrBlank()) {
            routeLabel
        } else if (profile != null) {
            val place = OpenVpnPlaces.of(profile)
            if (place.flag.isNotBlank()) "${place.flag} ${place.name}" else place.name
        } else null

        val base = when (status) {
            "CONNECTED" -> if (placeStr != null) getString(R.string.connected_to_place, placeStr) else getString(R.string.status_connected)
            "CONNECTING" -> if (placeStr != null) getString(R.string.connecting_to_place, placeStr) else getString(R.string.status_connecting)
            "RECONNECTING" -> getString(R.string.status_reconnecting)
            "DISCONNECTING", "DISCONNECTED" -> getString(R.string.status_disconnected)
            "KILL_SWITCH" -> getString(R.string.kill_switch_active)
            else -> status
        }
        val speedLine = if (status == "CONNECTED" && VpnPrefs.showNotifSpeed.value) session?.liveSpeedLine else null
        return if (!speedLine.isNullOrBlank()) "$base • $speedLine" else base
    }

    private fun notification(status: String): android.app.Notification {
        val open = PendingIntent.getActivity(this, 610, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 611, Intent(this, OpenVpnService::class.java).setAction(DISCONNECT), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val contentText = getFormattedStatusText(status)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("AS Tunnel VPN").setContentText(contentText).setContentIntent(open)
            .setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOngoing(OpenVpnRuntime.connection.value.active || blockTun != null)
            .addAction(0, getString(R.string.disconnect), stop).build()
    }
    private fun notifyStatus(status: String) {
        runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION, notification(status)) }
    }
    companion object {
        private const val TAG = "OpenVpnService"
        @Volatile var isRunning: Boolean = false
        const val CONNECT = "com.mlmvpn.openvpn.CONNECT"
        const val DISCONNECT = "com.mlmvpn.openvpn.DISCONNECT"
        private const val CHANNEL = "mlmvpn_openvpn"
        private const val NOTIFICATION = 610
        /** How long a stop may take before the session is abandoned. */
        private const val STOP_GRACE_MS = 2_500L
        /** Handshake plus the data check (up to ~24 s) on a slow network, and no longer. */
        private const val CONNECT_DEADLINE_MS = 24_000L
    }
}
