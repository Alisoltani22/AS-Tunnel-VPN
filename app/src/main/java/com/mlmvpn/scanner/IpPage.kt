package com.mlmvpn.scanner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.mozilla.MozillaCoreClient
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.mozilla.MozillaVpnPhase
import com.mlmvpn.scanner.openvpn.ConnectionPhase
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.quick.GeoLabel
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.urnetwork.UrnetworkVpnPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mobile.Mobile
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class IpInfo(
    val ip: String,
    val city: String?,
    val region: String?,
    val countryCode: String?,
    val country: String?,
    val isp: String?,
)

/** Public IP as the internet sees it right now (through OpenVPN or Mozilla VPN when connected). */
internal object IpLookup {
    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        c.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
        c.setRequestProperty("Pragma", "no-cache")
        c.useCaches = false
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(body)
        } finally {
            c.disconnect()
        }
    }

    private fun JSONObject.str(k: String) = optString(k).takeIf { it.isNotBlank() && it != "null" }

    private fun isMozillaVpnActive(): Boolean =
        MozillaManager.serviceRunning.value ||
            MozillaManager.vpnPhase.value == MozillaVpnPhase.CONNECTED

    private fun isUrnetworkVpnActive(): Boolean =
        UrnetworkManager.serviceRunning.value ||
            UrnetworkManager.vpnPhase.value == UrnetworkVpnPhase.CONNECTED

    private fun fetchFromUrnetworkStatus(): IpInfo? {
        val st = UrnetworkManager.status.value
        val ip = st.exitIp.takeIf { it.isNotBlank() && !it.contains(":") } ?: return null
        val cc = st.exitCountryCode.takeIf { it.length == 2 }
        val geo = cc?.let { GeoLabel.countryFromCode(it, Locale.getDefault()) }
        return IpInfo(
            ip = ip,
            city = st.exitCity.takeIf { it.isNotBlank() },
            region = cc,
            countryCode = cc,
            country = st.exitCountryName.takeIf { it.isNotBlank() } ?: geo?.name,
            isp = st.exitIsp.takeIf { it.isNotBlank() } ?: "URnetwork P2P"
        )
    }

    private fun resolveMozillaProxyAddr(): InetSocketAddress? {
        val raw = runCatching { Mobile.proxyAddress() }.getOrNull().orEmpty()
            .ifBlank { MozillaManager.status.value.proxy?.listen.orEmpty() }
            .trim()
        if (raw.isEmpty()) return null
        val colon = raw.lastIndexOf(':')
        if (colon < 0) return null
        var host = raw.substring(0, colon).removePrefix("[").removeSuffix("]")
        val port = raw.substring(colon + 1).toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        if (host.isBlank() || host == "0.0.0.0" || host == "::") host = "127.0.0.1"
        return InetSocketAddress(host, port)
    }

    private fun buildProxyClient(proxy: Proxy, timeoutSec: Long = 5): OkHttpClient =
        OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()

    private fun httpGetViaClient(client: OkHttpClient, url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .header("Cache-Control", "no-cache, no-store, must-revalidate")
            .build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            res.body?.string()
        }
    }.getOrNull()

    private fun parseTraceBody(body: String): Pair<String, String?>? {
        val lines = body.lines()
        val ip = lines.find { it.startsWith("ip=") }?.substringAfter("ip=")?.trim()
        val loc = lines.find { it.startsWith("loc=") }?.substringAfter("loc=")?.trim()
        if (ip.isNullOrBlank() || ip.contains(":")) return null
        return ip to loc?.takeIf { it.length == 2 }
    }

    private fun fetchViaMozillaProxy(): IpInfo? {
        val addr = resolveMozillaProxyAddr() ?: return null
        val proxies = listOf(
            Proxy(Proxy.Type.SOCKS, addr),
            Proxy(Proxy.Type.HTTP, addr)
        )
        for (proxy in proxies) {
            val client = buildProxyClient(proxy, timeoutSec = 5)

            httpGetViaClient(client, "https://ipwho.is/?lang=en")?.let { body ->
                runCatching {
                    val o = JSONObject(body)
                    val ip = o.str("ip")
                    if (o.optBoolean("success", true) && ip != null && !ip.contains(":")) {
                        return IpInfo(
                            ip = ip,
                            city = o.str("city"),
                            region = o.str("region"),
                            countryCode = o.str("country_code"),
                            country = o.str("country"),
                            isp = o.optJSONObject("connection")?.let { it.str("isp") ?: it.str("org") }
                        )
                    }
                }
            }

            httpGetViaClient(client, "https://ipapi.co/json/")?.let { body ->
                runCatching {
                    val o = JSONObject(body)
                    val ip = o.str("ip")
                    if (ip != null && !ip.contains(":")) {
                        return IpInfo(
                            ip = ip,
                            city = o.str("city"),
                            region = o.str("region"),
                            countryCode = o.str("country_code"),
                            country = o.str("country_name"),
                            isp = o.str("org")
                        )
                    }
                }
            }

            httpGetViaClient(client, "https://freeipapi.com/api/json")?.let { body ->
                runCatching {
                    val o = JSONObject(body)
                    val ip = o.str("ipAddress")
                    if (ip != null && !ip.contains(":")) {
                        return IpInfo(
                            ip = ip,
                            city = o.str("cityName"),
                            region = o.str("regionName"),
                            countryCode = o.str("countryCode"),
                            country = o.str("countryName"),
                            isp = o.str("isp")
                        )
                    }
                }
            }

            httpGetViaClient(client, "https://1.1.1.1/cdn-cgi/trace")?.let { body ->
                parseTraceBody(body)?.let { (ip, loc) ->
                    val st = MozillaManager.status.value
                    val code = loc ?: st.exit?.countryCode?.takeIf { it.length == 2 } ?: st.proxy?.countryCode
                    val geo = code?.let { GeoLabel.countryFromCode(it, Locale.getDefault()) }
                    return IpInfo(
                        ip = ip,
                        city = st.exit?.city?.ifBlank { null } ?: st.proxy?.cityName?.ifBlank { null },
                        region = code,
                        countryCode = code,
                        country = geo?.name ?: st.exit?.countryName?.ifBlank { null } ?: st.proxy?.countryName?.ifBlank { null },
                        isp = st.exit?.network?.ifBlank { null } ?: "Mozilla VPN"
                    )
                }
            }
        }
        return null
    }

    private fun fetchFromMozillaCore(context: android.content.Context): IpInfo? {
        val freshTest = runCatching {
            runBlocking { MozillaCoreClient.testConnection(context) }
        }.getOrNull()
        val refreshedStatus = runCatching {
            runBlocking { MozillaCoreClient.status(context) }
        }.getOrNull() ?: MozillaManager.status.value

        val exit = refreshedStatus.exit
        val proxy = refreshedStatus.proxy
        val test = freshTest ?: refreshedStatus.lastTest
        val ip = exit?.ipv4?.takeIf { it.isNotBlank() }
            ?: test?.exitIpv4?.takeIf { it.isNotBlank() }
            ?: return null

        val code = exit?.countryCode?.takeIf { it.length == 2 }
            ?: proxy?.countryCode?.takeIf { it.length == 2 }
        val countryName = exit?.countryName?.takeIf { it.isNotBlank() }
            ?: test?.exitCountry?.takeIf { it.isNotBlank() }
            ?: proxy?.countryName?.takeIf { it.isNotBlank() }
        val city = exit?.city?.takeIf { it.isNotBlank() }
            ?: test?.exitCity?.takeIf { it.isNotBlank() }
            ?: proxy?.cityName?.takeIf { it.isNotBlank() }
        val isp = exit?.network?.takeIf { it.isNotBlank() }
            ?: test?.exitNetwork?.takeIf { it.isNotBlank() }
            ?: "Mozilla VPN (Fastly)"

        return IpInfo(
            ip = ip,
            city = city,
            region = code,
            countryCode = code,
            country = countryName,
            isp = isp
        )
    }

    fun fetchIpv4(context: android.content.Context): String? {
        if (isUrnetworkVpnActive()) {
            UrnetworkManager.status.value.exitIp.takeIf { it.isNotBlank() && !it.contains(":") }?.let { return it }
            return null
        }

        if (isMozillaVpnActive()) {
            val st = MozillaManager.status.value
            st.exit?.ipv4?.takeIf { it.isNotBlank() && !it.contains(":") }?.let { return it }
            st.lastTest?.exitIpv4?.takeIf { it.isNotBlank() && !it.contains(":") }?.let { return it }
            resolveMozillaProxyAddr()?.let { addr ->
                for (type in listOf(Proxy.Type.SOCKS, Proxy.Type.HTTP)) {
                    val client = buildProxyClient(Proxy(type, addr), timeoutSec = 4)
                    httpGetViaClient(client, "https://1.1.1.1/cdn-cgi/trace")?.let { body ->
                        parseTraceBody(body)?.first?.let { return it }
                    }
                    httpGetViaClient(client, "https://api4.ipify.org")?.trim()?.let { ip ->
                        if (ip.isNotBlank() && !ip.contains(":")) return ip
                    }
                }
            }
            return fetchFromMozillaCore(context)?.ip
        }

        runCatching {
            val c = URL("https://1.1.1.1/cdn-cgi/trace").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 3000; c.readTimeout = 3000
            c.useCaches = false
            val lines = c.inputStream.bufferedReader().use { it.readText() }.lines()
            val ip = lines.find { it.startsWith("ip=") }?.substringAfter("ip=")?.trim()
            if (!ip.isNullOrBlank() && !ip.contains(":")) return ip
        }
        runCatching {
            val c = URL("https://api4.ipify.org").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 3000; c.readTimeout = 3000
            c.useCaches = false
            val ip = c.inputStream.bufferedReader().use { it.readText() }.trim()
            if (ip.isNotBlank() && !ip.contains(":")) return ip
        }
        runCatching {
            val o = get("https://ipwho.is/")
            if (o.optBoolean("success", true)) {
                val ip = o.str("ip")
                if (!ip.isNullOrBlank() && !ip.contains(":")) return ip
            }
        }
        return null
    }

    fun fetch(context: android.content.Context): IpInfo {
        if (isUrnetworkVpnActive()) {
            fetchFromUrnetworkStatus()?.let { return it }
            error("URnetwork exit IP resolving")
        }

        // When Mozilla VPN is active, this app process is disallowed from the TUN to avoid Go core loops.
        // Always route lookup through the Go core proxy or query Go core exit telemetry directly.
        if (isMozillaVpnActive()) {
            fetchViaMozillaProxy()?.let { return it }
            fetchFromMozillaCore(context)?.let { return it }
            error("Mozilla exit IP unavailable")
        }

        // Fallback 1: Cloudflare trace (fast, reliable in Iran)
        runCatching {
            val c = URL("https://1.1.1.1/cdn-cgi/trace").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 3000; c.readTimeout = 3000
            c.useCaches = false
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val lines = body.lines()
            val ip = lines.find { it.startsWith("ip=") }?.substringAfter("ip=")
            val loc = lines.find { it.startsWith("loc=") }?.substringAfter("loc=")
            if (ip != null && !ip.contains(":")) {
                if (loc == "IR") {
                    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
                    val operator = runCatching {
                        val tm = context.getSystemService(android.content.Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
                        tm.networkOperatorName.takeIf { it.isNotBlank() }
                    }.getOrNull()
                    val irLabel = if (isFa) "ایران" else "Iran"
                    val ispFallback = if (isFa) "ISP ایرانی" else "Iranian ISP"
                    return IpInfo(ip, irLabel, "IR", "IR", irLabel, operator ?: ispFallback)
                }
            }
        }

        // Fallback 2: ipwho.is
        runCatching {
            val o = get("https://ipwho.is/?lang=en")
            if (o.optBoolean("success", true) && o.str("ip")?.contains(":") == false) {
                return IpInfo(
                    o.str("ip")!!, o.str("city"), o.str("region"), o.str("country_code"), o.str("country"),
                    o.optJSONObject("connection")?.let { it.str("isp") ?: it.str("org") }
                )
            }
        }

        // Fallback 3: ipapi.co (HTTPS)
        runCatching {
            val o = get("https://ipapi.co/json/")
            if (o.str("ip")?.contains(":") == false) {
                return IpInfo(
                    o.str("ip")!!, o.str("city"), o.str("region"), o.str("country_code"), o.str("country_name"), o.str("org")
                )
            }
        }

        // Fallback 4: freeipapi.com
        val oInfo = get("https://freeipapi.com/api/json")
        return IpInfo(
            oInfo.str("ipAddress") ?: error("IP missing"),
            oInfo.str("cityName"),
            oInfo.str("regionName"),
            oInfo.str("countryCode"),
            oInfo.str("countryName"),
            oInfo.str("isp") ?: "Unknown"
        )
    }
}

@Composable
internal fun IpScreen(onBack: () -> Unit) {
    val conn by OpenVpnRuntime.connection.collectAsState()
    val mozillaPhase by MozillaManager.vpnPhase.collectAsState()
    val mozillaRunning by MozillaManager.serviceRunning.collectAsState()
    val mozillaStatus by MozillaManager.status.collectAsState()
    val urnetPhase by UrnetworkManager.vpnPhase.collectAsState()
    val urnetRunning by UrnetworkManager.serviceRunning.collectAsState()
    val urnetStatus by UrnetworkManager.status.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<IpInfo?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    val openVpnConnected = conn.phase == ConnectionPhase.CONNECTED && conn.detail != "VERIFYING"
    val mozillaConnected = mozillaRunning || mozillaPhase == MozillaVpnPhase.CONNECTED
    val urnetworkConnected = urnetRunning || urnetPhase == UrnetworkVpnPhase.CONNECTED
    val connected = openVpnConnected || mozillaConnected || urnetworkConnected

    fun refresh() {
        if (loading) return
        scope.launch {
            loading = true; error = null
            val r = withContext(Dispatchers.IO) { runCatching { IpLookup.fetch(context) } }
            r.onSuccess { info = it }.onFailure { error = context.getString(R.string.ip_fetch_failed) }
            loading = false
        }
    }

    // Auto-refresh when external/internal VPN status changes
    val cm = remember { context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager }
    var anyVpnActive by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val request = android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_VPN).build()
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) { anyVpnActive = true }
            override fun onLost(network: android.net.Network) { anyVpnActive = false }
        }
        val registered = runCatching { cm.registerNetworkCallback(request, callback); true }.getOrDefault(false)
        anyVpnActive = runCatching {
            cm.activeNetwork?.let { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) } == true
        }.getOrDefault(false)
        onDispose {
            if (registered) runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }

    LaunchedEffect(connected, anyVpnActive, mozillaPhase, mozillaStatus.exit?.ipv4, mozillaStatus.proxy?.countryCode, urnetPhase, urnetStatus.exitIp) {
        delay(500)
        refresh()
    }

    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }

    val statusBadgeColor = when {
        connected -> Good
        anyVpnActive -> Teal
        else -> Bad
    }

    val statusBadgeText = when {
        urnetworkConnected -> if (isFa) "متصل به VPN (URnetwork 🌐)" else "Connected to URnetwork VPN 🌐"
        mozillaConnected -> if (isFa) "متصل به VPN (موزیلا 🦊)" else "Connected to Mozilla VPN 🦊"
        openVpnConnected -> if (isFa) "متصل به VPN (داخلی)" else "Connected to App VPN"
        anyVpnActive -> if (isFa) "متصل به VPN (خارجی)" else "Connected to External VPN"
        else -> if (isFa) "بدون VPN (آی‌پی واقعی)" else "Direct Connection (No VPN)"
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text("←", fontSize = 26.sp, color = Color.White, modifier = Modifier.clickable { onBack() }.padding(end = 12.dp))
                Text(stringResource(R.string.ip_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Cyan)
            }
            FeatureInfoButton(
                title = if (isFa) "بررسی آی‌پی و نشت موقعیت جغرافیایی" else "IP & Geo Location Check",
                description = if (isFa) {
                    "این ابزار آدرس IPv4 عمومی، شهر، کشور و سرویس‌دهنده (ISP) شما را دقیقاً همان‌طور که سایت‌ها می‌بینند استعلام می‌گیرد.\n\n" +
                    "• ۳ وضعیت هوشمند: به صورت زنده بین «متصل به VPN داخلی»، «متصل به VPN خارجی» و «اتصال مستقیم (IP واقعی)» تفکیک قائل می‌شود.\n" +
                    "• بدون کش قدیمی: با هربار تغییر وضعیت VPN خودکار بروزرسانی می‌شود تا مطمئن شوید آی‌پی واقعی و اپراتور شما نشت نکرده است."
                } else {
                    "Queries your live public IPv4 address, city, country, and ISP exactly as external websites see it.\n\n" +
                    "• 3-State Detection: Distinguishes between App VPN, External VPN, and Direct ISP connection.\n" +
                    "• Cache-Free Refresh: Auto-refreshes whenever VPN state changes so you can verify zero IP or ISP leaks."
                }
            )
        }

        // status card
        Row(
            Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(20.dp)).border(1.dp, CardBorder, RoundedCornerShape(20.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.size(56.dp).background(Card2, CircleShape), Alignment.Center) { Text("🌐", fontSize = 26.sp) }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.ip_connection_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    FeatureInfoButton(
                        title = if (isFa) "رادار شناسه IP و موقعیت جغرافیایی" else "IP & Geo Location Radar",
                        description = if (isFa) {
                            "چه کار می‌کند؟ از چندین سرور معتبر (Cloudflare، ipwho.is، ipapi و ...) بدون کش استعلام می‌گیرد تا IPv4 عمومی، شهر، کشور و ISP شما را نمایش دهد.\n\n" +
                            "چگونه از آن استفاده کنیم؟ پس از اتصال به VPN روی آیکون کپی کنار IP بزنید یا بررسی کنید کشور و ISP به سرور مقصد تغییر کرده باشد؛ اگر همچنان نام اپراتور ایران را دیدید، ترافیک شما از تونل عبور نکرده است."
                        } else {
                            "What it does: Queries multiple cache-busted endpoints (Cloudflare trace, ipwho.is, ipapi) to show your live public IPv4, location, and ISP.\n\n" +
                            "How to use it: After connecting, verify the country and ISP match your VPN exit server rather than your domestic carrier."
                        }
                    )
                }
                Text(statusBadgeText, color = statusBadgeColor, fontSize = 14.sp)
            }
        }

        // details card
        Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(20.dp)).border(1.dp, CardBorder, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 6.dp)) {
            val i: IpInfo? = info
            val country = i?.let {
                it.countryCode?.let { code -> GeoLabel.countryFromCode(code, Locale.getDefault()) }
                    ?: it.country?.let { name -> GeoLabel.countryFromText(listOf(name), Locale.getDefault()) }
            }
            val cityText = i?.let {
                val parts = mutableListOf<String>()
                if (!it.city.isNullOrBlank()) parts.add(it.city)
                if (!it.region.isNullOrBlank() && it.region != it.city) parts.add(it.region)
                if (parts.isNotEmpty()) parts.joinToString(", ") else null
            } ?: "—"

            InfoLine(
                stringResource(R.string.current_ip),
                when {
                    i != null -> i.ip
                    loading -> "…"
                    else -> "—"
                },
                highlight = true,
                action = if (i != null) ({
                    clipboard.setText(AnnotatedString(i.ip)); copied = true
                }) else null,
                actionLabel = if (copied) "✓" else "⧉"
            )
            Divider(color = Card2)
            InfoLine(stringResource(R.string.city), cityText)
            Divider(color = Card2)
            InfoLine(stringResource(R.string.country), country?.let { "${it.flag} ${it.name}" } ?: i?.country ?: "—")
            Divider(color = Card2)
            InfoLine(stringResource(R.string.isp), i?.isp ?: "—")
        }

        error?.let { Text(it, color = Bad, fontSize = 13.sp) }
        Text(stringResource(R.string.ip_explanation), color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())

        OutlinedButton(onClick = { refresh() }, enabled = !loading, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = Cyan, strokeWidth = 2.dp)
            else Text(stringResource(R.string.refresh_button), color = Cyan, fontSize = 15.sp)
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String, highlight: Boolean = false, action: (() -> Unit)? = null, actionLabel: String = "") {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 14.sp, modifier = Modifier.width(110.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
            Text(value, color = if (highlight) Cyan else Color(0xFFF8FAFC), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        if (action != null) Text(actionLabel, color = Cyan, fontSize = 20.sp, modifier = Modifier.clickable { action() }.padding(horizontal = 8.dp))
    }
}
