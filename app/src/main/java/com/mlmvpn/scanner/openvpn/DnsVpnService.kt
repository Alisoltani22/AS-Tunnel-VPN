package com.mlmvpn.scanner.openvpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mlmvpn.scanner.R
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * DNS without a VPN server. Android lets an app set DNS only through a VpnService, so this one
 * routes nothing but a made-up DNS address into a local tunnel and answers those UDP/53 queries
 * itself by forwarding them (primary first, then secondary) over the real network.
 */
class DnsVpnService : VpnService() {
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var pool: ExecutorService? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        VpnPrefs.load(applicationContext)
        if (intent?.action == STOP) { shutdown(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        val servers = listOfNotNull(intent?.getStringExtra("p"), intent?.getStringExtra("s"))
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "DNS", NotificationManager.IMPORTANCE_LOW))
        val notif = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DNS").setContentText(servers.joinToString(" · ")).setOngoing(true).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_SECRET).build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION, notif)
        }
        shutdown()
        val t = if (servers.isEmpty()) null else runCatching {
            Builder().setSession("OpenVPN A_S DNS").addAddress(LOCAL, 32).addDnsServer(FAKE).addRoute(FAKE, 32).setBlocking(true).establish()
        }.getOrNull()
        if (t == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        tun = t; active.value = servers; running.value = true
        Thread({ relay(t, servers) }, "dns-relay").start()
        return START_NOT_STICKY
    }

    private fun relay(t: ParcelFileDescriptor, servers: List<String>) {
        val input = FileInputStream(t.fileDescriptor)
        val output = FileOutputStream(t.fileDescriptor)
        val workers = Executors.newFixedThreadPool(16).also { pool = it }
        val buf = ByteArray(32767)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                val packet = buf.copyOf(n)
                workers.execute { runCatching { answer(packet, servers, output) } }
            }
        } catch (_: Exception) {}
        if (tun === t) { shutdown(); stopSelf() }
    }

    private fun answer(p: ByteArray, servers: List<String>, out: FileOutputStream) {
        if (p.size < 28 || (p[0].toInt() shr 4) != 4 || p[9].toInt() != 17) return
        val ihl = (p[0].toInt() and 15) * 4
        if (p.size < ihl + 8 || (((p[ihl + 2].toInt() and 255) shl 8) or (p[ihl + 3].toInt() and 255)) != 53) return
        val query = p.copyOfRange(ihl + 8, p.size)
        for (server in servers) {
            val data = forward(server, query) ?: continue
            val total = 28 + data.size
            val r = ByteArray(total)
            r[0] = 0x45; r[2] = (total shr 8).toByte(); r[3] = total.toByte(); r[8] = 64; r[9] = 17
            System.arraycopy(p, 16, r, 12, 4); System.arraycopy(p, 12, r, 16, 4)   // swap addresses
            val sum = checksum(r, 20); r[10] = (sum shr 8).toByte(); r[11] = sum.toByte()
            System.arraycopy(p, ihl + 2, r, 20, 2); System.arraycopy(p, ihl, r, 22, 2)   // swap ports
            val udp = 8 + data.size; r[24] = (udp shr 8).toByte(); r[25] = udp.toByte()   // UDP checksum 0 = none
            System.arraycopy(data, 0, r, 28, data.size)
            synchronized(out) { out.write(r) }
            return
        }
    }

    private fun forward(server: String, query: ByteArray): ByteArray? {
        if (VpnPrefs.dohEnabled.value) {
            forwardDoh(server, query)?.let { return it }
        }
        return runCatching {
            if (!DnsStore.valid(server)) return null
            DatagramSocket().use { s ->
                protect(s)   // keep this socket out of our own tunnel
                s.soTimeout = 1200
                s.send(DatagramPacket(query, query.size, InetAddress.getByName(server), 53))
                val buf = ByteArray(4096); val rp = DatagramPacket(buf, buf.size)
                s.receive(rp); buf.copyOf(rp.length)
            }
        }.getOrNull()
    }

    private fun forwardDoh(server: String, query: ByteArray): ByteArray? = runCatching {
        val dohUrl = when (server) {
            "1.1.1.1", "1.0.0.1" -> "https://1.1.1.1/dns-query"
            "8.8.8.8", "8.8.4.4" -> "https://dns.google/dns-query"
            "9.9.9.9", "149.112.112.112" -> "https://dns.quad9.net/dns-query"
            "94.140.14.14", "94.140.15.15" -> "https://dns.adguard-dns.com/dns-query"
            "208.67.222.222", "208.67.220.220", "208.67.222.220", "208.67.220.222" -> "https://doh.opendns.com/dns-query"
            "185.228.168.9", "185.228.169.9" -> "https://doh.cleanbrowsing.org/doh/family-filter/"
            "76.76.2.0", "76.76.10.0" -> "https://freedns.controld.com/p0"
            "194.242.2.2", "194.242.2.3" -> "https://dns.mullvad.net/dns-query"
            else -> return null // Preserve sanction-bypass / custom DNS (e.g. Shecan, Electro, Radar) via direct protected UDP/53
        }
        val net = com.mlmvpn.scanner.quick.NetworkWatch.activeNetwork.value
        val url = java.net.URL(dohUrl)
        val conn = (if (net != null) net.openConnection(url) else url.openConnection()) as javax.net.ssl.HttpsURLConnection
        if (net == null) {
            val delegate = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
            conn.sslSocketFactory = object : javax.net.ssl.SSLSocketFactory() {
                override fun getDefaultCipherSuites() = delegate.defaultCipherSuites
                override fun getSupportedCipherSuites() = delegate.supportedCipherSuites
                override fun createSocket(s: java.net.Socket, host: String, port: Int, autoClose: Boolean): java.net.Socket {
                    protect(s)
                    return delegate.createSocket(s, host, port, autoClose)
                }
                override fun createSocket(host: String, port: Int): java.net.Socket {
                    val raw = java.net.Socket()
                    protect(raw)
                    raw.connect(java.net.InetSocketAddress(host, port), 1500)
                    return delegate.createSocket(raw, host, port, true)
                }
                override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): java.net.Socket =
                    createSocket(host, port)
                override fun createSocket(host: InetAddress, port: Int): java.net.Socket {
                    val raw = java.net.Socket()
                    protect(raw)
                    raw.connect(java.net.InetSocketAddress(host, port), 1500)
                    return delegate.createSocket(raw, host.hostAddress, port, true)
                }
                override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): java.net.Socket =
                    createSocket(address, port)
            }
        }
        conn.requestMethod = "POST"
        conn.connectTimeout = 1500
        conn.readTimeout = 1500
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/dns-message")
        conn.setRequestProperty("Accept", "application/dns-message")
        conn.outputStream.use { it.write(query) }
        try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
            } else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun checksum(b: ByteArray, len: Int): Int {
        var s = 0; var i = 0
        while (i < len) { s += ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255); i += 2 }
        while (s shr 16 != 0) s = (s and 0xFFFF) + (s shr 16)
        return s.inv() and 0xFFFF
    }

    private fun shutdown() {
        running.value = false; active.value = emptyList()
        val t = tun; tun = null
        runCatching { t?.close() }
        pool?.shutdownNow(); pool = null
    }
    override fun onRevoke() { shutdown(); stopSelf(); super.onRevoke() }
    override fun onDestroy() { shutdown(); super.onDestroy() }

    companion object {
        const val STOP = "com.mlmvpn.dns.STOP"
        private const val CHANNEL = "mlmvpn_dns"
        private const val NOTIFICATION = 611
        private const val LOCAL = "10.111.222.1"
        private const val FAKE = "10.111.222.2"
        val running = MutableStateFlow(false)
        val active = MutableStateFlow<List<String>>(emptyList())
        fun start(c: Context, pair: DnsPair) {
            val sec = pair.secondary ?: if (pair.primary != "1.1.1.1") "1.1.1.1" else "8.8.8.8"
            ContextCompat.startForegroundService(c,
                Intent(c, DnsVpnService::class.java).putExtra("p", pair.primary).putExtra("s", sec))
        }
        fun stop(c: Context) { if (running.value) c.startService(Intent(c, DnsVpnService::class.java).setAction(STOP)) }
    }
}
