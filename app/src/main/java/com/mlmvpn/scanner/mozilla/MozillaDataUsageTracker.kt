package com.mlmvpn.scanner.mozilla

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class MozillaUsageRecord(
    val timestamp: Long,
    val rxBytes: Long,
    val txBytes: Long
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

/**
 * Isolated traffic usage tracker strictly for Mozilla VPN sessions.
 * Stored in its own SharedPreferences (`mozilla_data_usage_v1_prefs`) independently of TunnelBearVPN.
 */
object MozillaDataUsageTracker {
    private const val PREFS_NAME = "mozilla_data_usage_v1_prefs"
    private const val KEY_RECORDS_JSON = "traffic_records_json"
    private const val KEY_LIFETIME_RX = "lifetime_rx"
    private const val KEY_LIFETIME_TX = "lifetime_tx"
    private const val ONE_DAY_MS = 86_400_000L

    private val _totalUpdated = MutableStateFlow(System.currentTimeMillis())
    val totalUpdated: StateFlow<Long> = _totalUpdated

    private val _lifetimeRx = MutableStateFlow(0L)
    val lifetimeRx: StateFlow<Long> = _lifetimeRx

    private val _lifetimeTx = MutableStateFlow(0L)
    val lifetimeTx: StateFlow<Long> = _lifetimeTx

    @Volatile private var loaded = false

    private fun getPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val prefs = getPrefs(context)
        _lifetimeRx.value = prefs.getLong(KEY_LIFETIME_RX, 0L).coerceAtLeast(0L)
        _lifetimeTx.value = prefs.getLong(KEY_LIFETIME_TX, 0L).coerceAtLeast(0L)
        loaded = true
    }

    @Synchronized
    fun recordTraffic(context: Context, rxDelta: Long, txDelta: Long) {
        val safeRx = rxDelta.coerceAtLeast(0L)
        val safeTx = txDelta.coerceAtLeast(0L)
        if (safeRx == 0L && safeTx == 0L) return
        load(context)
        val prefs = getPrefs(context)
        val now = System.currentTimeMillis()
        val records = readRecords(prefs, now)

        val fiveMinutesMs = 5 * 60 * 1000L
        val last = records.lastOrNull()
        if (last != null && (now - last.timestamp) < fiveMinutesMs) {
            records[records.lastIndex] = last.copy(
                rxBytes = last.rxBytes + safeRx,
                txBytes = last.txBytes + safeTx
            )
        } else {
            records.add(MozillaUsageRecord(now, safeRx, safeTx))
        }

        val jsonArray = JSONArray()
        for (r in records) {
            jsonArray.put(JSONObject().apply {
                put("ts", r.timestamp)
                put("rx", r.rxBytes)
                put("tx", r.txBytes)
                put("b", r.totalBytes)
            })
        }

        val nextRx = _lifetimeRx.value + safeRx
        val nextTx = _lifetimeTx.value + safeTx
        prefs.edit()
            .putString(KEY_RECORDS_JSON, jsonArray.toString())
            .putLong(KEY_LIFETIME_RX, nextRx)
            .putLong(KEY_LIFETIME_TX, nextTx)
            .apply()
        _lifetimeRx.value = nextRx
        _lifetimeTx.value = nextTx
        _totalUpdated.value = now
    }

    private fun readRecords(prefs: SharedPreferences, now: Long): MutableList<MozillaUsageRecord> {
        val rawJson = prefs.getString(KEY_RECORDS_JSON, null) ?: return mutableListOf()
        val records = mutableListOf<MozillaUsageRecord>()
        runCatching {
            val array = JSONArray(rawJson)
            val cutoff365Days = now - 365 * ONE_DAY_MS
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val ts = obj.getLong("ts")
                if (ts >= cutoff365Days) {
                    val rx = if (obj.has("rx")) obj.optLong("rx", 0L) else obj.optLong("b", 0L)
                    val tx = obj.optLong("tx", 0L)
                    records.add(MozillaUsageRecord(ts, rx.coerceAtLeast(0L), tx.coerceAtLeast(0L)))
                }
            }
        }
        return records
    }

    @Synchronized
    fun getUsageForDays(context: Context, days: Int): Long {
        val (rx, tx) = getRxTxForDays(context, days)
        return rx + tx
    }

    @Synchronized
    fun getRxTxForDays(context: Context, days: Int): Pair<Long, Long> {
        load(context)
        val prefs = getPrefs(context)
        val rawJson = prefs.getString(KEY_RECORDS_JSON, null) ?: return 0L to 0L
        val now = System.currentTimeMillis()
        val cutoff = now - days * ONE_DAY_MS
        var rxSum = 0L
        var txSum = 0L
        runCatching {
            val array = JSONArray(rawJson)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val ts = obj.getLong("ts")
                if (ts >= cutoff) {
                    val rx = if (obj.has("rx")) obj.optLong("rx", 0L) else obj.optLong("b", 0L)
                    val tx = obj.optLong("tx", 0L)
                    rxSum += rx.coerceAtLeast(0L)
                    txSum += tx.coerceAtLeast(0L)
                }
            }
        }
        return rxSum to txSum
    }

    fun exportRecordsJson(context: Context): JSONArray {
        load(context)
        val raw = getPrefs(context).getString(KEY_RECORDS_JSON, null)
        return if (!raw.isNullOrBlank()) runCatching { JSONArray(raw) }.getOrElse { JSONArray() } else JSONArray()
    }

    @Synchronized
    fun importBackupData(context: Context, records: JSONArray?, rxTotal: Long, txTotal: Long) {
        val prefs = getPrefs(context)
        val ed = prefs.edit()
        if (records != null) {
            ed.putString(KEY_RECORDS_JSON, records.toString())
        }
        val mergedRx = maxOf(_lifetimeRx.value, rxTotal.coerceAtLeast(0L))
        val mergedTx = maxOf(_lifetimeTx.value, txTotal.coerceAtLeast(0L))
        ed.putLong(KEY_LIFETIME_RX, mergedRx)
        ed.putLong(KEY_LIFETIME_TX, mergedTx)
        ed.apply()
        loaded = false
        load(context)
        _totalUpdated.value = System.currentTimeMillis()
    }

    @Synchronized
    fun reload(context: Context) {
        loaded = false
        load(context)
        _totalUpdated.value = System.currentTimeMillis()
    }

    @Synchronized
    fun resetUsage(context: Context) {
        getPrefs(context).edit().clear().apply()
        _lifetimeRx.value = 0L
        _lifetimeTx.value = 0L
        loaded = true
        _totalUpdated.value = System.currentTimeMillis()
    }
}
