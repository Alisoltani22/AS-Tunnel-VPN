package com.mlmvpn.scanner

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
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs

@Composable
fun StealthSecurityPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val haptic = LocalHapticFeedback.current

    val stealthAntiDpi by VpnPrefs.stealthAntiDpi.collectAsState()
    val xorScramble by VpnPrefs.xorScramble.collectAsState()
    val keepAliveHeartbeat by VpnPrefs.keepAliveHeartbeat.collectAsState()
    val dohEnabled by VpnPrefs.dohEnabled.collectAsState()
    val requirePfs by VpnPrefs.requirePfs.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()

    val activeLayers = listOf(stealthAntiDpi, xorScramble, keepAliveHeartbeat, dohEnabled).count { it }
    val allStealthOn = activeLayers == 4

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
                        text = if (isFa) "حالت مبدل و امنیت پیشرفته" else "Stealth & Advanced Security",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyberColors.TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "مرکز حالت مبدل و ضد فیلترینگ (Stealth)" else "Stealth & Anti-DPI Console",
                        description = if (isFa) {
                            "این بخش ابزارهای مهندسی عبور از فیلترینگ هوشمند (DPI) و تثبیت اتصال روی اپراتورهای ایران است.\n\n" +
                            "• حالت مبدل (Anti-DPI): اندازه MSS را به (MTU - 60) محدود می‌کند تا بسته‌های اولیه TLS شکسته شده و سیستم بازرسی عمیق بسته (DPI) نتواند دست‌دهی VPN را شناسایی کند.\n" +
                            "• بافر ۳۸۴ کیلوبایتی: بافرهای ارسال/دریافت سوکت را ثابت نگه می‌دارد تا در زمان محدودیت سرعت یا اختلال بسته‌ها افت نکند.\n" +
                            "• ضربان Keep-Alive: پینگ‌های ۱۰ ثانیه‌ای ارسال می‌کند تا همراه اول، ایرانسل و رایتل تانل را در حالت بیکار قطع نکنند.\n" +
                            "• DoH: درخواست‌های DNS را در حالت DNS مستقل درون HTTPS رمزنگاری می‌کند.\n\n" +
                            "چه زمانی روشن کنیم؟ در شبکه‌هایی که اتصال ناگهانی قطع می‌شود یا سرعت افت شدید دارد، فعال‌سازی هر ۴ لایه توصیه می‌شود."
                        } else {
                            "This suite combines Deep Packet Inspection (DPI) evasion and mobile carrier stabilization layers.\n\n" +
                            "• Stealth Mode (Anti-DPI): Clamps MSS to (MTU - 60) so TLS handshake packets avoid fragmentation signatures.\n" +
                            "• 384 KB Socket Buffer: Locks RX/TX kernel buffers to prevent throughput collapse under ISP throttling.\n" +
                            "• Keep-Alive Heartbeat: Sends 10s keep-alive probes (30s timeout) so mobile carriers do not drop idle tunnels.\n" +
                            "• DNS over HTTPS (DoH): Encrypts standalone DNS queries over HTTPS.\n\n" +
                            "When to enable: Turn on the full 4-layer profile on restricted Wi-Fi or cellular networks where tunnels freeze or drop."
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
                        text = if (isFa) "تانل VPN متصل است؛ تغییرات Anti-DPI و بافر در اتصال بعدی اعمال می‌شوند."
                        else "VPN is active; Anti-DPI and socket buffer changes take effect on next reconnect.",
                        color = Amber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }

            // 1. Top Anti-DPI Status Console Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, (if (allStealthOn) Good else Cyan).copy(alpha = 0.45f))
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
                            Box(Modifier.size(8.dp).background(if (activeLayers > 0) Good else Amber, CircleShape))
                            Text(
                                if (isFa) "کنسول ضد DPI و پایداری ($activeLayers/4 فعال)" else "Anti-DPI & Stability Console ($activeLayers/4)",
                                color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = (if (stealthAntiDpi || xorScramble) Good else Cyan).copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, (if (stealthAntiDpi || xorScramble) Good else Cyan).copy(alpha = 0.35f)),
                            modifier = Modifier.wrapContentSize().padding(start = 8.dp)
                        ) {
                            Text(
                                text = if (stealthAntiDpi || xorScramble) (if (isFa) "حالت مبدل فعال" else "Stealth Active") else (if (isFa) "استاندارد" else "Standard"),
                                color = if (stealthAntiDpi || xorScramble) Good else Cyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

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
                                Text(if (isFa) "بافر سوکت" else "Socket Buffer", color = Muted, fontSize = 10.sp)
                                Text(if (xorScramble) "384 KB" else "Auto (0)", color = if (xorScramble) Good else Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = SubCardBg,
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (isFa) "برش MSS" else "MSS Clamping", color = Muted, fontSize = 10.sp)
                                Text(if (stealthAntiDpi) "MTU - 60" else "MTU - 40", color = if (stealthAntiDpi) Good else Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = SubCardBg,
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (isFa) "ضربان پینگ" else "Heartbeat", color = Muted, fontSize = 10.sp)
                                Text(
                                    if (keepAliveHeartbeat) "10s / 30s" else "15s / 60s",
                                    color = if (keepAliveHeartbeat) Good else Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp
                                )
                            }
                        }
                    }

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
                                Text("DNS over HTTPS", color = Muted, fontSize = 10.sp)
                                Text(if (dohEnabled) (if (isFa) "رمزنگاری‌شده" else "Encrypted") else (if (isFa) "خاموش" else "Off"), color = if (dohEnabled) Good else Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = SubCardBg,
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("TLS PFS (ECDHE)", color = Muted, fontSize = 10.sp)
                                Text(if (requirePfs) "TLS 1.2+ Strict" else (if (isFa) "خودکار" else "Auto"), color = if (requirePfs) Good else Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }

                    if (!allStealthOn) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                VpnPrefs.setStealthAntiDpi(context, true)
                                VpnPrefs.setXorScramble(context, true)
                                VpnPrefs.setKeepAliveHeartbeat(context, true)
                                VpnPrefs.setDohEnabled(context, true)
                            },
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                        ) {
                            Text(
                                if (isFa) "🥷 فعال‌سازی کامل پروفایل ضد فیلترینگ" else "🥷 Enable Full Anti-DPI Profile",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 2. Functional Switches
            // Stealth Mode (Anti-DPI) Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (stealthAntiDpi) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.stealth_anti_dpi_title),
                                color = CyberColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "حالت مبدل (Anti-DPI & mssfix)" else "Stealth Mode (Anti-DPI & mssfix)",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ مقدار MSS (حداکثر اندازه سگمنت TCP) را به MTU منهای ۶۰ بایت کاهش می‌دهد.\n\n" +
                                    "چگونه کار می‌کند؟ فیلترهای DPI معمولاً بسته‌های دست‌دهی اولیه OpenVPN/TLS را براساس طول و امضای پکت تشخیص می‌دهند. کاهش MSS باعث تکه‌تکه شدن هوشمند بسته‌ها پیش از خروج از گوشی می‌شود و عبور از فیلترینگ را آسان‌تر می‌کند.\n\n" +
                                    "⚠️ نکته اتصال: برخی سرورهای OpenVPN سفارشی با دستور mssfix سازگار نیستند یا اتصال با آن‌ها قفل می‌شود؛ اگر پس از روشن کردن این گزینه اتصال برقرار نشد، آن را خاموش کنید."
                                } else {
                                    "What it does: Clamps TCP Maximum Segment Size (mssfix) to MTU - 60 bytes.\n\n" +
                                    "How it works: DPI appliances fingerprint initial TLS/OpenVPN handshake packet sizes. Lowering MSS splits handshake records cleanly so DPI classifiers fail to match VPN signatures.\n\n" +
                                    "⚠️ Connection Tip: Some custom OpenVPN endpoints reject or stall with forced mssfix clamping; turn this off if connections fail immediately after enabling it."
                                }
                            )
                        }
                        Text(stringResource(R.string.stealth_anti_dpi_desc), color = Muted, fontSize = 12.sp)
                    }
                    Switch(
                        checked = stealthAntiDpi,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setStealthAntiDpi(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }

            // XOR Scramble / Buffer Tuning Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (xorScramble) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.xor_scramble_title),
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "تنظیم بافر پیشرفته سوکت (384 KB)" else "Stealth Buffer & Framing Tuning (384 KB)",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ اندازه بافر ارسال (sndbuf) و دریافت (rcvbuf) سوکت OpenVPN را روی ۳۸۴ کیلوبایت تثبیت می‌کند.\n\n" +
                                    "چگونه کار می‌کند؟ به جای مقادیر متغیر پیش‌فرض سیستم، از بافر ثابت و بزرگ استفاده می‌شود تا در زمان افت ناگهانی پهنای باند یا شکل‌دهی ترافیک (Throttling) توسط اپراتور، بسته‌ها دور ریخته نشوند.\n\n" +
                                    "⚠️ نکته اتصال: روی بعضی پروفایل‌ها یا نسخه‌های قدیمی سرور، تغییر اجباری بافر باعث خطا یا تاخیر دست‌دهی می‌شود؛ در صورت عدم اتصال خاموش کنید."
                                } else {
                                    "What it does: Sets fixed 384 KB OpenVPN socket send/receive buffers (sndbuf/rcvbuf).\n\n" +
                                    "How it works: Prevents the kernel from shrinking socket queues during micro-bursts or ISP traffic shaping, keeping throughput steady.\n\n" +
                                    "⚠️ Connection Tip: Overriding sndbuf/rcvbuf can cause handshake issues on certain custom profiles; turn off if connections fail."
                                }
                            )
                        }
                        Text(
                            if (isFa) "تنظیم بافرهای ورودی/خروجی شبکه روی ۳۸۴ کیلوبایت برای پایداری در فیلترینگ شدید" else "Sets socket RX/TX buffers to 384 KB for high performance",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = xorScramble,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setXorScramble(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }

            // Keep-Alive Heartbeat Anti-Idle Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (keepAliveHeartbeat) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isFa) "تثبیت‌کننده پینگ و ضد خواب شبکه (Keep-Alive)" else "Keep-Alive Ping Heartbeat",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "تثبیت‌کننده پینگ و ضد خواب شبکه (Keep-Alive)" else "Keep-Alive Ping Heartbeat",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ هر ۱۰ ثانیه یک پالس زنده نگه‌دارنده ارسال می‌کند و در صورت بی‌جواب ماندن تا ۳۰ ثانیه، تانل را فوراً بازسازی می‌کند.\n\n" +
                                    "چگونه کار می‌کند؟ اپراتورهای موبایل (همراه اول، ایرانسل، رایتل) جداول NAT اتصال‌های بی‌حرکت را پس از چند ثانیه می‌بندند. ضربان ۱۰ ثانیه‌ای جدول NAT را همیشه باز نگه می‌دارد.\n\n" +
                                    "⚠️ نکته اتصال: اگر شبکه پینگ بالایی دارد و سرور روی ۳۰ ثانیه مداوم ری‌استارت می‌شود، می‌توانید این گزینه را موقتاً خاموش کنید تا سرور از تنظیمات پیش‌فرض خودش استفاده کند."
                                } else {
                                    "What it does: Sends a keep-alive heartbeat every 10 seconds with a 30-second dead-peer timeout.\n\n" +
                                    "How it works: Mobile carrier NAT gateways aggressively reap idle UDP/TCP mappings. Frequent heartbeats keep NAT state alive and detect silent drops within 30s.\n\n" +
                                    "⚠️ Connection Tip: On very high-latency links where 30s timeouts trigger reconnect loops, try turning this off to use server defaults."
                                }
                            )
                        }
                        Text(
                            if (isFa) "ارسال ضربان‌های ۱۰ ثانیه‌ای جهت جلوگیری از بخواب رفتن تانل در همراه اول، ایرانسل و رایتل" else "Sends 10-second ping heartbeats to prevent carrier tunnel timeouts",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = keepAliveHeartbeat,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setKeepAliveHeartbeat(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }

            // DNS over HTTPS (DoH) Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (dohEnabled) Good.copy(alpha = 0.5f) else CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.doh_title),
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            FeatureInfoButton(
                                title = if (isFa) "ارتباط امن DNS over HTTPS (DoH)" else "DNS over HTTPS (DoH)",
                                description = if (isFa) {
                                    "چه کار می‌کند؟ درخواست‌های DNS شما را در حالت «DNS مستقل (بدون VPN)» درون ترافیک رمزنگاری‌شده HTTPS ارسال می‌کند.\n\n" +
                                    "چگونه کار می‌کند؟ به جای ارسال پرس‌وجوی متنی روی پورت ۵۳ (که اپراتور می‌تواند ببیند یا مسموم کند)، سرور داخلی برنامه درخواست‌ها را به پایانه DoH ارائه‌دهنده‌های پشتیبانی‌شده (مثل Cloudflare، Google، Quad9، AdGuard) می‌فرستد.\n\n" +
                                    "⚠️ نکته اتصال: اگر در حالت DNS مستقل هیچ سایتی باز نمی‌شود (احتمال فیلتر بودن سرور DoH روی شبکه فعلی)، این گزینه را خاموش کنید تا از DNS استاندارد استفاده شود."
                                } else {
                                    "What it does: Encrypts DNS lookups inside HTTPS in standalone DNS mode.\n\n" +
                                    "How it works: Instead of plain UDP port 53 queries (which ISPs can snoop or hijack), the local DNS proxy forwards queries over TLS/HTTPS to supported DoH endpoints (Cloudflare, Google, Quad9, AdGuard).\n\n" +
                                    "⚠️ Connection Tip: If standalone DNS stops resolving domains (for instance if the chosen DoH endpoint is blocked on your network), turn DoH off."
                                }
                            )
                        }
                        Text(stringResource(R.string.doh_desc), color = Muted, fontSize = 12.sp)
                    }
                    Switch(
                        checked = dohEnabled,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setDohEnabled(context, it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                    )
                }
            }
        }
    }
}
