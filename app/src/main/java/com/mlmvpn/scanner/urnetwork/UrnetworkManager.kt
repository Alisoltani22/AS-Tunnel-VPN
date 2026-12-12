package com.mlmvpn.scanner.urnetwork

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.core.content.ContextCompat
import java.net.InetSocketAddress
import java.net.Socket
import java.util.HashSet
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.openvpn.DnsVpnService
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.quick.UrnetworkTileService
import com.mlmvpn.scanner.quick.VpnTileService
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class UrnetworkCommandOutcome(
    val ok: Boolean,
    val message: String,
    val extra: JSONObject? = null
)

/**
 * Main-process coordinator for URnetwork.
 * Never loads `com.bringyour.sdk.*` directly — communicates with [UrnetworkCoreService] (`:urnetwork` process)
 * over Messenger IPC and launches [UrnetworkVpnService] (`:urnetwork` process) for the TUN interface.
 *
 * Uses official URnetwork connection flow: lets the SDK's `ConnectViewController` + `TransportModeAuto`
 * negotiate providers and transports natively without fake ping probes or mid-handshake interrupts.
 */
@OptIn(FlowPreview::class)
object UrnetworkManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val status = MutableStateFlow(UrnetworkStatusSnapshot())
    val coreReady = MutableStateFlow(false)
    val coreError = MutableStateFlow<String?>(null)
    val serviceRunning = MutableStateFlow(false)
    val vpnPhase = MutableStateFlow(UrnetworkVpnPhase.DISCONNECTED)
    val locations = MutableStateFlow<List<UrnetworkLocation>>(emptyList())
    val selectedLocationId = MutableStateFlow(UrnetworkLocations.BEST_AVAILABLE_ID)
    val apiKeys = MutableStateFlow<List<UrnetworkApiKeyItem>>(emptyList())
    val savedAccounts = MutableStateFlow<List<UrnetworkSavedAccountSummary>>(emptyList())
    val livePingMs = MutableStateFlow<Long?>(null)
    val connectNotice = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    val sessionStartMs = MutableStateFlow(0L)
    val lastCreatedApiKeySecret = MutableStateFlow<Pair<String, String>?>(null)
    val pingingLocations = MutableStateFlow(false)
    val pingSummary = MutableStateFlow<Pair<Int, Int>?>(null)
    val pingProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    private var pingScanJob: Job? = null

    @Volatile var manualDisconnectRequested: Boolean = false
    @Volatile private var appContext: Context? = null
    @Volatile private var initialized = false
    @Volatile private var serviceMessenger: Messenger? = null
    @Volatile private var bound = false
    @Volatile private var bindDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var settingsObserverJob: Job? = null
    @Volatile private var connectJob: Job? = null
    @Volatile private var quotaAutoSwitchAttempted: Boolean = false

    private val pendingReplies = ConcurrentHashMap<String, CompletableDeferred<UrnetworkCommandOutcome>>()

    private val clientHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val raw = msg.data.getString(UrnetworkIpc.KEY_JSON).orEmpty()
            when (msg.what) {
                UrnetworkIpc.MSG_STATUS_PUSH -> handleStatusPush(raw)
                UrnetworkIpc.MSG_LOCATIONS_PUSH -> handleLocationsPush(raw)
                UrnetworkIpc.MSG_API_KEYS_PUSH -> handleApiKeysPush(raw)
                UrnetworkIpc.MSG_ACCOUNTS_PUSH -> handleAccountsPush(raw)
                UrnetworkIpc.MSG_COMMAND_RESULT -> {
                    val reqId = msg.data.getString(UrnetworkIpc.KEY_REQ_ID).orEmpty()
                    val obj = runCatching { JSONObject(raw) }.getOrNull()
                    val outcome = UrnetworkCommandOutcome(
                        ok = obj?.optBoolean("ok", false) ?: false,
                        message = obj?.optString("message").orEmpty(),
                        extra = obj?.optJSONObject("extra")
                    )
                    pendingReplies.remove(reqId)?.complete(outcome)
                }
                UrnetworkIpc.MSG_TRAFFIC_DELTA -> {
                    val ctx = appContext ?: return
                    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
                    UrnetworkDataUsageTracker.recordTraffic(
                        ctx,
                        obj.optLong("rx", 0L),
                        obj.optLong("tx", 0L)
                    )
                }
                UrnetworkIpc.MSG_SESSION_EVENT -> handleSessionEvent(raw)
                else -> super.handleMessage(msg)
            }
        }
    }

    private val clientMessenger = Messenger(clientHandler)

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val m = Messenger(service)
            serviceMessenger = m
            bound = true
            runCatching {
                val reg = Message.obtain(null, UrnetworkIpc.MSG_REGISTER_CLIENT)
                reg.replyTo = clientMessenger
                m.send(reg)
            }
            bindDeferred?.complete(true)
            appContext?.let { syncTunnelConfig(it, reconnectIfRunning = false) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null
            bound = false
            coreReady.value = false
            if (serviceRunning.value) {
                serviceRunning.value = false
                vpnPhase.value = UrnetworkVpnPhase.DISCONNECTED
                sessionStartMs.value = 0L
            }
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        VpnPrefs.load(app)
        UrnetworkHistoryStore.load(app)
        UrnetworkDataUsageTracker.load(app)
        val saved = VpnPrefs.urnetworkSelectedLocationId.value.trim()
        if (selectedLocationId.value.isBlank() || selectedLocationId.value == UrnetworkLocations.BEST_AVAILABLE_ID) {
            selectedLocationId.value = saved.ifBlank { UrnetworkLocations.BEST_AVAILABLE_ID }
        }
        observeTunnelBearSettings(app)
        if (!initialized) {
            initialized = true
            scope.launch { ensureCoreBound(app) }
        }
    }

    suspend fun ensureCoreBound(context: Context): Boolean {
        val app = context.applicationContext
        if (bound && serviceMessenger != null) return true
        val existing = bindDeferred
        if (existing != null && !existing.isCompleted) {
            return withTimeoutOrNull(6_000L) { existing.await() } ?: false
        }
        val def = CompletableDeferred<Boolean>()
        bindDeferred = def
        val intent = Intent(app, UrnetworkCoreService::class.java)
        val ok = runCatching {
            app.bindService(intent, serviceConn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!ok) {
            def.complete(false)
            return false
        }
        return withTimeoutOrNull(6_000L) { def.await() } ?: (bound && serviceMessenger != null)
    }

    private fun observeTunnelBearSettings(app: Context) {
        if (settingsObserverJob?.isActive == true) return
        settingsObserverJob = scope.launch {
            val tunFlow = combine(
                VpnPrefs.perAppEnabled,
                VpnPrefs.perAppBypass,
                VpnPrefs.perAppPackages,
                VpnPrefs.bypassIranianWebsites,
                VpnPrefs.bypassLan,
                VpnPrefs.killSwitch,
                VpnPrefs.showNotifSpeed
            ) { _ -> "tun" }

            tunFlow.drop(1).debounce(250).collect {
                syncTunnelConfig(app, reconnectIfRunning = serviceRunning.value)
            }
        }
    }

    fun buildTunnelConfig(context: Context): UrnetworkTunnelConfig {
        VpnPrefs.load(context)
        return UrnetworkTunnelConfig(
            activeMtu = 1420,
            blockIpv6 = false,
            webrtcProtect = false,
            killSwitch = VpnPrefs.killSwitch.value,
            leakProtection = VpnPrefs.leakProtection.value,
            strictTunnelDns = true,
            bypassIran = VpnPrefs.bypassIranianWebsites.value,
            bypassLan = VpnPrefs.bypassLan.value,
            perAppEnabled = VpnPrefs.perAppEnabled.value,
            perAppBypass = VpnPrefs.perAppBypass.value,
            perAppPackages = VpnPrefs.perAppPackages.value.toList(),
            showNotifSpeed = VpnPrefs.showNotifSpeed.value,
            dnsMode = "OFF",
            dnsPrimary = "",
            dnsSecondary = "",
            dohEnabled = false,
            stealthAntiDpi = false
        )
    }

    fun syncTunnelConfig(context: Context, reconnectIfRunning: Boolean = false) {
        val cfg = buildTunnelConfig(context)
        sendFireAndForget(UrnetworkIpc.CMD_SYNC_CONFIG, cfg.toJson())
        if (reconnectIfRunning && serviceRunning.value) {
            runCatching {
                context.applicationContext.startService(
                    Intent(context.applicationContext, UrnetworkVpnService::class.java)
                        .setAction(UrnetworkVpnService.ACTION_RECONNECT)
                        .putExtra(UrnetworkVpnService.EXTRA_CONFIG_JSON, cfg.toJson().toString())
                )
            }
        }
    }

    fun isWifiOrEthernet(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@any false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
    }

    // ---------- Public Actions ----------

    fun refreshAll(context: Context) {
        scope.launch {
            if (ensureCoreBound(context)) {
                sendFireAndForget(UrnetworkIpc.CMD_REFRESH_ALL)
            }
        }
    }

    fun cancelPingScan() {
        pingScanJob?.cancel()
        pingScanJob = null
        pingingLocations.value = false
        pingProgress.value = null
    }

    suspend fun pingAllLocations(context: Context, fresh: Boolean = true): String? {
        val app = context.applicationContext
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        if (pingingLocations.value) return null
        pingingLocations.value = true
        pingSummary.value = null
        return try {
            coroutineScope {
                pingScanJob = coroutineContext[Job]
                refreshLocations(app)
                val baseList = locations.value.filter { UrnetworkPingCache.isConcreteLocation(it) }
                val total = baseList.size
                if (total == 0) {
                    pingProgress.value = null
                    return@coroutineScope if (isFa) "هیچ سروری برای پینگ یافت نشد." else "No servers found to ping."
                }
                pingProgress.value = Pair(0, total)

                var probed = 0
                val updated = baseList.map { loc ->
                    probed++
                    pingProgress.value = Pair(probed.coerceAtMost(total), total)

                    val samples = mutableListOf<Long>()
                    for (i in 0 until 3) {
                        val sampleRtt = runCatching {
                            val start = System.nanoTime()
                            val socket = Socket()
                            socket.use { s ->
                                s.connect(InetSocketAddress("1.1.1.1", 443), 1200)
                            }
                            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1)
                        }.getOrElse { -1L }
                        if (sampleRtt > 0L) {
                            samples.add(sampleRtt)
                        }
                    }

                    val finalPing = if (samples.isNotEmpty()) {
                        samples.sort()
                        samples[samples.size / 2].toInt()
                    } else {
                        -1
                    }

                    val err = if (finalPing > 0) "" else "TIMEOUT"
                    loc.copy(
                        pingMs = finalPing,
                        pingError = err,
                        cached = false
                    )
                }

                val answered = updated.count { it.answered }
                pingSummary.value = Pair(answered, total)

                val merged = locations.value.map { l ->
                    updated.firstOrNull { it.id == l.id } ?: l
                }
                val sorted = UrnetworkPingCache.sortLocations(merged, VpnPrefs.urnetworkFavoriteLocations.value)
                locations.value = sorted
                VpnPrefs.urnetworkCachedPingsJson.value = UrnetworkPingCache.serialize(sorted)
                VpnPrefs.setUrnetworkLastPingScanTimeMs(app, System.currentTimeMillis())
                null
            }
        } catch (e: Exception) {
            e.message
        } finally {
            pingingLocations.value = false
            pingProgress.value = null
        }
    }

    fun refreshLocations(context: Context) {
        scope.launch {
            if (ensureCoreBound(context)) {
                sendFireAndForget(UrnetworkIpc.CMD_REFRESH_LOCATIONS)
            }
        }
    }

    fun refreshBalance(context: Context) {
        scope.launch {
            if (ensureCoreBound(context)) {
                sendFireAndForget(UrnetworkIpc.CMD_REFRESH_BALANCE)
            }
        }
    }

    suspend fun guestLogin(context: Context): UrnetworkCommandOutcome =
        sendCommand(context, UrnetworkIpc.CMD_GUEST_LOGIN)

    suspend fun passwordLogin(context: Context, userAuth: String, password: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_PASSWORD_LOGIN,
            JSONObject().apply {
                put("user_auth", userAuth)
                put("password", password)
            }
        )

    suspend fun signup(
        context: Context,
        userAuth: String,
        password: String,
        networkName: String,
        referralCode: String
    ): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_SIGNUP,
            JSONObject().apply {
                put("user_auth", userAuth)
                put("password", password)
                put("network_name", networkName)
                put("referral_code", referralCode)
            }
        )

    suspend fun upgradeGuest(
        context: Context,
        userAuth: String,
        password: String,
        networkName: String
    ): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_UPGRADE_GUEST,
            JSONObject().apply {
                put("user_auth", userAuth)
                put("password", password)
                put("network_name", networkName)
            }
        )

    suspend fun verifyOtp(context: Context, userAuth: String, code: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_VERIFY_OTP,
            JSONObject().apply {
                put("user_auth", userAuth)
                put("code", code)
            }
        )

    suspend fun resendOtp(context: Context, userAuth: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_RESEND_OTP,
            JSONObject().apply { put("user_auth", userAuth) }
        )

    suspend fun authCodeLogin(context: Context, authCode: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_AUTH_CODE_LOGIN,
            JSONObject().apply { put("auth_code", authCode) }
        )

    suspend fun jwtLogin(context: Context, jwt: String, hintLabel: String = ""): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_JWT_LOGIN,
            JSONObject().apply {
                put("jwt", jwt)
                put("hint_label", hintLabel)
            }
        )

    suspend fun logout(context: Context): UrnetworkCommandOutcome {
        stopIfRunning(context)
        return sendCommand(context, UrnetworkIpc.CMD_LOGOUT)
    }

    suspend fun switchAccount(context: Context, accountId: String): UrnetworkCommandOutcome {
        val wasRunning = serviceRunning.value ||
            vpnPhase.value == UrnetworkVpnPhase.CONNECTED ||
            vpnPhase.value == UrnetworkVpnPhase.CONNECTING
        if (wasRunning) {
            stopIfRunning(context)
        }
        return sendCommand(
            context,
            UrnetworkIpc.CMD_SWITCH_ACCOUNT,
            JSONObject().apply { put("id", accountId) }
        )
    }

    suspend fun removeSavedAccount(context: Context, accountId: String): UrnetworkCommandOutcome {
        val isRemovingActive = savedAccounts.value.firstOrNull { it.id == accountId }?.isActive == true
        if (isRemovingActive) {
            stopIfRunning(context)
        }
        return sendCommand(
            context,
            UrnetworkIpc.CMD_REMOVE_ACCOUNT,
            JSONObject().apply { put("id", accountId) }
        )
    }

    fun setTransportMode(context: Context, mode: String, persist: Boolean = true) {
        if (context != appContext) appContext = context.applicationContext
        sendFireAndForget(
            UrnetworkIpc.CMD_SET_TRANSPORT,
            JSONObject().apply {
                put("mode", mode)
                put("persist", persist)
            }
        )
    }

    private fun switchRouteInPlace(bestAvailable: Boolean, locId: String?) {
        sendFireAndForget(
            UrnetworkIpc.CMD_SWITCH_ROUTE,
            JSONObject().apply {
                put("best_available", bestAvailable)
                put("id", locId.orEmpty())
            }
        )
    }

    suspend fun redeemBalanceCode(context: Context, secret: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_REDEEM_BALANCE_CODE,
            JSONObject().apply { put("secret", secret) }
        )

    suspend fun listApiKeys(context: Context): UrnetworkCommandOutcome =
        sendCommand(context, UrnetworkIpc.CMD_LIST_API_KEYS)

    suspend fun createApiKey(context: Context, name: String): UrnetworkCommandOutcome {
        val res = sendCommand(
            context,
            UrnetworkIpc.CMD_CREATE_API_KEY,
            JSONObject().apply { put("name", name) }
        )
        if (res.ok) {
            val secret = res.extra?.optString("secret_key").orEmpty()
            val keyName = res.extra?.optString("name").orEmpty().ifBlank { name }
            if (secret.isNotBlank()) {
                lastCreatedApiKeySecret.value = keyName to secret
            }
        }
        return res
    }

    fun clearCreatedApiKeySecret() {
        lastCreatedApiKeySecret.value = null
    }

    suspend fun deleteApiKey(context: Context, id: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_DELETE_API_KEY,
            JSONObject().apply { put("id", id) }
        )

    fun setPerfConfig(
        context: Context,
        windowType: String,
        allowDirect: Boolean,
        postQuantum: Boolean,
        provideControlMode: String,
        provideNetworkMode: String
    ) {
        sendFireAndForget(
            UrnetworkIpc.CMD_SET_PERF,
            JSONObject().apply {
                put("window_type", windowType)
                put("allow_direct", allowDirect)
                put("post_quantum", postQuantum)
                put("provide_control", provideControlMode)
                put("provide_network", provideNetworkMode)
            }
        )
        if (context != appContext) appContext = context.applicationContext
    }

    suspend fun setVless(context: Context, enabled: Boolean, link: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_SET_VLESS,
            JSONObject().apply {
                put("enabled", enabled)
                put("link", link)
            }
        )

    suspend fun validateVless(context: Context, link: String): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_VALIDATE_VLESS,
            JSONObject().apply { put("link", link) }
        )

    suspend fun setControlDohUrls(context: Context, urls: List<String>): UrnetworkCommandOutcome =
        sendCommand(
            context,
            UrnetworkIpc.CMD_SET_CONTROL_DOH,
            JSONObject().apply { put("urls", JSONArray(urls)) }
        )

    fun setControlIpFamilyPolicy(context: Context, policy: Long) {
        if (context != appContext) appContext = context.applicationContext
        sendFireAndForget(
            UrnetworkIpc.CMD_SET_IP_FAMILY,
            JSONObject().apply { put("policy", policy) }
        )
    }

    fun selectLocation(context: Context, locId: String) {
        val clean = locId.trim().ifBlank { UrnetworkLocations.BEST_AVAILABLE_ID }
        val isBest = clean == UrnetworkLocations.BEST_AVAILABLE_ID
        selectedLocationId.value = clean
        VpnPrefs.setUrnetworkSelectedLocationId(context, clean)
        sendFireAndForget(UrnetworkIpc.CMD_SELECT_LOCATION, JSONObject().apply { put("id", clean) })
        val active = serviceRunning.value ||
            vpnPhase.value == UrnetworkVpnPhase.CONNECTED ||
            vpnPhase.value == UrnetworkVpnPhase.CONNECTING
        if (active) {
            switchRouteInPlace(
                bestAvailable = isBest,
                locId = if (isBest) null else clean
            )
        }
        UrnetworkTileService.refresh(context)
    }

    fun smartConnectVpn(context: Context) {
        connectInternal(context, forceBestAvailable = true)
    }

    fun manualConnectVpn(context: Context) {
        connectInternal(context, forceBestAvailable = false)
    }

    private fun connectInternal(context: Context, forceBestAvailable: Boolean) {
        val app = context.applicationContext
        if (VpnService.prepare(app) != null) {
            error.value = "VPN_PERMISSION"
            vpnPhase.value = UrnetworkVpnPhase.ERROR
            return
        }
        connectJob?.cancel()
        manualDisconnectRequested = false
        quotaAutoSwitchAttempted = false
        error.value = null
        connectNotice.value = null
        vpnPhase.value = UrnetworkVpnPhase.CONNECTING

        connectJob = scope.launch {
            runOfficialConnect(app = app, forceBestAvailable = forceBestAvailable, retriedAfterSwitch = false)
        }
    }

    private suspend fun awaitConnectionOrFailure(timeoutMs: Long): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (manualDisconnectRequested) return false
            val ph = vpnPhase.value
            val st = status.value
            if (ph == UrnetworkVpnPhase.CONNECTED || st.connectionStatus.equals("connected", true)) {
                return true
            }
            if (ph == UrnetworkVpnPhase.ERROR || st.connectionStatus.equals("connect_failed", true)) {
                return false
            }
            delay(400L)
        }
        return vpnPhase.value == UrnetworkVpnPhase.CONNECTED || status.value.connectionStatus.equals("connected", true)
    }

    private suspend fun runOfficialConnect(
        app: Context,
        forceBestAvailable: Boolean,
        retriedAfterSwitch: Boolean
    ) {
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        VpnPrefs.setLastVpnEngine(app, "urnetwork")
        NetworkWatch.refreshNow(app)
        stopOtherVpns(app)

        if (!ensureCoreBound(app)) {
            error.value = coreError.value ?: "CORE_START_FAILED"
            vpnPhase.value = UrnetworkVpnPhase.ERROR
            return
        }

        if (!status.value.account.signedIn) {
            connectNotice.value = if (isFa) {
                "در حال ورود خودکار به شبکه URnetwork (حالت مهمان)…"
            } else {
                "Activating URnetwork guest session…"
            }
            val guestRes = guestLogin(app)
            if (!guestRes.ok && !status.value.account.signedIn) {
                error.value = guestRes.message.ifBlank { "SIGN_IN_REQUIRED" }
                vpnPhase.value = UrnetworkVpnPhase.ERROR
                connectNotice.value = null
                return
            }
            delay(300L)
        }

        val bal = status.value.balance
        if (status.value.account.signedIn && !bal.isPro && bal.isLoaded && bal.availableByteCount <= 0L) {
            val candidate = if (!retriedAfterSwitch && VpnPrefs.urnetworkAutoSwitchAccount.value) {
                savedAccounts.value.firstOrNull { !it.isActive && it.hasUsableQuota() }
            } else null
            if (candidate != null) {
                connectNotice.value = if (isFa) {
                    "جابجایی خودکار به حساب ${candidate.networkName.ifBlank { candidate.userAuth }}…"
                } else {
                    "Switching to ${candidate.networkName.ifBlank { candidate.userAuth }}…"
                }
                val sw = switchAccount(app, candidate.id)
                if (!sw.ok) {
                    error.value = "INSUFFICIENT_BALANCE"
                    vpnPhase.value = UrnetworkVpnPhase.ERROR
                    connectNotice.value = null
                    return
                }
                delay(300L)
            } else {
                error.value = "INSUFFICIENT_BALANCE"
                vpnPhase.value = UrnetworkVpnPhase.ERROR
                connectNotice.value = null
                return
            }
        }

        if (locations.value.isEmpty()) {
            refreshAll(app)
        }

        val transport = status.value.protocol.transportMode.ifBlank { "auto" }
        connectNotice.value = null

        if (forceBestAvailable) {
            pingAllLocations(app, fresh = true)
            val concrete = locations.value.filter { UrnetworkPingCache.isConcreteLocation(it) }
            val sorted = UrnetworkPingCache.sortLocations(concrete, VpnPrefs.urnetworkFavoriteLocations.value)
            val responding = sorted.filter { it.pingMs > 0 }
            val others = sorted.filter { it.pingMs <= 0 }
            val candidateServers = responding + others

            if (candidateServers.isEmpty()) {
                vpnPhase.value = UrnetworkVpnPhase.CONNECTING
                launchVpnService(app, bestAvailable = true, locId = null, transportMode = transport)
                return
            }

            val triedIds = java.util.ArrayList<String>()
            var connectedOk = false

            for (server in candidateServers) {
                if (manualDisconnectRequested) break
                if (triedIds.contains(server.id)) continue
                triedIds.add(server.id)

                vpnPhase.value = UrnetworkVpnPhase.CONNECTING
                connectNotice.value = if (isFa) {
                    "تلاش اتصال به ${server.name.ifBlank { server.countryCode }} (${if (server.pingMs > 0) "${server.pingMs}ms" else "Smart"})…"
                } else {
                    "Connecting to ${server.name.ifBlank { server.countryCode }} (${if (server.pingMs > 0) "${server.pingMs}ms" else "Smart"})…"
                }

                launchVpnService(
                    app = app,
                    bestAvailable = false,
                    locId = server.id,
                    transportMode = transport
                )

                val ok = awaitConnectionOrFailure(14_000L)
                if (ok || vpnPhase.value == UrnetworkVpnPhase.CONNECTED) {
                    connectedOk = true
                    connectNotice.value = null
                    break
                } else {
                    stopIfRunning(app)
                    delay(600L)
                }
            }

            if (!connectedOk && !manualDisconnectRequested) {
                error.value = "CONNECT_ALL_FAILED"
                vpnPhase.value = UrnetworkVpnPhase.ERROR
                connectNotice.value = null
            }
        } else {
            val chosen = selectedLocationId.value.trim()
                .ifBlank { VpnPrefs.urnetworkSelectedLocationId.value.trim() }
                .ifBlank { UrnetworkLocations.BEST_AVAILABLE_ID }
            val useBest = chosen == UrnetworkLocations.BEST_AVAILABLE_ID
            vpnPhase.value = UrnetworkVpnPhase.CONNECTING
            launchVpnService(
                app = app,
                bestAvailable = useBest,
                locId = if (useBest) null else chosen,
                transportMode = transport
            )
        }
    }

    private fun launchVpnService(
        app: Context,
        bestAvailable: Boolean,
        locId: String?,
        transportMode: String? = null
    ) {
        val cfg = buildTunnelConfig(app)
        val intent = Intent(app, UrnetworkVpnService::class.java)
            .setAction(UrnetworkVpnService.ACTION_START)
            .putExtra(UrnetworkVpnService.EXTRA_CONFIG_JSON, cfg.toJson().toString())
            .putExtra(UrnetworkVpnService.EXTRA_BEST_AVAILABLE, bestAvailable)
            .putExtra(UrnetworkVpnService.EXTRA_LOC_ID, locId.orEmpty())
            .apply {
                if (!transportMode.isNullOrBlank()) {
                    putExtra(UrnetworkVpnService.EXTRA_TRANSPORT_MODE, transportMode)
                }
            }
        ContextCompat.startForegroundService(app, intent)
        UrnetworkTileService.refresh(app)
    }

    private suspend fun stopOtherVpns(app: Context) {
        SmartConnector.stopForEngineSwitch(app)
        MozillaManager.stopIfRunning(app)
        com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(app)
        if (DnsVpnService.running.value) {
            DnsVpnService.stop(app)
            delay(200)
        }
    }

    fun disconnectVpn(context: Context) {
        val app = context.applicationContext
        connectJob?.cancel()
        connectJob = null
        connectNotice.value = null
        error.value = null
        manualDisconnectRequested = true
        vpnPhase.value = UrnetworkVpnPhase.DISCONNECTING
        runCatching {
            app.startService(
                Intent(app, UrnetworkVpnService::class.java).setAction(UrnetworkVpnService.ACTION_STOP)
            )
        }
        sendFireAndForget(UrnetworkIpc.CMD_DISCONNECT)
        UrnetworkTileService.refresh(app)
        VpnTileService.refresh(app)
    }

    suspend fun stopIfRunning(context: Context) {
        val app = context.applicationContext
        val wasRunning = serviceRunning.value ||
            vpnPhase.value == UrnetworkVpnPhase.CONNECTED ||
            vpnPhase.value == UrnetworkVpnPhase.CONNECTING ||
            connectJob?.isActive == true
        if (!wasRunning) return
        disconnectVpn(app)
        withContext(Dispatchers.IO) {
            repeat(30) {
                if (!serviceRunning.value) return@withContext
                delay(50)
            }
        }
        if (!serviceRunning.value) {
            vpnPhase.value = UrnetworkVpnPhase.DISCONNECTED
        }
        UrnetworkTileService.refresh(app)
    }

    // ---------- IPC Handlers ----------

    private fun handleStatusPush(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val snap = UrnetworkStatusSnapshot.fromJson(obj)
        status.value = snap
        coreReady.value = snap.coreReady
        coreError.value = snap.coreError.ifBlank { null }
        serviceRunning.value = snap.serviceRunning

        if (snap.livePingMs > 0L) {
            livePingMs.value = snap.livePingMs
        } else if (!snap.serviceRunning) {
            livePingMs.value = null
        }

        if (snap.serviceRunning) {
            if (snap.lastError == "INSUFFICIENT_BALANCE" &&
                !quotaAutoSwitchAttempted &&
                !manualDisconnectRequested &&
                VpnPrefs.urnetworkAutoSwitchAccount.value
            ) {
                val candidate = savedAccounts.value.firstOrNull { !it.isActive && it.hasUsableQuota() }
                val ctx = appContext
                if (candidate != null && ctx != null) {
                    quotaAutoSwitchAttempted = true
                    scope.launch {
                        val isFa = LocaleHelper.getLanguage(ctx) == "fa"
                        connectNotice.value = if (isFa) {
                            "اتمام حجم — جابجایی خودکار به ${candidate.networkName.ifBlank { candidate.userAuth }}…"
                        } else {
                            "Quota exhausted — switching to ${candidate.networkName.ifBlank { candidate.userAuth }}…"
                        }
                        stopIfRunning(ctx)
                        val sw = switchAccount(ctx, candidate.id)
                        if (sw.ok) {
                            manualDisconnectRequested = false
                            vpnPhase.value = UrnetworkVpnPhase.CONNECTING
                            delay(300L)
                            runOfficialConnect(app = ctx, forceBestAvailable = snap.selectedBestAvailable, retriedAfterSwitch = true)
                        }
                    }
                    return
                }
            }

            when {
                snap.phase == UrnetworkVpnPhase.CONNECTED -> {
                    error.value = null
                    connectNotice.value = null
                    if (vpnPhase.value != UrnetworkVpnPhase.CONNECTED) {
                        vpnPhase.value = UrnetworkVpnPhase.CONNECTED
                        if (sessionStartMs.value == 0L) sessionStartMs.value = System.currentTimeMillis()
                        appContext?.let { ctx ->
                            UrnetworkTileService.refresh(ctx)
                            VpnTileService.refresh(ctx)
                        }
                    }
                }
                snap.phase == UrnetworkVpnPhase.ERROR && !manualDisconnectRequested -> {
                    vpnPhase.value = UrnetworkVpnPhase.ERROR
                    error.value = snap.lastError.ifBlank { "CONNECT_FAILED" }
                    appContext?.let { ctx ->
                        UrnetworkTileService.refresh(ctx)
                        VpnTileService.refresh(ctx)
                    }
                }
                vpnPhase.value != UrnetworkVpnPhase.DISCONNECTING -> {
                    vpnPhase.value = UrnetworkVpnPhase.CONNECTING
                }
            }
        } else {
            sessionStartMs.value = 0L
            if (vpnPhase.value != UrnetworkVpnPhase.CONNECTING) {
                vpnPhase.value = if (snap.lastError.isNotBlank() && !manualDisconnectRequested) {
                    error.value = snap.lastError
                    UrnetworkVpnPhase.ERROR
                } else if (vpnPhase.value == UrnetworkVpnPhase.ERROR && error.value != null && !manualDisconnectRequested) {
                    UrnetworkVpnPhase.ERROR
                } else {
                    UrnetworkVpnPhase.DISCONNECTED
                }
                livePingMs.value = null
            }
            appContext?.let {
                UrnetworkTileService.refresh(it)
                VpnTileService.refresh(it)
            }
        }
    }

    private fun handleLocationsPush(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val arr = obj.optJSONArray("locations") ?: JSONArray()
        val parsed = buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(UrnetworkLocation.fromJson(it)) }
            }
        }
        val hydrated = UrnetworkPingCache.applyCachedPings(parsed, VpnPrefs.urnetworkCachedPingsJson.value)
        locations.value = hydrated
    }

    private fun handleApiKeysPush(raw: String) {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        apiKeys.value = buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(UrnetworkApiKeyItem.fromJson(it)) }
            }
        }
    }

    private fun handleAccountsPush(raw: String) {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        savedAccounts.value = buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let {
                    val item = UrnetworkSavedAccountSummary.fromJson(it)
                    if (item.id.isNotBlank()) add(item)
                }
            }
        }
    }

    private fun handleSessionEvent(raw: String) {
        val ctx = appContext ?: return
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (obj.optString("type")) {
            "start" -> UrnetworkHistoryStore.startSession(
                context = ctx,
                sessionId = obj.optString("id"),
                serverName = obj.optString("server", "URnetwork P2P"),
                serverFlag = obj.optString("flag", "🌐"),
                exitIp = obj.optString("exit_ip").takeIf { it.isNotBlank() },
                protocol = obj.optString("protocol", "URnetwork P2P"),
                latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                networkType = NetworkWatch.info.value?.displayLabel(LocaleHelper.getLanguage(ctx) == "fa")
            )
            "update" -> UrnetworkHistoryStore.updateActiveSessionDetails(
                context = ctx,
                exitIp = obj.optString("exit_ip").takeIf { it.isNotBlank() },
                latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                rxBytes = obj.optLong("rx", 0L),
                txBytes = obj.optLong("tx", 0L)
            )
            "end" -> UrnetworkHistoryStore.endSession(
                context = ctx,
                sessionId = obj.optString("id"),
                status = obj.optString("status", "COMPLETED"),
                rxBytes = obj.optLong("rx", 0L),
                txBytes = obj.optLong("tx", 0L)
            )
            "error" -> {
                error.value = obj.optString("error").takeIf { it.isNotBlank() }
                vpnPhase.value = UrnetworkVpnPhase.ERROR
            }
        }
    }

    private fun sendFireAndForget(cmd: String, payload: JSONObject? = null) {
        val m = serviceMessenger ?: return
        runCatching {
            val msg = Message.obtain(null, UrnetworkIpc.MSG_COMMAND)
            msg.replyTo = clientMessenger
            msg.data = Bundle().apply {
                putString(UrnetworkIpc.KEY_CMD, cmd)
                if (payload != null) putString(UrnetworkIpc.KEY_JSON, payload.toString())
            }
            m.send(msg)
        }
    }

    private suspend fun sendCommand(
        context: Context,
        cmd: String,
        payload: JSONObject? = null
    ): UrnetworkCommandOutcome {
        if (!ensureCoreBound(context)) {
            return UrnetworkCommandOutcome(false, "URnetwork core service unavailable")
        }
        val m = serviceMessenger ?: return UrnetworkCommandOutcome(false, "URnetwork service not bound")
        val reqId = UUID.randomUUID().toString()
        val def = CompletableDeferred<UrnetworkCommandOutcome>()
        pendingReplies[reqId] = def
        val sent = runCatching {
            val msg = Message.obtain(null, UrnetworkIpc.MSG_COMMAND)
            msg.replyTo = clientMessenger
            msg.data = Bundle().apply {
                putString(UrnetworkIpc.KEY_CMD, cmd)
                putString(UrnetworkIpc.KEY_REQ_ID, reqId)
                if (payload != null) putString(UrnetworkIpc.KEY_JSON, payload.toString())
            }
            m.send(msg)
            true
        }.getOrDefault(false)
        if (!sent) {
            pendingReplies.remove(reqId)
            return UrnetworkCommandOutcome(false, "IPC send failed")
        }
        return withTimeoutOrNull(20_000L) { def.await() } ?: run {
            pendingReplies.remove(reqId)
            UrnetworkCommandOutcome(false, "Request timed out")
        }
    }
}
