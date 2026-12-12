package com.mlmvpn.core.warp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.random.Random

/**
 * Hybrid SOCKS5 + Xray Fragment + Clean IP Engine.
 * Implements a parallel Cloudflare Clean IP scanner using Coroutines (<900ms latency)
 * and a local Loopback SOCKS5 proxy bridge that intercepts TLS ClientHello
 * and fragments them to bypass DPI safely without tun0 conflicts.
 */
@Suppress("unused")
object VlessXrayInjector {

    val bestCleanIp = MutableStateFlow<String?>(null)
    val bestCleanIpLatency = MutableStateFlow<Long?>(null)
    val fragmentStatus = MutableStateFlow("Inactive")
    var localProxyPort = 10808

    private var proxyJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Typical Cloudflare IP ranges to scan for latency
    private val cfIps = listOf(
        "104.16.132.229", "104.16.133.229", "104.17.132.229", "104.17.133.229",
        "104.18.132.229", "104.18.133.229", "104.19.132.229", "104.19.133.229",
        "104.20.132.229", "104.20.133.229", "104.21.132.229", "104.21.133.229",
        "104.24.132.229", "104.24.133.229", "104.25.132.229", "104.25.133.229",
        "104.26.132.229", "104.26.133.229", "104.27.132.229", "104.27.133.229"
    )

    /**
     * Parallel Cloudflare Clean IP scanner with a strict <900ms timeout
     */
    suspend fun scanCleanIP() = withContext(Dispatchers.IO) {
        val results = cfIps.map { ip ->
            async {
                measureLatency(ip)
            }
        }.awaitAll().filterNotNull()

        val best = results.filter { it.second < 900L }.minByOrNull { it.second }
        if (best != null) {
            bestCleanIp.value = best.first
            bestCleanIpLatency.value = best.second
        }
    }

    private fun measureLatency(ip: String): Pair<String, Long>? {
        return try {
            val start = System.currentTimeMillis()
            val socket = Socket()
            socket.connect(InetSocketAddress(ip, 443), 850)
            val latency = System.currentTimeMillis() - start
            socket.close()
            Pair(ip, latency)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Setup Local Loopback SOCKS5 Fragment Proxy on port 10808.
     */
    @Suppress("BlockingMethodInNonBlockingContext")
    suspend fun setupLoopbackFragmentProxy(isWifi: Boolean) {
        proxyJob?.cancelAndJoin()
        proxyJob = scope.launch {
            try {
                // Fragment sizing based on network type
                val fragLengthMin = if (isWifi) 20 else 10
                val fragLengthMax = if (isWifi) 50 else 30
                val intervalMin = 10
                val intervalMax = 20

                val serverSocket: ServerSocket = try {
                    ServerSocket(10808, 50, InetAddress.getByName("127.0.0.1"))
                } catch (_: Exception) {
                    ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
                }
                
                localProxyPort = serverSocket.localPort
                fragmentStatus.value = "Active (${fragLengthMin}-${fragLengthMax}B)"

                while (isActive) {
                    val clientSocket = serverSocket.accept()
                    launch {
                        handleSocks5Connection(clientSocket, fragLengthMin, fragLengthMax, intervalMin, intervalMax)
                    }
                }
            } catch (_: Exception) {
                fragmentStatus.value = "Error"
            }
        }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    private suspend fun handleSocks5Connection(
        clientSocket: Socket,
        fragLengthMin: Int,
        fragLengthMax: Int,
        intervalMin: Int,
        intervalMax: Int
    ) = withContext(Dispatchers.IO) {
        var remoteSocket: Socket? = null
        try {
            val input = clientSocket.getInputStream()
            val output = clientSocket.getOutputStream()

            // SOCKS5 Handshake
            val header = ByteArray(2)
            if (input.read(header) != 2 || header[0] != 0x05.toByte()) return@withContext
            val numMethods = header[1].toInt()
            val methods = ByteArray(numMethods)
            input.read(methods)

            // NO AUTH required
            output.write(byteArrayOf(0x05, 0x00))

            // SOCKS5 Connection Request
            val reqHeader = ByteArray(4)
            if (input.read(reqHeader) != 4 || reqHeader[0] != 0x05.toByte() || reqHeader[1] != 0x01.toByte()) return@withContext

            val atyp = reqHeader[3]
            var dstAddr = ""
            if (atyp == 0x01.toByte()) { // IPv4
                val addr = ByteArray(4)
                input.read(addr)
                dstAddr = addr.joinToString(".") { (it.toInt() and 0xFF).toString() }
            } else if (atyp == 0x03.toByte()) { // Domain
                val len = input.read()
                val addr = ByteArray(len)
                input.read(addr)
                dstAddr = String(addr)
            } else if (atyp == 0x04.toByte()) { // IPv6
                val addr = ByteArray(16)
                input.read(addr)
            }

            val portBuf = ByteArray(2)
            input.read(portBuf)
            val dstPort = ((portBuf[0].toInt() and 0xFF) shl 8) or (portBuf[1].toInt() and 0xFF)

            // Connect to Target Destination requested by SOCKS5 client (avoid tun0 conflict via underlying network)
            remoteSocket = Socket()
            com.mlmvpn.scanner.quick.NetworkWatch.activeNetwork.value?.bindSocket(remoteSocket)
            
            val targetHost = dstAddr.ifEmpty { "127.0.0.1" }
            remoteSocket.connect(InetSocketAddress(targetHost, dstPort), 8000)

            // Reply Success to local client
            val bindAddr = remoteSocket.localAddress.address
            val bindPort = remoteSocket.localPort
            val reply = ByteArray(4 + bindAddr.size + 2)
            reply[0] = 0x05
            reply[1] = 0x00 // Success status
            reply[2] = 0x00
            reply[3] = if (bindAddr.size == 4) 0x01 else 0x04
            System.arraycopy(bindAddr, 0, reply, 4, bindAddr.size)
            reply[reply.size - 2] = (bindPort shr 8).toByte()
            reply[reply.size - 1] = bindPort.toByte()
            output.write(reply)

            // Data Relay with TLS ClientHello DPI Fragmentation
            val remoteInput = remoteSocket.getInputStream()
            val remoteOutput = remoteSocket.getOutputStream()

            val toRemote = launch {
                try {
                    val buffer = ByteArray(8192)
                    var isFirstPacket = true
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        
                        // Detect TLS ClientHello (0x16 0x03)
                        if (isFirstPacket && read > 10 && buffer[0] == 0x16.toByte() && buffer[1] == 0x03.toByte()) {
                            // Intercepted TLS ClientHello, apply fragmentation!
                            var offset = 0
                            while (offset < read) {
                                val chunk = Random.nextInt(fragLengthMin, fragLengthMax + 1).coerceAtMost(read - offset)
                                remoteOutput.write(buffer, offset, chunk)
                                remoteOutput.flush()
                                offset += chunk
                                delay(Random.nextLong(intervalMin.toLong(), intervalMax.toLong() + 1))
                            }
                        } else {
                            remoteOutput.write(buffer, 0, read)
                            remoteOutput.flush()
                        }
                        isFirstPacket = false
                    }
                } catch (_: Exception) { /* Silently close */ }
            }

            val toLocal = launch {
                try {
                    val buffer = ByteArray(8192)
                    while (isActive) {
                        val read = remoteInput.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        output.flush()
                    }
                } catch (_: Exception) { /* Silently close */ }
            }

            toRemote.join()
            toLocal.join()

        } catch (_: Exception) {
            // Drop connection silently on any error to prevent memory leaks
        } finally {
            runCatching { clientSocket.close() }
            runCatching { remoteSocket?.close() }
        }
    }
}