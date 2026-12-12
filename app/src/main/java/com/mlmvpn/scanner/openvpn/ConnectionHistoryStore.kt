package com.mlmvpn.scanner.openvpn

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConnectionHistoryItem(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long?,
    val serverName: String,
    val serverFlag: String = "🌐",
    val durationSeconds: Long,
    val status: String, // "ACTIVE", "COMPLETED", "INTERRUPTED", "FAILED"
    val exitIp: String? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val protocol: String = "OpenVPN",
    val latencyMs: Long? = null,
    val networkType: String? = null,
    val workspaceId: String? = null
)

data class ServerUsageSummary(
    val serverName: String,
    val serverFlag: String,
    val sessionCount: Int,
    val totalDurationSeconds: Long,
    val totalRx: Long,
    val totalTx: Long,
    val lastConnectionTimeMs: Long
)

data class ConnectionIntelligenceResult(
    val serverName: String,
    val serverFlag: String,
    val successRatePercent: Int,
    val totalAttempts: Int,
    val avgLatencyMs: Long?,
    val isReliable: Boolean
)

object ConnectionHistoryStore {
    private const val PREFS_NAME = "conn_history"
    private const val KEY_ITEMS = "items"
    private const val KEY_LIFETIME_STATS = "server_stats_lifetime"
    private const val MAX_SESSION_ITEMS = 200

    val history = MutableStateFlow<List<ConnectionHistoryItem>>(emptyList())
    val lifetimeServerStats = MutableStateFlow<Map<String, ServerUsageSummary>>(emptyMap())
    @Volatile private var activeSessionId: String? = null
    @Volatile private var activeSessionStartMs: Long = 0L
    @Volatile private var activeServerName: String = ""
    @Volatile private var activeServerFlag: String = "🌐"
    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ITEMS, "[]") ?: "[]"
        val list = mutableListOf<ConnectionHistoryItem>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val startMs = obj.optLong("start_time", obj.optLong("ts", System.currentTimeMillis()))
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
                        id = obj.optString("id", "hist_$startMs"),
                        startTimeMs = startMs,
                        endTimeMs = endMs ?: (startMs + durSec * 1000),
                        serverName = obj.optString("server", "Unknown Server"),
                        serverFlag = obj.optString("flag", "🌐"),
                        durationSeconds = durSec,
                        status = statusStr,
                        exitIp = obj.optString("exit_ip").takeIf { !it.isNullAndBlank() },
                        rxBytes = obj.optLong("rx_bytes", 0L),
                        txBytes = obj.optLong("tx_bytes", 0L),
                        protocol = obj.optString("protocol", "OpenVPN"),
                        latencyMs = if (obj.has("latency_ms")) obj.optLong("latency_ms") else null,
                        networkType = obj.optString("network_type").takeIf { !it.isNullAndBlank() },
                        workspaceId = obj.optString("workspace_id").takeIf { !it.isNullAndBlank() }
                    )
                )
            }
        }

        // Never delete sessions based on age; only cap the log list length
        val validList = list
            .sortedByDescending { it.startTimeMs }
            .take(MAX_SESSION_ITEMS)

        history.value = validList

        // Load permanent per-server lifetime totals (survives forever, never resets after 24h/7d)
        val statsMap = linkedMapOf<String, ServerUsageSummary>()
        val rawStats = prefs.getString(KEY_LIFETIME_STATS, null)
        if (rawStats != null) {
            runCatching {
                val arr = JSONArray(rawStats)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val sName = o.optString("server", "Unknown Server")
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
        } else if (validList.isNotEmpty()) {
            // One-time migration from existing session items so no past usage is lost
            validList.filter { it.status != "ACTIVE" && it.status != "SWITCHED" }.forEach { item ->
                val key = "${item.serverFlag} ${item.serverName}"
                val prev = statsMap[key] ?: ServerUsageSummary(item.serverName, item.serverFlag, 0, 0L, 0L, 0L, 0L)
                statsMap[key] = prev.copy(
                    sessionCount = prev.sessionCount + 1,
                    totalDurationSeconds = prev.totalDurationSeconds + item.durationSeconds.coerceAtLeast(0L),
                    totalRx = prev.totalRx + item.rxBytes.coerceAtLeast(0L),
                    totalTx = prev.totalTx + item.txBytes.coerceAtLeast(0L),
                    lastConnectionTimeMs = maxOf(prev.lastConnectionTimeMs, item.startTimeMs)
                )
            }
            persistLifetimeStats(context, statsMap)
        }
        lifetimeServerStats.value = statsMap

        loaded = true
        if (validList.size < list.size) {
            persist(context, validList)
        }
    }

    @Synchronized
    fun reload(context: Context) {
        loaded = false
        load(context)
    }

    private fun String?.isNullAndBlank(): Boolean = this == null || this.isBlank() || this == "null"

    @Synchronized
    fun startSession(
        context: Context,
        sessionId: String,
        serverName: String,
        serverFlag: String = "🌐",
        exitIp: String? = null,
        protocol: String = "OpenVPN",
        latencyMs: Long? = null,
        networkType: String? = null,
        workspaceId: String? = null
    ) {
        load(context)
        val now = System.currentTimeMillis()
        activeSessionId = sessionId
        activeSessionStartMs = now
        activeServerName = serverName
        activeServerFlag = serverFlag

        val activeItem = ConnectionHistoryItem(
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
            networkType = networkType,
            workspaceId = workspaceId?.takeIf { it.isNotBlank() }
        )

        val current = history.value.filterNot { it.id == sessionId }.toMutableList()
        current.add(0, activeItem)
        if (current.size > MAX_SESSION_ITEMS) current.removeAt(current.size - 1)
        history.value = current
        persist(context, current)
    }

    @Synchronized
    fun logProtocolSwitch(
        context: Context,
        fromProtocol: String,
        toProtocol: String,
        serverName: String,
        serverFlag: String = "🌐",
        reason: String = "Link instability",
        workspaceId: String? = null
    ) {
        load(context)
        val now = System.currentTimeMillis()
        val item = ConnectionHistoryItem(
            id = "switch_${now}_${java.util.UUID.randomUUID().toString().take(6)}",
            startTimeMs = now,
            endTimeMs = now,
            serverName = serverName,
            serverFlag = serverFlag,
            durationSeconds = 0L,
            status = "SWITCHED",
            exitIp = null,
            rxBytes = 0L,
            txBytes = 0L,
            protocol = "$fromProtocol → $toProtocol",
            latencyMs = null,
            networkType = reason,
            workspaceId = workspaceId?.takeIf { it.isNotBlank() }
        )
        val current = history.value.toMutableList()
        current.add(0, item)
        if (current.size > MAX_SESSION_ITEMS) current.removeAt(current.size - 1)
        history.value = current
        persist(context, current)
    }

    @Synchronized
    fun endSession(context: Context, sessionId: String, finalStatus: String, exitIp: String? = null, rxBytes: Long = 0L, txBytes: Long = 0L) {
        load(context)
        val now = System.currentTimeMillis()
        val current = history.value.toMutableList()
        val index = current.indexOfFirst { it.id == sessionId }

        val statusStr = when {
            finalStatus == "SUCCESS" || finalStatus == "COMPLETED" -> "COMPLETED"
            finalStatus.startsWith("FAILED") -> "FAILED"
            else -> "INTERRUPTED"
        }

        val finalizedItem: ConnectionHistoryItem
        if (index != -1) {
            val old = current[index]
            val durSec = ((now - old.startTimeMs) / 1000).coerceAtLeast(0L)
            finalizedItem = old.copy(
                endTimeMs = now,
                durationSeconds = durSec,
                status = statusStr,
                exitIp = exitIp ?: old.exitIp,
                rxBytes = rxBytes.coerceAtLeast(old.rxBytes),
                txBytes = txBytes.coerceAtLeast(old.txBytes)
            )
            current[index] = finalizedItem
        } else {
            val startMs = now - 1000
            finalizedItem = ConnectionHistoryItem(
                id = sessionId,
                startTimeMs = startMs,
                endTimeMs = now,
                serverName = activeServerName.ifBlank { "VPN Server" },
                serverFlag = activeServerFlag.ifBlank { "🌐" },
                durationSeconds = 1L,
                status = statusStr,
                exitIp = exitIp,
                rxBytes = rxBytes.coerceAtLeast(0L),
                txBytes = txBytes.coerceAtLeast(0L),
                protocol = "OpenVPN"
            )
            current.add(0, finalizedItem)
        }

        val sorted = current.sortedByDescending { it.startTimeMs }.take(MAX_SESSION_ITEMS)
        history.value = sorted
        if (activeSessionId == sessionId) {
            activeSessionId = null
            activeSessionStartMs = 0L
        }
        persist(context, sorted)

        // Permanently accumulate into lifetime per-server stats
        val statsMap = lifetimeServerStats.value.toMutableMap()
        val key = "${finalizedItem.serverFlag} ${finalizedItem.serverName}"
        val prev = statsMap[key] ?: ServerUsageSummary(
            finalizedItem.serverName,
            finalizedItem.serverFlag,
            0, 0L, 0L, 0L, 0L
        )
        statsMap[key] = prev.copy(
            sessionCount = prev.sessionCount + 1,
            totalDurationSeconds = prev.totalDurationSeconds + finalizedItem.durationSeconds.coerceAtLeast(0L),
            totalRx = prev.totalRx + finalizedItem.rxBytes.coerceAtLeast(0L),
            totalTx = prev.totalTx + finalizedItem.txBytes.coerceAtLeast(0L),
            lastConnectionTimeMs = maxOf(prev.lastConnectionTimeMs, finalizedItem.startTimeMs)
        )
        lifetimeServerStats.value = statsMap
        persistLifetimeStats(context, statsMap)
    }

    private fun persist(context: Context, list: List<ConnectionHistoryItem>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { el ->
                val obj = JSONObject()
                obj.put("id", el.id)
                obj.put("start_time", el.startTimeMs)
                if (el.endTimeMs != null && el.endTimeMs > 0L) obj.put("end_time", el.endTimeMs)
                obj.put("server", el.serverName)
                obj.put("flag", el.serverFlag)
                obj.put("duration", el.durationSeconds)
                obj.put("status", el.status)
                obj.put("exit_ip", el.exitIp.orEmpty())
                obj.put("rx_bytes", el.rxBytes)
                obj.put("tx_bytes", el.txBytes)
                obj.put("protocol", el.protocol)
                el.latencyMs?.let { obj.put("latency_ms", it) }
                obj.put("network_type", el.networkType.orEmpty())
                if (!el.workspaceId.isNullOrBlank()) obj.put("workspace_id", el.workspaceId)
                arr.put(obj)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ITEMS, arr.toString())
                .apply()
        }
    }

    private fun persistLifetimeStats(context: Context, stats: Map<String, ServerUsageSummary>) {
        runCatching {
            val arr = JSONArray()
            stats.values.forEach { s ->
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
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LIFETIME_STATS, arr.toString())
                .apply()
        }
    }

    fun exportLifetimeStatsJson(context: Context): JSONArray {
        load(context)
        val arr = JSONArray()
        lifetimeServerStats.value.values.forEach { s ->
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

    @Synchronized
    fun importLifetimeStatsJson(context: Context, arr: JSONArray) {
        load(context)
        val merged = lifetimeServerStats.value.toMutableMap()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sName = o.optString("server").takeIf { it.isNotBlank() } ?: continue
            val sFlag = o.optString("flag", "🌐")
            val key = "$sFlag $sName"
            val inc = ServerUsageSummary(
                serverName = sName,
                serverFlag = sFlag,
                sessionCount = o.optInt("sessions", 0),
                totalDurationSeconds = o.optLong("duration", 0L),
                totalRx = o.optLong("rx", 0L),
                totalTx = o.optLong("tx", 0L),
                lastConnectionTimeMs = o.optLong("last_ms", 0L)
            )
            val prev = merged[key]
            merged[key] = if (prev == null) inc else ServerUsageSummary(
                serverName = sName,
                serverFlag = sFlag,
                sessionCount = maxOf(prev.sessionCount, inc.sessionCount),
                totalDurationSeconds = maxOf(prev.totalDurationSeconds, inc.totalDurationSeconds),
                totalRx = maxOf(prev.totalRx, inc.totalRx),
                totalTx = maxOf(prev.totalTx, inc.totalTx),
                lastConnectionTimeMs = maxOf(prev.lastConnectionTimeMs, inc.lastConnectionTimeMs)
            )
        }
        lifetimeServerStats.value = merged
        persistLifetimeStats(context, merged)
    }

    @Synchronized
    fun importSession(context: Context, item: ConnectionHistoryItem) {
        load(context)
        val alreadyExists = history.value.any { it.id == item.id }
        val current = history.value.filterNot { it.id == item.id }.toMutableList()
        current.add(item)
        val sorted = current.sortedByDescending { it.startTimeMs }.take(MAX_SESSION_ITEMS)
        history.value = sorted
        persist(context, sorted)
        // If legacy backup didn't contain lifetime_server_stats, ensure imported session counts if absent
        if (!alreadyExists && item.status != "ACTIVE" && item.status != "SWITCHED") {
            val key = "${item.serverFlag} ${item.serverName}"
            if (lifetimeServerStats.value[key] == null) {
                val statsMap = lifetimeServerStats.value.toMutableMap()
                statsMap[key] = ServerUsageSummary(
                    serverName = item.serverName,
                    serverFlag = item.serverFlag,
                    sessionCount = 1,
                    totalDurationSeconds = item.durationSeconds.coerceAtLeast(0L),
                    totalRx = item.rxBytes.coerceAtLeast(0L),
                    totalTx = item.txBytes.coerceAtLeast(0L),
                    lastConnectionTimeMs = item.startTimeMs
                )
                lifetimeServerStats.value = statsMap
                persistLifetimeStats(context, statsMap)
            }
        }
    }

    @Synchronized
    fun clear(context: Context) {
        history.value = emptyList()
        lifetimeServerStats.value = emptyMap()
        activeSessionId = null
        activeSessionStartMs = 0L
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ITEMS)
            .remove(KEY_LIFETIME_STATS)
            .apply()
    }

    @Synchronized
    fun clearWorkspace(context: Context, workspaceId: String?) {
        load(context)
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        val remaining = history.value.filter { it.workspaceId?.takeIf { w -> w.isNotBlank() } != cleanWs }
        history.value = remaining
        persist(context, remaining)
    }

    fun getConnectionIntelligence(): List<ConnectionIntelligenceResult> {
        val groups = history.value.filter { it.status != "SWITCHED" }.groupBy { it.serverName }
        val results = mutableListOf<ConnectionIntelligenceResult>()
        groups.forEach { (name, sessions) ->
            if (sessions.isEmpty()) return@forEach
            val flag = sessions.first().serverFlag
            val total = sessions.size
            val successful = sessions.count { it.status == "COMPLETED" || it.status == "ACTIVE" }
            val successRate = if (total > 0) (successful * 100) / total else 0
            val latencies = sessions.mapNotNull { it.latencyMs }
            val avgLat = if (latencies.isNotEmpty()) latencies.sum() / latencies.size else null
            val reliable = total >= 2 && successRate >= 70
            results.add(
                ConnectionIntelligenceResult(
                    serverName = name,
                    serverFlag = flag,
                    successRatePercent = successRate,
                    totalAttempts = total,
                    avgLatencyMs = avgLat,
                    isReliable = reliable
                )
            )
        }
        return results.sortedWith(compareByDescending<ConnectionIntelligenceResult> { it.successRatePercent }.thenBy { it.avgLatencyMs ?: Long.MAX_VALUE })
    }

    fun getLifetimeUsageBytes(liveRx: Long = 0L, liveTx: Long = 0L): Pair<Long, Long> {
        var totalRx = lifetimeServerStats.value.values.sumOf { it.totalRx }
        var totalTx = lifetimeServerStats.value.values.sumOf { it.totalTx }
        if (history.value.any { it.status == "ACTIVE" }) {
            totalRx += liveRx.coerceAtLeast(0L)
            totalTx += liveTx.coerceAtLeast(0L)
        }
        return Pair(totalRx, totalTx)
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

    fun getRolling24HourUsageBytes(liveRx: Long = 0L, liveTx: Long = 0L): Pair<Long, Long> =
        getLifetimeUsageBytes(liveRx, liveTx)

    fun getPerServerUsage24h(liveRx: Long = 0L, liveTx: Long = 0L): Map<String, ServerUsageSummary> =
        getPerServerLifetimeUsage(liveRx, liveTx)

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

    fun formatTime(timestampMs: Long): String {
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatDate(timestampMs: Long): String {
        return SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date(timestampMs))
    }
}
