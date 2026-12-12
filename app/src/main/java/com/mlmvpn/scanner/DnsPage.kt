package com.mlmvpn.scanner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.mlmvpn.scanner.openvpn.*

private enum class DnsCat { ALL, SPEED, GAMING, SECURE, FAMILY, IRAN, CUSTOM }

private data class DnsProfile(val name: String, val ips: List<String>, val cats: Set<DnsCat>, val custom: Boolean, val note: String)

private fun catLabel(c: DnsCat, ctx: android.content.Context) = when (c) {
    DnsCat.ALL -> ctx.getString(R.string.dns_cat_all)
    DnsCat.SPEED -> ctx.getString(R.string.dns_cat_speed)
    DnsCat.GAMING -> ctx.getString(R.string.dns_cat_gaming)
    DnsCat.SECURE -> ctx.getString(R.string.dns_cat_secure)
    DnsCat.FAMILY -> ctx.getString(R.string.dns_cat_family)
    DnsCat.IRAN -> ctx.getString(R.string.dns_cat_iran)
    DnsCat.CUSTOM -> ctx.getString(R.string.dns_cat_custom)
}

private fun builtInMeta(name: String, ctx: android.content.Context): Pair<Set<DnsCat>, String> = when (name) {
    "Cloudflare" -> setOf(DnsCat.SPEED, DnsCat.GAMING) to ctx.getString(R.string.dns_cf_desc)
    "Google" -> setOf(DnsCat.SPEED, DnsCat.GAMING) to ctx.getString(R.string.dns_google_desc)
    "Quad9" -> setOf(DnsCat.SECURE) to ctx.getString(R.string.dns_quad9_desc)
    "OpenDNS" -> setOf(DnsCat.SECURE, DnsCat.FAMILY) to ctx.getString(R.string.dns_opendns_desc)
    "AdGuard" -> setOf(DnsCat.SECURE) to ctx.getString(R.string.dns_adguard_desc)
    "CleanBrowsing" -> setOf(DnsCat.FAMILY) to ctx.getString(R.string.dns_clean_desc)
    "Shecan" -> setOf(DnsCat.IRAN, DnsCat.GAMING) to ctx.getString(R.string.dns_shecan_desc)
    "Electro" -> setOf(DnsCat.IRAN, DnsCat.GAMING) to ctx.getString(R.string.dns_electro_desc)
    else -> setOf(DnsCat.SPEED) to ""
}

private val avatarColors = listOf(Color(0xFFE8A33D), Color(0xFF6FCF97), Color(0xFF56CCF2), Color(0xFFBB6BD9), Color(0xFFF2994A), Color(0xFFEB5757))

/**
 * DNS Changer page (opened from the sidebar only). Big connect button, the active profile,
 * category chips and one card per DNS profile with its ping, like DNS Changer Pro.
 */
@Composable
fun DnsPage(
    dnsResults: List<DnsResult>,
    dnsTesting: Boolean,
    vpnActive: Boolean,
    inTunnel: DnsPair?,
    dnsOnlyOn: Boolean,
    dnsOnlyServers: List<String>,
    busy: Boolean,
    onTest: () -> Unit,
    onToggleOnly: () -> Unit,
    onApply: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by DnsStore.config.collectAsState()
    val custom by DnsStore.custom.collectAsState()
    val hiddenBuiltIns by DnsStore.hiddenBuiltIns.collectAsState()
    val smart by DnsStore.smart.collectAsState()

    var cat by remember { mutableStateOf(DnsCat.ALL) }
    var showAdd by remember { mutableStateOf(false) }
    var addName by remember { mutableStateOf("") }
    var addPrimary by remember { mutableStateOf("") }
    var addSecondary by remember { mutableStateOf("") }

    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedIps by remember { mutableStateOf(setOf<String>()) }

    val customPrimarySet = remember(custom) { custom.mapNotNull { it.ips.firstOrNull() }.toSet() }
    val profiles = remember(custom, hiddenBuiltIns) {
        val builtIns = DnsBench.candidates
            .filter { (_, ips) ->
                val p = ips.firstOrNull() ?: ""
                p !in hiddenBuiltIns && p !in customPrimarySet
            }
            .map { (n, ips) -> builtInMeta(n, context).let { (c, note) -> DnsProfile(n, ips, c, false, note) } }
        val customList = custom.map {
            DnsProfile(it.name, it.ips, setOf(DnsCat.CUSTOM), true, context.getString(R.string.dns_custom_added))
        }
        builtIns + customList
    }
    val pingOf: (List<String>) -> Long? = { ips -> dnsResults.filter { it.ip in ips }.mapNotNull { it.ms }.minOrNull() }
    val tested = dnsResults.isNotEmpty()
    val shown = profiles.filter { cat == DnsCat.ALL || cat in it.cats }
        .sortedWith(compareBy({ tested && pingOf(it.ips) == null }, { pingOf(it.ips) ?: Long.MAX_VALUE }))

    val current: DnsPair? = when (config.mode) {
        DnsMode.OFF -> null
        DnsMode.MANUAL -> DnsPair(config.primary, config.secondary.ifBlank { null })
        DnsMode.SMART -> smart
    }
    val currentName = when (config.mode) {
        DnsMode.OFF -> stringResource(R.string.dns_mode_off)
        DnsMode.SMART -> stringResource(R.string.dns_mode_smart) + (current?.let { c -> profiles.firstOrNull { c.primary in it.ips }?.let { " · ${it.name}" } } ?: "")
        DnsMode.MANUAL -> profiles.firstOrNull { it.ips.firstOrNull() == config.primary }?.name ?: stringResource(R.string.dns_mode_manual)
    }
    val live = dnsOnlyOn || (vpnActive && inTunnel != null)

    var liveActivePing by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        while (true) {
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                DnsBench.query(current.primary, "google.com")
            }
            liveActivePing = res
            kotlinx.coroutines.delay(6000)
        }
    }

    fun select(ips: List<String>) {
        DnsStore.save(context, config.copy(mode = DnsMode.MANUAL, primary = ips[0], secondary = ips.getOrNull(1) ?: ""))
        onApply()
    }
    fun selectSmart() { DnsStore.save(context, config.copy(mode = DnsMode.SMART)); onApply() }
    fun turnOffDns() { DnsStore.save(context, config.copy(mode = DnsMode.OFF)); onApply() }

    fun deleteDnsItems(ips: Set<String>) {
        val wasActiveDeleted = config.mode == DnsMode.MANUAL && config.primary in ips
        ips.forEach { ip ->
            if (ip in customPrimarySet) DnsStore.removeCustom(context, ip)
            else DnsStore.hideBuiltIn(context, ip)
        }
        if (wasActiveDeleted) {
            DnsStore.save(context, config.copy(mode = DnsMode.SMART))
            onApply()
        }
    }

    BackHandler(enabled = multiSelectMode) {
        multiSelectMode = false
        selectedIps = emptySet()
    }

    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"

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
                            .clickable { onClose() }
                            .padding(10.dp)
                    )
                    Text(
                        text = "🛡 ${stringResource(R.string.dns_changer_title)}",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "تغییر دهنده DNS هوشمند" else "Smart DNS Changer",
                        description = if (isFa) {
                            "سرور DNS نام دامنه‌ها (مثل google.com) را به آدرس IP تبدیل می‌کند. انتخاب یک DNS سریع و سالم باعث باز شدن سریع‌تر سایت‌ها، کاهش پینگ بازی‌ها و عبور از برخی تحریم‌ها می‌شود.\n\n• حالت مستقل (بدون VPN): یک تونل محلی سبک روی گوشی ایجاد می‌کند تا فقط ترافیک DNS تغییر یابد بدون تغییر IP یا کاهش سرعت.\n• حالت روی تونل VPN: هنگام اتصال VPN، درخواست‌های DNS مستقیماً از داخل تونل با DNS انتخاب‌شده ارسال می‌شوند.\n• حذف و بازگردانی: با دکمه سطل زباله یا لمس طولانی می‌توانید هر DNS (حتی پیش‌فرض‌ها) را حذف و در صورت نیاز با دکمه «بازگردانی DNSهای پیش‌فرض» برگردانید."
                        } else {
                            "DNS translates website domain names into IP addresses. Using a fast, unfiltered DNS improves browsing responsiveness, reduces game matchmaking latency, and bypasses DNS-level blocks.\n\n• Standalone DNS Mode: Runs a lightweight local DNS-only VPN when your main VPN is off—no IP change or bandwidth slowdown.\n• Over VPN Tunnel: Applies your selected DNS directly inside the encrypted OpenVPN tunnel.\n• Full List Management: Delete any preset (built-in or custom) via its trash button or long-press multi-select, and restore hidden defaults anytime."
                        }
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {

        // ---------- Active DNS Status Card ----------
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = CardBg,
            border = BorderStroke(1.dp, if (live) Good.copy(alpha = 0.5f) else Cyan.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("🛡️", fontSize = 22.sp)
                        Text(
                            if (isFa) "وضعیت DNS فعال" else "Active DNS Status",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FeatureInfoButton(
                            title = if (isFa) "وضعیت DNS فعال" else "Active DNS Status",
                            description = if (isFa) {
                                "نشان می‌دهد هم‌اکنون کدام سرور DNS فعال است و پینگ زنده آن به سمت اینترنت چقدر است.\n\nاگر DNS دستی فعالی را حذف کنید، برنامه خودکار به حالت هوشمند (Smart) برمی‌گردد تا ارتباط شما قطع نشود."
                            } else {
                                "Shows the currently active DNS resolver and its live query latency.\n\nIf you delete an active manual DNS profile, the app automatically falls back to Smart DNS so resolution never breaks."
                            }
                        )
                    }
                    if (live) Badge(if (isFa) (if (vpnActive) "روی تانل VPN" else "DNS مستقل") else (if (vpnActive) "In Tunnel" else "DNS Active"), Good)
                    else if (busy) CircularProgressIndicator(color = Cyan, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }

                Divider(color = CardBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(currentName, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val ips = when { dnsOnlyOn -> dnsOnlyServers; vpnActive && inTunnel != null -> inTunnel.list; else -> current?.list.orEmpty() }
                        Text(if (ips.isEmpty()) (if (config.mode == DnsMode.OFF) stringResource(R.string.dns_will_use_sys) else stringResource(R.string.dns_will_pick_tested)) else ips.joinToString(" • "),
                            color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    current?.let { c ->
                        val p = liveActivePing ?: pingOf(c.list)
                        p?.let { Text("$it ms", color = pingColor(it), fontWeight = FontWeight.Bold) }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!vpnActive) {
                        Button(
                            onClick = {
                                if (!dnsOnlyOn && config.mode == DnsMode.OFF) {
                                    DnsStore.save(context, config.copy(mode = DnsMode.SMART))
                                }
                                onToggleOnly()
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (dnsOnlyOn) Bad.copy(alpha = 0.2f) else Cyan,
                                contentColor = if (dnsOnlyOn) Bad else Color.Black
                            )
                        ) {
                            Text(
                                text = if (dnsOnlyOn) (if (isFa) "توقف DNS" else "Stop DNS")
                                else (if (isFa) "فعال‌سازی DNS مستقل" else "Start DNS Only"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    if (config.mode != DnsMode.OFF || dnsOnlyOn) {
                        OutlinedButton(
                            onClick = {
                                if (dnsOnlyOn) onToggleOnly()
                                turnOffDns()
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Bad.copy(alpha = 0.5f))
                        ) {
                            Text(stringResource(R.string.dns_btn_turn_off), color = Bad, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (multiSelectMode) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Bad.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Bad.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isFa) "${selectedIps.size} مورد انتخاب شده" else "${selectedIps.size} selected",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { multiSelectMode = false; selectedIps = emptySet() }) {
                            Text(stringResource(R.string.cancel), color = Muted)
                        }
                        Button(
                            onClick = {
                                deleteDnsItems(selectedIps)
                                multiSelectMode = false
                                selectedIps = emptySet()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Bad, contentColor = Color.White),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (isFa) "حذف (${selectedIps.size})" else "Delete (${selectedIps.size})", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (isFa) "افزودن DNS اختصاصی" else "Add Custom DNS", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                FeatureInfoButton(
                    title = if (isFa) "افزودن یا بازگردانی DNS" else "Add or Restore Custom DNS",
                    description = if (isFa) {
                        "می‌توانید آدرس IPv4 هر سرور DNS دلخواه (اصلی و پشتیبان) را اضافه کنید و به فهرست تست سرعت بیفزایید. در صورت حذف DNSهای پیش‌فرض، دکمه بازگردانی آنها اینجا ظاهر می‌شود."
                    } else {
                        "Add any custom IPv4 DNS primary and secondary addresses to benchmark and apply. If you hide built-in presets, a Restore button appears here."
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hiddenBuiltIns.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { DnsStore.restoreBuiltIns(context) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (isFa) "بازگردانی (${hiddenBuiltIns.size})" else "Restore (${hiddenBuiltIns.size})",
                            color = Cyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Button(
                    onClick = { showAdd = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Card2, contentColor = TextPrimary)
                ) {
                    Text("+")
                }
            }
        }

        // ---------- speed test & discovery ----------
        var discovering by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.dns_list_title), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    FeatureInfoButton(
                        title = if (isFa) "اسکن و تست سرعت DNS" else "DNS Discovery & Benchmark",
                        description = if (isFa) {
                            "«اسکن DNS جدید» سرورهای DNS سالم و تحریم‌شکن جدید را کشف و اضافه می‌کند، و «تست سرعت» پینگ واقعی همه DNSها را هم‌زمان اندازه‌گیری و مرتب می‌کند."
                        } else {
                            "'Discover DNS' finds and adds verified high-speed resolvers, while 'Speed Test' benchmarks real query latency across every profile."
                        }
                    )
                }
                Text(if (tested) stringResource(R.string.dns_list_sorted) else stringResource(R.string.dns_list_untested), color = Muted, fontSize = 11.sp)
            }
            Button(
                onClick = {
                    scope.launch {
                        discovering = true
                        val count = DnsBench.discoverDns(context)
                        discovering = false
                        val msg = if (isFa) {
                            if (count > 0) "$count دی‌ان‌اس جدید پیدا و افزوده شد" else "همه دی‌ان‌اس‌های جدید افزوده شده‌اند"
                        } else {
                            if (count > 0) "Discovered & added $count new DNS" else "All optimal DNS already added"
                        }
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                        onTest()
                    }
                },
                enabled = !discovering && !dnsTesting && !dnsOnlyOn,
                modifier = Modifier.height(38.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)
            ) {
                if (discovering) CircularProgressIndicator(color = Bg, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                else Text(if (isFa) "اسکن DNS جدید" else "Discover DNS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
            }
            Button(onClick = onTest, enabled = !discovering && !dnsTesting && !dnsOnlyOn, modifier = Modifier.height(38.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)) {
                if (dnsTesting) CircularProgressIndicator(color = Bg, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                else Text(stringResource(R.string.dns_btn_speed_test), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
            }
        }
        if (dnsOnlyOn) Text(stringResource(R.string.dns_test_disabled_note), color = Muted, fontSize = 11.sp)

        // ---------- categories ----------
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DnsCat.values().filter { it != DnsCat.CUSTOM || custom.isNotEmpty() }.forEach { c -> Chip(catLabel(c, context), cat == c) { cat = c } }
        }

        // ---------- smart profile ----------
        if (cat == DnsCat.ALL) ProfileCard(
            title = stringResource(R.string.dns_smart_card_title), sub = stringResource(R.string.dns_smart_card_desc) + (smart?.let { " · ${it.list.joinToString(" • ")}" } ?: ""),
            letter = "⚡", tint = Cyan, tags = listOf(stringResource(R.string.dns_tag_recommended)), ping = smart?.let { pingOf(it.list) }, pinged = tested,
            selected = config.mode == DnsMode.SMART, onClick = { selectSmart() }, onDelete = null,
            infoTitle = if (isFa) "DNS هوشمند (Smart DNS)" else "Smart DNS (Auto)",
            infoDesc = if (isFa) "تمامی سرورهای DNS موجود را هم‌زمان بنچمارک کرده و سریع‌ترین و کم‌پینگ‌ترین جفت DNS را برای شبکه فعلی شما انتخاب می‌کند." else "Benchmarks all active DNS resolvers simultaneously and picks the fastest, lowest-latency pair for your current network."
        )

        // ---------- profiles ----------
        shown.forEachIndexed { _, p ->
            val (iTitle, iDesc) = when (p.name) {
                "Shecan" -> (if (isFa) "دی‌ان‌اس شکن (Shecan)" else "Shecan DNS") to (if (isFa) "سرویس ایرانی برای دور زدن تحریم‌های سایت‌های برنامه‌نویسی، بازی و سرویس‌های بین‌المللی بدون کاهش سرعت اینترنت." else "Popular Iranian anti-sanction DNS for developer tools, repositories, and restricted services without VPN overhead.")
                "Electro" -> (if (isFa) "دی‌ان‌اس الکترو (Electro)" else "Electro DNS") to (if (isFa) "بهینه‌شده برای کاهش پینگ در بازی‌های آنلاین، عبور از تحریم لانچرها و پایداری در اپراتورهای همراه و ثابت." else "Tuned for online gaming latency reduction, game launcher access, and anti-sanction routing.")
                "Cloudflare" -> (if (isFa) "دی‌ان‌اس کلادفلر (Cloudflare 1.1.1.1)" else "Cloudflare DNS (1.1.1.1)") to (if (isFa) "یکی از سریع‌ترین DNSهای عمومی دنیا با تمرکز بر حریم خصوصی و عدم ذخیره‌سازی سوابق کاربران." else "One of the fastest global anycast DNS resolvers with strong privacy guarantees and zero log retention.")
                "Google" -> (if (isFa) "دی‌ان‌اس گوگل (Google 8.8.8.8)" else "Google Public DNS (8.8.8.8)") to (if (isFa) "دی‌ان‌اس رسمی و بسیار پایدار گوگل با پوشش جهانی و پشتیبانی کامل از استانداردهای امنیتی DNS." else "Official Google Public DNS offering high availability, global anycast routing, and DNSSEC validation.")
                "Quad9" -> (if (isFa) "دی‌ان‌اس کواد۹ (Quad9)" else "Quad9 Secure DNS") to (if (isFa) "مسدودسازی خودکار دامنه‌های مخرب، صفحات فیشینگ و بدافزارها پیش از باز شدن در دستگاه شما." else "Security-first DNS that blocks known malware, phishing domains, and botnet C2 hosts automatically.")
                "OpenDNS" -> (if (isFa) "دی‌ان‌اس اپن‌دی‌ان‌اس (OpenDNS)" else "OpenDNS Family & Security") to (if (isFa) "سرویس امنیتی سیسکو با محافظت ضد فیشینگ و فیلترینگ محتوای ناامن." else "Cisco-backed DNS resolver with built-in phishing defense and web filtering.")
                "CleanBrowsing" -> (if (isFa) "دی‌ان‌اس کلین‌بروزینگ (CleanBrowsing)" else "CleanBrowsing DNS") to (if (isFa) "فیلتر خانوادگی جهت مسدودسازی محتوای نامناسب، بزرگسالان و سایت‌های مخرب." else "Family-safe DNS filter that blocks adult content, proxies, and malicious websites.")
                else -> (if (isFa) "دی‌ان‌اس اختصاصی (${p.name})" else "Custom DNS (${p.name})") to (if (isFa) "آدرس IP دی‌ان‌اس سفارشی اضافه‌شده توسط شما یا اسکن هوشمند." else "Custom DNS server IPv4 address added manually or via DNS discovery.")
            }
            val ipKey = p.ips.firstOrNull() ?: ""
            val isMultiSelected = ipKey in selectedIps
            ProfileCard(
                title = p.name, sub = p.ips.joinToString(" · ") + if (p.note.isNotBlank()) "\n${p.note}" else "",
                letter = p.name.take(1).uppercase(), tint = avatarColors[(p.name.hashCode() and 0x7fffffff) % avatarColors.size],
                tags = p.cats.map { catLabel(it, context) }, ping = pingOf(p.ips), pinged = tested,
                selected = config.mode == DnsMode.MANUAL && config.primary == p.ips[0],
                onClick = {
                    if (multiSelectMode) {
                        selectedIps = if (isMultiSelected) selectedIps - ipKey else selectedIps + ipKey
                        if (selectedIps.isEmpty()) multiSelectMode = false
                    } else {
                        select(p.ips)
                    }
                },
                onLongClick = {
                    multiSelectMode = true
                    selectedIps = selectedIps + ipKey
                },
                onDelete = {
                    deleteDnsItems(setOf(ipKey))
                },
                infoTitle = iTitle, infoDesc = iDesc,
                multiSelected = isMultiSelected
            )
        }
        if (shown.isEmpty()) Text(stringResource(R.string.dns_empty_cat), color = Muted, fontSize = 12.sp)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { showAdd = true },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.dns_add_custom_btn), color = Cyan) }
            if (hiddenBuiltIns.isNotEmpty()) {
                OutlinedButton(
                    onClick = { DnsStore.restoreBuiltIns(context) },
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, Good.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = if (isFa) "بازگردانی DNSهای پیش‌فرض" else "Restore Built-in DNS",
                        color = Good,
                        fontSize = 12.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    }

    if (showAdd) {
        val okP = DnsStore.valid(addPrimary)
        val okS = addSecondary.isBlank() || DnsStore.valid(addSecondary)
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(stringResource(R.string.dns_add_dialog_title), color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(addName, { addName = it }, label = { Text(stringResource(R.string.dns_add_name)) }, singleLine = true)
                    OutlinedTextField(
                        value = addPrimary,
                        onValueChange = { addPrimary = it },
                        label = { Text(stringResource(R.string.dns_add_primary)) },
                        singleLine = true,
                        isError = addPrimary.isNotBlank() && !okP,
                        supportingText = if (addPrimary.isNotBlank() && !okP) ({
                            Text(if (isFa) "آدرس IPv4 معتبر وارد کنید (مثلاً 1.1.1.1)" else "Enter a valid IPv4 address (e.g. 1.1.1.1)", color = Bad)
                        }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                    OutlinedTextField(
                        value = addSecondary,
                        onValueChange = { addSecondary = it },
                        label = { Text(stringResource(R.string.dns_add_secondary)) },
                        singleLine = true,
                        isError = !okS,
                        supportingText = if (!okS) ({
                            Text(if (isFa) "آدرس IPv4 معتبر وارد کنید یا خالی بگذارید" else "Enter a valid IPv4 address or leave blank", color = Bad)
                        }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                }
            },
            confirmButton = {
                Button(enabled = okP && okS, colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg), onClick = {
                    if (DnsStore.addCustom(context, addName, addPrimary, addSecondary)) {
                        addName = ""; addPrimary = ""; addSecondary = ""; showAdd = false
                        cat = DnsCat.CUSTOM
                        onTest()
                    }
                }) { Text(stringResource(R.string.dns_add_submit), color = Color.Black, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProfileCard(
    title: String, sub: String, letter: String, tint: Color, tags: List<String>, ping: Long?, pinged: Boolean = true,
    selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, onDelete: (() -> Unit)?,
    infoTitle: String? = null, infoDesc: String? = null, multiSelected: Boolean = false
) {
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Row(Modifier.fillMaxWidth()
        .background(if (multiSelected) Cyan.copy(alpha = 0.25f) else if (selected) Cyan.copy(alpha = 0.12f) else CardBg, RoundedCornerShape(14.dp))
        .border(if (multiSelected) 2.dp else if (selected) 1.5.dp else 0.dp, if (multiSelected || selected) Cyan else Color.Transparent, RoundedCornerShape(14.dp))
        .then(clickModifier).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).background(tint.copy(alpha = .18f), CircleShape), Alignment.Center) {
            Text(letter, color = tint, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (infoTitle != null && infoDesc != null) {
                    FeatureInfoButton(title = infoTitle, description = infoDesc)
                }
            }
            Text(sub, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            if (tags.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { tags.forEach { Badge(it, Muted) } }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when { ping != null -> "$ping ms"; pinged -> "—"; else -> "" }, color = if (ping != null) pingColor(ping) else Muted,
                fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(if (multiSelected) "☑" else if (selected) "◉" else "○", color = if (multiSelected || selected) Cyan else Muted, fontSize = 18.sp)
        }
        if (onDelete != null && !multiSelected) {
            Surface(
                onClick = onDelete,
                shape = RoundedCornerShape(10.dp),
                color = Bad.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Bad.copy(alpha = 0.45f))
            ) {
                Box(Modifier.padding(7.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = Bad,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
