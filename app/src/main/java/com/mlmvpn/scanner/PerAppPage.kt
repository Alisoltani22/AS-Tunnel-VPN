package com.mlmvpn.scanner

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.mlmvpn.scanner.openvpn.VpnPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class AppEntry(
    val label: String,
    val pkg: String,
    val icon: ImageBitmap?,
    val system: Boolean,
    val installerPkg: String? = null
)

internal object InstalledAppsCache {
    var apps: List<AppEntry>?
        get() = com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.cachedApps
        set(value) { com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.cachedApps = value }

    suspend fun load(ctx: Context) = withContext(Dispatchers.IO) {
        if (apps == null) {
            com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.preloadInstalledApps(ctx)
        }
    }
}

/** تنظیمات به تفکیک برنامه: choose which apps use the VPN, or which ones bypass it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PerAppScreen(vpnActive: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(ctx) == "fa"
    val enabled by VpnPrefs.perAppEnabled.collectAsState()
    val bypass by VpnPrefs.perAppBypass.collectAsState()
    val chosenFlow by VpnPrefs.perAppPackages.collectAsState()
    var localChosen by remember(chosenFlow) { mutableStateOf(chosenFlow) }

    var apps by remember { mutableStateOf<List<AppEntry>?>(InstalledAppsCache.apps) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showSystem by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) { 
        if (InstalledAppsCache.apps == null) {
            InstalledAppsCache.load(ctx)
        }
        apps = InstalledAppsCache.apps
    }

    val visible = remember(apps, showSystem, query, localChosen) {
        (apps ?: emptyList())
            .filter {
                (showSystem || !it.system) &&
                    (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true))
            }
            .sortedWith(compareByDescending<AppEntry> { it.pkg in localChosen }.thenBy { it.label.lowercase() })
    }

    fun toggleApp(pkg: String) {
        val next = if (pkg in localChosen) localChosen - pkg else localChosen + pkg
        localChosen = next
        VpnPrefs.setPerAppPackages(ctx, next)
    }

    fun toggleAll(select: Boolean) {
        val next = if (select) localChosen + visible.map { it.pkg } else localChosen - visible.map { it.pkg }.toSet()
        localChosen = next
        VpnPrefs.setPerAppPackages(ctx, next)
    }

    fun autoDetectIranianApps() {
        val allAppList = apps ?: emptyList()
        val detected = allAppList.filter { app ->
            com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.isIranianApp(app.pkg, app.label, app.system, app.installerPkg)
        }.map { it.pkg }.toSet()

        val next = localChosen + detected
        localChosen = next
        VpnPrefs.setPerAppPackages(ctx, next)
        VpnPrefs.setPerAppBypass(ctx, true)
    }

    LaunchedEffect(apps) {
        if (apps != null && !VpnPrefs.irAppsSeeded.value) {
            VpnPrefs.setIrAppsSeeded(ctx, true)
            if (localChosen.isEmpty()) {
                autoDetectIranianApps()
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---- top bar ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("←", fontSize = 26.sp, color = CyberColors.TextPrimary, modifier = Modifier.clickable {
                if (searching) { searching = false; query = "" } else onBack()
            }.padding(10.dp))
            if (searching) {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.split_search_hint)) }, modifier = Modifier.weight(1f))
            } else {
                Text(stringResource(R.string.split_title_full), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CyberColors.TextPrimary, modifier = Modifier.weight(1f).padding(start = 6.dp))
                Text("🔍", fontSize = 20.sp, modifier = Modifier.clickable { searching = true }.padding(10.dp))
            }
            Box {
                Text("⋮", fontSize = 24.sp, color = CyberColors.TextPrimary, modifier = Modifier.clickable { menu = true }.padding(horizontal = 12.dp, vertical = 6.dp))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.select_all) + " (${visible.size})") }, onClick = {
                        menu = false; toggleAll(true)
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.split_deselect_all)) }, onClick = {
                        menu = false; toggleAll(false)
                    })
                    DropdownMenuItem(text = { Text(if (showSystem) stringResource(R.string.split_hide_sys) else stringResource(R.string.split_show_sys)) }, onClick = {
                        menu = false; showSystem = !showSystem
                    })
                }
            }
        }

        var selectedFilter by remember { mutableStateOf(0) } // 0 = All, 1 = Selected, 2 = Iranian

        val filteredVisible = remember(visible, selectedFilter, localChosen) {
            when (selectedFilter) {
                1 -> visible.filter { it.pkg in localChosen }
                2 -> visible.filter { com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.isIranianApp(it.pkg, it.label, it.system, it.installerPkg) }
                else -> visible
            }
        }

        if (apps == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Cyan) }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().imePadding(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                // Top Configuration Cards (Auto-collapse when search is active)
                if (!searching) {
                    item {
                        // 1) Glassmorphic Control Panel Card
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = CardBg,
                            border = BorderStroke(1.dp, if (enabled) Good.copy(alpha = 0.5f) else CardBorder)
                        ) {
                            Column(Modifier.padding(vertical = 4.dp)) {
                                // Master Toggle
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { VpnPrefs.setPerAppEnabled(ctx, !enabled) }.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.split_tunneling), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = CyberColors.TextPrimary)
                                        Text(if (enabled) (if (isFa) "${localChosen.size} برنامه انتخاب‌شده" else "${localChosen.size} apps selected") else stringResource(R.string.split_tunneling_off), fontSize = 12.sp, color = if (enabled) Cyan else Muted)
                                    }
                                    FeatureInfoButton(
                                        title = stringResource(R.string.split_title_full),
                                        description = if (isFa) {
                                            "تقسیم ترافیک برنامه‌ها (Split Tunneling) تعیین می‌کند کدام اپلیکیشن‌ها از تونل رمزنگاری‌شده VPN عبور کنند و کدام‌ها مستقیماً از اینترنت عادی استفاده نمایند.\n\n• خاموش: ترافیک تمام برنامه‌ها از VPN رد می‌شود.\n• عبور مستقیم برنامه‌های انتخابی (پیشنهادی): اپلیکیشن‌های تیک‌خورده (مثل همراه‌بانک‌ها و برنامه‌های ایرانی) مستقیماً با آی‌پی ایران باز می‌شوند و بقیه از VPN عبور می‌کنند.\n• استفاده انحصاری VPN: فقط برنامه‌های تیک‌خورده از VPN عبور می‌کنند."
                                        } else {
                                            "Per-App Split Tunneling controls which apps use the encrypted VPN tunnel and which bypass it directly.\n\n• Off: Every app routes through the VPN.\n• Selected apps bypass VPN (Recommended): Checked apps (such as banking, ride-hailing, and domestic apps) connect directly using your local ISP IP while all others stay protected.\n• Selected apps use VPN: Only checked apps route through the VPN."
                                        }
                                    )
                                    Switch(
                                        checked = enabled,
                                        onCheckedChange = { VpnPrefs.setPerAppEnabled(ctx, it) },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                                    )
                                }

                                if (enabled) {
                                    Divider(color = Card2, modifier = Modifier.padding(horizontal = 16.dp))

                                    // Segmented Pill Button for Mode
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                                            .background(Card2, RoundedCornerShape(12.dp)).padding(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val pillMod = Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(10.dp))
                                        Box(
                                            modifier = pillMod.clickable { VpnPrefs.setPerAppBypass(ctx, true) }
                                                .background(if (bypass) Cyan.copy(alpha = 0.2f) else Color.Transparent),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(stringResource(R.string.split_on_bypass), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (bypass) Cyan else Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                        }
                                        Box(
                                            modifier = pillMod.clickable { VpnPrefs.setPerAppBypass(ctx, false) }
                                                .background(if (!bypass) Cyan.copy(alpha = 0.2f) else Color.Transparent),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(stringResource(R.string.split_on_use), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (!bypass) Cyan else Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        // 2) Smart Bypass Toggles Card
                        val bypassIrWebsites by VpnPrefs.bypassIranianWebsites.collectAsState()
                        val iranianPkgs = remember(apps) {
                            (apps ?: emptyList())
                                .filter { com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.isIranianApp(it.pkg, it.label, it.system, it.installerPkg) }
                                .map { it.pkg }
                                .toSet()
                        }
                        val autoIrAppsOn = iranianPkgs.isNotEmpty() && iranianPkgs.all { it in localChosen }

                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = CardBg,
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) {
                                        if (!autoIrAppsOn) autoDetectIranianApps()
                                        else {
                                            val next = localChosen - iranianPkgs
                                            localChosen = next
                                            VpnPrefs.setPerAppPackages(ctx, next)
                                        }
                                    }.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("🇮🇷", fontSize = 22.sp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = stringResource(R.string.auto_select_iranian_apps),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (enabled) CyberColors.TextPrimary else Muted,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            FeatureInfoButton(
                                                title = stringResource(R.string.auto_select_iranian_apps),
                                                description = if (isFa) {
                                                    "تشخیص هوشمند برنامه‌های ایرانی بر اساس منبع نصب (کافه‌بازار، مایکت، سیبچه)، شناسه بسته، حروف فارسی نام برنامه و لیست دقیق بانک‌ها و سرویس‌های داخلی.\n\nبرنامه‌های بین‌المللی و سیستمی (مثل تلگرام، اینستاگرام، گوگل و بانک‌های خارجی) هرگز انتخاب نمی‌شوند."
                                                } else {
                                                    "Automatically detects Iranian apps using their real app-store installer source (Cafe Bazaar, Myket, Sibche), .ir package namespaces, Persian script labels, and verified domestic banking/service signatures.\n\nGlobal apps and foreign banks are strictly excluded from false matches."
                                                }
                                            )
                                        }
                                        Text(stringResource(R.string.auto_select_iranian_apps_desc), fontSize = 11.sp, color = Muted)
                                    }
                                    Switch(
                                        checked = autoIrAppsOn,
                                        onCheckedChange = {
                                            if (it) autoDetectIranianApps()
                                            else {
                                                val next = localChosen - iranianPkgs
                                                localChosen = next
                                                VpnPrefs.setPerAppPackages(ctx, next)
                                            }
                                        },
                                        enabled = enabled,
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                                    )
                                }

                                Divider(color = Card2, modifier = Modifier.padding(horizontal = 16.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { VpnPrefs.setBypassIranianWebsites(ctx, !bypassIrWebsites) }.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("🌐", fontSize = 22.sp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = if (isFa) "عبور مستقیم سایت‌ها و دامنه‌های ایرانی (.ir)" else "Bypass Iranian Websites & Domains (.ir)",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimary,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            FeatureInfoButton(
                                                title = if (isFa) "عبور مستقیم سایت‌ها و بانک‌های ایرانی" else "Bypass Iranian Websites (.ir)",
                                                description = if (isFa) {
                                                    "رنج آی‌پی‌های داخلی ایران (دیتاسنترها، بانک‌ها، درگاه‌های پرداخت و سایت‌های .ir) را از مسیر تانل VPN مستثنی می‌کند.\n\n• در اندروید ۱۳ به بالا از قابلیت سیستمی excludeRoute استفاده می‌شود.\n• در اندروید ۷ تا ۱۲ مسیرهای دقیق IPv4 با محاسبه تفریق CIDR اعمال می‌شوند تا روی همه گوشی‌ها بدون خطا کار کند.\n\nنکته: با تغییر این گزینه، برای اعمال روی تانل فعال یک‌بار VPN را قطع و وصل کنید."
                                                } else {
                                                    "Excludes Iranian domestic IPv4 ranges (banks, payment gateways, government portals, and .ir websites) from the VPN tunnel so they open directly in any browser.\n\n• Android 13+: Uses native system excludeRoute().\n• Android 7–12: Computes exact CIDR route subtraction on the VPN routing table so it works reliably on every Android version.\n\nReconnect the VPN after toggling for changes to take effect."
                                                }
                                            )
                                        }
                                        Text(
                                            if (isFa) "باز شدن مستقیم سایت‌های بانکی و داخلی روی تمام نسخه‌های اندروید (۷ تا ۱۴+)" else "Direct access to domestic & banking websites on all Android versions (7–14+)",
                                            fontSize = 11.sp, color = Muted
                                        )
                                    }
                                    Switch(
                                        checked = bypassIrWebsites,
                                        onCheckedChange = { VpnPrefs.setBypassIranianWebsites(ctx, it) },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                                    )
                                }
                            }
                        }
                    }
                }

                // Filter Chips with live counts
                item {
                    val selectedCount = remember(visible, localChosen) { visible.count { it.pkg in localChosen } }
                    val iranianCount = remember(visible) {
                        visible.count { com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.isIranianApp(it.pkg, it.label, it.system, it.installerPkg) }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedFilter == 0,
                            onClick = { selectedFilter = 0 },
                            label = { Text(if (isFa) "همه (${visible.size})" else "All (${visible.size})") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Cyan.copy(alpha = 0.2f), selectedLabelColor = Cyan)
                        )
                        FilterChip(
                            selected = selectedFilter == 1,
                            onClick = { selectedFilter = 1 },
                            label = { Text(if (isFa) "انتخاب‌شده ($selectedCount)" else "Selected ($selectedCount)") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Cyan.copy(alpha = 0.2f), selectedLabelColor = Cyan)
                        )
                        FilterChip(
                            selected = selectedFilter == 2,
                            onClick = { selectedFilter = 2 },
                            label = { Text(if (isFa) "ایرانی ($iranianCount)" else "Iranian ($iranianCount)") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Cyan.copy(alpha = 0.2f), selectedLabelColor = Cyan)
                        )
                    }
                }

                item {
                    val hint = when {
                        !enabled -> stringResource(R.string.split_hint_off)
                        localChosen.isEmpty() -> stringResource(R.string.split_hint_empty)
                        bypass -> stringResource(R.string.split_hint_bypass, localChosen.size)
                        else -> stringResource(R.string.split_hint_use, localChosen.size)
                    }
                    Text(
                        text = hint + if (vpnActive) stringResource(R.string.split_hint_reconnect) else "",
                        color = if (enabled && localChosen.isEmpty()) Cyan else Muted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                    Divider(color = Card2)
                }

                // App Items List
                if (filteredVisible.isEmpty()) {
                    item { Text(stringResource(R.string.split_no_apps), color = Muted, modifier = Modifier.padding(16.dp)) }
                } else {
                    items(filteredVisible, key = { it.pkg }) { a ->
                        val on = a.pkg in localChosen
                        val isIr = remember(a.pkg, a.label, a.system, a.installerPkg) {
                            com.mlmvpn.scanner.ui.tunnel.TunnelExclusion.isIranianApp(a.pkg, a.label, a.system, a.installerPkg)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { toggleApp(a.pkg) }
                                .background(if (on) SubCardBg else Color.Transparent)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Card2), Alignment.Center) {
                                if (a.icon != null) Image(a.icon, null, Modifier.size(40.dp)) else Text("?", color = Muted)
                            }
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(a.label, fontSize = 16.sp, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (isIr) Text("🇮🇷", fontSize = 13.sp)
                                }
                                Text(a.pkg, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Checkbox(
                                checked = on,
                                onCheckedChange = { toggleApp(a.pkg) },
                                colors = CheckboxDefaults.colors(checkedColor = Cyan, checkmarkColor = Color.Black)
                            )
                        }
                    }
                }
            }
        }
    }
}
