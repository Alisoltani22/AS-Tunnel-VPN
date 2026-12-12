package com.mlmvpn.scanner.openvpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MtuDiscovery {

    private suspend fun probePayload(payloadSize: Int, target: String = "8.8.8.8"): Boolean = withContext(Dispatchers.IO) {
        try {
            val process = ProcessBuilder(
                "ping", "-c", "1", "-W", "1", "-s", payloadSize.toString(), "-M", "do", target
            ).start()
            process.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }

    suspend fun discoverBestMtu(
        defaultMtu: Int = 1360,
        onStep: ((Int, Boolean) -> Unit)? = null
    ): Int = withContext(Dispatchers.IO) {
        val targets = listOf("8.8.8.8", "1.1.1.1")
        var low = 1280
        var high = 1500
        var bestFound = defaultMtu.coerceIn(1280, 1500)
        var anySuccess = false

        // Binary search for max unfragmented MTU size
        while (low <= high) {
            val mid = (low + high) / 2
            val payloadSize = (mid - 28).coerceAtLeast(64)

            var ok = false
            for (target in targets) {
                if (probePayload(payloadSize, target)) {
                    ok = true
                    break
                }
            }
            onStep?.invoke(mid, ok)

            if (ok) {
                anySuccess = true
                bestFound = mid
                low = mid + 4
            } else {
                high = mid - 4
            }
        }

        if (anySuccess) bestFound.coerceIn(1280, 1500) else defaultMtu.coerceIn(1280, 1500)
    }
}
