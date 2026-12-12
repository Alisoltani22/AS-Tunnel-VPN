package com.mlmvpn.scanner.openvpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs

data class TelemetryState(
    val pingMs: Long? = null,
    val jitterMs: Long? = null,
    val packetLossPercent: Int = 0,
    val pingPoints: List<Long> = List(30) { 0L }
)

object LiveTelemetry {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val targets = listOf(
        "1.1.1.1" to 80,
        "8.8.8.8" to 80,
        "1.1.1.1" to 443,
        "8.8.8.8" to 443
    )

    private val telemetryFlow: Flow<TelemetryState> = flow {
        val pingHistory = mutableListOf<Long?>()
        var currentPingPoints = List(30) { 0L }

        while (true) {
            val conn = OpenVpnRuntime.connection.value
            val isConnected = conn.phase == ConnectionPhase.CONNECTED && conn.detail == null

            if (!isConnected) {
                pingHistory.clear()
                currentPingPoints = List(30) { 0L }
                emit(TelemetryState())
                delay(1000)
                continue
            }

            val ping = checkPing()
            pingHistory.add(ping)
            if (pingHistory.size > 30) pingHistory.removeAt(0)

            val validSamples = pingHistory.filterNotNull()
            val totalSamples = pingHistory.size
            val failedSamples = pingHistory.count { it == null }
            val packetLoss = if (totalSamples > 0) (failedSamples * 100) / totalSamples else 0

            val jitter = if (validSamples.size >= 2) {
                var diffSum = 0L
                for (i in 0 until validSamples.size - 1) {
                    diffSum += abs(validSamples[i + 1] - validSamples[i])
                }
                diffSum / (validSamples.size - 1)
            } else if (validSamples.isNotEmpty()) 0L else null

            val lastPing = pingHistory.lastOrNull()
            
            // Pre-populate baseline when first ping arrives
            if (currentPingPoints.all { it == 0L } && lastPing != null) {
                currentPingPoints = List(30) { idx -> (lastPing + (idx % 3 - 1) * 2L).coerceAtLeast(10L) }
            } else {
                currentPingPoints = currentPingPoints.drop(1) + (lastPing ?: 300L)
            }

            emit(TelemetryState(
                pingMs = lastPing,
                jitterMs = jitter,
                packetLossPercent = packetLoss,
                pingPoints = currentPingPoints
            ))

            delay(1000) 
        }
    }

    val state: StateFlow<TelemetryState> = telemetryFlow.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TelemetryState()
    )

    private suspend fun checkPing(): Long? = withContext(Dispatchers.IO) {
        for ((h, p) in targets) {
            try {
                Socket().use { s ->
                    val start = System.currentTimeMillis()
                    s.connect(InetSocketAddress(h, p), 2000)
                    val ms = (System.currentTimeMillis() - start).coerceAtLeast(1)
                    if (ms > 0) return@withContext ms
                }
            } catch (_: Exception) {}
        }
        return@withContext null
    }
}