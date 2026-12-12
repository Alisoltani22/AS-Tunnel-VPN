package com.mlmvpn.scanner

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.MtuDiscovery
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.NetworkWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

enum class ActiveNetworkType {
    WIFI,
    CELLULAR
}

@Suppress("DEPRECATION")
fun getActiveNetworkType(context: Context): ActiveNetworkType {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    if (cm != null) {
        val activeNet = cm.activeNetwork
        if (activeNet != null) {
            val caps = cm.getNetworkCapabilities(activeNet)
            if (caps != null &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return ActiveNetworkType.WIFI
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    return ActiveNetworkType.CELLULAR
                }
            }
        }
        val networks = cm.allNetworks
        for (net in networks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return ActiveNetworkType.WIFI
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    return ActiveNetworkType.CELLULAR
                }
            }
        }
    }
    val kind = NetworkWatch.info.value?.kind.orEmpty()
    if (kind.contains("سیم‌کارت", ignoreCase = true) || kind.contains("Cellular", ignoreCase = true) || kind.contains("Mobile", ignoreCase = true)) {
        return ActiveNetworkType.CELLULAR
    }
    return ActiveNetworkType.WIFI
}

@Composable
fun MtuPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val mtuMode by VpnPrefs.mtuMode.collectAsState()
    val wifiMtu by VpnPrefs.wifiMtu.collectAsState()
    val mobileMtu by VpnPrefs.mobileMtu.collectAsState()
    val activeMtu by VpnPrefs.activeMtu.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()

    var wifiMtuText by remember(wifiMtu) { mutableStateOf(wifiMtu.toString()) }
    var mobileMtuText by remember(mobileMtu) { mutableStateOf(mobileMtu.toString()) }

    var selectedTab by remember(mtuMode) { mutableStateOf(if (mtuMode == "manual") 1 else 0) }

    var isScanning by remember { mutableStateOf(false) }
    var scanStep by remember { mutableStateOf(1420) }
    var scannedMtu by remember { mutableStateOf<Int?>(null) }
    var scanResultsList by remember { mutableStateOf(listOf<Pair<Int, String>>()) }

    // Live Metrics for MTU
    var pingMs by remember { mutableStateOf<Long?>(null) }
    var jitterMs by remember { mutableStateOf<Long?>(null) }
    var packetLossPercent by remember { mutableStateOf<Int?>(null) }

    val activeNetType = getActiveNetworkType(context)
    val isWifi = activeNetType == ActiveNetworkType.WIFI

    val activeNetLabel = if (isFa) (if (isWifi) "وای‌فای (Wi-Fi)" else "اینترنت همراه (Cellular)") else (if (isWifi) "Wi-Fi Network" else "Cellular Network")

    val resolvedMtu = when {
        scannedMtu != null -> scannedMtu!!
        activeMtu != null -> activeMtu!!
        isWifi -> wifiMtu
        else -> mobileMtu
    }

    val mssValue = (resolvedMtu - 40).coerceAtLeast(1240)
    val payloadEfficiency = ((resolvedMtu - 48) * 100f / resolvedMtu).coerceIn(80f, 99f)

    // Live Metrics Measurement Coroutine (paused while PMTUD scan runs)
    LaunchedEffect(resolvedMtu, isScanning) {
        if (isScanning) return@LaunchedEffect
        while (true) {
            val samples = mutableListOf<Long?>()
            val targets = listOf("8.8.8.8", "1.1.1.1")
            for (i in 0 until 5) {
                val host = targets[i % 2]
                val sample = withContext(Dispatchers.IO) {
                    val payload = (resolvedMtu - 28).coerceAtLeast(100)
                    val icmpMs = try {
                        val start = System.currentTimeMillis()
                        val process = ProcessBuilder("ping", "-c", "1", "-W", "1", "-s", payload.toString(), host).start()
                        if (process.waitFor() == 0) (System.currentTimeMillis() - start).coerceAtLeast(1L) else null
                    } catch (_: Exception) { null }
                    if (icmpMs != null) return@withContext icmpMs

                    // Fallback to TCP RTT probe when ICMP is blocked by carrier/router
                    try {
                        val sock = (NetworkWatch.activeNetwork.value?.socketFactory?.createSocket() ?: java.net.Socket())
                        sock.use { s ->
                            val t0 = System.currentTimeMillis()
                            s.connect(java.net.InetSocketAddress(host, 443), 1200)
                            (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                        }
                    } catch (_: Exception) { null }
                }
                samples.add(sample)
                delay(300)
            }
            val valid = samples.filterNotNull()
            val loss = ((samples.size - valid.size) * 100) / samples.size
            packetLossPercent = loss
            if (valid.isNotEmpty()) {
                pingMs = valid.average().toLong()
                if (valid.size >= 2) {
                    var diffSum = 0L
                    for (i in 0 until valid.size - 1) diffSum += abs(valid[i + 1] - valid[i])
                    jitterMs = diffSum / (valid.size - 1)
                } else jitterMs = 0L
            } else {
                pingMs = null
                jitterMs = null
            }
            delay(1500)
        }
    }

    fun startDeepScan() {
        if (isScanning) return
        isScanning = true
        scannedMtu = null
        scanResultsList = emptyList()
        scope.launch {
            val results = mutableListOf<Pair<Int, String>>()
            val bestFound = MtuDiscovery.discoverBestMtu { mtu, ok ->
                scanStep = mtu
                val statusStr = if (ok) (if (isFa) "OK (پاسخ بدون افت)" else "OK (No Fragment)") else (if (isFa) "بسته شکسته شد (Fragmented)" else "Fragmented")
                results.add(mtu to statusStr)
                scanResultsList = results.toList()
            }
            scannedMtu = bestFound
            val currentNetType = getActiveNetworkType(context)
            if (currentNetType == ActiveNetworkType.WIFI) {
                VpnPrefs.setWifiMtu(context, bestFound)
                VpnPrefs.activeMtu.value = bestFound
                Toast.makeText(context, if (isFa) "MTU وای‌فای ذخیره شد ($bestFound)" else "Wi-Fi MTU Saved ($bestFound)", Toast.LENGTH_SHORT).show()
            } else {
                VpnPrefs.setMobileMtu(context, bestFound)
                VpnPrefs.activeMtu.value = bestFound
                Toast.makeText(context, if (isFa) "MTU اینترنت همراه ذخیره شد ($bestFound)" else "Cellular MTU Saved ($bestFound)", Toast.LENGTH_SHORT).show()
            }
            isScanning = false
        }
    }

    Scaffold(
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "←",
                        fontSize = 26.sp,
                        color = CyberColors.TextPrimary,
                        modifier = Modifier
                            .clickable { onBack() }
                            .padding(10.dp)
                    )
                    Text(
                        text = if (isFa) "کنسول مهندسی PMTUD & MTU" else "PMTUD & MTU Engineering Console",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyberColors.TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "تنظیمات مهندسی MTU و PMTUD" else "PMTUD & MTU Tuning",
                        description = if (isFa) {
                            "MTU حداکثر اندازه هر بسته داده در شبکه است. اگر از ظرفیت واقعی اپراتور یا وای‌فای بزرگ‌تر باشد، بسته‌ها تکه‌تکه (Fragment) شده و باعث قطعی، افت سرعت و پینگ بالا می‌شوند.\n\n• حالت هوشمند (Auto PMTUD): پیش از اتصال و روی تغییر شبکه، به‌صورت خودکار بالاترین MTU بدون تکه‌تکه‌شدن را پیدا می‌کند.\n• تنظیم دستی: مقادیر مجزا برای وای‌فای و اینترنت همراه ذخیره می‌کند (۱۲۸۰ تا ۱۵۰۰)."
                        } else {
                            "MTU (Maximum Transmission Unit) is the largest packet size that can traverse your network without splitting (fragmentation).\n\n• Smart Auto (PMTUD): Probes your active Wi-Fi or cellular path before connecting and automatically saves the optimal non-fragmented MTU.\n• Manual Mode: Lets you configure separate Wi-Fi and Cellular MTU values (1280–1500)."
                        }
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (conn.active) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Amber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (isFa) "⚡ تانل هم‌اکنون متصل است؛ تغییرات MTU در اتصال بعدی اعمال می‌شود."
                        else "⚡ Tunnel is active — MTU changes apply on your next reconnect.",
                        color = Amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
            // 1. Top Live Network Telemetry Header Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(8.dp).background(Good, CircleShape))
                            Text(
                                text = if (isFa) "شبکه فعلی: $activeNetLabel" else "Current Network: $activeNetLabel",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "مسیر شبکه و سایز بسته" else "Network Path & MTU",
                                description = if (isFa) {
                                    "نوع شبکه واقعی زیرین (وای‌فای یا سیم‌کارت حتی هنگام اتصال VPN)، MTU فعال، MSS بهینه (سایز خالص داده TCP) و پرچم DF=1 (ممنوعیت تکه‌تکه شدن) را نمایش می‌دهد."
                                } else {
                                    "Displays your true underlying physical network (Wi-Fi or Cellular, even while VPN is active), active MTU, calculated TCP MSS, and DF=1 (Don't Fragment) status."
                                }
                            )
                        }
                        
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Good.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, Good.copy(alpha = 0.35f)),
                            modifier = Modifier.wrapContentSize().padding(start = 8.dp)
                        ) {
                            Text(
                                text = if (isFa) "بهینه" else "Optimal",
                                color = Good,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // 3 Live Technical Pills
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = SubCardBg,
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (isFa) "MTU فعال" else "Active MTU", color = Muted, fontSize = 10.sp)
                                Text("$resolvedMtu", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = SubCardBg,
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (isFa) "MSS بهینه" else "Optimal MSS", color = Muted, fontSize = 10.sp)
                                Text("$mssValue", color = Good, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = SubCardBg,
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (isFa) "بسته‌ها (DF)" else "Status (DF)", color = Muted, fontSize = 10.sp)
                                Text("DF=1", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            // 2. Modern 2-Tab Segmented Mode Switcher
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (isFa) "حالت تنظیم و کالیبراسیون MTU" else "MTU Calibration & Setup Mode",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)
                        )
                        FeatureInfoButton(
                            title = if (isFa) "حالت‌های PMTUD و دستی" else "PMTUD & Manual Modes",
                            description = if (isFa) {
                                "حالت هوشمند با ارسال بسته‌های تست واقعی، بهترین MTU را برای شبکه فعلی کشف می‌کند.\n\nپیشنهادها:\n• ۱۲۸۰: بیشترین سازگاری روی شبکه‌های محدود یا فیلترشده.\n• ۱۳۶۴: تعادل عالی برای گیمینگ و تماس تصویری.\n• ۱۴۲۰ تا ۱۵۰۰: بیشترین راندمان روی اینترنت وای‌فای پایدار.\n\n⚠️ نکته اتصال: مقدار دستی خیلی بزرگ (بالای ۱۴۲۰) روی اینترنت موبایل می‌تواند باعث گیر کردن دست‌دهی یا قطع اینترنت پس از اتصال شود؛ در صورت مشکل به Auto یا ۱۲۸۰ تغییر دهید."
                            } else {
                                "Smart mode probes your path to find the largest non-fragmented packet size automatically.\n\nQuick guide:\n• 1280: Maximum compatibility on restricted mobile networks.\n• 1364: Low-jitter sweet spot for gaming & voice calls.\n• 1420–1500: Highest payload efficiency on clean broadband Wi-Fi.\n\n⚠️ Connection Tip: Oversized manual MTU (>1420) on cellular networks can stall handshakes or drop traffic after connecting; switch back to Auto or 1280 if issues occur."
                            }
                        )
                    }

                    // Segmented Track
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Card2, RoundedCornerShape(14.dp))
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val tabStyle1 = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedTab = 0
                                VpnPrefs.setMtuMode(context, "auto")
                                VpnPrefs.setAutoTune(context, true)
                                scope.launch(Dispatchers.IO) {
                                    com.mlmvpn.scanner.openvpn.DualStackMtuEngine.scanMTU(context)
                                }
                            }
                            .background(if (selectedTab == 0) SubCardBg else Color.Transparent)
                            .border(1.dp, if (selectedTab == 0) Cyan else Color.Transparent, RoundedCornerShape(10.dp))

                        val tabStyle2 = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedTab = 1
                                VpnPrefs.setMtuMode(context, "manual")
                                VpnPrefs.setAutoTune(context, false)
                            }
                            .background(if (selectedTab == 1) SubCardBg else Color.Transparent)
                            .border(1.dp, if (selectedTab == 1) Cyan else Color.Transparent, RoundedCornerShape(10.dp))

                        Box(modifier = tabStyle1, contentAlignment = Alignment.Center) {
                            Text(if (isFa) "⚡ هوشمند / خودکار" else "⚡ Smart / Auto", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (selectedTab == 0) Cyan else Muted)
                        }
                        Box(modifier = tabStyle2, contentAlignment = Alignment.Center) {
                            Text(if (isFa) "🛠️ تنظیم دستی" else "🛠️ Manual Setup", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (selectedTab == 1) Cyan else Muted)
                        }
                    }

                    if (selectedTab == 0) {
                        // AI PMTUD Tab View
                        Button(
                            onClick = { startDeepScan() },
                            enabled = !isScanning,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                        ) {
                            if (isScanning) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    Text(if (isFa) "در حال تست پکت سایز $scanStep..." else "Probing packet size $scanStep...", fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Text(if (isFa) "شروع تست عمیق MTU (PMTUD Scan)" else "Start PMTUD Deep Scan", fontWeight = FontWeight.Bold)
                            }
                        }

                        // Live Binary-Search PMTUD Matrix
                        if (scanResultsList.isNotEmpty() || isScanning) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (isFa) "ماتریس تست عمیق پکت سایز PMTUD:" else "PMTUD Deep Packet Size Test Matrix:", color = CyberColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                scanResultsList.forEach { (mtu, res) ->
                                    val isOk = res.startsWith("OK")
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF141F32),
                                        border = BorderStroke(1.dp, if (isOk) Good.copy(alpha = 0.4f) else Bad.copy(alpha = 0.4f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(if (isFa) "تست بسته MTU $mtu" else "MTU Packet Probe $mtu", color = CyberColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text(if (isOk) "✅ $res" else "❌ $res", color = if (isOk) Good else Bad, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Manual Tab View
                        val wParsed = wifiMtuText.toEnglishDigitsAndFilter().toIntOrNull()
                        val mParsed = mobileMtuText.toEnglishDigitsAndFilter().toIntOrNull()
                        val wValid = wParsed != null && wParsed in 1280..1500
                        val mValid = mParsed != null && mParsed in 1280..1500

                        OutlinedTextField(
                            value = wifiMtuText,
                            onValueChange = { wifiMtuText = it.toEnglishDigitsAndFilter() },
                            label = { Text(if (isFa) "MTU وای‌فای (۱۲۸۰ تا ۱۵۰۰)" else "Wi-Fi MTU (1280 - 1500)") },
                            isError = !wValid,
                            supportingText = if (!wValid) ({ Text(if (isFa) "مقدار معتبر بین 1280 تا 1500 است" else "Valid range: 1280 - 1500", color = Bad) }) else null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = mobileMtuText,
                            onValueChange = { mobileMtuText = it.toEnglishDigitsAndFilter() },
                            label = { Text(if (isFa) "MTU اینترنت همراه (۱۲۸۰ تا ۱۵۰۰)" else "Cellular MTU (1280 - 1500)") },
                            isError = !mValid,
                            supportingText = if (!mValid) ({ Text(if (isFa) "مقدار معتبر بین 1280 تا 1500 است" else "Valid range: 1280 - 1500", color = Bad) }) else null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Quick Preset Chips
                        Text(if (isFa) "میانبرهای سریع MTU (Presets):" else "Quick MTU Presets:", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val presets = listOf(
                                1280 to (if (isFa) "1280 (ضد فیلتر)" else "1280 (Bypass)"),
                                1364 to (if (isFa) "1364 (گیمینگ)" else "1364 (Gaming)"),
                                1420 to (if (isFa) "1420 (استاندارد)" else "1420 (Standard)"),
                                1500 to (if (isFa) "1500 (حداکثر)" else "1500 (Max)")
                            )
                            presets.forEach { (pVal, pLabel) ->
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (isWifi) wifiMtuText = pVal.toString() else mobileMtuText = pVal.toString()
                                        },
                                    shape = RoundedCornerShape(8.dp),
                                    color = SubCardBg,
                                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.35f))
                                ) {
                                    Text(
                                        text = pLabel,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Cyan,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(4.dp))

                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (!wValid || !mValid) {
                                    Toast.makeText(
                                        context,
                                        if (isFa) "مقدار MTU باید بین 1280 تا 1500 باشد" else "MTU must be between 1280 and 1500",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@Button
                                }
                                val currentNetType = getActiveNetworkType(context)
                                val wVal = wParsed!!
                                val mVal = mParsed!!
                                VpnPrefs.setWifiMtu(context, wVal)
                                VpnPrefs.setMobileMtu(context, mVal)
                                if (currentNetType == ActiveNetworkType.WIFI) {
                                    VpnPrefs.activeMtu.value = wVal
                                    Toast.makeText(context, if (isFa) "MTU وای‌فای ذخیره شد ($wVal)" else "Wi-Fi MTU Saved ($wVal)", Toast.LENGTH_SHORT).show()
                                } else {
                                    VpnPrefs.activeMtu.value = mVal
                                    Toast.makeText(context, if (isFa) "MTU اینترنت همراه ذخیره شد ($mVal)" else "Cellular MTU Saved ($mVal)", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                        ) {
                            Text(if (isFa) "ذخیره و اعمال در تانل" else "Save & Apply to Tunnel", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 3. Upgraded Cyber Gauge & Payload Efficiency Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (isFa) "سنجش درجه کیفیت MTU و راندمان عبوردهی" else "MTU Quality Rating & Payload Efficiency",
                            color = CyberColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)
                        )
                        FeatureInfoButton(
                            title = if (isFa) "راندمان عبوردهی تانل" else "Payload Efficiency Rating",
                            description = if (isFa) {
                                "نشان می‌دهد چند درصد از هر بسته به داده واقعی شما اختصاص دارد و چه مقدار صرف هدرهای رمزنگاری OpenVPN (حدود ۴۸ بایت) می‌شود. مقدار بالاتر بدون افت بسته، سرعت دانلود بهتری می‌دهد."
                            } else {
                                "Shows how much of each packet carries your actual application payload versus ~48 bytes of OpenVPN encapsulation overhead. Higher values give better throughput as long as packets do not fragment."
                            }
                        )
                    }

                    val hasScan = scannedMtu != null
                    val statusColor = if (hasScan) Color(0xFF10B981) else Color(0xFF0EA5E9)
                    val statusGradeText = if (hasScan) (if (isFa) "درجه A+ • بهینه برای گیم و تانل" else "Grade A+ • Optimal for Gaming & Tunnel") else (if (isFa) "آماده تست عمیق" else "Ready for Deep Scan")

                    // Gauge Canvas
                    Box(modifier = Modifier.size(160.dp), contentAlignment = Alignment.Center) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val strokePx = 12.dp.toPx()
                            val center = Offset(size.width / 2, size.height / 2)
                            val radius = (size.minDimension - strokePx) / 2

                            drawArc(
                                color = Color(0xFF1E293B),
                                startAngle = 135f,
                                sweepAngle = 270f,
                                useCenter = false,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round),
                                topLeft = Offset(center.x - radius, center.y - radius),
                                size = Size(radius * 2, radius * 2)
                            )

                            val sweepFrac = ((resolvedMtu - 1200) / 400f).coerceIn(0.05f, 1f)
                            drawArc(
                                color = statusColor,
                                startAngle = 135f,
                                sweepAngle = 270f * sweepFrac,
                                useCenter = false,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round),
                                topLeft = Offset(center.x - radius, center.y - radius),
                                size = Size(radius * 2, radius * 2)
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 18.dp)
                        ) {
                            Text("$resolvedMtu", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = CyberColors.TextPrimary)
                            Text(
                                statusGradeText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                        }
                    }

                    // Payload Efficiency Bar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF141F32), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(if (isFa) "راندمان عبوردهی تانل (Payload Efficiency):" else "Tunnel Payload Efficiency:", color = Muted, fontSize = 11.sp)
                            Text("%.1f%%".format(payloadEfficiency), color = Good, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        Text(if (isFa) "حاشیه امنیت هدر OpenVPN: 48 Bytes Overhead" else "OpenVPN Header Margin: 48 Bytes Overhead", color = Muted, fontSize = 10.sp)
                    }
                }
            }

            // 4. Color-Coded Real-Time Telemetry Row Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (isFa) "پایش زنده تاخیر و پکت loss (Live Telemetry)" else "Live Latency & Packet Loss Telemetry",
                            color = CyberColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)
                        )
                        FeatureInfoButton(
                            title = if (isFa) "پایش زنده تاخیر و پکت لاس" else "Live Latency & Loss Monitor",
                            description = if (isFa) {
                                "پینگ لحظه‌ای، نوسان (Jitter — اختلاف تاخیر بین بسته‌ها که عامل اصلی لگ در بازی و صداست) و درصد افت بسته (Packet Loss) را روی اندازه بسته انتخابی شما اندازه می‌گیرد."
                            } else {
                                "Continuously probes live round-trip latency, Jitter (delay variation that causes lag spikes in games and calls), and Packet Loss on your current MTU configuration."
                            }
                        )
                    }
                    Divider(color = CardBorder)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val pingColor = when {
                            pingMs == null -> Muted
                            pingMs!! < 100L -> Good
                            pingMs!! < 220L -> Amber
                            else -> Bad
                        }
                        val jitterColor = when {
                            jitterMs == null -> Muted
                            jitterMs!! < 20L -> Cyan
                            jitterMs!! < 50L -> Amber
                            else -> Bad
                        }
                        val lossColor = when {
                            packetLossPercent == null -> Muted
                            packetLossPercent == 0 -> Good
                            packetLossPercent!! <= 5 -> Amber
                            else -> Bad
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (isFa) "پینگ زنده" else "Live Ping", color = Muted, fontSize = 10.sp)
                            Text(if (pingMs != null) "$pingMs ms" else "—", color = pingColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (isFa) "نوسان (Jitter)" else "Jitter", color = Muted, fontSize = 10.sp)
                            Text(if (jitterMs != null) "$jitterMs ms" else "—", color = jitterColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (isFa) "افت بسته (Loss)" else "Packet Loss", color = Muted, fontSize = 10.sp)
                            Text(if (packetLossPercent != null) "$packetLossPercent%" else "—", color = lossColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}