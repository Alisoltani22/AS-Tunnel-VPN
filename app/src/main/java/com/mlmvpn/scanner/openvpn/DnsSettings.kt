package com.mlmvpn.scanner.openvpn

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.random.Random

enum class DnsMode { OFF, MANUAL, SMART }
data class DnsConfig(val mode: DnsMode = DnsMode.OFF, val primary: String = "1.1.1.1", val secondary: String = "8.8.8.8")
data class DnsPair(val primary: String, val secondary: String?) { val list get() = listOfNotNull(primary, secondary) }
data class DnsResult(val provider: String, val ip: String, val ms: Long?)
/** A DNS the user added by hand; shown and measured together with the built-in providers. */
data class CustomDns(val name: String, val primary: String, val secondary: String?) { val ips get() = listOfNotNull(primary, secondary) }

/** DNS choice (off / manual / smart), kept in plain preferences: no secrets in it. */
object DnsStore {
    val config = MutableStateFlow(DnsConfig())
    val smart = MutableStateFlow<DnsPair?>(null)
    val custom = MutableStateFlow<List<CustomDns>>(emptyList())
    /** Primary IPs of built-in DNS presets hidden/deleted by the user. */
    val hiddenBuiltIns = MutableStateFlow<Set<String>>(emptySet())
    /** What the running OpenVPN tunnel was given, for the page. */
    val activeInTunnel = MutableStateFlow<DnsPair?>(null)
    private var smartAt = 0L
    @Volatile private var loaded = false
    @Volatile private var cachedPrefs: android.content.SharedPreferences? = null

    @Synchronized
    private fun prefs(c: Context): android.content.SharedPreferences {
        cachedPrefs?.let { return it }
        val app = c.applicationContext
        val created = runCatching {
            val masterKey = androidx.security.crypto.MasterKey.Builder(app, androidx.security.crypto.MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()
            androidx.security.crypto.EncryptedSharedPreferences.create(
                app,
                "dns",
                masterKey,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            runCatching { app.deleteSharedPreferences("dns") }
            runCatching {
                val masterKey = androidx.security.crypto.MasterKey.Builder(app, androidx.security.crypto.MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build()
                androidx.security.crypto.EncryptedSharedPreferences.create(
                    app,
                    "dns",
                    masterKey,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.getOrElse {
                app.getSharedPreferences("dns_fallback", Context.MODE_PRIVATE)
            }
        }
        cachedPrefs = created
        return created
    }
    fun valid(ip: String): Boolean {
        val p = ip.trim().split('.')
        return p.size == 4 && p.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toInt() in 0..255 }
    }
    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        val p = prefs(c)
        config.value = DnsConfig(
            runCatching { DnsMode.valueOf(p.getString("mode", "OFF") ?: "OFF") }.getOrDefault(DnsMode.OFF),
            p.getString("primary", "1.1.1.1") ?: "1.1.1.1",
            p.getString("secondary", "8.8.8.8") ?: "8.8.8.8"
        )
        custom.value = (p.getString("custom", "") ?: "").lines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size >= 2 && valid(f[1])) CustomDns(f[0].ifBlank { f[1] }, f[1].trim(), f.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() && valid(it) }) else null
        }
        hiddenBuiltIns.value = (p.getString("hidden_builtins", "") ?: "")
            .split('\n', ',')
            .map { it.trim() }
            .filter { valid(it) }
            .toSet()
        loaded = true
    }
    /** Re-reads the preferences (after a Google restore wrote them). */
    @Synchronized
    fun reload(c: Context) { loaded = false; load(c) }
    private fun saveCustom(c: Context) {
        prefs(c).edit().putString("custom", custom.value.joinToString("\n") { "${it.name}\t${it.primary}\t${it.secondary.orEmpty()}" }).apply()
    }
    private fun saveHiddenBuiltIns(c: Context) {
        prefs(c).edit().putString("hidden_builtins", hiddenBuiltIns.value.joinToString("\n")).apply()
    }
    fun hideBuiltIn(c: Context, primaryIp: String) {
        load(c)
        val ip = primaryIp.trim()
        if (!valid(ip)) return
        hiddenBuiltIns.value = hiddenBuiltIns.value + ip
        saveHiddenBuiltIns(c)
    }
    fun restoreBuiltIns(c: Context) {
        load(c)
        hiddenBuiltIns.value = emptySet()
        saveHiddenBuiltIns(c)
    }
    fun setHiddenBuiltIns(c: Context, ips: Set<String>) {
        load(c)
        hiddenBuiltIns.value = ips.map { it.trim() }.filter { valid(it) }.toSet()
        saveHiddenBuiltIns(c)
    }
    /** False when the address is not a valid IPv4 address. */
    fun addCustom(c: Context, name: String, primary: String, secondary: String): Boolean {
        load(c)
        val p1 = primary.trim(); val p2 = secondary.trim()
        if (!valid(p1) || (p2.isNotEmpty() && !valid(p2))) return false
        val label = name.replace(Regex("[\\t\\r\\n]"), " ").trim().take(24).ifBlank { p1 }
        val entry = CustomDns(label, p1, p2.takeIf { it.isNotEmpty() && it != p1 })
        custom.value = custom.value.filterNot { it.primary == p1 } + entry
        saveCustom(c)
        return true
    }
    fun removeCustom(c: Context, ip: String) {
        load(c)
        custom.value = custom.value.filterNot { ip in it.ips }
        saveCustom(c)
    }
    fun save(c: Context, cfg: DnsConfig) {
        load(c)
        prefs(c).edit().putString("mode", cfg.mode.name).putString("primary", cfg.primary.trim()).putString("secondary", cfg.secondary.trim()).apply()
        config.value = cfg.copy(primary = cfg.primary.trim(), secondary = cfg.secondary.trim()); loaded = true
    }
    fun setSmart(p: DnsPair) { smart.value = p; smartAt = System.currentTimeMillis() }

    /** The servers to use right now, or null when DNS is off (or nothing usable was found). */
    suspend fun effective(c: Context): DnsPair? {
        load(c)
        val cfg = config.value
        return when (cfg.mode) {
            DnsMode.OFF -> null
            DnsMode.MANUAL -> {
                if (valid(cfg.primary)) {
                    val fallbackSec = if (cfg.primary != "1.1.1.1") "1.1.1.1" else "8.8.8.8"
                    val sec = cfg.secondary.takeIf { valid(it) && it != cfg.primary } ?: fallbackSec
                    DnsPair(cfg.primary, sec)
                } else null
            }
            DnsMode.SMART -> smart.value?.takeIf { System.currentTimeMillis() - smartAt < 600_000 }
                ?: DnsPair("1.1.1.1", "8.8.8.8")
        }
    }
}

object DnsBench {
    val candidates = listOf(
        "Cloudflare" to listOf("1.1.1.1", "1.0.0.1"),
        "Google" to listOf("8.8.8.8", "8.8.4.4"),
        "Quad9" to listOf("9.9.9.9", "149.112.112.112"),
        "OpenDNS" to listOf("208.67.222.222", "208.67.220.220"),
        "AdGuard" to listOf("94.140.14.14", "94.140.15.15"),
        "CleanBrowsing" to listOf("185.228.168.9", "185.228.169.9"),
        "Shecan" to listOf("178.22.122.100", "185.51.200.2"),
        "Electro" to listOf("78.157.42.100", "78.157.42.101"),
    )

    val discoveryPool = listOf(
        "Radar Game" to listOf("10.202.10.10", "10.202.10.11"),
        "Begzar" to listOf("185.55.226.26", "185.55.225.25"),
        "403.online" to listOf("10.202.10.202", "10.202.10.102"),
        "Shelter" to listOf("94.103.125.157", "94.103.125.158"),
        "ControlD" to listOf("76.76.2.0", "76.76.10.0"),
        "HostIran" to listOf("172.29.0.100", "172.29.2.100"),
        "Shatel DNS" to listOf("85.15.1.14", "85.15.1.15"),
        "Comodo Secure" to listOf("8.26.56.26", "8.20.247.20"),
        "Level3" to listOf("4.2.2.1", "4.2.2.2"),
        "DNS.WATCH" to listOf("84.200.69.80", "84.200.70.40"),
        "Cisco Umbrella" to listOf("208.67.222.220", "208.67.220.222"),
        "Mullvad DNS" to listOf("194.242.2.2", "194.242.2.3"),
        "UncensoredDNS" to listOf("91.239.100.100", "89.233.43.71"),
        "Alternate DNS" to listOf("76.76.19.19", "76.76.2.19"),
    )

    private val domains = listOf("google.com", "wikipedia.org")

    fun providers(): List<Pair<String, List<String>>> {
        val hidden = DnsStore.hiddenBuiltIns.value
        val customPrimary = DnsStore.custom.value.map { it.primary }.toSet()
        val visibleBuiltIns = candidates.filter { (_, ips) ->
            ips[0] !in hidden && ips[0] !in customPrimary
        }
        return visibleBuiltIns + DnsStore.custom.value.map { it.name to it.ips }
    }

    suspend fun discoverDns(context: android.content.Context): Int = coroutineScope {
        val existingIps = providers().flatMap { it.second }.toSet()
        val candidatesToTest = discoveryPool.filter { (_, ips) -> ips.none { it in existingIps } }
        if (candidatesToTest.isEmpty()) return@coroutineScope 0

        val results = candidatesToTest.map { (name, ips) ->
            async(Dispatchers.IO) {
                val p1Time = average(ips[0])
                if (p1Time != null) {
                    name to ips
                } else null
            }
        }.awaitAll().filterNotNull()

        var addedCount = 0
        results.forEach { (name, ips) ->
            val p2 = ips.getOrNull(1) ?: ""
            if (DnsStore.addCustom(context, name, ips[0], p2)) {
                addedCount++
            }
        }
        addedCount
    }

    suspend fun measureAll(): List<DnsResult> = coroutineScope {
        providers().flatMap { (name, ips) -> ips.map { name to it } }.distinctBy { it.second }
            .map { (name, ip) -> async(Dispatchers.IO) { DnsResult(name, ip, average(ip)) } }
            .awaitAll().sortedWith(compareBy({ it.ms == null }, { it.ms ?: 0L }))
    }

    /** Fastest server first; the second one from a different provider so one outage cannot take both. */
    fun pick(results: List<DnsResult>): DnsPair? {
        val ok = results.filter { it.ms != null }
        val first = ok.firstOrNull() ?: return null
        val second = ok.firstOrNull { it.provider != first.provider } ?: ok.getOrNull(1)
        return DnsPair(first.ip, second?.ip)
    }

    private fun average(ip: String): Long? {
        val times = domains.mapNotNull { query(ip, it) }
        return if (times.isEmpty()) null else times.sum() / times.size
    }

    /** One real A-record lookup over UDP; returns the milliseconds it took, or null on no/bad answer. */
    fun query(server: String, domain: String): Long? = runCatching {
        DatagramSocket().use { s ->
            s.soTimeout = 1200
            val id = Random.nextInt(0x10000)
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            domain.split('.').forEach { out.write(it.length); out.write(it.toByteArray()) }
            out.write(0); out.write(byteArrayOf(0, 1, 0, 1))
            val q = out.toByteArray()
            val t0 = System.nanoTime()
            s.send(DatagramPacket(q, q.size, InetAddress.getByName(server), 53))
            val buf = ByteArray(512)
            s.receive(DatagramPacket(buf, buf.size))
            if (buf[0] != q[0] || buf[1] != q[1] || (buf[3].toInt() and 0x0F) != 0) null
            else (System.nanoTime() - t0) / 1_000_000
        }
    }.getOrNull()
}
