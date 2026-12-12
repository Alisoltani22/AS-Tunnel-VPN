package com.mlmvpn.scanner

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.mlmvpn.scanner.mozilla.*
import com.mlmvpn.scanner.openvpn.ConnectionPhase
import com.mlmvpn.scanner.openvpn.DnsMode
import com.mlmvpn.scanner.openvpn.DnsPair
import com.mlmvpn.scanner.openvpn.DnsStore
import com.mlmvpn.scanner.openvpn.DnsVpnService
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.GeoLabel
import com.mlmvpn.scanner.quick.MozillaTileService
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.QuickTileHelper
import com.mlmvpn.scanner.utils.JalaliDate
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

enum class MozillaSubPage {
    NONE,
    ACCOUNTS,
    TRANSPORT,
    TILE,
    HISTORY,
    DATA_USAGE,
    LINKED_SETTINGS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MozillaScreen(
    onRequestVpnPermission: (Intent, () -> Unit) -> Unit,
    onSubPageChanged: (Boolean) -> Unit = {},
    onBackToLauncher: (() -> Unit)? = null,
    onOpenIpLookup: () -> Unit = {},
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

    val coreReady by MozillaManager.coreReady.collectAsState()
    val coreError by MozillaManager.coreError.collectAsState()
    val serviceRunning by MozillaManager.serviceRunning.collectAsState()
    val vpnPhase by MozillaManager.vpnPhase.collectAsState()
    val status by MozillaManager.status.collectAsState()
    val locations by MozillaManager.locations.collectAsState()
    val pingedAt by MozillaManager.pingedAt.collectAsState()
    val selectedCountry by MozillaManager.selectedCountry.collectAsState()
    val accounts by MozillaManager.accounts.collectAsState()
    val thresholdPercent by MozillaManager.switchThresholdPercent.collectAsState()
    val busyAccounts by MozillaManager.busyAccounts.collectAsState()
    val pingingLocations by MozillaManager.pingingLocations.collectAsState()
    val pingSummary by MozillaManager.pingSummary.collectAsState()
    val pingProgress by MozillaManager.pingProgress.collectAsState()
    val livePingMs by MozillaManager.livePingMs.collectAsState()
    val connectNotice by MozillaManager.connectNotice.collectAsState()
    val managerError by MozillaManager.error.collectAsState()
    val sessionStartMs by MozillaManager.sessionStartMs.collectAsState()

    // Mozilla-specific prefs
    val mozillaTransport by VpnPrefs.mozillaTransport.collectAsState()
    val mozillaUseSmartTile by VpnPrefs.mozillaUseSmartTile.collectAsState()
    val mozillaAutoSwitch by VpnPrefs.mozillaAutoSwitchAccounts.collectAsState()
    val mozillaFavorites by VpnPrefs.mozillaFavoriteCountries.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    val netInfo by NetworkWatch.info.collectAsState()
    val isWifiNow = remember(netInfo) { MozillaManager.isWifiOrEthernet(context) }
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

    // Read-only TunnelBearVPN unified settings synced to Mozilla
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

    // Full-screen sub-page navigation & location picker sheet
    var subPage by rememberSaveable { mutableStateOf(MozillaSubPage.NONE) }
    var showLocationsSheet by rememberSaveable { mutableStateOf(false) }
    var refreshingLocations by remember { mutableStateOf(false) }
    var expandAddAccountInPage by rememberSaveable { mutableStateOf(false) }
    var addMethodTabInPage by rememberSaveable { mutableStateOf(0) } // 0 = Direct, 1 = Browser

    // Browser WebView modal & Re-auth state
    var browserDialogEmail by remember { mutableStateOf<String?>(null) }
    var reauthEmail by remember { mutableStateOf<String?>(null) }
    var reauthInitialState by remember { mutableStateOf<MozillaSignInState?>(null) }
    var deleteConfirmAccount by remember { mutableStateOf<MozillaAccount?>(null) }

    fun openFromDrawer(target: MozillaSubPage) {
        // Keep drawerState open underneath the opaque sub-page so pressing Back
        // reveals the already-open drawer in place instead of re-sliding from the side.
        subPage = target
    }

    fun closeSubPage() {
        subPage = MozillaSubPage.NONE
    }

    LaunchedEffect(showLocationsSheet, coreReady) {
        if (showLocationsSheet && locations.isEmpty()) {
            refreshingLocations = true
            runCatching {
                if (!coreReady) MozillaManager.ensureCoreReady(context)
                MozillaManager.refreshAll(context)
            }
            refreshingLocations = false
        }
    }

    LaunchedEffect(subPage) {
        onSubPageChanged(subPage != MozillaSubPage.NONE)
    }
    DisposableEffect(Unit) {
        onDispose { onSubPageChanged(false) }
    }

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vpnPhase) {
        if (vpnPhase != MozillaVpnPhase.CONNECTED) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    LaunchedEffect(Unit) {
        MozillaHistoryStore.load(context)
        MozillaDataUsageTracker.load(context)
        if (coreReady) {
            MozillaManager.refreshAll(context)
        }
    }

    LaunchedEffect(noticeMsg) {
        if (noticeMsg != null) {
            delay(4_500L)
            noticeMsg = null
        }
    }

    val drawerVisible = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open

    BackHandler(enabled = drawerVisible && subPage == MozillaSubPage.NONE && browserDialogEmail == null && !showLocationsSheet) {
        scope.launch { drawerState.close() }
    }

    BackHandler(enabled = onBackToLauncher != null && !drawerVisible && subPage == MozillaSubPage.NONE && browserDialogEmail == null && !showLocationsSheet) {
        onBackToLauncher?.invoke()
    }

    val concreteLocations = remember(locations) {
        locations.filter { MozillaPingCache.isConcreteCountry(it) }
    }

    val sortedLocations = remember(concreteLocations, mozillaFavorites, isFa) {
        MozillaPingCache.sortLocations(concreteLocations, mozillaFavorites) { loc ->
            GeoLabel.countryFromCode(loc.code, locale)?.name
                ?: loc.name.ifBlank { loc.code }
        }
    }

    fun openAccountsToSignIn(prefill: String = "", tab: Int = 0) {
        expandAddAccountInPage = true
        addMethodTabInPage = tab
        if (prefill.isNotBlank()) reauthEmail = prefill
        subPage = MozillaSubPage.ACCOUNTS
    }

    fun handleSmartConnect() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val active = serviceRunning || vpnPhase == MozillaVpnPhase.CONNECTED || vpnPhase == MozillaVpnPhase.CONNECTING
        if (active) {
            MozillaManager.disconnectVpn(context)
            return
        }
        if (accounts.isEmpty() && status.totalAccounts == 0) {
            noticeMsg = if (isFa) "ابتدا یک حساب موزیلا اضافه کنید تا اتصال هوشمند برقرار شود." else "Add a Mozilla account first for Smart Connect."
            openAccountsToSignIn(tab = 0)
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) {
            onRequestVpnPermission(prep) { MozillaManager.smartConnectVpn(context) }
        } else {
            MozillaManager.smartConnectVpn(context)
        }
    }

    fun handleManualConnect() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val active = serviceRunning || vpnPhase == MozillaVpnPhase.CONNECTED || vpnPhase == MozillaVpnPhase.CONNECTING
        if (active) {
            MozillaManager.disconnectVpn(context)
            return
        }
        if (accounts.isEmpty() && status.totalAccounts == 0) {
            noticeMsg = if (isFa) "ابتدا یک حساب موزیلا اضافه کنید تا اتصال برقرار شود." else "Add a Mozilla account first to connect."
            openAccountsToSignIn(tab = 0)
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) {
            onRequestVpnPermission(prep) { MozillaManager.manualConnectVpn(context) }
        } else {
            MozillaManager.manualConnectVpn(context)
        }
    }

    // Derived UI state for Hero & Cards
    val active = serviceRunning || vpnPhase == MozillaVpnPhase.CONNECTED || vpnPhase == MozillaVpnPhase.CONNECTING

    val durSec = if (sessionStartMs > 0L) ((nowMs - sessionStartMs) / 1000L).coerceAtLeast(0L) else 0L
    val durStr = "%02d:%02d:%02d".format(durSec / 3600, (durSec % 3600) / 60, durSec % 60)

    val selectedLocObj = remember(concreteLocations, selectedCountry) {
        concreteLocations.firstOrNull { it.code.equals(selectedCountry, ignoreCase = true) }
            ?: concreteLocations.firstOrNull()
    }
    val bestCachedPing = remember(concreteLocations) {
        MozillaPingCache.pickBestServer(concreteLocations)?.pingMs?.toLong()
    }
    val livePingNum: Long? = livePingMs
        ?: status.lastTest?.takeIf { it.totalMs > 0 }?.totalMs?.toLong()
        ?: selectedLocObj?.pingMs?.takeIf { it > 0 }?.toLong()
        ?: if (vpnPhase == MozillaVpnPhase.CONNECTING) bestCachedPing else null
    val dialPingStr = livePingNum?.toString() ?: "--"

    val exitCode = status.exit?.countryCode?.takeIf { it.length == 2 }
        ?: status.proxy?.countryCode?.takeIf { it.length == 2 }
        ?: selectedLocObj?.code?.takeIf { it.length == 2 }
    val geo = exitCode?.let { GeoLabel.countryFromCode(it, locale) }

    val placeFlag = geo?.flag ?: "🌐"
    val placeLabel = when {
        geo != null -> {
            val city = status.exit?.city?.takeIf { it.isNotBlank() && !it.equals(geo.name, true) }
                ?: status.proxy?.cityName?.takeIf { it.isNotBlank() && !it.equals(geo.name, true) }
                ?: selectedLocObj?.city?.takeIf { it.isNotBlank() && !it.equals(geo.name, true) }
            if (city != null) "${geo.name}، $city" else geo.name
        }
        selectedLocObj != null -> selectedLocObj.name.ifBlank { selectedLocObj.code }
        else -> if (isFa) "انتخاب سرور کشور" else "Select Country Server"
    }

    val shownMtu = activeMtu ?: if (mtuMode == "manual") wifiMtu else 1364
    val activeAcc = status.activeAccount
        ?: accounts.firstOrNull { it.active }
        ?: accounts.firstOrNull { it.enabled && !it.needsSignIn }
        ?: accounts.firstOrNull()

    // Remove account confirmation dialog
    deleteConfirmAccount?.let { acc ->
        AlertDialog(
            onDismissRequest = { deleteConfirmAccount = null },
            title = {
                Text(
                    text = if (isFa) "حذف حساب موزیلا؟" else "Remove Mozilla account?",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = acc.email.ifBlank { acc.name },
                    color = Muted,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = acc
                        deleteConfirmAccount = null
                        scope.launch {
                            val err = MozillaManager.runAccountAction(context, target.id) {
                                MozillaCoreClient.removeAccount(context, target.id)
                            }
                            if (err != null) noticeMsg = err
                        }
                    }
                ) {
                    Text(if (isFa) "حذف" else "Remove", color = Bad, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmAccount = null }) {
                    Text(if (isFa) "لغو" else "Cancel", color = Muted)
                }
            },
            containerColor = CardBg
        )
    }

    // ---------------- SCOPED MOZILLA NAVIGATION DRAWER + FULL-SCREEN SUB-PAGE OVERLAY ----------------
    Box(modifier = Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = browserDialogEmail == null && subPage == MozillaSubPage.NONE,
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.widthIn(min = 285.dp, max = 325.dp),
                    drawerContainerColor = Bg,
                    drawerContentColor = TextPrimary
                ) {
                    MozillaDrawerContent(
                        isFa = isFa,
                        coreReady = coreReady,
                        vpnPhase = vpnPhase,
                        activeAccount = activeAcc,
                        accountsCount = accounts.size,
                        mozillaAutoSwitch = mozillaAutoSwitch,
                        mozillaTransport = mozillaTransport,
                        stealthAntiDpi = stealthAntiDpi,
                        mozillaUseSmartTile = mozillaUseSmartTile,
                        onOpenAccounts = {
                            if (accounts.isEmpty()) expandAddAccountInPage = true
                            openFromDrawer(MozillaSubPage.ACCOUNTS)
                        },
                        onToggleAutoSwitch = { enabled ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setMozillaAutoSwitchAccounts(context, enabled)
                        },
                        onOpenTransport = { openFromDrawer(MozillaSubPage.TRANSPORT) },
                        onOpenTile = { openFromDrawer(MozillaSubPage.TILE) },
                        onOpenHistory = { openFromDrawer(MozillaSubPage.HISTORY) },
                        onOpenDataUsage = { openFromDrawer(MozillaSubPage.DATA_USAGE) },
                        onOpenIpLookup = { onOpenIpLookup() },
                        onOpenLinkedSettings = { openFromDrawer(MozillaSubPage.LINKED_SETTINGS) },
                        onCloseDrawer = {
                            scope.launch { drawerState.close() }
                        }
                    )
                }
            }
        ) {
            // ---------------- MAIN MOZILLA FIREFOX VPN LAYOUT ----------------
            val resolvedProto = remember(mozillaTransport, stealthAntiDpi, isWifiNow) {
                MozillaSettingsSync.resolveEffectiveTransport(mozillaTransport, stealthAntiDpi, isWifiNow)
            }
            val transportPill = when (mozillaTransport) {
                "h3" -> "H3 · QUIC"
                "h1" -> "HTTP/1.1"
                "h2" -> "H2 · uTLS"
                else -> if (isFa) "هوشمند · ${resolvedProto.uppercase()}" else "Auto · ${resolvedProto.uppercase()}"
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // TOP: Header with Drawer Menu + Notices / Errors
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
                                    Color(0xFFFF7139).copy(alpha = 0.48f),
                                    Cyan.copy(alpha = 0.48f),
                                    Color(0xFF7C3AED).copy(alpha = 0.48f)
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
                                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.35f)),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Menu,
                                            contentDescription = if (isFa) "منوی موزیلا" else "Mozilla Menu",
                                            tint = Cyan,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                val badgePair = when {
                                    !coreReady -> (if (isFa) "آماده‌سازی..." else "Starting...") to Amber
                                    vpnPhase == MozillaVpnPhase.CONNECTED -> (if (isFa) "متصل" else "Connected") to Good
                                    vpnPhase == MozillaVpnPhase.CONNECTING -> (if (isFa) "در حال اتصال" else "Connecting") to Amber
                                    vpnPhase == MozillaVpnPhase.DISCONNECTING -> (if (isFa) "در حال قطع" else "Disconnecting") to Amber
                                    vpnPhase == MozillaVpnPhase.ERROR -> (if (isFa) "خطا" else "Error") to Bad
                                    else -> (if (isFa) "قطع" else "Disconnected") to Bad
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
                                        .background(Color(0xFFFF7139).copy(alpha = 0.16f))
                                        .border(1.dp, Color(0xFFFF7139).copy(alpha = 0.42f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    MozillaVpnBrandIcon(modifier = Modifier.size(18.dp))
                                }
                                Text(
                                    text = "Mozilla VPN",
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
                            color = Cyan.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.55f))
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
                                            MozillaManager.clearNotice()
                                        }
                                        .padding(start = 8.dp)
                                )
                            }
                        }
                    }

                    val rawErr = managerError
                        ?: coreError?.takeIf { !coreReady }
                        ?: status.connectFailure.takeIf { it.isNotEmpty() }
                        ?: status.proxy?.wakeErrorCode?.takeIf { it.isNotEmpty() }
                        ?: status.proxy?.wakeError?.takeIf { it.isNotEmpty() }
                    if (!rawErr.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Bad.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Bad.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = mozillaErrorText(rawErr.toString(), isFa),
                                    color = Bad,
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
                                    if (rawErr == MozillaFailureCodes.NO_ACCOUNT ||
                                        rawErr == MozillaStateCodes.NO_ACCOUNTS ||
                                        rawErr == MozillaStateCodes.NO_USABLE_ACCOUNT
                                    ) {
                                        Surface(
                                            onClick = { openAccountsToSignIn(tab = 0) },
                                            shape = RoundedCornerShape(8.dp),
                                            color = Cyan.copy(alpha = 0.2f),
                                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = if (isFa) "افزودن حساب" else "Add",
                                                color = Cyan,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else if (!coreReady) {
                                        Surface(
                                            onClick = { scope.launch { MozillaManager.ensureCoreReady(context) } },
                                            shape = RoundedCornerShape(8.dp),
                                            color = Cyan.copy(alpha = 0.2f),
                                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = if (isFa) "تلاش مجدد" else "Retry",
                                                color = Cyan,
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
                                            .clickable { MozillaManager.clearError() }
                                            .padding(4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // MIDDLE: Harmonized Mozilla Firefox Hero Orb + Live Telemetry / Protocol Strip
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MozillaHeroOrb(
                        phase = vpnPhase,
                        durationStr = durStr,
                        lastPing = dialPingStr,
                        isFa = isFa,
                        onClick = { handleSmartConnect() }
                    )

                    Spacer(Modifier.height(14.dp))

                    if (vpnPhase == MozillaVpnPhase.CONNECTED || !status.exit?.ipv4.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = CardBg.copy(alpha = 0.84f),
                            border = BorderStroke(1.dp, Good.copy(alpha = 0.42f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val exitIp = status.exit?.ipv4?.ifBlank { status.lastTest?.exitIpv4.orEmpty() } ?: "—"
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(6.dp).background(Good, CircleShape))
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
                                    text = "↓ ${formatTrafficSize(status.traffic.downRate)}/s",
                                    color = Good,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text("|", color = CardBorder, fontSize = 11.sp)
                                Text(
                                    text = "↑ ${formatTrafficSize(status.traffic.upRate)}/s",
                                    color = Amber,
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
                            onClick = { subPage = MozillaSubPage.TRANSPORT },
                            shape = RoundedCornerShape(50),
                            color = CardBg.copy(alpha = 0.76f),
                            border = BorderStroke(
                                1.dp,
                                Brush.horizontalGradient(listOf(Color(0xFFFF7139).copy(0.35f), Cyan.copy(0.4f)))
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("📡", fontSize = 12.sp)
                                Text(
                                    text = transportPill,
                                    color = Cyan,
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
                                Text("›", color = Color(0xFFFF7139), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // BOTTOM: Rich Twin Action Cards + Concrete Location Selector Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val targetServerShort = geo?.name ?: selectedLocObj?.code ?: (if (isFa) "سرور انتخابی" else "Selected")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Smart Connect Rich Action Card
                        val smartBusy = vpnPhase == MozillaVpnPhase.CONNECTING
                        val smartBgBrush = when {
                            smartBusy -> Brush.linearGradient(listOf(Bad.copy(alpha = 0.92f), Color(0xFFBE123C)))
                            active -> Brush.linearGradient(listOf(Card2, CardBg))
                            else -> Brush.linearGradient(listOf(Cyan, Teal))
                        }
                        val smartBorderColor = when {
                            smartBusy -> Bad
                            active -> CardBorder
                            else -> Color.White.copy(alpha = 0.25f)
                        }
                        Surface(
                            onClick = { if (vpnPhase != MozillaVpnPhase.DISCONNECTING) handleSmartConnect() },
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
                                            if (active && !smartBusy) Cyan.copy(alpha = 0.16f)
                                            else Color.Black.copy(alpha = 0.22f)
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
                                            active -> if (isFa) "بستن تونل موزیلا" else "Close tunnel"
                                            else -> if (isFa) "سریع‌ترین سرور خودکار" else "Best latency auto"
                                        },
                                        color = if (active && !smartBusy) Muted else Color.White.copy(alpha = 0.85f),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Manual Connect Rich Action Card
                        val manualBgBrush = if (active) {
                            Brush.linearGradient(listOf(Bad.copy(alpha = 0.92f), Color(0xFFBE123C)))
                        } else {
                            Brush.linearGradient(listOf(Card2.copy(alpha = 0.95f), CardBg.copy(alpha = 0.92f)))
                        }
                        Surface(
                            onClick = { if (vpnPhase != MozillaVpnPhase.DISCONNECTING) handleManualConnect() },
                            modifier = Modifier
                                .weight(1f)
                                .height(74.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(
                                1.dp,
                                if (active) Bad else Cyan.copy(alpha = 0.35f)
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
                                            else Cyan.copy(alpha = 0.14f)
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

                    // Concrete Location Selector Card + Global Synced Smart DNS Quick Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = CardBg.copy(alpha = 0.90f),
                        border = BorderStroke(
                            1.dp,
                            if (vpnPhase == MozillaVpnPhase.CONNECTED) Good.copy(alpha = 0.58f)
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
                                        .border(1.dp, CardBorder, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(placeFlag, fontSize = 20.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isFa) "سرور انتخابی موزیلا (${concreteLocations.size})" else "Mozilla Server (${concreteLocations.size})",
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
                                        livePingNum < 150 -> Good
                                        livePingNum < 320 -> Amber
                                        else -> Bad
                                    }
                                    Badge("${livePingNum}ms", pCol)
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Cyan.copy(alpha = 0.13f),
                                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = if (isFa) "تغییر سرور ❯" else "Change ❯",
                                        color = Cyan,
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
                        border = BorderStroke(1.dp, if (dnsOn) Good.copy(alpha = 0.55f) else CardBorder)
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
                                        color = if (dnsOn) Good else Muted,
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
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                            )
                        }
                    }
                }
            }
        }

        // Full-Screen Sub-Page Overlay
        var lastShownSubPage by remember { mutableStateOf(MozillaSubPage.ACCOUNTS) }
        LaunchedEffect(subPage) {
            if (subPage != MozillaSubPage.NONE) lastShownSubPage = subPage
        }
        AnimatedVisibility(
            visible = subPage != MozillaSubPage.NONE,
            enter = fadeIn(tween(210)) +
                scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)) +
                slideInVertically { it / 20 },
            exit = fadeOut(tween(170)) +
                scaleOut(targetScale = 0.96f) +
                slideOutVertically { it / 20 }
        ) {
            val activeTarget = if (subPage != MozillaSubPage.NONE) subPage else lastShownSubPage
            when (activeTarget) {
                MozillaSubPage.ACCOUNTS -> {
                    MozillaAccountsSubPage(
                        accounts = accounts,
                        thresholdPercent = thresholdPercent,
                        busyAccounts = busyAccounts,
                        coreReady = coreReady,
                        coreError = coreError,
                        actionNotice = noticeMsg,
                        onDismissActionNotice = { noticeMsg = null },
                        isFa = isFa,
                        expandedAdd = expandAddAccountInPage || accounts.isEmpty(),
                        onToggleExpandedAdd = { expandAddAccountInPage = it },
                        methodTab = addMethodTabInPage,
                        onMethodTabChange = { addMethodTabInPage = it },
                        prefillEmail = reauthEmail.orEmpty(),
                        initialSignInState = reauthInitialState,
                        onClearInitialState = {
                            reauthEmail = null
                            reauthInitialState = null
                        },
                        onDirectSuccess = {
                            reauthEmail = null
                            reauthInitialState = null
                            expandAddAccountInPage = false
                            scope.launch { MozillaManager.refreshAll(context) }
                            noticeMsg = if (isFa) "✅ حساب موزیلا با موفقیت متصل شد" else "✅ Mozilla account connected"
                        },
                        onLaunchBrowserSignIn = { prefill -> browserDialogEmail = prefill },
                        onMoveAccount = { id, delta ->
                            scope.launch { MozillaManager.moveAccount(context, id, delta)?.let { noticeMsg = it } }
                        },
                        onToggleEnabled = { id, enabled ->
                            scope.launch {
                                MozillaManager.runAccountAction(context, id) {
                                    MozillaCoreClient.setAccountEnabled(context, id, enabled)
                                }?.let { noticeMsg = it }
                            }
                        },
                        onUseNow = { id ->
                            scope.launch {
                                MozillaManager.runAccountAction(context, id) {
                                    MozillaCoreClient.activateAccount(context, id)
                                }?.let { noticeMsg = it }
                            }
                        },
                        onSignInAgain = { acc ->
                            scope.launch {
                                MozillaManager.busyAccounts.value = MozillaManager.busyAccounts.value + acc.id
                                try {
                                    val st = MozillaCoreClient.startSignInAgain(context, acc.id)
                                    if (st.step == MozillaSignInSteps.DONE) {
                                        MozillaManager.refreshAll(context)
                                        noticeMsg = if (isFa) "✅ حساب دوباره متصل شد" else "✅ Signed in again"
                                    } else {
                                        reauthEmail = acc.email
                                        reauthInitialState = st
                                        expandAddAccountInPage = true
                                        addMethodTabInPage = 0
                                    }
                                } catch (e: MozillaApiException) {
                                    if (e.statusCode == 409) {
                                        reauthEmail = acc.email
                                        expandAddAccountInPage = true
                                        addMethodTabInPage = 1
                                    } else {
                                        noticeMsg = e.message
                                    }
                                } catch (e: Exception) {
                                    noticeMsg = e.message ?: "Sign-in failed"
                                } finally {
                                    MozillaManager.busyAccounts.value = MozillaManager.busyAccounts.value - acc.id
                                }
                            }
                        },
                        onRefreshAccount = { id ->
                            scope.launch {
                                MozillaManager.runAccountAction(context, id) {
                                    MozillaCoreClient.refreshAccount(context, id)
                                }?.let { noticeMsg = it }
                            }
                        },
                        onRemoveAccount = { acc -> deleteConfirmAccount = acc },
                        onBack = { closeSubPage() }
                    )
                }

                MozillaSubPage.TRANSPORT -> {
                    MozillaTransportSubPage(
                        isFa = isFa,
                        selectedMode = mozillaTransport,
                        stealthAntiDpi = stealthAntiDpi,
                        vpnActive = active,
                        onSelectMode = { mode ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setMozillaTransport(context, mode)
                        },
                        onBack = { closeSubPage() }
                    )
                }

                MozillaSubPage.TILE -> {
                    MozillaTileSubPage(
                        isFa = isFa,
                        useSmartTile = mozillaUseSmartTile,
                        vpnPhase = vpnPhase,
                        selectedCountryCode = (selectedLocObj?.code ?: selectedCountry).toString(),
                        connectedCountryCode = exitCode,
                        locale = locale,
                        onSelectSmartTile = { smart ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            VpnPrefs.setMozillaUseSmartTile(context, smart)
                            MozillaTileService.refresh(context)
                        },
                        bannerMessage = noticeMsg,
                        onBannerMessage = { noticeMsg = it },
                        onDismissBanner = { noticeMsg = null },
                        onBack = { closeSubPage() }
                    )
                }

                MozillaSubPage.HISTORY -> {
                    MozillaHistorySubPage(
                        isFa = isFa,
                        onBack = { closeSubPage() }
                    )
                }

                MozillaSubPage.DATA_USAGE -> {
                    MozillaDataUsageSubPage(
                        isFa = isFa,
                        onBack = { closeSubPage() }
                    )
                }

                MozillaSubPage.LINKED_SETTINGS -> {
                    MozillaLinkedSettingsSubPage(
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
                            subPage = MozillaSubPage.NONE
                            scope.launch { drawerState.close() }
                            onOpenGlobalSettings()
                        },
                        onBack = { closeSubPage() }
                    )
                }

                MozillaSubPage.NONE -> Unit
            }
        }

        // Compose BackHandler AFTER ModalNavigationDrawer so pressing Back inside any
        // drawer sub-page closes only the sub-page and leaves the drawer open underneath.
        BackHandler(enabled = subPage != MozillaSubPage.NONE && browserDialogEmail == null && !showLocationsSheet) {
            closeSubPage()
        }

        // Browser sign-in full-screen overlay rendered last so it overlays sub-pages and intercepts Back cleanly.
        browserDialogEmail?.let { prefill ->
            MozillaBrowserSignInDialog(
                prefillEmail = prefill,
                isFa = isFa,
                onDismiss = { browserDialogEmail = null },
                onFinished = { email, state ->
                    browserDialogEmail = null
                    if (state.step == MozillaSignInSteps.DONE) {
                        scope.launch { MozillaManager.refreshAll(context) }
                        expandAddAccountInPage = false
                        noticeMsg = if (isFa) "✅ حساب موزیلا با موفقیت اضافه شد" else "✅ Mozilla account signed in"
                    } else {
                        reauthEmail = email
                        reauthInitialState = state
                        openAccountsToSignIn(prefill = email, tab = 0)
                    }
                },
                onFallbackDirect = {
                    browserDialogEmail = null
                    openAccountsToSignIn(prefill = prefill, tab = 0)
                }
            )
        }
    }

    // ---------------- LOCATIONS SELECTOR SHEET ----------------
    if (showLocationsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLocationsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CardBg,
            contentColor = TextPrimary
        ) {
            MozillaLocationsSheetContent(
                locations = sortedLocations,
                selectedCountry = (selectedLocObj?.code ?: selectedCountry).toString(),
                favoriteCodes = mozillaFavorites,
                pingingLocations = pingingLocations,
                pingSummary = pingSummary,
                pingProgress = pingProgress,
                pingedAt = pingedAt,
                pingErrorNotice = pingScanError,
                needsAccount = accounts.isEmpty() && status.totalAccounts == 0,
                coreReady = coreReady,
                loadingLocations = refreshingLocations,
                isFa = isFa,
                locale = locale,
                onDismissPingError = { pingScanError = null },
                onGoAddAccount = {
                    showLocationsSheet = false
                    openAccountsToSignIn(tab = 0)
                },
                onRetryLoad = {
                    scope.launch {
                        refreshingLocations = true
                        if (!coreReady) MozillaManager.ensureCoreReady(context)
                        MozillaManager.refreshAll(context)
                        refreshingLocations = false
                    }
                },
                onTestDelay = {
                    pingScanError = null
                    scope.launch {
                        if (!coreReady) MozillaManager.ensureCoreReady(context)
                        MozillaManager.pingAllLocations(context, fresh = true)?.let { err ->
                            pingScanError = err
                        }
                    }
                },
                onCancelPing = { MozillaManager.cancelPingScan() },
                onToggleFavorite = { code ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    VpnPrefs.toggleMozillaFavoriteCountry(context, code)
                },
                onSelectCountry = { code ->
                    scope.launch {
                        MozillaManager.selectLocation(context, code)?.let { noticeMsg = it }
                        showLocationsSheet = false
                    }
                }
            )
        }
    }
}

@Composable
internal fun MozillaFirefoxBackground(modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    val primary = palette.primaryAccent
    val secondary = palette.secondaryAccent
    val foxfire = Color(0xFFFF7139)
    val firefoxViolet = Color(0xFF7C3AED)

    val inf = rememberInfiniteTransition(label = "moz_bg_anim")
    val pulseGlow by inf.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(3400, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "moz_bg_pulse"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val focal = Offset(w * 0.5f, h * 0.37f)

        // 1. Deep Mozilla Cosmic Aurora Nebula (blended with active app theme)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    firefoxViolet.copy(alpha = 0.24f),
                    primary.copy(alpha = 0.11f),
                    Color.Transparent
                ),
                center = Offset(w * 0.16f, h * 0.16f),
                radius = w * 0.95f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    foxfire.copy(alpha = 0.16f),
                    secondary.copy(alpha = 0.09f),
                    Color.Transparent
                ),
                center = Offset(w * 0.86f, h * 0.27f),
                radius = w * 0.82f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    primary.copy(alpha = 0.21f),
                    firefoxViolet.copy(alpha = 0.09f),
                    Color.Transparent
                ),
                center = focal,
                radius = w * 0.68f * pulseGlow
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    secondary.copy(alpha = 0.15f),
                    Color.Transparent
                ),
                center = Offset(w * 0.5f, h * 0.88f),
                radius = w * 0.85f
            )
        )

        // 2. Smooth Flowing Aurora Ribbons with soft outer glow (Firefox VPN style)
        val ribbon1 = Path().apply {
            moveTo(-w * 0.1f, h * 0.29f)
            cubicTo(w * 0.25f, h * 0.15f, w * 0.65f, h * 0.51f, w * 1.1f, h * 0.33f)
        }
        drawPath(
            path = ribbon1,
            brush = Brush.horizontalGradient(
                listOf(firefoxViolet.copy(alpha = 0.09f), foxfire.copy(alpha = 0.10f), primary.copy(alpha = 0.09f))
            ),
            style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path = ribbon1,
            brush = Brush.horizontalGradient(
                listOf(firefoxViolet.copy(alpha = 0.22f), foxfire.copy(alpha = 0.24f), primary.copy(alpha = 0.20f))
            ),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
        val ribbon2 = Path().apply {
            moveTo(-w * 0.1f, h * 0.45f)
            cubicTo(w * 0.30f, h * 0.59f, w * 0.70f, h * 0.21f, w * 1.1f, h * 0.47f)
        }
        drawPath(
            path = ribbon2,
            brush = Brush.horizontalGradient(
                listOf(primary.copy(alpha = 0.16f), secondary.copy(alpha = 0.18f), foxfire.copy(alpha = 0.14f))
            ),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )

        // 3. Concentric Firefox Orbital Rings + Precision Ticks around Hero Orb
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 10.dp.toPx()), 0f)
        listOf(0.29f to 0.16f, 0.41f to 0.11f, 0.54f to 0.06f).forEachIndexed { idx, (mult, alpha) ->
            drawCircle(
                color = (if (idx == 1) foxfire else primary).copy(alpha = alpha),
                center = focal,
                radius = w * mult,
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = if (idx % 2 == 1) dashEffect else null
                )
            )
        }
        val tickR = w * 0.41f
        for (deg in 0 until 360 step 30) {
            val rad = Math.toRadians(deg.toDouble())
            val major = deg % 90 == 0
            val rIn = tickR - if (major) 6.dp.toPx() else 3.dp.toPx()
            val rOut = tickR + if (major) 6.dp.toPx() else 3.dp.toPx()
            drawLine(
                color = (if (major) foxfire else firefoxViolet).copy(alpha = 0.20f),
                start = Offset(focal.x + (rIn * kotlin.math.cos(rad)).toFloat(), focal.y + (rIn * kotlin.math.sin(rad)).toFloat()),
                end = Offset(focal.x + (rOut * kotlin.math.cos(rad)).toFloat(), focal.y + (rOut * kotlin.math.sin(rad)).toFloat()),
                strokeWidth = 1.1.dp.toPx()
            )
        }

        // 4. Subtle Cosmic Starfield Particles
        val stars = listOf(
            0.12f to 0.14f, 0.84f to 0.12f, 0.24f to 0.26f, 0.78f to 0.23f,
            0.09f to 0.52f, 0.90f to 0.50f, 0.18f to 0.68f, 0.82f to 0.65f,
            0.38f to 0.11f, 0.64f to 0.16f
        )
        stars.forEachIndexed { idx, (sx, sy) ->
            val r = if (idx % 3 == 0) 2.3.dp.toPx() else 1.4.dp.toPx()
            val c = if (idx % 4 == 0) foxfire else Color.White
            drawCircle(
                color = c.copy(alpha = 0.30f),
                radius = r,
                center = Offset(w * sx, h * sy)
            )
        }
    }
}

@Composable
private fun MozillaHeroOrb(
    phase: MozillaVpnPhase,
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
        label = "moz_orb_press"
    )

    val connected = phase == MozillaVpnPhase.CONNECTED
    val isConnecting = phase == MozillaVpnPhase.CONNECTING
    val isDisconnecting = phase == MozillaVpnPhase.DISCONNECTING
    val isError = phase == MozillaVpnPhase.ERROR

    val inf = rememberInfiniteTransition(label = "moz_orb_anim")
    val spinAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "moz_orb_spin"
    )
    val slowOrbitAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(14000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "moz_orb_slow"
    )
    val breathe by inf.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(2100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "moz_orb_breathe"
    )

    val foxfire = Color(0xFFFF7139)
    val primary = palette.primaryAccent
    val secondary = palette.secondaryAccent
    val goodCol = palette.connectedGreen
    val badCol = palette.disconnectedRed
    val cardCore = palette.cardSurface
    val deepCore = palette.screenBg

    val finalScale = if (connected) pressScale * breathe else pressScale

    Box(
        modifier = Modifier
            .size(230.dp)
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

            // Outer translucent aurora halo blending orb into MozillaFirefoxBackground
            val haloColor = when {
                connected -> goodCol
                isDisconnecting || isError -> badCol
                isConnecting -> primary
                else -> foxfire
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        haloColor.copy(alpha = if (connected) 0.30f else 0.20f),
                        primary.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR + 14.dp.toPx()
                ),
                center = center,
                radius = maxR + 14.dp.toPx()
            )

            // Outer orbital ring + precision degree ticks + orbiting Firefox ember dot
            val orbitalR = maxR - 3.dp.toPx()
            drawCircle(
                color = primary.copy(alpha = 0.18f),
                center = center,
                radius = orbitalR,
                style = Stroke(width = 1.dp.toPx())
            )
            for (deg in 0 until 360 step 15) {
                val rad = Math.toRadians(deg.toDouble())
                val major = deg % 45 == 0
                val rIn = orbitalR - if (major) 4.dp.toPx() else 2.dp.toPx()
                drawLine(
                    color = (if (major) foxfire else primary).copy(alpha = if (major) 0.42f else 0.18f),
                    start = Offset(center.x + (rIn * kotlin.math.cos(rad)).toFloat(), center.y + (rIn * kotlin.math.sin(rad)).toFloat()),
                    end = Offset(center.x + (orbitalR * kotlin.math.cos(rad)).toFloat(), center.y + (orbitalR * kotlin.math.sin(rad)).toFloat()),
                    strokeWidth = if (major) 1.3.dp.toPx() else 0.9.dp.toPx()
                )
            }
            withTransform({ rotate(if (isConnecting) spinAngle else slowOrbitAngle, center) }) {
                drawCircle(
                    color = (if (connected) goodCol else foxfire).copy(alpha = 0.28f),
                    radius = 6.dp.toPx(),
                    center = Offset(center.x, center.y - orbitalR)
                )
                drawCircle(
                    color = if (connected) goodCol else foxfire,
                    radius = 3.5.dp.toPx(),
                    center = Offset(center.x, center.y - orbitalR)
                )
            }

            // Glassy radial orb core + specular top sheen matching Mozilla theme palette
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        cardCore.copy(alpha = 0.94f),
                        deepCore.copy(alpha = 0.98f)
                    ),
                    center = Offset(center.x - coreR * 0.2f, center.y - coreR * 0.25f),
                    radius = coreR * 1.25f
                ),
                center = center,
                radius = coreR
            )
            drawCircle(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent, Color.Transparent),
                    startY = center.y - coreR,
                    endY = center.y + coreR * 0.3f
                ),
                center = center,
                radius = coreR
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                center = center,
                radius = coreR,
                style = Stroke(width = 1.dp.toPx())
            )

            // Active status ring
            val ringStroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
            when {
                isConnecting || isDisconnecting -> {
                    val activeSpin = if (isDisconnecting) badCol else primary
                    drawCircle(
                        color = Color.White.copy(alpha = 0.06f),
                        center = center,
                        radius = ringR,
                        style = ringStroke
                    )
                    withTransform({ rotate(spinAngle, center) }) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                colors = listOf(Color.Transparent, foxfire, activeSpin, Color.Transparent),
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
                            colors = listOf(goodCol, primary, goodCol, secondary, goodCol),
                            center = center
                        ),
                        center = center,
                        radius = ringR,
                        style = ringStroke
                    )
                    drawCircle(
                        color = goodCol.copy(alpha = 0.18f),
                        center = center,
                        radius = ringR + 5.dp.toPx(),
                        style = Stroke(width = 9.dp.toPx())
                    )
                }
                else -> {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                foxfire.copy(alpha = 0.60f),
                                primary.copy(alpha = 0.50f),
                                Color(0xFF7C3AED).copy(alpha = 0.50f),
                                foxfire.copy(alpha = 0.60f)
                            ),
                            center = center
                        ),
                        center = center,
                        radius = ringR,
                        style = Stroke(width = 4.dp.toPx())
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        (if (connected) goodCol else foxfire).copy(alpha = 0.15f)
                    )
                    .border(
                        1.dp,
                        (if (connected) goodCol else foxfire).copy(alpha = 0.38f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (connected) {
                    AsTunnelShieldIcon(modifier = Modifier.size(26.dp), primaryColor = goodCol, secondaryColor = primary)
                } else {
                    MozillaVpnBrandIcon(modifier = Modifier.size(28.dp))
                }
            }
            Text(
                text = if (connected) durationStr else "00:00:00",
                color = TextPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
            val statusText = when (phase) {
                MozillaVpnPhase.CONNECTED -> if (isFa) "محافظت فعال" else "Protected"
                MozillaVpnPhase.CONNECTING -> if (isFa) "در حال اتصال..." else "Connecting..."
                MozillaVpnPhase.DISCONNECTING -> if (isFa) "در حال قطع..." else "Disconnecting..."
                MozillaVpnPhase.ERROR -> if (isFa) "خطای اتصال" else "Error"
                MozillaVpnPhase.DISCONNECTED -> if (isFa) "آماده اتصال" else "Ready to Connect"
            }
            val statusColor = when (phase) {
                MozillaVpnPhase.CONNECTED -> Good
                MozillaVpnPhase.CONNECTING -> Amber
                MozillaVpnPhase.DISCONNECTING, MozillaVpnPhase.ERROR -> Bad
                MozillaVpnPhase.DISCONNECTED -> Cyan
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
                pVal > 250L -> Bad
                pVal in 130L..250L -> Amber
                else -> Good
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
                    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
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
private fun MozillaDrawerContent(
    isFa: Boolean,
    coreReady: Boolean,
    vpnPhase: MozillaVpnPhase,
    activeAccount: MozillaAccount?,
    accountsCount: Int,
    mozillaAutoSwitch: Boolean,
    mozillaTransport: String,
    stealthAntiDpi: Boolean,
    mozillaUseSmartTile: Boolean,
    onOpenAccounts: () -> Unit,
    onToggleAutoSwitch: (Boolean) -> Unit,
    onOpenTransport: () -> Unit,
    onOpenTile: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDataUsage: () -> Unit,
    onOpenIpLookup: () -> Unit,
    onOpenLinkedSettings: () -> Unit,
    onCloseDrawer: () -> Unit
) {
    val context = LocalContext.current
    val mozHistoryList by MozillaHistoryStore.history.collectAsState()
    val mozUsageUpdated by MozillaDataUsageTracker.totalUpdated.collectAsState()
    val mozLifetimeRx by MozillaDataUsageTracker.lifetimeRx.collectAsState()
    val mozLifetimeTx by MozillaDataUsageTracker.lifetimeTx.collectAsState()
    val netInfo by NetworkWatch.info.collectAsState()
    val isWifiNow = remember(netInfo) { MozillaManager.isWifiOrEthernet(context) }

    val todayBytes = remember(mozUsageUpdated) {
        MozillaDataUsageTracker.getUsageForDays(context, 1)
    }

    val autoResolved = MozillaSettingsSync.resolveEffectiveTransport("auto", stealthAntiDpi, isWifiNow)
    val transportSummary = when (mozillaTransport) {
        "h3" -> "H3 · QUIC"
        "h1" -> "HTTP/1.1"
        "h2" -> "H2 · uTLS"
        else -> if (isFa) "⚡ هوشمند · ${autoResolved.uppercase()}" else "⚡ Auto · ${autoResolved.uppercase()}"
    }

    val tileSummary = if (mozillaUseSmartTile) {
        if (isFa) "⚡ اتصال هوشمند" else "⚡ Smart"
    } else {
        if (isFa) "🎛️ اتصال دستی" else "🎛️ Manual"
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
        // Drawer Header (Cohesive Firefox + Cyber Glass Card)
        val statusBadge = when {
            vpnPhase == MozillaVpnPhase.CONNECTED -> if (isFa) "● متصل به VPN" else "● VPN Connected"
            vpnPhase == MozillaVpnPhase.CONNECTING -> if (isFa) "◐ در حال اتصال…" else "◐ Connecting…"
            coreReady -> if (isFa) "● هسته آماده" else "● Core Ready"
            else -> if (isFa) "○ هسته در حال آماده‌سازی" else "○ Core Starting"
        }
        val statusColor = when {
            vpnPhase == MozillaVpnPhase.CONNECTED -> Good
            vpnPhase == MozillaVpnPhase.CONNECTING -> Amber
            coreReady -> Cyan
            else -> Muted
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = Color.Transparent,
            border = BorderStroke(
                1.dp,
                Brush.horizontalGradient(
                    listOf(Color(0xFFFF7139).copy(alpha = 0.52f), Cyan.copy(alpha = 0.52f))
                )
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(listOf(Card2, CardBg)),
                        RoundedCornerShape(20.dp)
                    )
                    .padding(14.dp),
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
                            .background(Color(0xFFFF7139).copy(alpha = 0.16f))
                            .border(1.dp, Color(0xFFFF7139).copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        MozillaVpnBrandIcon(modifier = Modifier.size(28.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = if (isFa) "تنظیمات و مدیریت موزیلا" else "Mozilla VPN Center",
                            color = TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = activeAccount?.email?.ifBlank { activeAccount.name }
                                ?: (if (isFa) "بدون حساب فعال" else "No active account"),
                            color = if (activeAccount != null) Cyan else Muted,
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
        }

        // 1. Mozilla Accounts -> Full-Screen Sub-Page
        MozillaDrawerMenuRow(
            icon = "👤",
            accent = Cyan,
            title = if (isFa) "حساب‌های موزیلا" else "Mozilla Accounts",
            subtitle = (activeAccount?.usage?.let { u ->
                if (u.unlimited) {
                    if (isFa) "حساب: $accountsCount • سهمیه نامحدود ∞" else "$accountsCount account(s) • Unlimited ∞"
                } else {
                    "${formatTrafficSize(u.remainingBytes)} / ${formatTrafficSize(u.limitBytes)}"
                }
            } ?: (if (isFa) "افزودن، اولویت‌بندی یا ورود مجدد" else "Add, prioritize, or sign in again")).orEmpty(),
            badgeText = "$accountsCount",
            badgeColor = if (accountsCount > 0) Cyan else Amber,
            onClick = onOpenAccounts
        )

        // 2. Mozilla Transport Protocol -> Full-Screen Sub-Page
        MozillaDrawerMenuRow(
            icon = "📡",
            accent = Color(0xFFFF7139),
            title = if (isFa) "پروتکل ارتباطی موزیلا" else "Mozilla Transport Protocol",
            subtitle = if (isFa) "انتخاب حالت هوشمند، H2، H3 یا HTTP/1.1" else "Smart Auto, H2, H3, or HTTP/1.1",
            badgeText = transportSummary,
            badgeColor = Cyan,
            onClick = onOpenTransport
        )

        // 4. Dedicated Control Center Tile -> Full-Screen Sub-Page (Mozilla VPN icon + unified title)
        MozillaDrawerMenuRow(
            icon = "🎛️",
            iconContent = { MozillaVpnBrandIcon(modifier = Modifier.size(22.dp)) },
            accent = Color(0xFFFF7139),
            title = stringResource(R.string.smart_tile_title),
            subtitle = "Mozilla AS • $tileSummary",
            badgeText = if (mozillaUseSmartTile) (if (isFa) "هوشمند" else "Smart") else (if (isFa) "دستی" else "Manual"),
            badgeColor = Cyan,
            onClick = onOpenTile
        )

        // 5. IP & Leak Verification
        MozillaDrawerMenuRow(
            icon = "🔍",
            accent = Teal,
            title = if (isFa) "بررسی IP و نشت اتصال" else "IP & Leak Check",
            subtitle = if (isFa) "نمایش IP واقعی، کشور، ISP و تست نشت DNS" else "Inspect exit IP, ISP & DNS leak status",
            badgeText = "IP",
            badgeColor = Teal,
            onClick = onOpenIpLookup
        )

        // 6. Isolated Mozilla Connection History -> Full-Screen Sub-Page
        MozillaDrawerMenuRow(
            icon = "📜",
            accent = Amber,
            title = if (isFa) "تاریخچه اتصالات موزیلا" else "Mozilla Connection History",
            subtitle = if (isFa) "${mozHistoryList.size} نشست ثبت‌شده (کاملاً مجزا)" else "${mozHistoryList.size} logged session(s)",
            badgeText = "${mozHistoryList.size}",
            badgeColor = if (mozHistoryList.isNotEmpty()) Cyan else Muted,
            onClick = onOpenHistory
        )

        // 7. Isolated Mozilla Data Usage Details -> Full-Screen Sub-Page
        MozillaDrawerMenuRow(
            icon = "📊",
            accent = Good,
            title = if (isFa) "جزئیات مصرف داده موزیلا" else "Mozilla Data Usage Details",
            subtitle = if (isFa) "امروز: ${formatTrafficSize(todayBytes)} • کل: ${formatTrafficSize(mozLifetimeRx + mozLifetimeTx)}"
            else "Today: ${formatTrafficSize(todayBytes)} • Total: ${formatTrafficSize(mozLifetimeRx + mozLifetimeTx)}",
            badgeText = formatTrafficSize(todayBytes),
            badgeColor = Good,
            onClick = onOpenDataUsage
        )

        // 8. Linked Main App Settings -> Full-Screen Sub-Page
        MozillaDrawerMenuRow(
            icon = "🔗",
            accent = Good,
            title = if (isFa) "متصل به تنظیمات اصلی برنامه" else "Linked Main App Settings",
            subtitle = if (isFa) "MTU، DNS/DoH، Split App، Anti-DPI و ضد نشت" else "MTU, DNS/DoH, Split App, Anti-DPI & Leaks",
            badgeText = if (isFa) "همگام" else "Synced",
            badgeColor = Good,
            onClick = onOpenLinkedSettings
        )

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun MozillaDrawerMenuRow(
    icon: String,
    accent: Color = Cyan,
    title: String,
    subtitle: String,
    badgeText: String,
    badgeColor: Color,
    iconContent: (@Composable () -> Unit)? = null,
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
                    if (iconContent != null) {
                        iconContent()
                    } else {
                        Text(icon, fontSize = 17.sp)
                    }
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
                Text("❯", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MozillaSubPageTopBar(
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
private fun MozillaLocationsSheetContent(
    locations: List<MozillaLocation>,
    selectedCountry: String,
    favoriteCodes: Set<String>,
    pingingLocations: Boolean,
    pingSummary: Pair<Int, Int>?,
    pingProgress: Pair<Int, Int>?,
    pingedAt: String,
    pingErrorNotice: String?,
    needsAccount: Boolean,
    coreReady: Boolean,
    loadingLocations: Boolean,
    isFa: Boolean,
    locale: Locale,
    onDismissPingError: () -> Unit,
    onGoAddAccount: () -> Unit,
    onRetryLoad: () -> Unit,
    onTestDelay: () -> Unit,
    onCancelPing: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSelectCountry: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val favUpper = remember(favoriteCodes) { favoriteCodes.map { it.trim().uppercase() }.toSet() }
    val filtered = remember(locations, query, isFa) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) locations
        else locations.filter { loc ->
            val name = (GeoLabel.countryFromCode(loc.code, locale)?.name ?: loc.name).lowercase()
            name.contains(q) || loc.city.lowercase().contains(q) || loc.code.lowercase().contains(q)
        }
    }

    val respondingCount = remember(locations) { locations.count { it.pingMs > 0 } }
    val unresponsiveCount = remember(locations) { locations.count { it.pingMs <= 0 && it.pingError.isNotEmpty() } }
    val untestedCount = remember(locations) { (locations.size - respondingCount - unresponsiveCount).coerceAtLeast(0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.88f)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header + Fast Batched Test / Cancel Button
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
                        text = if (isFa) "انتخاب کشور موزیلا (${locations.size})" else "Mozilla Countries (${locations.size})",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    if (favUpper.isNotEmpty()) {
                        Badge("★ ${favUpper.size}", Amber)
                    }
                }
                val subInfo = buildString {
                    pingSummary?.let { (ans, tot) ->
                        append(if (isFa) "$ans از $tot پاسخ‌گو" else "$ans / $tot responding")
                    }
                    if (pingedAt.isNotEmpty() && !pingedAt.startsWith("0001")) {
                        if (isNotEmpty()) append(" • ")
                        append(pingedAt.take(16).replace('T', ' '))
                    }
                }
                if (subInfo.isNotEmpty()) {
                    Text(subInfo, color = Muted, fontSize = 11.sp)
                }
            }

            if (pingingLocations) {
                OutlinedButton(
                    onClick = onCancelPing,
                    border = BorderStroke(1.dp, Bad.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(if (isFa) "⏹ لغو اسکن" else "⏹ Cancel", color = Bad, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onTestDelay,
                    enabled = locations.isNotEmpty() || !coreReady,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Cyan.copy(alpha = 0.2f),
                        contentColor = Cyan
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
                color = Bad.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Bad.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = pingErrorNotice,
                        color = Bad,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (needsAccount) {
                            Surface(
                                onClick = onGoAddAccount,
                                shape = RoundedCornerShape(8.dp),
                                color = Cyan.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = if (isFa) "افزودن حساب" else "Add Account",
                                    color = Cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Text(
                            text = "✕",
                            color = Muted,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable { onDismissPingError() }.padding(4.dp)
                        )
                    }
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
                    color = Cyan,
                    trackColor = Card2
                )
                Text(
                    text = if (isFa) "در حال اسکن موازی سرورها ($done از $tot)…" else "Scanning servers in parallel ($done / $tot)…",
                    color = Cyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Server Availability Chart + Brief Note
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
                            Box(
                                modifier = Modifier
                                    .weight(respondingCount / total)
                                    .fillMaxHeight()
                                    .background(Good)
                            )
                        }
                        if (unresponsiveCount > 0) {
                            Box(
                                modifier = Modifier
                                    .weight(unresponsiveCount / total)
                                    .fillMaxHeight()
                                    .background(Bad)
                            )
                        }
                        if (untestedCount > 0) {
                            Box(
                                modifier = Modifier
                                    .weight(untestedCount / total)
                                    .fillMaxHeight()
                                    .background(Muted.copy(alpha = 0.45f))
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isFa) "🟢 پاسخ‌گو: $respondingCount" else "🟢 Active: $respondingCount",
                            color = Good,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isFa) "🔴 بی‌پاسخ: $unresponsiveCount" else "🔴 Unreachable: $unresponsiveCount",
                            color = Bad,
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
                            "سرورهای «بی‌پاسخ» نودهای Fastly هستند که روی اینترنت فعلی پاسخ نداده‌اند؛ اتصال هوشمند خودکار از آن‌ها عبور می‌کند."
                        } else {
                            "«Unreachable» nodes did not respond on your current ISP; Smart Connect automatically skips them."
                        },
                        color = Muted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }

        // Dedicated Mozilla Ping Cache Control Card
        MozillaPingCacheControlCard(onClearAndReping = onTestDelay)

        // Search
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(if (isFa) "جستجوی کشور یا شهر…" else "Search country or city…", fontSize = 12.sp) },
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 26.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (loadingLocations) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Cyan, strokeWidth = 2.dp)
                        }
                        Text(
                            text = if (locations.isEmpty()) {
                                if (loadingLocations) {
                                    if (isFa) "در حال دریافت لیست سرورهای موزیلا…" else "Loading Mozilla servers…"
                                } else if (!coreReady) {
                                    if (isFa) "هسته موزیلا هنوز آماده نیست؛ دوباره تلاش کنید." else "Mozilla core not ready yet; please retry."
                                } else {
                                    if (isFa) "لیست سرورها هنوز دریافت نشده است؛ اتصال اینترنت را بررسی کرده و دوباره بزنید." else "Locations not loaded yet; check internet and retry."
                                }
                            } else {
                                if (isFa) "کشوری پیدا نشد." else "No locations match."
                            },
                            color = Muted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                        if (locations.isEmpty() && !loadingLocations) {
                            OutlinedButton(
                                onClick = onRetryLoad,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Cyan.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = if (isFa) "🔄 دریافت لیست سرورها" else "🔄 Load Server List",
                                    color = Cyan,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                items(filtered, key = { it.code }) { loc ->
                    MozillaLocationCard(
                        loc = loc,
                        selected = selectedCountry.equals(loc.code, ignoreCase = true),
                        favorite = loc.code.trim().uppercase() in favUpper,
                        isFa = isFa,
                        locale = locale,
                        onToggleFavorite = { onToggleFavorite(loc.code) },
                        onClick = { onSelectCountry(loc.code) }
                    )
                }
            }

            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun MozillaPingCacheControlCard(
    onClearAndReping: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    var showDialog by remember { mutableStateOf(false) }

    val prefsReady by VpnPrefs.prefsLoaded.collectAsState()
    val lastScanTime by VpnPrefs.mozillaLastPingScanTimeMs.collectAsState()
    val pingCacheMins by VpnPrefs.mozillaPingCacheMinutes.collectAsState()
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
        border = BorderStroke(1.dp, if (cacheActive) Good.copy(alpha = 0.5f) else CardBorder),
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
                                text = if (isFa) "کش پینگ موزیلا: $pingCacheMins دقیقه" else "Mozilla Ping Cache: ${pingCacheMins}m",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val netLabel = netInfo?.let { it.operator ?: it.kind }
                            if (cacheActive && !netLabel.isNullOrBlank()) {
                                Text("• $netLabel", color = Cyan, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Text(
                            text = when {
                                !prefsReady -> if (isFa) "در حال بارگذاری..." else "Loading..."
                                !cacheActive -> if (isFa) "منقضی شده (تغییر شبکه یا اتمام زمان)" else "Expired or network changed"
                                remainingMin > 0 -> if (isFa) "فعال • $remainingMin دقیقه و $remainingSec ثانیه مانده" else "Active • ${remainingMin}m ${remainingSec}s left"
                                else -> if (isFa) "فعال • $remainingSec ثانیه مانده" else "Active • ${remainingSec}s left"
                            },
                            color = if (cacheActive) Good else Muted,
                            fontSize = 10.sp
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FeatureInfoButton(
                        title = if (isFa) "کش پینگ اختصاصی موزیلا" else "Dedicated Mozilla Ping Cache",
                        description = if (isFa) {
                            "نتایج تست پینگ سرورهای موزیلا را برای مدت انتخابی روی همین شبکه ذخیره می‌کند تا اتصال هوشمند بدون اسکن تکراری و فوری وصل شود.\n\nاگر شبکه تغییر کند یا سروری دیگر پاسخ ندهد، کش خودکار باطل شده و دوباره اسکن می‌شود."
                        } else {
                            "Caches Mozilla server latencies for the selected timer on the current network so Smart Connect launches instantly. Automatically resets on network change or if a server stops responding."
                        }
                    )
                    Badge(if (isFa) "تنظیم ⚙️" else "Edit ⚙️", Cyan)
                }
            }
            if (cacheActive) {
                LinearProgressIndicator(
                    progress = progressFraction,
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = Good,
                    trackColor = CardBorder
                )
            }
        }
    }

    if (showDialog) {
        var textInput by remember { mutableStateOf(pingCacheMins.toString()) }
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = {
                Text(
                    if (isFa) "تایمر کش پینگ موزیلا" else "Mozilla Ping Cache Timer",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (isFa) "تا پایان این زمان روی همین شبکه نیازی به اسکن مجدد نیست؛ مگر اینکه سرور واقعاً پاسخ ندهد:" else "Avoids re-scanning on the same network until expired or a server stops responding:",
                        color = Muted,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = textInput,
                        onValueChange = { textInput = it.toEnglishDigitsAndFilter() },
                        singleLine = true,
                        label = { Text(if (isFa) "دقیقه (۱ تا ۱۸۰)" else "Minutes (1 - 180)") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(5, 15, 30, 60, 120).forEach { preset ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (textInput.toIntOrNull() == preset) Cyan else Card2)
                                    .border(1.dp, if (textInput.toIntOrNull() == preset) Cyan else CardBorder, RoundedCornerShape(10.dp))
                                    .clickable { textInput = preset.toString() }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${preset}m",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (textInput.toIntOrNull() == preset) Color.Black else Color.White,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        VpnPrefs.clearMozillaPingCache(context)
                        showDialog = false
                        onClearAndReping?.invoke()
                    }) {
                        Text(if (isFa) "پاک‌سازی و اسکن" else "Clear & Scan", color = Bad, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            val m = textInput.toIntOrNull()?.coerceIn(1, 180) ?: 15
                            VpnPrefs.setMozillaPingCacheMinutes(context, m)
                            showDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)
                    ) {
                        Text(if (isFa) "ذخیره" else "Save", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(if (isFa) "انصراف" else "Cancel", color = Muted)
                }
            },
            containerColor = CardBg
        )
    }
}

@Composable
private fun MozillaAccountsSubPage(
    accounts: List<MozillaAccount>,
    thresholdPercent: Double,
    busyAccounts: Set<String>,
    coreReady: Boolean,
    coreError: String?,
    actionNotice: String?,
    onDismissActionNotice: () -> Unit,
    isFa: Boolean,
    expandedAdd: Boolean,
    onToggleExpandedAdd: (Boolean) -> Unit,
    methodTab: Int,
    onMethodTabChange: (Int) -> Unit,
    prefillEmail: String,
    initialSignInState: MozillaSignInState?,
    onClearInitialState: () -> Unit,
    onDirectSuccess: () -> Unit,
    onLaunchBrowserSignIn: (String) -> Unit,
    onMoveAccount: (String, Int) -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onUseNow: (String) -> Unit,
    onSignInAgain: (MozillaAccount) -> Unit,
    onRefreshAccount: (String) -> Unit,
    onRemoveAccount: (MozillaAccount) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var email by remember(prefillEmail, initialSignInState?.id) {
        mutableStateOf(prefillEmail.ifBlank { initialSignInState?.email.orEmpty() })
    }
    var password by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf("") }
    var signInState by remember(initialSignInState?.id) { mutableStateOf(initialSignInState) }
    var working by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val activeId = signInState?.id.orEmpty()

    DisposableEffect(Unit) {
        onDispose {
            val st = signInState
            if (st != null && !st.finished) {
                scope.launch { MozillaCoreClient.cancelSignIn(context, st.id) }
            }
        }
    }

    LaunchedEffect(activeId, signInState?.step) {
        val st = signInState ?: return@LaunchedEffect
        if (st.step == MozillaSignInSteps.DONE) {
            password = ""
            delay(200L)
            onDirectSuccess()
            return@LaunchedEffect
        }
        val id = activeId
        if (id.isEmpty() || st.finished || st.needsAnswer) return@LaunchedEffect
        while (true) {
            delay(1_000L)
            val next = runCatching { MozillaCoreClient.signInState(context, id) }.getOrNull() ?: continue
            signInState = next
            if (next.step == MozillaSignInSteps.DONE) {
                password = ""
                delay(200L)
                onDirectSuccess()
                return@LaunchedEffect
            }
            if (next.finished || next.needsAnswer) {
                return@LaunchedEffect
            }
        }
    }

    val captchaBitmap = remember(signInState?.captcha) {
        val raw = signInState?.captcha.orEmpty()
        if (raw.isBlank()) null
        else runCatching {
            val base64 = raw.substringAfter("base64,", raw)
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    fun openExternal(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    Scaffold(
        topBar = {
            MozillaSubPageTopBar(
                title = if (isFa) "حساب‌های Mozilla VPN" else "Mozilla VPN Accounts",
                onBack = onBack
            ) {
                if (accounts.isNotEmpty()) {
                    Surface(
                        onClick = { onToggleExpandedAdd(!expandedAdd) },
                        shape = RoundedCornerShape(10.dp),
                        color = Cyan.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = Cyan, modifier = Modifier.size(14.dp))
                            Text(
                                text = if (expandedAdd) (if (isFa) "بستن فرم" else "Hide") else (if (isFa) "حساب جدید" else "Add New"),
                                color = Cyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                FeatureInfoButton(
                    title = if (isFa) "مدیریت حساب‌های Mozilla VPN" else "Mozilla VPN Accounts",
                    description = if (isFa) {
                        "در این بخش می‌توانید یک یا چند حساب Firefox VPN اضافه کنید، ترتیب اولویت آن‌ها را با فلش بالا/پایین تغییر دهید و سهمیه باقی‌مانده هر حساب را ببینید.\n\n" +
                        "اگر «ورود مستقیم» به دلیل محدودیت امنیتی فایرفاکس مسدود شد، از تب «🌐 ورود با مرورگر» استفاده کنید."
                    } else {
                        "Add one or multiple Firefox VPN accounts, reorder priority using the arrows, and monitor remaining quota.\n\nIf direct sign-in is blocked by Firefox security checks, switch to the Browser Sign-In tab."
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

            if (!actionNotice.isNullOrBlank()) {
                item {
                    val isOk = actionNotice.startsWith("✅")
                    val tone = if (isOk) Good else Bad
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = tone.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, tone.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = actionNotice,
                                color = if (isOk) TextPrimary else Bad,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Text(
                                text = "✕",
                                color = Muted,
                                fontSize = 14.sp,
                                modifier = Modifier.clickable { onDismissActionNotice() }.padding(4.dp)
                            )
                        }
                    }
                }
            }

            item {
                val autoSwitchState by VpnPrefs.mozillaAutoSwitchAccounts.collectAsState()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = if (isFa) "سوییچ خودکار حساب‌ها" else "Auto-Switch Accounts",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = if (autoSwitchState) {
                                    if (isFa) "جابجایی خودکار قبل از اتمام حجم" else "Auto-rotate before exhaustion"
                                } else {
                                    if (isFa) "خاموش • فقط تا پایان ٪۱۰۰" else "Off • Wait until 100% used"
                                },
                                color = if (autoSwitchState) Cyan else Muted,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = autoSwitchState,
                            onCheckedChange = { enabled ->
                                VpnPrefs.setMozillaAutoSwitchAccounts(context, enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = Cyan,
                                uncheckedThumbColor = Muted,
                                uncheckedTrackColor = CardBg,
                                uncheckedBorderColor = CardBorder
                            )
                        )
                    }
                }
            }

            // Inline Add Account / Sign-In Card
            item {
                AnimatedVisibility(visible = expandedAdd) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = Card2,
                        border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = CardBg,
                                border = BorderStroke(1.dp, CardBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf(
                                        0 to (if (isFa) "🔐 ورود مستقیم" else "🔐 Direct Email"),
                                        1 to (if (isFa) "🌐 ورود با مرورگر" else "🌐 Browser")
                                    ).forEach { (idx, title) ->
                                        val selected = methodTab == idx
                                        Surface(
                                            onClick = {
                                                onMethodTabChange(idx)
                                                localError = null
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (selected) Cyan else Color.Transparent
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 9.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = title,
                                                    color = if (selected) Color.Black else TextPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (!coreReady && coreError != null) {
                                Text(coreError, color = Amber, fontSize = 11.sp)
                            }

                            if (methodTab == 1) {
                                Text(
                                    text = if (isFa) {
                                        "ورود از طریق صفحه رسمی accounts.firefox.com درون مرورگر داخلی با عبور از بررسی امنیتی و پشتیبانی از کد تأیید ۲ مرحله‌ای و Google/Apple."
                                    } else {
                                        "Sign in through the official accounts.firefox.com flow with WebChannel bridge and 2FA support."
                                    },
                                    color = Muted,
                                    fontSize = 11.sp
                                )
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    label = { Text(if (isFa) "ایمیل (اختیاری)" else "Email (Optional)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                    trailingIcon = {
                                        Text(
                                            text = "📋",
                                            fontSize = 16.sp,
                                            modifier = Modifier
                                                .clickable {
                                                    clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { email = it }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = { onLaunchBrowserSignIn(email.trim()) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Brush.horizontalGradient(listOf(Cyan, Teal)), RoundedCornerShape(12.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (isFa) "🌐 باز کردن صفحه ورود Firefox" else "🌐 Open Firefox Sign-In",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = Color.White
                                        )
                                    }
                                }
                            } else {
                                val st = signInState
                                when {
                                    st == null -> {
                                        OutlinedTextField(
                                            value = email,
                                            onValueChange = { email = it; localError = null },
                                            label = { Text(if (isFa) "ایمیل Firefox" else "Firefox Email") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                            trailingIcon = {
                                                Text(
                                                    text = "📋",
                                                    fontSize = 16.sp,
                                                    modifier = Modifier
                                                        .clickable {
                                                            clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let {
                                                                email = it
                                                                localError = null
                                                            }
                                                        }
                                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        OutlinedTextField(
                                            value = password,
                                            onValueChange = { password = it; localError = null },
                                            label = { Text(if (isFa) "رمز عبور" else "Password") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                                            trailingIcon = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                    modifier = Modifier.padding(end = 6.dp)
                                                ) {
                                                    Text(
                                                        text = "📋",
                                                        fontSize = 16.sp,
                                                        modifier = Modifier
                                                            .clickable {
                                                                clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let {
                                                                    password = it
                                                                    localError = null
                                                                }
                                                            }
                                                            .padding(horizontal = 6.dp, vertical = 6.dp)
                                                    )
                                                    Text(
                                                        text = if (showPass) "🙈" else "👁",
                                                        fontSize = 17.sp,
                                                        modifier = Modifier
                                                            .clickable { showPass = !showPass }
                                                            .padding(horizontal = 6.dp, vertical = 6.dp)
                                                    )
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        if (localError != null) {
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(localError.orEmpty(), color = Bad, fontSize = 11.sp)
                                                TextButton(
                                                    onClick = {
                                                        localError = null
                                                        onLaunchBrowserSignIn(email.trim())
                                                    },
                                                    contentPadding = PaddingValues(0.dp)
                                                ) {
                                                    Text(
                                                        text = if (isFa) "🌐 امتحان ورود با مرورگر فایرفاکس ›" else "🌐 Try Browser Sign-In instead ›",
                                                        color = Cyan,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }

                                        Button(
                                            onClick = {
                                                working = true
                                                localError = null
                                                scope.launch {
                                                    try {
                                                        val ready = if (coreReady) true else MozillaManager.ensureCoreReady(context)
                                                        if (!ready) {
                                                            localError = mozillaSignInErrorText(
                                                                "",
                                                                MozillaManager.coreError.value.orEmpty(),
                                                                isFa
                                                            )
                                                            return@launch
                                                        }
                                                        signInState = MozillaCoreClient.startSignIn(context, email.trim(), password)
                                                    } catch (e: Exception) {
                                                        localError = mozillaSignInErrorText("", e.message.orEmpty(), isFa)
                                                    } finally {
                                                        working = false
                                                    }
                                                }
                                            },
                                            enabled = !working && email.isNotBlank() && password.isNotEmpty(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(46.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
                                            contentPadding = PaddingValues(0.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        if (!working && email.isNotBlank() && password.isNotEmpty())
                                                            Brush.horizontalGradient(listOf(Cyan, Teal))
                                                        else Brush.horizontalGradient(listOf(CardBg, CardBg)),
                                                        RoundedCornerShape(12.dp)
                                                    )
                                                    .border(1.dp, Cyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (working) {
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Cyan, strokeWidth = 2.dp)
                                                        Text(if (isFa) "در حال ارسال…" else "Sending…", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                    }
                                                } else {
                                                    Text(
                                                        text = if (isFa) "ورود و ثبت حساب موزیلا" else "Sign In to Mozilla",
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp,
                                                        color = Color.White
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    st.step == MozillaSignInSteps.WORKING -> {
                                        Row(
                                            modifier = Modifier.padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                                            Text(
                                                text = if (isFa) "در حال احراز هویت با سرورهای فایرفاکس…" else st.message.ifBlank { "Signing in…" },
                                                color = TextPrimary,
                                                fontSize = 12.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                val idToCancel = st.id
                                                signInState = null
                                                onClearInitialState()
                                                scope.launch { MozillaCoreClient.cancelSignIn(context, idToCancel) }
                                            }
                                        ) {
                                            Text(if (isFa) "لغو" else "Cancel", color = Muted, fontSize = 12.sp)
                                        }
                                    }

                                    st.step == MozillaSignInSteps.NEED_EMAIL_LINK -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                                            Text(
                                                text = if (isFa) "لینک تأیید به ایمیل شما ارسال شد. لطفاً روی لینک داخل ایمیل کلیک کنید…" else "Click the confirmation link sent to your email…",
                                                color = TextPrimary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }

                                    st.needsAnswer -> {
                                        val promptText = when (st.step) {
                                            MozillaSignInSteps.NEED_EMAIL_CODE -> if (isFa) "کد تأیید ارسال‌شده به ایمیل را وارد کنید:" else "Enter the verification code sent to your email:"
                                            MozillaSignInSteps.NEED_TOTP -> if (isFa) "کد احراز هویت دو مرحله‌ای (TOTP) را وارد کنید:" else "Enter your 2FA authenticator code:"
                                            MozillaSignInSteps.NEED_UNBLOCK_CODE -> if (isFa) "کد رفع انسداد (Unblock) ایمیل‌شده را وارد کنید:" else "Enter the unblock code from your email:"
                                            MozillaSignInSteps.NEED_CAPTCHA -> if (isFa) "متن تصویر امنیتی را وارد کنید:" else "Enter the captcha text shown below:"
                                            else -> st.message
                                        }
                                        Text(promptText, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

                                        if (st.error.isNotBlank()) {
                                            Text(
                                                text = mozillaSignInErrorText(st.errorCode, st.error, isFa),
                                                color = Bad,
                                                fontSize = 11.sp
                                            )
                                        }

                                        if (captchaBitmap != null) {
                                            Image(
                                                bitmap = captchaBitmap,
                                                contentDescription = "Captcha",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(84.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color.White)
                                            )
                                        }
                                        val numericStep = st.step == MozillaSignInSteps.NEED_EMAIL_CODE || st.step == MozillaSignInSteps.NEED_TOTP
                                        OutlinedTextField(
                                            value = answer,
                                            onValueChange = { raw -> answer = if (numericStep) raw.toEnglishDigitsAndFilter() else raw },
                                            label = { Text(if (isFa) "کد / پاسخ" else "Code / Answer") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = if (numericStep) KeyboardType.Number else KeyboardType.Text
                                            ),
                                            trailingIcon = {
                                                Text(
                                                    text = "📋",
                                                    fontSize = 16.sp,
                                                    modifier = Modifier
                                                        .clickable {
                                                            clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                                                                answer = if (numericStep) raw.toEnglishDigitsAndFilter() else raw
                                                            }
                                                        }
                                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        if (localError != null) {
                                            Text(localError.orEmpty(), color = Bad, fontSize = 11.sp)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    val idToCancel = st.id
                                                    signInState = null
                                                    answer = ""
                                                    onClearInitialState()
                                                    scope.launch { MozillaCoreClient.cancelSignIn(context, idToCancel) }
                                                },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(if (isFa) "انصراف" else "Cancel", color = Muted, fontSize = 12.sp)
                                            }
                                            Button(
                                                onClick = {
                                                    working = true
                                                    localError = null
                                                    val codeToSend = answer.trim()
                                                    scope.launch {
                                                        try {
                                                            val updated = MozillaCoreClient.answerSignIn(context, st.id, codeToSend)
                                                            signInState = updated
                                                            if (updated.error.isBlank()) answer = ""
                                                        } catch (e: Exception) {
                                                            localError = mozillaSignInErrorText("", e.message.orEmpty(), isFa)
                                                        } finally {
                                                            working = false
                                                        }
                                                    }
                                                },
                                                enabled = !working && answer.isNotBlank(),
                                                modifier = Modifier.weight(1f),
                                                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                if (working) {
                                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.Black, strokeWidth = 2.dp)
                                                } else {
                                                    Text(if (isFa) "تأیید کد" else "Submit", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }

                                    st.step == MozillaSignInSteps.FAILED || st.step == MozillaSignInSteps.CANCELLED -> {
                                        Text(
                                            text = mozillaSignInErrorText(st.errorCode, st.error, isFa),
                                            color = Bad,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (st.errorCode == MozillaSignInErrors.NO_ACCOUNT) {
                                            TextButton(
                                                onClick = { openExternal("https://accounts.firefox.com/signup") },
                                                contentPadding = PaddingValues(0.dp)
                                            ) {
                                                Text(if (isFa) "ساخت حساب در accounts.firefox.com ›" else "Create Firefox account ›", color = Cyan, fontSize = 11.sp)
                                            }
                                        } else if (st.errorCode == MozillaSignInErrors.NO_PASSWORD) {
                                            TextButton(
                                                onClick = { openExternal("https://accounts.firefox.com/settings/change_password") },
                                                contentPadding = PaddingValues(0.dp)
                                            ) {
                                                Text(if (isFa) "تنظیم رمز عبور در فایرفاکس ›" else "Set password in Firefox ›", color = Cyan, fontSize = 11.sp)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    signInState = null
                                                    answer = ""
                                                    localError = null
                                                    onClearInitialState()
                                                },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(if (isFa) "تلاش مجدد" else "Try Again", color = Cyan, fontSize = 12.sp)
                                            }
                                            Button(
                                                onClick = {
                                                    signInState = null
                                                    onLaunchBrowserSignIn(email.trim())
                                                },
                                                modifier = Modifier.weight(1f),
                                                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(if (isFa) "🌐 ورود با مرورگر" else "🌐 Browser", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                    }

                                    st.step == MozillaSignInSteps.DONE -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Icon(Icons.Filled.Check, contentDescription = null, tint = Good)
                                            Text(if (isFa) "ورود با موفقیت انجام شد!" else "Signed in!", color = Good, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (accounts.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg,
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Text(
                            text = if (isFa) "هنوز حسابی ذخیره نشده است؛ از فرم بالا وارد حساب Firefox VPN شوید." else "No saved Mozilla accounts yet.",
                            color = Muted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp, horizontal = 14.dp)
                        )
                    }
                }
            } else {
                items(accounts.indices.toList(), key = { accounts[it].id }) { idx ->
                    val acc = accounts[idx]
                    MozillaAccountCard(
                        index = idx,
                        total = accounts.size,
                        account = acc,
                        thresholdPercent = thresholdPercent,
                        busy = acc.id in busyAccounts,
                        isFa = isFa,
                        onMoveUp = { onMoveAccount(acc.id, -1) },
                        onMoveDown = { onMoveAccount(acc.id, +1) },
                        onToggleEnabled = { onToggleEnabled(acc.id, it) },
                        onUseNow = { onUseNow(acc.id) },
                        onSignInAgain = { onSignInAgain(acc) },
                        onRefresh = { onRefreshAccount(acc.id) },
                        onRemove = { onRemoveAccount(acc) }
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun MozillaTransportSubPage(
    isFa: Boolean,
    selectedMode: String,
    stealthAntiDpi: Boolean,
    vpnActive: Boolean,
    onSelectMode: (String) -> Unit,
    onBack: () -> Unit
) {
    val activeTag = if (isFa) "فعال" else "Active"
    val modeBadge = when (selectedMode) {
        "h3" -> "H3 · QUIC"
        "h1" -> "HTTP/1.1"
        "h2" -> "H2 · uTLS"
        else -> if (isFa) "هوشمند" else "Auto"
    }

    Scaffold(
        topBar = {
            MozillaSubPageTopBar(
                title = if (isFa) "پروتکل ارتباطی موزیلا" else "Mozilla Transport Protocol",
                onBack = onBack
            ) {
                Badge(modeBadge, Cyan)
                FeatureInfoButton(
                    title = if (isFa) "پروتکل انتقال شبکه در موزیلا" else "Mozilla Transport Protocol",
                    description = if (isFa) {
                        "تعیین می‌کند تونل Mozilla VPN از چه لایه رمزشده‌ای برای عبور از فایروال Fastly استفاده کند:\n\n" +
                        "• ⚡ هوشمند (Auto): حالت پیشنهادی؛ با توجه به نوع شبکه (Wi-Fi یا دیتا) و روشن بودن Anti-DPI بهترین پروتکل را انتخاب می‌کند و در صورت مسدود بودن خودکار سوییچ می‌کند.\n" +
                        "• H2 · HTTP/2 (uTLS): ترافیک را شبیه مرورگر Firefox روی TCP پنهان می‌کند؛ مناسب اینترنت‌های محدود و ضد DPI.\n" +
                        "• H3 · QUIC (UDP): سریع‌ترین حالت با کمترین تأخیر روی UDP در شبکه‌های آزاد.\n" +
                        "• HTTP/1.1: حالت پشتیبان برای شبکه‌هایی که HTTP/2 و QUIC را مسدود می‌کنند."
                    } else {
                        "Controls how Mozilla VPN wraps its Fastly proxy tunnel:\n\n" +
                        "• ⚡ Smart Auto: Recommended default; adapts to Wi-Fi/Mobile and Anti-DPI with automatic runtime fallback.\n" +
                        "• H2 · HTTP/2 (uTLS): Mimics Firefox TLS over TCP with uTLS; best for restricted networks.\n" +
                        "• H3 · QUIC (UDP): Lowest latency over UDP on open networks.\n" +
                        "• HTTP/1.1: Legacy fallback when H2 and H3 are blocked."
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
            if (vpnActive) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Amber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (isFa) "⚡ اتصال موزیلا هم‌اکنون فعال است؛ تغییر پروتکل بلافاصله روی هسته اعمال می‌شود."
                        else "⚡ Mozilla VPN is active — protocol changes sync immediately with the core.",
                        color = Amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            // 1. Smart Auto
            val context = LocalContext.current
            val netInfo by NetworkWatch.info.collectAsState()
            val isWifiNow = remember(netInfo) { MozillaManager.isWifiOrEthernet(context) }
            val autoSelected = selectedMode == "auto"
            val autoExpected = MozillaSettingsSync.resolveEffectiveTransport("auto", stealthAntiDpi, isWifi = isWifiNow)
            val networkTitle = netInfo?.displayLabel(isFa)
                ?: if (isWifiNow) (if (isFa) "وایفای (Wi-Fi)" else "Wi-Fi") else (if (isFa) "اینترنت سیم‌کارت" else "Mobile Data")
            val networkReason = when {
                stealthAntiDpi -> if (isFa) {
                    "چون «حالت مبدل Anti-DPI» روشن است، روی H2 + Hello-Split تنظیم شد"
                } else {
                    "Anti-DPI is ON, so H2 (uTLS + Hello-Split) is selected"
                }
                isWifiNow -> if (isFa) {
                    "روی Wi-Fi سریع‌ترین حالت (H3) انتخاب شد؛ در صورت فیلتر خودکار به H2 می‌رود"
                } else {
                    "Fast H3 selected on Wi-Fi; auto-falls back to H2 if UDP is blocked"
                }
                else -> if (isFa) {
                    "روی اینترنت موبایل برای پایداری بیشتر و عبور از محدودیت UDP، H2 انتخاب شد"
                } else {
                    "H2 selected on mobile data for higher stability against UDP throttling"
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onSelectMode("auto") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (autoSelected) Cyan else CardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            RadioButton(
                                selected = autoSelected,
                                onClick = { onSelectMode("auto") },
                                colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                            )
                            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = if (isFa) "⚡ هوشمند (پیشنهادی)" else "⚡ Smart Auto (Recommended)",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                    if (autoSelected) Badge(activeTag, Good)
                                }
                                Text(
                                    text = if (isFa) {
                                        "انتخاب خودکار بهترین پروتکل بر اساس شبکه و جابجایی فوری در صورت خطا"
                                    } else {
                                        "Automatically picks the optimal protocol for your network with automatic fallback"
                                    },
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        FeatureInfoButton(
                            title = if (isFa) "پروتکل هوشمند موزیلا (Smart Auto)" else "Mozilla Smart Auto",
                            description = if (isFa) {
                                "چه کار می‌کند؟ بهترین پروتکل را بر اساس نوع اینترنت (Wi-Fi یا همراه) و تنظیم «حالت مبدل Anti-DPI» خودکار انتخاب می‌کند.\n\n" +
                                "• اگر Anti-DPI روشن باشد یا روی اینترنت موبایل باشید، از H2 (uTLS + Hello-Split) استفاده می‌کند.\n" +
                                "• اگر روی Wi-Fi بدون Anti-DPI باشید، H3 سریع را آزمایش می‌کند و اگر مسدود بود خودکار روی H2/H1 می‌نشیند.\n\n" +
                                "بهترین گزینه برای کاربرانی که نمی‌خواهند درگیر تنظیمات فنی شوند."
                            } else {
                                "What it does: Picks the best transport based on your network and Anti-DPI state, with automatic fallback if a handshake stalls."
                            }
                        )
                    }

                    // Live Network & Auto-Resolved Protocol Box
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = Card2,
                        border = BorderStroke(1.dp, if (autoSelected) Cyan.copy(alpha = 0.45f) else CardBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (isWifiNow) "📶" else "📱", fontSize = 14.sp)
                                    Text(
                                        text = if (isFa) "شبکه فعلی: $networkTitle" else "Current Network: $networkTitle",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Badge(
                                    text = if (isFa) "انتخاب فعلی: ${autoExpected.uppercase()}" else "Active: ${autoExpected.uppercase()}",
                                    color = if (autoSelected) Good else Cyan
                                )
                            }
                            Text(
                                text = networkReason,
                                color = Muted,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }

            // 2. H2 · HTTP/2 (uTLS)
            val h2Selected = selectedMode == "h2"
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onSelectMode("h2") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (h2Selected) Cyan else CardBorder)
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
                            selected = h2Selected,
                            onClick = { onSelectMode("h2") },
                            colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                        )
                        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("H2 · HTTP/2 (uTLS)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (h2Selected) Badge(activeTag, Good)
                            }
                            Text(
                                text = if (isFa) {
                                    "استتار ترافیک روی TCP با امضای مرورگر Firefox؛ بهترین پایداری و سازگاری با Anti-DPI"
                                } else {
                                    "Firefox-fingerprinted TLS over TCP; highest stability and full Anti-DPI support"
                                },
                                color = Muted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FeatureInfoButton(
                        title = if (isFa) "پروتکل H2 · HTTP/2 (uTLS)" else "H2 · HTTP/2 (uTLS)",
                        description = if (isFa) {
                            "چه کار می‌کند؟ ترافیک VPN را دقیقاً شبیه اتصال عادی HTTPS مرورگر فایرفاکس روی TCP رمزنگاری می‌کند.\n\n" +
                            "مناسب برای: اینترنت‌های همراه، فیلترینگ شدید و زمانی که قابلیت «حالت مبدل Anti-DPI» را روشن کرده‌اید."
                        } else {
                            "Camouflages VPN traffic as standard Firefox HTTPS traffic over TCP with uTLS and SNI splitting support."
                        }
                    )
                }
            }

            // 3. H3 · QUIC (UDP)
            val h3Selected = selectedMode == "h3"
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onSelectMode("h3") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (h3Selected) Cyan else CardBorder)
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
                            selected = h3Selected,
                            onClick = { onSelectMode("h3") },
                            colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                        )
                        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("H3 · QUIC (UDP)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (h3Selected) Badge(activeTag, Good)
                            }
                            Text(
                                text = if (isFa) {
                                    "سرعت بالا و تأخیر کمتر روی بستر UDP؛ مناسب شبکه‌های آزادتر"
                                } else {
                                    "Fastest QUIC over UDP transport; lowest latency on open networks"
                                },
                                color = Muted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FeatureInfoButton(
                        title = if (isFa) "پروتکل H3 · QUIC (UDP)" else "H3 · QUIC (UDP)",
                        description = if (isFa) {
                            "چه کار می‌کند؟ از نسخه ۳ HTTP روی UDP برای انتقال سریع‌تر و بدون افت سرعت ناشی از TCP استفاده می‌کند.\n\n" +
                            "⚠️ نکته: در برخی اپراتورها پورت‌های UDP یا QUIC محدود هستند؛ اگر وصل نشد روی «هوشمند» یا H2 بگذارید."
                        } else {
                            "Uses HTTP/3 over QUIC/UDP for lower latency and faster multiplexing. Switch to Auto or H2 if your ISP throttles UDP."
                        }
                    )
                }
            }

            // 4. HTTP/1.1
            val h1Selected = selectedMode == "h1"
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onSelectMode("h1") },
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, if (h1Selected) Cyan else CardBorder)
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
                            selected = h1Selected,
                            onClick = { onSelectMode("h1") },
                            colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
                        )
                        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("HTTP/1.1 (Fallback)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (h1Selected) Badge(activeTag, Good)
                            }
                            Text(
                                text = if (isFa) {
                                    "حالت کلاسیک برای عبور از فایروال‌ها یا پروکسی‌هایی که HTTP/2 را مختل می‌کنند"
                                } else {
                                    "Legacy TLS HTTP/1.1 tunnel for restrictive proxies blocking HTTP/2"
                                },
                                color = Muted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FeatureInfoButton(
                        title = if (isFa) "پروتکل HTTP/1.1 (حالت پشتیبان)" else "HTTP/1.1 Fallback",
                        description = if (isFa) {
                            "چه کار می‌کند؟ از اتصال استاندارد HTTP/1.1 روی TLS استفاده می‌کند.\n\n" +
                            "چه زمانی استفاده کنیم؟ تنها در صورتی که شبکه شما HTTP/2 و QUIC را مختل کرده باشد و H2 هم وصل نشود."
                        } else {
                            "Classic HTTP/1.1 over TLS fallback when HTTP/2 and QUIC are blocked by intermediate firewalls."
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MozillaTileSubPage(
    isFa: Boolean,
    useSmartTile: Boolean,
    vpnPhase: MozillaVpnPhase,
    selectedCountryCode: String,
    connectedCountryCode: String?,
    locale: Locale,
    onSelectSmartTile: (Boolean) -> Unit,
    bannerMessage: String?,
    onBannerMessage: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val foxfire = Color(0xFFFF7139)
    val firefoxViolet = Color(0xFF7C3AED)
    var tileEnabled by remember {
        mutableStateOf(QuickTileHelper.isTileEnabled(context, MozillaTileService::class.java))
    }

    var lastTapTime by remember { mutableLongStateOf(0L) }
    val debounceClick: (() -> Unit) -> Unit = { action ->
        val now = System.currentTimeMillis()
        if (now - lastTapTime >= 450L) {
            lastTapTime = now
            action()
        }
    }

    val isConnected = vpnPhase == MozillaVpnPhase.CONNECTED
    val isActive = isConnected || vpnPhase == MozillaVpnPhase.CONNECTING
    val targetCode = (if (isConnected) connectedCountryCode else null)?.takeIf { it.length == 2 }
        ?: selectedCountryCode.takeIf { it.length == 2 }
    val selectedPlace = targetCode?.let { GeoLabel.countryFromCode(it, locale) }

    Scaffold(
        topBar = {
            MozillaSubPageTopBar(
                title = if (isFa) "عملیات کنترل سنتر (Mozilla AS)" else "Control Center (Mozilla AS)",
                onBack = onBack
            ) {
                FeatureInfoButton(
                    title = if (isFa) "عملیات کاشی کنترل سنتر موزیلا" else "Mozilla Quick Settings Tile Action",
                    description = if (isFa) {
                        "کاشی «Mozilla AS» با لوگوی اختصاصی موزیلا VPN در پنل کنترل سنتر اندروید قرار می‌گیرد و بدون باز کردن برنامه، VPN را قطع یا وصل می‌کند.\n\n" +
                        "• اتصال هوشمند: سریع‌ترین سرور پاسخ‌گو را پیدا و متصل می‌کند.\n" +
                        "• اتصال دستی: مستقیم به آخرین کشور انتخاب‌شده در تب موزیلا وصل می‌شود.\n\n" +
                        "نگه داشتن انگشت روی کاشی، مستقیم بخش موزیلا را باز می‌کند."
                    } else {
                        "Places the 'Mozilla AS' tile in Android Quick Settings to toggle Mozilla VPN without opening the app.\n\n" +
                        "• Smart Connect: Picks the fastest responding Mozilla server automatically.\n" +
                        "• Manual Connect: Connects straight to your last selected Mozilla country."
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
                    color = Cyan.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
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

            // 1. Sleek Live Android Quick Settings Control Center Preview
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = CardBg,
                border = BorderStroke(1.dp, foxfire.copy(alpha = 0.48f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MozillaVpnBrandIcon(modifier = Modifier.size(22.dp))
                            Text(
                                text = if (isFa) "پیش‌نمایش کاشی کنترل سنتر" else "Control Center Tile Preview",
                                color = TextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                        Badge(
                            text = if (tileEnabled) (if (isFa) "فعال" else "Enabled") else (if (isFa) "غیرفعال" else "Disabled"),
                            color = if (tileEnabled) Good else Bad
                        )
                    }

                    // Simulated Android QS Pill Tile using the real Mozilla QS vector icon
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, if (isActive) Cyan.copy(alpha = 0.72f) else CardBorder)
                    ) {
                        val tileBrush = if (isActive) {
                            Brush.horizontalGradient(listOf(foxfire, firefoxViolet))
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
                                    .background(if (isActive) Color.Black.copy(alpha = 0.24f) else foxfire.copy(alpha = 0.16f))
                                    .border(1.dp, if (isActive) Color.White.copy(alpha = 0.38f) else foxfire.copy(alpha = 0.45f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_qs_tile_mozilla),
                                    contentDescription = "Mozilla Tile Icon",
                                    tint = if (isActive) Color.White else foxfire,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Mozilla AS",
                                    color = if (isActive) Color.White else TextPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp
                                )
                                val subtitle = when {
                                    isConnected -> if (isFa) "متصل • ${selectedPlace?.flag ?: "🌐"} ${selectedPlace?.name ?: targetCode.orEmpty()}" else "Connected • ${selectedPlace?.name ?: targetCode.orEmpty()}"
                                    isActive -> if (isFa) "در حال اتصال…" else "Connecting…"
                                    useSmartTile -> if (isFa) "حالت هوشمند · سریع‌ترین سرور موزیلا" else "Smart Mode · Fastest Mozilla server"
                                    selectedPlace != null -> if (isFa) "حالت دستی · ${selectedPlace.flag} ${selectedPlace.name}" else "Manual Mode · ${selectedPlace.flag} ${selectedPlace.name}"
                                    else -> if (isFa) "حالت دستی · آخرین کشور انتخابی" else "Manual Mode · Last selected country"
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
                                    color = if (isConnected) Color.White else Cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Tile Click Behavior Section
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
                    MozillaTileModeOptionRow(
                        selected = useSmartTile,
                        emoji = "⚡",
                        title = stringResource(R.string.smart_tile_option_smart),
                        description = if (isFa) "هنگام زدن دکمه در کنترل سنتر، سریع‌ترین سرور موزیلا را پیدا و متصل می‌کند"
                        else "Finds and connects to the lowest-ping Mozilla server from Quick Settings",
                        activeLabel = activeTag,
                        onClick = {
                            debounceClick {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectSmartTile(true)
                            }
                        }
                    )

                    MozillaTileModeOptionRow(
                        selected = !useSmartTile,
                        emoji = selectedPlace?.flag ?: "🎛️",
                        title = stringResource(R.string.smart_tile_option_manual),
                        description = if (selectedPlace != null) {
                            if (isFa) "اتصال مستقیم به ${selectedPlace.flag} ${selectedPlace.name}"
                            else "Connect directly to ${selectedPlace.flag} ${selectedPlace.name}"
                        } else {
                            if (isFa) "مستقیم به آخرین کشور انتخاب‌شده در تب موزیلا متصل می‌شود"
                            else "Connects directly to your last manually chosen Mozilla country"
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

            // 3. Quick Settings Management Actions Card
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
                                serviceClass = MozillaTileService::class.java,
                                label = "Mozilla AS",
                                isFa = isFa,
                                iconRes = R.drawable.ic_qs_tile_mozilla
                            ) { msg ->
                                tileEnabled = QuickTileHelper.isTileEnabled(context, MozillaTileService::class.java)
                                MozillaTileService.refresh(context)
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
                                .background(Brush.horizontalGradient(listOf(foxfire, Cyan)), RoundedCornerShape(14.dp)),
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
                                MozillaTileService.refresh(context)
                                tileEnabled = QuickTileHelper.isTileEnabled(context, MozillaTileService::class.java)
                                onBannerMessage(
                                    if (isFa) "✅ آیکون و وضعیت کاشی «Mozilla AS» تازه‌سازی شد."
                                    else "✅ «Mozilla AS» tile icon & state refreshed."
                                )
                            },
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = if (isFa) "🔄 تازه‌سازی کاشی" else "🔄 Refresh Tile",
                                color = Cyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                QuickTileHelper.disableTile(
                                    context = context,
                                    serviceClass = MozillaTileService::class.java,
                                    label = "Mozilla AS",
                                    isFa = isFa
                                ) { msg ->
                                    tileEnabled = QuickTileHelper.isTileEnabled(context, MozillaTileService::class.java)
                                    onBannerMessage(msg)
                                }
                            },
                            enabled = tileEnabled,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (tileEnabled) Bad.copy(alpha = 0.55f) else CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (tileEnabled) Bad else Muted)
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
                        text = if (isFa) "نکته: اگر از قبل کاشی در کنترل سنتر دارید، با یک بار «تازه‌سازی کاشی» آیکون جدید موزیلا نمایش داده می‌شود؛ نگه داشتن انگشت روی آن هم تب موزیلا را باز می‌کند."
                        else "Tip: If the tile is already pinned, tap Refresh Tile to show the new Mozilla icon; long-press it to jump straight to Mozilla VPN.",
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
private fun MozillaTileModeOptionRow(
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
        color = if (selected) Cyan.copy(alpha = 0.11f) else Card2,
        border = BorderStroke(1.dp, if (selected) Cyan else CardBorder)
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
                    .background(if (selected) Cyan.copy(alpha = 0.2f) else SubCardBg),
                contentAlignment = Alignment.Center
            ) {
                Text(emoji, fontSize = 17.sp)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
                    if (selected) Badge(activeLabel, Good)
                }
                Text(description, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
            )
        }
    }
}

@Composable
private fun MozillaHistorySubPage(
    isFa: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val historyList by MozillaHistoryStore.history.collectAsState()
    val lifetimeMap by MozillaHistoryStore.lifetimeServerStats.collectAsState()
    val serviceRunning by MozillaManager.serviceRunning.collectAsState()
    val status by MozillaManager.status.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    var ticker by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        MozillaHistoryStore.load(context)
        while (true) {
            delay(1_000L)
            ticker++
        }
    }

    val liveRx = if (serviceRunning) status.traffic.totalDown else 0L
    val liveTx = if (serviceRunning) status.traffic.totalUp else 0L

    val (totalRx, totalTx) = remember(historyList, lifetimeMap, ticker, liveRx, liveTx) {
        MozillaHistoryStore.getLifetimeUsageBytes(liveRx, liveTx)
    }
    val totalDurationSec = remember(historyList, lifetimeMap, ticker) {
        MozillaHistoryStore.getTotalLifetimeDurationSeconds()
    }
    val totalSessions = remember(historyList, lifetimeMap) {
        MozillaHistoryStore.getTotalLifetimeSessions()
    }
    val serverUsageMap = remember(historyList, lifetimeMap, ticker, liveRx, liveTx) {
        MozillaHistoryStore.getPerServerLifetimeUsage(liveRx, liveTx)
    }
    val intelByServer = remember(historyList) {
        MozillaHistoryStore.getConnectionIntelligence().associateBy { it.serverName }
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
            title = { Text(if (isFa) "پاک‌سازی تاریخچه موزیلا" else "Clear Mozilla History", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(if (isFa) "تمام سوابق و آمار اتصال موزیلا پاک می‌شود (تاثیری بر آمار TunnelBearVPN ندارد)." else "Clears all Mozilla VPN logs and stats (does not touch TunnelBearVPN).", color = TextPrimary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    MozillaHistoryStore.clear(context)
                    confirmClear = false
                }) {
                    Text(if (isFa) "پاک‌سازی" else "Clear", color = Bad, fontWeight = FontWeight.Bold)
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
            MozillaSubPageTopBar(
                title = if (isFa) "تاریخچه اتصالات موزیلا 🦊" else "Mozilla Connection History 🦊",
                onBack = onBack
            ) {
                if (historyList.isNotEmpty() || lifetimeMap.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text(if (isFa) "پاک‌سازی" else "Clear", color = Bad, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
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
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (isFa) "خلاصه کل موزیلا" else "Mozilla Lifetime Summary", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Badge(if (isFa) "مجزا" else "Isolated", Good)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column {
                                Text(stringResource(R.string.history_total_data), color = Muted, fontSize = 11.sp)
                                Text(formatTrafficSize(totalRx + totalTx), color = Cyan, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("▼ ${formatTrafficSize(totalRx)}", color = Good, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text("▲ ${formatTrafficSize(totalTx)}", color = Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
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
                                    text = if (totalDurationSec > 0) MozillaHistoryStore.formatDuration(totalDurationSec, !isFa) else "—",
                                    color = Cyan,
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
                    Text(
                        text = if (isFa) "مصرف به تفکیک کشور موزیلا" else "Per-Country Mozilla Usage",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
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
                                                val rCol = if (intel.successRatePercent >= 80) Good else if (intel.successRatePercent >= 50) Amber else Bad
                                                Badge("${intel.successRatePercent}%", rCol)
                                            }
                                        }
                                        Text(
                                            stringResource(R.string.history_session_count, usage.sessionCount) + " • " + MozillaHistoryStore.formatDuration(usage.totalDurationSeconds, !isFa),
                                            color = Muted,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Text(formatTrafficSize(serverTotal), color = Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            LinearProgressIndicator(
                                progress = frac,
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                color = Cyan,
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
                        text = if (isFa) "هنوز سابقه اتصالی در موزیلا ثبت نشده است." else "No Mozilla VPN sessions recorded yet.",
                        color = Muted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(28.dp)
                    )
                }
            } else {
                items(historyList, key = { it.id }) { item ->
                    val statusColor = when (item.status) {
                        "ACTIVE", "COMPLETED" -> Good
                        "SWITCHED" -> Cyan
                        "FAILED" -> Bad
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
                        MozillaHistoryStore.formatDuration(((System.currentTimeMillis() - item.startTimeMs) / 1000L).coerceAtLeast(0L), !isFa)
                    } else {
                        MozillaHistoryStore.formatDuration(item.durationSeconds, !isFa)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = CardBg,
                        border = BorderStroke(1.dp, if (item.status == "ACTIVE") Good.copy(alpha = 0.55f) else CardBorder)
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
                                    "${MozillaHistoryStore.formatTime(item.startTimeMs)} → ${item.endTimeMs?.let { MozillaHistoryStore.formatTime(it) } ?: stringResource(R.string.status_now)} • ${MozillaHistoryStore.formatDate(item.startTimeMs)}",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                                Text(durText, color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun MozillaDataUsageSubPage(
    isFa: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val totalUpdated by MozillaDataUsageTracker.totalUpdated.collectAsState()
    val lifetimeRx by MozillaDataUsageTracker.lifetimeRx.collectAsState()
    val lifetimeTx by MozillaDataUsageTracker.lifetimeTx.collectAsState()
    var showResetDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        MozillaDataUsageTracker.load(context)
    }

    val usageIntervals = remember(totalUpdated, isFa) {
        val gb = 1024L * 1024L * 1024L
        val nowMs = System.currentTimeMillis()
        listOf(
            Triple(if (isFa) "امروز (۲۴ ساعت گذشته)" else "Today (Last 24h)", JalaliDate.formatRange(1, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 1) to 5 * gb),
            Triple(if (isFa) "۷ روز گذشته" else "Last 7 Days", JalaliDate.formatRange(7, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 7) to 25 * gb),
            Triple(if (isFa) "۱۵ روز گذشته" else "Last 15 Days", JalaliDate.formatRange(15, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 15) to 50 * gb),
            Triple(if (isFa) "۱ ماه گذشته" else "Last 1 Month", JalaliDate.formatRange(30, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 30) to 100 * gb),
            Triple(if (isFa) "۳ ماه گذشته" else "Last 3 Months", JalaliDate.formatRange(90, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 90) to 300 * gb),
            Triple(if (isFa) "۶ ماه گذشته" else "Last 6 Months", JalaliDate.formatRange(180, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 180) to 600 * gb),
            Triple(if (isFa) "۱ سال گذشته" else "Last 1 Year", JalaliDate.formatRange(365, nowMs, isFa), MozillaDataUsageTracker.getRxTxForDays(context, 365) to 1200 * gb)
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(if (isFa) "بازنشانی مصرف داده موزیلا" else "Reset Mozilla Data Usage", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text(if (isFa) "تمام آمار ترافیک ثبت‌شده موزیلا صفر می‌شود (آمار برنامه اصلی دست‌نخورده می‌ماند)." else "Resets Mozilla VPN traffic counters only (TunnelBearVPN usage stays intact).", color = Color.White, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    MozillaDataUsageTracker.resetUsage(context)
                    showResetDialog = false
                }) {
                    Text(if (isFa) "پاک‌سازی" else "Clear", color = Bad, fontWeight = FontWeight.Bold)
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
            MozillaSubPageTopBar(
                title = if (isFa) "جزئیات مصرف داده موزیلا 📊" else "Mozilla Data Usage 📊",
                onBack = onBack
            ) {
                Badge(if (isFa) "مجزا" else "Isolated", Good)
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
            // Lifetime Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(if (isFa) "مجموع کل موزیلا" else "Total Mozilla Traffic", color = Muted, fontSize = 11.sp)
                        Text(formatTrafficSize(lifetimeRx + lifetimeTx), color = Cyan, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("▼ ${formatTrafficSize(lifetimeRx)}", color = Good, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("▲ ${formatTrafficSize(lifetimeTx)}", color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                                Text(formatTrafficSize(total), color = Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("▼ ${formatTrafficSize(rxTx.first)}  ▲ ${formatTrafficSize(rxTx.second)}", color = Muted, fontSize = 10.sp)
                            }
                        }
                        LinearProgressIndicator(
                            progress = frac,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (total > 0) Cyan else CardBorder,
                            trackColor = CardBorder
                        )
                    }
                }
            }

            Button(
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Bad.copy(alpha = 0.2f), contentColor = Bad),
                border = BorderStroke(1.dp, Bad.copy(alpha = 0.5f))
            ) {
                Text(if (isFa) "🗑 بازنشانی مصرف داده موزیلا" else "🗑 Reset Mozilla Data Usage", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MozillaLinkedSettingsSubPage(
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
            MozillaSubPageTopBar(
                title = if (isFa) "تنظیمات همگام با برنامه" else "Linked Main App Settings",
                onBack = onBack
            ) {
                Badge(if (isFa) "همگام" else "Synced", Good)
                FeatureInfoButton(
                    title = if (isFa) "همگام‌سازی خودکار تنظیمات اصلی" else "Automatic Settings Sync",
                    description = if (isFa) {
                        "تمام تنظیمات شبکه، DNS/DoH، MTU، امنیت ضد نشت، فیلتر برنامه‌ها، بایپس ایران/LAN، اتصال خودکار در اجرا و پوسته رنگی که در تب تنظیمات اصلی تغییر می‌دهید، بدون نیاز به تنظیم دوباره روی موزیلا هم اعمال می‌شوند."
                    } else {
                        "All global network, DNS/DoH, MTU, leak protection, Split App, LAN/Iran bypass, auto-connect, and theme settings you change in the main Settings tab automatically apply to Mozilla VPN."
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
            // 1. Network & Routing
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isFa) "🌐 شبکه و مسیریابی (همگام زنده)" else "🌐 Network & Routing (Live Sync)",
                        color = Cyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    LinkedSettingRow(
                        label = if (isFa) "اندازه بسته شبکه (MTU)" else "Packet Size (MTU)",
                        value = "$activeMtu (${if (mtuMode == "auto") (if (isFa) "خودکار" else "Auto") else (if (isFa) "دستی" else "Manual")})",
                        valueColor = Cyan
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "حالت DNS و DoH" else "DNS & DoH Mode",
                        value = dnsSummary,
                        valueColor = if (dohEnabled) Good else Amber
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "فیلتر برنامه‌ها (Split App)" else "Per-App Split Tunneling",
                        value = if (perAppEnabled) (if (isFa) "فعال ($perAppCount برنامه)" else "ON ($perAppCount apps)") else offLabel,
                        valueColor = if (perAppEnabled) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "دور زدن شبکه محلی (LAN)" else "Bypass LAN Subnets",
                        value = if (bypassLan) onLabel else offLabel,
                        valueColor = if (bypassLan) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "دور زدن سایت‌ها و بانک‌های ایران" else "Bypass Iranian Sites & Banks",
                        value = if (bypassIr) onLabel else offLabel,
                        valueColor = if (bypassIr) Good else Muted
                    )
                }
            }

            // 2. Security & Anti-Censorship
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isFa) "🛡️ امنیت، ضد فیلترینگ و ضد نشت" else "🛡️ Security, Anti-DPI & Leak Guard",
                        color = Cyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    LinkedSettingRow(
                        label = if (isFa) "حالت مبدل (Anti-DPI Hello-Split)" else "Anti-DPI (Hello-Split)",
                        value = if (stealthAntiDpi) (if (isFa) "روشن (SNI)" else "ON (SNI)") else (if (isFa) "خودکار" else "Auto"),
                        valueColor = if (stealthAntiDpi) Good else Cyan
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "مسدودسازی IPv6" else "Block IPv6",
                        value = if (blockIpv6) onLabel else offLabel,
                        valueColor = if (blockIpv6) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "محافظت WebRTC" else "WebRTC Leak Guard",
                        value = if (webrtcProtect) onLabel else offLabel,
                        valueColor = if (webrtcProtect) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "کیل‌سوییچ (Kill Switch)" else "Kill Switch",
                        value = if (killSwitch) onLabel else offLabel,
                        valueColor = if (killSwitch) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "قفل سخت‌گیرانه DNS تونل" else "Strict Tunnel DNS",
                        value = if (strictDns) onLabel else offLabel,
                        valueColor = if (strictDns) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "محافظت یکپارچه ضد نشت" else "Unified Leak Protection",
                        value = if (leakProtect) onLabel else offLabel,
                        valueColor = if (leakProtect) Good else Muted
                    )
                }
            }

            // 3. App Behavior & Theme
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isFa) "🎨 رفتار و ظاهر برنامه" else "🎨 Behavior & Theme",
                        color = Cyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    LinkedSettingRow(
                        label = if (isFa) "اتصال خودکار هنگام باز شدن برنامه" else "Auto-Connect on Launch",
                        value = if (autoConnectLaunch) onLabel else offLabel,
                        valueColor = if (autoConnectLaunch) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "نمایش سرعت لحظه‌ای در نوتیفیکیشن" else "Live Speed in Notification",
                        value = if (showNotifSpeed) onLabel else offLabel,
                        valueColor = if (showNotifSpeed) Good else Muted
                    )
                    Divider(color = CardBorder)
                    LinkedSettingRow(
                        label = if (isFa) "پوسته رنگی فعال" else "Active App Theme",
                        value = themeName,
                        valueColor = Cyan
                    )
                }
            }

            // 4. OpenVPN-only clarification + Global Settings Shortcut
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Card2,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Text(
                    text = if (isFa) {
                        "ℹ️ تنظیمات اختصاصی OpenVPN (مانند Multi-Hop، بافر XOR 384KB، پروتکل UDP/TCP/SmartRelay و حساب‌های TunnelBear) تأثیری روی موزیلا ندارند؛ بخش موزیلا از پروتکل ارتباطی (هوشمند/H2/H3/H1)، کش پینگ و تاریخچه کاملاً مستقل خود استفاده می‌کند."
                    } else {
                        "ℹ️ OpenVPN-only options (Multi-Hop, XOR 384KB buffer, UDP/TCP/SmartRelay, TunnelBear accounts) stay isolated from Mozilla VPN, which uses its own transport (Auto/H2/H3/H1), ping cache, and history."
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
                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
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
private fun LinkedSettingRow(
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

@Composable
private fun MozillaLocationCard(
    loc: MozillaLocation,
    selected: Boolean,
    favorite: Boolean,
    isFa: Boolean,
    locale: Locale,
    onToggleFavorite: () -> Unit,
    onClick: () -> Unit
) {
    val geo = GeoLabel.countryFromCode(loc.code, locale)
    val flag = geo?.flag ?: "🌐"
    val countryName = geo?.name ?: loc.name.ifBlank { loc.code }
    val city = loc.city.takeIf { it.isNotBlank() && !it.equals(countryName, true) }

    val pingText = when {
        loc.pingMs > 0 -> "${loc.pingMs} ms"
        loc.pingError.isNotEmpty() -> if (isFa) "بی‌پاسخ" else "No reply"
        else -> "—"
    }
    val pingColor = when {
        loc.pingMs in 1..150 -> Good
        loc.pingMs in 151..320 -> Amber
        loc.pingMs > 320 -> Bad
        loc.pingError.isNotEmpty() -> Bad
        else -> Muted
    }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) Card2 else CardBg,
        border = BorderStroke(
            1.dp,
            when {
                selected -> Cyan.copy(alpha = 0.7f)
                favorite -> Amber.copy(alpha = 0.4f)
                else -> CardBorder
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                    color = if (favorite) Amber else Muted.copy(alpha = 0.7f),
                    fontSize = 18.sp,
                    modifier = Modifier
                        .clickable { onToggleFavorite() }
                        .padding(end = 2.dp, top = 2.dp, bottom = 2.dp)
                )
                Text(flag, fontSize = 22.sp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = countryName,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (city != null) {
                        Text(city, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier.alpha(if (loc.cached) 0.6f else 1f),
                    shape = RoundedCornerShape(8.dp),
                    color = pingColor.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, pingColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = pingText,
                        color = pingColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                RadioDot(selected = selected)
            }
        }
    }
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) Cyan else Muted.copy(alpha = 0.6f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(Cyan)
            )
        }
    }
}

@Composable
private fun MozillaAccountCard(
    index: Int,
    total: Int,
    account: MozillaAccount,
    thresholdPercent: Double,
    busy: Boolean,
    isFa: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUseNow: () -> Unit,
    onSignInAgain: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit
) {
    val statusPair = when {
        account.active -> (if (isFa) "فعال" else "Active") to Good
        account.needsSignIn -> (if (isFa) "نیاز به ورود مجدد" else "Sign in again") to Amber
        account.status == MozillaAccountStatuses.READY -> (if (isFa) "آماده" else "Ready") to Cyan
        account.status == MozillaAccountStatuses.RESERVED -> (if (isFa) "رزرو" else "Reserved") to Muted
        else -> (if (isFa) "ناموجود" else "Unavailable") to Bad
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (account.active) Card2 else CardBg,
        border = BorderStroke(1.dp, if (account.active) Good.copy(alpha = 0.65f) else CardBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (total > 1) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(
                                onClick = onMoveUp,
                                enabled = !busy && index > 0,
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    Icons.Filled.KeyboardArrowUp,
                                    contentDescription = "Up",
                                    tint = if (index > 0) Cyan else Muted.copy(alpha = 0.3f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = onMoveDown,
                                enabled = !busy && index < total - 1,
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    Icons.Filled.KeyboardArrowDown,
                                    contentDescription = "Down",
                                    tint = if (index < total - 1) Cyan else Muted.copy(alpha = 0.3f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                    Badge("#${index + 1}", Cyan)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account.email.ifBlank { account.name },
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (account.name.isNotBlank() && account.name != account.email) {
                            Text(account.name, color = Muted, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                Badge(statusPair.first, statusPair.second)
            }

            val reasonMsg = mozillaAccountReason(account, isFa)
            if (reasonMsg.isNotEmpty()) {
                Text(reasonMsg, color = Amber, fontSize = 11.sp)
            }

            account.usage?.let { usage ->
                if (usage.unlimited) {
                    Text(
                        text = if (isFa) "∞ حجم نامحدود" else "∞ Unlimited Quota",
                        color = Good,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    val progress = (account.usedPercent / 100.0).toFloat().coerceIn(0f, 1f)
                    val barColor = if (account.usedPercent >= thresholdPercent) Bad else Cyan
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = barColor,
                            trackColor = SubCardBg
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isFa) {
                                    "مصرف: ${formatTrafficSize(usage.usedBytes)} / ${formatTrafficSize(usage.limitBytes)} (${account.usedPercent.toInt()}%)"
                                } else {
                                    "Used: ${formatTrafficSize(usage.usedBytes)} / ${formatTrafficSize(usage.limitBytes)} (${account.usedPercent.toInt()}%)"
                                },
                                color = Muted,
                                fontSize = 11.sp
                            )
                            if (usage.resetAt.isNotEmpty()) {
                                Text(
                                    text = "${if (isFa) "تمدید:" else "Reset:"} ${usage.resetAt.take(10)}",
                                    color = Muted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Switch(
                        checked = account.enabled,
                        onCheckedChange = { if (!busy) onToggleEnabled(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Cyan,
                            uncheckedThumbColor = Muted,
                            uncheckedTrackColor = SubCardBg,
                            uncheckedBorderColor = CardBorder
                        )
                    )
                    if (account.needsSignIn) {
                        Button(
                            onClick = onSignInAgain,
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = Amber.copy(alpha = 0.22f), contentColor = Amber),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(if (isFa) "ورود مجدد" else "Sign in again", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    } else if (!account.active && account.enabled) {
                        Button(
                            onClick = onUseNow,
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan.copy(alpha = 0.2f), contentColor = Cyan),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(if (isFa) "استفاده فوری" else "Use Now", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Cyan, strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = Cyan, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = Bad, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun mozillaErrorText(code: String, isFa: Boolean): String = when (code) {
    MozillaFailureCodes.NO_ACCOUNT, MozillaStateCodes.NO_ACCOUNTS, MozillaStateCodes.NO_USABLE_ACCOUNT ->
        if (isFa) "حساب موزیلای فعالی برای اتصال وجود ندارد؛ یک حساب اضافه کنید یا وضعیت حساب را بررسی کنید."
        else "No usable Mozilla account available; add or re-authenticate an account."
    MozillaFailureCodes.QUOTA ->
        if (isFa) "حجم حساب موزیلا به پایان رسیده است." else "Mozilla account quota exhausted."
    MozillaFailureCodes.SIGN_IN ->
        if (isFa) "نیاز به ورود مجدد به حساب موزیلا است." else "Account sign-in has expired; please sign in again."
    MozillaFailureCodes.INSIDE_VPN ->
        if (isFa) "اینترنت فعلی خود یک تونل VPN است؛ ابتدا VPN دیگر را قطع کنید." else "Underlying connection appears to be another VPN."
    MozillaFailureCodes.UNREACHABLE, MozillaFailureCodes.NO_NETWORK, MozillaStateCodes.WAITING_FOR_NETWORK ->
        if (isFa) "ارتباط با سرورهای موزیلا برقرار نشد؛ اتصال اینترنت را بررسی کنید." else "Mozilla servers unreachable; check your internet connection."
    MozillaFailureCodes.LOCATION_REFUSED ->
        if (isFa) "لوکیشن انتخاب‌شده در دسترس نیست؛ کشور دیگری را امتحان کنید." else "Selected location refused connection; try another country."
    "VPN_PERMISSION" ->
        if (isFa) "مجوز ساخت تونل VPN اندروید داده نشد." else "Android VPN permission denied."
    else -> code
}

private fun mozillaSignInErrorText(code: String, fallback: String, isFa: Boolean): String {
    val low = fallback.lowercase()
    return when {
        code == MozillaSignInErrors.NO_ACCOUNT || "unknown account" in low ->
            if (isFa) "حسابی با این ایمیل در فایرفاکس ثبت نشده است." else "No Firefox account found for this email."
        code == MozillaSignInErrors.WRONG_PASSWORD || "incorrect password" in low ->
            if (isFa) "رمز عبور اشتباه است." else "Incorrect password."
        code == MozillaSignInErrors.NO_PASSWORD ->
            if (isFa) "این حساب هنوز رمز عبور مستقیم ندارد؛ ابتدا رمز تنظیم کنید یا از مرورگر وارد شوید." else "This account has no password set; set one or use browser sign-in."
        code == MozillaSignInErrors.WRONG_CODE ->
            if (isFa) "کد تأیید ایمیل اشتباه است." else "Wrong verification code."
        code == MozillaSignInErrors.WRONG_TOTP ->
            if (isFa) "کد احراز هویت دو مرحله‌ای (TOTP) اشتباه است." else "Wrong 2FA TOTP code."
        code == MozillaSignInErrors.UNBLOCK_CODE_REJECTED ->
            if (isFa) "کد رفع انسداد (Unblock) نامعتبر است." else "Unblock code rejected."
        code == MozillaSignInErrors.TOO_MANY_ATTEMPTS || code == MozillaSignInErrors.TOO_MANY_CODES ->
            if (isFa) "تعداد تلاش‌های ناموفق بیش از حد مجاز بوده؛ چند دقیقه صبر کنید." else "Too many attempts; please wait a bit."
        code == MozillaSignInErrors.BLOCKED || code == MozillaSignInErrors.TOKEN_BLOCKED ->
            if (isFa) "بررسی امنیتی فایرفاکس (Fastly) این درخواست مستقیم را رد کرد؛ روی «ورود با مرورگر» بزنید یا در تنظیمات «حالت مبدل (Anti-DPI)» و DoH را بررسی کنید." else "Firefox security check blocked direct sign-in; tap Browser Sign-In or check Anti-DPI/DoH in Settings."
        code == MozillaSignInErrors.TIMED_OUT ->
            if (isFa) "زمان انتظار به پایان رسید." else "Sign-in timed out."
        "token missing" in low || "loopback" in low || "unsatisfied" in low ->
            if (isFa) "هسته موزیلا هنوز آماده نیست؛ چند لحظه صبر کنید و دوباره تلاش کنید." else "Mozilla core not ready yet; please wait a moment and retry."
        "not_entitled" in low || "subscription" in low || "entitlement" in low ->
            if (isFa) "این حساب فایرفاکس اشتراک فعال Mozilla VPN ندارد." else "This Firefox account has no active Mozilla VPN entitlement."
        "already" in low && "exist" in low ->
            if (isFa) "این حساب قبلاً در لیست ذخیره شده است." else "This account is already saved."
        "context deadline exceeded" in low || "eof" in low || "tls" in low || "connection reset" in low || code == MozillaSignInErrors.NETWORK ->
            if (isFa) "ارتباط با accounts.firefox.com در این شبکه با خطا یا وقفه مواجه شد؛ «ورود با مرورگر» را امتحان کنید یا وضعیت Anti-DPI / DoH را بررسی کنید." else "Connection error reaching accounts.firefox.com; try Browser Sign-In or check Anti-DPI/DoH."
        else -> fallback.ifBlank { if (isFa) "ورود ناموفق بود" else "Sign-in failed" }
    }
}

private fun mozillaAccountReason(acc: MozillaAccount, isFa: Boolean): String = when (acc.reasonCode) {
    "quota_threshold" -> if (isFa) "به آستانه مصرف نزدیک شده؛ به حساب بعدی جابجا می‌شود" else "Near quota threshold; rotating to next account"
    "quota_exhausted" -> if (isFa) "حجم ماهانه تمام شده است" else "Monthly quota exhausted"
    "signin_required" -> if (isFa) "نشست حساب منقضی شده؛ «ورود مجدد» را بزنید" else "Session expired; tap Sign in again"
    "not_entitled" -> if (isFa) "اشتراک Firefox VPN روی این حساب فعال نیست" else "No active Firefox VPN entitlement"
    "disabled" -> if (isFa) "توسط شما غیرفعال شده است" else "Disabled"
    else -> acc.reason
}
