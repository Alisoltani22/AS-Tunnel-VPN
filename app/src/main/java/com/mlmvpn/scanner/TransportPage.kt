package com.mlmvpn.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.CustomVpnStore
import com.mlmvpn.scanner.openvpn.OpenVpnPlaces
import com.mlmvpn.scanner.openvpn.OpenVpnRepository
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.SmartConnector

@Composable
fun TransportPage(
    onBack: () -> Unit,
    workspaceId: String? = null,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val haptic = LocalHapticFeedback.current
    val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
    val customApps by CustomVpnStore.apps.collectAsState()
    val customApp = remember(customApps, cleanWs) { cleanWs?.let { id -> customApps.firstOrNull { it.id == id } } }
    val globalTransportMode by VpnPrefs.transportMode.collectAsState()
    val transportMode = customApp?.transportMode ?: globalTransportMode
    val conn by OpenVpnRuntime.connection.collectAsState()
    val repo = remember { OpenVpnRepository.get(context) }
    val repoData by repo.data.collectAsState()
    val isTunnelActiveHere = conn.active && (conn.workspaceId?.takeIf { it.isNotBlank() } == cleanWs)

    val compatibleCount = remember(repoData, transportMode, cleanWs) {
        SmartConnector.openVpnCandidates(repoData, cleanWs).size
    }

    fun switchTransportMode(newMode: String) {
        val prevMode = transportMode
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (cleanWs != null) {
            CustomVpnStore.setTransportMode(context, cleanWs, newMode)
        } else {
            VpnPrefs.setTransportMode(context, newMode)
            if (newMode == "udp") VpnPrefs.setProtoUdp(context, true)
            else if (newMode == "tcp") VpnPrefs.setProtoUdp(context, false)
        }

        if (prevMode != newMode) {
            SmartConnector.resetFallbackAttemptCycle()
            SmartConnector.invalidatePingCache(context, cleanWs)
            val data = repo.data.value
            val compatible = SmartConnector.openVpnCandidates(data, cleanWs)
            val currentId = if (cleanWs != null) customApp?.selectedProfileId else data.selectedProfile
            val current = data.profiles.firstOrNull { it.id == currentId && it.workspaceId?.takeIf { w -> w.isNotBlank() } == cleanWs }
            if (compatible.isNotEmpty() && (current == null || compatible.none { it.id == current.id })) {
                val curName = current?.let { OpenVpnPlaces.of(it).name }
                val matched = curName?.let { name -> compatible.firstOrNull { OpenVpnPlaces.of(it).name.equals(name, ignoreCase = true) } }
                    ?: compatible.first()
                runCatching { repo.selectProfile(matched.id) }
            }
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
                        color = TextPrimary,
                        modifier = Modifier
                            .clickable { onBack() }
                            .padding(10.dp)
                    )
                    Text(
                        text = stringResource(R.string.proto_dialog_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Badge(
                            text = if (isFa) "$compatibleCount سرور" else "$compatibleCount nodes",
                            color = Cyan
                        )
                        FeatureInfoButton(
                            title = if (isFa) "پروتکل‌های انتقال شبکه (Auto / UDP / TCP)" else "Transport Protocols (Auto / UDP / TCP)",
                            description = if (isFa) {
                                "پروتکل انتقال تعیین می‌کند بسته‌های رمزنگاری‌شده VPN چگونه از شبکه عبور کنند:\n\n" +
                                "• خودکار (Auto): بهترین حالت همه‌کاره؛ برای سرورهای TunnelBear از رله ضد DPI روی پورت 7011 استفاده می‌کند و کش پینگ را با تمام پروتکل‌ها سازگار نگه می‌دارد.\n" +
                                "• UDP: سریع‌ترین حالت با کمترین پینگ و بدون تأخیر ارسال مجدد، مناسب بازی آنلاین و تماس، اما در برخی شبکه‌های محدود ممکن است فیلتر شود.\n" +
                                "• TCP: اتصال با تضمین تحویل بسته و عبور بهتر از فایروال‌ها و اینترنت ناپایدار.\n\n" +
                                "توجه: تغییر پروتکل، کش پینگ قبلی را منقضی می‌کند و لیست سرورهای سازگار را به‌روز می‌کند."
                            } else {
                                "Transport protocol controls how encrypted OpenVPN packets travel over the network:\n\n" +
                                "• Auto (Recommended): Uses Anti-DPI SplitRelay (TCP 7011) for TunnelBear and native transport for custom configs.\n" +
                                "• UDP: Lowest latency and highest throughput for gaming/calls, though strict firewalls may block UDP.\n" +
                                "• TCP: Reliable, ordered delivery that punches through restrictive firewalls and unstable links.\n\n" +
                                "Note: Switching protocols automatically refreshes compatible servers and invalidates stale ping cache."
                            }
                        )
                    }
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
            if (isTunnelActiveHere) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Amber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (isFa) "⚡ تانل هم‌اکنون متصل است؛ تغییر پروتکل در اتصال بعدی اعمال می‌شود."
                        else "⚡ Tunnel is active — protocol change takes effect on next reconnect.",
                        color = Amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            val autoSelected = transportMode == "auto"
            val udpSelected = transportMode == "udp"
            val tcpSelected = transportMode == "tcp"
            val activeTag = if (isFa) "فعال" else "Active"

            // Option 1: Auto
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { switchTransportMode("auto") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (autoSelected) Cyan else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        RadioButton(
                            selected = autoSelected,
                            onClick = { switchTransportMode("auto") },
                            colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                        )
                        Column(Modifier.padding(start = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.proto_mode_auto), color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (autoSelected) Badge(activeTag, Good)
                            }
                            Text(
                                text = if (isFa) "استفاده از رله ضد DPI روی پورت 7011 برای عبور از فیلترینگ و انتخاب خودکار بهترین مسیر"
                                else "Uses Anti-DPI SplitRelay on TCP 7011 for censorship bypass and auto-selects optimal transport",
                                color = Muted, fontSize = 12.sp
                            )
                        }
                    }
                    FeatureInfoButton(
                        title = if (isFa) "پروتکل خودکار (Smart Auto)" else "Smart Auto Protocol",
                        description = if (isFa) {
                            "چه کار می‌کند؟ به صورت هوشمند بهترین روش اتصال را برای هر سرور انتخاب می‌کند.\n\n" +
                            "چگونه کار می‌کند؟ برای سرورهای TunnelBear ترافیک را از موتور داخلی SplitRelay (پورت TCP 7011 با تکه‌تکه‌کردن دست‌دهی TLS ضد فیلترینگ) عبور می‌دهد و برای کانفیگ‌های سفارشی از پروتکل اصلی پروفایل استفاده می‌کند.\n\n" +
                            "⚠️ نکته اتصال: اگر به هر دلیلی با حالت Auto متصل نشدید، TCP را برای عبور از فایروال‌های سخت یا UDP را روی اینترنت آزاد امتحان کنید."
                        } else {
                            "What it does: Automatically picks the optimal transport per profile.\n\n" +
                            "How it works: Routes TunnelBear profiles through the built-in Anti-DPI SplitRelay (fragmented TLS over TCP 7011), while custom .ovpn profiles use their native transport.\n\n" +
                            "⚠️ Connection Tip: Best default choice; if Auto still fails on a specific network, try switching explicitly to TCP or UDP."
                        }
                    )
                }
            }

            // Option 2: UDP
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { switchTransportMode("udp") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (udpSelected) Cyan else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        RadioButton(
                            selected = udpSelected,
                            onClick = { switchTransportMode("udp") },
                            colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                        )
                        Column(Modifier.padding(start = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.proto_mode_udp), color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (udpSelected) Badge(activeTag, Good)
                            }
                            Text(stringResource(R.string.proto_udp_desc), color = Muted, fontSize = 12.sp)
                        }
                    }
                    FeatureInfoButton(
                        title = if (isFa) "پروتکل UDP (User Datagram)" else "UDP Protocol (Speed & Gaming)",
                        description = if (isFa) {
                            "چه کار می‌کند؟ بسته‌ها را بدون انتظار تاییدیه و سرریز TCP ارسال می‌کند و فقط سرورهای دارای پروفایل UDP را نشان می‌دهد.\n\n" +
                            "مزیت و محدودیت: کمترین پینگ و نوسان (Jitter) را برای بازی آنلاین، استریم و تماس دارد، اما روی اینترنت‌هایی که پورت‌های UDP مسدودند ممکن است وصل نشود.\n\n" +
                            "⚠️ نکته اتصال: یکی از رایج‌ترین دلایل وصل نشدن سرورها (با وجود پینگ خوب)، بسته بودن پورت‌های UDP توسط اپراتور یا مودم است! اگر با UDP وصل نمی‌شوید، حتماً به Auto یا TCP تغییر دهید."
                        } else {
                            "What it does: Sends packets without TCP head-of-line blocking and filters the server list to UDP-capable profiles.\n\n" +
                            "Pros & Cons: Fastest speeds and lowest jitter for gaming/calls, but may fail on networks blocking UDP.\n\n" +
                            "⚠️ Connection Tip: Blocked UDP is one of the most common reasons servers with good ping fail to connect! Switch to Auto or TCP if UDP fails."
                        }
                    )
                }
            }

            // Option 3: TCP
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { switchTransportMode("tcp") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (tcpSelected) Cyan else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        RadioButton(
                            selected = tcpSelected,
                            onClick = { switchTransportMode("tcp") },
                            colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                        )
                        Column(Modifier.padding(start = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.proto_mode_tcp), color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (tcpSelected) Badge(activeTag, Good)
                            }
                            Text(stringResource(R.string.proto_tcp_desc), color = Muted, fontSize = 12.sp)
                        }
                    }
                    FeatureInfoButton(
                        title = if (isFa) "پروتکل TCP (Transmission Control)" else "TCP Protocol (Maximum Stability)",
                        description = if (isFa) {
                            "چه کار می‌کند؟ ترافیک را روی بستر مطمئن TCP و رله ضد DPI عبور می‌دهد و فقط سرورهای سازگار با TCP را نمایش می‌دهد.\n\n" +
                            "چگونه کار می‌کند؟ هر بسته مفقودشده دوباره ارسال می‌شود و شبیه ترافیک عادی وب HTTPS به نظر می‌رسد؛ به همین دلیل در شبکه‌های سخت‌گیر، هتل‌ها و اختلال شدید پایداری بیشتری دارد.\n\n" +
                            "⚠️ نکته اتصال: اگر در حالت TCP سرعت افت کرد یا پروفایل منتخب شما فقط UDP داشت، به حالت Auto یا UDP برگردید."
                        } else {
                            "What it does: Uses reliable TCP transport with Anti-DPI relay and filters to TCP-compatible servers.\n\n" +
                            "How it works: Resembles normal HTTPS/TCP connections and retransmits dropped packets, making it resilient against packet loss and strict firewalls.\n\n" +
                            "⚠️ Connection Tip: Switch back to Auto if your preferred profile is UDP-only or if TCP overhead slows throughput."
                        }
                    )
                }
            }
            extraContent?.invoke(this)
        }
    }
}
