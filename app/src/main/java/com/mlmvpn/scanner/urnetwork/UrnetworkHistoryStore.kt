package com.mlmvpn.scanner.urnetwork

import android.content.Context
import com.mlmvpn.scanner.openvpn.ConnectionHistoryItem
import com.mlmvpn.scanner.openvpn.ConnectionIntelligenceResult
import com.mlmvpn.scanner.openvpn.ServerUsageSummary
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Isolated connection history & permanent per-location statistics strictly for URnetwork.
 * Stored in its own SharedPreferences (`urnetwork_conn_history`).
 */
object UrnetworkHistoryStore {
    private const val PREFS_NAME = "urnetwork_conn_history"
    private const val KEY_ITEMS = "items"
    private const val KEY_LIFETIME_STATS = "server_stats_lifetime"
    private const val MAX_SESSION_ITEMS = 200

    val history = MutableStateFlow<List<ConnectionHistoryItem>>(emptyList())
    val lifetimeServerStats = MutableStateFlow<Map<String, ServerUsageSummary>>(emptyMap())

    @Volatile private var activeSessionId: String? = null
    @Volatile private var activeServerName: String = ""
    @Volatile private var activeServerFlag: String = "🌐"
    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ITEMS, "[]") ?: "[]"
        val list = mutableListOf<ConnectionHistoryItem>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val startMs = obj.optLong("start_time", System.currentTimeMillis())
                val endMsRaw = if (obj.has("end_time")) obj.optLong("end_time") else null
                val endMs = if (endMsRaw == 0L) null else endMsRaw
                val durSec = obj.optLong("duration", 0)
                val statusStr = when (obj.optString("status", "COMPLETED")) {
                    "SUCCESS", "COMPLETED" -> "COMPLETED"
                    "SWITCHED" -> "SWITCHED"
                    "ACTIVE" -> "INTERRUPTED"
                    else -> if (obj.optString("status").startsWith("FAILED")) "FAILED" else "INTERRUPTED"
                }
                list.add(
                    ConnectionHistoryItem(
                        id = obj.optString("id", "ur_hist_$startMs"),
                        startTimeMs = startMs,
                        endTimeMs = endMs ?: (startMs + durSec * 1000),
                        serverName = obj.optString("server", "URnetwork P2P"),
                        serverFlag = obj.optString("flag", "🌐"),
                        durationSeconds = durSec,
                        status = statusStr,
                        exitIp = obj.optString("exit_ip").takeIf { it.isNotBlank() && it != "null" },
                        rxBytes = obj.optLong("rx_bytes", 0L),
                        txBytes = obj.optLong("tx_bytes", 0L),
                        protocol = obj.optString("protocol", "URnetwork P2P"),
                        latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                        networkType = obj.optString("network_type").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
        history.value = list.sortedByDescending { it.startTimeMs }.take(MAX_SESSION_ITEMS)

        val statsMap = linkedMapOf<String, ServerUsageSummary>()
        val rawStats = prefs.getString(KEY_LIFETIME_STATS, null)
        if (rawStats != null) {
            runCatching {
                val arr = JSONArray(rawStats)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val sName = o.optString("server", "URnetwork P2P")
                    val sFlag = o.optString("flag", "🌐")
                    val key = "$sFlag $sName"
                    statsMap[key] = ServerUsageSummary(
                        serverName = sName,
                        serverFlag = sFlag,
                        sessionCount = o.optInt("sessions", 0),
                        totalDurationSeconds = o.optLong("duration", 0L),
                        totalRx = o.optLong("rx", 0L),
                        totalTx = o.optLong("tx", 0L),
                        lastConnectionTimeMs = o.optLong("last_ms", 0L)
                    )
                }
            }
        }
        lifetimeServerStats.value = statsMap
        loaded = true
    }

    @Synchronized
    fun reload(context: Context) {
        loaded = false
        load(context)
    }

    @Synchronized
    fun startSession(
        context: Context,
        sessionId: String,
        serverName: String,
        serverFlag: String = "🌐",
        exitIp: String? = null,
        protocol: String = "URnetwork P2P",
        latencyMs: Long? = null,
        networkType: String? = null
    ) {
        load(context)
        val now = System.currentTimeMillis()
        activeSessionId = sessionId
        activeServerName = serverName
        activeServerFlag = serverFlag

        val newItem = ConnectionHistoryItem(
            id = sessionId,
            startTimeMs = now,
            endTimeMs = null,
            serverName = serverName,
            serverFlag = serverFlag,
            durationSeconds = 0L,
            status = "ACTIVE",
            exitIp = exitIp,
            rxBytes = 0L,
            txBytes = 0L,
            protocol = protocol,
            latencyMs = latencyMs,
            networkType = networkType
        )
        val updated = (listOf(newItem) + history.value.filter { it.id != sessionId }).take(MAX_SESSION_ITEMS)
        history.value = updated
        persistItems(context, updated)
    }

    @Synchronized
    fun updateActiveSessionDetails(
        context: Context,
        exitIp: String? = null,
        latencyMs: Long? = null,
        rxBytes: Long = 0L,
        txBytes: Long = 0L
    ) {
        val sid = activeSessionId ?: return
        load(context)
        val current = history.value
        val idx = current.indexOfFirst { it.id == sid }
        if (idx < 0) return
        val existing = current[idx]
        val updatedItem = existing.copy(
            exitIp = exitIp ?: existing.exitIp,
            latencyMs = latencyMs ?: existing.latencyMs,
            rxBytes = if (rxBytes > 0L) rxBytes else existing.rxBytes,
            txBytes = if (txBytes > 0L) txBytes else existing.txBytes,
            durationSeconds = ((System.currentTimeMillis() - existing.startTimeMs) / 1000L).coerceAtLeast(0L)
        )
        val updated = current.toMutableList().apply { this[idx] = updatedItem }
        history.value = updated
        persistItems(context, updated)
    }

    @Synchronized
    fun endSession(
        context: Context,
        sessionId: String? = activeSessionId,
        status: String = "COMPLETED",
        rxBytes: Long = 0L,
        txBytes: Long = 0L
    ) {
        val sid = sessionId ?: return
        load(context)
        val now = System.currentTimeMillis()
        val current = history.value.toMutableList()
        val idx = current.indexOfFirst { it.id == sid }
        if (idx >= 0) {
            val item = current[idx]
            val dur = ((now - item.startTimeMs) / 1000L).coerceAtLeast(0L)
            val finalRx = maxOf(item.rxBytes, rxBytes)
            val finalTx = maxOf(item.txBytes, txBytes)
            val finalItem = item.copy(
                endTimeMs = now,
                durationSeconds = dur,
                status = status,
                rxBytes = finalRx,
                txBytes = finalTx
            )
            current[idx] = finalItem
            history.value = current
            persistItems(context, current)

            if (dur > 0L || finalRx > 0L || finalTx > 0L) {
                val stats = lifetimeServerStats.value.toMutableMap()
                val key = "${finalItem.serverFlag} ${finalItem.serverName}"
                val prev = stats[key] ?: ServerUsageSummary(
                    serverName = finalItem.serverName,
                    serverFlag = finalItem.serverFlag,
                    sessionCount = 0,
                    totalDurationSeconds = 0L,
                    totalRx = 0L,
                    totalTx = 0L,
                    lastConnectionTimeMs = 0L
                )
                stats[key] = prev.copy(
                    sessionCount = prev.sessionCount + 1,
                    totalDurationSeconds = prev.totalDurationSeconds + dur,
                    totalRx = prev.totalRx + finalRx,
                    totalTx = prev.totalTx + finalTx,
                    lastConnectionTimeMs = now
                )
                lifetimeServerStats.value = stats
                persistLifetimeStats(context, stats)
            }
        }
        if (activeSessionId == sid) {
            activeSessionId = null
        }
    }

    @Synchronized
    fun importSession(context: Context, item: ConnectionHistoryItem) {
        load(context)
        val updated = (listOf(item) + history.value.filter { it.id != item.id })
            .sortedByDescending { it.startTimeMs }
            .take(MAX_SESSION_ITEMS)
        history.value = updated
        persistItems(context, updated)
    }

    @Synchronized
    fun clear(context: Context) {
        activeSessionId = null
        history.value = emptyList()
        lifetimeServerStats.value = emptyMap()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().apply()
        loaded = true
    }

    fun getTodayTotalDurationSeconds(context: Context): Long {
        load(context)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val todayStr = fmt.format(Date())
        return history.value
            .filter { fmt.format(Date(it.startTimeMs)) == todayStr }
            .sumOf { it.durationSeconds }
    }

    fun getAllSessionsTotalDurationSeconds(context: Context): Long {
        load(context)
        return maxOf(
            history.value.sumOf { it.durationSeconds },
            lifetimeServerStats.value.values.sumOf { it.totalDurationSeconds }
        )
    }

    fun getServerUsageSummary(context: Context): List<ServerUsageSummary> {
        load(context)
        return lifetimeServerStats.value.values.sortedByDescending { it.totalDurationSeconds }
    }

    fun getConnectionIntelligence(): List<ConnectionIntelligenceResult> {
        val groups = history.value.filter { it.status != "SWITCHED" }.groupBy { it.serverName }
        return groups.mapNotNull { (name, sessions) ->
            if (sessions.isEmpty()) return@mapNotNull null
            val flag = sessions.first().serverFlag
            val total = sessions.size
            val successful = sessions.count { it.status == "COMPLETED" || it.status == "ACTIVE" }
            val successRate = if (total > 0) (successful * 100) / total else 0
            val latencies = sessions.mapNotNull { it.latencyMs }
            val avgLat = if (latencies.isNotEmpty()) latencies.sum() / latencies.size else null
            ConnectionIntelligenceResult(
                serverName = name,
                serverFlag = flag,
                successRatePercent = successRate,
                totalAttempts = total,
                avgLatencyMs = avgLat,
                isReliable = total >= 2 && successRate >= 70
            )
        }.sortedWith(compareByDescending<ConnectionIntelligenceResult> { it.successRatePercent }.thenBy { it.avgLatencyMs ?: Long.MAX_VALUE })
    }

    fun getLifetimeUsageBytes(liveRx: Long = 0L, liveTx: Long = 0L): Pair<Long, Long> {
        var totalRx = lifetimeServerStats.value.values.sumOf { it.totalRx }
        var totalTx = lifetimeServerStats.value.values.sumOf { it.totalTx }
        if (history.value.any { it.status == "ACTIVE" }) {
            totalRx += liveRx.coerceAtLeast(0L)
            totalTx += liveTx.coerceAtLeast(0L)
        }
        return totalRx to totalTx
    }

    fun getTotalLifetimeDurationSeconds(): Long {
        var total = lifetimeServerStats.value.values.sumOf { it.totalDurationSeconds }
        val active = history.value.firstOrNull { it.status == "ACTIVE" }
        if (active != null) {
            total += ((System.currentTimeMillis() - active.startTimeMs) / 1000L).coerceAtLeast(0L)
        }
        return total
    }

    fun getTotalLifetimeSessions(): Int {
        val finished = lifetimeServerStats.value.values.sumOf { it.sessionCount }
        val activeCount = history.value.count { it.status == "ACTIVE" }
        return finished + activeCount
    }

    fun getPerServerLifetimeUsage(liveRx: Long = 0L, liveTx: Long = 0L): Map<String, ServerUsageSummary> {
        val summaries = lifetimeServerStats.value.toMutableMap()
        val now = System.currentTimeMillis()
        history.value.filter { it.status == "ACTIVE" }.forEach { item ->
            val key = "${item.serverFlag} ${item.serverName}"
            val existing = summaries[key] ?: ServerUsageSummary(item.serverName, item.serverFlag, 0, 0L, 0L, 0L, 0L)
            val durSec = ((now - item.startTimeMs) / 1000L).coerceAtLeast(0L)
            summaries[key] = existing.copy(
                sessionCount = existing.sessionCount + 1,
                totalDurationSeconds = existing.totalDurationSeconds + durSec,
                totalRx = existing.totalRx + liveRx.coerceAtLeast(0L),
                totalTx = existing.totalTx + liveTx.coerceAtLeast(0L),
                lastConnectionTimeMs = maxOf(existing.lastConnectionTimeMs, item.startTimeMs)
            )
        }
        return summaries
    }

    fun formatDuration(seconds: Long, isEnglish: Boolean = false): String {
        if (seconds <= 0) return if (isEnglish) "< 1 sec" else "کمتر از ۱ ثانیه"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (isEnglish) {
            when {
                hours > 0 -> "$hours h $minutes min"
                minutes > 0 -> "$minutes min $secs sec"
                else -> "$secs sec"
            }
        } else {
            when {
                hours > 0 -> "$hours ساعت و $minutes دقیقه"
                minutes > 0 -> "$minutes دقیقه و $secs ثانیه"
                else -> "$secs ثانیه"
            }
        }
    }

    fun formatTime(timestampMs: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))

    fun formatDate(timestampMs: Long): String =
        SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date(timestampMs))

    fun exportHistoryJson(context: Context): JSONArray {
        load(context)
        return toHistoryArray(history.value)
    }

    fun exportLifetimeStatsJson(context: Context): JSONArray {
        load(context)
        return toStatsArray(lifetimeServerStats.value)
    }

    @Synchronized
    fun importLifetimeStatsJson(context: Context, arr: JSONArray) {
        load(context)
        val map = lifetimeServerStats.value.toMutableMap()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sName = o.optString("server", "URnetwork P2P")
            val sFlag = o.optString("flag", "🌐")
            val key = "$sFlag $sName"
            val incoming = ServerUsageSummary(
                serverName = sName,
                serverFlag = sFlag,
                sessionCount = o.optInt("sessions", 0),
                totalDurationSeconds = o.optLong("duration", 0L),
                totalRx = o.optLong("rx", 0L),
                totalTx = o.optLong("tx", 0L),
                lastConnectionTimeMs = o.optLong("last_ms", 0L)
            )
            val prev = map[key]
            map[key] = if (prev == null) incoming else ServerUsageSummary(
                serverName = sName,
                serverFlag = sFlag,
                sessionCount = maxOf(prev.sessionCount, incoming.sessionCount),
                totalDurationSeconds = maxOf(prev.totalDurationSeconds, incoming.totalDurationSeconds),
                totalRx = maxOf(prev.totalRx, incoming.totalRx),
                totalTx = maxOf(prev.totalTx, incoming.totalTx),
                lastConnectionTimeMs = maxOf(prev.lastConnectionTimeMs, incoming.lastConnectionTimeMs)
            )
        }
        lifetimeServerStats.value = map
        persistLifetimeStats(context, map)
    }

    private fun toHistoryArray(list: List<ConnectionHistoryItem>): JSONArray {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().apply {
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
            })
        }
        return arr
    }

    private fun toStatsArray(map: Map<String, ServerUsageSummary>): JSONArray {
        val arr = JSONArray()
        for (s in map.values) {
            arr.put(JSONObject().apply {
                put("server", s.serverName)
                put("flag", s.serverFlag)
                put("sessions", s.sessionCount)
                put("duration", s.totalDurationSeconds)
                put("rx", s.totalRx)
                put("tx", s.totalTx)
                put("last_ms", s.lastConnectionTimeMs)
            })
        }
        return arr
    }

    private fun persistItems(context: Context, list: List<ConnectionHistoryItem>) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, toHistoryArray(list).toString()).apply()
    }

    private fun persistLifetimeStats(context: Context, map: Map<String, ServerUsageSummary>) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LIFETIME_STATS, toStatsArray(map).toString()).apply()
    }
}
