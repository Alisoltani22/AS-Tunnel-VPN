package com.mlmvpn.scanner

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.mozilla.MozillaVpnPhase
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.urnetwork.UrnetworkVpnPhase
import com.mlmvpn.scanner.utils.LocaleHelper
import com.mlmvpn.scanner.windscribe.WindscribeManager
import com.mlmvpn.scanner.windscribe.WindscribeVpnPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VpnLauncherHomeTab(
    vm: OpenVpnViewModel,
    onOpenTunnelBear: () -> Unit,
    onOpenMozilla: () -> Unit,
    onOpenUrnetwork: () -> Unit,
    onOpenWindscribe: () -> Unit,
    onOpenCustomVpn: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"

    val repoData by vm.data.collectAsState()
    val customApps by CustomVpnStore.apps.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()
    val blocking by OpenVpnRuntime.blocking.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()
    val currentTheme by AppThemeManager.currentTheme.collectAsState()
    val netInfo by NetworkWatch.info.collectAsState()

    val mozPhase by MozillaManager.vpnPhase.collectAsState()
    val mozRunning by MozillaManager.serviceRunning.collectAsState()
    val urPhase by UrnetworkManager.vpnPhase.collectAsState()
    val urRunning by UrnetworkManager.serviceRunning.collectAsState()
    val wsPhase by WindscribeManager.vpnPhase.collectAsState()
    val wsRunning by WindscribeManager.serviceRunning.collectAsState()

    val mozActive = mozRunning || mozPhase == MozillaVpnPhase.CONNECTED || mozPhase == MozillaVpnPhase.CONNECTING
    val urActive = urRunning || urPhase == UrnetworkVpnPhase.CONNECTED || urPhase == UrnetworkVpnPhase.CONNECTING
    val wsActive = wsRunning || wsPhase == WindscribeVpnPhase.CONNECTED || wsPhase == WindscribeVpnPhase.CONNECTING
    val tbActive = conn.active && conn.workspaceId.isNullOrBlank()
    val activeCustomId = if (conn.active) conn.workspaceId?.takeIf { it.isNotBlank() } else null
    val activeCustomApp = remember(customApps, activeCustomId) {
        activeCustomId?.let { id -> customApps.firstOrNull { it.id == id } }
    }

    val anyVpnActive = tbActive || activeCustomApp != null || mozActive || urActive || wsActive
    val tbProfilesCount = remember(repoData?.profiles) {
        WorkspaceIsolationPolicy.filterProfiles(repoData?.profiles.orEmpty(), null).size
    }

    var deletingCustomApp by remember { mutableStateOf<CustomVpnApp?>(null) }
    var actionMenuAppId by remember { mutableStateOf<String?>(null) }

    deletingCustomApp?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingCustomApp = null },
            title = { Text(if (isFa) "حذف VPN «${target.name}»؟" else "Delete \"${target.name}\"?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (isFa) "تمامی سرورها، حساب‌ها و تنظیمات این VPN بدون تاثیر روی بقیه پاک می‌شوند."
                    else "All servers, accounts, and settings inside this VPN will be deleted without affecting others.",
                    color = Muted,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = target.id
                    deletingCustomApp = null
                    scope.launch {
                        if (conn.active && conn.workspaceId == id) {
                            SmartConnector.stopForEngineSwitch(context)
                        }
                        withContext(Dispatchers.IO) {
                            runCatching { OpenVpnRepository.get(context).removeWorkspaceData(id) }
                            CustomVpnStore.delete(context, id)
                            ConnectionHistoryStore.clearWorkspace(context, id)
                        }
                    }
                }) { Text(stringResource(R.string.delete), color = Bad, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { deletingCustomApp = null }) { Text(stringResource(R.string.cancel), color = Muted) } },
            containerColor = CardBg
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Mobile Launcher Status Bar + Theme Switcher
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = CardBg.copy(alpha = 0.88f),
            border = BorderStroke(
                1.dp,
                Brush.horizontalGradient(
                    listOf(
                        (if (anyVpnActive) Good else Cyan).copy(alpha = 0.55f),
                        Teal.copy(alpha = 0.42f)
                    )
                )
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Cyan.copy(alpha = 0.16f))
                                .border(1.dp, Cyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            AsTunnelShieldIcon(
                                modifier = Modifier.size(25.dp),
                                primaryColor = Cyan,
                                secondaryColor = Teal
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AS Tunnel VPN",
                                color = TextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val netText = netInfo?.let { info ->
                                val op = info.operator?.takeIf { it.isNotBlank() }
                                if (op != null) "${info.kind} • $op" else info.kind
                            } ?: (if (isFa) "آماده اتصال" else "Ready")
                            Text(netText, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    // 4-Color Theme Switcher Pill
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = SubCardBg.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            AppThemeColor.entries.forEach { themeColor ->
                                val palette = AppThemeManager.getPalette(themeColor)
                                val isSelected = currentTheme == themeColor
                                Box(
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(CircleShape)
                                        .background(palette.primaryAccent)
                                        .border(if (isSelected) 1.5.dp else 0.dp, if (isSelected) Color.White else Color.Transparent, CircleShape)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            AppThemeManager.save(context, themeColor)
                                        }
                                )
                            }
                        }
                    }
                }

                // Active Connection / Kill Switch Pill
                val activeLabel: String
                val activeColor: Color
                when {
                    blocking -> {
                        activeLabel = if (isFa) "🛡️ Kill Switch فعال — ترافیک مسدود است" else "🛡️ Kill Switch Active — Traffic Blocked"
                        activeColor = Bad
                    }
                    tbActive -> {
                        val isCon = conn.phase == ConnectionPhase.CONNECTED
                        activeLabel = if (isFa) "🐻 TunnelBear • ${if (isCon) "متصل" else "در حال اتصال..."}" else "🐻 TunnelBear • ${if (isCon) "Connected" else "Connecting..."}"
                        activeColor = if (isCon) Good else Amber
                    }
                    activeCustomApp != null -> {
                        val isCon = conn.phase == ConnectionPhase.CONNECTED
                        activeLabel = "${activeCustomApp.iconEmoji} ${activeCustomApp.name} • ${if (isCon) (if (isFa) "متصل" else "Connected") else (if (isFa) "در حال اتصال..." else "Connecting...")}"
                        activeColor = if (isCon) Good else Amber
                    }
                    mozActive -> {
                        val isCon = mozPhase == MozillaVpnPhase.CONNECTED
                        activeLabel = if (isFa) "🦊 Mozilla VPN • ${if (isCon) "متصل" else "در حال اتصال..."}" else "🦊 Mozilla VPN • ${if (isCon) "Connected" else "Connecting..."}"
                        activeColor = if (isCon) Good else Amber
                    }
                    urActive -> {
                        val isCon = urPhase == UrnetworkVpnPhase.CONNECTED
                        activeLabel = if (isFa) "🌐 URnetwork P2P • ${if (isCon) "متصل" else "در حال اتصال..."}" else "🌐 URnetwork P2P • ${if (isCon) "Connected" else "Connecting..."}"
                        activeColor = if (isCon) Good else Amber
                    }
                    wsActive -> {
                        val isCon = wsPhase == WindscribeVpnPhase.CONNECTED
                        activeLabel = if (isFa) "🌬️ Windscribe • ${if (isCon) "متصل" else "در حال اتصال..."}" else "🌬️ Windscribe • ${if (isCon) "Connected" else "Connecting..."}"
                        activeColor = if (isCon) Good else Amber
                    }
                    dnsRunning -> {
                        activeLabel = if (isFa) "🛡️ فقط DNS هوشمند فعال است" else "🛡️ Smart DNS-Only Active"
                        activeColor = Cyan
                    }
                    else -> {
                        activeLabel = if (isFa) "روی آیکون هر VPN بزنید تا وارد تنظیمات و اتصال آن شوید" else "Tap any VPN icon to open its dedicated workspace"
                        activeColor = Muted
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = activeColor.copy(alpha = if (anyVpnActive || blocking || dnsRunning) 0.14f else 0.08f),
                    border = BorderStroke(1.dp, activeColor.copy(alpha = if (anyVpnActive || blocking || dnsRunning) 0.45f else 0.25f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = activeLabel,
                            color = if (anyVpnActive || blocking || dnsRunning) activeColor else Muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (anyVpnActive || blocking) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                onClick = { SmartConnector.disconnectAll(context) },
                                shape = RoundedCornerShape(8.dp),
                                color = Bad.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, Bad.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = if (blocking) (if (isFa) "آزادسازی" else "Release") else (if (isFa) "قطع" else "Stop"),
                                    color = Bad,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Mobile App-Icon Launcher Grid
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(3) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isFa) "برنامه‌های VPN شما (4)" else "Your VPN Apps (4)",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = if (isFa) "تنظیمات هر VPN درون خودش" else "Per-VPN isolated workspaces",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            }

            // Built-in App 1: TunnelBear
            item(key = "builtin_tb") {
                LauncherAppIconTile(
                    title = "TunnelBear",
                    subtitle = if (tbActive) (if (isFa) "متصل" else "Active") else (if (isFa) "$tbProfilesCount سرور" else "$tbProfilesCount nodes"),
                    accent = Color(0xFFF59E0B),
                    secondary = Cyan,
                    isActive = tbActive,
                    isConnected = tbActive && conn.phase == ConnectionPhase.CONNECTED,
                    iconContent = { TunnelBearBrandIcon(modifier = Modifier.size(36.dp)) },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenTunnelBear()
                    }
                )
            }

            // Built-in App 2: Mozilla VPN
            item(key = "builtin_mozilla") {
                LauncherAppIconTile(
                    title = "Mozilla VPN",
                    subtitle = if (mozActive) (if (isFa) "متصل" else "Active") else "H2 · H3",
                    accent = Color(0xFFFF7139),
                    secondary = Color(0xFF7C3AED),
                    isActive = mozActive,
                    isConnected = mozPhase == MozillaVpnPhase.CONNECTED,
                    iconContent = { MozillaVpnBrandIcon(modifier = Modifier.size(36.dp)) },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenMozilla()
                    }
                )
            }

            // Built-in App 3: URnetwork P2P
            item(key = "builtin_urnetwork") {
                LauncherAppIconTile(
                    title = "URnetwork",
                    subtitle = if (urActive) (if (isFa) "متصل" else "Active") else "P2P Mesh",
                    accent = Color(0xFF2A60FF),
                    secondary = Color(0xFFED8FFF),
                    isActive = urActive,
                    isConnected = urPhase == UrnetworkVpnPhase.CONNECTED,
                    iconContent = {
                        UrnetworkBrandIcon(modifier = Modifier.size(36.dp), tint = Color(0xFF638BFC), accent = Color(0xFFED8FFF))
                    },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenUrnetwork()
                    }
                )
            }

            // Built-in App 4: Windscribe
            item(key = "builtin_windscribe") {
                LauncherAppIconTile(
                    title = "Windscribe",
                    subtitle = if (wsActive) (if (isFa) "متصل" else "Active") else "R.O.B.E.R.T.",
                    accent = Color(0xFF0EA5E9),
                    secondary = Color(0xFF38BDF8),
                    isActive = wsActive,
                    isConnected = wsPhase == WindscribeVpnPhase.CONNECTED,
                    iconContent = { WindscribeBrandIcon(modifier = Modifier.size(36.dp)) },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenWindscribe()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LauncherAppIconTile(
    title: String,
    subtitle: String,
    accent: Color,
    secondary: Color,
    isActive: Boolean,
    isConnected: Boolean,
    iconContent: @Composable () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp)
            .clip(RoundedCornerShape(22.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(22.dp),
        color = if (isActive) accent.copy(alpha = 0.14f) else CardBg.copy(alpha = 0.88f),
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isConnected) Good.copy(alpha = 0.75f) else if (isActive) Amber else CardBorder
        )
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            if (isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(9.dp)
                        .background(if (isConnected) Good else Amber, CircleShape)
                )
            }
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), secondary.copy(alpha = 0.18f))))
                        .border(1.2.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    iconContent()
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = title,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = subtitle,
                    color = if (isConnected) Good else if (isActive) Amber else Muted,
                    fontSize = 10.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun GlobalMainSettingsTab(
    onOpenSubPage: (Int) -> Unit,
    onToggleDns: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings = remember { securePrefs(context.applicationContext) }

    val conn by OpenVpnRuntime.connection.collectAsState()
    val blocking by OpenVpnRuntime.blocking.collectAsState()
    val killSwitch by VpnPrefs.killSwitch.collectAsState()
    val dns by DnsStore.config.collectAsState()
    val dnsInTunnel by DnsStore.activeInTunnel.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()

    var secure by remember { mutableStateOf(settings.getBoolean("secure", false)) }
    var expandedSection by remember { mutableStateOf<Int?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.55f), Teal.copy(alpha = 0.42f))))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Card2, CardBg)), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Cyan.copy(alpha = 0.16f)).border(1.dp, Cyan.copy(alpha = 0.40f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) { Text("⚙️", fontSize = 19.sp) }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (isFa) "تنظیمات کلی برنامه اصلی" else "Global Host-App Settings",
                                fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isFa) "اعمال یکسان روی TunnelBear، موزیلا، URnetwork و VPNهای شما" else "Applied uniformly to all built-in & custom VPNs",
                                fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Badge(if (isFa) "سراسری" else "Global", Cyan)
                        FeatureInfoButton(
                            title = if (isFa) "تنظیمات سراسری روی همه وی‌پی‌ان‌ها" else "Host-App Global Settings",
                            description = if (isFa) "هر تغییری که در این صفحه اعمال کنید (MTU، Kill Switch، سپر ضد نشت، حالت مبدل Anti-DPI، تفکیک برنامه‌ها و DNS هوشمند) به‌صورت خودکار روی TunnelBear، Mozilla VPN و URnetwork اعمال می‌شود. تنظیمات اختصاصی هر وی‌پی‌ان نیز درون نوار کناری همان برنامه قرار دارد." else "Changes here (MTU, Kill Switch, Leak Shields, Anti-DPI, Split Tunneling & Smart DNS) apply automatically to TunnelBear, Mozilla VPN, and URnetwork, while engine-specific controls stay inside each VPN's drawer."
                        )
                    }
                }
            }

            // 1. NETWORK ENGINEERING (GLOBAL)
            SettingsExpandableSection(
                title = if (isFa) "مهندسی شبکه و تفکیک ترافیک" else "Network Engineering",
                icon = "⚡",
                expanded = expandedSection == 0,
                onToggle = { expandedSection = if (expandedSection == 0) null else 0 }
            ) {
                val autoTune by VpnPrefs.autoTune.collectAsState()
                val mtuMode by VpnPrefs.mtuMode.collectAsState()
                val wifiMtu by VpnPrefs.wifiMtu.collectAsState()
                val mobileMtu by VpnPrefs.mobileMtu.collectAsState()
                val activeMtuPref by VpnPrefs.activeMtu.collectAsState()
                val shownMtu = activeMtuPref ?: if (mtuMode == "manual") wifiMtu else 1364

                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(5) },
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (autoTune) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("🚀", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.auto_tune_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    if (mtuMode == "manual") "${stringResource(R.string.mtu_mode_manual)} (Wi-Fi: $wifiMtu, Mobile: $mobileMtu)" else stringResource(R.string.auto_tune_desc),
                                    color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Badge("MTU $shownMtu", if (autoTune) Good else Cyan)
                    }
                }

                val perAppOn by VpnPrefs.perAppEnabled.collectAsState()
                val perAppCount by VpnPrefs.perAppPackages.collectAsState()
                val bypassIrWebsites by VpnPrefs.bypassIranianWebsites.collectAsState()
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(1) },
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (perAppOn || bypassIrWebsites) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("🔀", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.split_tunneling), color = if (perAppOn) Good else Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                val splitSub = buildString {
                                    append(if (perAppOn) (if (isFa) "${perAppCount.size} برنامه" else "${perAppCount.size} app(s)") else stringResource(R.string.split_tunneling_off))
                                    if (bypassIrWebsites) append(if (isFa) " • .ir مستقیم" else " • .ir bypass")
                                }
                                Text(splitSub, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Badge(if (perAppOn) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off"), if (perAppOn) Good else Muted)
                    }
                }

                val bypassLan by VpnPrefs.bypassLan.collectAsState()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (bypassLan) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("🏠", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(stringResource(R.string.lan_bypass_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    FeatureInfoButton(
                                        title = stringResource(R.string.lan_bypass_title),
                                        description = if (isFa) {
                                            "ترافیک شبکه محلی (مودم، روتر، پرینتر، NAS و دستگاه‌های هم‌شبکه مثل 192.168.x.x) را مستقیم و بدون عبور از تانل VPN نگه می‌دارد تا دسترسی محلی قطع نشود."
                                        } else {
                                            "Keeps local network traffic (modem, router, printer, NAS, and LAN devices like 192.168.x.x) direct outside the VPN tunnel so local access keeps working."
                                        }
                                    )
                                }
                                Text(stringResource(R.string.lan_bypass_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(
                            checked = bypassLan,
                            onCheckedChange = { VpnPrefs.setBypassLan(context, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }
            }

            // 2. SECURITY & ANTI-CENSORSHIP (GLOBAL)
            SettingsExpandableSection(
                title = if (isFa) "امنیت، پایداری و ضد فیلترینگ" else "Security & Anti-Censorship",
                icon = "🛡️",
                expanded = expandedSection == 1,
                onToggle = { expandedSection = if (expandedSection == 1) null else 1 }
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (killSwitch) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("⚠️", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(stringResource(R.string.kill_switch), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    FeatureInfoButton(
                                        title = stringResource(R.string.kill_switch),
                                        description = if (isFa) {
                                            "اگر اتصال VPN به‌صورت ناگهانی قطع شود، تمام ترافیک غیررمزگذاری‌شده را مسدود می‌کند تا IP واقعی شما لو نرود؛ در صورت فعال شدن، با دکمه «آزادسازی» قابل باز کردن است."
                                        } else {
                                            "Blocks all unencrypted traffic if the VPN drops unexpectedly so your real IP never leaks; when triggered, you can unlock traffic with the Release control."
                                        }
                                    )
                                }
                                Text(stringResource(R.string.kill_switch_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(
                            checked = killSwitch,
                            onCheckedChange = { v ->
                                VpnPrefs.setKillSwitch(context, v)
                                if (!v && blocking) OpenVpnRuntime.disconnect(context)
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }

                val leakProtect by VpnPrefs.leakProtection.collectAsState()
                val blockIpv6 by VpnPrefs.blockIpv6.collectAsState()
                val strictDns by VpnPrefs.strictTunnelDns.collectAsState()
                val webrtcProtect by VpnPrefs.webrtcProtect.collectAsState()
                val leakShieldCount = listOf(leakProtect, blockIpv6, strictDns, webrtcProtect).count { it }
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(11) },
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (leakShieldCount >= 3) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("🛡", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.leak_protect_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.leak_protect_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Badge("$leakShieldCount/4", if (leakShieldCount >= 3) Good else Amber)
                    }
                }

                val stealthAntiDpi by VpnPrefs.stealthAntiDpi.collectAsState()
                val xorScramble by VpnPrefs.xorScramble.collectAsState()
                val keepAliveHb by VpnPrefs.keepAliveHeartbeat.collectAsState()
                val dohEnabled by VpnPrefs.dohEnabled.collectAsState()
                val stealthCount = listOf(stealthAntiDpi, xorScramble, keepAliveHb, dohEnabled).count { it }
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(12) },
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (stealthCount >= 3) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("🥷", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.stealth_security_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.stealth_anti_dpi_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Badge("$stealthCount/4", if (stealthCount >= 3) Good else Amber)
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (secure) Good.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("🔒", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(if (isFa) "محافظت از صفحه (ضد اسکرین‌شات)" else "Screen Security (FLAG_SECURE)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
                                    FeatureInfoButton(
                                        title = if (isFa) "محافظت از صفحه (FLAG_SECURE)" else "Screen Security (FLAG_SECURE)",
                                        description = if (isFa) "با روشن‌کردن این گزینه، اندروید از گرفتن اسکرین‌شات یا ضبط صفحه در برنامه جلوگیری کرده و پیش‌نمایش برنامه در صفحه برنامه‌های اخیر را پنهان می‌کند." else "Blocks screenshots/screen recording inside the app and hides app previews in Recents."
                                    )
                                }
                                Text(if (isFa) "مخفی‌سازی پیش‌نمایش اپ و مسدودسازی اسکرین‌شات" else "Hide recents preview and block screenshots", color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(
                            checked = secure,
                            onCheckedChange = { v ->
                                secure = v
                                settings.edit().putBoolean("secure", v).apply()
                                context.findActivity()?.let { applySecure(it, v) }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }
            }

            // 3. NETWORK TOOLS (GLOBAL)
            SettingsExpandableSection(
                title = stringResource(R.string.smart_assistant_tools),
                icon = "⚡",
                expanded = expandedSection == 2,
                onToggle = { expandedSection = if (expandedSection == 2) null else 2 }
            ) {

                val dnsIsActive = dnsRunning || (conn.active && dnsInTunnel != null) || dns.mode != DnsMode.OFF
                Surface(modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(4) }, shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, if (dnsIsActive) Good.copy(alpha = 0.5f) else CardBorder)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text("🛡", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.dns_changer_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.help_desc_dns), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(
                            checked = dnsIsActive,
                            onCheckedChange = { onToggleDns() },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }

                Surface(modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(3) }, shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, CardBorder)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text("🌐", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.ip_lookup), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.ip_lookup_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Badge(stringResource(R.string.check), Cyan)
                    }
                }
            }

            // 4. APP BEHAVIOR, APPEARANCE & BACKUP (GLOBAL)
            SettingsExpandableSection(
                title = if (isFa) "رفتار برنامه، ظاهر و پشتیبان‌گیری" else "App Behavior, Appearance & Backup",
                icon = "📱",
                expanded = expandedSection == 3,
                onToggle = { expandedSection = if (expandedSection == 3) null else 3 }
            ) {
                Surface(modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(15) }, shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text("💾", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.backup_restore_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.backup_restore_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Badge(stringResource(R.string.set), Cyan)
                    }
                }

                var currentAppLang by remember { mutableStateOf(LocaleHelper.getLanguage(context)) }
                var showLangMenu by remember { mutableStateOf(false) }
                Surface(modifier = Modifier.fillMaxWidth().clickable { showLangMenu = true }, shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, CardBorder)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text("🌐", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(if (isFa) "زبان برنامه" else "App Language", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(if (isFa) "فارسی / انگلیسی" else "English / Persian", color = Muted, fontSize = 11.sp)
                            }
                        }
                        Box {
                            Badge(stringResource(R.string.lang_current_tag), Cyan)
                            DropdownMenu(expanded = showLangMenu, onDismissRequest = { showLangMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.lang_persian), fontWeight = if (currentAppLang == "fa") FontWeight.Bold else FontWeight.Normal) },
                                    onClick = {
                                        showLangMenu = false
                                        if (currentAppLang != "fa") { currentAppLang = "fa"; LocaleHelper.setLanguage(context, "fa") }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.lang_english), fontWeight = if (currentAppLang == "en") FontWeight.Bold else FontWeight.Normal) },
                                    onClick = {
                                        showLangMenu = false
                                        if (currentAppLang != "en") { currentAppLang = "en"; LocaleHelper.setLanguage(context, "en") }
                                    }
                                )
                            }
                        }
                    }
                }

                val activeSettingTheme by AppThemeManager.currentTheme.collectAsState()
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, CardBorder)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("🎨", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.app_theme_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.app_theme_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppThemeColor.entries.forEach { themeColor ->
                                val palette = AppThemeManager.getPalette(themeColor)
                                val isSelected = activeSettingTheme == themeColor
                                val themeName = when (themeColor) {
                                    AppThemeColor.CYAN -> if (isFa) "فیروزه‌ای" else "Cyan"
                                    AppThemeColor.EMERALD -> if (isFa) "زمردی" else "Emerald"
                                    AppThemeColor.CRIMSON -> if (isFa) "زرشکی" else "Crimson"
                                    AppThemeColor.VIOLET -> if (isFa) "بنفش" else "Violet"
                                }
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        AppThemeManager.save(context, themeColor)
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) palette.primaryAccent.copy(alpha = 0.2f) else CardBg,
                                    border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) palette.primaryAccent else CardBorder)
                                ) {
                                    Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(palette.primaryAccent))
                                        Text(themeName, color = if (isSelected) Color.White else Muted, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }

                val autoConnectLaunch by VpnPrefs.autoConnectOnLaunch.collectAsState()
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, if (autoConnectLaunch) Good.copy(alpha = 0.5f) else CardBorder)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text("🚀", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.auto_connect_launch_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.auto_connect_launch_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(
                            checked = autoConnectLaunch,
                            onCheckedChange = { VpnPrefs.setAutoConnectOnLaunch(context, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    var ignoringBattery by remember { mutableStateOf(runCatching { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }.getOrDefault(false)) }
                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) {
                                ignoringBattery = runCatching { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }.getOrDefault(false)
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val directIntent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                this.data = android.net.Uri.parse("package:${context.packageName}")
                            }
                            if (runCatching { context.startActivity(directIntent) }.isFailure) {
                                runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = Card2,
                        border = BorderStroke(1.dp, if (ignoringBattery) Good.copy(alpha = 0.5f) else Amber.copy(alpha = 0.45f))
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                Text("🔋", fontSize = 20.sp)
                                Column(Modifier.weight(1f)) {
                                    Text(if (isFa) "بهینه‌سازی مصرف باتری" else "Battery Optimization", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(
                                        if (ignoringBattery) stringResource(R.string.battery_opt_granted) else stringResource(R.string.battery_opt_prompt),
                                        color = if (ignoringBattery) Good else Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Badge(if (ignoringBattery) (if (isFa) "بهینه ✓" else "Optimal ✓") else (if (isFa) "تنظیم" else "Fix"), if (ignoringBattery) Good else Amber)
                        }
                    }
                }

                val showNotifSpeed by VpnPrefs.showNotifSpeed.collectAsState()
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Card2, border = BorderStroke(1.dp, if (showNotifSpeed) Good.copy(alpha = 0.5f) else CardBorder)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text("📶", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.notif_speed_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(stringResource(R.string.notif_speed_desc), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(
                            checked = showNotifSpeed,
                            onCheckedChange = { VpnPrefs.setShowNotifSpeed(context, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }
            }
        }

        val versionInfo = remember {
            runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val vName = pInfo.versionName ?: "2.6.0"
                val vCode = if (Build.VERSION.SDK_INT >= 28) pInfo.longVersionCode.toInt() else @Suppress("DEPRECATION") pInfo.versionCode
                vName to vCode
            }.getOrDefault("2.6.0" to 6)
        }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF182235),
            border = BorderStroke(1.dp, Color(0xFF0EA5E9).copy(alpha = 0.35f))
        ) {
            Column(modifier = Modifier.padding(vertical = 10.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (isFa) "سازنده: علی سلطانعلی | نسخه ${versionInfo.first}" else "Developer: Ali Soltanali | v${versionInfo.first}",
                    color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 12.sp
                )
                Text(
                    if (isFa) "طراحی و مهندسی اختصاصی شبکه و امنیت" else "Custom Network & Security Engineering",
                    color = Color(0xFF94A3B8), fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
fun LauncherDockBar(
    selectedTab: Int, // 0 = Apps Grid, 1 = Global Settings
    onTabSelected: (Int) -> Unit
) {
    val context = LocalContext.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    val haptic = LocalHapticFeedback.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = CardBg.copy(alpha = 0.95f),
                border = BorderStroke(1.5.dp, Brush.linearGradient(listOf(Cyan.copy(alpha = 0.6f), Teal.copy(alpha = 0.3f))))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp, horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val tabs = listOf(
                        0 to (if (isFa) "دستیار هوشمند" else "Smart Advisor"),
                        1 to (if (isFa) "وی‌پی‌ان" else "VPN"),
                        2 to (if (isFa) "تنظیمات" else "Settings")
                    )
                    tabs.forEach { (idx, label) ->
                        val selected = selectedTab == idx
                        val tint = if (selected) Cyan else Muted
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onTabSelected(idx)
                                }
                                .padding(vertical = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(if (selected) Cyan.copy(alpha = 0.22f) else Color.Transparent, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 16.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                val icon = when(idx) {
                                    0 -> Icons.Filled.Star
                                    1 -> Icons.Filled.Home
                                    else -> Icons.Filled.Settings
                                }
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = tint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = tint,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
