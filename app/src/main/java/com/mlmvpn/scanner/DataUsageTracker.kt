package com.mlmvpn.scanner

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class UsageRecord(
    val timestamp: Long,
    val bytes: Long
)

object DataUsageTracker {
    private const val PREFS_NAME = "vpn_data_usage_tracker_v2_prefs"
    private const val KEY_RECORDS_JSON = "traffic_records_json"
    private const val ONE_DAY_MS = 86_400_000L

    private val _totalUpdated = MutableStateFlow(System.currentTimeMillis())
    val totalUpdated: StateFlow<Long> = _totalUpdated

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun recordTraffic(context: Context, bytes: Long) {
        if (bytes <= 0) return
        val prefs = getPrefs(context)
        val now = System.currentTimeMillis()
        val rawJson = prefs.getString(KEY_RECORDS_JSON, null)
        val records = mutableListOf<UsageRecord>()

        if (!rawJson.isNullOrBlank()) {
            runCatching {
                val array = JSONArray(rawJson)
                val cutoff365Days = now - 365 * ONE_DAY_MS
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val ts = obj.getLong("ts")
                    val b = obj.getLong("b")
                    if (ts >= cutoff365Days) {
                        records.add(UsageRecord(ts, b))
                    }
                }
            }
        }

        // Aggregate into current 5-minute bucket or append new record
        val fiveMinutesMs = 5 * 60 * 1000L
        val lastRecord = records.lastOrNull()
        if (lastRecord != null && (now - lastRecord.timestamp) < fiveMinutesMs) {
            val updatedLast = lastRecord.copy(bytes = lastRecord.bytes + bytes)
            records[records.lastIndex] = updatedLast
        } else {
            records.add(UsageRecord(now, bytes))
        }

        val jsonArray = JSONArray()
        for (r in records) {
            jsonArray.put(JSONObject().apply {
                put("ts", r.timestamp)
                put("b", r.bytes)
            })
        }

        prefs.edit().putString(KEY_RECORDS_JSON, jsonArray.toString()).apply()
        _totalUpdated.value = now
    }

    @Synchronized
    fun getUsageForDays(context: Context, days: Int): Long {
        val prefs = getPrefs(context)
        val rawJson = prefs.getString(KEY_RECORDS_JSON, null) ?: return 0L
        val now = System.currentTimeMillis()
        val cutoff = now - days * ONE_DAY_MS
        var sum = 0L

        runCatching {
            val array = JSONArray(rawJson)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val ts = obj.getLong("ts")
                val b = obj.getLong("b")
                if (ts >= cutoff) {
                    sum += b
                }
            }
        }
        return sum
    }

    @Synchronized
    fun reload(context: Context) {
        _totalUpdated.value = System.currentTimeMillis()
    }

    @Synchronized
    fun resetUsage(context: Context) {
        getPrefs(context).edit().clear().apply()
        _totalUpdated.value = System.currentTimeMillis()
    }
}
