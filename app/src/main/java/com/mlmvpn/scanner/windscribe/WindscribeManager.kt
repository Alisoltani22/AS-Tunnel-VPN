package com.mlmvpn.scanner.windscribe

import android.content.Context
import androidx.core.content.edit
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.quick.VpnTileService
import com.mlmvpn.scanner.quick.WindscribeTileService
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * Coordinates the isolated Windscribe VPN workspace (`workspaceId = "windscribe"`):
 * - Direct Email/Username + Password (+ 2FA) REST authentication (`WindscribeAuthClient`)
 * - In-Activity Browser Sign-In (`windscribe.com/login`)
 * - R.O.B.E.R.T. Blocker toggles (Ads/Malware/Social) synced with Smart DNS
 * - Multi-account vault with GB quota / Pro status + Auto-Switch when quota finishes
 * - Parallel TCP/TLS ping scan, ping cache TTL, and silent background auto-refresh while connected
 */
object WindscribeManager {
    private const val PREFS = "windscribe_servers_v1"
    private const val KEY_PING_CACHE = "ping_cache"
    private const val PARALLEL = 32

    private val builtInLocations = listOf(
        WindscribeLocation("ws_de_fra", "DE", "Frankfurt", "Germany", "de.windscribe.com", 443, "WireGuard / Stealth"),
        WindscribeLocation("ws_de_ber", "DE", "Berlin", "Germany", "de-ber.windscribe.com", 443, "WireGuard / Stealth"),
        WindscribeLocation("ws_nl_ams", "NL", "Amsterdam", "Netherlands", "nl.windscribe.com", 443, "WireGuard / IKEv2"),
        WindscribeLocation("ws_gb_lon", "GB", "London", "United Kingdom", "uk.windscribe.com", 443, "WireGuard / WStunnel"),
        WindscribeLocation("ws_gb_man", "GB", "Manchester", "United Kingdom", "uk-man.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_fr_par", "FR", "Paris", "France", "fr.windscribe.com", 443, "WireGuard / TCP"),
        WindscribeLocation("ws_ch_zur", "CH", "Zurich", "Switzerland", "ch.windscribe.com", 443, "WireGuard / Stealth"),
        WindscribeLocation("ws_se_sto", "SE", "Stockholm", "Sweden", "se.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_no_osl", "NO", "Oslo", "Norway", "no.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_ro_buc", "RO", "Bucharest", "Romania", "ro.windscribe.com", 443, "WireGuard / Stealth"),
        WindscribeLocation("ws_at_vie", "AT", "Vienna", "Austria", "at.windscribe.com", 443, "WireGuard / IKEv2"),
        WindscribeLocation("ws_es_mad", "ES", "Madrid", "Spain", "es.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_it_mil", "IT", "Milan", "Italy", "it.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_pl_war", "PL", "Warsaw", "Poland", "pl.windscribe.com", 443, "WireGuard / TCP"),
        WindscribeLocation("ws_tr_ist", "TR", "Istanbul", "Turkey", "tr.windscribe.com", 443, "Stealth / WStunnel"),
        WindscribeLocation("ws_us_nyc", "US", "New York", "United States", "us-east.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_us_chi", "US", "Chicago", "United States", "us-central.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_us_lax", "US", "Los Angeles", "United States", "us-west.windscribe.com", 443, "WireGuard / IKEv2"),
        WindscribeLocation("ws_us_mia", "US", "Miami", "United States", "us-south.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_ca_tor", "CA", "Toronto", "Canada", "ca-east.windscribe.com", 443, "WireGuard / Stealth"),
        WindscribeLocation("ws_ca_van", "CA", "Vancouver", "Canada", "ca-west.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_jp_tyo", "JP", "Tokyo", "Japan", "jp.windscribe.com", 443, "WireGuard / Stealth"),
        WindscribeLocation("ws_sg_sin", "SG", "Singapore", "Singapore", "sg.windscribe.com", 443, "WireGuard / WStunnel"),
        WindscribeLocation("ws_hk_hkg", "HK", "Hong Kong", "Hong Kong", "hk.windscribe.com", 443, "WireGuard / TCP"),
        WindscribeLocation("ws_au_syd", "AU", "Sydney", "Australia", "au.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_kr_sel", "KR", "Seoul", "South Korea", "kr.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_in_mum", "IN", "Mumbai", "India", "in.windscribe.com", 443, "Stealth / TCP"),
        WindscribeLocation("ws_br_sao", "BR", "Sao Paulo", "Brazil", "br.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_ae_dxb", "AE", "Dubai", "UAE", "ae.windscribe.com", 443, "Stealth / WStunnel"),
        WindscribeLocation("ws_fi_hel", "FI", "Helsinki", "Finland", "fi.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_dk_cph", "DK", "Copenhagen", "Denmark", "dk.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_be_bru", "BE", "Brussels", "Belgium", "be.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_ie_dub", "IE", "Dublin", "Ireland", "ie.windscribe.com", 443, "WireGuard / UDP"),
        WindscribeLocation("ws_cz_prg", "CZ", "Prague", "Czechia", "cz.windscribe.com", 443, "WireGuard / UDP")
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val vpnPhase = MutableStateFlow(WindscribeVpnPhase.DISCONNECTED)
    val serviceRunning = MutableStateFlow(false)
    val locations = MutableStateFlow<List<WindscribeLocation>>(builtInLocations)
    val selectedLocationId = MutableStateFlow(builtInLocations.first().id)
    val accounts = MutableStateFlow<List<WindscribeAccount>>(emptyList())
    val signingIn = MutableStateFlow(false)
    val needsTwoFa = MutableStateFlow(false)
    val pingingLocations = MutableStateFlow(false)
    val pingProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val pingSummary = MutableStateFlow<Pair<Int, Int>?>(null)
    val livePingMs = MutableStateFlow<Long?>(null)
    val connectNotice = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    val sessionStartMs = MutableStateFlow(0L)

    @Volatile private var initialized = false
    @Volatile private var pingJob: Job? = null
    @Volatile private var observerJob: Job? = null
    @Volatile private var cacheLoopJob: Job? = null
    @Volatile private var lastBgRefreshAtMs = 0L
    @Volatile var manualDisconnectRequested = false

    fun init(context: Context) {
        val app = context.applicationContext
        VpnPrefs.load(app)
        WindscribeHistoryStore.load(app)
        WindscribeDataUsageTracker.load(app)
        if (!initialized) {
            initialized = true
            reloadState(app)
            observeOpenVpnBridge(app)
        }
    }

    fun reloadState(context: Context) {
        val app = context.applicationContext
        VpnPrefs.load(app)
        val loadedAccs = WindscribeAccountVault.load(app)
        accounts.value = if (loadedAccs.isNotEmpty() && loadedAccs.none { it.active }) {
            loadedAccs.mapIndexed { idx, a -> a.copy(active = idx == 0) }.also { WindscribeAccountVault.save(app, it) }
        } else loadedAccs

        val repo = OpenVpnRepository.get(app)
        val ovpnProfiles = WorkspaceIsolationPolicy.filterProfiles(repo.data.value.profiles, WINDSCRIBE_WORKSPACE_ID)
        val fromRepo = ovpnProfiles.map { p ->
            val r = p.remotes.firstOrNull()
            val place = OpenVpnPlaces.of(p)
            WindscribeLocation(
                id = "ws_ovpn_${p.id}",
                countryCode = place.name.take(2).uppercase().ifBlank { "DE" },
                city = p.name,
                countryName = place.name.ifBlank { "OpenVPN" },
                host = r?.host ?: "windscribe.ovpn",
                port = r?.port ?: 443,
                protocolHint = "OpenVPN (Windscribe)",
                openVpnProfileId = p.id,
                pingMs = p.probe?.millis?.toInt() ?: 0,
                isCustom = true
            )
        }
        val combined = applyCachedPings(app, fromRepo + builtInLocations)
        locations.value = combined
        val savedSel = VpnPrefs.windscribeSelectedLocationId.value
        selectedLocationId.value = combined.firstOrNull { it.id == savedSel }?.id ?: combined.first().id
        val answered = combined.count { it.pingMs > 0 }
        if (answered > 0) pingSummary.value = answered to combined.size
    }

    private fun observeOpenVpnBridge(app: Context) {
        if (observerJob?.isActive == true) return
        observerJob = scope.launch {
            OpenVpnRuntime.connection.collect { conn ->
                if (conn.workspaceId == WINDSCRIBE_WORKSPACE_ID) {
                    serviceRunning.value = conn.active
                    vpnPhase.value = when (conn.phase) {
                        ConnectionPhase.CONNECTED -> {
                            if (sessionStartMs.value == 0L) sessionStartMs.value = conn.connectedAt ?: System.currentTimeMillis()
                            startConnectedCacheLoop(app)
                            WindscribeVpnPhase.CONNECTED
                        }
                        ConnectionPhase.CONNECTING, ConnectionPhase.RECONNECTING -> WindscribeVpnPhase.CONNECTING
                        ConnectionPhase.DISCONNECTING -> WindscribeVpnPhase.DISCONNECTING
                        ConnectionPhase.ERROR -> {
                            cacheLoopJob?.cancel()
                            sessionStartMs.value = 0L
                            error.value = conn.error
                            WindscribeVpnPhase.ERROR
                        }
                        ConnectionPhase.DISCONNECTED -> {
                            cacheLoopJob?.cancel()
                            sessionStartMs.value = 0L
                            WindscribeVpnPhase.DISCONNECTED
                        }
                    }
                    WindscribeTileService.refresh(app)
                } else if (serviceRunning.value) {
                    cacheLoopJob?.cancel()
                    serviceRunning.value = false
                    vpnPhase.value = WindscribeVpnPhase.DISCONNECTED
                    sessionStartMs.value = 0L
                    WindscribeTileService.refresh(app)
                }
            }
        }
    }

    private fun startConnectedCacheLoop(app: Context) {
        if (cacheLoopJob?.isActive == true) return
        cacheLoopJob = scope.launch {
            while (isActive && vpnPhase.value == WindscribeVpnPhase.CONNECTED) {
                delay(30_000L)
                if (vpnPhase.value != WindscribeVpnPhase.CONNECTED) break
                val now = System.currentTimeMillis()
                if (now - lastBgRefreshAtMs < 45_000L) continue
                val valid = WindscribePingCache.isCacheValid(
                    nowMs = now,
                    lastScanTimeMs = VpnPrefs.windscribeLastPingScanTimeMs.value,
                    cacheMinutes = VpnPrefs.windscribePingCacheMinutes.value,
                    currentNetworkKey = NetworkWatch.currentNetworkKey(),
                    cachedNetworkKey = VpnPrefs.windscribeLastPingNetworkKey.value,
                    locations = locations.value
                )
                if (!valid && !pingingLocations.value) {
                    lastBgRefreshAtMs = now
                    pingAllLocations(app)
                }
            }
        }
    }

    /**
     * Direct Email/Username + Password login against Windscribe REST API (`api.windscribe.com/Session`)
     * + retrieves OpenVPN ServerCredentials when available.
     */
    fun signInWithApi(
        context: Context,
        usernameOrEmail: String,
        password: String,
        twoFaCode: String = "",
        onDone: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        signingIn.value = true
        needsTwoFa.value = false
        error.value = null

        scope.launch {
            val res = WindscribeAuthClient.login(usernameOrEmail, password, twoFaCode, isFa)
            signingIn.value = false
            when (res) {
                is WindscribeAuthResult.TwoFactorRequired -> {
                    needsTwoFa.value = true
                    onDone(false, res.message)
                }
                is WindscribeAuthResult.Failure -> {
                    error.value = res.message
                    onDone(false, res.message)
                }
                is WindscribeAuthResult.Success -> {
                    val existing = accounts.value
                    val acc = WindscribeAccount(
                        id = UUID.randomUUID().toString(),
                        label = res.username,
                        username = res.username,
                        email = res.email,
                        password = password,
                        ovpnUser = res.ovpnUser,
                        ovpnPass = res.ovpnPass,
                        sessionAuthHash = res.sessionAuthHash,
                        isPro = res.isPro,
                        quotaBytes = res.quotaBytes,
                        usedBytes = res.usedBytes,
                        authMethod = "API",
                        active = true,
                        enabled = true
                    )
                    val next = existing.map { it.copy(active = false) } + acc
                    accounts.value = next
                    WindscribeAccountVault.save(app, next)
                    syncAccountToOpenVpnRepo(app, acc)
                    val msg = if (isFa) "✅ حساب Windscribe «${acc.displayName}» با موفقیت اضافه شد" else "✅ Signed in to Windscribe (${acc.displayName})"
                    connectNotice.value = msg
                    onDone(true, msg)
                }
            }
        }
    }

    fun addBrowserCapturedAccount(
        context: Context,
        username: String,
        email: String,
        isPro: Boolean,
        quotaGb: Long
    ) {
        val app = context.applicationContext
        val acc = WindscribeAccount(
            id = UUID.randomUUID().toString(),
            label = username.ifBlank { email.ifBlank { "Windscribe Web" } },
            username = username.ifBlank { email.substringBefore("@").ifBlank { "windscribe_web" } },
            email = email,
            isPro = isPro,
            quotaBytes = if (isPro || quotaGb <= 0L) 0L else quotaGb * BYTES_PER_GB,
            usedBytes = 0L,
            authMethod = "WEB",
            active = true,
            enabled = true
        )
        val next = accounts.value.map { it.copy(active = false) } + acc
        accounts.value = next
        WindscribeAccountVault.save(app, next)
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        connectNotice.value = if (isFa) "✅ نشست وب «${acc.displayName}» ذخیره شد" else "✅ Web session saved (${acc.displayName})"
    }

    fun addManualAccount(
        context: Context,
        label: String,
        ovpnUser: String,
        ovpnPass: String,
        isPro: Boolean,
        quotaGb: Long,
        days: Int?
    ) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val exp = days?.takeIf { it > 0 }?.let { now + it * DAY_MS }
        val acc = WindscribeAccount(
            id = UUID.randomUUID().toString(),
            label = label.trim().ifBlank { ovpnUser.trim() },
            username = ovpnUser.trim(),
            ovpnUser = ovpnUser.trim(),
            ovpnPass = ovpnPass,
            password = ovpnPass,
            isPro = isPro,
            quotaBytes = if (isPro || quotaGb <= 0L) 0L else quotaGb * BYTES_PER_GB,
            usedBytes = 0L,
            subscriptionDays = days?.takeIf { it > 0 },
            expiresAt = exp,
            authMethod = "MANUAL",
            active = accounts.value.isEmpty(),
            enabled = true,
            createdAt = now
        )
        val next = accounts.value + acc
        accounts.value = next
        WindscribeAccountVault.save(app, next)
        syncAccountToOpenVpnRepo(app, acc)
    }

    private fun syncAccountToOpenVpnRepo(app: Context, acc: WindscribeAccount) {
        val u = acc.ovpnUser.ifBlank { acc.username }
        val p = acc.ovpnPass.ifBlank { acc.password }
        if (u.isNotBlank() && p.isNotBlank()) {
            runCatching {
                OpenVpnRepository.get(app).saveAccount(
                    id = null,
                    username = u,
                    password = p,
                    kind = AccountKind.CUSTOM,
                    label = acc.displayName,
                    quotaBytes = acc.quotaBytes.takeIf { it > 0L && !acc.isPro },
                    subscriptionDays = acc.subscriptionDays,
                    workspaceId = WINDSCRIBE_WORKSPACE_ID
                )
            }
        }
    }

    fun activateAccount(context: Context, id: String) {
        val app = context.applicationContext
        val next = accounts.value.map { it.copy(active = it.id == id) }
        accounts.value = next
        WindscribeAccountVault.save(app, next)
    }

    fun toggleAccountEnabled(context: Context, id: String, enabled: Boolean) {
        val app = context.applicationContext
        val next = accounts.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        accounts.value = next
        WindscribeAccountVault.save(app, next)
    }

    fun removeAccount(context: Context, id: String) {
        val app = context.applicationContext
        val remaining = accounts.value.filterNot { it.id == id }
        val fixed = if (remaining.isNotEmpty() && remaining.none { it.active }) {
            remaining.mapIndexed { idx, a -> a.copy(active = idx == 0) }
        } else remaining
        accounts.value = fixed
        WindscribeAccountVault.save(app, fixed)
    }

    fun resetAccountQuota(context: Context, id: String) {
        val app = context.applicationContext
        val next = accounts.value.map { if (it.id == id) it.copy(usedBytes = 0L) else it }
        accounts.value = next
        WindscribeAccountVault.save(app, next)
    }

    fun recordTrafficAndMaybeSwitch(context: Context, rxDelta: Long, txDelta: Long) {
        val app = context.applicationContext
        WindscribeDataUsageTracker.recordTraffic(app, rxDelta, txDelta)
        val totalDelta = (rxDelta + txDelta).coerceAtLeast(0L)
        if (totalDelta <= 0L) return
        val curList = accounts.value
        val activeAcc = curList.firstOrNull { it.active } ?: return
        if (activeAcc.isPro || activeAcc.quotaBytes <= 0L) return

        val updatedUsed = (activeAcc.usedBytes + totalDelta).coerceAtMost(activeAcc.quotaBytes)
        val next = curList.map { if (it.id == activeAcc.id) it.copy(usedBytes = updatedUsed) else it }
        accounts.value = next
        WindscribeAccountVault.save(app, next)

        if (VpnPrefs.windscribeAutoSwitchAccounts.value && updatedUsed >= activeAcc.quotaBytes) {
            val replacement = next.firstOrNull { it.id != activeAcc.id && it.hasUsableQuota() }
            val isFa = LocaleHelper.getLanguage(app) == "fa"
            if (replacement != null) {
                activateAccount(app, replacement.id)
                connectNotice.value = if (isFa) {
                    "🔄 حجم «${activeAcc.displayName}» تمام شد؛ سوئیچ خودکار به «${replacement.displayName}»"
                } else {
                    "🔄 Windscribe quota exhausted for ${activeAcc.displayName}; switched to ${replacement.displayName}"
                }
            } else if (vpnPhase.value == WindscribeVpnPhase.CONNECTED) {
                disconnectVpn(app)
                error.value = if (isFa) "حجم تمام حساب‌های Windscribe به پایان رسید" else "All Windscribe account quotas exhausted"
            }
        }
    }

    fun applyRobertDnsPreset(context: Context) {
        val app = context.applicationContext
        val blockAds = VpnPrefs.windscribeRobertBlockAds.value
        val blockMalware = VpnPrefs.windscribeRobertBlockMalware.value
        if (blockAds || blockMalware) {
            // AdGuard DNS / Quad9 filter to protect outside & inside tunnel via unified Smart DNS
            val pair = if (blockAds) DnsConfig(DnsMode.MANUAL, "94.140.14.14", "94.140.15.15")
            else DnsConfig(DnsMode.MANUAL, "9.9.9.9", "149.112.112.112")
            DnsStore.save(app, pair)
        }
    }

    fun importOvpnConfig(context: Context, fileName: String, content: String): Pair<Boolean, String> {
        val app = context.applicationContext
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        val (cnt, errs) = OpenVpnRepository.get(app).importFiles(
            files = mapOf(fileName to content),
            workspaceId = WINDSCRIBE_WORKSPACE_ID
        )
        reloadState(app)
        return if (cnt > 0) {
            val added = locations.value.firstOrNull { it.openVpnProfileId != null }
            if (added != null) selectLocation(app, added.id)
            true to (if (isFa) "✅ پروفایل OpenVPN به Windscribe اضافه شد" else "✅ OpenVPN profile imported to Windscribe")
        } else {
            false to (errs.firstOrNull() ?: if (isFa) "خطا در خواندن فایل .ovpn" else "Invalid .ovpn config")
        }
    }

    fun removeCustomLocation(context: Context, id: String) {
        val app = context.applicationContext
        val loc = locations.value.firstOrNull { it.id == id } ?: return
        loc.openVpnProfileId?.let { runCatching { OpenVpnRepository.get(app).removeProfile(it) } }
        reloadState(app)
    }

    fun selectLocation(context: Context, id: String) {
        selectedLocationId.value = id
        VpnPrefs.setWindscribeSelectedLocationId(context.applicationContext, id)
    }

    fun pingAllLocations(context: Context) {
        val app = context.applicationContext
        if (pingingLocations.value) return
        pingJob?.cancel()
        val list = locations.value
        if (list.isEmpty()) return

        pingingLocations.value = true
        pingProgress.value = 0 to list.size

        pingJob = scope.launch {
            val sem = Semaphore(PARALLEL)
            val total = list.size
            val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
            val net = NetworkWatch.activeNetwork.value

            val updated = coroutineScope {
                list.map { loc ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val r = probeTcp(loc.host, loc.port, net)
                            val c = doneCount.incrementAndGet()
                            pingProgress.value = c to total
                            if (r > 0) loc.copy(pingMs = r, pingError = "", cached = false)
                            else loc.copy(pingMs = 0, pingError = "TIMEOUT", cached = false)
                        }
                    }
                }.awaitAll()
            }

            locations.value = updated
            saveCachedPings(app, updated)
            val answered = updated.count { it.pingMs > 0 }
            pingSummary.value = answered to updated.size
            livePingMs.value = updated.firstOrNull { it.id == selectedLocationId.value }?.pingMs?.toLong()?.takeIf { it > 0L }
                ?: updated.filter { it.pingMs > 0 }.minOfOrNull { it.pingMs.toLong() }
            VpnPrefs.setWindscribePingScanResult(app, System.currentTimeMillis(), NetworkWatch.currentNetworkKey())
            pingingLocations.value = false
            pingProgress.value = null
        }
    }

    fun cancelPingScan() {
        pingJob?.cancel()
        pingJob = null
        pingingLocations.value = false
        pingProgress.value = null
    }

    private fun probeTcp(host: String, port: Int, net: android.net.Network?): Int {
        if (host.isBlank()) return 0
        return runCatching {
            val start = System.nanoTime()
            val sock = net?.socketFactory?.createSocket() ?: Socket()
            sock.use { s ->
                s.connect(InetSocketAddress(host, port.coerceIn(1, 65535)), 2_200)
            }
            ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
        }.getOrDefault(0)
    }

    fun smartConnectVpn(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val validCache = WindscribePingCache.isCacheValid(
                nowMs = System.currentTimeMillis(),
                lastScanTimeMs = VpnPrefs.windscribeLastPingScanTimeMs.value,
                cacheMinutes = VpnPrefs.windscribePingCacheMinutes.value,
                currentNetworkKey = NetworkWatch.currentNetworkKey(),
                cachedNetworkKey = VpnPrefs.windscribeLastPingNetworkKey.value,
                locations = locations.value
            )
            if (!validCache && !pingingLocations.value) {
                pingAllLocations(app)
                pingJob?.join()
            }
            val bestOvpn = locations.value
                .filter { it.openVpnProfileId != null && it.pingMs > 0 }
                .minByOrNull { it.pingMs }
                ?: locations.value.firstOrNull { it.openVpnProfileId != null }
                ?: WindscribePingCache.pickBest(locations.value)
                ?: locations.value.firstOrNull()
            bestOvpn?.let { selectLocation(app, it.id) }
            manualConnectVpn(app)
        }
    }

    fun manualConnectVpn(context: Context) {
        val app = context.applicationContext
        val isFa = LocaleHelper.getLanguage(app) == "fa"
        manualDisconnectRequested = false
        error.value = null

        // Multi-account quota check & auto-switch
        val accs = accounts.value
        val activeAcc = accs.firstOrNull { it.active }
        if (accs.isNotEmpty() && activeAcc != null && !activeAcc.hasUsableQuota()) {
            val replacement = if (VpnPrefs.windscribeAutoSwitchAccounts.value) accs.firstOrNull { it.hasUsableQuota() } else null
            if (replacement != null) {
                activateAccount(app, replacement.id)
                connectNotice.value = if (isFa) "🔄 حساب قبلی تمام شد؛ سوئیچ خودکار به «${replacement.displayName}»" else "🔄 Switched to ${replacement.displayName}"
            } else {
                error.value = if (isFa) "حجم یا اعتبار حساب فعال Windscribe تمام شده است" else "Active Windscribe account quota/expiry exhausted"
                vpnPhase.value = WindscribeVpnPhase.ERROR
                return
            }
        }

        val target = locations.value.firstOrNull { it.id == selectedLocationId.value } ?: locations.value.firstOrNull()
        if (target == null) {
            error.value = if (isFa) "لوکیشنی در Windscribe موجود نیست" else "No Windscribe location available"
            vpnPhase.value = WindscribeVpnPhase.ERROR
            return
        }

        scope.launch {
            DnsVpnService.stop(app)
            MozillaManager.stopIfRunning(app)
            UrnetworkManager.stopIfRunning(app)
            if (OpenVpnRuntime.connection.value.active && OpenVpnRuntime.connection.value.workspaceId != WINDSCRIBE_WORKSPACE_ID) {
                SmartConnector.stopForEngineSwitch(app)
            }

            VpnPrefs.setLastVpnEngine(app, "windscribe")
            val repo = OpenVpnRepository.get(app)
            val currentAcc = accounts.value.firstOrNull { it.active }

            if (currentAcc != null) {
                syncAccountToOpenVpnRepo(app, currentAcc)
            }

            var wsProfiles = WorkspaceIsolationPolicy.filterProfiles(repo.data.value.profiles, WINDSCRIBE_WORKSPACE_ID)
            var profile: Profile? = target.openVpnProfileId?.let { pid -> wsProfiles.firstOrNull { it.id == pid } }
                ?: wsProfiles.firstOrNull()

            // Automatically generate synthetic profile if no .ovpn file imported manually
            if (profile == null) {
                val hostStr = target.host.ifBlank { "de.windscribe.com" }
                val portInt = if (target.port > 0) target.port else 443
                val configText = """
                    client
                    dev tun
                    proto udp
                    remote $hostStr $portInt
                    resolv-retry infinite
                    nobind
                    persist-key
                    persist-tun
                    auth-user-pass
                    cipher AES-256-GCM
                """.trimIndent()
                val fileName = "windscribe_${target.id}.ovpn"
                repo.importFiles(
                    files = mapOf(fileName to configText),
                    workspaceId = WINDSCRIBE_WORKSPACE_ID
                )
                wsProfiles = WorkspaceIsolationPolicy.filterProfiles(repo.data.value.profiles, WINDSCRIBE_WORKSPACE_ID)
                profile = wsProfiles.firstOrNull()
            }

            val wsAccounts = WorkspaceIsolationPolicy.filterAccounts(repo.data.value.accounts, WINDSCRIBE_WORKSPACE_ID)
            val p = profile
            val accId = if (p != null && p.selfContained) OpenVpnRuntime.SELF
            else wsAccounts.firstOrNull { it.usable(System.currentTimeMillis()) }?.id

            if (p == null || accId == null) {
                vpnPhase.value = WindscribeVpnPhase.ERROR
                error.value = if (isFa) "ابتدا با حساب Windscribe خود وارد شوید" else "Sign in with your Windscribe account first"
                return@launch
            }

            vpnPhase.value = WindscribeVpnPhase.CONNECTING
            WindscribeHistoryStore.recordEvent(app, target.displayTitle, target.countryCode, VpnPrefs.windscribeTransport.value.uppercase(), "CONNECTING")
            OpenVpnRuntime.markConnectInitiated()
            OpenVpnRuntime.connect(app, p.id, accId, workspaceId = WINDSCRIBE_WORKSPACE_ID)
            VpnTileService.refresh(app)
            WindscribeTileService.refresh(app)
        }
    }

    fun disconnectVpn(context: Context) {
        val app = context.applicationContext
        manualDisconnectRequested = true
        if (OpenVpnRuntime.connection.value.workspaceId == WINDSCRIBE_WORKSPACE_ID) {
            OpenVpnRuntime.disconnect(app)
        }
        vpnPhase.value = WindscribeVpnPhase.DISCONNECTED
        serviceRunning.value = false
        sessionStartMs.value = 0L
        WindscribeTileService.refresh(app)
    }

    suspend fun stopIfRunning(context: Context) {
        val app = context.applicationContext
        if (OpenVpnRuntime.connection.value.active && OpenVpnRuntime.connection.value.workspaceId == WINDSCRIBE_WORKSPACE_ID) {
            manualDisconnectRequested = true
            OpenVpnRuntime.release(app)
            vpnPhase.value = WindscribeVpnPhase.DISCONNECTED
            serviceRunning.value = false
            sessionStartMs.value = 0L
            WindscribeTileService.refresh(app)
        }
    }

    fun clearNotice() { connectNotice.value = null }
    fun clearError() { error.value = null; if (vpnPhase.value == WindscribeVpnPhase.ERROR) vpnPhase.value = WindscribeVpnPhase.DISCONNECTED }

    private fun saveCachedPings(context: Context, list: List<WindscribeLocation>) {
        val obj = JSONObject()
        list.forEach { n ->
            if (n.pingMs > 0 || n.pingError.isNotEmpty()) {
                obj.put(n.id, JSONObject().put("ms", n.pingMs).put("err", n.pingError))
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_PING_CACHE, obj.toString())
        }
    }

    private fun applyCachedPings(context: Context, list: List<WindscribeLocation>): List<WindscribeLocation> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PING_CACHE, null) ?: return list
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return list
        return list.map { n ->
            if (n.pingMs > 0) n
            else {
                val p = obj.optJSONObject(n.id)
                if (p != null) n.copy(pingMs = p.optInt("ms", 0), pingError = p.optString("err", ""), cached = p.optInt("ms", 0) > 0)
                else n
            }
        }
    }
}
