package com.mlmvpn.scanner.openvpn

import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Round-trip time through the tunnel using safe Socket().use blocks on Dispatchers.IO
 * to prevent port and socket leaks.
 */
object LivePing {
    private val targets = listOf(
        "1.1.1.1" to 53,
        "8.8.8.8" to 53,
        "1.1.1.1" to 443,
        "8.8.8.8" to 443,
        "208.67.222.222" to 53
    )

    /**
     * Connects to a target with strict Socket().use block to guarantee socket closure.
     */
    private fun checkSingle(host: String, port: Int, timeoutMs: Int): Long {
        var ping = -1L
        Socket().use { s ->
            val start = System.currentTimeMillis()
            s.connect(InetSocketAddress(host, port), timeoutMs)
            ping = (System.currentTimeMillis() - start).coerceAtLeast(1)
        }
        return ping
    }

    /**
     * Safely measures live ping on Dispatchers.IO and posts result to onResult callback on Dispatchers.Main.
     */
    fun checkLivePingSafely(host: String? = null, port: Int? = null, onResult: (Long?) -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            val list = if (!host.isNullOrBlank() && port != null && (port in 1..65535)) listOf(host to port) else targets
            for ((h, p) in list) {
                val ping = runCatching { checkSingle(h, p, 1200) }.getOrDefault(-1L)
                if (ping > 0) {
                    withContext(Dispatchers.Main) { onResult(ping) }
                    return@launch
                }
            }
            withContext(Dispatchers.Main) { onResult(null) }
        }
    }
}
