package com.mlmvpn.scanner

import android.content.Intent
import android.net.Uri
import android.net.VpnService
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.GeoLabel
import com.mlmvpn.scanner.quick.QuickTileHelper
import com.mlmvpn.scanner.quick.WindscribeTileService
import com.mlmvpn.scanner.utils.JalaliDate
import com.mlmvpn.scanner.utils.LocaleHelper
import com.mlmvpn.scanner.windscribe.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

enum class WindscribeSubPage {
    NONE,
    ACCOUNTS,
    ROBERT_PROTOCOL,
    TILE,
    HISTORY,
    DATA_USAGE,
    LINKED_SETTINGS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WindscribeScreen(
    onRequestVpnPermission: (Intent, () -> Unit) -> Unit,
    onSubPageChanged: (Boolean) -> Unit = {},
    onBackToLauncher: (() -> Unit)? = null,
    onOpenDns: () -> Unit = {},
    onToggleDns: () -> Unit = {},
    onOpenAdvisor: () -> Unit = {},
    onOpenGlobalSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    val locale = if (isFa) Locale("fa") else Locale("en")
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val vpnPhase by WindscribeManager.vpnPhase.collectAsState()
    val serviceRunning by WindscribeManager.serviceRunning.collectAsState()
    val locations by WindscribeManager.locations.collectAsState()
    val selectedId by WindscribeManager.selectedLocationId.collectAsState()
    val accounts by WindscribeManager.accounts.collectAsState()
    val pingingLocations by WindscribeManager.pingingLocations.collectAsState()
    val pingProgress by WindscribeManager.pingProgress.collectAsState()
    val livePingMs by WindscribeManager.livePingMs.collectAsState()
    val connectNotice by WindscribeManager.connectNotice.collectAsState()
    val managerError by WindscribeManager.error.collectAsState()
    val sessionStartMs by WindscribeManager.sessionStartMs.collectAsState()
    val ovpnConn by OpenVpnRuntime.connection.collectAsState()

    val windscribeTransport by VpnPrefs.windscribeTransport.collectAsState()
    val windscribeUseSmartTile by VpnPrefs.windscribeUseSmartTile.collectAsState()
    val windscribeAutoSwitch by VpnPrefs.windscribeAutoSwitchAccounts.collectAsState()
    val windscribeFavorites by VpnPrefs.windscribeFavoriteLocations.collectAsState()
    val robertAds by VpnPrefs.windscribeRobertBlockAds.collectAsState()
    val robertMalware by VpnPrefs.windscribeRobertBlockMalware.collectAsState()
    val robertSocial by VpnPrefs.windscribeRobertBlockSocial.collectAsState()
    val circumventCensorship by VpnPrefs.windscribeCircumventCensorship.collectAsState()
    val macSpoofing by VpnPrefs.windscribeMacSpoofing.collectAsState()
    val currentTheme by AppThemeManager.currentTheme.collectAsState()

    val dnsCfg by DnsStore.config.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()
    val dnsOnlyServers by DnsVpnService.active.collectAsState()
    val smartPair by DnsStore.smart.collectAsState()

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

    var subPage by rememberSaveable { mutableStateOf(WindscribeSubPage.NONE) }
    var returnToDrawerOnBack by rememberSaveable { mutableStateOf(false) }
    var showLocationsSheet by rememberSaveable { mutableStateOf(false) }
    var showBrowserSignIn by remember { mutableStateOf(false) }
    var noticeMsg by remember { mutableStateOf<String?>(null) }

    fun openFromDrawer(target: WindscribeSubPage) {
        returnToDrawerOnBack = true
        subPage = target
        scope.launch { drawerState.close() }
    }

    fun closeSubPage() {
        val reopen = returnToDrawerOnBack
        returnToDrawerOnBack = false
        subPage = WindscribeSubPage.NONE
        if (reopen) scope.launch { drawerState.open() }
    }

    LaunchedEffect(subPage) { onSubPageChanged(subPage != WindscribeSubPage.NONE) }
    DisposableEffect(Unit) { onDispose { onSubPageChanged(false) } }

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vpnPhase) {
        if (vpnPhase != WindscribeVpnPhase.CONNECTED) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    LaunchedEffect(noticeMsg) {
        if (noticeMsg != null) {
            delay(4_500L)
            noticeMsg = null
        }
    }

    BackHandler(enabled = subPage != WindscribeSubPage.NONE && !showBrowserSignIn) { closeSubPage() }
    BackHandler(enabled = drawerState.isOpen && subPage == WindscribeSubPage.NONE && !showBrowserSignIn) { scope.launch { drawerState.close() } }
    BackHandler(enabled = onBackToLauncher != null && !drawerState.isOpen && subPage == WindscribeSubPage.NONE && !showLocationsSheet && !showBrowserSignIn) {
        onBackToLauncher?.invoke()
    }

    val sortedLocations = remember(locations, windscribeFavorites) {
        WindscribePingCache.sortLocations(locations, windscribeFavorites)
    }

    val selectedLoc = remember(locations, selectedId) {
        locations.firstOrNull { it.id == selectedId } ?: locations.firstOrNull()
    }
    val geo = remember(selectedLoc, isFa) {
        selectedLoc?.countryCode?.takeIf { it.length == 2 }?.let { GeoLabel.countryFromCode(it, locale) }
    }
    val active = serviceRunning || vpnPhase == WindscribeVpnPhase.CONNECTED || vpnPhase == WindscribeVpnPhase.CONNECTING
    val durSec = if (sessionStartMs > 0L) ((nowMs - sessionStartMs) / 1000L).coerceAtLeast(0L) else 0L
    val durStr = "%02d:%02d:%02d".format(durSec / 3600, (durSec % 3600) / 60, durSec % 60)
    val livePingNum = livePingMs ?: selectedLoc?.pingMs?.takeIf { it > 0 }?.toLong()

    fun handleSmartConnect() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (active) {
            WindscribeManager.disconnectVpn(context)
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) onRequestVpnPermission(prep) { WindscribeManager.smartConnectVpn(context) }
        else WindscribeManager.smartConnectVpn(context)
    }

    fun handleManualConnect() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (active) {
            WindscribeManager.disconnectVpn(context)
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) onRequestVpnPermission(prep) { WindscribeManager.manualConnectVpn(context) }
        else WindscribeManager.manualConnectVpn(context)
    }

    val activeAcc = accounts.firstOrNull { it.active } ?: accounts.firstOrNull()

    if (showBrowserSignIn) {
        WindscribeBrowserSignInOverlay(
            isFa = isFa,
            onDismiss = { showBrowserSignIn = false },
            onAccountCaptured = { user, email, isPro, quotaGb ->
                WindscribeManager.addBrowserCapturedAccount(context, user, email, isPro, quotaGb)
                showBrowserSignIn = false
            }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !showBrowserSignIn && subPage == WindscribeSubPage.NONE,
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.widthIn(min = 285.dp, max = 325.dp),
                    drawerContainerColor = Bg,
                    drawerContentColor = TextPrimary
                ) {
                    WindscribeDrawerContent(
                        isFa = isFa,
                        vpnPhase = vpnPhase,
                        activeAccount = activeAcc,
                        accountsCount = accounts.size,
                        autoSwitch = windscribeAutoSwitch,
                        transport = windscribeTransport,
                        robertCount = listOf(robertAds, robertMalware, robertSocial).count { it },
                        useSmartTile = windscribeUseSmartTile,
                        onOpenAccounts = { openFromDrawer(WindscribeSubPage.ACCOUNTS) },
                        onToggleAutoSwitch = { VpnPrefs.setWindscribeAutoSwitchAccounts(context, it) },
                        onOpenRobertProtocol = { openFromDrawer(WindscribeSubPage.ROBERT_PROTOCOL) },
                        onOpenTile = { openFromDrawer(WindscribeSubPage.TILE) },
                        onOpenHistory = { openFromDrawer(WindscribeSubPage.HISTORY) },
                        onOpenDataUsage = { openFromDrawer(WindscribeSubPage.DATA_USAGE) },
                        onOpenAdvisor = {
                            scope.launch { drawerState.close() }
                            onOpenAdvisor()
                        },
                        onOpenLinkedSettings = { openFromDrawer(WindscribeSubPage.LINKED_SETTINGS) },
                        onCloseDrawer = { scope.launch { drawerState.close() } }
                    )
                }
            }
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg.copy(alpha = 0.78f),
                        border = BorderStroke(
                            1.dp,
                            Brush.horizontalGradient(
                                listOf(Color(0xFF0EA5E9).copy(0.55f), Cyan.copy(0.45f), Color(0xFF38BDF8).copy(0.55f))
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    onClick = { scope.launch { drawerState.open() } },
                                    shape = RoundedCornerShape(10.dp),
                                    color = SubCardBg.copy(alpha = 0.7f),
                                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.35f)),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Menu, contentDescription = "Menu", tint = Cyan, modifier = Modifier.size(19.dp))
                                    }
                                }
                                val badge = when (vpnPhase) {
                                    WindscribeVpnPhase.CONNECTED -> (if (isFa) "متصل" else "Connected") to Good
                                    WindscribeVpnPhase.CONNECTING -> (if (isFa) "در حال اتصال" else "Connecting") to Amber
                                    WindscribeVpnPhase.DISCONNECTING -> (if (isFa) "در حال قطع" else "Disconnecting") to Amber
                                    WindscribeVpnPhase.ERROR -> (if (isFa) "خطا" else "Error") to Bad
                                    else -> (if (isFa) "قطع" else "Disconnected") to Bad
                                }
                                Surface(shape = RoundedCornerShape(50), color = badge.second.copy(0.14f), border = BorderStroke(1.dp, badge.second.copy(0.45f))) {
                                    Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Box(Modifier.size(6.dp).background(badge.second, CircleShape))
                                        Text(badge.first, color = badge.second, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Surface(shape = RoundedCornerShape(50), color = SubCardBg.copy(0.72f), border = BorderStroke(1.dp, Color.White.copy(0.12f))) {
                                    Row(modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        AppThemeColor.entries.forEach { themeColor ->
                                            val palette = AppThemeManager.getPalette(themeColor)
                                            val isSelected = currentTheme == themeColor
                                            Box(
                                                modifier = Modifier
                                                    .size(14.dp)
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

                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    modifier = Modifier.size(28.dp).clip(CircleShape)
                                        .background(Color(0xFF0EA5E9).copy(alpha = 0.18f))
                                        .border(1.dp, Color(0xFF0EA5E9).copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) { WindscribeBrandIcon(modifier = Modifier.size(18.dp)) }
                                Text("Windscribe", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
                                if (onBackToLauncher != null) {
                                    Surface(
                                        onClick = { onBackToLauncher() },
                                        shape = RoundedCornerShape(10.dp),
                                        color = SubCardBg.copy(0.7f),
                                        border = BorderStroke(1.dp, Color.White.copy(0.16f)),
                                        modifier = Modifier.size(34.dp)
                                    ) { Box(contentAlignment = Alignment.Center) { Text("←", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold) } }
                                }
                            }
                        }
                    }

                    val banner = connectNotice ?: noticeMsg
                    if (banner != null) {
                        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = Cyan.copy(0.15f), border = BorderStroke(1.dp, Cyan.copy(0.55f))) {
                            Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(banner, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text("✕", color = Muted, fontSize = 14.sp, modifier = Modifier.clickable { noticeMsg = null; WindscribeManager.clearNotice() }.padding(start = 8.dp))
                            }
                        }
                    }

                    if (!managerError.isNullOrBlank()) {
                        Surface(shape = RoundedCornerShape(14.dp), color = Bad.copy(0.14f), border = BorderStroke(1.dp, Bad.copy(0.5f)), modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(managerError!!, color = Bad, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(end = 6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(onClick = { subPage = WindscribeSubPage.ACCOUNTS }, shape = RoundedCornerShape(8.dp), color = Cyan.copy(0.2f), border = BorderStroke(1.dp, Cyan.copy(0.5f))) {
                                        Text(if (isFa) "حساب‌ها / .ovpn" else "Accounts", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                    }
                                    Text("✕", color = Muted, fontSize = 14.sp, modifier = Modifier.clickable { WindscribeManager.clearError() }.padding(4.dp))
                                }
                            }
                        }
                    }
                }

                // HERO ORB
                Column(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    WindscribeHeroOrb(
                        phase = vpnPhase,
                        durationStr = durStr,
                        lastPing = livePingNum?.toString() ?: "--",
                        isFa = isFa,
                        onClick = { handleSmartConnect() }
                    )

                    Spacer(Modifier.height(14.dp))

                    if (vpnPhase == WindscribeVpnPhase.CONNECTED) {
                        Surface(shape = RoundedCornerShape(16.dp), color = CardBg.copy(0.84f), border = BorderStroke(1.dp, Good.copy(0.42f))) {
                            Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("IP: ${ovpnConn.exitIp?.ifBlank { "Tunnel Active" } ?: "Tunnel Active"}", color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text("|", color = CardBorder, fontSize = 11.sp)
                                Text("↓ ${formatTrafficSize(ovpnConn.received)}", color = Good, fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text("|", color = CardBorder, fontSize = 11.sp)
                                Text("↑ ${formatTrafficSize(ovpnConn.sent)}", color = Amber, fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        val rActive = listOf(robertAds, robertMalware, robertSocial).count { it }
                        Surface(
                            onClick = { subPage = WindscribeSubPage.ROBERT_PROTOCOL },
                            shape = RoundedCornerShape(50),
                            color = CardBg.copy(0.76f),
                            border = BorderStroke(1.dp, Brush.horizontalGradient(listOf(Color(0xFF0EA5E9).copy(0.45f), Cyan.copy(0.45f))))
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("🛡️", fontSize = 12.sp)
                                Text("${windscribeTransport.uppercase()} • R.O.B.E.R.T ($rActive/3)", color = Color(0xFF38BDF8), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Text("›", color = Color(0xFF0EA5E9), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // TWIN ACTION CARDS + LOCATION PICKER + DNS
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val targetShort = geo?.name ?: selectedLoc?.city ?: (if (isFa) "سرور انتخابی" else "Location")
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val smartBusy = vpnPhase == WindscribeVpnPhase.CONNECTING
                        val smartBrush = when {
                            smartBusy -> Brush.linearGradient(listOf(Bad.copy(0.92f), Color(0xFFBE123C)))
                            active -> Brush.linearGradient(listOf(Card2, CardBg))
                            else -> Brush.linearGradient(listOf(Color(0xFF0284C7), Color(0xFF06B6D4)))
                        }
                        Surface(
                            onClick = { if (vpnPhase != WindscribeVpnPhase.DISCONNECTING) handleSmartConnect() },
                            modifier = Modifier.weight(1f).height(74.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, if (smartBusy) Bad else if (active) CardBorder else Color.White.copy(0.25f))
                        ) {
                            Row(modifier = Modifier.fillMaxSize().background(smartBrush, RoundedCornerShape(20.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(modifier = Modifier.size(38.dp).clip(CircleShape).background(Color.Black.copy(0.22f)), contentAlignment = Alignment.Center) {
                                    Text(if (smartBusy) "⏹" else if (active) "🔌" else "⚡", fontSize = 18.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(if (smartBusy) (if (isFa) "لغو اتصال" else "Cancel") else if (active) (if (isFa) "قطع اتصال" else "Disconnect") else (if (isFa) "اتصال هوشمند" else "Smart Connect"), color = if (active && !smartBusy) TextPrimary else Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
                                    Text(if (active) (if (isFa) "بستن تونل ویندسکرایب" else "Close tunnel") else (if (isFa) "بهترین لوکیشن + R.O.B.E.R.T" else "Best node + R.O.B.E.R.T"), color = if (active && !smartBusy) Muted else Color.White.copy(0.85f), fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }

                        val manualBrush = if (active) Brush.linearGradient(listOf(Bad.copy(0.92f), Color(0xFFBE123C)))
                        else Brush.linearGradient(listOf(Card2.copy(0.95f), CardBg.copy(0.92f)))
                        Surface(
                            onClick = { if (vpnPhase != WindscribeVpnPhase.DISCONNECTING) handleManualConnect() },
                            modifier = Modifier.weight(1f).height(74.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, if (active) Bad else Color(0xFF0EA5E9).copy(0.42f))
                        ) {
                            Row(modifier = Modifier.fillMaxSize().background(manualBrush, RoundedCornerShape(20.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(modifier = Modifier.size(38.dp).clip(CircleShape).background(if (active) Color.Black.copy(0.22f) else Color(0xFF0EA5E9).copy(0.16f)), contentAlignment = Alignment.Center) {
                                    Text(if (active) "✕" else (geo?.flag ?: "🌐"), fontSize = 18.sp, color = if (active) Color.White else TextPrimary)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(if (active) (if (isFa) "قطع کامل" else "Disconnect") else (if (isFa) "اتصال دستی" else "Manual Connect"), color = if (active) Color.White else TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
                                    Text(if (active) (if (isFa) "خروج از $targetShort" else "Leave $targetShort") else (if (isFa) "مستقیم به $targetShort" else "Direct to $targetShort"), color = if (active) Color.White.copy(0.85f) else Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = CardBg.copy(0.90f), border = BorderStroke(1.dp, if (vpnPhase == WindscribeVpnPhase.CONNECTED) Good.copy(0.58f) else CardBorder)) {
                        Row(modifier = Modifier.fillMaxWidth().clickable { showLocationsSheet = true }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                Box(modifier = Modifier.size(38.dp).clip(CircleShape).background(SubCardBg).border(1.dp, CardBorder, CircleShape), contentAlignment = Alignment.Center) {
                                    Text(geo?.flag ?: "🌐", fontSize = 20.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(if (isFa) "لوکیشن ویندسکرایب (${locations.size})" else "Windscribe Location (${locations.size})", color = Muted, fontSize = 10.sp)
                                    Text(selectedLoc?.displayTitle ?: "Select Location", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (livePingNum != null) Badge("${livePingNum}ms", if (livePingNum < 150) Good else if (livePingNum < 320) Amber else Bad)
                                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF0EA5E9).copy(0.14f), border = BorderStroke(1.dp, Color(0xFF0EA5E9).copy(0.45f))) {
                                    Text(if (isFa) "سرورها ❯" else "Locations ❯", color = Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                                }
                            }
                        }
                    }

                    val dnsOn = dnsRunning || dnsCfg.mode != DnsMode.OFF
                    val currentDnsPair = when {
                        dnsRunning && dnsOnlyServers.isNotEmpty() -> DnsPair(dnsOnlyServers[0], dnsOnlyServers.getOrNull(1))
                        dnsCfg.mode == DnsMode.SMART -> smartPair ?: DnsPair("1.1.1.1", "8.8.8.8")
                        dnsCfg.mode == DnsMode.MANUAL -> DnsPair(dnsCfg.primary.ifBlank { "1.1.1.1" }, dnsCfg.secondary.ifBlank { null })
                        else -> DnsPair("1.1.1.1", "8.8.8.8")
                    }
                    Surface(modifier = Modifier.fillMaxWidth().clickable { onOpenDns() }, shape = RoundedCornerShape(16.dp), color = CardBg.copy(0.86f), border = BorderStroke(1.dp, if (dnsOn) Good.copy(0.55f) else CardBorder)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                Text("🛡️", fontSize = 17.sp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(if (isFa) "DNS هوشمند (سراسری)" else "Global Smart DNS", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text(currentDnsPair.list.joinToString(" • "), color = if (dnsOn) Good else Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                            Switch(checked = dnsOn, onCheckedChange = { onToggleDns() }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder))
                        }
                    }
                }
            }
        }

        var lastShownSubPage by remember { mutableStateOf(WindscribeSubPage.ACCOUNTS) }
        LaunchedEffect(subPage) { if (subPage != WindscribeSubPage.NONE) lastShownSubPage = subPage }
        AnimatedVisibility(
            visible = subPage != WindscribeSubPage.NONE,
            enter = fadeIn(tween(210)) + scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)) + slideInVertically { it / 20 },
            exit = fadeOut(tween(170)) + scaleOut(targetScale = 0.96f) + slideOutVertically { it / 20 }
        ) {
            val activeTarget = if (subPage != WindscribeSubPage.NONE) subPage else lastShownSubPage
            when (activeTarget) {
                WindscribeSubPage.ACCOUNTS -> WindscribeAccountsSubPage(
                    accounts = accounts,
                    autoSwitch = windscribeAutoSwitch,
                    isFa = isFa,
                    onToggleAutoSwitch = { VpnPrefs.setWindscribeAutoSwitchAccounts(context, it) },
                    onOpenBrowserSignIn = { showBrowserSignIn = true },
                    onBack = { closeSubPage() }
                )
                WindscribeSubPage.ROBERT_PROTOCOL -> WindscribeRobertProtocolSubPage(
                    transport = windscribeTransport,
                    robertAds = robertAds,
                    robertMalware = robertMalware,
                    robertSocial = robertSocial,
                    circumvent = circumventCensorship,
                    macSpoof = macSpoofing,
                    isFa = isFa,
                    onSelectTransport = { VpnPrefs.setWindscribeTransport(context, it) },
                    onToggleAds = { VpnPrefs.setWindscribeRobertBlockAds(context, it) },
                    onToggleMalware = { VpnPrefs.setWindscribeRobertBlockMalware(context, it) },
                    onToggleSocial = { VpnPrefs.setWindscribeRobertBlockSocial(context, it) },
                    onToggleCircumvent = { VpnPrefs.setWindscribeCircumventCensorship(context, it) },
                    onToggleMacSpoof = { VpnPrefs.setWindscribeMacSpoofing(context, it) },
                    onSyncRobertDns = { WindscribeManager.applyRobertDnsPreset(context) },
                    onBack = { closeSubPage() }
                )
                WindscribeSubPage.TILE -> WindscribeTileSubPage(isFa, windscribeUseSmartTile, { VpnPrefs.setWindscribeUseSmartTile(context, it); WindscribeTileService.refresh(context) }, { closeSubPage() })
                WindscribeSubPage.HISTORY -> WindscribeHistorySubPage(isFa) { closeSubPage() }
                WindscribeSubPage.DATA_USAGE -> WindscribeDataUsageSubPage(isFa) { closeSubPage() }
                WindscribeSubPage.LINKED_SETTINGS -> WindscribeLinkedSettingsSubPage(isFa, activeMtu ?: if (mtuMode == "manual") wifiMtu else 1360, stealthAntiDpi, dohEnabled, blockIpv6, webrtcProtect, bypassLan, bypassIr, perAppEnabled, perAppCount.size, killSwitch, onOpenGlobalSettings) { closeSubPage() }
                WindscribeSubPage.NONE -> Unit
            }
        }
    }

    if (showLocationsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showLocationsSheet = false }, sheetState = sheetState, containerColor = CardBg, dragHandle = { BottomSheetDefaults.DragHandle(color = Muted.copy(0.5f)) }) {
            WindscribeLocationsSheetContent(
                locations = sortedLocations,
                selectedId = selectedId,
                favorites = windscribeFavorites,
                pinging = pingingLocations,
                pingProgress = pingProgress,
                isFa = isFa,
                locale = locale,
                onPingAll = { WindscribeManager.pingAllLocations(context) },
                onCancelPing = { WindscribeManager.cancelPingScan() },
                onToggleFav = { VpnPrefs.toggleWindscribeFavoriteLocation(context, it) },
                onDeleteCustom = { WindscribeManager.removeCustomLocation(context, it) },
                onSelect = { id -> WindscribeManager.selectLocation(context, id); showLocationsSheet = false }
            )
        }
    }
}

@Composable
internal fun WindscribeBackground(modifier: Modifier = Modifier) {
    val ocean = Color(0xFF0EA5E9)
    val ice = Color(0xFF38BDF8)
    val inf = rememberInfiniteTransition(label = "ws_bg")
    val pulse by inf.animateFloat(0.88f, 1.12f, infiniteRepeatable(tween(3400), RepeatMode.Reverse), label = "ws_pulse")
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width; val h = size.height; val focal = Offset(w * 0.5f, h * 0.37f)
        drawCircle(Brush.radialGradient(listOf(ocean.copy(0.24f), Color.Transparent), Offset(w * 0.2f, h * 0.18f), w * 0.9f))
        drawCircle(Brush.radialGradient(listOf(ice.copy(0.16f), Color.Transparent), Offset(w * 0.85f, h * 0.28f), w * 0.78f))
        drawCircle(Brush.radialGradient(listOf(ocean.copy(0.20f), Color.Transparent), focal, w * 0.65f * pulse))
    }
}

@Composable
private fun WindscribeHeroOrb(phase: WindscribeVpnPhase, durationStr: String, lastPing: String, isFa: Boolean, onClick: () -> Unit) {
    val palette = LocalAppPalette.current
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "ws_s")
    val connected = phase == WindscribeVpnPhase.CONNECTED
    val connecting = phase == WindscribeVpnPhase.CONNECTING
    val isErr = phase == WindscribeVpnPhase.ERROR
    val ocean = Color(0xFF0EA5E9)
    val ice = Color(0xFF38BDF8)
    val inf = rememberInfiniteTransition(label = "ws_orb")
    val spin by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "ws_spin")

    Box(
        modifier = Modifier.size(226.dp).scale(scale).pointerInput(Unit) {
            detectTapGestures(onPress = { pressed = true; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); tryAwaitRelease(); pressed = false }, onTap = { onClick() })
        },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f - 16.dp.toPx()
            val ringCol = when { connected -> palette.connectedGreen; isErr -> palette.disconnectedRed; connecting -> Amber; else -> ocean }
            drawCircle(Brush.radialGradient(listOf(ringCol.copy(0.28f), Color.Transparent), c, r + 16.dp.toPx()))
            rotate(if (connecting || connected) spin else 0f, c) {
                drawArc(Brush.sweepGradient(listOf(ringCol, ice, ringCol.copy(0.2f), ringCol)), 0f, 290f, false, Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(r * 2f, r * 2f), style = Stroke(4.5.dp.toPx(), cap = StrokeCap.Round))
            }
            drawCircle(Brush.radialGradient(listOf(palette.cardSurface, palette.screenBg), c, r - 6.dp.toPx()), r - 6.dp.toPx(), c)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WindscribeBrandIcon(modifier = Modifier.size(46.dp))
            Text(
                text = when { connected -> if (isFa) "تونل ویندسکرایب فعال است" else "WINDSCRIBE CONNECTED"; connecting -> if (isFa) "در حال اتصال..." else "CONNECTING..."; isErr -> if (isFa) "نیاز به اکانت / .ovpn" else "SIGN IN / .OVPN"; else -> if (isFa) "اتصال ویندسکرایب" else "CONNECT WINDSCRIBE" },
                color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp
            )
            Text(if (connected) "$durationStr • ${lastPing}ms" else if (lastPing != "--") "${lastPing}ms" else "WireGuard / Stealth / ROBERT", color = if (connected) Good else Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun WindscribeDrawerContent(
    isFa: Boolean,
    vpnPhase: WindscribeVpnPhase,
    activeAccount: WindscribeAccount?,
    accountsCount: Int,
    autoSwitch: Boolean,
    transport: String,
    robertCount: Int,
    useSmartTile: Boolean,
    onOpenAccounts: () -> Unit,
    onToggleAutoSwitch: (Boolean) -> Unit,
    onOpenRobertProtocol: () -> Unit,
    onOpenTile: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDataUsage: () -> Unit,
    onOpenAdvisor: () -> Unit,
    onOpenLinkedSettings: () -> Unit,
    onCloseDrawer: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WindscribeBrandIcon(modifier = Modifier.size(34.dp))
                Column {
                    Text("Windscribe", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    Text(if (vpnPhase == WindscribeVpnPhase.CONNECTED) (if (isFa) "متصل · ایزوله" else "Connected") else (if (isFa) "فضای اختصاصی ویندسکرایب" else "Windscribe Workspace"), color = Muted, fontSize = 11.sp)
                }
            }
            IconButton(onClick = onCloseDrawer) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = Muted) }
        }
        Divider(color = CardBorder)

        WindscribeDrawerItem("👤", if (isFa) "حساب‌ها" else "Accounts", activeAccount?.displayName ?: "$accountsCount accounts", Color(0xFF0EA5E9), onOpenAccounts)
        WindscribeDrawerItem("🛡️", if (isFa) "فیلتر R.O.B.E.R.T و پروتکل" else "R.O.B.E.R.T. & Protocol", "${transport.uppercase()} • $robertCount/3 Filters", Color(0xFF38BDF8), onOpenRobertProtocol)
        WindscribeDrawerItem("🎛️", if (isFa) "کاشی کنترل سنتر" else "Control Center Tile", if (useSmartTile) "Windscribe AS · Smart" else "Windscribe AS · Manual", Cyan, onOpenTile)
        WindscribeDrawerItem("📜", if (isFa) "تاریخچه اتصال ویندسکرایب" else "Windscribe History", if (isFa) "گزارش نشست‌ها" else "Session log", Teal, onOpenHistory)
        WindscribeDrawerItem("📊", if (isFa) "مصرف داده ویندسکرایب" else "Windscribe Data Usage", if (isFa) "آمار دانلود و آپلود" else "RX / TX traffic", Good, onOpenDataUsage)
        WindscribeDrawerItem("⚙️", if (isFa) "تنظیمات یکپارچه اعمال‌شده" else "Linked Global Settings", "Anti-DPI / DNS / MTU", Muted, onOpenLinkedSettings)
    }
}

@Composable
private fun WindscribeDrawerItem(icon: String, title: String, subtitle: String, tint: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Text(icon, fontSize = 17.sp) }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("›", color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WindscribeLocationsSheetContent(
    locations: List<WindscribeLocation>,
    selectedId: String,
    favorites: Set<String>,
    pinging: Boolean,
    pingProgress: Pair<Int, Int>?,
    isFa: Boolean,
    locale: Locale,
    onPingAll: () -> Unit,
    onCancelPing: () -> Unit,
    onToggleFav: (String) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onSelect: (String) -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf(0) }
    val onlineCount = locations.count { it.answered }
    val failedCount = locations.count { it.failed }
    val untestedCount = (locations.size - onlineCount - failedCount).coerceAtLeast(0)

    val filtered = remember(locations, favorites, query, filterMode) {
        locations.filter { l ->
            val qOk = query.isBlank() || l.city.contains(query, true) || l.countryName.contains(query, true) || l.countryCode.contains(query, true)
            val fOk = when (filterMode) { 1 -> l.id in favorites; 2 -> l.answered; 3 -> l.pingMs in 1..250; else -> true }
            qOk && fOk
        }
    }

    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.86f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (isFa) "سرورهای Windscribe (${locations.size})" else "Windscribe Locations (${locations.size})", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            if (pinging) {
                OutlinedButton(onClick = onCancelPing, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, Bad)) {
                    Text(if (isFa) "توقف (${pingProgress?.first ?: 0}/${pingProgress?.second ?: 0})" else "Stop", color = Bad, fontSize = 11.sp)
                }
            } else {
                Button(onClick = onPingAll, shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9))) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                    Spacer(Modifier.width(5.dp))
                    Text(if (isFa) "تست پینگ" else "Ping All", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (locations.isNotEmpty()) {
            val total = locations.size.toFloat()
            Row(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(SubCardBg)) {
                if (onlineCount > 0) Box(Modifier.weight(onlineCount / total).fillMaxHeight().background(Good))
                if (failedCount > 0) Box(Modifier.weight(failedCount / total).fillMaxHeight().background(Bad))
                if (untestedCount > 0) Box(Modifier.weight(untestedCount / total).fillMaxHeight().background(Muted.copy(0.35f)))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${if (isFa) "فعال" else "Online"}: $onlineCount", color = Good, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("${if (isFa) "قطع" else "Offline"}: $failedCount", color = Bad, fontSize = 11.sp)
                Text("${if (isFa) "تست‌نشده" else "Untested"}: $untestedCount", color = Muted, fontSize = 11.sp)
            }
        }

        val cacheMins by VpnPrefs.windscribePingCacheMinutes.collectAsState()
        Surface(shape = RoundedCornerShape(12.dp), color = SubCardBg, border = BorderStroke(1.dp, CardBorder)) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (isFa) "کش پینگ: $cacheMins دقیقه" else "Ping Cache: ${cacheMins}m", color = TextSecondary, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 15, 30, 60).forEach { m -> FilterChip(selected = cacheMins == m, onClick = { VpnPrefs.setWindscribePingCacheMinutes(context, m) }, label = { Text("${m}m", fontSize = 10.sp) }) }
                }
            }
        }

        OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(if (isFa) "جستجوی شهر یا کشور..." else "Search city or country...", fontSize = 12.sp) }, leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Muted) }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val labels = if (isFa) listOf("همه", "منتخب ★", "آنلاین", "سریع") else listOf("All", "Fav ★", "Online", "Fast")
            labels.forEachIndexed { idx, lbl -> FilterChip(selected = filterMode == idx, onClick = { filterMode = idx }, label = { Text(lbl, fontSize = 11.sp) }) }
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.id }) { loc ->
                val isSel = loc.id == selectedId
                val isFav = loc.id in favorites
                val geo = GeoLabel.countryFromCode(loc.countryCode, locale)
                Surface(
                    onClick = { onSelect(loc.id) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSel) Color(0xFF0EA5E9).copy(0.14f) else SubCardBg,
                    border = BorderStroke(1.dp, if (isSel) Color(0xFF0EA5E9) else CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Text(geo?.flag ?: "🌐", fontSize = 22.sp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(loc.displayTitle, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${loc.protocolHint} • ${loc.host}", color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (loc.answered) Badge("${loc.pingMs}ms", if (loc.pingMs < 150) Good else if (loc.pingMs < 320) Amber else Bad)
                            else if (loc.failed) Badge(if (isFa) "خطا" else "Fail", Bad)
                            Text(if (isFav) "★" else "☆", color = if (isFav) Amber else Muted, fontSize = 18.sp, modifier = Modifier.clickable { onToggleFav(loc.id) }.padding(4.dp))
                            if (loc.isCustom) {
                                IconButton(onClick = { onDeleteCustom(loc.id) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = Bad, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WindscribeSubPageHeader(title: String, onBack: () -> Unit) {
    Surface(color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(onClick = onBack, shape = RoundedCornerShape(10.dp), color = SubCardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.size(36.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("←", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
            Text(title, color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WindscribeAccountsSubPage(
    accounts: List<WindscribeAccount>,
    autoSwitch: Boolean,
    isFa: Boolean,
    onToggleAutoSwitch: (Boolean) -> Unit,
    onOpenBrowserSignIn: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val signingIn by WindscribeManager.signingIn.collectAsState()
    val needsTwoFa by WindscribeManager.needsTwoFa.collectAsState()

    var methodTab by rememberSaveable { mutableStateOf(0) } // 0=API Email/Pass, 1=Website Sign-In, 2=Manual/.ovpn
    var apiUser by remember { mutableStateOf("") }
    var apiPass by remember { mutableStateOf("") }
    var twoFa by remember { mutableStateOf("") }
    var showApiPass by remember { mutableStateOf(false) }
    var apiFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var manLabel by remember { mutableStateOf("") }
    var manUser by remember { mutableStateOf("") }
    var manPass by remember { mutableStateOf("") }
    var manQuotaGb by remember { mutableStateOf("10") }
    var manDays by remember { mutableStateOf("30") }
    var ovpnText by remember { mutableStateOf("") }
    var ovpnFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val content = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            if (!content.isNullOrBlank()) {
                val fn = uri.lastPathSegment?.substringAfterLast('/') ?: "windscribe.ovpn"
                ovpnFeedback = WindscribeManager.importOvpnConfig(context, fn, content)
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(modifier = Modifier.fillMaxSize()) {
            WindscribeSubPageHeader(if (isFa) "حساب‌های Windscribe و ورود چندگانه" else "Windscribe Multi-Account", onBack)
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder)) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(if (isFa) "سوئیچ خودکار با اتمام حجم" else "Auto-Switch on Empty Quota", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(if (isFa) "با تمام شدن حجم اکانت فعلی، خودکار اکانت بعدی فعال می‌شود" else "Automatically switch when account quota runs out", color = Muted, fontSize = 11.sp)
                        }
                        Switch(checked = autoSwitch, onCheckedChange = onToggleAutoSwitch)
                    }
                }

                // 3-Tab Auth & Import Selector
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    val tabs = if (isFa) listOf("ایمیل و رمز", "ورود از سایت", "دستی / .ovpn") else listOf("Email/Pass", "Website", "Manual/.ovpn")
                    tabs.forEachIndexed { idx, t ->
                        FilterChip(selected = methodTab == idx, onClick = { methodTab = idx }, label = { Text(t, fontSize = 11.sp) })
                    }
                }

                when (methodTab) {
                    0 -> {
                        Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, Color(0xFF0EA5E9).copy(0.45f))) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (isFa) "ورود مستقیم با ایمیل / نام کاربری Windscribe" else "Direct Windscribe API Sign-In", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                OutlinedTextField(value = apiUser, onValueChange = { apiUser = it }, label = { Text(if (isFa) "ایمیل یا نام کاربری" else "Email or Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(
                                    value = apiPass, onValueChange = { apiPass = it }, label = { Text(if (isFa) "رمز عبور" else "Password") }, singleLine = true,
                                    visualTransformation = if (showApiPass) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = { Text(if (showApiPass) "🙈" else "👁", modifier = Modifier.clickable { showApiPass = !showApiPass }.padding(8.dp)) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (needsTwoFa || twoFa.isNotBlank()) {
                                    OutlinedTextField(value = twoFa, onValueChange = { twoFa = it }, label = { Text("2FA Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                apiFeedback?.let { (ok, msg) -> Text(msg, color = if (ok) Good else Bad, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                                Button(
                                    onClick = {
                                        apiFeedback = null
                                        WindscribeManager.signInWithApi(context, apiUser, apiPass, twoFa) { ok, msg ->
                                            apiFeedback = ok to msg
                                            if (ok) { apiUser = ""; apiPass = ""; twoFa = "" }
                                        }
                                    },
                                    enabled = !signingIn && apiUser.isNotBlank() && apiPass.isNotEmpty(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (signingIn) CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    else Text(if (isFa) "ورود و دریافت اعتبار OpenVPN" else "Sign In & Fetch Credentials", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    1 -> {
                        Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(0.45f))) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(if (isFa) "ورود از طریق وب‌سایت رسمی Windscribe" else "Sign In via Windscribe Website", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    if (isFa) "مرورگر داخلی صفحه رسمی windscribe.com/login را با کوکی تمیز باز می‌کند تا بتوانید چندین اکانت را یکی‌یکی وارد و ذخیره کنید."
                                    else "Opens windscribe.com/login with fresh cookies so you can add multiple accounts cleanly.",
                                    color = Muted, fontSize = 12.sp
                                )
                                Button(
                                    onClick = onOpenBrowserSignIn,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (isFa) "🌐 باز کردن صفحه ورود سایت Windscribe" else "🌐 Open windscribe.com/login", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    else -> {
                        Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder)) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isFa) "ایمپورت فایل .ovpn ویندسکرایب" else "Import Windscribe .ovpn", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, shape = RoundedCornerShape(10.dp)) {
                                        Text(if (isFa) "انتخاب .ovpn" else "Pick .ovpn", fontSize = 11.sp)
                                    }
                                }
                                OutlinedTextField(value = ovpnText, onValueChange = { ovpnText = it }, label = { Text("Paste .ovpn text") }, minLines = 3, maxLines = 4, modifier = Modifier.fillMaxWidth())
                                ovpnFeedback?.let { (ok, msg) -> Text(msg, color = if (ok) Good else Bad, fontSize = 12.sp) }
                                Button(
                                    onClick = {
                                        val res = WindscribeManager.importOvpnConfig(context, "ws_${System.currentTimeMillis()}.ovpn", ovpnText)
                                        ovpnFeedback = res
                                        if (res.first) ovpnText = ""
                                    },
                                    enabled = ovpnText.isNotBlank(),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(if (isFa) "ایمپورت کانفیگ" else "Import Config") }

                                Divider(color = CardBorder)
                                Text(if (isFa) "یا افزودن دستی نام کاربری/رمز OpenVPN" else "Or Add Manual OpenVPN Creds", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                OutlinedTextField(value = manLabel, onValueChange = { manLabel = it }, label = { Text(if (isFa) "برچسب" else "Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = manUser, onValueChange = { manUser = it }, label = { Text("OpenVPN Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = manPass, onValueChange = { manPass = it }, label = { Text("OpenVPN Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = manQuotaGb, onValueChange = { manQuotaGb = it.filter(Char::isDigit) }, label = { Text("GB") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                                    OutlinedTextField(value = manDays, onValueChange = { manDays = it.filter(Char::isDigit) }, label = { Text(if (isFa) "روز" else "Days") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                                }
                                Button(
                                    onClick = {
                                        WindscribeManager.addManualAccount(context, manLabel, manUser, manPass, false, manQuotaGb.toLongOrNull() ?: 10L, manDays.toIntOrNull())
                                        manLabel = ""; manUser = ""; manPass = ""
                                    },
                                    enabled = manUser.isNotBlank() && manPass.isNotBlank(),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isFa) "ذخیره دستی" else "Save Manual Account")
                                }
                            }
                        }
                    }
                }

                Text(if (isFa) "اکانت‌های ذخیره‌شده (${accounts.size})" else "Saved Accounts (${accounts.size})", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                accounts.forEach { acc ->
                    val ratio = if (!acc.isPro && acc.quotaBytes > 0L) (acc.usedBytes.toFloat() / acc.quotaBytes.toFloat()).coerceIn(0f, 1f) else 0f
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (acc.active) Color(0xFF0EA5E9).copy(0.12f) else CardBg,
                        border = BorderStroke(1.dp, if (acc.active) Color(0xFF0EA5E9) else CardBorder),
                        modifier = Modifier.fillMaxWidth().clickable { WindscribeManager.activateAccount(context, acc.id) }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(acc.displayName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("${acc.authMethod} • ${if (acc.isPro) "PRO ∞" else "Free"} ${if (acc.email.isNotBlank()) "• ${acc.email}" else ""}", color = Muted, fontSize = 11.sp)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (acc.active) Badge(if (isFa) "فعال" else "Active", Good)
                                    Switch(checked = acc.enabled, onCheckedChange = { WindscribeManager.toggleAccountEnabled(context, acc.id, it) })
                                    IconButton(onClick = { WindscribeManager.removeAccount(context, acc.id) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = Bad, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (!acc.isPro && acc.quotaBytes > 0L) {
                                LinearProgressIndicator(progress = ratio, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = if (ratio > 0.9f) Bad else Cyan)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("${formatTrafficSize(acc.usedBytes)} / ${formatTrafficSize(acc.quotaBytes)}", color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                    TextButton(onClick = { WindscribeManager.resetAccountQuota(context, acc.id) }) { Text(if (isFa) "ریست مصرف" else "Reset", fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WindscribeRobertProtocolSubPage(
    transport: String,
    robertAds: Boolean,
    robertMalware: Boolean,
    robertSocial: Boolean,
    circumvent: Boolean,
    macSpoof: Boolean,
    isFa: Boolean,
    onSelectTransport: (String) -> Unit,
    onToggleAds: (Boolean) -> Unit,
    onToggleMalware: (Boolean) -> Unit,
    onToggleSocial: (Boolean) -> Unit,
    onToggleCircumvent: (Boolean) -> Unit,
    onToggleMacSpoof: (Boolean) -> Unit,
    onSyncRobertDns: () -> Unit,
    onBack: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(modifier = Modifier.fillMaxSize()) {
            WindscribeSubPageHeader(if (isFa) "فیلتر R.O.B.E.R.T و پروتکل ویندسکرایب" else "R.O.B.E.R.T. & Protocol", onBack)
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("R.O.B.E.R.T. DNS Blocker", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Surface(shape = RoundedCornerShape(14.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isFa) "مسدودسازی تبلیغات و ردیاب‌ها (Ads)" else "Block Ads & Trackers", color = TextPrimary, fontSize = 13.sp)
                            Switch(checked = robertAds, onCheckedChange = onToggleAds)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isFa) "مسدودسازی بدافزار و فیشینگ (Malware)" else "Block Malware & Phishing", color = TextPrimary, fontSize = 13.sp)
                            Switch(checked = robertMalware, onCheckedChange = onToggleMalware)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isFa) "مسدودسازی شبکه‌های اجتماعی (Social)" else "Block Social Networks", color = TextPrimary, fontSize = 13.sp)
                            Switch(checked = robertSocial, onCheckedChange = onToggleSocial)
                        }
                        Button(onClick = onSyncRobertDns, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(if (isFa) "اعمال فیلتر R.O.B.E.R.T روی Smart DNS" else "Sync R.O.B.E.R.T. to Smart DNS")
                        }
                    }
                }

                Text(if (isFa) "پروتکل اتصال" else "Connection Protocol", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                listOf(
                    "auto" to (if (isFa) "هوشمند (انتخاب خودکار)" else "Auto"),
                    "wireguard" to "WireGuard (UDP 443)",
                    "ikev2" to "IKEv2 / IPsec",
                    "udp" to "OpenVPN UDP",
                    "tcp" to "OpenVPN TCP 443",
                    "stealth" to "Stealth (Stunnel TLS)",
                    "wstunnel" to "WStunnel (WebSocket DPI Bypass)"
                ).forEach { (key, lbl) ->
                    Surface(
                        onClick = { onSelectTransport(key) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (transport == key) Color(0xFF0EA5E9).copy(0.14f) else CardBg,
                        border = BorderStroke(1.dp, if (transport == key) Color(0xFF0EA5E9) else CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(lbl, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            if (transport == key) Badge("✓", Good)
                        }
                    }
                }

                Surface(shape = RoundedCornerShape(14.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isFa) "دور زدن سانسور (Circumvent Censorship)" else "Circumvent Censorship", color = TextPrimary, fontSize = 13.sp)
                            Switch(checked = circumvent, onCheckedChange = onToggleCircumvent)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isFa) "تغییر مک‌آدرس (MAC Spoofing)" else "MAC Spoofing", color = TextPrimary, fontSize = 13.sp)
                            Switch(checked = macSpoof, onCheckedChange = onToggleMacSpoof)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WindscribeTileSubPage(isFa: Boolean, useSmartTile: Boolean, onToggleSmartTile: (Boolean) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var tileEnabled by remember { mutableStateOf(QuickTileHelper.isTileEnabled(context, WindscribeTileService::class.java)) }
    var feedback by remember { mutableStateOf<String?>(null) }
    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(modifier = Modifier.fillMaxSize()) {
            WindscribeSubPageHeader(if (isFa) "کاشی کنترل سنتر Windscribe AS" else "Windscribe Quick Tile", onBack)
            Column(modifier = Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder)) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(if (isFa) "اتصال هوشمند از کاشی" else "Smart Connect via Tile", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(if (isFa) "انتخاب خودکار بهترین لوکیشن با لمس کاشی" else "Auto-pick fastest location on tile tap", color = Muted, fontSize = 11.sp)
                        }
                        Switch(checked = useSmartTile, onCheckedChange = onToggleSmartTile)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { QuickTileHelper.enableAndRequestAddTile(context, WindscribeTileService::class.java, "Windscribe AS", isFa) { tileEnabled = QuickTileHelper.isTileEnabled(context, WindscribeTileService::class.java); feedback = it } },
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)
                    ) { Text(if (isFa) "افزودن به کنترل سنتر" else "Add Tile") }
                    OutlinedButton(
                        onClick = { QuickTileHelper.disableTile(context, WindscribeTileService::class.java, "Windscribe AS", isFa) { tileEnabled = false; feedback = it } },
                        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Bad), modifier = Modifier.weight(1f)
                    ) { Text(if (isFa) "حذف کاشی" else "Remove", color = Bad) }
                }
                Text(if (tileEnabled) (if (isFa) "وضعیت: فعال" else "Status: Enabled") else (if (isFa) "وضعیت: غیرفعال" else "Status: Disabled"), color = if (tileEnabled) Good else Muted, fontSize = 12.sp)
                feedback?.let { Text(it, color = Cyan, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun WindscribeHistorySubPage(isFa: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val entries by WindscribeHistoryStore.entries.collectAsState()
    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(modifier = Modifier.fillMaxSize()) {
            WindscribeSubPageHeader(if (isFa) "تاریخچه اتصال Windscribe" else "Windscribe History", onBack)
            Column(modifier = Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entries.isNotEmpty()) {
                    OutlinedButton(onClick = { WindscribeHistoryStore.clear(context) }, border = BorderStroke(1.dp, Bad)) {
                        Text(if (isFa) "پاک کردن تاریخچه" else "Clear History", color = Bad, fontSize = 12.sp)
                    }
                }
                if (entries.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(if (isFa) "هنوز اتصالی ثبت نشده است" else "No Windscribe sessions yet", color = Muted)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(entries, key = { it.id }) { e ->
                            Surface(shape = RoundedCornerShape(14.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${e.serverName} (${e.countryCode})", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        val dateStr = if (isFa) JalaliDate.formatJalaliShort(JalaliDate.fromMillisJalali(e.startedAt))
                                        else JalaliDate.formatGregorianShort(JalaliDate.fromMillisGregorian(e.startedAt))
                                        Text("${e.protocol} • $dateStr", color = Muted, fontSize = 11.sp)
                                    }
                                    Badge(e.status, if (e.status == "CONNECTED") Good else Amber)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WindscribeDataUsageSubPage(isFa: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val rx by WindscribeDataUsageTracker.totalRxBytes.collectAsState()
    val tx by WindscribeDataUsageTracker.totalTxBytes.collectAsState()
    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(modifier = Modifier.fillMaxSize()) {
            WindscribeSubPageHeader(if (isFa) "مصرف داده Windscribe" else "Windscribe Data Usage", onBack)
            Column(modifier = Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (isFa) "دانلود (RX): ${formatTrafficSize(rx)}" else "Download: ${formatTrafficSize(rx)}", color = Good, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(if (isFa) "آپلود (TX): ${formatTrafficSize(tx)}" else "Upload: ${formatTrafficSize(tx)}", color = Amber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(if (isFa) "مجموع: ${formatTrafficSize(rx + tx)}" else "Total: ${formatTrafficSize(rx + tx)}", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    }
                }
                OutlinedButton(onClick = { WindscribeDataUsageTracker.reset(context) }, border = BorderStroke(1.dp, Bad)) {
                    Text(if (isFa) "صفر کردن مصرف" else "Reset Usage", color = Bad)
                }
            }
        }
    }
}

@Composable
private fun WindscribeLinkedSettingsSubPage(
    isFa: Boolean,
    shownMtu: Int,
    stealthAntiDpi: Boolean,
    dohEnabled: Boolean,
    blockIpv6: Boolean,
    webrtcProtect: Boolean,
    bypassLan: Boolean,
    bypassIr: Boolean,
    perAppEnabled: Boolean,
    perAppCount: Int,
    killSwitch: Boolean,
    onOpenGlobalSettings: () -> Unit,
    onBack: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(modifier = Modifier.fillMaxSize()) {
            WindscribeSubPageHeader(if (isFa) "تنظیمات یکپارچه روی Windscribe" else "Linked Global Settings", onBack)
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                @Composable
                fun row(title: String, value: String, col: Color) {
                    Surface(shape = RoundedCornerShape(12.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(value, color = col, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                row("Anti-DPI Stealth", if (stealthAntiDpi) "ON" else "OFF", if (stealthAntiDpi) Good else Muted)
                row("DNS-over-HTTPS (DoH)", if (dohEnabled) "ON" else "OFF", if (dohEnabled) Good else Muted)
                row("IPv6 & WebRTC Leak Block", if (blockIpv6 || webrtcProtect) "ON" else "OFF", if (blockIpv6 || webrtcProtect) Good else Muted)
                row("MTU", "$shownMtu", Cyan)
                row("Kill Switch", if (killSwitch) "ON" else "OFF", if (killSwitch) Good else Muted)
                row(if (isFa) "دور زدن شبکه محلی و ایران" else "Bypass LAN / IR", "${if (bypassLan) "LAN" else ""} ${if (bypassIr) "IR" else ""}".trim().ifBlank { "OFF" }, Cyan)
                row(if (isFa) "تقسیم برنامه" else "Per-App Split", if (perAppEnabled) "$perAppCount apps" else "All Apps", Cyan)
                Button(onClick = onOpenGlobalSettings, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(if (isFa) "باز کردن تنظیمات سراسری" else "Open Global Settings")
                }
            }
        }
    }
}
