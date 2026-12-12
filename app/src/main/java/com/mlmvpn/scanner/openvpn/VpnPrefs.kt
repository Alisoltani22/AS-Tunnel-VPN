package com.mlmvpn.scanner.openvpn

import android.content.Context
import com.mlmvpn.scanner.quick.NetworkWatch
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Connection options the user can switch: kill switch, PFS and per-app routing.
 * Plain preferences (no secrets). The service reads them at connect time, the UI observes the flows.
 */
object VpnPrefs {
    val killSwitch = MutableStateFlow(false)
    val requirePfs = MutableStateFlow(false)
    val perAppEnabled = MutableStateFlow(false)
    /** false: only the chosen apps use the VPN. true: the chosen apps bypass the VPN. */
    val perAppBypass = MutableStateFlow(false)
    val perAppPackages = MutableStateFlow<Set<String>>(emptySet())
    val protoUdp = MutableStateFlow(true)
    val transportMode = MutableStateFlow("auto") // "auto", "udp", "tcp"
    val useSmartTile = MutableStateFlow(true)
    val autoTune = MutableStateFlow(true)
    val mtuMode = MutableStateFlow("auto") // "auto" or "manual"
    val wifiMtu = MutableStateFlow(1420)
    val mobileMtu = MutableStateFlow(1360)
    val activeMtu = MutableStateFlow<Int?>(null)
    val lifetimeRx = MutableStateFlow(0L)
    val lifetimeTx = MutableStateFlow(0L)
    val vpnTethering = MutableStateFlow(false)
    val proxyPort = MutableStateFlow(8080)
    val leakProtection = MutableStateFlow(true)
    val blockIpv6 = MutableStateFlow(true)
    val webrtcProtect = MutableStateFlow(true)
    val stealthAntiDpi = MutableStateFlow(false)
    val xorScramble = MutableStateFlow(false)
    val dohEnabled = MutableStateFlow(false)
    val bypassIranianWebsites = MutableStateFlow(true)
    val bypassLan = MutableStateFlow(true)
    val strictTunnelDns = MutableStateFlow(true)
    val keepAliveHeartbeat = MutableStateFlow(true)
    val autoConnectOnLaunch = MutableStateFlow(false)
    val showNotifSpeed = MutableStateFlow(true)
    val lastPingScanTimeMs = MutableStateFlow(0L)
    val lastPingNetworkKey = MutableStateFlow("")
    val pingCacheMinutes = MutableStateFlow(15)
    val irAppsSeeded = MutableStateFlow(false)
    val multiHopEnabled = MutableStateFlow(false)
    val multiHopMode = MutableStateFlow("smart") // "smart" or "manual"
    val multiHopEntryId = MutableStateFlow<String?>(null)
    val multiHopExitId = MutableStateFlow<String?>(null)
    val autoProtocolFallback = MutableStateFlow(false)
    val mozillaTransport = MutableStateFlow("auto") // "auto", "h2", "h3", "h1"
    val mozillaUseSmartTile = MutableStateFlow(true)
    val mozillaAutoSwitchAccounts = MutableStateFlow(true)
    val mozillaSwitchThreshold = MutableStateFlow(95)
    val mozillaPingCacheMinutes = MutableStateFlow(15)
    val mozillaLastPingScanTimeMs = MutableStateFlow(0L)
    val mozillaLastPingNetworkKey = MutableStateFlow("")
    val mozillaCachedPingsJson = MutableStateFlow("")
    val mozillaSelectedCountry = MutableStateFlow("")
    val mozillaFavoriteCountries = MutableStateFlow<Set<String>>(emptySet())
    val urnetworkUseSmartTile = MutableStateFlow(true)
    val urnetworkSelectedLocationId = MutableStateFlow("")
    val urnetworkFavoriteLocations = MutableStateFlow<Set<String>>(emptySet())
    val urnetworkAutoSwitchAccount = MutableStateFlow(true)
    val urnetworkPingCacheMinutes = MutableStateFlow(15)
    val urnetworkLastPingScanTimeMs = MutableStateFlow(0L)
    val urnetworkLastPingNetworkKey = MutableStateFlow("")
    val urnetworkCachedPingsJson = MutableStateFlow("")
    // AmneziaVPN preferences
    val amneziaTransport = MutableStateFlow("auto") // "auto", "awg", "cloak", "vless", "tcp"
    val amneziaUseSmartTile = MutableStateFlow(true)
    val amneziaAutoSwitchAccounts = MutableStateFlow(true)
    val amneziaPingCacheMinutes = MutableStateFlow(15)
    val amneziaLastPingScanTimeMs = MutableStateFlow(0L)
    val amneziaLastPingNetworkKey = MutableStateFlow("")
    val amneziaSelectedServerId = MutableStateFlow("")
    val amneziaFavoriteServers = MutableStateFlow<Set<String>>(emptySet())
    val amneziaAwgPreset = MutableStateFlow("anti_dpi") // "anti_dpi", "balanced", "standard"
    // Psiphon preferences
    val psiphonTransport = MutableStateFlow("auto") // "auto", "ossh", "meek", "quic", "fragment"
    val psiphonUseSmartTile = MutableStateFlow(true)
    val psiphonAutoSwitchAccounts = MutableStateFlow(true)
    val psiphonPingCacheMinutes = MutableStateFlow(15)
    val psiphonLastPingScanTimeMs = MutableStateFlow(0L)
    val psiphonLastPingNetworkKey = MutableStateFlow("")
    val psiphonSelectedRegionId = MutableStateFlow("")
    val psiphonFavoriteRegions = MutableStateFlow<Set<String>>(emptySet())
    val psiphonFrontingEnabled = MutableStateFlow(true)
    val psiphonUpstreamProxy = MutableStateFlow("")
    // Windscribe preferences
    val windscribeTransport = MutableStateFlow("auto") // "auto", "wireguard", "ikev2", "udp", "tcp", "stealth", "wstunnel"
    val windscribeUseSmartTile = MutableStateFlow(true)
    val windscribeAutoSwitchAccounts = MutableStateFlow(true)
    val windscribePingCacheMinutes = MutableStateFlow(15)
    val windscribeLastPingScanTimeMs = MutableStateFlow(0L)
    val windscribeLastPingNetworkKey = MutableStateFlow("")
    val windscribeSelectedLocationId = MutableStateFlow("")
    val windscribeFavoriteLocations = MutableStateFlow<Set<String>>(emptySet())
    val windscribeCircumventCensorship = MutableStateFlow(true)
    val windscribeRobertBlockAds = MutableStateFlow(true)
    val windscribeRobertBlockMalware = MutableStateFlow(true)
    val windscribeRobertBlockSocial = MutableStateFlow(false)
    val windscribeMacSpoofing = MutableStateFlow(false)
    val lastVpnEngine = MutableStateFlow("openvpn") // "openvpn", "mozilla", "urnetwork", "amnezia", "psiphon", "windscribe", or "custom"
    val lastCustomWorkspaceId = MutableStateFlow<String?>(null)
    /** True once [load] has finished reading disk prefs into the flows. */
    val prefsLoaded = MutableStateFlow(false)
    @Volatile private var loaded = false
    @Volatile private var cachedPrefs: android.content.SharedPreferences? = null

    @Synchronized
    private fun prefs(c: Context): android.content.SharedPreferences {
        cachedPrefs?.let { return it }
        val app = c.applicationContext
        val created = runCatching {
            val masterKey = androidx.security.crypto.MasterKey.Builder(app, androidx.security.crypto.MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()
            androidx.security.crypto.EncryptedSharedPreferences.create(
                app,
                "vpn_options",
                masterKey,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            runCatching { app.deleteSharedPreferences("vpn_options") }
            runCatching {
                val masterKey = androidx.security.crypto.MasterKey.Builder(app, androidx.security.crypto.MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build()
                androidx.security.crypto.EncryptedSharedPreferences.create(
                    app,
                    "vpn_options",
                    masterKey,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.getOrElse {
                app.getSharedPreferences("vpn_options_fallback", Context.MODE_PRIVATE)
            }
        }
        cachedPrefs = created
        return created
    }

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        val p = prefs(c)
        killSwitch.value = p.getBoolean("kill_switch", false)
        requirePfs.value = p.getBoolean("require_pfs", false)
        perAppEnabled.value = p.getBoolean("per_app", false)
        perAppBypass.value = p.getBoolean("per_app_bypass", false)
        perAppPackages.value = p.getStringSet("per_app_pkgs", emptySet())?.toSet() ?: emptySet()
        protoUdp.value = p.getBoolean("proto_udp", true)
        val defaultTransportMode = if (p.contains("proto_udp")) (if (protoUdp.value) "udp" else "tcp") else "auto"
        val rawTransport = p.getString("transport_mode", defaultTransportMode) ?: defaultTransportMode
        transportMode.value = if (rawTransport in setOf("auto", "udp", "tcp")) rawTransport else "auto"
        val legacyTile = runCatching {
            c.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("use_smart_tile", true)
        }.getOrDefault(true)
        useSmartTile.value = p.getBoolean("use_smart_tile", legacyTile)
        autoTune.value = p.getBoolean("auto_tune", true)
        mtuMode.value = p.getString("mtu_mode", if (autoTune.value) "auto" else "manual") ?: "auto"
        wifiMtu.value = p.getInt("wifi_mtu", 1420).coerceIn(1280, 1500)
        val rawMobileMtu = if (p.contains("mobile_data_mtu")) p.getInt("mobile_data_mtu", 1360) else p.getInt("mobile_mtu", 1360)
        mobileMtu.value = rawMobileMtu.coerceIn(1280, 1500)
        lifetimeRx.value = p.getLong("lifetime_rx", 0L).coerceAtLeast(0L)
        lifetimeTx.value = p.getLong("lifetime_tx", 0L).coerceAtLeast(0L)
        vpnTethering.value = p.getBoolean("vpn_tethering", false)
        proxyPort.value = p.getInt("proxy_port", 8080)
        leakProtection.value = p.getBoolean("leak_protection", true)
        blockIpv6.value = p.getBoolean("block_ipv6", true)
        webrtcProtect.value = p.getBoolean("webrtc_protect", true)
        stealthAntiDpi.value = p.getBoolean("stealth_anti_dpi", false)
        xorScramble.value = p.getBoolean("xor_scramble", false)
        dohEnabled.value = p.getBoolean("doh_enabled", false)
        bypassIranianWebsites.value = p.getBoolean("bypass_ir_sites", true)
        bypassLan.value = p.getBoolean("bypass_lan", true)
        strictTunnelDns.value = p.getBoolean("strict_tunnel_dns", true)
        keepAliveHeartbeat.value = p.getBoolean("keep_alive_heartbeat", true)
        autoConnectOnLaunch.value = p.getBoolean("auto_connect_on_launch", false)
        showNotifSpeed.value = p.getBoolean("show_notif_speed", true)
        lastPingScanTimeMs.value = p.getLong("last_ping_scan_time_ms", 0L)
        lastPingNetworkKey.value = p.getString("last_ping_network_key", "") ?: ""
        pingCacheMinutes.value = p.getInt("ping_cache_minutes", 15).coerceIn(1, 180)
        irAppsSeeded.value = p.getBoolean("ir_apps_seeded", false)
        multiHopEnabled.value = p.getBoolean("multi_hop_enabled", false)
        val savedEntry = p.getString("multi_hop_entry_id", null)?.takeIf { it.isNotBlank() }
        val savedExit = p.getString("multi_hop_exit_id", null)?.takeIf { it.isNotBlank() }
        val defaultMhMode = if (savedEntry != null && savedExit != null) "manual" else "smart"
        multiHopMode.value = p.getString("multi_hop_mode", defaultMhMode) ?: defaultMhMode
        multiHopEntryId.value = savedEntry
        multiHopExitId.value = savedExit
        autoProtocolFallback.value = p.getBoolean("auto_protocol_fallback", false)
        val rawMozTransport = p.getString("mozilla_transport", "auto") ?: "auto"
        mozillaTransport.value = if (rawMozTransport in setOf("auto", "h2", "h3", "h1")) rawMozTransport else "auto"
        mozillaUseSmartTile.value = p.getBoolean("mozilla_use_smart_tile", true)
        mozillaAutoSwitchAccounts.value = p.getBoolean("mozilla_auto_switch_accounts", true)
        mozillaSwitchThreshold.value = p.getInt("mozilla_switch_threshold", 95).coerceIn(50, 99)
        mozillaPingCacheMinutes.value = p.getInt("mozilla_ping_cache_minutes", 15).coerceIn(1, 180)
        mozillaLastPingScanTimeMs.value = p.getLong("mozilla_last_ping_scan_time_ms", 0L)
        mozillaLastPingNetworkKey.value = p.getString("mozilla_last_ping_network_key", "") ?: ""
        mozillaCachedPingsJson.value = p.getString("mozilla_cached_pings_json", "") ?: ""
        mozillaSelectedCountry.value = p.getString("mozilla_selected_country", "") ?: ""
        mozillaFavoriteCountries.value = p.getStringSet("mozilla_favorite_countries", emptySet())
            ?.map { it.trim().uppercase() }
            ?.filter { it.isNotEmpty() }
            ?.toSet() ?: emptySet()
        urnetworkUseSmartTile.value = p.getBoolean("urnetwork_use_smart_tile", true)
        urnetworkSelectedLocationId.value = p.getString("urnetwork_selected_location_id", "") ?: ""
        urnetworkFavoriteLocations.value = p.getStringSet("urnetwork_favorite_locations", emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet() ?: emptySet()
        urnetworkAutoSwitchAccount.value = p.getBoolean("urnetwork_auto_switch_account", true)
        urnetworkPingCacheMinutes.value = p.getInt("urnetwork_ping_cache_minutes", 15).coerceIn(1, 180)
        urnetworkLastPingScanTimeMs.value = p.getLong("urnetwork_last_ping_scan_time_ms", 0L)
        urnetworkLastPingNetworkKey.value = p.getString("urnetwork_last_ping_network_key", "") ?: ""
        urnetworkCachedPingsJson.value = p.getString("urnetwork_cached_pings_json", "") ?: ""
        amneziaTransport.value = p.getString("amnezia_transport", "auto") ?: "auto"
        amneziaUseSmartTile.value = p.getBoolean("amnezia_use_smart_tile", true)
        amneziaAutoSwitchAccounts.value = p.getBoolean("amnezia_auto_switch_accounts", true)
        amneziaPingCacheMinutes.value = p.getInt("amnezia_ping_cache_minutes", 15).coerceIn(1, 180)
        amneziaLastPingScanTimeMs.value = p.getLong("amnezia_last_ping_scan_time_ms", 0L)
        amneziaLastPingNetworkKey.value = p.getString("amnezia_last_ping_network_key", "") ?: ""
        amneziaSelectedServerId.value = p.getString("amnezia_selected_server_id", "") ?: ""
        amneziaFavoriteServers.value = p.getStringSet("amnezia_favorite_servers", emptySet())
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        amneziaAwgPreset.value = p.getString("amnezia_awg_preset", "anti_dpi") ?: "anti_dpi"

        psiphonTransport.value = p.getString("psiphon_transport", "auto") ?: "auto"
        psiphonUseSmartTile.value = p.getBoolean("psiphon_use_smart_tile", true)
        psiphonAutoSwitchAccounts.value = p.getBoolean("psiphon_auto_switch_accounts", true)
        psiphonPingCacheMinutes.value = p.getInt("psiphon_ping_cache_minutes", 15).coerceIn(1, 180)
        psiphonLastPingScanTimeMs.value = p.getLong("psiphon_last_ping_scan_time_ms", 0L)
        psiphonLastPingNetworkKey.value = p.getString("psiphon_last_ping_network_key", "") ?: ""
        psiphonSelectedRegionId.value = p.getString("psiphon_selected_region_id", "") ?: ""
        psiphonFavoriteRegions.value = p.getStringSet("psiphon_favorite_regions", emptySet())
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        psiphonFrontingEnabled.value = p.getBoolean("psiphon_fronting_enabled", true)
        psiphonUpstreamProxy.value = p.getString("psiphon_upstream_proxy", "") ?: ""

        windscribeTransport.value = p.getString("windscribe_transport", "auto") ?: "auto"
        windscribeUseSmartTile.value = p.getBoolean("windscribe_use_smart_tile", true)
        windscribeAutoSwitchAccounts.value = p.getBoolean("windscribe_auto_switch_accounts", true)
        windscribePingCacheMinutes.value = p.getInt("windscribe_ping_cache_minutes", 15).coerceIn(1, 180)
        windscribeLastPingScanTimeMs.value = p.getLong("windscribe_last_ping_scan_time_ms", 0L)
        windscribeLastPingNetworkKey.value = p.getString("windscribe_last_ping_network_key", "") ?: ""
        windscribeSelectedLocationId.value = p.getString("windscribe_selected_location_id", "") ?: ""
        windscribeFavoriteLocations.value = p.getStringSet("windscribe_favorite_locations", emptySet())
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        windscribeCircumventCensorship.value = p.getBoolean("windscribe_circumvent_censorship", true)
        windscribeRobertBlockAds.value = p.getBoolean("windscribe_robert_ads", true)
        windscribeRobertBlockMalware.value = p.getBoolean("windscribe_robert_malware", true)
        windscribeRobertBlockSocial.value = p.getBoolean("windscribe_robert_social", false)
        windscribeMacSpoofing.value = p.getBoolean("windscribe_mac_spoofing", false)

        val rawEngine = p.getString("last_vpn_engine", "openvpn") ?: "openvpn"
        lastVpnEngine.value = when (rawEngine) {
            "mozilla", "urnetwork", "amnezia", "psiphon", "windscribe", "custom" -> rawEngine
            else -> "openvpn"
        }
        lastCustomWorkspaceId.value = p.getString("last_custom_workspace_id", null)?.takeIf { it.isNotBlank() }
        loaded = true
        prefsLoaded.value = true
    }

    /** Re-reads the preferences (after a Google restore wrote them). */
    @Synchronized
    fun reload(c: Context) { loaded = false; load(c) }
    fun setKillSwitch(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("kill_switch", v).apply(); killSwitch.value = v }
    fun setRequirePfs(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("require_pfs", v).apply(); requirePfs.value = v }
    fun setPerAppEnabled(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("per_app", v).apply(); perAppEnabled.value = v }
    fun setPerAppBypass(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("per_app_bypass", v).apply(); perAppBypass.value = v }
    fun setPerAppPackages(c: Context, v: Set<String>) {
        load(c); prefs(c).edit().putStringSet("per_app_pkgs", v.toSet()).apply(); perAppPackages.value = v.toSet()
    }
    fun setIrAppsSeeded(c: Context, v: Boolean) {
        load(c); prefs(c).edit().putBoolean("ir_apps_seeded", v).apply(); irAppsSeeded.value = v
    }
    fun setProtoUdp(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("proto_udp", v).apply(); protoUdp.value = v }
    fun setTransportMode(c: Context, v: String) { load(c); prefs(c).edit().putString("transport_mode", v).apply(); transportMode.value = v }
    fun setAutoTune(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("auto_tune", v).apply(); autoTune.value = v }
    fun setMtuMode(c: Context, v: String) { load(c); prefs(c).edit().putString("mtu_mode", v).apply(); mtuMode.value = v }
    fun setWifiMtu(c: Context, v: Int) { val clamped = v.coerceIn(1280, 1500); load(c); prefs(c).edit().putInt("wifi_mtu", clamped).apply(); wifiMtu.value = clamped }
    fun setMobileMtu(c: Context, v: Int) { val clamped = v.coerceIn(1280, 1500); load(c); prefs(c).edit().putInt("mobile_mtu", clamped).putInt("mobile_data_mtu", clamped).apply(); mobileMtu.value = clamped }
    @Synchronized
    fun addLifetimeData(c: Context, rx: Long, tx: Long) {
        if (rx <= 0 && tx <= 0) return
        load(c)
        val nRx = lifetimeRx.value + rx.coerceAtLeast(0L)
        val nTx = lifetimeTx.value + tx.coerceAtLeast(0L)
        prefs(c).edit().putLong("lifetime_rx", nRx).putLong("lifetime_tx", nTx).apply()
        lifetimeRx.value = nRx
        lifetimeTx.value = nTx
    }
    @Synchronized
    fun setLifetimeData(c: Context, rx: Long, tx: Long) {
        load(c)
        val safeRx = rx.coerceAtLeast(0L)
        val safeTx = tx.coerceAtLeast(0L)
        prefs(c).edit().putLong("lifetime_rx", safeRx).putLong("lifetime_tx", safeTx).apply()
        lifetimeRx.value = safeRx
        lifetimeTx.value = safeTx
    }
    @Synchronized
    fun resetLifetimeData(c: Context) {
        load(c)
        prefs(c).edit().putLong("lifetime_rx", 0L).putLong("lifetime_tx", 0L).apply()
        lifetimeRx.value = 0L
        lifetimeTx.value = 0L
    }
    fun setUseSmartTile(c: Context, v: Boolean) {
        load(c)
        prefs(c).edit().putBoolean("use_smart_tile", v).apply()
        useSmartTile.value = v
    }
    fun setVpnTethering(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("vpn_tethering", v).apply(); vpnTethering.value = v }
    fun setProxyPort(c: Context, v: Int) { load(c); prefs(c).edit().putInt("proxy_port", v).apply(); proxyPort.value = v }
    fun setLeakProtection(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("leak_protection", v).apply(); leakProtection.value = v }
    fun setBlockIpv6(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("block_ipv6", v).apply(); blockIpv6.value = v }
    fun setWebrtcProtect(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("webrtc_protect", v).apply(); webrtcProtect.value = v }
    fun setStealthAntiDpi(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("stealth_anti_dpi", v).apply(); stealthAntiDpi.value = v }
    fun setXorScramble(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("xor_scramble", v).apply(); xorScramble.value = v }
    fun setDohEnabled(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("doh_enabled", v).apply(); dohEnabled.value = v }
    fun setBypassIranianWebsites(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("bypass_ir_sites", v).apply(); bypassIranianWebsites.value = v }
    fun setBypassLan(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("bypass_lan", v).apply(); bypassLan.value = v }
    fun setStrictTunnelDns(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("strict_tunnel_dns", v).apply(); strictTunnelDns.value = v }
    fun setKeepAliveHeartbeat(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("keep_alive_heartbeat", v).apply(); keepAliveHeartbeat.value = v }
    fun setAutoConnectOnLaunch(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("auto_connect_on_launch", v).apply(); autoConnectOnLaunch.value = v }
    fun setShowNotifSpeed(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("show_notif_speed", v).apply(); showNotifSpeed.value = v }
    fun setMultiHopEnabled(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("multi_hop_enabled", v).apply(); multiHopEnabled.value = v }
    fun setMultiHopMode(c: Context, v: String) {
        val clean = if (v == "manual") "manual" else "smart"
        load(c)
        prefs(c).edit().putString("multi_hop_mode", clean).apply()
        multiHopMode.value = clean
    }
    fun setMultiHopEntryId(c: Context, v: String?) {
        val clean = v?.takeIf { it.isNotBlank() }
        load(c)
        val ed = prefs(c).edit()
        if (clean == null) ed.remove("multi_hop_entry_id") else ed.putString("multi_hop_entry_id", clean)
        ed.apply()
        multiHopEntryId.value = clean
    }
    fun setMultiHopExitId(c: Context, v: String?) {
        val clean = v?.takeIf { it.isNotBlank() }
        load(c)
        val ed = prefs(c).edit()
        if (clean == null) ed.remove("multi_hop_exit_id") else ed.putString("multi_hop_exit_id", clean)
        ed.apply()
        multiHopExitId.value = clean
    }
    fun setAutoProtocolFallback(c: Context, v: Boolean) {
        load(c)
        prefs(c).edit().putBoolean("auto_protocol_fallback", v).apply()
        autoProtocolFallback.value = v
    }
    fun setMozillaTransport(c: Context, v: String) {
        val clean = if (v in setOf("auto", "h2", "h3", "h1")) v else "auto"
        load(c)
        prefs(c).edit().putString("mozilla_transport", clean).apply()
        mozillaTransport.value = clean
    }
    fun setLastVpnEngine(c: Context, v: String) {
        val clean = when (v) {
            "mozilla", "urnetwork", "amnezia", "psiphon", "windscribe", "custom" -> v
            else -> "openvpn"
        }
        load(c)
        prefs(c).edit().putString("last_vpn_engine", clean).apply()
        lastVpnEngine.value = clean
    }
    fun setLastCustomWorkspaceId(c: Context, id: String?) {
        val clean = id?.takeIf { it.isNotBlank() }
        load(c)
        val ed = prefs(c).edit()
        if (clean == null) ed.remove("last_custom_workspace_id") else ed.putString("last_custom_workspace_id", clean)
        ed.apply()
        lastCustomWorkspaceId.value = clean
    }
    fun setMozillaUseSmartTile(c: Context, v: Boolean) {
        load(c)
        prefs(c).edit().putBoolean("mozilla_use_smart_tile", v).apply()
        mozillaUseSmartTile.value = v
    }
    fun setMozillaAutoSwitchAccounts(c: Context, v: Boolean) {
        load(c)
        prefs(c).edit().putBoolean("mozilla_auto_switch_accounts", v).apply()
        mozillaAutoSwitchAccounts.value = v
    }
    fun setMozillaSwitchThreshold(c: Context, v: Int) {
        val clamped = v.coerceIn(50, 99)
        load(c)
        prefs(c).edit().putInt("mozilla_switch_threshold", clamped).apply()
        mozillaSwitchThreshold.value = clamped
    }
    fun setMozillaPingCacheMinutes(c: Context, v: Int) {
        val clamped = v.coerceIn(1, 180)
        load(c)
        prefs(c).edit().putInt("mozilla_ping_cache_minutes", clamped).commit()
        mozillaPingCacheMinutes.value = clamped
    }
    fun setMozillaSelectedCountry(c: Context, countryCode: String) {
        val clean = countryCode.trim()
        load(c)
        prefs(c).edit().putString("mozilla_selected_country", clean).apply()
        mozillaSelectedCountry.value = clean
    }
    fun setMozillaFavoriteCountries(c: Context, codes: Set<String>) {
        val clean = codes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        load(c)
        prefs(c).edit().putStringSet("mozilla_favorite_countries", clean).apply()
        mozillaFavoriteCountries.value = clean
    }
    fun toggleMozillaFavoriteCountry(c: Context, countryCode: String) {
        val clean = countryCode.trim().uppercase()
        if (clean.isEmpty()) return
        load(c)
        val cur = mozillaFavoriteCountries.value.toMutableSet()
        if (clean in cur) cur.remove(clean) else cur.add(clean)
        setMozillaFavoriteCountries(c, cur)
    }
    fun setMozillaLastPingNetworkKey(c: Context, key: String) {
        load(c)
        prefs(c).edit().putString("mozilla_last_ping_network_key", key).commit()
        mozillaLastPingNetworkKey.value = key
    }
    fun setMozillaPingScanResult(c: Context, timeMs: Long, networkKey: String?, pingsJson: String) {
        load(c)
        val ed = prefs(c).edit()
            .putLong("mozilla_last_ping_scan_time_ms", timeMs)
            .putString("mozilla_cached_pings_json", pingsJson)
        if (!networkKey.isNullOrBlank()) {
            ed.putString("mozilla_last_ping_network_key", networkKey)
        }
        ed.commit()
        mozillaLastPingScanTimeMs.value = timeMs
        mozillaCachedPingsJson.value = pingsJson
        if (!networkKey.isNullOrBlank()) {
            mozillaLastPingNetworkKey.value = networkKey
        }
    }
    fun clearMozillaPingCache(c: Context) {
        load(c)
        prefs(c).edit()
            .remove("mozilla_last_ping_scan_time_ms")
            .remove("mozilla_last_ping_network_key")
            .remove("mozilla_cached_pings_json")
            .commit()
        mozillaLastPingScanTimeMs.value = 0L
        mozillaLastPingNetworkKey.value = ""
        mozillaCachedPingsJson.value = ""
    }
    fun isMozillaPingCacheExpired(c: Context): Boolean {
        load(c)
        val lastScan = mozillaLastPingScanTimeMs.value
        if (lastScan <= 0L) return true
        val durationMs = mozillaPingCacheMinutes.value * 60_000L
        return (System.currentTimeMillis() - lastScan) >= durationMs
    }

    fun setUrnetworkUseSmartTile(c: Context, v: Boolean) {
        load(c)
        prefs(c).edit().putBoolean("urnetwork_use_smart_tile", v).apply()
        urnetworkUseSmartTile.value = v
    }

    fun setUrnetworkSelectedLocationId(c: Context, locId: String) {
        val clean = locId.trim()
        load(c)
        prefs(c).edit().putString("urnetwork_selected_location_id", clean).apply()
        urnetworkSelectedLocationId.value = clean
    }

    fun setUrnetworkFavoriteLocations(c: Context, ids: Set<String>) {
        val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        load(c)
        prefs(c).edit().putStringSet("urnetwork_favorite_locations", clean).apply()
        urnetworkFavoriteLocations.value = clean
    }

    fun toggleUrnetworkFavoriteLocation(c: Context, locId: String) {
        val clean = locId.trim()
        if (clean.isEmpty()) return
        load(c)
        val cur = urnetworkFavoriteLocations.value.toMutableSet()
        if (clean in cur) cur.remove(clean) else cur.add(clean)
        setUrnetworkFavoriteLocations(c, cur)
    }

    fun setUrnetworkAutoSwitchAccount(c: Context, v: Boolean) {
        load(c)
        prefs(c).edit().putBoolean("urnetwork_auto_switch_account", v).apply()
        urnetworkAutoSwitchAccount.value = v
    }

    fun setUrnetworkPingCacheMinutes(c: Context, v: Int) {
        val clamped = v.coerceIn(1, 180)
        load(c)
        prefs(c).edit().putInt("urnetwork_ping_cache_minutes", clamped).apply()
        urnetworkPingCacheMinutes.value = clamped
    }

    fun setUrnetworkLastPingScanTimeMs(c: Context, timeMs: Long, networkKey: String? = null) {
        load(c)
        val netKey = networkKey ?: NetworkWatch.currentNetworkKey() ?: ""
        prefs(c).edit()
            .putLong("urnetwork_last_ping_scan_time_ms", timeMs)
            .putString("urnetwork_last_ping_network_key", netKey)
            .apply()
        urnetworkLastPingScanTimeMs.value = timeMs
        urnetworkLastPingNetworkKey.value = netKey
    }

    fun clearUrnetworkPingCache(c: Context) {
        load(c)
        prefs(c).edit()
            .remove("urnetwork_last_ping_scan_time_ms")
            .remove("urnetwork_last_ping_network_key")
            .remove("urnetwork_cached_pings_json")
            .apply()
        urnetworkLastPingScanTimeMs.value = 0L
        urnetworkLastPingNetworkKey.value = ""
        urnetworkCachedPingsJson.value = ""
    }

    fun isUrnetworkPingCacheExpired(c: Context): Boolean {
        load(c)
        val lastScan = urnetworkLastPingScanTimeMs.value
        if (lastScan <= 0L) return true
        val durationMs = urnetworkPingCacheMinutes.value * 60_000L
        return (System.currentTimeMillis() - lastScan) >= durationMs
    }
    fun hasValidMultiHopPair(): Boolean {
        val en = multiHopEntryId.value
        val ex = multiHopExitId.value
        return multiHopEnabled.value && !en.isNullOrBlank() && !ex.isNullOrBlank() && en != ex
    }
    fun setLastPingScanTimeMs(c: Context, v: Long, networkKey: String? = null) {
        load(c)
        val editor = prefs(c).edit().putLong("last_ping_scan_time_ms", v)
        if (!networkKey.isNullOrBlank()) {
            editor.putString("last_ping_network_key", networkKey)
        }
        editor.commit()
        lastPingScanTimeMs.value = v
        if (!networkKey.isNullOrBlank()) {
            lastPingNetworkKey.value = networkKey
        }
    }

    fun setLastPingNetworkKey(c: Context, key: String) {
        load(c)
        prefs(c).edit().putString("last_ping_network_key", key).commit()
        lastPingNetworkKey.value = key
    }

    fun clearPingCache(c: Context) {
        load(c)
        prefs(c).edit()
            .remove("last_ping_scan_time_ms")
            .remove("last_ping_network_key")
            .commit()
        lastPingScanTimeMs.value = 0L
        lastPingNetworkKey.value = ""
    }

    fun getPingCacheMinutes(c: Context): Int { load(c); return pingCacheMinutes.value }
    fun setPingCacheMinutes(c: Context, v: Int) {
        load(c)
        val clamped = v.coerceIn(1, 180)
        prefs(c).edit().putInt("ping_cache_minutes", clamped).commit()
        pingCacheMinutes.value = clamped
    }
    
    fun isPingCacheExpired(c: Context): Boolean {
        load(c)
        val lastScan = lastPingScanTimeMs.value
        if (lastScan <= 0L) return true
        val durationMs = pingCacheMinutes.value * 60_000L
        return (System.currentTimeMillis() - lastScan) >= durationMs
    }
    
    fun getPingCacheRemainingMinutes(c: Context): Int {
        load(c)
        val lastScan = lastPingScanTimeMs.value
        if (lastScan <= 0L) return 0
        val durationMs = pingCacheMinutes.value * 60_000L
        val remainingMs = ((lastScan + durationMs) - System.currentTimeMillis()).coerceAtLeast(0L)
        return kotlin.math.ceil(remainingMs / 60_000.0).toInt()
    }

    // ---- AmneziaVPN Setters ----
    fun setAmneziaTransport(c: Context, v: String) {
        val clean = if (v in setOf("auto", "awg", "cloak", "vless", "tcp")) v else "auto"
        load(c); prefs(c).edit().putString("amnezia_transport", clean).apply(); amneziaTransport.value = clean
    }
    fun setAmneziaUseSmartTile(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("amnezia_use_smart_tile", v).apply(); amneziaUseSmartTile.value = v }
    fun setAmneziaAutoSwitchAccounts(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("amnezia_auto_switch_accounts", v).apply(); amneziaAutoSwitchAccounts.value = v }
    fun setAmneziaPingCacheMinutes(c: Context, v: Int) { val clamped = v.coerceIn(1, 180); load(c); prefs(c).edit().putInt("amnezia_ping_cache_minutes", clamped).commit(); amneziaPingCacheMinutes.value = clamped }
    fun setAmneziaSelectedServerId(c: Context, id: String) { load(c); prefs(c).edit().putString("amnezia_selected_server_id", id.trim()).apply(); amneziaSelectedServerId.value = id.trim() }
    fun toggleAmneziaFavoriteServer(c: Context, id: String) {
        val clean = id.trim(); if (clean.isEmpty()) return
        load(c)
        val next = amneziaFavoriteServers.value.toMutableSet()
        if (clean in next) next.remove(clean) else next.add(clean)
        prefs(c).edit().putStringSet("amnezia_favorite_servers", next).apply()
        amneziaFavoriteServers.value = next
    }
    fun setAmneziaPingScanResult(c: Context, timeMs: Long, networkKey: String?) {
        load(c)
        val ed = prefs(c).edit().putLong("amnezia_last_ping_scan_time_ms", timeMs)
        if (!networkKey.isNullOrBlank()) ed.putString("amnezia_last_ping_network_key", networkKey)
        ed.commit()
        amneziaLastPingScanTimeMs.value = timeMs
        if (!networkKey.isNullOrBlank()) amneziaLastPingNetworkKey.value = networkKey
    }
    fun clearAmneziaPingCache(c: Context) {
        load(c); prefs(c).edit().remove("amnezia_last_ping_scan_time_ms").remove("amnezia_last_ping_network_key").commit()
        amneziaLastPingScanTimeMs.value = 0L; amneziaLastPingNetworkKey.value = ""
    }
    fun setAmneziaAwgPreset(c: Context, preset: String) {
        val clean = if (preset in setOf("anti_dpi", "balanced", "standard")) preset else "anti_dpi"
        load(c); prefs(c).edit().putString("amnezia_awg_preset", clean).apply(); amneziaAwgPreset.value = clean
    }

    // ---- Psiphon Setters ----
    fun setPsiphonTransport(c: Context, v: String) {
        val clean = if (v in setOf("auto", "ossh", "meek", "quic", "fragment")) v else "auto"
        load(c); prefs(c).edit().putString("psiphon_transport", clean).apply(); psiphonTransport.value = clean
    }
    fun setPsiphonUseSmartTile(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("psiphon_use_smart_tile", v).apply(); psiphonUseSmartTile.value = v }
    fun setPsiphonAutoSwitchAccounts(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("psiphon_auto_switch_accounts", v).apply(); psiphonAutoSwitchAccounts.value = v }
    fun setPsiphonPingCacheMinutes(c: Context, v: Int) { val clamped = v.coerceIn(1, 180); load(c); prefs(c).edit().putInt("psiphon_ping_cache_minutes", clamped).commit(); psiphonPingCacheMinutes.value = clamped }
    fun setPsiphonSelectedRegionId(c: Context, id: String) { load(c); prefs(c).edit().putString("psiphon_selected_region_id", id.trim()).apply(); psiphonSelectedRegionId.value = id.trim() }
    fun togglePsiphonFavoriteRegion(c: Context, id: String) {
        val clean = id.trim(); if (clean.isEmpty()) return
        load(c)
        val next = psiphonFavoriteRegions.value.toMutableSet()
        if (clean in next) next.remove(clean) else next.add(clean)
        prefs(c).edit().putStringSet("psiphon_favorite_regions", next).apply()
        psiphonFavoriteRegions.value = next
    }
    fun setPsiphonPingScanResult(c: Context, timeMs: Long, networkKey: String?) {
        load(c)
        val ed = prefs(c).edit().putLong("psiphon_last_ping_scan_time_ms", timeMs)
        if (!networkKey.isNullOrBlank()) ed.putString("psiphon_last_ping_network_key", networkKey)
        ed.commit()
        psiphonLastPingScanTimeMs.value = timeMs
        if (!networkKey.isNullOrBlank()) psiphonLastPingNetworkKey.value = networkKey
    }
    fun clearPsiphonPingCache(c: Context) {
        load(c); prefs(c).edit().remove("psiphon_last_ping_scan_time_ms").remove("psiphon_last_ping_network_key").commit()
        psiphonLastPingScanTimeMs.value = 0L; psiphonLastPingNetworkKey.value = ""
    }
    fun setPsiphonFrontingEnabled(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("psiphon_fronting_enabled", v).apply(); psiphonFrontingEnabled.value = v }
    fun setPsiphonUpstreamProxy(c: Context, v: String) { load(c); prefs(c).edit().putString("psiphon_upstream_proxy", v.trim()).apply(); psiphonUpstreamProxy.value = v.trim() }

    // ---- Windscribe Setters ----
    fun setWindscribeTransport(c: Context, v: String) {
        val clean = if (v in setOf("auto", "wireguard", "ikev2", "udp", "tcp", "stealth", "wstunnel")) v else "auto"
        load(c); prefs(c).edit().putString("windscribe_transport", clean).apply(); windscribeTransport.value = clean
    }
    fun setWindscribeUseSmartTile(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_use_smart_tile", v).apply(); windscribeUseSmartTile.value = v }
    fun setWindscribeAutoSwitchAccounts(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_auto_switch_accounts", v).apply(); windscribeAutoSwitchAccounts.value = v }
    fun setWindscribePingCacheMinutes(c: Context, v: Int) { val clamped = v.coerceIn(1, 180); load(c); prefs(c).edit().putInt("windscribe_ping_cache_minutes", clamped).commit(); windscribePingCacheMinutes.value = clamped }
    fun setWindscribeSelectedLocationId(c: Context, id: String) { load(c); prefs(c).edit().putString("windscribe_selected_location_id", id.trim()).apply(); windscribeSelectedLocationId.value = id.trim() }
    fun toggleWindscribeFavoriteLocation(c: Context, id: String) {
        val clean = id.trim(); if (clean.isEmpty()) return
        load(c)
        val next = windscribeFavoriteLocations.value.toMutableSet()
        if (clean in next) next.remove(clean) else next.add(clean)
        prefs(c).edit().putStringSet("windscribe_favorite_locations", next).apply()
        windscribeFavoriteLocations.value = next
    }
    fun setWindscribePingScanResult(c: Context, timeMs: Long, networkKey: String?) {
        load(c)
        val ed = prefs(c).edit().putLong("windscribe_last_ping_scan_time_ms", timeMs)
        if (!networkKey.isNullOrBlank()) ed.putString("windscribe_last_ping_network_key", networkKey)
        ed.commit()
        windscribeLastPingScanTimeMs.value = timeMs
        if (!networkKey.isNullOrBlank()) windscribeLastPingNetworkKey.value = networkKey
    }
    fun clearWindscribePingCache(c: Context) {
        load(c); prefs(c).edit().remove("windscribe_last_ping_scan_time_ms").remove("windscribe_last_ping_network_key").commit()
        windscribeLastPingScanTimeMs.value = 0L; windscribeLastPingNetworkKey.value = ""
    }
    fun setWindscribeCircumventCensorship(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_circumvent_censorship", v).apply(); windscribeCircumventCensorship.value = v }
    fun setWindscribeRobertBlockAds(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_robert_ads", v).apply(); windscribeRobertBlockAds.value = v }
    fun setWindscribeRobertBlockMalware(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_robert_malware", v).apply(); windscribeRobertBlockMalware.value = v }
    fun setWindscribeRobertBlockSocial(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_robert_social", v).apply(); windscribeRobertBlockSocial.value = v }
    fun setWindscribeMacSpoofing(c: Context, v: Boolean) { load(c); prefs(c).edit().putBoolean("windscribe_mac_spoofing", v).apply(); windscribeMacSpoofing.value = v }
}
