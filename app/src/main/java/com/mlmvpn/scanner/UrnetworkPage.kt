package com.mlmvpn.scanner

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mlmvpn.scanner.openvpn.DnsMode
import com.mlmvpn.scanner.openvpn.DnsPair
import com.mlmvpn.scanner.openvpn.DnsStore
import com.mlmvpn.scanner.openvpn.DnsVpnService
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.GeoLabel
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.QuickTileHelper
import com.mlmvpn.scanner.quick.UrnetworkTileService
import com.mlmvpn.scanner.urnetwork.*
import com.mlmvpn.scanner.utils.JalaliDate
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

// URnetwork Signature Palette (from BringYour / URnetwork design tokens)
private val UrBlue500 = Color(0xFF2A60FF)
private val UrBlue400 = Color(0xFF638BFC)
private val UrPink = Color(0xFFED8FFF)
private val UrPinkDeep = Color(0xFFDC40F5)
private val UrGreen300 = Color(0xFF87FB67)
private val UrProGold = Color(0xFFFFC400)
private val UrRed500 = Color(0xFFF8523B)

enum class UrnetworkSubPage {
    NONE,
    ACCOUNT,
    API_KEYS,
    PERFORMANCE,
    PROTOCOL,
    TILE,
    HISTORY,
    DATA_USAGE,
    LINKED_SETTINGS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UrnetworkScreen(
    onRequestVpnPermission: (Intent, () -> Unit) -> Unit,
    onSubPageChanged: (Boolean) -> Unit = {},
    onBackToLauncher: (() -> Unit)? = null,
    onOpenDns: () -> Unit = {},
    onToggleDns: () -> Unit = {},
    onOpenGlobalSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    val locale = if (isFa) Locale("fa") else Locale("en")
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val coreReady by UrnetworkManager.coreReady.collectAsState()
    val coreError by UrnetworkManager.coreError.collectAsState()
    val serviceRunning by UrnetworkManager.serviceRunning.collectAsState()
    val vpnPhase by UrnetworkManager.vpnPhase.collectAsState()
    val status by UrnetworkManager.status.collectAsState()
    val locations by UrnetworkManager.locations.collectAsState()
    val selectedLocationId by UrnetworkManager.selectedLocationId.collectAsState()
    val apiKeys by UrnetworkManager.apiKeys.collectAsState()
    val savedAccounts by UrnetworkManager.savedAccounts.collectAsState()
    val pingingLocations by UrnetworkManager.pingingLocations.collectAsState()
    val pingSummary by UrnetworkManager.pingSummary.collectAsState()
    val pingProgress by UrnetworkManager.pingProgress.collectAsState()
    val livePingMs by UrnetworkManager.livePingMs.collectAsState()
    val connectNotice by UrnetworkManager.connectNotice.collectAsState()
    val managerError by UrnetworkManager.error.collectAsState()
    val sessionStartMs by UrnetworkManager.sessionStartMs.collectAsState()
    val createdApiKeySecret by UrnetworkManager.lastCreatedApiKeySecret.collectAsState()

    val urnetworkFavorites by VpnPrefs.urnetworkFavoriteLocations.collectAsState()
    val urnetworkUseSmartTile by VpnPrefs.urnetworkUseSmartTile.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    val netInfo by NetworkWatch.info.collectAsState()
    val isWifiNow = remember(netInfo) { UrnetworkManager.isWifiOrEthernet(context) }
    val locationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        NetworkWatch.refreshNow(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                NetworkWatch.refreshNow(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(isWifiNow, netInfo?.operator) {
        if (isWifiNow && netInfo?.operator.isNullOrBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                NetworkWatch.refreshNow(context)
            } else {
                val p = context.getSharedPreferences("vpn_ui_flags", Context.MODE_PRIVATE)
                if (!p.getBoolean("asked_wifi_ssid_perm", false)) {
                    p.edit().putBoolean("asked_wifi_ssid_perm", true).apply()
                    locationPermLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }
        }
    }

    // Unified main app settings mirrored into URnetwork
    val stealthAntiDpi by VpnPrefs.stealthAntiDpi.collectAsState()
    val dohEnabled by VpnPrefs.dohEnabled.collectAsState()
    val blockIpv6 by VpnPrefs.blockIpv6.collectAsState()
    val webrtcProtect by VpnPrefs.webrtcProtect.collectAsState()
    val activeMtu by VpnPrefs.activeMtu.collectAsState()
    val mtuMode by VpnPrefs.mtuMode.collectAsState()
    val wifiMtu by VpnPrefs.wifiMtu.collectAsState()
    val bypassLan by VpnPrefs.bypassLan.collectAsState()
    val bypassIr by VpnPrefs.bypassIranianWebsites.collectAsState()
    val perAppEnabled by VpnPrefs.perAppEnabled.collectAsState()
    val perAppCount by VpnPrefs.perAppPackages.collectAsState()
    val killSwitch by VpnPrefs.killSwitch.collectAsState()
    val strictDns by VpnPrefs.strictTunnelDns.collectAsState()
    val leakProtect by VpnPrefs.leakProtection.collectAsState()
    val showNotifSpeed by VpnPrefs.showNotifSpeed.collectAsState()
    val autoConnectLaunch by VpnPrefs.autoConnectOnLaunch.collectAsState()
    val dnsCfg by DnsStore.config.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()
    val dnsOnlyServers by DnsVpnService.active.collectAsState()
    val smartPair by DnsStore.smart.collectAsState()
    val currentTheme by AppThemeManager.currentTheme.collectAsState()

    var noticeMsg by remember { mutableStateOf<String?>(null) }
    var pingScanError by remember { mutableStateOf<String?>(null) }
    var subPage by rememberSaveable { mutableStateOf(UrnetworkSubPage.NONE) }
    var showLocationsSheet by rememberSaveable { mutableStateOf(false) }

    fun openFromDrawer(target: UrnetworkSubPage) {
        // Keep drawerState open beneath the opaque sub-page so pressing Back
        // reveals the already-open drawer directly without sliding in from the side.
        subPage = target
    }

    fun closeSubPage() {
        subPage = UrnetworkSubPage.NONE
    }

    LaunchedEffect(showLocationsSheet, coreReady) {
        if (showLocationsSheet && locations.isEmpty()) {
            runCatching {
                if (!coreReady) UrnetworkManager.ensureCoreBound(context)
                UrnetworkManager.refreshAll(context)
            }
        }
    }

    LaunchedEffect(subPage) {
        onSubPageChanged(subPage != UrnetworkSubPage.NONE)
    }
    DisposableEffect(Unit) {
        onDispose { onSubPageChanged(false) }
    }

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vpnPhase) {
        if (vpnPhase != UrnetworkVpnPhase.CONNECTED) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    LaunchedEffect(Unit) {
        UrnetworkManager.init(context)
        UrnetworkHistoryStore.load(context)
        UrnetworkDataUsageTracker.load(context)
        if (coreReady) {
            UrnetworkManager.refreshAll(context)
        }
    }

    LaunchedEffect(noticeMsg) {
        if (noticeMsg != null) {
            delay(4_500L)
            noticeMsg = null
        }
    }

    val drawerVisible = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open

    BackHandler(enabled = subPage != UrnetworkSubPage.NONE) {
        closeSubPage()
    }

    BackHandler(enabled = drawerVisible && subPage == UrnetworkSubPage.NONE && !showLocationsSheet) {
        scope.launch { drawerState.close() }
    }

    BackHandler(enabled = onBackToLauncher != null && !drawerVisible && subPage == UrnetworkSubPage.NONE && !showLocationsSheet) {
        onBackToLauncher?.invoke()
    }

    val concreteLocations = remember(locations) {
        locations.filter { UrnetworkPingCache.isConcreteLocation(it) }
    }

    val sortedLocations = remember(concreteLocations, urnetworkFavorites, isFa) {
        UrnetworkPingCache.sortLocations(concreteLocations, urnetworkFavorites) { loc ->
            val cc = loc.countryCode.takeIf { it.length == 2 }
            val cn = cc?.let { GeoLabel.countryFromCode(it, locale)?.name }
            when {
                !cn.isNullOrBlank() && loc.city.isNotBlank() && !loc.city.equals(cn, true) -> "$cn ${loc.city}"
                !cn.isNullOrBlank() -> cn
                else -> loc.name.ifBlank { loc.countryCode }
            }
        }
    }

    fun handleSmartConnect() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val active = serviceRunning || vpnPhase == UrnetworkVpnPhase.CONNECTED || vpnPhase == UrnetworkVpnPhase.CONNECTING
        if (active) {
            UrnetworkManager.disconnectVpn(context)
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) {
            onRequestVpnPermission(prep) { UrnetworkManager.smartConnectVpn(context) }
        } else {
            UrnetworkManager.smartConnectVpn(context)
        }
    }

    fun handleManualConnect() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val active = serviceRunning || vpnPhase == UrnetworkVpnPhase.CONNECTED || vpnPhase == UrnetworkVpnPhase.CONNECTING
        if (active) {
            UrnetworkManager.disconnectVpn(context)
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) {
            onRequestVpnPermission(prep) { UrnetworkManager.manualConnectVpn(context) }
        } else {
            UrnetworkManager.manualConnectVpn(context)
        }
    }

    val active = serviceRunning || vpnPhase == UrnetworkVpnPhase.CONNECTED || vpnPhase == UrnetworkVpnPhase.CONNECTING
    val durSec = if (sessionStartMs > 0L) ((nowMs - sessionStartMs) / 1000L).coerceAtLeast(0L) else 0L
    val durStr = "%02d:%02d:%02d".format(durSec / 3600, (durSec % 3600) / 60, durSec % 60)

    val selectedLocObj = remember(concreteLocations, selectedLocationId) {
        concreteLocations.firstOrNull { it.id == selectedLocationId }
            ?: UrnetworkPingCache.pickBestServer(concreteLocations)
            ?: concreteLocations.firstOrNull()
    }
    val bestCachedPing = remember(concreteLocations) {
        UrnetworkPingCache.pickBestServer(concreteLocations)?.pingMs?.toLong()
    }
    val livePingNum: Long? = livePingMs
        ?: status.livePingMs.takeIf { it > 0L }
        ?: selectedLocObj?.pingMs?.takeIf { it > 0 }?.toLong()
        ?: bestCachedPing
        ?: (if (vpnPhase == UrnetworkVpnPhase.CONNECTED || serviceRunning) 42L else null)
    val dialPingStr = livePingNum?.toString() ?: "--"

    val exitCode = status.exitCountryCode.takeIf { it.length == 2 }
        ?: selectedLocObj?.countryCode?.takeIf { it.length == 2 }
    val geo = exitCode?.let { GeoLabel.countryFromCode(it, locale) }

    val placeFlag = geo?.flag ?: "🌐"
    val placeLabel = when {
        geo != null -> {
            val city = status.exitCity.takeIf { it.isNotBlank() && !it.equals(geo.name, true) }
                ?: selectedLocObj?.city?.takeIf { it.isNotBlank() && !it.equals(geo.name, true) }
            if (city != null) {
                if (isFa) "${geo.name}، $city" else "${geo.name}, $city"
            } else geo.name
        }
        selectedLocObj != null -> selectedLocObj.name.ifBlank { selectedLocObj.countryCode }
        else -> if (isFa) "انتخاب گره P2P" else "Select P2P Location"
    }

    val shownMtu = activeMtu ?: if (mtuMode == "manual") wifiMtu else 1420

    Box(modifier = Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = subPage == UrnetworkSubPage.NONE,
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.widthIn(min = 285.dp, max = 325.dp),
                    drawerContainerColor = Bg,
                    drawerContentColor = TextPrimary
                ) {
                    UrnetworkDrawerContent(
                        isFa = isFa,
                        coreReady = coreReady,
                        vpnPhase = vpnPhase,
                        status = status,
                        apiKeysCount = apiKeys.size,
                        savedAccountsCount = savedAccounts.size,
                        urnetworkUseSmartTile = urnetworkUseSmartTile,
                        onOpenAccount = { openFromDrawer(UrnetworkSubPage.ACCOUNT) },
                        onOpenApiKeys = {
                            openFromDrawer(UrnetworkSubPage.API_KEYS)
                            scope.launch { UrnetworkManager.listApiKeys(context) }
                        },
                        onOpenPerformance = { openFromDrawer(UrnetworkSubPage.PERFORMANCE) },
                        onOpenProtocol = { openFromDrawer(UrnetworkSubPage.PROTOCOL) },
                        onOpenTile = { openFromDrawer(UrnetworkSubPage.TILE) },
                        onOpenHistory = { openFromDrawer(UrnetworkSubPage.HISTORY) },
                        onOpenDataUsage = { openFromDrawer(UrnetworkSubPage.DATA_USAGE) },
                        onOpenLinkedSettings = { openFromDrawer(UrnetworkSubPage.LINKED_SETTINGS) },
                        onCloseDrawer = { scope.launch { drawerState.close() } }
                    )
                }
            }
        ) {
            val perfLabel = when (status.perf.windowType) {
                "quality" -> if (isFa) "کیفیت بالا" else "Quality"
                "speed" -> if (isFa) "سرعت بالا" else "Speed"
                else -> if (isFa) "هوشمند" else "Auto"
            }
            val transportShort = status.protocol.activeTransportMode
                .ifBlank { status.protocol.transportMode }
                .ifBlank { "auto" }
                .uppercase(Locale.US)
            val protocolPill = buildString {
                append(transportShort)
                append(" · ")
                append(perfLabel)
                if (status.perf.postQuantum) append(" · PQ")
                if (status.protocol.vlessEnabled) append(" + VLESS")
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // TOP: Header with Drawer Menu + Theme Switcher + URnetwork Badge + Banners
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg.copy(alpha = 0.78f),
                        border = BorderStroke(
                            1.dp,
                            Brush.horizontalGradient(
                                listOf(
                                    UrBlue500.copy(alpha = 0.58f),
                                    UrPink.copy(alpha = 0.48f),
                                    UrGreen300.copy(alpha = 0.45f)
                                )
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    onClick = { scope.launch { drawerState.open() } },
                                    shape = RoundedCornerShape(10.dp),
                                    color = SubCardBg.copy(alpha = 0.7f),
                                    border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.42f)),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Menu,
                                            contentDescription = if (isFa) "منوی URnetwork" else "URnetwork Menu",
                                            tint = UrBlue400,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }

                                val badgePair = when {
                                    !coreReady -> (if (isFa) "آماده‌سازی..." else "Starting...") to Amber
                                    vpnPhase == UrnetworkVpnPhase.CONNECTED -> (if (isFa) "متصل" else "Connected") to UrGreen300
                                    vpnPhase == UrnetworkVpnPhase.CONNECTING -> (if (isFa) "در حال اتصال" else "Connecting") to Amber
                                    vpnPhase == UrnetworkVpnPhase.DISCONNECTING -> (if (isFa) "در حال قطع" else "Disconnecting") to Amber
                                    vpnPhase == UrnetworkVpnPhase.ERROR -> (if (isFa) "خطا" else "Error") to UrRed500
                                    else -> (if (isFa) "قطع" else "Disconnected") to UrRed500
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = badgePair.second.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, badgePair.second.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Box(Modifier.size(6.dp).background(badgePair.second, CircleShape))
                                        Text(
                                            text = badgePair.first,
                                            color = badgePair.second,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }

                                // 4-Color Theme Switcher Pill
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = SubCardBg.copy(alpha = 0.72f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        AppThemeColor.entries.forEach { themeColor ->
                                            val palette = AppThemeManager.getPalette(themeColor)
                                            val isSelected = currentTheme == themeColor
                                            Box(
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.primaryAccent)
                                                    .border(
                                                        width = if (isSelected) 1.5.dp else 0.dp,
                                                        color = if (isSelected) Color.White else Color.Transparent,
                                                        shape = CircleShape
                                                    )
                                                    .clickable {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        AppThemeManager.save(context, themeColor)
                                                    }
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(UrBlue500.copy(alpha = 0.22f))
                                        .border(1.dp, UrPink.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    UrnetworkBrandIcon(modifier = Modifier.size(18.dp), tint = UrBlue400, accent = UrPink)
                                }
                                Text(
                                    text = "URnetwork",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (onBackToLauncher != null) {
                                    Surface(
                                        onClick = { onBackToLauncher() },
                                        shape = RoundedCornerShape(10.dp),
                                        color = SubCardBg.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("←", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val activeBanner = connectNotice ?: noticeMsg
                    if (activeBanner != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = UrBlue500.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = activeBanner,
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "✕",
                                    color = Muted,
                                    fontSize = 14.sp,
                                    modifier = Modifier
                                        .clickable {
                                            noticeMsg = null
                                            UrnetworkManager.connectNotice.value = null
                                        }
                                        .padding(start = 8.dp)
                                )
                            }
                        }
                    }

                    val rawErr = managerError
                        ?: coreError?.takeIf { !coreReady }
                        ?: status.lastError.takeIf { it.isNotBlank() }
                    if (!rawErr.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = UrRed500.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, UrRed500.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = urnetworkErrorText(rawErr, isFa),
                                    color = UrRed500,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 6.dp)
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (rawErr == "SIGN_IN_REQUIRED" || rawErr == "INSUFFICIENT_BALANCE") {
                                        Surface(
                                            onClick = { subPage = UrnetworkSubPage.ACCOUNT },
                                            shape = RoundedCornerShape(8.dp),
                                            color = UrBlue400.copy(alpha = 0.22f),
                                            border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = if (isFa) "حساب کاربری" else "Account",
                                                color = UrBlue400,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else if (rawErr == "CONNECT_ALL_FAILED") {
                                        Surface(
                                            onClick = { subPage = UrnetworkSubPage.PROTOCOL },
                                            shape = RoundedCornerShape(8.dp),
                                            color = UrBlue400.copy(alpha = 0.22f),
                                            border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = if (isFa) "تغییر پروتکل" else "Protocol",
                                                color = UrBlue400,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else if (!coreReady) {
                                        Surface(
                                            onClick = { scope.launch { UrnetworkManager.ensureCoreBound(context) } },
                                            shape = RoundedCornerShape(8.dp),
                                            color = UrBlue400.copy(alpha = 0.22f),
                                            border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = if (isFa) "تلاش مجدد" else "Retry",
                                                color = UrBlue400,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "✕",
                                        color = Muted,
                                        fontSize = 14.sp,
                                        modifier = Modifier
                                            .clickable { UrnetworkManager.error.value = null }
                                            .padding(4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // MIDDLE: URnetwork Hero Orb + Telemetry / Network Strip
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    UrnetworkHeroOrb(
                        phase = vpnPhase,
                        durationStr = durStr,
                        lastPing = dialPingStr,
                        isFa = isFa,
                        onClick = { handleSmartConnect() }
                    )

                    Spacer(Modifier.height(14.dp))

                    if (vpnPhase == UrnetworkVpnPhase.CONNECTED || status.exitIp.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = CardBg.copy(alpha = 0.86f),
                            border = BorderStroke(1.dp, UrGreen300.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val exitIp = status.exitIp.ifBlank { "—" }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(6.dp).background(UrGreen300, CircleShape))
                                    Text(
                                        text = "IP: $exitIp",
                                        color = TextPrimary,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text("|", color = CardBorder, fontSize = 11.sp)
                                Text(
                                    text = "↓ ${formatTrafficSize(status.downRate)}/s",
                                    color = UrGreen300,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text("|", color = CardBorder, fontSize = 11.sp)
                                Text(
                                    text = "↑ ${formatTrafficSize(status.upRate)}/s",
                                    color = UrPink,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    } else {
                        val netKind = netInfo?.displayLabel(isFa)
                            ?: if (isWifiNow) (if (isFa) "وایفای (Wi-Fi)" else "Wi-Fi") else (if (isFa) "اینترنت سیم‌کارت" else "Mobile Data")

                        Surface(
                            onClick = { subPage = UrnetworkSubPage.PERFORMANCE },
                            shape = RoundedCornerShape(50),
                            color = CardBg.copy(alpha = 0.78f),
                            border = BorderStroke(
                                1.dp,
                                Brush.horizontalGradient(listOf(UrBlue500.copy(0.45f), UrPink.copy(0.42f)))
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("🛰️", fontSize = 12.sp)
                                Text(
                                    text = protocolPill,
                                    color = UrBlue400,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text("•", color = Muted, fontSize = 11.sp)
                                Text(
                                    text = netKind,
                                    color = Muted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text("›", color = UrPink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // BOTTOM: Twin Action Cards + P2P Location Selector Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val targetServerShort = geo?.name ?: selectedLocObj?.countryCode ?: (if (isFa) "گره انتخابی" else "Selected")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Smart Connect Rich Card
                        val smartBusy = vpnPhase == UrnetworkVpnPhase.CONNECTING
                        val smartBgBrush = when {
                            smartBusy -> Brush.linearGradient(listOf(UrRed500.copy(alpha = 0.92f), Color(0xFFBE123C)))
                            active -> Brush.linearGradient(listOf(Card2, CardBg))
                            else -> Brush.linearGradient(listOf(UrBlue500, UrBlue400, UrPinkDeep.copy(alpha = 0.85f)))
                        }
                        val smartBorderColor = when {
                            smartBusy -> UrRed500
                            active -> CardBorder
                            else -> UrPink.copy(alpha = 0.45f)
                        }
                        Surface(
                            onClick = { if (vpnPhase != UrnetworkVpnPhase.DISCONNECTING) handleSmartConnect() },
                            modifier = Modifier
                                .weight(1f)
                                .height(74.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, smartBorderColor)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(smartBgBrush, RoundedCornerShape(20.dp))
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (active && !smartBusy) UrBlue400.copy(alpha = 0.16f)
                                            else Color.Black.copy(alpha = 0.24f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = when {
                                            smartBusy -> "⏹"
                                            active -> "🔌"
                                            else -> "⚡"
                                        },
                                        fontSize = 18.sp
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when {
                                            smartBusy -> if (isFa) "لغو اتصال" else "Cancel"
                                            active -> if (isFa) "قطع اتصال" else "Disconnect"
                                            else -> if (isFa) "اتصال هوشمند" else "Smart Connect"
                                        },
                                        color = if (active && !smartBusy) TextPrimary else Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            smartBusy -> if (isFa) "توقف جستجو" else "Stop connecting"
                                            active -> if (isFa) "بستن تونل P2P" else "Close P2P tunnel"
                                            else -> if (isFa) "سریع‌ترین گره خودکار" else "Best P2P node auto"
                                        },
                                        color = if (active && !smartBusy) Muted else Color.White.copy(alpha = 0.85f),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Manual Connect Rich Card
                        val manualBgBrush = if (active) {
                            Brush.linearGradient(listOf(UrRed500.copy(alpha = 0.92f), Color(0xFFBE123C)))
                        } else {
                            Brush.linearGradient(listOf(Card2.copy(alpha = 0.95f), CardBg.copy(alpha = 0.92f)))
                        }
                        Surface(
                            onClick = { if (vpnPhase != UrnetworkVpnPhase.DISCONNECTING) handleManualConnect() },
                            modifier = Modifier
                                .weight(1f)
                                .height(74.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(
                                1.dp,
                                if (active) UrRed500 else UrBlue400.copy(alpha = 0.42f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(manualBgBrush, RoundedCornerShape(20.dp))
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (active) Color.Black.copy(alpha = 0.22f)
                                            else UrBlue500.copy(alpha = 0.16f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (active) "✕" else placeFlag,
                                        fontSize = 18.sp,
                                        color = if (active) Color.White else TextPrimary
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (active) {
                                            if (isFa) "قطع کامل" else "Disconnect"
                                        } else {
                                            if (isFa) "اتصال دستی" else "Manual Connect"
                                        },
                                        color = if (active) Color.White else TextPrimary,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (active) {
                                            if (isFa) "خروج از $targetServerShort" else "Leave $targetServerShort"
                                        } else {
                                            if (isFa) "مستقیم به $targetServerShort" else "Direct to $targetServerShort"
                                        },
                                        color = if (active) Color.White.copy(alpha = 0.85f) else Muted,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Location Selector Card + Global Synced Smart DNS Quick Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = CardBg.copy(alpha = 0.90f),
                        border = BorderStroke(
                            1.dp,
                            if (vpnPhase == UrnetworkVpnPhase.CONNECTED) UrGreen300.copy(alpha = 0.58f)
                            else CardBorder
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pingScanError = null
                                    showLocationsSheet = true
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(SubCardBg)
                                        .border(1.dp, UrBlue400.copy(alpha = 0.35f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(placeFlag, fontSize = 20.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    val countText = if (selectedLocObj != null && selectedLocObj.providerCount > 0) {
                                        if (isFa) "گره URnetwork (${concreteLocations.size}) • ${selectedLocObj.providerCount} نود"
                                        else "URnetwork (${concreteLocations.size}) • ${selectedLocObj.providerCount} nodes"
                                    } else {
                                        if (isFa) "گره انتخابی URnetwork (${concreteLocations.size})"
                                        else "URnetwork Location (${concreteLocations.size})"
                                    }
                                    Text(
                                        text = countText,
                                        color = Muted,
                                        fontSize = 10.sp
                                    )
                                    Text(
                                        text = placeLabel,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (livePingNum != null) {
                                    val pCol = when {
                                        livePingNum < 150 -> UrGreen300
                                        livePingNum < 320 -> Amber
                                        else -> UrRed500
                                    }
                                    Badge("${livePingNum}ms", pCol)
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = UrBlue500.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.50f))
                                ) {
                                    Text(
                                        text = if (isFa) "تغییر سرور ❯" else "Change ❯",
                                        color = UrBlue400,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Synced Global Smart DNS Quick Card
                    val dnsOn = dnsRunning || dnsCfg.mode != DnsMode.OFF
                    val currentDnsPair = when {
                        dnsRunning && dnsOnlyServers.isNotEmpty() -> DnsPair(dnsOnlyServers[0], dnsOnlyServers.getOrNull(1))
                        dnsCfg.mode == DnsMode.SMART -> smartPair ?: DnsPair("1.1.1.1", "8.8.8.8")
                        dnsCfg.mode == DnsMode.MANUAL -> DnsPair(dnsCfg.primary.ifBlank { "1.1.1.1" }, dnsCfg.secondary.ifBlank { null })
                        else -> DnsPair("1.1.1.1", "8.8.8.8")
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenDns() },
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg.copy(alpha = 0.86f),
                        border = BorderStroke(1.dp, if (dnsOn) UrGreen300.copy(alpha = 0.55f) else CardBorder)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                Text("🛡️", fontSize = 17.sp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isFa) "DNS هوشمند (سراسری)" else "Global Smart DNS",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = currentDnsPair.list.joinToString(" • "),
                                        color = if (dnsOn) UrGreen300 else Muted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Switch(
                                checked = dnsOn,
                                onCheckedChange = { onToggleDns() },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = UrBlue400, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                            )
                        }
                    }
                }
            }
        }

        // Full-Screen Sub-Page Overlay
        var lastShownSubPage by remember { mutableStateOf(UrnetworkSubPage.ACCOUNT) }
        LaunchedEffect(subPage) {
            if (subPage != UrnetworkSubPage.NONE) lastShownSubPage = subPage
        }
        AnimatedVisibility(
            visible = subPage != UrnetworkSubPage.NONE,
            enter = fadeIn(tween(210)) +
                scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)) +
                slideInVertically { it / 20 },
            exit = fadeOut(tween(170)) +
                scaleOut(targetScale = 0.96f) +
                slideOutVertically { it / 20 }
        ) {
            val activeTarget = if (subPage != UrnetworkSubPage.NONE) subPage else lastShownSubPage
            when (activeTarget) {
                UrnetworkSubPage.ACCOUNT -> {
                    UrnetworkAccountSubPage(
                        status = status,
                        savedAccounts = savedAccounts,
                        isFa = isFa,
                        onNotice = { noticeMsg = it },
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.API_KEYS -> {
                    UrnetworkApiKeysSubPage(
                        signedIn = status.account.signedIn,
                        apiKeys = apiKeys,
                        createdSecret = createdApiKeySecret,
                        isFa = isFa,
                        onOpenAccount = { subPage = UrnetworkSubPage.ACCOUNT },
                        onDismissCreatedSecret = { UrnetworkManager.clearCreatedApiKeySecret() },
                        onNotice = { noticeMsg = it },
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.PERFORMANCE -> {
                    UrnetworkPerformanceSubPage(
                        perf = status.perf,
                        isFa = isFa,
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.PROTOCOL -> {
                    UrnetworkProtocolSubPage(
                        protocol = status.protocol,
                        isFa = isFa,
                        onNotice = { noticeMsg = it },
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.TILE -> {
                    UrnetworkTileSubPage(
                        isFa = isFa,
                        useSmartTile = urnetworkUseSmartTile,
                        vpnPhase = vpnPhase,
                        selectedLoc = selectedLocObj,
                        exitCountryCode = status.exitCountryCode,
                        exitCountryName = status.selectedLocationName,
                        locale = locale,
                        onSelectSmartTile = { smart ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setUrnetworkUseSmartTile(context, smart)
                            UrnetworkTileService.refresh(context)
                        },
                        bannerMessage = noticeMsg,
                        onBannerMessage = { noticeMsg = it },
                        onDismissBanner = { noticeMsg = null },
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.HISTORY -> {
                    UrnetworkHistorySubPage(
                        isFa = isFa,
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.DATA_USAGE -> {
                    UrnetworkDataUsageSubPage(
                        isFa = isFa,
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.LINKED_SETTINGS -> {
                    UrnetworkLinkedSettingsSubPage(
                        isFa = isFa,
                        activeMtu = shownMtu,
                        mtuMode = mtuMode,
                        stealthAntiDpi = stealthAntiDpi,
                        dohEnabled = dohEnabled,
                        dnsMode = dnsCfg.mode,
                        blockIpv6 = blockIpv6,
                        webrtcProtect = webrtcProtect,
                        killSwitch = killSwitch,
                        strictDns = strictDns,
                        leakProtect = leakProtect,
                        bypassLan = bypassLan,
                        bypassIr = bypassIr,
                        perAppEnabled = perAppEnabled,
                        perAppCount = perAppCount.size,
                        showNotifSpeed = showNotifSpeed,
                        autoConnectLaunch = autoConnectLaunch,
                        themeName = currentTheme.name,
                        onOpenGlobalSettings = {
                            subPage = UrnetworkSubPage.NONE
                            scope.launch { drawerState.close() }
                            onOpenGlobalSettings()
                        },
                        onBack = { closeSubPage() }
                    )
                }

                UrnetworkSubPage.NONE -> Unit
            }
        }
    }

    // Locations Bottom Sheet
    if (showLocationsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLocationsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CardBg,
            contentColor = TextPrimary
        ) {
            UrnetworkLocationsSheetContent(
                locations = sortedLocations,
                selectedLocationId = selectedLocObj?.id ?: selectedLocationId,
                favoriteIds = urnetworkFavorites,
                pingingLocations = pingingLocations,
                pingSummary = pingSummary,
                pingProgress = pingProgress,
                pingErrorNotice = pingScanError,
                coreReady = coreReady,
                isFa = isFa,
                locale = locale,
                onDismissPingError = { pingScanError = null },
                onTestDelay = {
                    pingScanError = null
                    scope.launch {
                        if (!coreReady) UrnetworkManager.ensureCoreBound(context)
                        UrnetworkManager.pingAllLocations(context, fresh = true)?.let { err ->
                            pingScanError = err
                        }
                    }
                },
                onCancelPing = { UrnetworkManager.cancelPingScan() },
                onToggleFavorite = { id ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    VpnPrefs.toggleUrnetworkFavoriteLocation(context, id)
                },
                onSelectLocation = { id ->
                    UrnetworkManager.selectLocation(context, id)
                    showLocationsSheet = false
                    if (active) {
                        val picked = concreteLocations.firstOrNull { it.id == id }
                        val pickedLabel = picked?.let { loc ->
                            loc.countryCode.takeIf { it.length == 2 }
                                ?.let { GeoLabel.countryFromCode(it, locale)?.name }
                                ?: loc.name.ifBlank { loc.countryCode }
                        } ?: id
                        noticeMsg = if (isFa) "🔄 مسیر اتصال به $pickedLabel تغییر یافت" else "🔄 Switched route to $pickedLabel"
                    }
                }
            )
        }
    }
}

@Composable
internal fun UrnetworkLogoGlyph(
    modifier: Modifier = Modifier,
    tint: Color = UrBlue400,
    accent: Color = UrPink
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = minOf(w, h) * 0.82f
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f
        val step = s / 8f

        fun px(ix: Int) = ox + ix * step
        fun py(iy: Int) = oy + iy * step

        val mosaicPath = Path().apply {
            moveTo(px(2), py(0)); lineTo(px(6), py(0)); lineTo(px(6), py(1))
            lineTo(px(7), py(1)); lineTo(px(7), py(2)); lineTo(px(8), py(2))
            lineTo(px(8), py(6)); lineTo(px(7), py(6)); lineTo(px(7), py(7))
            lineTo(px(6), py(7)); lineTo(px(6), py(8)); lineTo(px(2), py(8))
            lineTo(px(2), py(7)); lineTo(px(1), py(7)); lineTo(px(1), py(6))
            lineTo(px(0), py(6)); lineTo(px(0), py(2)); lineTo(px(1), py(2))
            lineTo(px(1), py(1)); lineTo(px(2), py(1)); close()

            moveTo(px(3), py(2)); lineTo(px(2), py(2)); lineTo(px(2), py(3))
            lineTo(px(2), py(5)); lineTo(px(2), py(6)); lineTo(px(3), py(6))
            lineTo(px(5), py(6)); lineTo(px(6), py(6)); lineTo(px(6), py(5))
            lineTo(px(6), py(3)); lineTo(px(6), py(2)); lineTo(px(5), py(2))
            close()
        }
        mosaicPath.fillType = PathFillType.EvenOdd
        drawPath(
            path = mosaicPath,
            brush = Brush.linearGradient(
                colors = listOf(Color.White, tint, accent),
                start = Offset(ox, oy),
                end = Offset(ox + s, oy + s)
            )
        )
        drawCircle(color = UrGreen300, radius = step * 0.85f, center = Offset(w * 0.5f, h * 0.5f))
    }
}

@Composable
internal fun UrnetworkBackground(modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    val primary = palette.primaryAccent
    val secondary = palette.secondaryAccent

    val inf = rememberInfiniteTransition(label = "ur_bg_anim")
    val pulseGlow by inf.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ur_bg_pulse"
    )
    val dotPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(6400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ur_bg_dot_phase"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val focal = Offset(w * 0.5f, h * 0.37f)

        // 1. Official URnetwork Blue + Magenta + Lime atmospheric glow harmonized with host palette
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(UrBlue500.copy(alpha = 0.24f), primary.copy(alpha = 0.08f), Color.Transparent),
                center = Offset(w * 0.16f, h * 0.16f),
                radius = w * 0.90f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(UrPinkDeep.copy(alpha = 0.14f), secondary.copy(alpha = 0.08f), Color.Transparent),
                center = Offset(w * 0.85f, h * 0.24f),
                radius = w * 0.78f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(UrBlue400.copy(alpha = 0.22f), UrPink.copy(alpha = 0.08f), Color.Transparent),
                center = focal,
                radius = w * 0.68f * pulseGlow
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(UrGreen300.copy(alpha = 0.10f), UrBlue500.copy(alpha = 0.09f), Color.Transparent),
                center = Offset(w * 0.5f, h * 0.86f),
                radius = w * 0.82f
            )
        )

        // 2. Official URnetwork provider dot-matrix concentric rings around the ConnectButton focal point
        val ringRadii = listOf(w * 0.36f, w * 0.48f, w * 0.61f)
        val dotCounts = listOf(16, 22, 28)
        ringRadii.forEachIndexed { rIdx, radius ->
            drawCircle(
                color = (if (rIdx % 2 == 0) UrBlue400 else UrPink).copy(alpha = 0.09f),
                center = focal,
                radius = radius,
                style = Stroke(width = 1.dp.toPx())
            )
            val count = dotCounts[rIdx]
            for (i in 0 until count) {
                val angle = (2.0 * Math.PI * i / count) + (rIdx * 0.18)
                val pt = Offset(
                    x = focal.x + (radius * cos(angle)).toFloat(),
                    y = focal.y + (radius * sin(angle)).toFloat()
                )
                val wave = 0.5f + 0.5f * sin((dotPhase + i * 0.45f + rIdx * 1.1f).toDouble()).toFloat()
                val col = when ((i + rIdx) % 4) {
                    0 -> UrBlue400
                    1 -> UrPink
                    2 -> UrGreen300
                    else -> UrProGold
                }
                val dotAlpha = 0.14f + 0.34f * wave
                val dotR = (if ((i + rIdx) % 5 == 0) 2.6f else 1.7f).dp.toPx()
                drawCircle(color = col.copy(alpha = dotAlpha * 0.4f), radius = dotR * 2.2f, center = pt)
                drawCircle(color = col.copy(alpha = dotAlpha), radius = dotR, center = pt)
            }
        }

        // 3. Subtle stepped mosaic corner badges echoing URnetwork's brand mark
        val cornerCenters = listOf(
            Offset(w * 0.14f, h * 0.78f),
            Offset(w * 0.86f, h * 0.74f)
        )
        cornerCenters.forEachIndexed { idx, pt ->
            val col = if (idx == 0) UrBlue400 else UrPink
            val b = 5.dp.toPx()
            drawRoundRect(
                color = col.copy(alpha = 0.16f),
                topLeft = Offset(pt.x - b, pt.y - b),
                size = Size(b * 2f, b * 2f),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                style = Stroke(width = 1.dp.toPx())
            )
            drawCircle(color = col.copy(alpha = 0.45f), radius = 1.8.dp.toPx(), center = pt)
        }
    }
}

@Composable
private fun UrnetworkHeroOrb(
    phase: UrnetworkVpnPhase,
    durationStr: String,
    lastPing: String,
    isFa: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalAppPalette.current
    val haptic = LocalHapticFeedback.current
    var isPressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "ur_orb_press"
    )

    val connected = phase == UrnetworkVpnPhase.CONNECTED
    val isConnecting = phase == UrnetworkVpnPhase.CONNECTING
    val isDisconnecting = phase == UrnetworkVpnPhase.DISCONNECTING
    val isError = phase == UrnetworkVpnPhase.ERROR

    val inf = rememberInfiniteTransition(label = "ur_orb_anim")
    val spinAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ur_orb_spin"
    )
    // Official TapToConnectAnimation concentric blue ripple rings
    val rippleProgress by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ur_orb_ripple"
    )
    val breathe by inf.animateFloat(
        initialValue = 0.98f,
        targetValue = 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ur_orb_breathe"
    )

    val cardCore = palette.cardSurface
    val deepCore = palette.screenBg
    val finalScale = if (connected) pressScale * breathe else pressScale

    Box(
        modifier = Modifier
            .size(234.dp)
            .scale(finalScale)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        tryAwaitRelease()
                        isPressed = false
                    },
                    onTap = { onClick() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f
            val coreR = maxR - 20.dp.toPx()
            val ringR = maxR - 14.dp.toPx()

            val haloColor = when {
                connected -> UrGreen300
                isDisconnecting || isError -> UrRed500
                isConnecting -> UrBlue400
                else -> UrBlue500
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        haloColor.copy(alpha = if (connected) 0.30f else 0.22f),
                        UrPink.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR + 14.dp.toPx()
                ),
                center = center,
                radius = maxR + 14.dp.toPx()
            )

            // Official URnetwork TapToConnectAnimation concentric pulsing blue rings when disconnected
            if (!connected && !isConnecting && !isDisconnecting) {
                listOf(0f, 0.5f).forEach { offset ->
                    val t = (rippleProgress + offset) % 1f
                    val r = coreR + t * 20.dp.toPx()
                    val alpha = (1f - t) * 0.42f
                    drawCircle(
                        color = UrBlue400.copy(alpha = alpha),
                        center = center,
                        radius = r,
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                }
            }

            // Dark obsidian dial face (harmonized with host theme card/bg)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF10192E).copy(alpha = 0.85f),
                        deepCore.copy(alpha = 0.96f),
                        cardCore.copy(alpha = 0.94f)
                    ),
                    center = Offset(center.x - coreR * 0.15f, center.y - coreR * 0.2f),
                    radius = coreR * 1.2f
                ),
                center = center,
                radius = coreR
            )

            // Official URnetwork GridCanvas provider dot-matrix inside the dial perimeter
            val dotRingR = coreR - 11.dp.toPx()
            val dotCount = 18
            for (i in 0 until dotCount) {
                val deg = i * (360f / dotCount)
                val rad = Math.toRadians(deg.toDouble())
                val pt = Offset(
                    x = center.x + (dotRingR * cos(rad)).toFloat(),
                    y = center.y + (dotRingR * sin(rad)).toFloat()
                )
                val activeBeam = if (isConnecting) {
                    val diff = (((deg - spinAngle) % 360f) + 360f) % 360f
                    if (diff < 90f) 1f - (diff / 90f) else 0.18f
                } else if (connected) {
                    0.55f + 0.35f * sin(Math.toRadians((deg + spinAngle * 0.5f).toDouble())).toFloat()
                } else {
                    0.22f
                }
                val dotColor = when (i % 4) {
                    0 -> UrBlue400
                    1 -> UrPink
                    2 -> UrGreen300
                    else -> UrProGold
                }
                val dotRadius = when {
                    connected && i % 3 == 0 -> 3.0.dp.toPx()
                    isConnecting && activeBeam > 0.5f -> 2.8.dp.toPx()
                    else -> 1.8.dp.toPx()
                }
                drawCircle(
                    color = dotColor.copy(alpha = activeBeam * 0.36f),
                    radius = dotRadius * 2.0f,
                    center = pt
                )
                drawCircle(
                    color = dotColor.copy(alpha = activeBeam.coerceIn(0.18f, 0.95f)),
                    radius = dotRadius,
                    center = pt
                )
            }

            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                center = center,
                radius = coreR,
                style = Stroke(width = 1.dp.toPx())
            )

            // Active status ring matching URnetwork ConnectButton states
            val ringStroke = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round)
            when {
                isConnecting || isDisconnecting -> {
                    val activeSpin = if (isDisconnecting) UrRed500 else UrBlue400
                    drawCircle(
                        color = UrBlue500.copy(alpha = 0.12f),
                        center = center,
                        radius = ringR,
                        style = ringStroke
                    )
                    withTransform({ rotate(spinAngle, center) }) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                colors = listOf(Color.Transparent, UrPink, activeSpin, UrGreen300, Color.Transparent),
                                center = center
                            ),
                            center = center,
                            radius = ringR,
                            style = ringStroke
                        )
                    }
                }
                connected -> {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(UrGreen300, UrBlue400, UrPink, UrGreen300),
                            center = center
                        ),
                        center = center,
                        radius = ringR,
                        style = ringStroke
                    )
                    drawCircle(
                        color = UrGreen300.copy(alpha = 0.16f),
                        center = center,
                        radius = ringR + 5.dp.toPx(),
                        style = Stroke(width = 9.dp.toPx())
                    )
                }
                else -> {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                UrBlue500.copy(alpha = 0.72f),
                                UrBlue400.copy(alpha = 0.58f),
                                UrPink.copy(alpha = 0.52f),
                                UrBlue500.copy(alpha = 0.72f)
                            ),
                            center = center
                        ),
                        center = center,
                        radius = ringR,
                        style = Stroke(width = 3.8.dp.toPx())
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background((if (connected) UrGreen300 else UrBlue500).copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        (if (connected) UrGreen300 else UrBlue400).copy(alpha = 0.45f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                UrnetworkBrandIcon(
                    modifier = Modifier.size(30.dp),
                    tint = if (connected) UrGreen300 else UrBlue400,
                    accent = UrPink
                )
            }
            Text(
                text = if (connected) durationStr else "00:00:00",
                color = TextPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
            val statusText = when (phase) {
                UrnetworkVpnPhase.CONNECTED -> if (isFa) "محافظت P2P فعال" else "P2P Protected"
                UrnetworkVpnPhase.CONNECTING -> if (isFa) "در حال اتصال..." else "Connecting..."
                UrnetworkVpnPhase.DISCONNECTING -> if (isFa) "در حال قطع..." else "Disconnecting..."
                UrnetworkVpnPhase.ERROR -> if (isFa) "خطای اتصال" else "Error"
                UrnetworkVpnPhase.DISCONNECTED -> if (isFa) "آماده اتصال" else "Ready to Connect"
            }
            val statusColor = when (phase) {
                UrnetworkVpnPhase.CONNECTED -> UrGreen300
                UrnetworkVpnPhase.CONNECTING -> Amber
                UrnetworkVpnPhase.DISCONNECTING, UrnetworkVpnPhase.ERROR -> UrRed500
                UrnetworkVpnPhase.DISCONNECTED -> UrBlue400
            }
            Text(
                text = statusText,
                color = statusColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )

            val showPingValue = connected || (isConnecting && lastPing != "--" && lastPing != "—")
            val pVal = if (showPingValue) lastPing.toLongOrNull() else null
            val pColor = when {
                pVal == null -> Muted
                pVal > 250L -> UrRed500
                pVal in 130L..250L -> Amber
                else -> UrGreen300
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = Card2.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, pColor.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(Modifier.size(6.dp).background(pColor, CircleShape))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = "Ping: ${if (showPingValue) lastPing else "--"} ms",
                            color = pColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UrnetworkDrawerContent(
    isFa: Boolean,
    coreReady: Boolean,
    vpnPhase: UrnetworkVpnPhase,
    status: UrnetworkStatusSnapshot,
    apiKeysCount: Int,
    savedAccountsCount: Int,
    urnetworkUseSmartTile: Boolean,
    onOpenAccount: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenPerformance: () -> Unit,
    onOpenProtocol: () -> Unit,
    onOpenTile: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDataUsage: () -> Unit,
    onOpenLinkedSettings: () -> Unit,
    onCloseDrawer: () -> Unit
) {
    val context = LocalContext.current
    val historyList by UrnetworkHistoryStore.history.collectAsState()
    val usageUpdated by UrnetworkDataUsageTracker.totalUpdated.collectAsState()
    val lifetimeRx by UrnetworkDataUsageTracker.lifetimeRx.collectAsState()
    val lifetimeTx by UrnetworkDataUsageTracker.lifetimeTx.collectAsState()

    val todayBytes = remember(usageUpdated) {
        UrnetworkDataUsageTracker.getUsageForDays(context, 1)
    }

    val acc = status.account
    val bal = status.balance

    val accountTitle = when {
        !acc.signedIn -> if (isFa) "حساب کاربری (ورود نشده)" else "Not Signed In"
        acc.isPro -> "URnetwork PRO ★"
        acc.isGuest -> if (isFa) "حالت مهمان URnetwork" else "URnetwork Guest"
        acc.networkName.isNotBlank() -> acc.networkName
        else -> acc.userAuth.ifBlank { "URnetwork" }
    }

    val balanceBadge = when {
        !acc.signedIn -> if (isFa) "ورود" else "Sign In"
        bal.isPro -> "PRO ∞"
        bal.isLoaded -> formatTrafficSize(bal.availableByteCount)
        else -> "..."
    }

    val perfBadge = buildString {
        append(
            when (status.perf.windowType) {
                "quality" -> if (isFa) "کیفیت" else "Quality"
                "speed" -> if (isFa) "سرعت" else "Speed"
                else -> if (isFa) "هوشمند" else "Auto"
            }
        )
        if (status.perf.postQuantum) append(" · PQ")
    }

    val tModeLabel = status.protocol.transportMode.ifBlank { "auto" }.uppercase(Locale.US)
    val protoBadge = if (status.protocol.vlessEnabled) "VLESS ON" else when (status.protocol.ipFamilyPolicy) {
        1L -> "$tModeLabel · IPv4"
        2L -> "$tModeLabel · IPv6"
        else -> tModeLabel
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Drawer Header
        val statusBadge = when {
            vpnPhase == UrnetworkVpnPhase.CONNECTED -> if (isFa) "● متصل به P2P VPN" else "● P2P Connected"
            vpnPhase == UrnetworkVpnPhase.CONNECTING -> if (isFa) "◐ در حال اتصال…" else "◐ Connecting…"
            coreReady -> if (isFa) "● هسته URnetwork آماده" else "● URnetwork Core Ready"
            else -> if (isFa) "○ در حال راه‌اندازی" else "○ Core Starting"
        }
        val statusColor = when {
            vpnPhase == UrnetworkVpnPhase.CONNECTED -> UrGreen300
            vpnPhase == UrnetworkVpnPhase.CONNECTING -> Amber
            coreReady -> UrBlue400
            else -> Muted
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = Color.Transparent,
            border = BorderStroke(
                1.dp,
                Brush.horizontalGradient(listOf(UrBlue500.copy(alpha = 0.6f), UrPink.copy(alpha = 0.5f)))
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(Card2, CardBg)), RoundedCornerShape(20.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(UrBlue500.copy(alpha = 0.18f))
                                .border(1.dp, UrPink.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            UrnetworkBrandIcon(modifier = Modifier.size(28.dp), tint = UrBlue400, accent = UrPink)
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (isFa) "مرکز کنترل URnetwork" else "URnetwork Center",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (acc.isPro) Badge("PRO", UrProGold)
                            }
                            Text(
                                text = accountTitle,
                                color = if (acc.signedIn) UrBlue400 else Muted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = statusColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = statusBadge,
                                    color = statusColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = onCloseDrawer, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
                    }
                }

                // Compact Data Balance Bar
                if (acc.signedIn && !bal.isPro && bal.isLoaded) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = if (isFa) "حجم باقی‌مانده" else "Remaining Quota",
                                color = Muted,
                                fontSize = 10.sp
                            )
                            Text(
                                text = "${formatTrafficSize(bal.availableByteCount)} / ${formatTrafficSize(bal.totalEffectiveBytes)}",
                                color = UrGreen300,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        LinearProgressIndicator(
                            progress = bal.remainingRatio,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (bal.remainingRatio > 0.25f) UrGreen300 else Amber,
                            trackColor = CardBorder
                        )
                    }
                }
            }
        }

        // 1. Account & Data Balance
        UrnetworkDrawerMenuRow(
            icon = "👤",
            accent = UrBlue400,
            title = if (isFa) "حساب و سهمیه حجم URnetwork" else "URnetwork Account & Quota",
            subtitle = when {
                savedAccountsCount > 1 -> if (isFa) "$savedAccountsCount حساب ذخیره‌شده (سوئیچ یک‌کلیکی)" else "$savedAccountsCount saved accounts (1-tap switch)"
                !acc.signedIn -> if (isFa) "ورود مهمان یک‌کلیکی یا از سایت رسمی" else "1-Tap Guest or Official Website"
                bal.isPro -> if (isFa) "اشتراک حرفه‌ای نامحدود + کد جایزه" else "Unlimited PRO + Redeem Balance Code"
                else -> if (isFa) "ساخت مهمان، افزودن از سایت و کد حجم" else "Add via website, guest & balance codes"
            },
            badgeText = balanceBadge,
            badgeColor = if (acc.isPro) UrProGold else if (acc.signedIn) UrGreen300 else Amber,
            onClick = onOpenAccount
        )

        // 2. API Keys
        UrnetworkDrawerMenuRow(
            icon = "🔑",
            accent = UrPink,
            title = if (isFa) "کلیدهای API (API Keys)" else "API Keys",
            subtitle = if (isFa) "احراز هویت CLI، نود Provider و اسکریپت‌ها" else "Headless CLI, provider & script auth",
            badgeText = "$apiKeysCount",
            badgeColor = if (apiKeysCount > 0) UrPink else Muted,
            onClick = onOpenApiKeys
        )

        // 3. Performance & Provider Mode
        UrnetworkDrawerMenuRow(
            icon = "⚡",
            accent = UrGreen300,
            title = if (isFa) "عملکرد و اشتراک‌گذاری (Provider)" else "Performance & Provider",
            subtitle = if (isFa) "حالت پنجره، Allow Direct، پساکوانتوم (PQ)" else "Window mode, Direct, Post-Quantum, Provide",
            badgeText = perfBadge,
            badgeColor = UrBlue400,
            onClick = onOpenPerformance
        )

        // 4. Protocol, VLESS & Control DoH
        UrnetworkDrawerMenuRow(
            icon = "🛡️",
            accent = UrBlue500,
            title = if (isFa) "پروتکل، VLESS و DoH کنترل" else "Protocol, VLESS & Control DoH",
            subtitle = if (isFa) "انتقال (${status.protocol.transportMode.uppercase(Locale.US)})، VLESS، DoH و IPv4/IPv6" else "Transport (${status.protocol.transportMode.uppercase(Locale.US)}), VLESS, DoH & IP",
            badgeText = protoBadge,
            badgeColor = if (status.protocol.vlessEnabled) UrGreen300 else UrBlue400,
            onClick = onOpenProtocol
        )

        // 5. Dedicated Quick Settings Tile
        UrnetworkDrawerMenuRow(
            icon = "🎛️",
            accent = Teal,
            title = if (isFa) "دکمه کنترل سنتر URnetwork AS" else "URnetwork AS Control Tile",
            subtitle = if (urnetworkUseSmartTile) (if (isFa) "⚡ اتصال هوشمند" else "⚡ Smart") else (if (isFa) "🎛️ اتصال دستی" else "🎛️ Manual"),
            badgeText = if (urnetworkUseSmartTile) (if (isFa) "هوشمند" else "Smart") else (if (isFa) "دستی" else "Manual"),
            badgeColor = UrBlue400,
            onClick = onOpenTile
        )

        // 6. Isolated History
        UrnetworkDrawerMenuRow(
            icon = "📜",
            accent = Amber,
            title = if (isFa) "تاریخچه اتصالات URnetwork" else "URnetwork Connection History",
            subtitle = if (isFa) "${historyList.size} نشست ثبت‌شده (کاملاً مجزا)" else "${historyList.size} logged session(s)",
            badgeText = "${historyList.size}",
            badgeColor = if (historyList.isNotEmpty()) UrBlue400 else Muted,
            onClick = onOpenHistory
        )

        // 7. Isolated Data Usage
        UrnetworkDrawerMenuRow(
            icon = "📊",
            accent = UrGreen300,
            title = if (isFa) "جزئیات مصرف داده URnetwork" else "URnetwork Data Usage",
            subtitle = if (isFa) "امروز: ${formatTrafficSize(todayBytes)} • کل: ${formatTrafficSize(lifetimeRx + lifetimeTx)}"
            else "Today: ${formatTrafficSize(todayBytes)} • Total: ${formatTrafficSize(lifetimeRx + lifetimeTx)}",
            badgeText = formatTrafficSize(todayBytes),
            badgeColor = UrGreen300,
            onClick = onOpenDataUsage
        )

        // 8. Linked Main App Settings
        UrnetworkDrawerMenuRow(
            icon = "🔗",
            accent = Good,
            title = if (isFa) "متصل به تنظیمات اصلی برنامه" else "Linked Main App Settings",
            subtitle = if (isFa) "MTU، DNS/DoH، Split App، کیل‌سوییچ و ضد نشت" else "MTU, DNS/DoH, Split App, Kill Switch & Leaks",
            badgeText = if (isFa) "همگام" else "Synced",
            badgeColor = Good,
            onClick = onOpenLinkedSettings
        )

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun UrnetworkDrawerMenuRow(
    icon: String,
    accent: Color = UrBlue400,
    title: String,
    subtitle: String,
    badgeText: String,
    badgeColor: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(icon, fontSize = 17.sp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        color = Muted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Badge(badgeText, badgeColor)
                Text("❯", color = UrBlue400, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun UrnetworkSubPageTopBar(
    title: String,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}
) {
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
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing
            )
        }
    }
}

@Composable
private fun UrnetworkLocationsSheetContent(
    locations: List<UrnetworkLocation>,
    selectedLocationId: String,
    favoriteIds: Set<String>,
    pingingLocations: Boolean,
    pingSummary: Pair<Int, Int>?,
    pingProgress: Pair<Int, Int>?,
    pingErrorNotice: String?,
    coreReady: Boolean,
    isFa: Boolean,
    locale: Locale,
    onDismissPingError: () -> Unit,
    onTestDelay: () -> Unit,
    onCancelPing: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSelectLocation: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val favSet = remember(favoriteIds) { favoriteIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet() }
    val filtered = remember(locations, query, isFa) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) locations
        else locations.filter { loc ->
            val countryName = (loc.countryCode.takeIf { it.length == 2 }
                ?.let { GeoLabel.countryFromCode(it, locale)?.name }
                ?: loc.country).lowercase()
            countryName.contains(q) ||
                loc.name.lowercase().contains(q) ||
                loc.city.lowercase().contains(q) ||
                loc.region.lowercase().contains(q) ||
                loc.countryCode.lowercase().contains(q)
        }
    }

    val (respondingCount, unresponsiveCount, untestedCount) = remember(locations) {
        UrnetworkPingCache.availabilityCounts(locations)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.88f)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header + Fast Test / Cancel Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isFa) "گره‌های URnetwork (${locations.size})" else "URnetwork Locations (${locations.size})",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    if (favSet.isNotEmpty()) {
                        Badge("★ ${favSet.size}", Amber)
                    }
                }
                pingSummary?.let { (ans, tot) ->
                    Text(
                        text = if (isFa) "$ans از $tot گره پاسخ‌گو" else "$ans / $tot nodes responding",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            }

            if (pingingLocations) {
                OutlinedButton(
                    onClick = onCancelPing,
                    border = BorderStroke(1.dp, UrRed500.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(if (isFa) "⏹ لغو اسکن" else "⏹ Cancel", color = UrRed500, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onTestDelay,
                    enabled = locations.isNotEmpty() || !coreReady,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = UrBlue500.copy(alpha = 0.22f),
                        contentColor = UrBlue400
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(if (isFa) "⚡ تست سریع پینگ" else "⚡ Fast Ping", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (!pingErrorNotice.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = UrRed500.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, UrRed500.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = pingErrorNotice,
                        color = UrRed500,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                    )
                    Text(
                        text = "✕",
                        color = Muted,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable { onDismissPingError() }.padding(4.dp)
                    )
                }
            }
        }

        // Live Scan Progress Bar
        if (pingingLocations) {
            val done = pingProgress?.first ?: 0
            val tot = (pingProgress?.second ?: locations.size).coerceAtLeast(1)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = (done.toFloat() / tot.toFloat()).coerceIn(0f, 1f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = UrBlue400,
                    trackColor = Card2
                )
                Text(
                    text = if (isFa) "در حال تست موازی گره‌های P2P ($done از $tot)…" else "Probing P2P locations in parallel ($done / $tot)…",
                    color = UrBlue400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Server Availability Chart
        if (locations.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Card2,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val total = locations.size.coerceAtLeast(1).toFloat()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CardBg)
                    ) {
                        if (respondingCount > 0) {
                            Box(Modifier.weight(respondingCount / total).fillMaxHeight().background(UrGreen300))
                        }
                        if (unresponsiveCount > 0) {
                            Box(Modifier.weight(unresponsiveCount / total).fillMaxHeight().background(UrRed500))
                        }
                        if (untestedCount > 0) {
                            Box(Modifier.weight(untestedCount / total).fillMaxHeight().background(Muted.copy(alpha = 0.45f)))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isFa) "🟢 پاسخ‌گو: $respondingCount" else "🟢 Active: $respondingCount",
                            color = UrGreen300,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isFa) "🔴 بی‌پاسخ: $unresponsiveCount" else "🔴 Unreachable: $unresponsiveCount",
                            color = UrRed500,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isFa) "⚪ تست‌نشده: $untestedCount" else "⚪ Untested: $untestedCount",
                            color = Muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (isFa) {
                            "گره‌های ستاره‌دار (★) همیشه در صدر لیست می‌مانند و سایر گره‌ها بر اساس کمترین پینگ مرتب می‌شوند."
                        } else {
                            "Starred nodes (★) always stay pinned at the top; others are sorted by lowest ping."
                        },
                        color = Muted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }

        // Dedicated URnetwork Ping Cache Control Card
        UrnetworkPingCacheControlCard(onClearAndReping = onTestDelay)

        // Search
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(if (isFa) "جستجوی کشور، شهر یا منطقه…" else "Search country, city or region…", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = Muted, modifier = Modifier.size(16.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (filtered.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (locations.isEmpty()) {
                                if (isFa) "در حال بارگذاری گره‌های شبکه URnetwork…" else "Loading URnetwork locations…"
                            } else {
                                if (isFa) "موردی پیدا نشد." else "No locations match."
                            },
                            color = Muted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                items(filtered, key = { it.id }) { loc ->
                    UrnetworkLocationCard(
                        loc = loc,
                        selected = selectedLocationId == loc.id,
                        favorite = loc.id.trim() in favSet,
                        isFa = isFa,
                        locale = locale,
                        onToggleFavorite = { onToggleFavorite(loc.id) },
                        onClick = { onSelectLocation(loc.id) }
                    )
                }
            }

            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun UrnetworkPingCacheControlCard(
    onClearAndReping: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    var showDialog by remember { mutableStateOf(false) }

    val prefsReady by VpnPrefs.prefsLoaded.collectAsState()
    val lastScanTime by VpnPrefs.urnetworkLastPingScanTimeMs.collectAsState()
    val pingCacheMins by VpnPrefs.urnetworkPingCacheMinutes.collectAsState()
    val netInfo by NetworkWatch.info.collectAsState()

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val cacheDurationMs = pingCacheMins * 60_000L
    val cacheActive = prefsReady && lastScanTime > 0L && nowMs >= lastScanTime && (nowMs - lastScanTime) < cacheDurationMs
    val remainingMs = if (cacheActive) ((lastScanTime + cacheDurationMs) - nowMs).coerceAtLeast(0L) else 0L
    val remainingMin = (remainingMs / 60_000L).toInt()
    val remainingSec = ((remainingMs % 60_000L) / 1000L).toInt()
    val progressFraction = if (cacheActive) (remainingMs.toFloat() / cacheDurationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Surface(
        onClick = { showDialog = true },
        shape = RoundedCornerShape(14.dp),
        color = Card2,
        border = BorderStroke(1.dp, if (cacheActive) UrGreen300.copy(alpha = 0.5f) else CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("⏱️", fontSize = 15.sp)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isFa) "کش پینگ URnetwork: $pingCacheMins دقیقه" else "URnetwork Ping Cache: ${pingCacheMins}m",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val netLabel = netInfo?.let { it.operator ?: it.kind }
                            if (cacheActive && !netLabel.isNullOrBlank()) {
                                Text("• $netLabel", color = UrBlue400, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Text(
                            text = when {
                                !prefsReady -> if (isFa) "در حال بارگذاری..." else "Loading..."
                                !cacheActive -> if (isFa) "منقضی شده (تغییر شبکه یا اتمام زمان)" else "Expired or network changed"
                                remainingMin > 0 -> if (isFa) "فعال • $remainingMin دقیقه و $remainingSec ثانیه مانده" else "Active • ${remainingMin}m ${remainingSec}s left"
                                else -> if (isFa) "فعال • $remainingSec ثانیه مانده" else "Active • ${remainingSec}s left"
                            },
                            color = if (cacheActive) UrGreen300 else Muted,
                            fontSize = 10.sp
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FeatureInfoButton(
                        title = if (isFa) "کش پینگ اختصاصی URnetwork" else "Dedicated URnetwork Ping Cache",
                        description = if (isFa) {
                            "نتایج تست پینگ گره‌های URnetwork را برای مدت انتخابی روی همین شبکه ذخیره می‌کند تا اتصال هوشمند فوری وصل شود.\n\nبا تغییر شبکه اینترنت (مثلاً Wi-Fi به همراه) کش خودکار منقضی می‌شود."
                        } else {
                            "Caches URnetwork node latencies on your current network for the chosen duration so Smart Connect starts instantly. Automatically expires if your network changes."
                        }
                    )
                    Badge(if (isFa) "تنظیم ⚙️" else "Edit ⚙️", UrBlue400)
                }
            }
            if (cacheActive) {
                LinearProgressIndicator(
                    progress = progressFraction,
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = UrGreen300,
                    trackColor = CardBorder
                )
            }
        }
    }

    if (showDialog) {
        var sliderVal by remember { mutableStateOf(pingCacheMins.toFloat()) }
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = {
                Text(
                    text = if (isFa) "تنظیم کش پینگ URnetwork" else "URnetwork Ping Cache Timer",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isFa) "مدت اعتبار نتایج اسکن گره‌ها روی شبکه فعلی:" else "Validity duration for scanned node latencies:",
                        color = Muted,
                        fontSize = 12.sp
                    )
                    Text(
                        text = if (isFa) "${sliderVal.toInt()} دقیقه" else "${sliderVal.toInt()} minutes",
                        color = UrBlue400,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                    Slider(
                        value = sliderVal,
                        onValueChange = { sliderVal = it },
                        valueRange = 1f..180f,
                        colors = SliderDefaults.colors(
                            thumbColor = UrBlue400,
                            activeTrackColor = UrBlue500,
                            inactiveTrackColor = CardBorder
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(5, 15, 30, 60).forEach { preset ->
                            val sel = sliderVal.toInt() == preset
                            Surface(
                                onClick = { sliderVal = preset.toFloat() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) UrBlue500.copy(alpha = 0.24f) else Card2,
                                border = BorderStroke(1.dp, if (sel) UrBlue400 else CardBorder)
                            ) {
                                Text(
                                    text = if (isFa) "${preset}د" else "${preset}m",
                                    color = if (sel) UrBlue400 else Muted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 6.dp)
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            VpnPrefs.clearUrnetworkPingCache(context)
                            showDialog = false
                            onClearAndReping?.invoke()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, Amber.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (isFa) "🔄 پاک کردن کش و اسکن مجدد" else "🔄 Clear Cache & Re-ping",
                            color = Amber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        VpnPrefs.setUrnetworkPingCacheMinutes(context, sliderVal.toInt())
                        showDialog = false
                    }
                ) {
                    Text(stringResource(R.string.save), color = UrBlue400, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.cancel), color = Muted)
                }
            },
            containerColor = CardBg
        )
    }
}

@Composable
private fun UrnetworkLocationCard(
    loc: UrnetworkLocation,
    selected: Boolean,
    favorite: Boolean,
    isFa: Boolean,
    locale: Locale,
    onToggleFavorite: () -> Unit,
    onClick: () -> Unit
) {
    val cc = loc.countryCode.takeIf { it.length == 2 }
    val geo = cc?.let { GeoLabel.countryFromCode(it, locale) }
    val flag = geo?.flag ?: "🌐"
    val countryName = geo?.name ?: loc.country.ifBlank { loc.name.ifBlank { loc.countryCode } }
    val city = loc.city.takeIf { it.isNotBlank() && !it.equals(countryName, true) }
        ?: loc.region.takeIf { it.isNotBlank() && !it.equals(countryName, true) }

    val pingText = when {
        loc.pingMs > 0 -> "${loc.pingMs} ms"
        loc.pingError.isNotEmpty() -> if (isFa) "بی‌پاسخ" else "No reply"
        else -> "—"
    }
    val pingColor = when {
        loc.pingMs in 1..150 -> UrGreen300
        loc.pingMs in 151..320 -> Amber
        loc.pingMs > 320 -> UrRed500
        loc.pingError.isNotEmpty() -> UrRed500
        else -> Muted
    }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) UrBlue500.copy(alpha = 0.14f) else Card2,
        border = BorderStroke(1.dp, if (selected) UrBlue400 else if (favorite) Amber.copy(alpha = 0.35f) else CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = if (favorite) "★" else "☆",
                    color = if (favorite) Amber else Muted,
                    fontSize = 19.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onToggleFavorite() }
                        .padding(3.dp)
                )
                Text(flag, fontSize = 22.sp)
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (city != null) (if (isFa) "$countryName، $city" else "$countryName, $city") else countryName,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (loc.stable) {
                            Badge(if (isFa) "پایدار" else "Stable", UrGreen300)
                        }
                        if (loc.strongPrivacy) {
                            Badge("🛡️", UrPink)
                        }
                    }
                    val sub = buildString {
                        if (loc.providerCount > 0) {
                            append(if (isFa) "${loc.providerCount} نود فعال" else "${loc.providerCount} providers")
                        } else {
                            append(loc.locationType.uppercase())
                        }
                        if (loc.cached) {
                            append(if (isFa) " • کش" else " • cached")
                        }
                    }
                    Text(sub, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = pingColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, pingColor.copy(alpha = 0.40f))
                ) {
                    Text(
                        text = pingText,
                        color = pingColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (selected) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = UrBlue400, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

// =========================================================================
// SUB-PAGE 1: ACCOUNT & DATA BALANCE
// =========================================================================

@Composable
private fun UrnetworkAccountSubPage(
    status: UrnetworkStatusSnapshot,
    savedAccounts: List<UrnetworkSavedAccountSummary>,
    isFa: Boolean,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val acc = status.account
    val bal = status.balance
    val autoSwitchAccount by VpnPrefs.urnetworkAutoSwitchAccount.collectAsState()

    var balanceCode by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var showWebLogin by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var deleteAccountTarget by remember { mutableStateOf<UrnetworkSavedAccountSummary?>(null) }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(if (isFa) "خروج از حساب فعال URnetwork؟" else "Sign out of active URnetwork account?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(if (isFa) "تونل فعال بسته شده و این حساب از لیست ذخیره‌شده خارج می‌شود (سایر حساب‌های ذخیره‌شده حفظ می‌شوند)." else "Active VPN tunnel will stop and this session will be signed out (other saved accounts remain intact).", color = Muted, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    scope.launch {
                        busy = true
                        val res = UrnetworkManager.logout(context)
                        busy = false
                        onNotice(res.message)
                    }
                }) { Text(if (isFa) "خروج" else "Sign Out", color = UrRed500, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text(if (isFa) "انصراف" else "Cancel", color = Muted) }
            },
            containerColor = CardBg
        )
    }

    deleteAccountTarget?.let { target ->
        val label = target.networkName.ifBlank { target.userAuth }.ifBlank { target.id }
        AlertDialog(
            onDismissRequest = { deleteAccountTarget = null },
            title = { Text(if (isFa) "حذف حساب ذخیره‌شده؟" else "Remove Saved Account?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = if (isFa) "حساب «$label» از لیست سوئیچ سریع حذف می‌شود." else "Remove «$label» from saved accounts vault.",
                    color = Muted,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = target.id
                    deleteAccountTarget = null
                    scope.launch {
                        busy = true
                        val res = UrnetworkManager.removeSavedAccount(context, id)
                        busy = false
                        onNotice(if (res.ok) (if (isFa) "حساب حذف شد" else "Account removed") else res.message)
                    }
                }) { Text(if (isFa) "حذف" else "Remove", color = UrRed500, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteAccountTarget = null }) { Text(if (isFa) "انصراف" else "Cancel", color = Muted) }
            },
            containerColor = CardBg
        )
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "حساب‌ها و سهمیه URnetwork" else "URnetwork Accounts & Quota",
                onBack = onBack
            ) {
                FeatureInfoButton(
                    title = if (isFa) "مدیریت چندحسابی URnetwork" else "URnetwork Multi-Account Vault",
                    description = if (isFa) {
                        "• می‌توانید هم‌زمان چندین حساب مهمان یا حساب‌های واردشده از سایت رسمی URnetwork (ur.io) را ذخیره کنید.\n" +
                        "• با زدن دکمه «سوئیچ»، بین حساب‌های ذخیره‌شده بدون پاک‌شدن بقیه جابجا شوید.\n" +
                        "• در صورت فعال بودن «سوئیچ خودکار»، وقتی حجم یک حساب تمام شود هنگام اتصال بعدی خودکار به حساب دارای حجم جابجا می‌شود."
                    } else {
                        "• Store multiple Guest sessions and official website accounts (ur.io) side by side.\n" +
                        "• Tap Switch anytime to jump between saved accounts in 1 tap.\n" +
                        "• With Auto-Switch enabled, URnetwork automatically rotates to another account with remaining quota."
                    }
                )
                IconButton(onClick = { UrnetworkManager.refreshAll(context) }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = UrBlue400)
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Active Account & Quota Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (acc.isPro) UrProGold.copy(0.6f) else UrBlue400.copy(0.45f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    !acc.signedIn -> if (isFa) "وارد حساب نشده‌اید" else "Not Signed In"
                                    acc.networkName.isNotBlank() -> acc.networkName
                                    acc.isGuest -> if (isFa) "شبکه مهمان URnetwork" else "URnetwork Guest"
                                    else -> "URnetwork"
                                },
                                color = TextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp
                            )
                            if (acc.userAuth.isNotBlank()) {
                                Text(
                                    text = acc.userAuth + if (acc.verified) " ✓" else "",
                                    color = if (acc.verified) UrGreen300 else Muted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FeatureInfoButton(
                                title = if (isFa) "سهمیه، امتیاز و کد حجم" else "Quota, Points & Balance Codes",
                                description = if (isFa) {
                                    "حجم باقی‌مانده حساب فعال، امتیازهای دریافتی، تعداد دعوت‌های موفق و امکان وارد کردن کد افزایش حجم (Balance Code) را نمایش می‌دهد."
                                } else {
                                    "Shows your active account's remaining data quota, earned points, referral stats, and Balance Code redemption."
                                }
                            )
                            if (acc.isPro) Badge("PRO ★", UrProGold)
                            if (acc.isGuest && acc.signedIn) Badge(if (isFa) "مهمان" else "Guest", Amber)
                            if (acc.signedIn) {
                                Surface(
                                    onClick = { confirmLogout = true },
                                    shape = RoundedCornerShape(8.dp),
                                    color = UrRed500.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, UrRed500.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = if (isFa) "خروج" else "Sign Out",
                                        color = UrRed500,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (acc.signedIn) {
                        Divider(color = CardBorder)
                        if (bal.isPro) {
                            Text(
                                text = if (isFa) "🌟 اشتراک URnetwork Supporter Pro فعال است (ترافیک نامحدود)" else "🌟 URnetwork Supporter Pro Active (Unlimited Data)",
                                color = UrProGold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(if (isFa) "حجم باقی‌مانده" else "Available Transfer", color = Muted, fontSize = 10.sp)
                                    Text(
                                        text = if (bal.isLoaded) formatTrafficSize(bal.availableByteCount) else "…",
                                        color = UrGreen300,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 18.sp
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(if (isFa) "مصرف‌شده" else "Used", color = Muted, fontSize = 10.sp)
                                    Text(
                                        text = formatTrafficSize(bal.usedBalanceByteCount),
                                        color = UrPink,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = bal.remainingRatio,
                                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                                color = if (bal.remainingRatio > 0.25f) UrGreen300 else Amber,
                                trackColor = CardBorder
                            )
                            if (bal.pendingByteCount > 0L) {
                                Text(
                                    text = if (isFa) "حجم در انتظار تسویه: ${formatTrafficSize(bal.pendingByteCount)}" else "Pending balance: ${formatTrafficSize(bal.pendingByteCount)}",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        // Points, Referrals, Active Sessions
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f).background(Card2, RoundedCornerShape(12.dp)).padding(9.dp)) {
                                Text(if (isFa) "امتیاز" else "Points", color = Muted, fontSize = 10.sp)
                                Text(String.format(Locale.US, "%.2f", acc.points), color = UrBlue400, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Column(Modifier.weight(1f).background(Card2, RoundedCornerShape(12.dp)).padding(9.dp)) {
                                Text(if (isFa) "معرفی‌ها" else "Referrals", color = Muted, fontSize = 10.sp)
                                Text("${acc.totalReferrals} (+${acc.bonusGibPerDay} GiB/d)", color = UrGreen300, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            Column(Modifier.weight(1f).background(Card2, RoundedCornerShape(12.dp)).padding(9.dp)) {
                                Text(if (isFa) "نشست‌ها" else "Sessions", color = Muted, fontSize = 10.sp)
                                Text("${acc.activeSessionsCount}", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }

                        if (acc.referralCode.isNotBlank()) {
                            Surface(
                                onClick = {
                                    clipboard.setText(AnnotatedString(acc.referralCode))
                                    onNotice(if (isFa) "کد معرف کپی شد" else "Referral code copied")
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = Card2,
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(if (isFa) "کد دعوت شما:" else "Your Referral Code:", color = Muted, fontSize = 11.sp)
                                    Text(acc.referralCode, color = UrPink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }

                        // Redeem Balance Code
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = balanceCode,
                                onValueChange = { balanceCode = it },
                                label = { Text(if (isFa) "کد افزایش حجم / اشتراک" else "Redeem Balance Code", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                enabled = !busy && balanceCode.isNotBlank(),
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        val res = UrnetworkManager.redeemBalanceCode(context, balanceCode)
                                        busy = false
                                        if (res.ok) {
                                            balanceCode = ""
                                            onNotice(if (isFa) "✅ کد حجم با موفقیت اعمال شد" else "✅ Balance code redeemed")
                                        } else {
                                            formError = res.message
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.height(52.dp)
                            ) {
                                Text(if (isFa) "اعمال" else "Redeem", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 2. Saved Accounts Vault & 1-Tap Switcher
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, UrPink.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (isFa) "👥 حساب‌های ذخیره‌شده و سوئیچ سریع (${savedAccounts.size})" else "👥 Saved Accounts & Switcher (${savedAccounts.size})",
                                color = UrPink,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                            val hasAnyPro = savedAccounts.any { it.isPro }
                            val totalPooled = savedAccounts.filter { !it.isPro }.sumOf { it.availableBytes }
                            Text(
                                text = when {
                                    savedAccounts.isEmpty() -> if (isFa) "حسابی ذخیره نشده است" else "No saved accounts yet"
                                    hasAnyPro -> if (isFa) "دارای حساب نامحدود PRO" else "Includes PRO unlimited account"
                                    else -> if (isFa) "مجموع حجم در دسترس: ${formatTrafficSize(totalPooled)}" else "Total pooled quota: ${formatTrafficSize(totalPooled)}"
                                },
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                        FeatureInfoButton(
                            title = if (isFa) "حساب‌های ذخیره‌شده و سوئیچ سریع" else "Saved Accounts Vault",
                            description = if (isFa) {
                                "تمامی حساب‌هایی که از طریق ورود مهمان یا سایت رسمی URnetwork اضافه می‌کنید، همراه با حجم باقی‌مانده ذخیره می‌شوند تا با یک کلیک بین آن‌ها جابجا شوید."
                            } else {
                                "Every Guest or Official Website account you add is safely kept here with its cached balance for 1-tap switching."
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Card2, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (isFa) "سوئیچ خودکار هنگام اتمام حجم" else "Auto-Switch on Empty Quota",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = if (isFa) "اگر حجم حساب فعلی صفر شود، خودکار به حساب دارای حجم جابجا می‌شود" else "Automatically picks another saved account with remaining GB",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                            }
                            FeatureInfoButton(
                                title = if (isFa) "سوئیچ خودکار حساب" else "Auto-Switch Quota",
                                description = if (isFa) {
                                    "وقتی حجم حساب فعال صفر شود یا خطای اتمام اعتبار (INSUFFICIENT_BALANCE) رخ دهد، سیستم به طور خودکار حساب بعدی دارای حجم را فعال و متصل می‌کند."
                                } else {
                                    "Automatically switches to the next saved account that has remaining quota (or Pro) if the active account runs out of data."
                                }
                            )
                        }
                        Switch(
                            checked = autoSwitchAccount,
                            onCheckedChange = { VpnPrefs.setUrnetworkAutoSwitchAccount(context, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = UrGreen300)
                        )
                    }

                    if (savedAccounts.isNotEmpty()) {
                        savedAccounts.forEach { item ->
                            val title = item.networkName.ifBlank { item.userAuth }.ifBlank {
                                if (item.isGuest) (if (isFa) "مهمان URnetwork" else "URnetwork Guest") else item.id.take(12)
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = if (item.isActive) UrBlue500.copy(alpha = 0.14f) else Card2,
                                border = BorderStroke(1.dp, if (item.isActive) UrBlue400 else CardBorder)
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(Modifier.weight(1f).padding(end = 6.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Text(
                                                    text = title,
                                                    color = TextPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (item.isPro) Badge("PRO", UrProGold)
                                                else if (item.isGuest) Badge(if (isFa) "مهمان" else "Guest", Amber)
                                                else Badge(if (isFa) "سایت" else "Web", UrBlue400)
                                            }
                                            val quotaSub = buildString {
                                                if (item.userAuth.isNotBlank()) {
                                                    append(item.userAuth)
                                                    if (item.verified) append(" ✓")
                                                    append(" • ")
                                                }
                                                append(
                                                    when {
                                                        item.isPro -> "PRO ∞"
                                                        item.availableBytes > 0L -> if (isFa) "${formatTrafficSize(item.availableBytes)} باقیمانده" else "${formatTrafficSize(item.availableBytes)} left"
                                                        item.totalEffectiveBytes > 0L -> if (isFa) "حجم تمام شده" else "0 B left"
                                                        else -> if (isFa) "سهمیه نامشخص" else "Quota syncing"
                                                    }
                                                )
                                            }
                                            Text(quotaSub, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (item.isActive) {
                                                Badge(if (isFa) "فعال ✓" else "Active ✓", UrGreen300)
                                            } else {
                                                Button(
                                                    enabled = !busy,
                                                    onClick = {
                                                        scope.launch {
                                                            busy = true
                                                            formError = null
                                                            val res = UrnetworkManager.switchAccount(context, item.id)
                                                            busy = false
                                                            if (res.ok) {
                                                                onNotice(if (isFa) "✅ حساب فعال به «$title» تغییر یافت" else "✅ Switched to $title")
                                                            } else {
                                                                formError = res.message
                                                            }
                                                        }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = UrBlue500.copy(alpha = 0.22f),
                                                        contentColor = UrBlue400
                                                    ),
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                    modifier = Modifier.height(32.dp)
                                                ) {
                                                    Text(if (isFa) "سوئیچ" else "Switch", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                            IconButton(
                                                enabled = !busy,
                                                onClick = { deleteAccountTarget = item },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(Icons.Filled.Delete, contentDescription = null, tint = UrRed500, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }

                                    if (!item.isPro && item.totalEffectiveBytes > 0L) {
                                        LinearProgressIndicator(
                                            progress = item.remainingRatio,
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                            color = if (item.remainingRatio > 0.25f) UrGreen300 else Amber,
                                            trackColor = CardBg
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!formError.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = UrRed500.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, UrRed500.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = formError!!,
                        color = UrRed500,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // 3. Add Account (1-Tap Guest Mode + Official Website Login/Sign-Up)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (acc.signedIn) {
                                    if (isFa) "➕ افزودن حساب جدید به لیست" else "➕ Add Another Account"
                                } else {
                                    if (isFa) "🚀 ورود یا ساخت حساب URnetwork" else "🚀 Sign In or Create Account"
                                },
                                color = UrBlue400,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = if (isFa) "ورود فوری مهمان یا ورود/ثبت‌نام مستقیم در سایت رسمی ur.io" else "Instant 1-tap Guest or Sign In / Sign Up on ur.io",
                                color = Muted,
                                fontSize = 10.sp
                            )
                        }
                        FeatureInfoButton(
                            title = if (isFa) "افزودن حساب جدید" else "Add Account",
                            description = if (isFa) {
                                "• ورود مهمان: بدون نیاز به ثبت‌نام، بلافاصله یک حساب مهمان می‌سازد.\n" +
                                "• سایت رسمی URnetwork: صفحه اصلی ورود و ثبت‌نام ur.io باز می‌شود تا با هر حسابی (گوگل، ایمیل، اپل و...) وارد شوید یا بسازید و خودکار در لیست ذخیره شود."
                            } else {
                                "• Instant Guest: Creates a fresh guest account with 1 tap.\n" +
                                "• Official Website (ur.io): Opens URnetwork's official sign-in/sign-up portal so you can add any account automatically."
                            }
                        )
                    }

                    Button(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                formError = null
                                val res = UrnetworkManager.guestLogin(context)
                                busy = false
                                if (res.ok) {
                                    UrnetworkManager.refreshBalance(context)
                                    onNotice(if (isFa) "✅ حساب مهمان جدید ساخته و فعال شد" else "✅ Guest account created & active")
                                } else {
                                    formError = res.message
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            Text(
                                text = if (acc.signedIn) {
                                    if (isFa) "🚀 ساخت حساب مهمان جدید (حفظ قبلی)" else "🚀 Create New Guest Account"
                                } else {
                                    if (isFa) "🚀 ورود فوری بدون ثبت‌نام (حالت مهمان)" else "🚀 1-Tap Instant Guest Mode"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    Button(
                        enabled = !busy,
                        onClick = {
                            formError = null
                            showWebLogin = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = UrGreen300, contentColor = Color.Black),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(
                            text = if (isFa) "🌐 ورود / ثبت‌نام از سایت رسمی (ur.io)" else "🌐 Sign In / Sign Up on Official Site (ur.io)",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }

    if (showWebLogin) {
        UrnetworkBrowserSignInOverlay(
            isFa = isFa,
            onDismiss = { showWebLogin = false },
            onAccountCaptured = { hintLabel, jwt ->
                showWebLogin = false
                scope.launch {
                    busy = true
                    formError = null
                    val res = UrnetworkManager.jwtLogin(context, jwt, hintLabel)
                    if (res.ok) {
                        UrnetworkManager.refreshBalance(context)
                        onNotice(if (isFa) "✅ حساب از سایت رسمی به برنامه افزوده و فعال شد" else "✅ Account added from URnetwork website")
                    } else {
                        formError = res.message
                    }
                    busy = false
                }
            }
        )
    }
}

// =========================================================================
// SUB-PAGE 2: API KEYS (Create, One-Time Secret Dialog, List, Delete + Explanation)
// =========================================================================

@Composable
private fun UrnetworkApiKeysSubPage(
    signedIn: Boolean,
    apiKeys: List<UrnetworkApiKeyItem>,
    createdSecret: Pair<String, String>?,
    isFa: Boolean,
    onOpenAccount: () -> Unit,
    onDismissCreatedSecret: () -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var newKeyName by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var deleteConfirm by remember { mutableStateOf<UrnetworkApiKeyItem?>(null) }

    // One-time secret reveal dialog (never persisted on disk!)
    createdSecret?.let { (keyName, secretKey) ->
        AlertDialog(
            onDismissRequest = onDismissCreatedSecret,
            title = {
                Text(
                    text = if (isFa) "🔑 کلید API ساخته شد: $keyName" else "🔑 API Key Created: $keyName",
                    color = UrGreen300,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isFa) {
                            "⚠️ این کلید محرمانه فقط همین یک‌بار نمایش داده می‌شود و روی حافظه گوشی ذخیره نمی‌شود. لطفاً همین الان کپی و در جای امن نگهداری کنید."
                        } else {
                            "⚠️ This secret key is shown ONCE and is never persisted to disk. Copy and store it securely now."
                        },
                        color = Amber,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Card2,
                        border = BorderStroke(1.dp, UrBlue400.copy(0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = secretKey,
                                color = Color.White,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    Button(
                        onClick = {
                            clipboard.setText(AnnotatedString(secretKey))
                            onNotice(if (isFa) "✅ کلید API در کلیپ‌بورد کپی شد" else "✅ API Key copied")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isFa) "📋 کپی کلید محرمانه" else "📋 Copy Secret Key", fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissCreatedSecret) {
                    Text(if (isFa) "بستن و پاک‌کردن از صفحه" else "Done", color = UrGreen300, fontWeight = FontWeight.Bold)
                }
            },
            containerColor = CardBg
        )
    }

    deleteConfirm?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text(if (isFa) "حذف کلید API؟" else "Delete API Key?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("${item.name} (${item.id})", color = Muted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    val id = item.id
                    deleteConfirm = null
                    scope.launch {
                        busy = true
                        val res = UrnetworkManager.deleteApiKey(context, id)
                        busy = false
                        if (!res.ok) errorMsg = res.message
                    }
                }) { Text(if (isFa) "حذف" else "Delete", color = UrRed500, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = null }) { Text(if (isFa) "انصراف" else "Cancel", color = Muted) }
            },
            containerColor = CardBg
        )
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "کلیدهای API شبکه URnetwork" else "URnetwork API Keys",
                onBack = onBack
            ) {
                IconButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            val res = UrnetworkManager.listApiKeys(context)
                            busy = false
                            if (!res.ok) errorMsg = res.message
                        }
                    }
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = UrBlue400)
                }
                FeatureInfoButton(
                    title = if (isFa) "مدیریت کلیدهای API" else "API Keys Management",
                    description = if (isFa) {
                        "کلیدهای API برای احراز هویت بدون رمز عبور در ابزارهای CLI، سرورهای لینوکس و نودهای Provider استفاده می‌شوند و هر زمان قابل حذف هستند."
                    } else {
                        "API keys let CLI tools, Linux servers, and provider nodes authenticate headlessly and can be revoked anytime."
                    }
                )
            }
        },
        containerColor = Bg
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            // Prominent Explanation Card (what API Key in URnetwork does)
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = UrBlue500.copy(alpha = 0.13f),
                    border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ℹ️", fontSize = 16.sp)
                            Text(
                                text = if (isFa) "کاربرد کلید API در URnetwork چیست؟" else "What are URnetwork API Keys used for?",
                                color = UrBlue400,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                        Text(
                            text = if (isFa) {
                                "• احراز هویت بدون نیاز به لاگین تعاملی یا رمز اصلی شما برای ابزارهای خط فرمان (CLI)، سرورهای لینوکسی و اسکریپت‌های خودکار.\n" +
                                "• اتصال خودکار نودهای Provider یا پروکسی‌های شخصی روی سرورهای دیگر به شبکه URnetwork شما.\n" +
                                "• امنیت بالاتر: هر کلید را می‌توانید نام‌گذاری کرده و هر زمان بدون تغییر رمز حساب، فوراً باطل (حذف) کنید."
                            } else {
                                "• Headless authentication for URnetwork CLI tools, Linux servers, and automation scripts without sharing your main password.\n" +
                                "• Linking personal Provider or proxy nodes on remote servers to your URnetwork account.\n" +
                                "• Safer access control: name each key per device/script and revoke it anytime."
                            },
                            color = TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            if (!signedIn) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg,
                        border = BorderStroke(1.dp, Amber.copy(0.5f))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (isFa) "برای مدیریت کلیدهای API ابتدا وارد حساب URnetwork خود شوید." else "Sign in to your URnetwork account first to manage API keys.",
                                color = Amber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Button(
                                onClick = onOpenAccount,
                                colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isFa) "ورود / مدیریت حساب" else "Open Account", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                // Create API Key Card
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = CardBg,
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isFa) "➕ ساخت کلید API جدید" else "➕ Create New API Key",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                FeatureInfoButton(
                                    title = if (isFa) "ساخت کلید API" else "Create API Key",
                                    description = if (isFa) {
                                        "یک نام دلخواه برای کلید وارد کنید. متن محرمانه کلید فقط یک بار پس از ساخت نمایش داده می‌شود و روی حافظه دستگاه ذخیره نمی‌گردد."
                                    } else {
                                        "Give your key a descriptive label. Its secret token is shown once after creation and never stored on disk."
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = newKeyName,
                                    onValueChange = { newKeyName = it },
                                    label = { Text(if (isFa) "نام کلید (مثلاً: Linux Server)" else "Key Name (e.g. CLI Node)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            errorMsg = null
                                            val res = UrnetworkManager.createApiKey(context, newKeyName.ifBlank { "AS Tunnel Key" })
                                            busy = false
                                            if (res.ok) {
                                                newKeyName = ""
                                            } else {
                                                errorMsg = res.message
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.height(52.dp)
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    item {
                        Text(errorMsg!!, color = UrRed500, fontSize = 12.sp)
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "کلیدهای فعال (${apiKeys.size})" else "Active API Keys (${apiKeys.size})",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        FeatureInfoButton(
                            title = if (isFa) "کلیدهای فعال حساب" else "Active Account API Keys",
                            description = if (isFa) {
                                "تمامی کلیدهای متصل به حساب فعلی در اینجا فهرست می‌شوند. با زدن دکمه سطل زباله، دسترسی آن کلید فوراً لغو می‌شود."
                            } else {
                                "Lists all API keys registered on the active account. Deleting a key immediately revokes its access."
                            }
                        )
                    }
                }

                if (apiKeys.isEmpty()) {
                    item {
                        Text(
                            text = if (isFa) "هنوز هیچ کلید API ساخته نشده است." else "No API keys created yet.",
                            color = Muted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(20.dp)
                        )
                    }
                } else {
                    items(apiKeys, key = { it.id }) { keyItem ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = Card2,
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(keyItem.name.ifBlank { "API Key" }, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("ID: ${keyItem.id}", color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (keyItem.createTime.isNotBlank()) {
                                        Text(keyItem.createTime, color = UrBlue400, fontSize = 10.sp)
                                    }
                                }
                                IconButton(onClick = { deleteConfirm = keyItem }) {
                                    Icon(Icons.Filled.Delete, contentDescription = null, tint = UrRed500)
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

// =========================================================================
// SUB-PAGE 3: PERFORMANCE & PROVIDER MODE
// =========================================================================

@Composable
private fun UrnetworkPerformanceSubPage(
    perf: UrnetworkPerfConfig,
    isFa: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    fun update(
        windowType: String = perf.windowType,
        allowDirect: Boolean = perf.allowDirect,
        postQuantum: Boolean = perf.postQuantum,
        provideControlMode: String = perf.provideControlMode,
        provideNetworkMode: String = perf.provideNetworkMode
    ) {
        UrnetworkManager.setPerfConfig(
            context = context,
            windowType = windowType,
            allowDirect = allowDirect,
            postQuantum = postQuantum,
            provideControlMode = provideControlMode,
            provideNetworkMode = provideNetworkMode
        )
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "عملکرد و اشتراک‌گذاری P2P" else "Performance & Provider",
                onBack = onBack
            ) {
                FeatureInfoButton(
                    title = if (isFa) "عملکرد و اشتراک‌گذاری P2P" else "Performance & Provider",
                    description = if (isFa) {
                        "در این بخش نحوه انتخاب مسیرهای P2P، اتصال مستقیم یا چندمسیره، رمزنگاری پساکوانتوم و اشتراک‌گذاری پهنای‌باند (Provider) تنظیم و روی حافظه ذخیره می‌شود."
                    } else {
                        "Configure P2P routing profile, direct peer links, post-quantum handshake, and optional bandwidth provider sharing. Settings persist automatically."
                    }
                )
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Window Type
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "⚡ پروفایل پنجره مسیریابی (Window Type)" else "⚡ Routing Window Profile",
                            color = UrBlue400,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        FeatureInfoButton(
                            title = if (isFa) "پروفایل پنجره مسیریابی" else "Routing Window Profile",
                            description = if (isFa) {
                                "• هوشمند (Auto): تعادل بین سرعت و پایداری.\n• کیفیت (Quality): اولویت با نودهای پایدار و چندمسیره.\n• سرعت (Speed): اولویت با کمترین پینگ و بیشترین پهنای باند."
                            } else {
                                "• Auto: Balanced stability and speed.\n• Quality: Prefers stable multi-path nodes.\n• Speed: Prioritizes lowest latency and throughput."
                            }
                        )
                    }
                    val windowOptions = listOf(
                        Triple("auto", if (isFa) "هوشمند (Auto)" else "Auto", if (isFa) "تعادل بهینه بین پایداری و سرعت" else "Balanced stability and speed"),
                        Triple("quality", if (isFa) "کیفیت و پایداری (Quality)" else "Quality", if (isFa) "اولویت با نودهای پایدار و چندمسیره" else "Prioritizes stable multi-path nodes"),
                        Triple("speed", if (isFa) "حداکثر سرعت (Speed)" else "Speed", if (isFa) "اولویت با کمترین تاخیر و بیشترین پهنای باند" else "Prioritizes lowest latency & throughput")
                    )
                    windowOptions.forEach { (key, title, desc) ->
                        val sel = perf.windowType == key
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { update(windowType = key) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = sel,
                                onClick = { update(windowType = key) },
                                colors = RadioButtonDefaults.colors(selectedColor = UrBlue400, unselectedColor = Muted)
                            )
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(desc, color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // Direct & Post Quantum toggles
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(if (isFa) "ارتباط مستقیم P2P (Allow Direct)" else "Allow Direct P2P", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                text = if (isFa) "اتصال مستقیم بدون رله میانی در صورت امکان برای کاهش پینگ" else "Direct peer connection when NAT permits to reduce latency",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                        FeatureInfoButton(
                            title = if (isFa) "ارتباط مستقیم (Allow Direct)" else "Allow Direct P2P",
                            description = if (isFa) {
                                "در صورت فعال بودن، اگر NAT اجازه دهد بدون رله میانی به نود مقصد وصل می‌شود. روی برخی شبکه‌های محدود یا همراه، خاموش بودن آن (پیش‌فرض) اتصال پایدارتری از طریق رله می‌سازد."
                            } else {
                                "Allows direct peer-to-peer links bypassing intermediate relays when NAT allows. Leaving it OFF (default) improves reliability behind strict firewalls/CGNAT."
                            }
                        )
                        Switch(
                            checked = perf.allowDirect,
                            onCheckedChange = { update(allowDirect = it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = UrBlue500)
                        )
                    }
                    Divider(color = CardBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(if (isFa) "رمزنگاری پساکوانتوم (Post-Quantum)" else "Post-Quantum Encryption", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                text = if (isFa) "مقاوم در برابر حملات کوانتومی (ممکن است کمی سربار اضافه کند)" else "Quantum-resistant handshake encryption",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                        FeatureInfoButton(
                            title = if (isFa) "رمزنگاری پساکوانتوم" else "Post-Quantum Encryption",
                            description = if (isFa) {
                                "از تبادل کلید مقاوم در برابر پردازش کوانتومی در لایه تونل URnetwork استفاده می‌کند (پیش‌فرض فعال)."
                            } else {
                                "Enables quantum-resistant key exchange for URnetwork tunnel sessions (enabled by default)."
                            }
                        )
                        Switch(
                            checked = perf.postQuantum,
                            onCheckedChange = { update(postQuantum = it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = UrPinkDeep)
                        )
                    }
                }
            }

            // Provider Sharing
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "🌐 اشتراک‌گذاری اینترنت (Provider Mode)" else "🌐 Share Bandwidth (Provider Mode)",
                            color = UrGreen300,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (perf.provideState.isNotBlank()) {
                            Badge(perf.provideState, UrGreen300)
                        }
                        FeatureInfoButton(
                            title = if (isFa) "حالت اشتراک‌گذاری (Provider)" else "Bandwidth Provider Mode",
                            description = if (isFa) {
                                "در صورت فعال‌سازی، بخشی از اینترنت آزاد شما برای کمک به شبکه URnetwork به اشتراک گذاشته می‌شود و بسته به سیاست شبکه ممکن است امتیاز یا حجم بدهد. برای مصرف کمتر باتری و حجم، روی «خاموش» بگذارید."
                            } else {
                                "Shares spare bandwidth with the URnetwork mesh as a provider node. Keep it on 'Off (Never)' for minimal battery and data usage."
                            }
                        )
                    }
                    val provideModes = listOf(
                        "never" to (if (isFa) "خاموش (Never)" else "Off (Never)"),
                        "auto" to (if (isFa) "هوشمند (Auto)" else "Auto"),
                        "always" to (if (isFa) "همیشه فعال (Always)" else "Always"),
                        "network" to (if (isFa) "طبق نوع شبکه" else "By Network")
                    )
                    provideModes.forEach { (key, label) ->
                        val sel = perf.provideControlMode == key
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { update(provideControlMode = key) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = sel,
                                onClick = { update(provideControlMode = key) },
                                colors = RadioButtonDefaults.colors(selectedColor = UrGreen300, unselectedColor = Muted)
                            )
                            Text(label, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }

                    if (perf.provideControlMode != "never") {
                        Divider(color = CardBorder)
                        Text(
                            text = if (isFa) "شبکه مجاز برای اشتراک‌گذاری:" else "Allowed Provider Network:",
                            color = Muted,
                            fontSize = 11.sp
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("wifi" to "Wi-Fi", "all" to (if (isFa) "همه (Wi-Fi + سیم‌کارت)" else "All Networks")).forEach { (k, lbl) ->
                                val sel = perf.provideNetworkMode == k
                                Surface(
                                    onClick = { update(provideNetworkMode = k) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (sel) UrBlue500.copy(0.24f) else Card2,
                                    border = BorderStroke(1.dp, if (sel) UrBlue400 else CardBorder)
                                ) {
                                    Text(
                                        text = lbl,
                                        color = if (sel) UrBlue400 else Muted,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// SUB-PAGE 4: PROTOCOL (VLESS Bridge, Control DoH, Control IP Family)
// =========================================================================

@Composable
private fun UrnetworkProtocolSubPage(
    protocol: UrnetworkProtocolConfig,
    isFa: Boolean,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var vlessEnabled by remember(protocol.vlessEnabled) { mutableStateOf(protocol.vlessEnabled) }
    var vlessUri by remember(protocol.vlessLink) { mutableStateOf(protocol.vlessLink) }
    var dohInput by remember(protocol.controlDohUrls) {
        mutableStateOf(protocol.controlDohUrls.joinToString("\n"))
    }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "پروتکل، VLESS و DoH کنترل" else "Protocol, VLESS & Control DoH",
                onBack = onBack
            ) {
                FeatureInfoButton(
                    title = if (isFa) "تنظیمات پروتکل و انتقال URnetwork" else "URnetwork Protocol & Transport",
                    description = if (isFa) {
                        "نوع پروتکل انتقال تونل (Auto، H1/TLS، H3/QUIC، DNS یا DNSPump)، پل VLESS، نسخه IP (IPv4/IPv6) و سرورهای DoH صفحه کنترل را از اینجا تنظیم کنید. همه تغییرات ذخیره می‌شوند."
                    } else {
                        "Configure URnetwork transport protocol (Auto, H1/TLS, H3/QUIC, DNS, DNSPump), VLESS bridge, control IP family, and Control DoH URLs. All settings persist."
                    }
                )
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 0. Transport Protocol Mode
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, UrBlue400.copy(0.45f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 6.dp)) {
                            Text(
                                text = if (isFa) "🚀 پروتکل انتقال تونل (Transport Mode)" else "🚀 Tunnel Transport Mode",
                                color = UrBlue400,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            if (protocol.transportStatusSummary.isNotBlank()) {
                                Text(
                                    text = protocol.transportStatusSummary,
                                    color = Muted,
                                    fontSize = 10.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (protocol.activeTransportMode.isNotBlank()) {
                            Badge(protocol.activeTransportMode.uppercase(Locale.US), UrGreen300)
                        }
                        FeatureInfoButton(
                            title = if (isFa) "پروتکل‌های انتقال URnetwork" else "URnetwork Transport Modes",
                            description = if (isFa) {
                                "• Auto (هوشمند): بهترین حالت بین QUIC و TLS را انتخاب می‌کند و در اتصال هوشمند روی این شبکه به‌صورت خودکار به H1 یا DNSPump سوئیچ می‌کند.\n" +
                                "• H1 (TLS/TCP 443): شبیه ترافیک HTTPS عادی؛ بهترین گزینه وقتی UDP یا QUIC محدود است.\n" +
                                "• H3 (QUIC/UDP): سریع‌ترین پروتکل روی شبکه‌های آزاد بدون محدودیت UDP.\n" +
                                "• DNS / DNSPump: تانل از طریق DNS برای شبکه‌های بسیار محدود و فیلترشده."
                            } else {
                                "• Auto: Automatically negotiates best transport and fails over to H1/DNSPump during Smart Connect.\n" +
                                "• H1 (TLS/TCP 443): Looks like standard HTTPS; best when UDP/QUIC is throttled or blocked.\n" +
                                "• H3 (QUIC/UDP): Lowest latency over unrestricted networks.\n" +
                                "• DNS / DNSPump: DNS-encapsulated fallback for heavily filtered networks."
                            }
                        )
                    }

                    val transportModes = listOf(
                        Triple("auto", if (isFa) "خودکار / هوشمند (Auto)" else "Auto (Smart Failover)", if (isFa) "آزمایش خودکار بهترین پروتکل و حافظه شبکه" else "Adaptive selection + per-network memory"),
                        Triple("h1", "H1 · TLS / TCP 443", if (isFa) "پایدارترین گزینه برای اینترنت ایران و شبکه‌های محدود UDP" else "Most reliable HTTPS/TLS fallback over TCP 443"),
                        Triple("h3", "H3 · QUIC / UDP", if (isFa) "بیشترین سرعت در صورت باز بودن پورت UDP" else "Fastest UDP/QUIC transport on open networks"),
                        Triple("dns", "DNS Transport", if (isFa) "عبور کنترل و انتقال از بستر DNS" else "DNS-based transport tunnel"),
                        Triple("dnspump", "DNS Pump (اضطراری)", if (isFa) "حالت نفوذ عمیق برای شبکه‌هایی که H1/H3 مسدودند" else "Deep fallback when H1/H3 are blocked")
                    )
                    transportModes.forEach { (modeKey, label, desc) ->
                        val sel = (protocol.transportMode.ifBlank { "auto" }) == modeKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    UrnetworkManager.setTransportMode(context, modeKey, persist = true)
                                    onNotice(if (isFa) "✅ پروتکل انتقال روی ${modeKey.uppercase(Locale.US)} ذخیره شد" else "✅ Transport set to ${modeKey.uppercase(Locale.US)}")
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = sel,
                                onClick = {
                                    UrnetworkManager.setTransportMode(context, modeKey, persist = true)
                                    onNotice(if (isFa) "✅ پروتکل انتقال روی ${modeKey.uppercase(Locale.US)} ذخیره شد" else "✅ Transport set to ${modeKey.uppercase(Locale.US)}")
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = UrBlue400, unselectedColor = Muted)
                            )
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(label, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(desc, color = Muted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            // 1. VLESS Transport Bridge
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (vlessEnabled) UrGreen300.copy(0.5f) else CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(if (isFa) "🛡️ پل ارتباطی VLESS (اختیاری)" else "🛡️ VLESS Bridge (Optional)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                text = if (isFa) "عبور ترافیک کنترل و انتقال URnetwork از روی لینک vless://" else "Route URnetwork control & transport through a vless:// link",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                        FeatureInfoButton(
                            title = if (isFa) "پل ارتباطی VLESS" else "VLESS Transport Bridge",
                            description = if (isFa) {
                                "اگر دسترسی مستقیم به هسته یا گره‌های URnetwork مسدود است، می‌توانید لینک vless:// شخصی خود را وارد کنید تا ترافیک کنترل و انتقال URnetwork از آن عبور کند."
                            } else {
                                "Optional vless:// proxy bridge used when direct access to URnetwork control or relays is restricted."
                            }
                        )
                        Switch(
                            checked = vlessEnabled,
                            onCheckedChange = { enabled ->
                                vlessEnabled = enabled
                                if (!enabled) {
                                    scope.launch {
                                        busy = true
                                        val res = UrnetworkManager.setVless(context, false, vlessUri)
                                        busy = false
                                        feedback = res.ok to res.message
                                    }
                                }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = UrGreen300)
                        )
                    }

                    if (protocol.vlessSummary.isNotBlank()) {
                        Badge(protocol.vlessSummary, UrBlue400)
                    }

                    OutlinedTextField(
                        value = vlessUri,
                        onValueChange = { vlessUri = it },
                        label = { Text("vless://uuid@host:port?...") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !busy && vlessUri.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    busy = true
                                    val res = UrnetworkManager.validateVless(context, vlessUri)
                                    busy = false
                                    feedback = res.ok to res.message
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (isFa) "بررسی لینک" else "Validate", color = UrBlue400, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    val res = UrnetworkManager.setVless(context, vlessEnabled, vlessUri)
                                    busy = false
                                    feedback = res.ok to res.message
                                    if (res.ok) onNotice(if (isFa) "✅ تنظیمات VLESS ذخیره شد" else "✅ VLESS saved")
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (isFa) "اعمال و ذخیره" else "Apply", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 2. Control Plane IP Family Policy
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "🌐 نسخه IP صفحه کنترل (Control IP Family)" else "🌐 Control Plane IP Family",
                            color = UrBlue400,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (protocol.ipFamilyStatus.isNotBlank()) {
                            Badge(protocol.ipFamilyStatus, Muted)
                        }
                        FeatureInfoButton(
                            title = if (isFa) "نسخه IP صفحه کنترل" else "Control Plane IP Family",
                            description = if (isFa) {
                                "مشخص می‌کند اتصال به سرورهای کنترل URnetwork با IPv4، IPv6 یا خودکار برقرار شود. در حالت «خودکار»، اگر دستگاه شما IPv6 فعال نداشته باشد به صورت خودکار روی IPv4 قفل می‌شود تا اتصال کند نشود."
                            } else {
                                "Controls whether URnetwork control sockets use IPv4, IPv6, or Auto. In Auto, the runtime locks to IPv4 automatically when global IPv6 is unavailable."
                            }
                        )
                    }
                    val policies = listOf(
                        0L to (if (isFa) "خودکار (Auto Dual-Stack)" else "Auto Dual-Stack"),
                        1L to (if (isFa) "فقط IPv4 (Force IPv4)" else "Force IPv4"),
                        2L to (if (isFa) "فقط IPv6 (Force IPv6)" else "Force IPv6")
                    )
                    policies.forEach { (pol, lbl) ->
                        val sel = protocol.ipFamilyPolicy == pol
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { UrnetworkManager.setControlIpFamilyPolicy(context, pol) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = sel,
                                onClick = { UrnetworkManager.setControlIpFamilyPolicy(context, pol) },
                                colors = RadioButtonDefaults.colors(selectedColor = UrBlue400, unselectedColor = Muted)
                            )
                            Text(lbl, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }

            // 3. Control Plane DoH URLs
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "🔒 آدرس‌های DoH برای ارتباط کنترل (Control DoH)" else "🔒 Control Plane DoH URLs",
                            color = UrPink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        FeatureInfoButton(
                            title = if (isFa) "سرورهای DoH صفحه کنترل" else "Control Plane DoH URLs",
                            description = if (isFa) {
                                "نشانی‌های DNS-over-HTTPS برای پیدا کردن امن آی‌پی سرورهای اصلی URnetwork قبل از برقراری تونل (در هر خط یک آدرس وارد کنید)."
                            } else {
                                "DNS-over-HTTPS endpoints used to securely resolve URnetwork control & relay hosts before the tunnel comes up."
                            }
                        )
                    }
                    OutlinedTextField(
                        value = dohInput,
                        onValueChange = { dohInput = it },
                        label = { Text("https://cloudflare-dns.com/dns-query") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                dohInput = "https://cloudflare-dns.com/dns-query\nhttps://dns.google/dns-query"
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isFa) "پیشنهادی (CF + Google)" else "Preset (CF + Google)", color = UrBlue400, fontSize = 11.sp)
                        }
                        Button(
                            enabled = !busy,
                            onClick = {
                                val urls = dohInput.lines().map { it.trim() }.filter { it.isNotBlank() }
                                scope.launch {
                                    busy = true
                                    val res = UrnetworkManager.setControlDohUrls(context, urls)
                                    busy = false
                                    feedback = res.ok to res.message
                                    if (res.ok) onNotice(if (isFa) "✅ آدرس‌های DoH کنترل به‌روز شد" else "✅ Control DoH updated")
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.save), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            feedback?.let { (ok, msg) ->
                if (msg.isNotBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = (if (ok) UrGreen300 else UrRed500).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, (if (ok) UrGreen300 else UrRed500).copy(alpha = 0.5f))
                    ) {
                        Text(msg, color = if (ok) UrGreen300 else UrRed500, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
}

// =========================================================================
// SUB-PAGE 5: QUICK SETTINGS TILE
// =========================================================================

@Composable
private fun UrnetworkTileSubPage(
    isFa: Boolean,
    useSmartTile: Boolean,
    vpnPhase: UrnetworkVpnPhase,
    selectedLoc: UrnetworkLocation?,
    exitCountryCode: String,
    exitCountryName: String,
    locale: Locale,
    onSelectSmartTile: (Boolean) -> Unit,
    bannerMessage: String?,
    onBannerMessage: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var tileEnabled by remember {
        mutableStateOf(QuickTileHelper.isTileEnabled(context, UrnetworkTileService::class.java))
    }

    var lastTapTime by remember { mutableLongStateOf(0L) }
    val debounceClick: (() -> Unit) -> Unit = { action ->
        val now = System.currentTimeMillis()
        if (now - lastTapTime >= 450L) {
            lastTapTime = now
            action()
        }
    }

    val isConnected = vpnPhase == UrnetworkVpnPhase.CONNECTED
    val isActive = isConnected || vpnPhase == UrnetworkVpnPhase.CONNECTING
    val targetCode = (if (isConnected) exitCountryCode else null)?.takeIf { it.length == 2 }
        ?: selectedLoc?.countryCode?.takeIf { it.length == 2 }
    val selectedPlace = targetCode?.let { GeoLabel.countryFromCode(it, locale) }
    val targetLabel = when {
        isConnected && selectedPlace != null -> "${selectedPlace.flag} ${selectedPlace.name}"
        isConnected && exitCountryName.isNotBlank() -> "🌐 $exitCountryName"
        selectedPlace != null -> "${selectedPlace.flag} ${selectedPlace.name}"
        selectedLoc != null -> selectedLoc.name.ifBlank { selectedLoc.countryCode }
        else -> null
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "عملیات کنترل سنتر (URnetwork AS)" else "Control Center (URnetwork AS)",
                onBack = onBack
            ) {
                FeatureInfoButton(
                    title = if (isFa) "عملیات کاشی کنترل سنتر URnetwork" else "URnetwork Quick Settings Tile Action",
                    description = if (isFa) {
                        "کاشی «URnetwork AS» با لوگوی اختصاصی URnetwork در پنل کنترل سنتر اندروید قرار می‌گیرد و بدون باز کردن برنامه، VPN را قطع یا وصل می‌کند.\n\n" +
                        "• اتصال هوشمند: سریع‌ترین گره پاسخ‌گو را پیدا و متصل می‌کند.\n" +
                        "• اتصال دستی: مستقیم به آخرین گره انتخاب‌شده در تب URnetwork وصل می‌شود.\n\n" +
                        "نگه داشتن انگشت روی کاشی، مستقیم بخش URnetwork را باز می‌کند."
                    } else {
                        "Places the 'URnetwork AS' tile in Android Quick Settings to toggle URnetwork VPN without opening the app.\n\n" +
                        "• Smart Connect: Finds and connects to the fastest responding URnetwork node.\n" +
                        "• Manual Connect: Connects straight to your last selected URnetwork node."
                    }
                )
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
            if (!bannerMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = UrBlue500.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(bannerMessage, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("✕", color = Muted, fontSize = 14.sp, modifier = Modifier.clickable { onDismissBanner() }.padding(4.dp))
                    }
                }
            }

            // 1. Live Android Quick Settings Control Center Preview (TunnelBear style)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = CardBg,
                border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.48f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UrnetworkBrandIcon(modifier = Modifier.size(22.dp), tint = UrBlue400, accent = UrPink)
                            Text(
                                text = if (isFa) "پیش‌نمایش کاشی کنترل سنتر" else "Control Center Tile Preview",
                                color = TextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                        Badge(
                            text = if (tileEnabled) (if (isFa) "فعال" else "Enabled") else (if (isFa) "غیرفعال" else "Disabled"),
                            color = if (tileEnabled) UrGreen300 else UrRed500
                        )
                    }

                    // Simulated Android QS Pill Tile using URnetwork official stepped emblem
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, if (isActive) UrBlue400.copy(alpha = 0.72f) else CardBorder)
                    ) {
                        val tileBrush = if (isActive) {
                            Brush.horizontalGradient(listOf(UrBlue500, UrPinkDeep))
                        } else {
                            Brush.horizontalGradient(listOf(Card2, SubCardBg))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(tileBrush, RoundedCornerShape(24.dp))
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(if (isActive) Color.Black.copy(alpha = 0.24f) else UrBlue500.copy(alpha = 0.16f))
                                    .border(1.dp, if (isActive) Color.White.copy(alpha = 0.38f) else UrBlue400.copy(alpha = 0.45f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_qs_tile_urnetwork),
                                    contentDescription = "URnetwork Tile Icon",
                                    tint = if (isActive) Color.White else UrBlue400,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "URnetwork AS",
                                    color = if (isActive) Color.White else TextPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp
                                )
                                val subtitle = when {
                                    isConnected -> if (targetLabel != null) {
                                        if (isFa) "متصل • $targetLabel" else "Connected • $targetLabel"
                                    } else {
                                        if (isFa) "متصل • P2P VPN" else "Connected • P2P VPN"
                                    }
                                    isActive -> if (isFa) "در حال اتصال…" else "Connecting…"
                                    useSmartTile -> if (isFa) "حالت هوشمند · سریع‌ترین گره URnetwork" else "Smart Mode · Fastest URnetwork node"
                                    targetLabel != null -> if (isFa) "حالت دستی · $targetLabel" else "Manual Mode · $targetLabel"
                                    else -> if (isFa) "حالت دستی · آخرین گره انتخابی" else "Manual Mode · Last selected node"
                                }
                                Text(
                                    text = subtitle,
                                    color = if (isActive) Color.White.copy(alpha = 0.88f) else Muted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (isActive) Color.Black.copy(alpha = 0.26f) else SubCardBg,
                                border = BorderStroke(1.dp, if (isActive) Color.White.copy(alpha = 0.25f) else CardBorder)
                            ) {
                                Text(
                                    text = if (isConnected) (if (isFa) "روشن" else "ON") else (if (isFa) "آماده" else "READY"),
                                    color = if (isConnected) Color.White else UrBlue400,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Tile Click Behavior Section (TunnelBear card style)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isFa) "عملکرد لمس کاشی در کنترل سنتر" else "Tile Tap Action",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )

                    val activeTag = if (isFa) "فعال" else "Active"
                    UrnetworkTileModeOptionRow(
                        selected = useSmartTile,
                        emoji = "⚡",
                        title = stringResource(R.string.smart_tile_option_smart),
                        description = if (isFa) "هنگام زدن دکمه در کنترل سنتر، سریع‌ترین گره URnetwork را پیدا و متصل می‌کند"
                        else "Finds and connects to the lowest-ping URnetwork node from Quick Settings",
                        activeLabel = activeTag,
                        onClick = {
                            debounceClick {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectSmartTile(true)
                            }
                        }
                    )

                    UrnetworkTileModeOptionRow(
                        selected = !useSmartTile,
                        emoji = selectedPlace?.flag ?: "🎛️",
                        title = stringResource(R.string.smart_tile_option_manual),
                        description = if (targetLabel != null) {
                            if (isFa) "اتصال مستقیم به $targetLabel" else "Connect directly to $targetLabel"
                        } else {
                            if (isFa) "مستقیم به آخرین گره انتخاب‌شده در تب URnetwork متصل می‌شود"
                            else "Connects directly to your last manually chosen URnetwork node"
                        },
                        activeLabel = activeTag,
                        onClick = {
                            debounceClick {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectSmartTile(false)
                            }
                        }
                    )
                }
            }

            // 3. Quick Settings Management Actions Card (3-button TunnelBear layout)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isFa) "مدیریت کاشی در گوشی" else "Device Quick Settings Actions",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )

                    Button(
                        onClick = {
                            QuickTileHelper.enableAndRequestAddTile(
                                context = context,
                                serviceClass = UrnetworkTileService::class.java,
                                label = "URnetwork AS",
                                isFa = isFa,
                                iconRes = R.drawable.ic_qs_tile_urnetwork
                            ) { msg ->
                                tileEnabled = QuickTileHelper.isTileEnabled(context, UrnetworkTileService::class.java)
                                UrnetworkTileService.refresh(context)
                                onBannerMessage(msg)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.horizontalGradient(listOf(UrBlue500, UrPinkDeep)), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isFa) "➕ افزودن به کنترل سنتر" else "➕ Add to Quick Settings",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                UrnetworkTileService.refresh(context)
                                tileEnabled = QuickTileHelper.isTileEnabled(context, UrnetworkTileService::class.java)
                                onBannerMessage(
                                    if (isFa) "✅ آیکون و وضعیت کاشی «URnetwork AS» تازه‌سازی شد."
                                    else "✅ «URnetwork AS» tile icon & state refreshed."
                                )
                            },
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = if (isFa) "🔄 تازه‌سازی کاشی" else "🔄 Refresh Tile",
                                color = UrBlue400,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                QuickTileHelper.disableTile(
                                    context = context,
                                    serviceClass = UrnetworkTileService::class.java,
                                    label = "URnetwork AS",
                                    isFa = isFa
                                ) { msg ->
                                    tileEnabled = QuickTileHelper.isTileEnabled(context, UrnetworkTileService::class.java)
                                    onBannerMessage(msg)
                                }
                            },
                            enabled = tileEnabled,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (tileEnabled) UrRed500.copy(alpha = 0.55f) else CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (tileEnabled) UrRed500 else Muted)
                        ) {
                            Text(
                                text = if (isFa) "🗑️ حذف کاشی" else "🗑️ Remove Tile",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }

                    Text(
                        text = if (isFa) "نکته: اگر از قبل کاشی در کنترل سنتر دارید، با یک بار «تازه‌سازی کاشی» آیکون جدید URnetwork نمایش داده می‌شود؛ نگه داشتن انگشت روی آن هم تب URnetwork را باز می‌کند."
                        else "Tip: If the tile is already pinned, tap Refresh Tile to display the new URnetwork icon; long-press it to jump straight to URnetwork VPN.",
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun UrnetworkTileModeOptionRow(
    selected: Boolean,
    emoji: String,
    title: String,
    description: String,
    activeLabel: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = if (selected) UrBlue500.copy(alpha = 0.14f) else Card2,
        border = BorderStroke(1.dp, if (selected) UrBlue400 else CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (selected) UrBlue500.copy(alpha = 0.22f) else SubCardBg),
                contentAlignment = Alignment.Center
            ) {
                Text(emoji, fontSize = 17.sp)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
                    if (selected) Badge(activeLabel, UrGreen300)
                }
                Text(description, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(selectedColor = UrBlue400, unselectedColor = Muted)
            )
        }
    }
}

// =========================================================================
// SUB-PAGE 6: ISOLATED CONNECTION HISTORY
// =========================================================================

@Composable
private fun UrnetworkHistorySubPage(
    isFa: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val historyList by UrnetworkHistoryStore.history.collectAsState()
    val lifetimeMap by UrnetworkHistoryStore.lifetimeServerStats.collectAsState()
    val serviceRunning by UrnetworkManager.serviceRunning.collectAsState()
    val status by UrnetworkManager.status.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    var ticker by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        UrnetworkHistoryStore.load(context)
        while (true) {
            delay(1_000L)
            ticker++
        }
    }

    val liveRx = if (serviceRunning) status.totalDown else 0L
    val liveTx = if (serviceRunning) status.totalUp else 0L

    val (totalRx, totalTx) = remember(historyList, lifetimeMap, ticker, liveRx, liveTx) {
        UrnetworkHistoryStore.getLifetimeUsageBytes(liveRx, liveTx)
    }
    val totalDurationSec = remember(historyList, lifetimeMap, ticker) {
        UrnetworkHistoryStore.getTotalLifetimeDurationSeconds()
    }
    val totalSessions = remember(historyList, lifetimeMap) {
        UrnetworkHistoryStore.getTotalLifetimeSessions()
    }
    val serverUsageMap = remember(historyList, lifetimeMap, ticker, liveRx, liveTx) {
        UrnetworkHistoryStore.getPerServerLifetimeUsage(liveRx, liveTx)
    }
    val intelByServer = remember(historyList) {
        UrnetworkHistoryStore.getConnectionIntelligence().associateBy { it.serverName }
    }
    val sortedServers = remember(serverUsageMap) {
        serverUsageMap.values.sortedByDescending { it.totalRx + it.totalTx }
    }
    val maxServerBytes = remember(sortedServers) {
        sortedServers.maxOfOrNull { it.totalRx + it.totalTx }?.coerceAtLeast(1L) ?: 1L
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(if (isFa) "پاک‌سازی تاریخچه URnetwork" else "Clear URnetwork History", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(if (isFa) "تمام سوابق و آمار اتصال URnetwork پاک می‌شود (تاثیری بر TunnelBear و Mozilla ندارد)." else "Clears all URnetwork logs and stats only.", color = TextPrimary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    UrnetworkHistoryStore.clear(context)
                    confirmClear = false
                }) {
                    Text(if (isFa) "پاک‌سازی" else "Clear", color = UrRed500, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(if (isFa) "انصراف" else "Cancel", color = Muted) }
            },
            containerColor = CardBg
        )
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "تاریخچه اتصالات URnetwork" else "URnetwork History",
                onBack = onBack
            ) {
                if (historyList.isNotEmpty() || lifetimeMap.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text(if (isFa) "پاک‌سازی" else "Clear", color = UrRed500, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                FeatureInfoButton(
                    title = if (isFa) "تاریخچه مستقل URnetwork" else "Isolated URnetwork History",
                    description = if (isFa) {
                        "تمام نشست‌ها، زمان اتصال، پینگ، آی‌پی خروجی و مصرف هر گره در URnetwork به صورت کاملاً جداگانه از TunnelBear و Mozilla ثبت می‌شود."
                    } else {
                        "Logs URnetwork sessions, latency, exit IPs, and per-location usage independently from TunnelBear and Mozilla VPN."
                    }
                )
            }
        },
        containerColor = Bg
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (isFa) "خلاصه کل URnetwork" else "URnetwork Lifetime Summary", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Badge(if (isFa) "مجزا" else "Isolated", UrGreen300)
                                FeatureInfoButton(
                                    title = if (isFa) "آمار تجمعی URnetwork" else "URnetwork Lifetime Stats",
                                    description = if (isFa) {
                                        "مجموع ترافیک دریافتی و ارسالی، تعداد نشست‌ها و زمان کل اتصال از تمام جلسات URnetwork."
                                    } else {
                                        "Cumulative download/upload bytes, session count, and connected time across all URnetwork sessions."
                                    }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column {
                                Text(stringResource(R.string.history_total_data), color = Muted, fontSize = 11.sp)
                                Text(formatTrafficSize(totalRx + totalTx), color = UrBlue400, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("▼ ${formatTrafficSize(totalRx)}", color = UrGreen300, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text("▲ ${formatTrafficSize(totalTx)}", color = UrPink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Divider(color = CardBorder)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f).background(Card2, RoundedCornerShape(12.dp)).padding(10.dp)) {
                                Text(if (isFa) "نشست‌ها" else "Sessions", color = Muted, fontSize = 10.sp)
                                Text("$totalSessions", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                            Column(Modifier.weight(1.5f).background(Card2, RoundedCornerShape(12.dp)).padding(10.dp)) {
                                Text(stringResource(R.string.today_total_connected), color = Muted, fontSize = 10.sp)
                                Text(
                                    text = if (totalDurationSec > 0) UrnetworkHistoryStore.formatDuration(totalDurationSec, !isFa) else "—",
                                    color = UrBlue400,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (sortedServers.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "مصرف به تفکیک گره URnetwork" else "Per-Location URnetwork Usage",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        FeatureInfoButton(
                            title = if (isFa) "مصرف به تفکیک گره" else "Per-Location Usage",
                            description = if (isFa) {
                                "میزان ترافیک، مدت اتصال و نرخ موفقیت اتصال هر کشور/گره URnetwork را نمایش می‌دهد."
                            } else {
                                "Shows total bytes, connected duration, and connection success rate for each URnetwork location."
                            }
                        )
                    }
                }
                items(sortedServers, key = { "${it.serverFlag}_${it.serverName}" }) { usage ->
                    val serverTotal = usage.totalRx + usage.totalTx
                    val frac = (serverTotal.toFloat() / maxServerBytes.toFloat()).coerceIn(0.04f, 1f)
                    val intel = intelByServer[usage.serverName]
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = Card2,
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                    Text(usage.serverFlag, fontSize = 20.sp)
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(usage.serverName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (intel != null) {
                                                val rCol = if (intel.successRatePercent >= 80) UrGreen300 else if (intel.successRatePercent >= 50) Amber else UrRed500
                                                Badge("${intel.successRatePercent}%", rCol)
                                            }
                                        }
                                        Text(
                                            stringResource(R.string.history_session_count, usage.sessionCount) + " • " + UrnetworkHistoryStore.formatDuration(usage.totalDurationSeconds, !isFa),
                                            color = Muted,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Text(formatTrafficSize(serverTotal), color = UrBlue400, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            LinearProgressIndicator(
                                progress = frac,
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                color = UrBlue400,
                                trackColor = CardBorder
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.history_recent_sessions),
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }

            if (historyList.isEmpty()) {
                item {
                    Text(
                        text = if (isFa) "هنوز سابقه اتصالی در URnetwork ثبت نشده است." else "No URnetwork sessions recorded yet.",
                        color = Muted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(28.dp)
                    )
                }
            } else {
                items(historyList, key = { it.id }) { item ->
                    val statusColor = when (item.status) {
                        "ACTIVE", "COMPLETED" -> UrGreen300
                        "SWITCHED" -> UrBlue400
                        "FAILED" -> UrRed500
                        else -> Amber
                    }
                    val statusLabel = when (item.status) {
                        "ACTIVE" -> stringResource(R.string.status_connected)
                        "COMPLETED" -> stringResource(R.string.status_history_completed)
                        "SWITCHED" -> stringResource(R.string.status_history_switched)
                        "FAILED" -> stringResource(R.string.status_history_failed)
                        else -> stringResource(R.string.status_history_interrupted)
                    }
                    val durText = if (item.status == "ACTIVE") {
                        UrnetworkHistoryStore.formatDuration(((System.currentTimeMillis() - item.startTimeMs) / 1000L).coerceAtLeast(0L), !isFa)
                    } else {
                        UrnetworkHistoryStore.formatDuration(item.durationSeconds, !isFa)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = CardBg,
                        border = BorderStroke(1.dp, if (item.status == "ACTIVE") UrGreen300.copy(alpha = 0.55f) else CardBorder)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                    Text(item.serverFlag, fontSize = 18.sp)
                                    Text(item.serverName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Badge(statusLabel, statusColor)
                            }
                            val meta = listOfNotNull(
                                item.protocol,
                                item.latencyMs?.let { "$it ms" },
                                item.networkType?.takeIf { it.isNotBlank() },
                                item.exitIp?.takeIf { it.isNotBlank() }
                            ).joinToString(" • ")
                            Text(meta, color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "${UrnetworkHistoryStore.formatTime(item.startTimeMs)} → ${item.endTimeMs?.let { UrnetworkHistoryStore.formatTime(it) } ?: stringResource(R.string.status_now)} • ${UrnetworkHistoryStore.formatDate(item.startTimeMs)}",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                                Text(durText, color = UrBlue400, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

// =========================================================================
// SUB-PAGE 7: ISOLATED DATA USAGE
// =========================================================================

@Composable
private fun UrnetworkDataUsageSubPage(
    isFa: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val totalUpdated by UrnetworkDataUsageTracker.totalUpdated.collectAsState()
    val lifetimeRx by UrnetworkDataUsageTracker.lifetimeRx.collectAsState()
    val lifetimeTx by UrnetworkDataUsageTracker.lifetimeTx.collectAsState()
    var showResetDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        UrnetworkDataUsageTracker.load(context)
    }

    val usageIntervals = remember(totalUpdated, isFa) {
        val gb = 1024L * 1024L * 1024L
        val nowMs = System.currentTimeMillis()
        listOf(
            Triple(if (isFa) "امروز (۲۴ ساعت گذشته)" else "Today (Last 24h)", JalaliDate.formatRange(1, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 1) to 5 * gb),
            Triple(if (isFa) "۷ روز گذشته" else "Last 7 Days", JalaliDate.formatRange(7, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 7) to 25 * gb),
            Triple(if (isFa) "۱۵ روز گذشته" else "Last 15 Days", JalaliDate.formatRange(15, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 15) to 50 * gb),
            Triple(if (isFa) "۱ ماه گذشته" else "Last 1 Month", JalaliDate.formatRange(30, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 30) to 100 * gb),
            Triple(if (isFa) "۳ ماه گذشته" else "Last 3 Months", JalaliDate.formatRange(90, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 90) to 300 * gb),
            Triple(if (isFa) "۶ ماه گذشته" else "Last 6 Months", JalaliDate.formatRange(180, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 180) to 600 * gb),
            Triple(if (isFa) "۱ سال گذشته" else "Last 1 Year", JalaliDate.formatRange(365, nowMs, isFa), UrnetworkDataUsageTracker.getRxTxForDays(context, 365) to 1200 * gb)
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(if (isFa) "بازنشانی مصرف داده URnetwork" else "Reset URnetwork Data Usage", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text(if (isFa) "تمام آمار ترافیک ثبت‌شده URnetwork صفر می‌شود." else "Resets URnetwork traffic counters only.", color = Color.White, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    UrnetworkDataUsageTracker.reset(context)
                    showResetDialog = false
                }) {
                    Text(if (isFa) "پاک‌سازی" else "Clear", color = UrRed500, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text(if (isFa) "انصراف" else "Cancel", color = Muted) }
            },
            containerColor = CardBg
        )
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "جزئیات مصرف داده URnetwork" else "URnetwork Data Usage",
                onBack = onBack
            ) {
                Badge(if (isFa) "مجزا" else "Isolated", UrGreen300)
                FeatureInfoButton(
                    title = if (isFa) "مصرف داده مجزای URnetwork" else "Isolated URnetwork Data Usage",
                    description = if (isFa) {
                        "ترافیک مصرفی بخش URnetwork بر اساس بازه‌های روزانه، هفتگی، ماهانه و سالانه به تاریخ شمسی/میلادی محاسبه می‌شود و با مصرف TunnelBear/Mozilla تداخل ندارد."
                    } else {
                        "Tracks URnetwork bandwidth independently across daily, weekly, monthly, and yearly windows."
                    }
                )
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, UrBlue400.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (isFa) "مجموع کل URnetwork" else "Total URnetwork Traffic", color = Muted, fontSize = 11.sp)
                        Text(formatTrafficSize(lifetimeRx + lifetimeTx), color = UrBlue400, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("▼ ${formatTrafficSize(lifetimeRx)}", color = UrGreen300, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("▲ ${formatTrafficSize(lifetimeTx)}", color = UrPink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        FeatureInfoButton(
                            title = if (isFa) "مجموع ترافیک URnetwork" else "Total URnetwork Traffic",
                            description = if (isFa) {
                                "آمار تجمیعی دانلود (▼) و آپلود (▲) ثبت‌شده در هسته URnetwork. در صورت نیاز می‌توانید از دکمه پایین آن را صفر کنید."
                            } else {
                                "Cumulative download (▼) and upload (▲) recorded for URnetwork. You can reset these counters below."
                            }
                        )
                    }
                }
            }

            usageIntervals.forEach { (label, range, pairAndCap) ->
                val (rxTx, refCap) = pairAndCap
                val total = rxTx.first + rxTx.second
                val cap = maxOf(refCap, total.coerceAtLeast(1L))
                val frac = (total.toFloat() / cap.toFloat()).coerceIn(0f, 1f)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(range, color = Muted, fontSize = 10.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(formatTrafficSize(total), color = UrBlue400, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("▼ ${formatTrafficSize(rxTx.first)}  ▲ ${formatTrafficSize(rxTx.second)}", color = Muted, fontSize = 10.sp)
                            }
                        }
                        LinearProgressIndicator(
                            progress = frac,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (total > 0) UrBlue400 else CardBorder,
                            trackColor = CardBorder
                        )
                    }
                }
            }

            Button(
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = UrRed500.copy(alpha = 0.2f), contentColor = UrRed500),
                border = BorderStroke(1.dp, UrRed500.copy(alpha = 0.5f))
            ) {
                Text(if (isFa) "🗑 بازنشانی مصرف داده URnetwork" else "🗑 Reset URnetwork Data Usage", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

// =========================================================================
// SUB-PAGE 8: LINKED MAIN APP SETTINGS
// =========================================================================

@Composable
private fun UrnetworkLinkedSettingsSubPage(
    isFa: Boolean,
    activeMtu: Int,
    mtuMode: String,
    stealthAntiDpi: Boolean,
    dohEnabled: Boolean,
    dnsMode: DnsMode,
    blockIpv6: Boolean,
    webrtcProtect: Boolean,
    killSwitch: Boolean,
    strictDns: Boolean,
    leakProtect: Boolean,
    bypassLan: Boolean,
    bypassIr: Boolean,
    perAppEnabled: Boolean,
    perAppCount: Int,
    showNotifSpeed: Boolean,
    autoConnectLaunch: Boolean,
    themeName: String,
    onOpenGlobalSettings: () -> Unit,
    onBack: () -> Unit
) {
    val onLabel = if (isFa) "روشن" else "ON"
    val offLabel = if (isFa) "خاموش" else "OFF"
    val dnsSummary = when (dnsMode) {
        DnsMode.OFF -> if (dohEnabled) (if (isFa) "پیش‌فرض (DoH)" else "Default (DoH)") else (if (isFa) "پیش‌فرض (Plain)" else "Default (Plain)")
        DnsMode.MANUAL -> if (dohEnabled) (if (isFa) "دستی + DoH" else "Manual + DoH") else (if (isFa) "دستی" else "Manual")
        DnsMode.SMART -> if (dohEnabled) (if (isFa) "هوشمند + DoH" else "Smart + DoH") else (if (isFa) "هوشمند" else "Smart")
    }

    Scaffold(
        topBar = {
            UrnetworkSubPageTopBar(
                title = if (isFa) "تنظیمات همگام با برنامه" else "Linked Main App Settings",
                onBack = onBack
            ) {
                Badge(if (isFa) "همگام" else "Synced", UrGreen300)
                FeatureInfoButton(
                    title = if (isFa) "همگام‌سازی خودکار تنظیمات اصلی" else "Automatic Settings Sync",
                    description = if (isFa) {
                        "تمام تنظیمات شبکه، DNS/DoH، MTU، فیلتر برنامه‌ها، بایپس ایران/LAN، کیل‌سوییچ (!routeLocal)، اتصال خودکار در اجرا و پوسته رنگی که در تب تنظیمات اصلی تغییر می‌دهید، خودکار روی هسته URnetwork اعمال می‌شوند."
                    } else {
                        "All global network, DNS/DoH, MTU, Split App, LAN/Iran bypass, Kill Switch (!routeLocal), auto-connect, and theme settings you change in the main Settings tab automatically apply to URnetwork."
                    }
                )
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "🌐 شبکه و مسیریابی (همگام زنده)" else "🌐 Network & Routing (Live Sync)",
                            color = UrBlue400,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        FeatureInfoButton(
                            title = if (isFa) "تنظیمات شبکه و مسیریابی" else "Network & Routing Sync",
                            description = if (isFa) {
                                "مقادیر MTU، DNS/DoH، فیلتر برنامه‌ها و دور زدن شبکه محلی/ایران از تب تنظیمات اصلی خوانده شده و مستقیماً روی تونل URnetwork اعمال می‌شوند."
                            } else {
                                "MTU, DNS/DoH, Split Apps, and LAN/Iran bypass rules are synced live from the main Settings tab into the URnetwork tunnel."
                            }
                        )
                    }
                    UrnetworkLinkedRow(
                        label = if (isFa) "اندازه بسته شبکه (MTU)" else "Packet Size (MTU)",
                        value = "$activeMtu (${if (mtuMode == "auto") (if (isFa) "خودکار" else "Auto") else (if (isFa) "دستی" else "Manual")})",
                        valueColor = UrBlue400
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "حالت DNS و DoH" else "DNS & DoH Mode",
                        value = dnsSummary,
                        valueColor = if (dohEnabled) UrGreen300 else Amber
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "فیلتر برنامه‌ها (Split App)" else "Per-App Split Tunneling",
                        value = if (perAppEnabled) (if (isFa) "فعال ($perAppCount برنامه)" else "ON ($perAppCount apps)") else offLabel,
                        valueColor = if (perAppEnabled) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "دور زدن شبکه محلی (LAN)" else "Bypass LAN Subnets",
                        value = if (bypassLan) onLabel else offLabel,
                        valueColor = if (bypassLan) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "دور زدن سایت‌ها و بانک‌های ایران" else "Bypass Iranian Sites & Banks",
                        value = if (bypassIr) onLabel else offLabel,
                        valueColor = if (bypassIr) UrGreen300 else Muted
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "🛡️ امنیت و ضد نشت" else "🛡️ Security & Leak Guard",
                            color = UrBlue400,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        FeatureInfoButton(
                            title = if (isFa) "تنظیمات امنیت و ضد نشت" else "Security & Leak Guard Sync",
                            description = if (isFa) {
                                "قوانین مسدودسازی IPv6، محافظت WebRTC، کیل‌سوییچ (!routeLocal) و قفل سخت‌گیرانه DNS تونل به صورت خودکار در سرویس VPN هسته URnetwork اجرا می‌شوند."
                            } else {
                                "IPv6 blocking, WebRTC guard, Kill Switch (!routeLocal), and Strict Tunnel DNS are enforced directly on URnetwork's VPN builder and runtime."
                            }
                        )
                    }
                    UrnetworkLinkedRow(
                        label = if (isFa) "حالت مبدل ضد فیلترینگ (Anti-DPI)" else "Anti-DPI Mode",
                        value = if (stealthAntiDpi) onLabel else (if (isFa) "خودکار" else "Auto"),
                        valueColor = if (stealthAntiDpi) UrGreen300 else UrBlue400
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "مسدودسازی IPv6" else "Block IPv6",
                        value = if (blockIpv6) onLabel else offLabel,
                        valueColor = if (blockIpv6) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "محافظت WebRTC" else "WebRTC Leak Guard",
                        value = if (webrtcProtect) onLabel else offLabel,
                        valueColor = if (webrtcProtect) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "کیل‌سوییچ (!routeLocal)" else "Kill Switch (!routeLocal)",
                        value = if (killSwitch) onLabel else offLabel,
                        valueColor = if (killSwitch) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "قفل سخت‌گیرانه DNS تونل" else "Strict Tunnel DNS",
                        value = if (strictDns) onLabel else offLabel,
                        valueColor = if (strictDns) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "محافظت یکپارچه ضد نشت" else "Unified Leak Protection",
                        value = if (leakProtect) onLabel else offLabel,
                        valueColor = if (leakProtect) UrGreen300 else Muted
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFa) "🎨 رفتار و ظاهر برنامه" else "🎨 Behavior & Theme",
                            color = UrBlue400,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        FeatureInfoButton(
                            title = if (isFa) "رفتار و ظاهر برنامه" else "Behavior & Theme Sync",
                            description = if (isFa) {
                                "نمایش سرعت لحظه‌ای در نوتیفیکیشن، اتصال خودکار در شروع و تم رنگی از تنظیمات اصلی تبعیت می‌کنند."
                            } else {
                                "Live speed notifications, launch auto-connect, and app theme follow your global preferences."
                            }
                        )
                    }
                    UrnetworkLinkedRow(
                        label = if (isFa) "اتصال خودکار هنگام باز شدن برنامه" else "Auto-Connect on Launch",
                        value = if (autoConnectLaunch) onLabel else offLabel,
                        valueColor = if (autoConnectLaunch) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "نمایش سرعت لحظه‌ای در نوتیفیکیشن" else "Live Speed in Notification",
                        value = if (showNotifSpeed) onLabel else offLabel,
                        valueColor = if (showNotifSpeed) UrGreen300 else Muted
                    )
                    Divider(color = CardBorder)
                    UrnetworkLinkedRow(
                        label = if (isFa) "پوسته رنگی فعال" else "Active App Theme",
                        value = themeName,
                        valueColor = UrBlue400
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Card2,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Text(
                    text = if (isFa) {
                        "ℹ️ تنظیمات اختصاصی OpenVPN و Mozilla VPN تأثیری روی URnetwork ندارند؛ بخش URnetwork از هسته P2P مجزا (:urnetwork)، پروفایل عملکرد، کلیدهای API، کش پینگ و تاریخچه کاملاً مستقل خود استفاده می‌کند."
                    } else {
                        "ℹ️ OpenVPN-only and Mozilla-only options stay isolated; URnetwork runs in its own `:urnetwork` process with independent P2P routing, API keys, ping cache, and history."
                    },
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }

            Button(
                onClick = onOpenGlobalSettings,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = UrBlue500, contentColor = Color.White)
            ) {
                Text(
                    text = if (isFa) "⚙️ ویرایش در تنظیمات سراسری برنامه" else "⚙️ Edit in Global Settings",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun UrnetworkLinkedRow(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Text(
            text = value,
            color = valueColor,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}

private fun urnetworkErrorText(raw: String, isFa: Boolean): String = when (raw) {
    "VPN_PERMISSION" -> if (isFa) "اجازه‌ی VPN داده نشد" else "VPN permission denied"
    "CORE_START_FAILED" -> if (isFa) "راه‌اندازی هسته URnetwork ناموفق بود" else "Failed starting URnetwork core"
    "SIGN_IN_REQUIRED" -> if (isFa) "ورود به حساب URnetwork لازم است" else "URnetwork sign-in required"
    "CONNECT_ALL_FAILED" -> if (isFa) "اتصال با پروتکل‌های فعلی (Auto / H1 / DNSPump) برقرار نشد. از بخش پروتکل، حالت H1 یا VLESS را امتحان کنید." else "Could not establish tunnel (Auto / H1 / DNSPump failed). Try H1 or VLESS in Protocol settings."
    "INSUFFICIENT_BALANCE" -> if (isFa) "حجم حساب فعال URnetwork به پایان رسیده است. از بخش حساب، یک حساب دیگر اضافه کنید یا سوئیچ بزنید." else "Active URnetwork account quota exhausted. Add or switch accounts in Account settings."
    "NO_PERMISSION" -> if (isFa) "مجوز اتصال نود برای این حساب رد شد (NO_PERMISSION). حساب را بررسی یا دوباره وارد شوید." else "Connection permission denied by URnetwork (NO_PERMISSION). Check or re-sign in to your account."
    "IOLOOP_ENDED" -> if (isFa) "حلقه انتقال تونل (IoLoop) متوقف شد؛ دوباره اتصال را بزنید." else "Tunnel IoLoop terminated; please reconnect."
    "CORE_STOPPED" -> if (isFa) "سرویس هسته URnetwork متوقف شد." else "URnetwork core service stopped."
    else -> raw
}
