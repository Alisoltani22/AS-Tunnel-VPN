package com.mlmvpn.scanner.quick

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Which network the phone is really on (under the VPN): Wi-Fi / mobile, operator and ISP. */
object NetworkWatch {
    data class Info(
        val kind: String,
        val operator: String? = null,
        val isp: String? = null,
        val online: Boolean = true,
        val captive: Boolean = false
    ) {
        val label get() = listOfNotNull(kind, operator, isp?.takeIf { it != operator }).joinToString(" · ")
        val connected get() = online && !captive

        fun displayLabel(isFa: Boolean): String {
            if (!online) return if (isFa) "آفلاین" else "Offline"
            val isWifi = kind.contains("Wi", ignoreCase = true)
            val isEthernet = kind == "اترنت" || kind.equals("Ethernet", ignoreCase = true)
            return when {
                isWifi -> {
                    val detail = operator?.takeIf { it.isNotBlank() }
                        ?: isp?.takeIf { it.isNotBlank() }
                    if (isFa) {
                        if (detail != null) "وایفای · $detail" else "وایفای (Wi-Fi)"
                    } else {
                        if (detail != null) "Wi-Fi · $detail" else "Wi-Fi"
                    }
                }
                isEthernet -> {
                    val detail = isp?.takeIf { it.isNotBlank() }
                    if (isFa) {
                        if (detail != null) "اترنت · $detail" else "اترنت"
                    } else {
                        if (detail != null) "Ethernet · $detail" else "Ethernet"
                    }
                }
                else -> {
                    val carrier = operator?.takeIf { it.isNotBlank() && it != "اینترنت همراه" }
                        ?: isp?.takeIf { it.isNotBlank() }
                    if (isFa) {
                        if (carrier != null) "اینترنت سیم‌کارت · $carrier" else "اینترنت سیم‌کارت"
                    } else {
                        if (carrier != null) "Mobile · $carrier" else "Mobile Data"
                    }
                }
            }
        }
    }

    val info = MutableStateFlow<Info?>(null)
    val activeNetwork = MutableStateFlow<Network?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private var ispJob: Job? = null
    private var lastKey: String? = null
    @Volatile private var lastStableKey: String? = null

    /** Stable network fingerprint across restarts (e.g. "Wi‑Fi|MySSID" or "اینترنت سیم‌کارت|ایرانسل"). */
    fun currentNetworkKey(): String? = lastStableKey

    fun start(context: Context) {
        if (started) return
        started = true
        val c = context.applicationContext
        com.mlmvpn.scanner.openvpn.VpnPrefs.load(c)
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val cb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) = refresh(c)
                override fun onLost(network: Network) = refresh(c)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh(c)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refresh(c)
                override fun onLost(network: Network) = refresh(c)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh(c)
            }
        }
        runCatching {
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(),
                cb
            )
        }
        refresh(c)
    }

    fun refreshNow(context: Context) {
        refresh(context.applicationContext)
    }

    @Suppress("DEPRECATION")
    private fun refresh(c: Context) {
        com.mlmvpn.scanner.openvpn.VpnPrefs.load(c)
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val nets = cm.allNetworks.mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } }
            .filter { (_, k) -> !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && k.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }

        fun pickByTransport(pool: List<Pair<Network, NetworkCapabilities>>): Pair<Network, NetworkCapabilities>? =
            pool.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
                ?: pool.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
                ?: pool.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }

        // Prefer validated, non-captive networks first so a broken Wi-Fi doesn't shadow working Cellular data
        val validatedNonCaptive = nets.filter { (_, k) ->
            k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !k.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        }
        val nonCaptive = nets.filter { (_, k) ->
            !k.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        }
        val pick = pickByTransport(validatedNonCaptive)
            ?: pickByTransport(nonCaptive)
            ?: pickByTransport(nets)
        if (pick == null) {
            info.value = Info("بدون اینترنت", online = false, captive = false)
            activeNetwork.value = null
            lastKey = null
            lastStableKey = null
            return
        }
        val (net, caps) = pick
        activeNetwork.value = net

        val isCaptive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)

        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi‑Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "اترنت"
            else -> "اینترنت سیم‌کارت"
        }

        var operator: String? = null
        if (kind == "Wi‑Fi") {
            operator = resolveWifiSsid(c, caps)
        } else if (kind == "اینترنت سیم‌کارت") {
            operator = getOperatorName(c)
        }

        // Stable fingerprint independent of ephemeral Android Network handle IDs across process restarts
        val stableKey = "$kind|${operator.orEmpty()}"

        // Ping cache persistence enabled (requested by user).
        // Network changes no longer invalidate the ping cache for TunnelBear, Mozilla, and URnetwork.
        lastStableKey = stableKey

        val key = "$kind|$net"
        val old = info.value
        info.value = Info(kind, operator, if (key == lastKey) old?.isp else null, captive = isCaptive)
        if (key == lastKey) return
        lastKey = key
        ispJob?.cancel()
        ispJob = scope.launch {
            delay(600)
            // Asked over the real network (bound to it), so a connected VPN does not answer instead.
            val isp = runCatching { ispOver(net) }.getOrNull()
            if (isp != null && lastKey == key) info.value = info.value?.copy(isp = isp)
        }
    }

    private fun resolveWifiSsid(c: Context, caps: NetworkCapabilities): String? {
        fun cleanSsid(raw: String?): String? {
            val s = raw?.trim()?.removePrefix("\"")?.removeSuffix("\"")?.trim() ?: return null
            if (s.isBlank() || s.equals("<unknown ssid>", ignoreCase = true) || s == "0x") return null
            return s
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val transportWifi = caps.transportInfo as? WifiInfo
            cleanSsid(transportWifi?.ssid)?.let { return it }
        }
        return try {
            val wifiManager = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            cleanSsid(wifiManager?.connectionInfo?.ssid)
        } catch (_: Exception) {
            null
        }
    }

    private fun ispOver(net: Network): String? {
        val c = net.openConnection(URL("https://ipwho.is/")) as HttpsURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 4000
        c.useCaches = false
        val body = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        val o = JSONObject(body)
        if (o.optBoolean("success", true).not()) return null
        val conn = o.optJSONObject("connection")
        return persianIsp(conn?.optString("isp").orEmpty().ifBlank { conn?.optString("org").orEmpty() })
    }

    internal fun mapCarrierName(code: String, rawName: String): String {
        val mapped = when (code.trim()) {
            "43211", "43219", "43270" -> "همراه اول (MCI)"
            "43235", "43293" -> "ایرانسل (Irancell)"
            "43220" -> "رایتل (Rightel)"
            "43208" -> "شاتل موبایل (Shatel)"
            "43214" -> "کیش‌سل (KishCell)"
            "43232" -> "تالیا (Taliya)"
            "43212" -> "سامانتل (Samantel)"
            else -> null
        }
        if (mapped != null) return mapped
        val s = rawName.trim().lowercase()
        return when {
            s.isBlank() || "verizon" in s || "android" in s || "unknown" in s || "emergency" in s -> "اینترنت همراه"
            "irancell" in s || "mtn" in s -> "ایرانسل (Irancell)"
            "mci" in s || "hamrah" in s || "tci" in s -> "همراه اول (MCI)"
            "rightel" in s -> "رایتل (Rightel)"
            "shatel" in s -> "شاتل موبایل (Shatel)"
            "samantel" in s -> "سامانتل (Samantel)"
            "taliya" in s -> "تالیا (Taliya)"
            else -> rawName.trim()
        }
    }

    private fun getOperatorName(c: Context): String? {
        val baseTm = c.getSystemService(TelephonyManager::class.java) ?: return null
        val dataSubId = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                SubscriptionManager.getActiveDataSubscriptionId()
            } else {
                SubscriptionManager.getDefaultDataSubscriptionId()
            }
        }.getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)

        val dataTm = if (dataSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            runCatching { baseTm.createForSubscriptionId(dataSubId) }.getOrNull() ?: baseTm
        } else {
            baseTm
        }

        val netOp = dataTm.networkOperator.orEmpty().ifBlank { baseTm.networkOperator.orEmpty() }
        val simOp = dataTm.simOperator.orEmpty().ifBlank { baseTm.simOperator.orEmpty() }
        val name = dataTm.networkOperatorName.orEmpty().ifBlank { baseTm.networkOperatorName.orEmpty() }
        val simName = dataTm.simOperatorName.orEmpty().ifBlank { baseTm.simOperatorName.orEmpty() }

        val code = netOp.ifBlank { simOp }
        val raw = name.ifBlank { simName }
        return mapCarrierName(code, raw)
    }

    private fun persianIsp(n: String): String {
        val s = n.lowercase()
        return when {
            "irancell" in s || "mtn" in s -> "ایرانسل"
            "mobile communication company" in s || "mci" in s -> "همراه اول"
            "rightel" in s -> "رایتل"
            "shatel mobile" in s -> "شاتل موبایل"
            "telecommunication company of iran" in s || "iran telecommunication" in s -> "مخابرات"
            "shatel" in s || "aria shatel" in s -> "شاتل"
            "asiatech" in s -> "آسیاتک"
            "pars online" in s || "parsonline" in s -> "پارس‌آنلاین"
            "mobinnet" in s || "mobin net" in s -> "مبین‌نت"
            "respina" in s -> "رسپینا"
            "hiweb" in s -> "های‌وب"
            "afranet" in s -> "افرانت"
            "pishgaman" in s -> "پیشگامان"
            "fanava" in s -> "فن‌آوا"
            "sabanet" in s -> "صبانت"
            else -> n.take(32)
        }
    }
}
