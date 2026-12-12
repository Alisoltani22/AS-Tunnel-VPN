package com.mlmvpn.scanner.openvpn

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class CustomVpnAccent(val primaryHex: Long, val secondaryHex: Long, val labelFa: String, val labelEn: String) {
    CYAN(0xFF00E5FF, 0xFF0EA5E9, "فیروزه‌ای", "Cyan"),
    EMERALD(0xFF10B981, 0xFF34D399, "زمردی", "Emerald"),
    AMBER(0xFFF59E0B, 0xFFFB923C, "کهربایی", "Amber"),
    ROSE(0xFFF43F5E, 0xFFFB7185, "زرشکی", "Rose"),
    VIOLET(0xFF8B5CF6, 0xFFA78BFA, "بنفش", "Violet"),
    SKY(0xFF38BDF8, 0xFF6366F1, "آسمانی", "Sky");

    val primaryColor: Color get() = Color(primaryHex)
    val secondaryColor: Color get() = Color(secondaryHex)
}

data class CustomVpnApp(
    val id: String,
    val name: String,
    val iconEmoji: String = "🛡️",
    val accent: CustomVpnAccent = CustomVpnAccent.CYAN,
    val selectedProfileId: String? = null,
    val activeAccountId: String? = null,
    val autoSwitch: Boolean = false,
    val transportMode: String = "auto", // "auto", "udp", "tcp"
    val autoProtocolFallback: Boolean = false,
    val xorScramble: Boolean = false,
    val keepAliveHeartbeat: Boolean = true,
    val requirePfs: Boolean = false,
    val pingCacheMinutes: Int = 15,
    val lastPingScanTimeMs: Long = 0L,
    val lastPingNetworkKey: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

object CustomVpnStore {
    val AVAILABLE_ICONS = listOf("🛡️", "🚀", "⚡", "🔒", "🌐", "🛰️", "💎", "🔥", "🎮", "🦅", "🧭", "🦊")

    private val mutable = MutableStateFlow<List<CustomVpnApp>>(emptyList())
    val apps = mutable.asStateFlow()

    @Volatile private var loaded = false
    @Volatile private var cachedPrefs: SharedPreferences? = null

    @Synchronized
    private fun prefs(c: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        val app = c.applicationContext
        val created = runCatching {
            val masterKey = MasterKey.Builder(app, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                app,
                "custom_vpn_apps_v1",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            runCatching { app.deleteSharedPreferences("custom_vpn_apps_v1") }
            app.getSharedPreferences("custom_vpn_apps_v1_fallback", Context.MODE_PRIVATE)
        }
        cachedPrefs = created
        return created
    }

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        val raw = prefs(c).getString("apps_json", null)
        mutable.value = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { decodeList(JSONArray(raw)) }.getOrDefault(emptyList())
        }
        loaded = true
    }

    @Synchronized
    fun reload(c: Context) {
        loaded = false
        load(c)
    }

    @Synchronized
    private fun persist(c: Context, list: List<CustomVpnApp>) {
        load(c)
        val clean = list.sortedBy { it.createdAt }
        prefs(c).edit().putString("apps_json", encodeList(clean).toString()).apply()
        mutable.value = clean
    }

    fun getById(id: String?): CustomVpnApp? {
        if (id.isNullOrBlank()) return null
        return mutable.value.firstOrNull { it.id == id }
    }

    @Synchronized
    fun create(
        c: Context,
        name: String,
        iconEmoji: String = "🛡️",
        accent: CustomVpnAccent = CustomVpnAccent.CYAN
    ): CustomVpnApp {
        load(c)
        val cleanName = name.trim().take(36).ifBlank { "Custom VPN" }
        val cleanEmoji = iconEmoji.trim().take(8).ifBlank { "🛡️" }
        val item = CustomVpnApp(
            id = "custom_" + UUID.randomUUID().toString().replace("-", "").take(12),
            name = cleanName,
            iconEmoji = cleanEmoji,
            accent = accent,
            createdAt = System.currentTimeMillis()
        )
        persist(c, mutable.value + item)
        return item
    }

    @Synchronized
    fun update(c: Context, id: String, transform: (CustomVpnApp) -> CustomVpnApp): CustomVpnApp? {
        load(c)
        var updated: CustomVpnApp? = null
        val next = mutable.value.map { item ->
            if (item.id == id) {
                transform(item).also { updated = it }
            } else {
                item
            }
        }
        if (updated != null) {
            persist(c, next)
        }
        return updated
    }

    @Synchronized
    fun delete(c: Context, id: String) {
        load(c)
        persist(c, mutable.value.filterNot { it.id == id })
    }

    fun setSelectedProfile(c: Context, vpnId: String, profileId: String?) {
        update(c, vpnId) { it.copy(selectedProfileId = profileId) }
    }

    fun setActiveAccount(c: Context, vpnId: String, accountId: String?) {
        update(c, vpnId) { it.copy(activeAccountId = accountId) }
    }

    fun setAutoSwitch(c: Context, vpnId: String, enabled: Boolean) {
        update(c, vpnId) { it.copy(autoSwitch = enabled) }
    }

    fun setTransportMode(c: Context, vpnId: String, mode: String) {
        val clean = if (mode in setOf("auto", "udp", "tcp")) mode else "auto"
        update(c, vpnId) { it.copy(transportMode = clean) }
    }

    fun setAutoProtocolFallback(c: Context, vpnId: String, enabled: Boolean) {
        update(c, vpnId) { it.copy(autoProtocolFallback = enabled) }
    }

    fun setXorScramble(c: Context, vpnId: String, enabled: Boolean) {
        update(c, vpnId) { it.copy(xorScramble = enabled) }
    }

    fun setKeepAliveHeartbeat(c: Context, vpnId: String, enabled: Boolean) {
        update(c, vpnId) { it.copy(keepAliveHeartbeat = enabled) }
    }

    fun setRequirePfs(c: Context, vpnId: String, enabled: Boolean) {
        update(c, vpnId) { it.copy(requirePfs = enabled) }
    }

    fun setPingCacheMinutes(c: Context, vpnId: String, minutes: Int) {
        update(c, vpnId) { it.copy(pingCacheMinutes = minutes.coerceIn(1, 180)) }
    }

    fun setPingScanResult(c: Context, vpnId: String, timeMs: Long, networkKey: String?) {
        update(c, vpnId) {
            it.copy(
                lastPingScanTimeMs = timeMs,
                lastPingNetworkKey = networkKey?.takeIf { k -> k.isNotBlank() } ?: it.lastPingNetworkKey
            )
        }
    }

    fun clearPingCache(c: Context, vpnId: String) {
        update(c, vpnId) { it.copy(lastPingScanTimeMs = 0L, lastPingNetworkKey = "") }
    }

    fun exportJson(c: Context): JSONArray {
        load(c)
        return encodeList(mutable.value)
    }

    @Synchronized
    fun mergeBackupJson(c: Context, arr: JSONArray): Int {
        load(c)
        val incoming = decodeList(arr)
        val existingById = mutable.value.associateBy { it.id }.toMutableMap()
        var added = 0
        for (item in incoming) {
            if (item.id !in existingById) {
                existingById[item.id] = item
                added++
            }
        }
        persist(c, existingById.values.toList())
        return added
    }

    fun encodeList(list: List<CustomVpnApp>): JSONArray {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("icon_emoji", item.iconEmoji)
                put("accent", item.accent.name)
                put("selected_profile", item.selectedProfileId)
                put("active_account", item.activeAccountId)
                put("auto_switch", item.autoSwitch)
                put("transport_mode", item.transportMode)
                put("auto_protocol_fallback", item.autoProtocolFallback)
                put("xor_scramble", item.xorScramble)
                put("keep_alive_heartbeat", item.keepAliveHeartbeat)
                put("require_pfs", item.requirePfs)
                put("ping_cache_minutes", item.pingCacheMinutes)
                put("last_ping_scan_time_ms", item.lastPingScanTimeMs)
                put("last_ping_network_key", item.lastPingNetworkKey)
                put("created_at", item.createdAt)
            })
        }
        return arr
    }

    fun decodeList(arr: JSONArray): List<CustomVpnApp> {
        val out = mutableListOf<CustomVpnApp>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) continue
            val accent = runCatching {
                CustomVpnAccent.valueOf(o.optString("accent", CustomVpnAccent.CYAN.name))
            }.getOrDefault(CustomVpnAccent.CYAN)
            val mode = o.optString("transport_mode", "auto").let {
                if (it in setOf("auto", "udp", "tcp")) it else "auto"
            }
            out += CustomVpnApp(
                id = id,
                name = name,
                iconEmoji = o.optString("icon_emoji", "🛡️").ifBlank { "🛡️" },
                accent = accent,
                selectedProfileId = o.optString("selected_profile").takeIf { it.isNotBlank() && it != "null" },
                activeAccountId = o.optString("active_account").takeIf { it.isNotBlank() && it != "null" },
                autoSwitch = o.optBoolean("auto_switch", false),
                transportMode = mode,
                autoProtocolFallback = o.optBoolean("auto_protocol_fallback", false),
                xorScramble = o.optBoolean("xor_scramble", false),
                keepAliveHeartbeat = o.optBoolean("keep_alive_heartbeat", true),
                requirePfs = o.optBoolean("require_pfs", false),
                pingCacheMinutes = o.optInt("ping_cache_minutes", 15).coerceIn(1, 180),
                lastPingScanTimeMs = o.optLong("last_ping_scan_time_ms", 0L),
                lastPingNetworkKey = o.optString("last_ping_network_key", ""),
                createdAt = o.optLong("created_at", System.currentTimeMillis())
            )
        }
        return out
    }
}
