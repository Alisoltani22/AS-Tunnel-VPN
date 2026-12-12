package com.mlmvpn.scanner

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.quick.VpnTileService
import com.mlmvpn.scanner.quick.WindscribeTileService
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.utils.LocaleHelper
import com.mlmvpn.scanner.windscribe.WindscribeDataUsageTracker
import com.mlmvpn.scanner.windscribe.WindscribeHistoryStore
import com.mlmvpn.scanner.windscribe.WindscribeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val APP_NAME = "AS Tunnel VPN"

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Secure mode: no screenshots, no screen recording, and a blank preview in the recent-apps list. */
internal fun applySecure(a: Activity, on: Boolean) {
    if (on) a.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(!on)
}

@Volatile
private var cachedSecurePrefs: android.content.SharedPreferences? = null

@Synchronized
internal fun securePrefs(context: Context): android.content.SharedPreferences {
    cachedSecurePrefs?.let { return it }
    val appCtx = context.applicationContext
    val created = runCatching {
        val masterKey = MasterKey.Builder(appCtx, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appCtx,
            "secure_settings",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrElse {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            appCtx.deleteSharedPreferences("secure_settings")
        }
        runCatching {
            val masterKey = MasterKey.Builder(appCtx, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appCtx,
                "secure_settings",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            appCtx.getSharedPreferences("secure_settings_fallback", Context.MODE_PRIVATE)
        }
    }
    cachedSecurePrefs = created
    return created
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Fast-path initialization: shift disk/crypto IO to background thread to unblock MainThread
        CoroutineScope(Dispatchers.IO).launch {
            CrashDiagnostics.init(applicationContext)
            DnsStore.load(applicationContext)
            VpnPrefs.load(applicationContext)
            CustomVpnStore.load(applicationContext)
            NetworkWatch.start(applicationContext)
            DualStackMtuEngine.registerNetworkCallback(applicationContext)
            VpnDiagnosticsEngine.startObserving()
            ConnectionHistoryStore.load(applicationContext)
            com.mlmvpn.scanner.mozilla.MozillaHistoryStore.load(applicationContext)
            com.mlmvpn.scanner.mozilla.MozillaDataUsageTracker.load(applicationContext)
            com.mlmvpn.scanner.urnetwork.UrnetworkHistoryStore.load(applicationContext)
            com.mlmvpn.scanner.urnetwork.UrnetworkDataUsageTracker.load(applicationContext)
            WindscribeHistoryStore.load(applicationContext)
            WindscribeDataUsageTracker.load(applicationContext)

            val settings = securePrefs(applicationContext)
            val isSecure = settings.getBoolean("secure", false)
            withContext(Dispatchers.Main) {
                applySecure(this@MainActivity, isSecure)
                MozillaManager.init(applicationContext)
                UrnetworkManager.init(applicationContext)
                WindscribeManager.init(applicationContext)
            }
        }

        handleIncomingTileIntent(intent)

        val currentLang = LocaleHelper.getLanguage(this)
        val layoutDirection = if (currentLang == "fa") LayoutDirection.Rtl else LayoutDirection.Ltr
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF0EA5E9),
                    background = Color(0xFF070B14),
                    surface = Color(0xFF101726)
                )
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    Surface(
                        Modifier.fillMaxSize().background(Color(0xFF070B14)),
                        color = Color.Transparent
                    ) { Screen() }
                }
            }
        }
        // Taps are ignored while another app draws over this one (protects sensitive fields).
        window.decorView.filterTouchesWhenObscured = true
    }

    private fun handleIncomingTileIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_SMART, false)) smartRequest.value = true
        if (intent.getBooleanExtra(EXTRA_MOZILLA_CONNECT, false)) mozillaConnectRequest.value = true
        if (intent.getBooleanExtra(EXTRA_URNETWORK_CONNECT, false)) urnetworkConnectRequest.value = true
        if (intent.getBooleanExtra(EXTRA_WINDSCRIBE_CONNECT, false)) windscribeConnectRequest.value = true
        if (intent.getBooleanExtra(EXTRA_OPEN_URNETWORK_TAB, false)) urnetworkTabRequest.value = true
        val qsComp = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, android.content.ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }
        when (qsComp?.className) {
            com.mlmvpn.scanner.quick.UrnetworkTileService::class.java.name -> urnetworkTabRequest.value = true
            com.mlmvpn.scanner.quick.MozillaTileService::class.java.name -> mozillaTabRequest.value = true
            WindscribeTileService::class.java.name -> windscribeTabRequest.value = true
            VpnTileService::class.java.name -> homeTabRequest.value = true
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingTileIntent(intent)
    }

    override fun onDestroy() {
        DualStackMtuEngine.unregisterNetworkCallback(applicationContext)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SMART = "smart_connect"
        const val EXTRA_MOZILLA_CONNECT = "mozilla_connect"
        const val EXTRA_URNETWORK_CONNECT = "urnetwork_connect"
        const val EXTRA_AMNEZIA_CONNECT = "amnezia_connect"
        const val EXTRA_WINDSCRIBE_CONNECT = "windscribe_connect"
        const val EXTRA_OPEN_URNETWORK_TAB = "open_urnetwork_tab"
        /** The control-center tile asked for smart connect but the VPN permission has to be granted here first. */
        val smartRequest = MutableStateFlow(false)
        /** The Mozilla control-center tile asked to connect or needs VPN permission first. */
        val mozillaConnectRequest = MutableStateFlow(false)
        /** User long-pressed MozillaTileService -> open Mozilla workspace directly. */
        val mozillaTabRequest = MutableStateFlow(false)
        /** The URnetwork control-center tile asked to connect or needs VPN permission first. */
        val urnetworkConnectRequest = MutableStateFlow(false)
        /** User long-pressed UrnetworkTileService or tapped notification -> open URnetwork workspace directly. */
        val urnetworkTabRequest = MutableStateFlow(false)
        /** Windscribe Quick Tile connect/open flows. */
        val windscribeConnectRequest = MutableStateFlow(false)
        val windscribeTabRequest = MutableStateFlow(false)
        /** User long-pressed VpnTileService -> open TunnelBear workspace directly. */
        val homeTabRequest = MutableStateFlow(false)
    }
}

internal fun friendly(m: String): String = when {
    m.startsWith("IMPORTED:") -> m.removePrefix("IMPORTED:").lines().let { "${it[0]} سرور اضافه شد" + it.drop(1).joinToString("") { l -> "\n$l" } }
    m.startsWith("IMPORT_FAILED:") -> "ایمپورت نشد: " + m.removePrefix("IMPORT_FAILED:")
    m.startsWith("DELETED:") -> m.removePrefix("DELETED:") + " سرور حذف شد"
    m == "SAVE_FAILED" -> "ذخیره نشد (اگر وصل هستی اول قطع کن)"
    m == "TEST_FAILED" -> "تست ناموفق بود"
    m == "DNS_UNAVAILABLE" -> "هیچ DNS قابل استفاده‌ای پیدا نشد"
    m == "ACCOUNT_DEPLETED" -> "این حساب فعلاً قابل استفاده نیست؛ «امتحان مجدد» را بزن."
    m == "NO_RESULT" -> "هیچ سروری جواب پینگ نداد."
    m == "NO_SERVER" -> "توی همین بخش سروری که بشود بهش وصل شد پیدا نشد؛ اول یک حساب یا سرور اضافه کن."
    else -> m
}

internal fun errText(e: String?, isFa: Boolean = Locale.getDefault().language == "fa"): String = when (e) {
    null -> ""
    "AUTH_FAILED" -> if (isFa) "نام کاربری/رمز رد شد (یا حجم حساب تمام شده)" else "Invalid username/password or account quota exhausted"
    "CONNECTION_TIMEOUT", "CONNECT_DEADLINE" -> if (isFa) "زمان اتصال تمام شد" else "Connection timed out"
    "NO_DATA" -> if (isFa) "وصل شد ولی داده‌ای رد نمی‌شود" else "Connected without data flow"
    "ACCOUNT_UNAVAILABLE" -> if (isFa) "حساب در دسترس نیست" else "Account unavailable"
    "NETWORK_UNREACHABLE" -> if (isFa) "شبکه در دسترس نیست" else "Network unreachable"
    "VPN_PERMISSION" -> if (isFa) "اجازه‌ی VPN داده نشد" else "VPN permission denied"
    "CONNECTION_FAILED" -> if (isFa) "اتصال برقرار نشد" else "Connection failed"
    "PFS_UNSUPPORTED" -> if (isFa) "هسته‌ی VPN تنظیم «Require PFS» را نپذیرفت؛ آن را خاموش کنید" else "Server rejected 'Require PFS'; disable it in Security settings"
    "ENTRY_HOP_UNREACHABLE" -> if (isFa) "گره ورودی Multi-Hop در دسترس نیست" else "Multi-Hop Entry server unreachable"
    "TEST_FAILED" -> if (isFa) "تست پینگ ناموفق بود" else "Server ping test failed"
    "NO_SERVER" -> if (isFa) "سرور سازگاری یافت نشد" else "No compatible server found"
    "NO_RESULT" -> if (isFa) "هیچ سروری پاسخ پینگ نداد" else "No server responded to ping"
    else -> e
}

@Composable
private fun Screen(vm: OpenVpnViewModel = viewModel()) {
    val context = LocalContext.current
    AppThemeManager.load(context)
    val currentTheme = AppThemeManager.currentTheme.collectAsState()
    val animatedPalette = animateAppPalette(AppThemeManager.getPalette(currentTheme.value))

    CompositionLocalProvider(LocalAppPalette provides animatedPalette) {
        MainContent(vm = vm)
    }
}

@Composable
private fun MainContent(vm: OpenVpnViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings = remember { securePrefs(context.applicationContext) }

    val data by vm.data.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()
    val message by vm.message.collectAsState()
    val blocking by OpenVpnRuntime.blocking.collectAsState()
    val prefsLoaded by VpnPrefs.prefsLoaded.collectAsState()

    val dns by DnsStore.config.collectAsState()
    val dnsInTunnel by DnsStore.activeInTunnel.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()
    val dnsOnlyServers by DnsVpnService.active.collectAsState()
    val dnsResults by vm.dnsResults.collectAsState()
    val dnsTesting by vm.dnsTesting.collectAsState()

    val smartBusy by SmartConnector.busy.collectAsState()
    val smartMessage by SmartConnector.message.collectAsState()
    val isFallbackSwitching by SmartConnector.isFallbackSwitching.collectAsState()

    val mozActive by MozillaManager.serviceRunning.collectAsState()
    val urActive by UrnetworkManager.serviceRunning.collectAsState()
    val wsActive by WindscribeManager.serviceRunning.collectAsState()

    // Navigation state:
    // openedVpn: null -> Mobile Launcher, "tunnelbear", "mozilla", "urnetwork", "windscribe", "custom:<id>"
    var openedVpn by rememberSaveable { mutableStateOf<String?>(null) }
    var launcherTab by rememberSaveable { mutableStateOf(1) } // 0 = Advisor, 1 = VPN Apps Grid, 2 = Global Settings
    var globalSubPage by rememberSaveable { mutableStateOf(0) } // 0 = None, 1=PerApp, 3=IP, 4=DNS, 5=MTU, 11=Leak, 12=Stealth, 15=Backup

    var pendingVpnAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var dnsBusy by remember { mutableStateOf(false) }
    var lastDnsMode by remember {
        mutableStateOf(
            runCatching { DnsMode.valueOf(settings.getString("last_dns_mode", "SMART")!!) }
                .getOrDefault(DnsMode.SMART)
        )
    }

    val vpnPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            pendingVpnAction?.invoke()
        }
        pendingVpnAction = null
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun requestVpnPermission(intent: Intent, onGranted: () -> Unit) {
        pendingVpnAction = onGranted
        vpnPermission.launch(intent)
    }

    fun startDnsOnly() {
        scope.launch {
            MozillaManager.stopIfRunning(context)
            UrnetworkManager.stopIfRunning(context)
            WindscribeManager.stopIfRunning(context)
            dnsBusy = true
            val pair = withContext(Dispatchers.IO) { DnsStore.effective(context) }
            dnsBusy = false
            if (pair == null) vm.message.value = "DNS_UNAVAILABLE" else DnsVpnService.start(context, pair)
        }
    }

    fun applyAndStartDns() {
        if (conn.active) {
            scope.launch {
                dnsBusy = true
                val pair = withContext(Dispatchers.IO) { DnsStore.effective(context) }
                dnsBusy = false
                DnsStore.activeInTunnel.value = pair
            }
        } else {
            val intent = VpnService.prepare(context)
            if (intent != null) requestVpnPermission(intent) { startDnsOnly() }
            else startDnsOnly()
        }
    }

    fun stopDns() {
        if (dns.mode != DnsMode.OFF) {
            lastDnsMode = dns.mode
            settings.edit().putString("last_dns_mode", dns.mode.name).apply()
        }
        DnsStore.save(context, dns.copy(mode = DnsMode.OFF))
        DnsStore.activeInTunnel.value = null
        if (dnsRunning) DnsVpnService.stop(context)
        VpnTileService.refresh(context)
    }

    fun toggleDns() {
        val dnsOn = dnsRunning || (conn.active && dnsInTunnel != null) || (dns.mode != DnsMode.OFF)
        if (!dnsOn) {
            val restoreMode = if (lastDnsMode == DnsMode.OFF) DnsMode.SMART else lastDnsMode
            DnsStore.save(context, dns.copy(mode = restoreMode))
            applyAndStartDns()
        } else {
            stopDns()
        }
    }

    fun smartConnectOpenVpn(workspaceId: String? = null) {
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        if (smartBusy || (conn.active && conn.workspaceId == cleanWs)) return
        if (DnsVpnService.running.value) DnsVpnService.stop(context)
        val prep = VpnService.prepare(context)
        if (prep != null) {
            requestVpnPermission(prep) { SmartConnector.start(context, workspaceId = cleanWs) }
            return
        }
        SmartConnector.start(context, workspaceId = cleanWs)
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

    LaunchedEffect(Unit) {
        InstalledAppsCache.load(context)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        vm.testDns(silent = true)
        if (VpnPrefs.autoTune.value) {
            withContext(Dispatchers.IO) {
                DualStackMtuEngine.scanMTU(context)
            }
        }
    }

    // Quick Settings Tile requests
    LaunchedEffect(Unit) {
        launch {
            MainActivity.homeTabRequest.collect { openHome ->
                if (openHome) {
                    MainActivity.homeTabRequest.value = false
                    globalSubPage = 0
                    openedVpn = "tunnelbear"
                }
            }
        }
        launch {
            MainActivity.smartRequest.collect { req ->
                if (req) {
                    MainActivity.smartRequest.value = false
                    globalSubPage = 0
                    openedVpn = "tunnelbear"
                    smartConnectOpenVpn(null)
                }
            }
        }
        launch {
            MainActivity.mozillaTabRequest.collect { openMoz ->
                if (openMoz) {
                    MainActivity.mozillaTabRequest.value = false
                    globalSubPage = 0
                    openedVpn = "mozilla"
                }
            }
        }
        launch {
            MainActivity.mozillaConnectRequest.collect { req ->
                if (req) {
                    MainActivity.mozillaConnectRequest.value = false
                    globalSubPage = 0
                    openedVpn = "mozilla"
                    val runConnect = {
                        if (VpnPrefs.mozillaUseSmartTile.value) MozillaManager.smartConnectVpn(context)
                        else MozillaManager.manualConnectVpn(context)
                    }
                    val prep = VpnService.prepare(context)
                    if (prep != null) requestVpnPermission(prep, runConnect)
                    else runConnect()
                }
            }
        }
        launch {
            MainActivity.urnetworkTabRequest.collect { openUr ->
                if (openUr) {
                    MainActivity.urnetworkTabRequest.value = false
                    globalSubPage = 0
                    openedVpn = "urnetwork"
                }
            }
        }
        launch {
            MainActivity.urnetworkConnectRequest.collect { req ->
                if (req) {
                    MainActivity.urnetworkConnectRequest.value = false
                    globalSubPage = 0
                    openedVpn = "urnetwork"
                    val runConnect = {
                        if (VpnPrefs.urnetworkUseSmartTile.value) UrnetworkManager.smartConnectVpn(context)
                        else UrnetworkManager.manualConnectVpn(context)
                    }
                    val prep = VpnService.prepare(context)
                    if (prep != null) requestVpnPermission(prep, runConnect)
                    else runConnect()
                }
            }
        }
    // Removed Amnezia and Psiphon launch blocks
        launch {
            MainActivity.windscribeTabRequest.collect { openWs ->
                if (openWs) {
                    MainActivity.windscribeTabRequest.value = false
                    globalSubPage = 0
                    openedVpn = "windscribe"
                }
            }
        }
        launch {
            MainActivity.windscribeConnectRequest.collect { req ->
                if (req) {
                    MainActivity.windscribeConnectRequest.value = false
                    globalSubPage = 0
                    openedVpn = "windscribe"
                    val runConnect = {
                        if (VpnPrefs.windscribeUseSmartTile.value) WindscribeManager.smartConnectVpn(context)
                        else WindscribeManager.manualConnectVpn(context)
                    }
                    val prep = VpnService.prepare(context)
                    if (prep != null) requestVpnPermission(prep, runConnect)
                    else runConnect()
                }
            }
        }
    }

    var splashHoldDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(2600L)
        splashHoldDone = true
    }

    val d = data
    if (d == null || !prefsLoaded || !splashHoldDone) {
        BrandedSplashScreen()
        return
    }
    if (d.storageError) {
        Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            Text(
                "خطا در خواندن پروفایل‌ها.\nپوشه‌ی assets/openvpn (فایل‌های .ovpn و openvpn-server-ca.crt) را داخل پروژه بگذار و اپ را پاک و دوباره نصب کن.",
                color = Bad
            )
        }
        return
    }

    // Auto-Connect on App Launch (respects last used VPN engine including Custom VPNs)
    var autoConnectRan by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!autoConnectRan) {
            autoConnectRan = true
            if (VpnPrefs.autoConnectOnLaunch.value && VpnService.prepare(context) == null) {
                val tbProfiles = WorkspaceIsolationPolicy.filterProfiles(d.profiles, null)
                val tbAccounts = WorkspaceIsolationPolicy.filterAccounts(d.accounts, null)
                val openVpnReady = tbProfiles.isNotEmpty() && (tbAccounts.isNotEmpty() || tbProfiles.any { it.selfContained })
                when (VpnPrefs.lastVpnEngine.value) {
                    "urnetwork" -> {
                        if (!urActive && !mozActive && !conn.active) {
                            UrnetworkManager.smartConnectVpn(context)
                        }
                    }
                    "mozilla" -> {
                        if (!mozActive && !urActive && !conn.active) {
                            MozillaManager.smartConnectVpn(context)
                        }
                    }
                    "windscribe" -> {
                        if (!wsActive && !mozActive && !urActive && !conn.active) {
                            WindscribeManager.smartConnectVpn(context)
                        }
                    }
                    "custom" -> {
                        val wsId = VpnPrefs.lastCustomWorkspaceId.value
                        val customApp = CustomVpnStore.getById(wsId)
                        val wsProfiles = if (wsId != null) WorkspaceIsolationPolicy.filterProfiles(d.profiles, wsId) else emptyList()
                        val wsAccounts = if (wsId != null) WorkspaceIsolationPolicy.filterAccounts(d.accounts, wsId) else emptyList()
                        val customReady = wsId != null && customApp != null && wsProfiles.isNotEmpty() && (wsAccounts.isNotEmpty() || wsProfiles.any { it.selfContained })
                        if (customReady && !conn.active && !smartBusy && !blocking && !mozActive && !urActive) {
                            SmartConnector.start(context, workspaceId = wsId!!)
                        }
                    }
                    else -> {
                        val preferMozilla = !openVpnReady && (
                            MozillaManager.accounts.value.isNotEmpty() ||
                                MozillaManager.status.value.totalAccounts > 0
                            )
                        if (preferMozilla) {
                            if (!mozActive && !urActive && !conn.active) {
                                MozillaManager.smartConnectVpn(context)
                            }
                        } else if (!conn.active && !smartBusy && !blocking && openVpnReady) {
                            smartConnectOpenVpn(null)
                        }
                    }
                }
            }
        }
    }

    val anyTunnelActive = conn.active || mozActive || urActive || wsActive

    Box(modifier = Modifier.fillMaxSize()) {
        when (val target = openedVpn) {
            null -> {
                BackHandler(enabled = globalSubPage == 0 && launcherTab != 1) { launcherTab = 1 }
                Scaffold(
                    bottomBar = {
                        LauncherDockBar(
                            selectedTab = launcherTab,
                            onTabSelected = { launcherTab = it }
                        )
                    },
                    containerColor = Color.Transparent
                ) { paddingValues ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                    ) {
                        CyberHomeBackground()
                        if (launcherTab == 0) {
                            AdvisorScreen(
                                vm = vm,
                                candidates = SmartConnector.openVpnCandidates(d as OpenVpnData, workspaceId = null),
                                vpnActive = conn.active || blocking || anyTunnelActive, // Modified
                                onSmartConnect = {
                                    openedVpn = "tunnelbear"
                                    smartConnectOpenVpn(null)
                                },
                                onLaunchVpn = { engine ->
                                    openedVpn = engine
                                },
                                onBack = { launcherTab = 1 }
                            )
                        } else if (launcherTab == 1) {
                            VpnLauncherHomeTab(
                                vm = vm,
                                onOpenTunnelBear = { openedVpn = "tunnelbear" },
                                onOpenMozilla = { openedVpn = "mozilla" },
                                onOpenUrnetwork = { openedVpn = "urnetwork" },
                                onOpenWindscribe = { openedVpn = "windscribe" },
                                onOpenCustomVpn = { vpnId -> openedVpn = "custom:$vpnId" }
                            )
                        } else {
                            GlobalMainSettingsTab(
                                onOpenSubPage = { subId -> globalSubPage = subId },
                                onToggleDns = { toggleDns() }
                            )
                        }
                    }
                }
            }

            "tunnelbear" -> {
                TunnelBearScreen(
                    vm = vm,
                    onBackToLauncher = { openedVpn = null },
                    onRequestVpnPermission = ::requestVpnPermission,
                    onOpenIpLookup = { globalSubPage = 3 },
                    onOpenDns = { globalSubPage = 4 },
                    onOpenMtu = { globalSubPage = 5 },
                    onOpenAdvisor = { globalSubPage = 2 },
                    onOpenGlobalSettings = {
                        openedVpn = null
                        launcherTab = 1
                    }
                )
            }

            "mozilla" -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    MozillaFirefoxBackground()
                    MozillaScreen(
                        onRequestVpnPermission = ::requestVpnPermission,
                        onSubPageChanged = { },
                        onBackToLauncher = { openedVpn = null },
                        onOpenIpLookup = { globalSubPage = 3 },
                        onOpenDns = { globalSubPage = 4 },
                        onToggleDns = { toggleDns() },
                        onOpenGlobalSettings = {
                            openedVpn = null
                            launcherTab = 1
                        }
                    )
                }
            }

            "urnetwork" -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    UrnetworkBackground()
                    UrnetworkScreen(
                        onRequestVpnPermission = ::requestVpnPermission,
                        onSubPageChanged = { },
                        onBackToLauncher = { openedVpn = null },
                        onOpenGlobalSettings = {
                            openedVpn = null
                            launcherTab = 1
                        }
                    )
                }
            }

            "windscribe" -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    WindscribeBackground()
                    WindscribeScreen(
                        onRequestVpnPermission = ::requestVpnPermission,
                        onSubPageChanged = { },
                        onBackToLauncher = { openedVpn = null },
                        onOpenDns = { globalSubPage = 4 },
                        onToggleDns = { toggleDns() },
                        onOpenAdvisor = { globalSubPage = 2 },
                        onOpenGlobalSettings = {
                            openedVpn = null
                            launcherTab = 1
                        }
                    )
                }
            }

            else -> {
                if (target.startsWith("custom:")) {
                    val vpnId = target.removePrefix("custom:")
                } else {
                    openedVpn = null
                }
            }
        }

        if (globalSubPage != 0) {
            BackHandler { globalSubPage = 0 }
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color(0xFF070B14)
            ) {
                AnimatedContent(
                    targetState = globalSubPage,
                    transitionSpec = {
                        (fadeIn(tween(220)) +
                            scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f)) +
                            slideInVertically { it / 20 }) togetherWith
                            (fadeOut(tween(180)) +
                                scaleOut(targetScale = 0.96f) +
                                slideOutVertically { -it / 20 })
                    },
                    label = "global_subpage_transition"
                ) { targetPage ->
                    when (targetPage) {
                        1 -> PerAppScreen(vpnActive = anyTunnelActive, onBack = { globalSubPage = 0 })
                        3 -> IpScreen(onBack = { globalSubPage = 0 })
                        4 -> DnsPage(
                            dnsResults = dnsResults,
                            dnsTesting = dnsTesting,
                            vpnActive = conn.active,
                            inTunnel = dnsInTunnel,
                            dnsOnlyOn = dnsRunning,
                            dnsOnlyServers = dnsOnlyServers,
                            busy = dnsBusy,
                            onTest = { vm.testDns(silent = false) },
                            onToggleOnly = { toggleDns() },
                            onApply = { applyAndStartDns() },
                            onClose = { globalSubPage = 0 }
                        )
                        5 -> MtuPage(onBack = { globalSubPage = 0 })
                        11 -> LeakProtectionPage(onBack = { globalSubPage = 0 })
                        12 -> StealthSecurityPage(onBack = { globalSubPage = 0 })
                        15 -> BackupRestorePage(onBack = { globalSubPage = 0 })
                        else -> globalSubPage = 0
                    }
                }
            }
        }

        // Global Toast Banner overlay
        message?.let { rawMsg ->
            LaunchedEffect(rawMsg) {
                delay(3500)
                if (vm.message.value == rawMsg) vm.message.value = null
            }
            val isErr = rawMsg.startsWith("IMPORT_FAILED") || rawMsg.endsWith("FAILED") || rawMsg in setOf(
                "DNS_UNAVAILABLE", "ACCOUNT_DEPLETED", "NO_RESULT", "NO_SERVER"
            )
            val accent = if (isErr) Bad else Cyan
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                shape = RoundedCornerShape(14.dp),
                color = CardBg,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.75f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = friendly(rawMsg),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "✕",
                        color = Muted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { vm.message.value = null }
                            .padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun VpnTroubleshootingBanner(
    diag: VpnDiagnosticResult?,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onChangeServer: () -> Unit,
    onCheckCreds: () -> Unit,
    onCheckDns: () -> Unit,
    onOpenAdvisor: () -> Unit
) {
    AnimatedVisibility(
        visible = diag != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        if (diag == null) return@AnimatedVisibility

        val borderTint = when (diag.category) {
            VpnDiagnosticCategory.AUTH_OR_CERT_FAILURE -> Bad
            VpnDiagnosticCategory.ENDPOINT_UNREACHABLE -> Bad
            VpnDiagnosticCategory.TRANSPORT_TIMEOUT -> Amber
            VpnDiagnosticCategory.CONNECTED_NO_TRAFFIC -> Amber
            VpnDiagnosticCategory.DNS_FAILURE -> Cyan
            else -> Amber
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            shape = RoundedCornerShape(16.dp),
            color = CardBg,
            border = BorderStroke(1.dp, borderTint.copy(alpha = 0.8f))
        ) {
            Column(
                modifier = Modifier
                    .padding(14.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("⚠️", fontSize = 18.sp)
                        Text(
                            text = diag.titleFa,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Text(
                        text = "✕",
                        color = Muted,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(4.dp)
                    )
                }

                Text(
                    text = diag.explanationFa,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            when (diag.actionType) {
                                VpnRecoveryAction.RETRY -> onRetry()
                                VpnRecoveryAction.SELECT_SERVER -> onChangeServer()
                                VpnRecoveryAction.CHECK_CREDS -> onCheckCreds()
                                VpnRecoveryAction.CHECK_DNS -> onCheckDns()
                                VpnRecoveryAction.OPEN_ADVISOR -> onOpenAdvisor()
                                VpnRecoveryAction.DISMISS -> onDismiss()
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = borderTint, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = diag.recommendedActionFa,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsExpandableSection(
    title: String,
    icon: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val accent = if (expanded) Cyan else Teal
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = CardBg,
        border = BorderStroke(1.dp, if (expanded) Cyan.copy(alpha = 0.65f) else CardBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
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
                            .size(36.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(accent.copy(alpha = 0.14f))
                            .border(1.dp, accent.copy(alpha = 0.34f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(icon, fontSize = 18.sp)
                    }
                    Text(
                        text = title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (expanded) Cyan else TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (expanded) Cyan.copy(alpha = 0.16f) else SubCardBg,
                    border = BorderStroke(1.dp, if (expanded) Cyan.copy(alpha = 0.4f) else CardBorder)
                ) {
                    Text(
                        text = if (expanded) "▲" else "▼",
                        color = if (expanded) Cyan else Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(240)) + expandVertically(animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f)),
                exit = fadeOut(tween(180)) + shrinkVertically(animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Divider(color = CardBorder, modifier = Modifier.padding(bottom = 6.dp))
                    content()
                }
            }
        }
    }
}

@Composable
private fun BrandedSplashScreen() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    val inf = rememberInfiniteTransition(label = "splash_orbit")
    val orbitAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(3800, easing = LinearEasing)),
        label = "splash_ring_spin"
    )
    val pulseGlow by inf.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "splash_pulse"
    )

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.82f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 240f),
        label = "splash_scale"
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "splash_alpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg),
        contentAlignment = Alignment.Center
    ) {
        CyberHomeBackground()
        Box(
            modifier = Modifier
                .size(220.dp)
                .scale(scale)
                .alpha(contentAlpha),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize().scale(pulseGlow)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val haloR = size.minDimension * 0.48f
                val outerR = size.minDimension * 0.44f
                val midR = size.minDimension * 0.37f
                val innerR = size.minDimension * 0.31f

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF22D3EE).copy(alpha = 0.22f), Color.Transparent),
                        center = center,
                        radius = haloR
                    ),
                    radius = haloR,
                    center = center
                )
                withTransform({ rotate(orbitAngle, center) }) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(Color.Transparent, Color(0xFF22D3EE), Color(0xFF34D399), Color.Transparent),
                            center = center
                        ),
                        radius = outerR,
                        center = center,
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                withTransform({ rotate(-orbitAngle * 1.35f, center) }) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(Color.Transparent, Color(0xFF3B82F6).copy(alpha = 0.78f), Color(0xFFA855F7).copy(alpha = 0.65f), Color.Transparent),
                            center = center
                        ),
                        radius = midR,
                        center = center,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                drawCircle(
                    color = Color(0xFF22D3EE).copy(alpha = 0.20f),
                    radius = innerR,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            Surface(
                modifier = Modifier.size(116.dp),
                shape = RoundedCornerShape(34.dp),
                color = CardBg.copy(alpha = 0.94f),
                border = BorderStroke(1.8.dp, Brush.linearGradient(listOf(Cyan, Teal, Color(0xFF3B82F6))))
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AsTunnelShieldIcon(
                        modifier = Modifier.fillMaxSize(),
                        primaryColor = Cyan,
                        secondaryColor = Teal
                    )
                }
            }
        }
    }
}
