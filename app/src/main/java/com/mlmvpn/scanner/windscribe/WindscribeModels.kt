package com.mlmvpn.scanner.windscribe

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mlmvpn.scanner.openvpn.BYTES_PER_GB
import com.mlmvpn.scanner.openvpn.DAY_MS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val WINDSCRIBE_WORKSPACE_ID = "windscribe"

enum class WindscribeVpnPhase {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    ERROR
}

data class WindscribeLocation(
    val id: String,
    val countryCode: String,
    val city: String,
    val countryName: String,
    val host: String,
    val port: Int = 443,
    val protocolHint: String = "WireGuard / Stealth",
    val isProOnly: Boolean = false,
    val openVpnProfileId: String? = null,
    val pingMs: Int = 0,
    val pingError: String = "",
    val cached: Boolean = false,
    val isCustom: Boolean = false
) {
    val displayTitle: String get() = "$city · $countryName"
    val answered: Boolean get() = pingMs > 0
    val failed: Boolean get() = pingMs <= 0 && pingError.isNotEmpty()
}

data class WindscribeAccount(
    val id: String,
    val label: String,
    val username: String,
    val email: String = "",
    val password: String = "",
    val ovpnUser: String = "",
    val ovpnPass: String = "",
    val sessionAuthHash: String = "",
    val isPro: Boolean = false,
    val quotaBytes: Long = 10L * BYTES_PER_GB,
    val usedBytes: Long = 0L,
    val subscriptionDays: Int? = null,
    val expiresAt: Long? = null,
    val authMethod: String = "API", // "API", "WEB", "MANUAL"
    val active: Boolean = false,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
) {
    val displayName: String get() = label.ifBlank { email.ifBlank { username } }
    val remainingBytes: Long
        get() = if (!isPro && quotaBytes > 0L) (quotaBytes - usedBytes).coerceAtLeast(0L) else -1L

    fun remainingDays(now: Long = System.currentTimeMillis()): Int? {
        val exp = expiresAt ?: return subscriptionDays?.takeIf { it > 0 }
        val diff = exp - now
        if (diff <= 0L) return 0
        return ((diff + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(1)
    }

    fun hasUsableQuota(now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled) return false
        val daysLeft = remainingDays(now)
        if (daysLeft != null && daysLeft <= 0) return false
        if (isPro || quotaBytes <= 0L) return true
        return usedBytes < quotaBytes
    }
}

object WindscribePingCache {
    fun isCacheValid(
        nowMs: Long,
        lastScanTimeMs: Long,
        cacheMinutes: Int,
        currentNetworkKey: String?,
        cachedNetworkKey: String?,
        locations: List<WindscribeLocation>
    ): Boolean {
        if (lastScanTimeMs <= 0L) return false
        if (cacheMinutes <= 0) return false
        if (!currentNetworkKey.isNullOrBlank() && !cachedNetworkKey.isNullOrBlank() && currentNetworkKey != cachedNetworkKey) {
            return false
        }
        val ttlMs = cacheMinutes * 60_000L
        if (nowMs - lastScanTimeMs >= ttlMs) return false
        return locations.any { it.pingMs > 0 }
    }

    fun sortLocations(list: List<WindscribeLocation>, favorites: Set<String>): List<WindscribeLocation> {
        return list.sortedWith(
            compareByDescending<WindscribeLocation> { it.id in favorites }
                .thenByDescending { it.openVpnProfileId != null }
                .thenBy { if (it.pingMs > 0) 0 else 1 }
                .thenBy { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE }
                .thenBy { it.countryName }
        )
    }

    fun pickBest(list: List<WindscribeLocation>): WindscribeLocation? {
        return list.filter { it.pingMs > 0 }.minByOrNull { it.pingMs }
            ?: list.firstOrNull { it.openVpnProfileId != null }
            ?: list.firstOrNull()
    }
}

object WindscribeAccountVault {
    private const val PREFS = "windscribe_accounts_vault_v1"
    private const val KEY = "accounts_json"

    @Volatile private var cachedPrefs: SharedPreferences? = null

    @Synchronized
    private fun prefs(c: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        val app = c.applicationContext
        val p = runCatching {
            val mk = MasterKey.Builder(app, "windscribe_vault_mk")
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                app,
                PREFS,
                mk,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            app.getSharedPreferences("${PREFS}_fallback", Context.MODE_PRIVATE)
        }
        cachedPrefs = p
        return p
    }

    fun load(c: Context): List<WindscribeAccount> {
        val raw = prefs(c).getString(KEY, null) ?: return emptyList()
        val out = mutableListOf<WindscribeAccount>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out += WindscribeAccount(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    label = o.optString("label", ""),
                    username = o.optString("username", ""),
                    email = o.optString("email", ""),
                    password = o.optString("password", ""),
                    ovpnUser = o.optString("ovpn_user", ""),
                    ovpnPass = o.optString("ovpn_pass", ""),
                    sessionAuthHash = o.optString("session_hash", ""),
                    isPro = o.optBoolean("is_pro", false),
                    quotaBytes = o.optLong("quota", 10L * BYTES_PER_GB),
                    usedBytes = o.optLong("used", 0L),
                    subscriptionDays = o.optInt("days", -1).takeIf { it > 0 },
                    expiresAt = o.optLong("expires_at", -1L).takeIf { it > 0L },
                    authMethod = o.optString("auth_method", "API"),
                    active = o.optBoolean("active", false),
                    enabled = o.optBoolean("enabled", true),
                    createdAt = o.optLong("created_at", System.currentTimeMillis())
                )
            }
        }
        return out
    }

    fun save(c: Context, accounts: List<WindscribeAccount>) {
        val arr = JSONArray()
        accounts.forEach { a ->
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("label", a.label)
                put("username", a.username)
                put("email", a.email)
                put("password", a.password)
                put("ovpn_user", a.ovpnUser)
                put("ovpn_pass", a.ovpnPass)
                put("session_hash", a.sessionAuthHash)
                put("is_pro", a.isPro)
                put("quota", a.quotaBytes)
                put("used", a.usedBytes)
                a.subscriptionDays?.let { put("days", it) }
                a.expiresAt?.let { put("expires_at", it) }
                put("auth_method", a.authMethod)
                put("active", a.active)
                put("enabled", a.enabled)
                put("created_at", a.createdAt)
            })
        }
        prefs(c).edit().putString(KEY, arr.toString()).commit()
    }
}

data class WindscribeHistoryEntry(
    val id: String,
    val serverName: String,
    val countryCode: String,
    val protocol: String,
    val startedAt: Long,
    val durationMs: Long,
    val rxBytes: Long,
    val txBytes: Long,
    val status: String
)

object WindscribeHistoryStore {
    private const val PREFS = "windscribe_history_v1"
    private const val KEY = "entries"
    private val _entries = MutableStateFlow<List<WindscribeHistoryEntry>>(emptyList())
    val entries: StateFlow<List<WindscribeHistoryEntry>> = _entries
    @Volatile private var loaded = false

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        val raw = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val out = mutableListOf<WindscribeHistoryEntry>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out += WindscribeHistoryEntry(
                        id = o.optString("id"),
                        serverName = o.optString("server"),
                        countryCode = o.optString("cc"),
                        protocol = o.optString("proto"),
                        startedAt = o.optLong("at"),
                        durationMs = o.optLong("dur"),
                        rxBytes = o.optLong("rx"),
                        txBytes = o.optLong("tx"),
                        status = o.optString("status")
                    )
                }
            }
        }
        _entries.value = out
        loaded = true
    }

    fun recordEvent(
        c: Context,
        serverName: String,
        countryCode: String,
        protocol: String,
        status: String,
        durationMs: Long = 0L,
        rxBytes: Long = 0L,
        txBytes: Long = 0L
    ) {
        load(c)
        val next = (listOf(
            WindscribeHistoryEntry(
                id = UUID.randomUUID().toString(),
                serverName = serverName,
                countryCode = countryCode,
                protocol = protocol,
                startedAt = System.currentTimeMillis(),
                durationMs = durationMs,
                rxBytes = rxBytes,
                txBytes = txBytes,
                status = status
            )
        ) + _entries.value).take(60)
        _entries.value = next
        persist(c, next)
    }

    fun clear(c: Context) {
        _entries.value = emptyList()
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun persist(c: Context, list: List<WindscribeHistoryEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("server", e.serverName)
                put("cc", e.countryCode)
                put("proto", e.protocol)
                put("at", e.startedAt)
                put("dur", e.durationMs)
                put("rx", e.rxBytes)
                put("tx", e.txBytes)
                put("status", e.status)
            })
        }
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}

object WindscribeDataUsageTracker {
    private const val PREFS = "windscribe_usage_v1"
    val totalRxBytes = MutableStateFlow(0L)
    val totalTxBytes = MutableStateFlow(0L)
    @Volatile private var loaded = false

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        val p = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        totalRxBytes.value = p.getLong("rx", 0L).coerceAtLeast(0L)
        totalTxBytes.value = p.getLong("tx", 0L).coerceAtLeast(0L)
        loaded = true
    }

    fun recordTraffic(c: Context, rxDelta: Long, txDelta: Long) {
        if (rxDelta <= 0L && txDelta <= 0L) return
        load(c)
        val rx = totalRxBytes.value + rxDelta.coerceAtLeast(0L)
        val tx = totalTxBytes.value + txDelta.coerceAtLeast(0L)
        totalRxBytes.value = rx
        totalTxBytes.value = tx
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("rx", rx)
            .putLong("tx", tx)
            .apply()
    }

    fun reset(c: Context) {
        totalRxBytes.value = 0L
        totalTxBytes.value = 0L
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("rx", 0L)
            .putLong("tx", 0L)
            .apply()
    }
}
