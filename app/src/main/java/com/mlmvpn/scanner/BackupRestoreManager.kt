package com.mlmvpn.scanner

import android.content.Context
import android.util.Base64
import com.mlmvpn.scanner.mozilla.MozillaCoreClient
import com.mlmvpn.scanner.mozilla.MozillaDataUsageTracker
import com.mlmvpn.scanner.mozilla.MozillaHistoryStore
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.openvpn.ConnectionHistoryItem
import com.mlmvpn.scanner.openvpn.ConnectionHistoryStore
import com.mlmvpn.scanner.openvpn.CustomVpnStore
import com.mlmvpn.scanner.openvpn.DnsStore
import com.mlmvpn.scanner.openvpn.OpenVpnRepository
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.MozillaTileService
import com.mlmvpn.scanner.quick.UrnetworkTileService
import com.mlmvpn.scanner.quick.VpnTileService
import com.mlmvpn.scanner.urnetwork.UrnetworkDataUsageTracker
import com.mlmvpn.scanner.urnetwork.UrnetworkHistoryStore
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupInventory(
    val accounts: Int,
    val servers: Int,
    val favorites: Int,
    val customDns: Int,
    val historySessions: Int,
    val splitAppsCount: Int,
    val multiHopEnabled: Boolean,
    val themeName: String,
    val language: String,
    val mozillaAccounts: Int = 0,
    val mozillaHistorySessions: Int = 0
)

data class BackupRestoreSummary(
    val success: Boolean,
    val accountsRestored: Int = 0,
    val serversRestored: Int = 0,
    val customDnsRestored: Int = 0,
    val historyRestored: Int = 0,
    val mozillaAccountsRestored: Int = 0,
    val mozillaHistoryRestored: Int = 0,
    val restoredLanguage: String? = null,
    val restoredSecureFlag: Boolean? = null
)

object BackupRestoreManager {

    private fun countMozillaAccountDirs(context: Context): Int {
        val loaded = MozillaManager.accounts.value.size
        if (loaded > 0) return loaded
        val accRoot = File(MozillaCoreClient.dataDir(context), "accounts")
        if (!accRoot.isDirectory) return 0
        return accRoot.listFiles()?.count { dir ->
            dir.isDirectory && File(dir, "account.json").isFile
        } ?: 0
    }

    /**
     * Packages `files/core/accounts/` (including `secret.key` and `<id>/{account,credentials}.json`)
     * into a ZIP matching Go core's `backup.go` layout so `/api/backup/import` can restore passwords
     * and refresh tokens seamlessly.
     */
    internal fun zipMozillaAccountsDir(coreDir: File): ByteArray? {
        val accountsDir = File(coreDir, "accounts")
        if (!accountsDir.isDirectory) return null
        val entries = mutableListOf<Pair<String, File>>()
        val secretKey = File(accountsDir, "secret.key")
        if (secretKey.isFile) entries.add("accounts/secret.key" to secretKey)
        accountsDir.listFiles()?.forEach { sub ->
            if (sub.isDirectory) {
                listOf("account.json", "credentials.json").forEach { fname ->
                    val f = File(sub, fname)
                    if (f.isFile) entries.add("accounts/${sub.name}/$fname" to f)
                }
            }
        }
        if (entries.none { it.first.endsWith("credentials.json") || it.first.endsWith("account.json") }) {
            return null
        }
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (relPath, file) ->
                zos.putNextEntry(ZipEntry(relPath))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    internal fun extractMozillaAccountsZipFallback(coreDir: File, zipBytes: ByteArray): Int {
        val targetRoot = File(coreDir, "accounts").canonicalFile
        if (!targetRoot.exists()) targetRoot.mkdirs()
        val restoredIds = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val clean = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && clean.startsWith("accounts/")) {
                    val rel = clean.removePrefix("accounts/")
                    val validSingle = rel == "secret.key"
                    val parts = rel.split('/')
                    val validSub = parts.size == 2 &&
                        parts[0].matches(Regex("[A-Za-z0-9_-]{1,64}")) &&
                        (parts[1] == "account.json" || parts[1] == "credentials.json")
                    if (validSingle || validSub) {
                        val outFile = File(targetRoot, rel).canonicalFile
                        if (outFile.path.startsWith(targetRoot.path + File.separator)) {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { zis.copyTo(it) }
                            if (validSub && parts[1] == "account.json") {
                                restoredIds.add(parts[0])
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return restoredIds.size
    }

    fun inspectCurrent(context: Context): BackupInventory {
        VpnPrefs.load(context)
        DnsStore.load(context)
        ConnectionHistoryStore.load(context)
        MozillaHistoryStore.load(context)
        MozillaDataUsageTracker.load(context)
        AppThemeManager.load(context)
        val data = OpenVpnRepository.get(context).data.value
        return BackupInventory(
            accounts = data.accounts.size,
            servers = data.profiles.size,
            favorites = data.profiles.count { it.favorite },
            customDns = DnsStore.custom.value.size,
            historySessions = ConnectionHistoryStore.history.value.size,
            splitAppsCount = VpnPrefs.perAppPackages.value.size,
            multiHopEnabled = VpnPrefs.multiHopEnabled.value,
            themeName = AppThemeManager.currentTheme.value.name,
            language = LocaleHelper.getLanguage(context),
            mozillaAccounts = countMozillaAccountDirs(context),
            mozillaHistorySessions = MozillaHistoryStore.history.value.size
        )
    }

    fun exportBackup(context: Context): String {
        VpnPrefs.load(context)
        DnsStore.load(context)
        ConnectionHistoryStore.load(context)
        MozillaHistoryStore.load(context)
        MozillaDataUsageTracker.load(context)
        UrnetworkHistoryStore.load(context)
        UrnetworkDataUsageTracker.load(context)
        AppThemeManager.load(context)

        val root = OpenVpnRepository.get(context).exportBackup(context, includePasswords = true)
        root.put("backup_format", 3)
        root.put("exported_at", System.currentTimeMillis())

        // 1. Include Connection History + Permanent Per-Server Lifetime Stats
        val historyArr = JSONArray()
        for (item in ConnectionHistoryStore.history.value) {
            historyArr.put(JSONObject().apply {
                put("id", item.id)
                put("start_time", item.startTimeMs)
                put("end_time", item.endTimeMs ?: 0L)
                put("server", item.serverName)
                put("flag", item.serverFlag)
                put("duration", item.durationSeconds)
                put("status", item.status)
                put("exit_ip", item.exitIp.orEmpty())
                put("rx_bytes", item.rxBytes)
                put("tx_bytes", item.txBytes)
                put("protocol", item.protocol)
                item.latencyMs?.let { put("latency_ms", it) }
                put("network_type", item.networkType.orEmpty())
                if (!item.workspaceId.isNullOrBlank()) put("workspace_id", item.workspaceId)
            })
        }
        root.put("connection_history", historyArr)
        root.put("lifetime_server_stats", ConnectionHistoryStore.exportLifetimeStatsJson(context))

        // 2. Include Data Usage Tracker Records
        val dataUsagePrefs = context.getSharedPreferences("vpn_data_usage_tracker_v2_prefs", Context.MODE_PRIVATE)
        val dataUsageJson = dataUsagePrefs.getString("traffic_records_json", null)
        if (dataUsageJson != null) {
            root.put("data_usage_records", JSONArray(dataUsageJson))
        }

        // 3. Isolated Mozilla VPN Accounts, History & Data Usage
        zipMozillaAccountsDir(MozillaCoreClient.dataDir(context))?.let { zipBytes ->
            root.put("mozilla_accounts_zip", Base64.encodeToString(zipBytes, Base64.NO_WRAP))
        }
        root.put("mozilla_history", MozillaHistoryStore.exportHistoryJson(context))
        root.put("mozilla_lifetime_server_stats", MozillaHistoryStore.exportLifetimeStatsJson(context))
        root.put("mozilla_data_usage_records", MozillaDataUsageTracker.exportRecordsJson(context))

        // 3b. Isolated URnetwork History & Data Usage
        root.put("urnetwork_history", UrnetworkHistoryStore.exportHistoryJson(context))
        root.put("urnetwork_lifetime_server_stats", UrnetworkHistoryStore.exportLifetimeStatsJson(context))
        root.put("urnetwork_data_usage_records", UrnetworkDataUsageTracker.exportRecordsJson(context))

        // 3c. User-created Custom VPN Workspaces
        root.put("custom_vpn_apps", CustomVpnStore.exportJson(context))

        // 4. Include ALL Extended VpnPrefs
        val prefsObj = root.optJSONObject("vpn_prefs") ?: JSONObject().apply { root.put("vpn_prefs", this) }
        prefsObj.put("kill_switch", VpnPrefs.killSwitch.value)
        prefsObj.put("require_pfs", VpnPrefs.requirePfs.value)
        prefsObj.put("per_app", VpnPrefs.perAppEnabled.value)
        prefsObj.put("per_app_bypass", VpnPrefs.perAppBypass.value)
        prefsObj.put("per_app_pkgs", JSONArray(VpnPrefs.perAppPackages.value.toList()))
        prefsObj.put("proto_udp", VpnPrefs.protoUdp.value)
        prefsObj.put("transport_mode", VpnPrefs.transportMode.value)
        prefsObj.put("use_smart_tile", VpnPrefs.useSmartTile.value)
        prefsObj.put("auto_tune", VpnPrefs.autoTune.value)
        prefsObj.put("mtu_mode", VpnPrefs.mtuMode.value)
        prefsObj.put("wifi_mtu", VpnPrefs.wifiMtu.value)
        prefsObj.put("mobile_mtu", VpnPrefs.mobileMtu.value)
        prefsObj.put("vpn_tethering", VpnPrefs.vpnTethering.value)
        prefsObj.put("proxy_port", VpnPrefs.proxyPort.value)
        prefsObj.put("leak_protection", VpnPrefs.leakProtection.value)
        prefsObj.put("stealth_anti_dpi", VpnPrefs.stealthAntiDpi.value)
        prefsObj.put("xor_scramble", VpnPrefs.xorScramble.value)
        prefsObj.put("doh_enabled", VpnPrefs.dohEnabled.value)
        prefsObj.put("block_ipv6", VpnPrefs.blockIpv6.value)
        prefsObj.put("webrtc_protect", VpnPrefs.webrtcProtect.value)
        prefsObj.put("bypass_ir_sites", VpnPrefs.bypassIranianWebsites.value)
        prefsObj.put("bypass_lan", VpnPrefs.bypassLan.value)
        prefsObj.put("strict_tunnel_dns", VpnPrefs.strictTunnelDns.value)
        prefsObj.put("keep_alive_heartbeat", VpnPrefs.keepAliveHeartbeat.value)
        prefsObj.put("auto_connect_on_launch", VpnPrefs.autoConnectOnLaunch.value)
        prefsObj.put("show_notif_speed", VpnPrefs.showNotifSpeed.value)
        prefsObj.put("ping_cache_minutes", VpnPrefs.pingCacheMinutes.value)
        prefsObj.put("lifetime_rx", VpnPrefs.lifetimeRx.value)
        prefsObj.put("lifetime_tx", VpnPrefs.lifetimeTx.value)
        prefsObj.put("ir_apps_seeded", VpnPrefs.irAppsSeeded.value)
        prefsObj.put("multi_hop_enabled", VpnPrefs.multiHopEnabled.value)
        prefsObj.put("multi_hop_mode", VpnPrefs.multiHopMode.value)
        prefsObj.put("multi_hop_entry_id", VpnPrefs.multiHopEntryId.value.orEmpty())
        prefsObj.put("multi_hop_exit_id", VpnPrefs.multiHopExitId.value.orEmpty())
        prefsObj.put("auto_protocol_fallback", VpnPrefs.autoProtocolFallback.value)
        prefsObj.put("mozilla_transport", VpnPrefs.mozillaTransport.value)
        prefsObj.put("mozilla_use_smart_tile", VpnPrefs.mozillaUseSmartTile.value)
        prefsObj.put("mozilla_auto_switch_accounts", VpnPrefs.mozillaAutoSwitchAccounts.value)
        prefsObj.put("mozilla_switch_threshold", VpnPrefs.mozillaSwitchThreshold.value)
        prefsObj.put("mozilla_ping_cache_minutes", VpnPrefs.mozillaPingCacheMinutes.value)
        prefsObj.put("mozilla_selected_country", VpnPrefs.mozillaSelectedCountry.value)
        prefsObj.put("mozilla_favorite_countries", JSONArray(VpnPrefs.mozillaFavoriteCountries.value.toList()))
        prefsObj.put("mozilla_lifetime_rx", MozillaDataUsageTracker.lifetimeRx.value)
        prefsObj.put("mozilla_lifetime_tx", MozillaDataUsageTracker.lifetimeTx.value)
        prefsObj.put("urnetwork_use_smart_tile", VpnPrefs.urnetworkUseSmartTile.value)
        prefsObj.put("urnetwork_selected_location_id", VpnPrefs.urnetworkSelectedLocationId.value)
        prefsObj.put("urnetwork_favorite_locations", JSONArray(VpnPrefs.urnetworkFavoriteLocations.value.toList()))
        prefsObj.put("urnetwork_lifetime_rx", UrnetworkDataUsageTracker.lifetimeRx.value)
        prefsObj.put("urnetwork_lifetime_tx", UrnetworkDataUsageTracker.lifetimeTx.value)

        // 5. Include App Appearance, Language & Screen Security Settings
        val secPrefs = runCatching { securePrefs(context) }.getOrNull()
        root.put("app_settings", JSONObject().apply {
            put("app_lang", LocaleHelper.getLanguage(context))
            put("app_theme", AppThemeManager.currentTheme.value.name)
            put("secure_flag", secPrefs?.getBoolean("secure", false) ?: false)
            put("last_dns_mode", secPrefs?.getString("last_dns_mode", "SMART") ?: "SMART")
        })

        return root.toString(2)
    }

    fun importBackup(context: Context, jsonStr: String): Boolean {
        return importBackupWithSummary(context, jsonStr).success
    }

    fun importBackupWithSummary(context: Context, jsonStr: String): BackupRestoreSummary {
        return runCatching {
            val root = JSONObject(jsonStr)
            val hasKnownSection = root.has("accounts") || root.has("profiles") ||
                root.has("vpn_prefs") || root.has("dns_settings") ||
                root.has("connection_history") || root.has("app_settings") ||
                root.has("mozilla_accounts_zip") || root.has("mozilla_history") ||
                root.has("mozilla_data_usage_records") ||
                root.has("urnetwork_history") || root.has("urnetwork_data_usage_records") ||
                root.has("custom_vpn_apps")
            if (!hasKnownSection) return BackupRestoreSummary(success = false)

            // Restore custom VPN workspaces first so merged profiles/accounts link immediately
            root.optJSONArray("custom_vpn_apps")?.let { arr ->
                CustomVpnStore.mergeBackupJson(context, arr)
            }

            val repo = OpenVpnRepository.get(context)

            // 1. Merge repository data
            repo.mergeBackup(context, root)

            // 2. Restore Lifetime Server Stats first
            root.optJSONArray("lifetime_server_stats")?.let { statsArr ->
                ConnectionHistoryStore.importLifetimeStatsJson(context, statsArr)
            }

            // 3. Restore OpenVPN Connection History sessions
            var historyCount = 0
            if (root.has("connection_history")) {
                val arr = root.getJSONArray("connection_history")
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val item = ConnectionHistoryItem(
                        id = obj.optString("id", "hist_${System.currentTimeMillis()}_$i"),
                        startTimeMs = obj.optLong("start_time", System.currentTimeMillis()),
                        endTimeMs = obj.optLong("end_time").takeIf { it > 0L },
                        serverName = obj.optString("server", "Unknown"),
                        serverFlag = obj.optString("flag", "🌐"),
                        durationSeconds = obj.optLong("duration", 0L),
                        status = obj.optString("status", "COMPLETED"),
                        exitIp = obj.optString("exit_ip").takeIf { it.isNotEmpty() && it != "null" },
                        rxBytes = obj.optLong("rx_bytes", 0L),
                        txBytes = obj.optLong("tx_bytes", 0L),
                        protocol = obj.optString("protocol", "OpenVPN"),
                        latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                        networkType = obj.optString("network_type").takeIf { it.isNotEmpty() && it != "null" },
                        workspaceId = obj.optString("workspace_id").takeIf { it.isNotEmpty() && it != "null" }
                    )
                    ConnectionHistoryStore.importSession(context, item)
                    historyCount++
                }
            }

            // 4. Restore Data Usage Tracker Records
            if (root.has("data_usage_records")) {
                val usageArr = root.getJSONArray("data_usage_records")
                context.getSharedPreferences("vpn_data_usage_tracker_v2_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("traffic_records_json", usageArr.toString())
                    .apply()
                DataUsageTracker.reload(context)
            }

            // 5. Restore Isolated Mozilla History & Lifetime Stats
            root.optJSONArray("mozilla_lifetime_server_stats")?.let { statsArr ->
                MozillaHistoryStore.importLifetimeStatsJson(context, statsArr)
            }
            var mozillaHistoryCount = 0
            if (root.has("mozilla_history")) {
                val arr = root.getJSONArray("mozilla_history")
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val item = ConnectionHistoryItem(
                        id = obj.optString("id", "moz_hist_${System.currentTimeMillis()}_$i"),
                        startTimeMs = obj.optLong("start_time", System.currentTimeMillis()),
                        endTimeMs = obj.optLong("end_time").takeIf { it > 0L },
                        serverName = obj.optString("server", "Mozilla Server"),
                        serverFlag = obj.optString("flag", "🌐"),
                        durationSeconds = obj.optLong("duration", 0L),
                        status = obj.optString("status", "COMPLETED"),
                        exitIp = obj.optString("exit_ip").takeIf { it.isNotEmpty() && it != "null" },
                        rxBytes = obj.optLong("rx_bytes", 0L),
                        txBytes = obj.optLong("tx_bytes", 0L),
                        protocol = obj.optString("protocol", "Mozilla VPN"),
                        latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                        networkType = obj.optString("network_type").takeIf { it.isNotEmpty() && it != "null" }
                    )
                    MozillaHistoryStore.importSession(context, item)
                    mozillaHistoryCount++
                }
            }

            // 5b. Restore Isolated URnetwork History & Lifetime Stats
            root.optJSONArray("urnetwork_lifetime_server_stats")?.let { statsArr ->
                UrnetworkHistoryStore.importLifetimeStatsJson(context, statsArr)
            }
            if (root.has("urnetwork_history")) {
                val arr = root.getJSONArray("urnetwork_history")
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val item = ConnectionHistoryItem(
                        id = obj.optString("id", "ur_hist_${System.currentTimeMillis()}_$i"),
                        startTimeMs = obj.optLong("start_time", System.currentTimeMillis()),
                        endTimeMs = obj.optLong("end_time").takeIf { it > 0L },
                        serverName = obj.optString("server", "URnetwork P2P"),
                        serverFlag = obj.optString("flag", "🌐"),
                        durationSeconds = obj.optLong("duration", 0L),
                        status = obj.optString("status", "COMPLETED"),
                        exitIp = obj.optString("exit_ip").takeIf { it.isNotEmpty() && it != "null" },
                        rxBytes = obj.optLong("rx_bytes", 0L),
                        txBytes = obj.optLong("tx_bytes", 0L),
                        protocol = obj.optString("protocol", "URnetwork P2P"),
                        latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                        networkType = obj.optString("network_type").takeIf { it.isNotEmpty() && it != "null" }
                    )
                    UrnetworkHistoryStore.importSession(context, item)
                }
            }

            // 6. Restore and apply all VpnPrefs securely
            var mozRx = 0L
            var mozTx = 0L
            root.optJSONObject("vpn_prefs")?.let { vp ->
                if (vp.has("kill_switch")) VpnPrefs.setKillSwitch(context, vp.getBoolean("kill_switch"))
                if (vp.has("require_pfs")) VpnPrefs.setRequirePfs(context, vp.getBoolean("require_pfs"))
                if (vp.has("per_app")) VpnPrefs.setPerAppEnabled(context, vp.getBoolean("per_app"))
                if (vp.has("per_app_bypass")) VpnPrefs.setPerAppBypass(context, vp.getBoolean("per_app_bypass"))
                if (vp.has("per_app_pkgs")) {
                    val arr = vp.getJSONArray("per_app_pkgs")
                    val set = mutableSetOf<String>()
                    for (i in 0 until arr.length()) set.add(arr.getString(i))
                    VpnPrefs.setPerAppPackages(context, set)
                }
                if (vp.has("proto_udp")) VpnPrefs.setProtoUdp(context, vp.getBoolean("proto_udp"))
                if (vp.has("transport_mode")) VpnPrefs.setTransportMode(context, vp.getString("transport_mode"))
                if (vp.has("use_smart_tile")) VpnPrefs.setUseSmartTile(context, vp.getBoolean("use_smart_tile"))
                if (vp.has("auto_tune")) VpnPrefs.setAutoTune(context, vp.getBoolean("auto_tune"))
                if (vp.has("mtu_mode")) VpnPrefs.setMtuMode(context, vp.getString("mtu_mode"))
                if (vp.has("wifi_mtu")) VpnPrefs.setWifiMtu(context, vp.getInt("wifi_mtu"))
                if (vp.has("mobile_mtu")) VpnPrefs.setMobileMtu(context, vp.getInt("mobile_mtu"))
                if (vp.has("vpn_tethering")) VpnPrefs.setVpnTethering(context, vp.getBoolean("vpn_tethering"))
                if (vp.has("proxy_port")) VpnPrefs.setProxyPort(context, vp.getInt("proxy_port"))
                if (vp.has("leak_protection")) VpnPrefs.setLeakProtection(context, vp.getBoolean("leak_protection"))
                if (vp.has("stealth_anti_dpi")) VpnPrefs.setStealthAntiDpi(context, vp.getBoolean("stealth_anti_dpi"))
                if (vp.has("xor_scramble")) VpnPrefs.setXorScramble(context, vp.getBoolean("xor_scramble"))
                if (vp.has("doh_enabled")) VpnPrefs.setDohEnabled(context, vp.getBoolean("doh_enabled"))
                if (vp.has("block_ipv6")) VpnPrefs.setBlockIpv6(context, vp.getBoolean("block_ipv6"))
                if (vp.has("webrtc_protect")) VpnPrefs.setWebrtcProtect(context, vp.getBoolean("webrtc_protect"))
                if (vp.has("bypass_ir_sites")) VpnPrefs.setBypassIranianWebsites(context, vp.getBoolean("bypass_ir_sites"))
                if (vp.has("bypass_lan")) VpnPrefs.setBypassLan(context, vp.getBoolean("bypass_lan"))
                if (vp.has("strict_tunnel_dns")) VpnPrefs.setStrictTunnelDns(context, vp.getBoolean("strict_tunnel_dns"))
                if (vp.has("keep_alive_heartbeat")) VpnPrefs.setKeepAliveHeartbeat(context, vp.getBoolean("keep_alive_heartbeat"))
                if (vp.has("auto_connect_on_launch")) VpnPrefs.setAutoConnectOnLaunch(context, vp.getBoolean("auto_connect_on_launch"))
                if (vp.has("show_notif_speed")) VpnPrefs.setShowNotifSpeed(context, vp.getBoolean("show_notif_speed"))
                if (vp.has("ping_cache_minutes")) VpnPrefs.setPingCacheMinutes(context, vp.getInt("ping_cache_minutes"))
                if (vp.has("ir_apps_seeded")) VpnPrefs.setIrAppsSeeded(context, vp.getBoolean("ir_apps_seeded"))
                if (vp.has("multi_hop_enabled")) VpnPrefs.setMultiHopEnabled(context, vp.getBoolean("multi_hop_enabled"))
                if (vp.has("multi_hop_mode")) VpnPrefs.setMultiHopMode(context, vp.getString("multi_hop_mode"))
                if (vp.has("multi_hop_entry_id")) VpnPrefs.setMultiHopEntryId(context, vp.optString("multi_hop_entry_id").takeIf { it.isNotBlank() && it != "null" })
                if (vp.has("multi_hop_exit_id")) VpnPrefs.setMultiHopExitId(context, vp.optString("multi_hop_exit_id").takeIf { it.isNotBlank() && it != "null" })
                if (vp.has("auto_protocol_fallback")) VpnPrefs.setAutoProtocolFallback(context, vp.getBoolean("auto_protocol_fallback"))
                if (vp.has("mozilla_transport")) VpnPrefs.setMozillaTransport(context, vp.getString("mozilla_transport"))
                if (vp.has("mozilla_use_smart_tile")) VpnPrefs.setMozillaUseSmartTile(context, vp.getBoolean("mozilla_use_smart_tile"))
                if (vp.has("mozilla_auto_switch_accounts")) VpnPrefs.setMozillaAutoSwitchAccounts(context, vp.getBoolean("mozilla_auto_switch_accounts"))
                if (vp.has("mozilla_switch_threshold")) VpnPrefs.setMozillaSwitchThreshold(context, vp.getInt("mozilla_switch_threshold"))
                if (vp.has("mozilla_ping_cache_minutes")) VpnPrefs.setMozillaPingCacheMinutes(context, vp.getInt("mozilla_ping_cache_minutes"))
                if (vp.has("mozilla_selected_country")) VpnPrefs.setMozillaSelectedCountry(context, vp.getString("mozilla_selected_country"))
                if (vp.has("mozilla_favorite_countries")) {
                    val arr = vp.getJSONArray("mozilla_favorite_countries")
                    val favSet = mutableSetOf<String>()
                    for (i in 0 until arr.length()) favSet.add(arr.getString(i))
                    VpnPrefs.setMozillaFavoriteCountries(context, favSet)
                }
                if (vp.has("lifetime_rx") || vp.has("lifetime_tx")) {
                    val rx = maxOf(VpnPrefs.lifetimeRx.value, vp.optLong("lifetime_rx", 0L))
                    val tx = maxOf(VpnPrefs.lifetimeTx.value, vp.optLong("lifetime_tx", 0L))
                    VpnPrefs.setLifetimeData(context, rx, tx)
                }
                mozRx = vp.optLong("mozilla_lifetime_rx", 0L)
                mozTx = vp.optLong("mozilla_lifetime_tx", 0L)
                if (vp.has("urnetwork_use_smart_tile")) VpnPrefs.setUrnetworkUseSmartTile(context, vp.getBoolean("urnetwork_use_smart_tile"))
                if (vp.has("urnetwork_selected_location_id")) VpnPrefs.setUrnetworkSelectedLocationId(context, vp.getString("urnetwork_selected_location_id"))
                if (vp.has("urnetwork_favorite_locations")) {
                    val arr = vp.getJSONArray("urnetwork_favorite_locations")
                    val favSet = mutableSetOf<String>()
                    for (i in 0 until arr.length()) favSet.add(arr.getString(i))
                    VpnPrefs.setUrnetworkFavoriteLocations(context, favSet)
                }
                val urRx = vp.optLong("urnetwork_lifetime_rx", 0L)
                val urTx = vp.optLong("urnetwork_lifetime_tx", 0L)
                if (root.has("urnetwork_data_usage_records") || urRx > 0L || urTx > 0L) {
                    UrnetworkDataUsageTracker.importBackupData(
                        context = context,
                        records = root.optJSONArray("urnetwork_data_usage_records"),
                        rxTotal = urRx,
                        txTotal = urTx
                    )
                }
            }

            if (root.has("mozilla_data_usage_records") || mozRx > 0L || mozTx > 0L) {
                MozillaDataUsageTracker.importBackupData(
                    context = context,
                    records = root.optJSONArray("mozilla_data_usage_records"),
                    rxTotal = mozRx,
                    txTotal = mozTx
                )
            }

            // 7. Restore Mozilla Accounts ZIP (via running Go core API or direct disk extraction fallback)
            var mozillaAccountsRestored = 0
            val rawZipB64 = root.optString("mozilla_accounts_zip", "")
            if (rawZipB64.isNotBlank()) {
                val zipBytes = runCatching { Base64.decode(rawZipB64, Base64.DEFAULT) }.getOrNull()
                if (zipBytes != null && zipBytes.isNotEmpty()) {
                    val importedViaCore = if (MozillaManager.coreReady.value) {
                        runCatching {
                            runBlocking { MozillaCoreClient.importAccountsBackup(context, zipBytes) }
                        }.getOrNull()
                    } else null

                    if (importedViaCore != null) {
                        mozillaAccountsRestored = importedViaCore.first + importedViaCore.second
                        CoroutineScope(Dispatchers.IO).launch { MozillaManager.refreshAll(context) }
                    } else {
                        mozillaAccountsRestored = extractMozillaAccountsZipFallback(
                            MozillaCoreClient.dataDir(context),
                            zipBytes
                        )
                    }
                }
            }

            // 8. Restore App Appearance, Language & Security Flags
            var restoredLang: String? = null
            var restoredSecure: Boolean? = null
            root.optJSONObject("app_settings")?.let { appObj ->
                appObj.optString("app_theme").takeIf { it.isNotBlank() }?.let { themeName ->
                    runCatching { AppThemeColor.valueOf(themeName) }.getOrNull()?.let { theme ->
                        AppThemeManager.save(context, theme)
                    }
                }
                val secPrefs = runCatching { securePrefs(context) }.getOrNull()
                if (appObj.has("secure_flag")) {
                    val sec = appObj.getBoolean("secure_flag")
                    restoredSecure = sec
                    secPrefs?.edit()?.putBoolean("secure", sec)?.apply()
                }
                appObj.optString("last_dns_mode").takeIf { it.isNotBlank() }?.let { mode ->
                    secPrefs?.edit()?.putString("last_dns_mode", mode)?.apply()
                }
                appObj.optString("app_lang").takeIf { it == "fa" || it == "en" }?.let { lang ->
                    restoredLang = lang
                    context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                        .edit().putString("app_lang", lang).apply()
                }
            }

            // 9. Seamless State Refresh across all singletons + QS Tiles
            VpnPrefs.reload(context)
            CustomVpnStore.reload(context)
            DnsStore.reload(context)
            ConnectionHistoryStore.reload(context)
            MozillaHistoryStore.reload(context)
            DataUsageTracker.reload(context)
            MozillaDataUsageTracker.reload(context)
            UrnetworkHistoryStore.reload(context)
            UrnetworkDataUsageTracker.reload(context)
            AppThemeManager.reload(context)
            VpnTileService.refresh(context)
            MozillaTileService.refresh(context)
            UrnetworkTileService.refresh(context)

            BackupRestoreSummary(
                success = true,
                accountsRestored = root.optJSONArray("accounts")?.length() ?: 0,
                serversRestored = root.optJSONArray("profiles")?.length() ?: 0,
                customDnsRestored = root.optJSONObject("dns_settings")?.optJSONArray("custom")?.length() ?: 0,
                historyRestored = historyCount,
                mozillaAccountsRestored = mozillaAccountsRestored,
                mozillaHistoryRestored = mozillaHistoryCount,
                restoredLanguage = restoredLang,
                restoredSecureFlag = restoredSecure
            )
        }.getOrElse {
            BackupRestoreSummary(success = false)
        }
    }
}
