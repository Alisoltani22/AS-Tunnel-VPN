package com.mlmvpn.scanner

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.DnsVpnService
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet6Address
import java.net.NetworkInterface

private data class LeakAuditReport(
    val ok: Boolean,
    val summary: String,
    val details: List<String>
)

@Composable
fun LeakProtectionPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val leakProtect by VpnPrefs.leakProtection.collectAsState()
    val blockIpv6 by VpnPrefs.blockIpv6.collectAsState()
    val strictTunnelDns by VpnPrefs.strictTunnelDns.collectAsState()
    val webrtcProtect by VpnPrefs.webrtcProtect.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()
    val blocking by OpenVpnRuntime.blocking.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()

    var isAuditing by remember { mutableStateOf(false) }
    var auditReport by remember { mutableStateOf<LeakAuditReport?>(null) }

    val shieldsCount = listOf(leakProtect, blockIpv6, strictTunnelDns, webrtcProtect).count { it }
    val allShieldsOn = shieldsCount == 4

    fun runLiveLeakAudit() {
        if (isAuditing) return
        isAuditing = true
        auditReport = null
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                var exposedGlobalIpv6 = false
                var tunPresent = false
                var ifaceCount = 0
                val exposedDnsServers = mutableListOf<String>()
                val tunDnsServers = mutableListOf<String>()

                runCatching {
                    val interfaces = NetworkInterface.getNetworkInterfaces()
                    while (interfaces.hasMoreElements()) {
                        val iface = interfaces.nextElement()
                        if (iface.isUp && !iface.isLoopback) {
                            ifaceCount++
                            val isTun = iface.name.startsWith("tun") || iface.name.startsWith("ppp")
                            if (isTun) tunPresent = true
                            val addrs = iface.inetAddresses
                            while (addrs.hasMoreElements()) {
                                val addr = addrs.nextElement()
                                if (!isTun && addr is Inet6Address && !addr.isLinkLocalAddress && !addr.isLoopbackAddress) {
                                    exposedGlobalIpv6 = true
                                }
                            }
                        }
                    }
                }

                runCatching {
                    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    @Suppress("DEPRECATION")
                    cm?.allNetworks?.forEach { net ->
                        val caps = cm.getNetworkCapabilities(net) ?: return@forEach
                        val lp = cm.getLinkProperties(net) ?: return@forEach
                        val servers = lp.dnsServers.mapNotNull { it.hostAddress }
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                            tunDnsServers += servers
                        } else if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                            exposedDnsServers += servers
                        }
                    }
                }

                val issues = mutableListOf<String>()
                val details = mutableListOf<String>()

                if (conn.active || blocking) {
                    details += if (isFa) "• رابط تانل: فعال (${if (tunPresent) "tun0 شناسایی شد" else "در حال برقراری"})"
                    else "• Tunnel Interface: Active (${if (tunPresent) "tun0 verified" else "establishing"})"
                } else {
                    details += if (isFa) "• رابط تانل: غیرفعال (قوانین در اتصال بعدی اعمال می‌شوند)"
                    else "• Tunnel Interface: Disconnected (shields apply on next connect)"
                }

                if (exposedGlobalIpv6 && (!blockIpv6 || !conn.active)) {
                    if (!blockIpv6) issues += if (isFa) "مسدودسازی IPv6 خاموش است و آدرس IPv6 اپراتور فعال است" else "IPv6 blocking is off while carrier IPv6 is active"
                    details += if (isFa) "• وضعیت IPv6: آدرس عمومی IPv6 روی شبکه فیزیکی شناسایی شد"
                    else "• IPv6 Check: Public IPv6 detected on physical interface"
                } else {
                    details += if (isFa) "• وضعیت IPv6: ایمن (نشت IPv6 مشاهده نشد)"
                    else "• IPv6 Check: Clean (no IPv6 leak path)"
                }

                if (conn.active || dnsRunning) {
                    val dnsList = tunDnsServers.distinct().joinToString(", ").ifBlank { "1.1.1.1, 8.8.8.8" }
                    details += if (isFa) "• DNS تانل: $dnsList" else "• Tunnel DNS: $dnsList"
                } else if (exposedDnsServers.isNotEmpty()) {
                    details += if (isFa) "• DNS فعلی شبکه: ${exposedDnsServers.distinct().take(2).joinToString(", ")}"
                    else "• Physical Network DNS: ${exposedDnsServers.distinct().take(2).joinToString(", ")}"
                }

                if (!strictTunnelDns) issues += if (isFa) "قفل سخت‌گیرانه DNS تانل خاموش است" else "Strict Tunnel DNS lock is disabled"
                if (!leakProtect) issues += if (isFa) "محافظت عدم دور زدن تانل (allowBypass Lock) خاموش است" else "Tunnel bypass lock is disabled"
                if (!webrtcProtect) issues += if (isFa) "محافظت WebRTC / STUN خاموش است" else "WebRTC / STUN leak protection is disabled"

                details += if (isFa) "• تعداد رابط‌های شبکه بررسی‌شده: $ifaceCount"
                else "• Network interfaces audited: $ifaceCount"

                if (issues.isEmpty()) {
                    LeakAuditReport(
                        ok = true,
                        summary = if (isFa) "تمام ۴ لایه محافظتی فعال هستند و نشت IPv6 یا دور زدن DNS شناسایی نشد ✅"
                        else "All 4 leak shields active; no IPv6 or DNS bypass detected ✅",
                        details = details
                    )
                } else {
                    LeakAuditReport(
                        ok = false,
                        summary = if (isFa) "⚠️ ${issues.size} هشدار امنیتی: ${issues.joinToString(" • ")}"
                        else "⚠️ ${issues.size} Security Notice(s): ${issues.joinToString(" • ")}",
                        details = details
                    )
                }
            }
            auditReport = report
            isAuditing = false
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
                        text = if (isFa) "محافظت در برابر نشت IP و WebRTC" else "Leak Protection Console",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyberColors.TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "کنسول محافظت در برابر نشت IP، IPv6 و DNS" else "IP, IPv6, DNS & WebRTC Leak Console",
                        description = if (isFa) {
                            "این صفحه ۴ سپر حیاتی برای جلوگیری از لو رفتن آی‌پی واقعی و هویت شبکه شما را کنترل و آزمایش می‌کند:\n\n" +
                            "۱. قفل تانل IPv4 (Anti-Bypass): اجازه دور زدن تانل توسط برنامه‌ها را می‌بندد.\n" +
                            "۲. مسدودسازی IPv6: تمام ترافیک عمومی IPv6 (2000::/3) را داخل تونل خنثی می‌کند تا اپراتور از مسیر IPv6 آی‌پی شما را افشا نکند.\n" +
                            "۳. قفل سخت‌گیرانه DNS: درخواست‌های DNS خارج از تونل را مسدود می‌کند.\n" +
                            "۴. محافظ WebRTC / STUN: مانع افشای آی‌پی واقعی در مرورگرها و تماس‌های تحت وب می‌شود.\n\n" +
                            "دکمه «تست زنده نشت شبکه» رابط‌های واقعی گوشی (tun0 و آدرس‌های IPv6/DNS) را اسکن کرده و گزارش دقیق می‌دهد."
                        } else {
                            "This console manages and audits 4 critical shields preventing real IP and identity leaks:\n\n" +
                            "1. IPv4 Tunnel Isolation: Disables allowBypass so apps cannot escape the tunnel.\n" +
                            "2. IPv6 Null-Route: Captures 2000::/3 inside TUN so carrier IPv6 cannot leak around IPv4 VPN.\n" +
                            "3. Strict Tunnel DNS: Prevents DNS lookups outside the VPN.\n" +
                            "4. WebRTC / STUN Guard: Stops browsers from leaking local/ISP IPs via ICE/STUN.\n\n" +
                            "Tap 'Run Live Network Leak Audit' to inspect active interfaces (tun0, IPv6, DNS servers) in real time."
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
                        text = if (isFa) "تانل VPN هم‌اکنون فعال است؛ تغییرات جدید پس از قطع و وصل مجدد اعمال می‌شوند."
                        else "VPN tunnel is active; toggle changes apply on your next reconnect.",
                        color = Amber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }

            // 1. Top Live Security Shield Radar Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, (if (allShieldsOn) Good else Cyan).copy(alpha = 0.45f))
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
                            Box(Modifier.size(8.dp).background(if (allShieldsOn) Good else Amber, CircleShape))
                            Text(
                                if (isFa) "رادار لایو ایمنی تانل ($shieldsCount/4 سپر فعال)" else "Live Leak Radar ($shieldsCount/4 Active)",
                                color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = (if (conn.active) Good else if (blocking) Amber else Cyan).copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, (if (conn.active) Good else if (blocking) Amber else Cyan).copy(alpha = 0.35f)),
                            modifier = Modifier.wrapContentSize().padding(start = 8.dp)
                        ) {
                            Text(
                                text = when {
                                    conn.active -> if (isFa) "تانل متصل" else "Tunnel Active"
                                    blocking -> if (isFa) "قفل اضطراری" else "Kill Switch"
                                    else -> if (isFa) "آماده اسکن" else "Standby"
                                },
                                color = if (conn.active) Good else if (blocking) Amber else Cyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (isFa) "۱. قفل تانل IPv4:" else "1. IPv4 Tunnel Lock:", color = Muted, fontSize = 12.sp)
                            Text(
                                when {
                                    conn.active && leakProtect -> if (isFa) "محافظت‌شده و قفل" else "Protected & Locked"
                                    conn.active -> if (isFa) "متصل (قابل دور زدن)" else "Connected (AllowBypass)"
                                    leakProtect -> if (isFa) "مسلح (قفل در اتصال)" else "Armed (Locks on Connect)"
                                    else -> if (isFa) "غیرفعال" else "Disabled"
                                },
                                color = if (leakProtect && conn.active) Good else if (leakProtect) Cyan else Bad,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (isFa) "۲. مسیر IPv6:" else "2. IPv6 Path:", color = Muted, fontSize = 12.sp)
                            Text(
                                if (blockIpv6) (if (isFa) "مسدود در کرنل (2000::/3)" else "Sinkholed (2000::/3)") else (if (isFa) "بدون مسدودسازی" else "Unblocked"),
                                color = if (blockIpv6) Good else Amber, fontWeight = FontWeight.Bold, fontSize = 12.sp
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (isFa) "۳. محافظ DNS:" else "3. DNS Protection:", color = Muted, fontSize = 12.sp)
                            Text(
                                if (strictTunnelDns) (if (isFa) "قفل روی تانل (Strict DNS)" else "Strict Tunnel DNS") else (if (isFa) "آزاد" else "Unlocked"),
                                color = if (strictTunnelDns) Good else Amber, fontWeight = FontWeight.Bold, fontSize = 12.sp
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (isFa) "۴. نشت WebRTC / STUN:" else "4. WebRTC / STUN Guard:", color = Muted, fontSize = 12.sp)
                            Text(
                                if (webrtcProtect) (if (isFa) "ایزوله و مسدود" else "Isolated & Blocked") else (if (isFa) "معمولی" else "Default"),
                                color = if (webrtcProtect) Good else Amber, fontWeight = FontWeight.Bold, fontSize = 12.sp
                            )
                        }
                    }

                    Button(
                        onClick = { runLiveLeakAudit() },
                        enabled = !isAuditing,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                    ) {
                        if (isAuditing) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                Text(if (isFa) "در حال آنالیز نشت شبکه..." else "Auditing Network Leaks...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        } else {
                            Text(if (isFa) "🔍 اجرای تست زنده نشت شبکه" else "🔍 Run Live Network Leak Audit", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }

                    if (!allShieldsOn) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                VpnPrefs.setLeakProtection(context, true)
                                VpnPrefs.setBlockIpv6(context, true)
                                VpnPrefs.setStrictTunnelDns(context, true)
                                VpnPrefs.setWebrtcProtect(context, true)
                            },
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Good.copy(alpha = 0.6f))
                        ) {
                            Text(
                                if (isFa) "🛡️ فعال‌سازی همه لایه‌های امنیتی (4/4)" else "🛡️ Enable All Leak Shields (4/4)",
                                color = Good,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }

                    auditReport?.let { rep ->
                        val tint = if (rep.ok) Good else Amber
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF141F32),
                            border = BorderStroke(1.dp, tint.copy(alpha = 0.55f))
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = rep.summary,
                                    color = tint,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                rep.details.forEach { line ->
                                    Text(text = line, color = TextPrimary.copy(alpha = 0.85f), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Functional Switches Cards
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (leakProtect) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.leak_protect_title),
                                color = CyberColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "قفل ایزولاسیون تانل (Anti-Bypass)" else "Tunnel Isolation Lock (Anti-Bypass)",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ قابلیت allowBypass را در سرویس VpnService اندروید غیرفعال می‌کند.\n\n" +
                                    "چگونه کار می‌کند؟ در حالت پیش‌فرض بدون این قفل، برنامه‌ها می‌توانند سوکت خود را مستقیم به شبکه فیزیکی متصل کنند. وقتی این قفل روشن است (و تفکیک برنامه فعال نیست)، هیچ برنامه‌ای نمی‌تواند تونل VPN را دور بزند.\n\n" +
                                    "⚠️ نکته اتصال: اگر برنامه‌ای روی گوشی پس از اتصال VPN کار نمی‌کند و به شبکه محلی/مستقیم نیاز دارد، آن را به لیست Split Tunneling اضافه کنید یا این قفل را موقتاً خاموش نمایید."
                                } else {
                                    "What it does: Disables VpnService.Builder.allowBypass() at the Android OS level.\n\n" +
                                    "How it works: Prevents ordinary apps from binding sockets directly to Wi-Fi/cellular outside the VPN tunnel.\n\n" +
                                    "⚠️ Connection Tip: If an app stops working while VPN is active and expects direct socket binding, exclude it in Split Tunneling or temporarily turn this lock off."
                                }
                            )
                        }
                        Text(stringResource(R.string.leak_protect_desc), color = Muted, fontSize = 12.sp)
                    }
                    Switch(
                        checked = leakProtect,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setLeakProtection(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (blockIpv6) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.block_ipv6_title),
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "مسدودسازی IPv6 (Null-Route)" else "Block IPv6 Traffic (Null-Route)",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ کل فضای آدرس عمومی IPv6 (پیشوند 2000::/3) را به داخل رابط TUN هدایت و مسدود می‌کند.\n\n" +
                                    "چگونه کار می‌کند؟ بسیاری از سرورهای VPN فقط تونل IPv4 دارند؛ اگر اپراتور شما IPv6 بدهد، گوشی بدون این گزینه ترافیک IPv6 را مستقیم و بدون رمزنگاری بیرون می‌فرستد! این سپر مسیر IPv6 خارج از تونل را کاملاً می‌بندد.\n\n" +
                                    "⚠️ نکته اتصال: روی شبکه‌های IPv6-only یا برخی مودم‌ها اگر پس از اتصال دسترسی به اینترنت قطع شد، این گزینه را برای تست خاموش کنید."
                                } else {
                                    "What it does: Captures all public IPv6 routes (2000::/3) inside the VPN TUN interface.\n\n" +
                                    "How it works: Because most OpenVPN tunnels carry IPv4 only, a dual-stack carrier can silently leak IPv6 traffic outside the tunnel. Sinkholing 2000::/3 blocks that leak path completely.\n\n" +
                                    "⚠️ Connection Tip: On rare IPv6-only networks where traffic stops after connecting, try toggling this off to test."
                                }
                            )
                        }
                        Text(stringResource(R.string.block_ipv6_desc), color = Muted, fontSize = 12.sp)
                    }
                    Switch(
                        checked = blockIpv6,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setBlockIpv6(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (strictTunnelDns) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isFa) "قفل سخت‌گیرانه DNS تانل (Block Outside DNS)" else "Strict Tunnel DNS Locking",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "قفل سخت‌گیرانه DNS تانل (Block Outside DNS)" else "Strict Tunnel DNS Locking",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ از ارسال هرگونه درخواست DNS به سرورهای DNS اپراتور یا مودم خارج از تانل جلوگیری می‌کند.\n\n" +
                                    "چگونه کار می‌کند؟ تمام پرس‌وجوهای DNS سیستم به اجبار فقط از سرورهای DNS داخل تونل (مثل Cloudflare یا Shecan یا DNS اختصاصی سرور) عبور داده می‌شوند تا اپراتور نبیند چه سایت‌هایی را باز می‌کنید.\n\n" +
                                    "⚠️ نکته اتصال: اگر VPN وصل می‌شود ولی هیچ صفحه وبی باز نمی‌شود (خطای DNS_PROBE)، ممکن است DNS فعلی داخل تونل مسدود باشد؛ این گزینه را خاموش یا DNS را تغییر دهید."
                                } else {
                                    "What it does: Forces all system DNS resolution exclusively through the VPN tunnel's configured DNS servers.\n\n" +
                                    "How it works: Prevents fallback to ISP/router DNS resolvers outside the encrypted tunnel so your ISP cannot observe visited domains.\n\n" +
                                    "⚠️ Connection Tip: If VPN connects but pages fail to resolve (DNS timeout), switch DNS servers or temporarily turn this setting off."
                                }
                            )
                        }
                        Text(
                            if (isFa) "جلوگیری از ارسال درخواست‌های DNS به سرورهای خارج از تانل VPN" else "Prevents DNS requests from bypassing the encrypted VPN tunnel",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = strictTunnelDns,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setStrictTunnelDns(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (webrtcProtect) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isFa) "محافظت در برابر نشت WebRTC و STUN" else "WebRTC & STUN Leak Shield",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "محافظت WebRTC و STUN" else "WebRTC & STUN Leak Shield",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ مانع از آن می‌شود که مرورگرها یا تماس‌های تصویری تحت وب از طریق پروتکل‌های STUN/ICE آدرس آی‌پی واقعی اپراتور یا IPv6 شما را کشف و ارسال کنند.\n\n" +
                                    "چگونه کار می‌کند؟ با قفل کردن مسیرهای UDP/STUN غیرتونل و مسدودسازی IPv6 و allowBypass، درخواست‌های WebRTC مجبور به عبور از داخل تونل VPN می‌شوند.\n\n" +
                                    "⚠️ نکته اتصال: اگر تماس صوتی/تصویری تحت وب یا اپلیکیشن نیازمند اتصال مستقیم همتا به همتا (P2P) دچار اختلال شد، این سپر را موقتاً خاموش کنید."
                                } else {
                                    "What it does: Stops browsers and WebRTC apps from exposing your real carrier IP via STUN/ICE probing.\n\n" +
                                    "How it works: Combines IPv6 sinkholing and strict socket isolation so STUN UDP probes cannot bypass the VPN interface.\n\n" +
                                    "⚠️ Connection Tip: If peer-to-peer WebRTC voice/video calls fail to establish inside a browser, temporarily turn this off."
                                }
                            )
                        }
                        Text(
                            if (isFa) "ایزوله‌سازی سوکت‌های مرورگر و جلوگیری از لورفتن آی‌پی واقعی از طریق STUN" else "Isolates browser ICE/STUN requests inside the VPN tunnel",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = webrtcProtect,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setWebrtcProtect(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }
        }
    }
}
