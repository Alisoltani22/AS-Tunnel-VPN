package com.mlmvpn.scanner

import android.content.Intent
import android.net.Uri
import android.net.VpnService
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.quick.VpnTileService
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TunnelBearSubPage {
    NONE,
    ACCOUNTS,
    TRANSPORT,
    MULTI_HOP,
    TILE,
    HISTORY,
    DATA_USAGE,
    LINKED_SETTINGS
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TunnelBearScreen(
    vm: OpenVpnViewModel,
    onBackToLauncher: () -> Unit,
    onRequestVpnPermission: (Intent, () -> Unit) -> Unit,
    onOpenIpLookup: () -> Unit,
    onOpenDns: () -> Unit,
    onOpenMtu: () -> Unit,
    onOpenAdvisor: () -> Unit,
    onOpenGlobalSettings: () -> Unit,
    onSubPageChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val currentTheme by AppThemeManager.currentTheme.collectAsState()

    val data by vm.data.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()
    val telemetryState by LiveTelemetry.state.collectAsState()
    val testing by vm.testing.collectAsState()
    val testTotal by vm.testTotal.collectAsState()
    val smartTesting by SmartConnector.testing.collectAsState()
    val smartBusy by SmartConnector.busy.collectAsState()
    val smartMessage by SmartConnector.message.collectAsState()
    val isFallbackSwitching by SmartConnector.isFallbackSwitching.collectAsState()
    val blocking by OpenVpnRuntime.blocking.collectAsState()
    val failoverMsg by vm.failoverMessage.collectAsState()
    val diag by VpnDiagnosticsEngine.result.collectAsState()

    val dns by DnsStore.config.collectAsState()
    val dnsInTunnel by DnsStore.activeInTunnel.collectAsState()
    val dnsRunning by DnsVpnService.running.collectAsState()
    val dnsOnlyServers by DnsVpnService.active.collectAsState()
    val smartPair by DnsStore.smart.collectAsState()

    val mozActive by MozillaManager.serviceRunning.collectAsState()
    val urActive by UrnetworkManager.serviceRunning.collectAsState()

    val currentTransportMode by VpnPrefs.transportMode.collectAsState()

    val multiHopOn by VpnPrefs.multiHopEnabled.collectAsState()
    val multiHopMode by VpnPrefs.multiHopMode.collectAsState()
    val multiHopEntryId by VpnPrefs.multiHopEntryId.collectAsState()
    val multiHopExitId by VpnPrefs.multiHopExitId.collectAsState()
    val useSmartTile by VpnPrefs.useSmartTile.collectAsState()

    val activeMtu by VpnPrefs.activeMtu.collectAsState()

    val d = data ?: return

    // Strictly isolated TunnelBear workspace (workspaceId == null)
    val tbProfiles = remember(d.profiles) {
        WorkspaceIsolationPolicy.filterProfiles(d.profiles, null)
    }
    val tbAccounts = remember(d.accounts) {
        WorkspaceIsolationPolicy.filterAccounts(d.accounts, null).filter { it.kind == AccountKind.TUNNELBEAR }
    }
    val now = System.currentTimeMillis()
    val activeTb = tbAccounts.firstOrNull { it.id == d.activeAccount } ?: tbAccounts.firstOrNull()
    val tbAccount = if (activeTb != null && (activeTb.usable(now) || !d.autoSwitch)) activeTb
    else AccountPolicy.best(tbAccounts, now) ?: activeTb

    val connInTb = conn.workspaceId.isNullOrBlank()
    val active = conn.active && connInTb
    val connected = active && conn.phase == ConnectionPhase.CONNECTED && conn.detail != "VERIFYING"
    val smartBusyHere = smartBusy && connInTb
    val isFallbackHere = isFallbackSwitching && connInTb
    val otherVpnActive = (conn.active && !connInTb) || mozActive || urActive

    fun accountFor(p: Profile): Account? {
        if (p.accountId != null) {
            tbAccounts.firstOrNull { it.id == p.accountId }?.let { return it }
            d.accounts.firstOrNull { it.id == p.accountId && it.workspaceId.isNullOrBlank() }?.let { return it }
        }
        if (ProfileRuntime.isTunnelBear(p)) return tbAccount
        return d.accounts.firstOrNull { it.workspaceId.isNullOrBlank() && it.kind != AccountKind.TUNNELBEAR } ?: tbAccount
    }

    val selectedProfile = remember(tbProfiles, d.selectedProfile) {
        tbProfiles.firstOrNull { it.id == d.selectedProfile } ?: tbProfiles.firstOrNull()
    }
    val canGo = active || (selectedProfile != null && (selectedProfile.selfContained || accountFor(selectedProfile) != null))

    var subPage by rememberSaveable { mutableStateOf(TunnelBearSubPage.NONE) }
    var showServersSheet by rememberSaveable { mutableStateOf(false) }
    var serverSearchQuery by remember { mutableStateOf("") }
    var serverFilter by rememberSaveable { mutableStateOf(0) }
    var selection by remember { mutableStateOf(setOf<String>()) }
    val picking = selection.isNotEmpty()
    fun toggleSelection(id: String) {
        selection = if (id in selection) selection - id else selection + id
    }
    fun openFromDrawer(target: TunnelBearSubPage) {
        // Keep drawerState open underneath the full-screen sub-page so pressing Back
        // reveals the already-open drawer in place instead of re-sliding from the side.
        subPage = target
    }
    fun closeSubPage() {
        subPage = TunnelBearSubPage.NONE
    }

    LaunchedEffect(subPage) { onSubPageChanged(subPage != TunnelBearSubPage.NONE) }
    DisposableEffect(Unit) { onDispose { onSubPageChanged(false) } }

    // Account & Profile dialogs state
    var showAddAccDialog by remember { mutableStateOf(false) }
    var showTbWebSignIn by remember { mutableStateOf(false) }
    var tbWebInitialMode by remember { mutableStateOf("login") }
    var webSyncTargets by remember { mutableStateOf<List<TunnelBearWebSyncTarget>>(emptyList()) }
    var syncingAccountId by remember { mutableStateOf<String?>(null) }
    var syncingAllAccounts by remember { mutableStateOf(false) }
    var syncBannerMessage by remember { mutableStateOf<String?>(null) }
    var fUser by remember { mutableStateOf("") }
    var fPass by remember { mutableStateOf("") }
    var fQuota by remember { mutableStateOf("") }
    var fDays by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var delAcc by remember { mutableStateOf<Account?>(null) }
    var editQuotaAcc by remember { mutableStateOf<Account?>(null) }
    var editQuotaValue by remember { mutableStateOf("") }
    var editDaysValue by remember { mutableStateOf("") }

    fun syncOneAccount(a: Account, quiet: Boolean = false) {
        if (syncingAccountId != null || syncingAllAccounts) return
        scope.launch {
            syncingAccountId = a.id
            if (!quiet) syncBannerMessage = null
            val repo = OpenVpnRepository.get(context)
            val res = withContext(Dispatchers.IO) {
                repo.syncTunnelBearAccount(a.id)
            }
            syncingAccountId = null
            val needsBrowserFallback = res is TunnelBearSyncResult.Unavailable ||
                (res is TunnelBearSyncResult.Success && !res.snapshot.hasUsefulQuota)
            when {
                res is TunnelBearSyncResult.Success && res.snapshot.hasUsefulQuota -> {
                    com.mlmvpn.scanner.cloud.GoogleSyncManager.autoSync(context)
                    syncBannerMessage = if (isFa) {
                        "✅ اطلاعات «${a.displayName}» از سایت TunnelBear بروزرسانی شد."
                    } else {
                        "✅ Synced \"${a.displayName}\" from TunnelBear website."
                    }
                }
                needsBrowserFallback && !quiet -> {
                    val targets = withContext(Dispatchers.IO) { repo.webSyncTargets(listOf(a.id)) }
                    if (targets.isNotEmpty()) {
                        webSyncTargets = targets
                    } else {
                        syncBannerMessage = if (isFa) {
                            "⚠️ رمز عبور حساب «${a.displayName}» یافت نشد."
                        } else {
                            "⚠️ Missing credentials for \"${a.displayName}\"."
                        }
                    }
                }
                res is TunnelBearSyncResult.AuthFailed && !quiet -> {
                    // Credentials may need interactive browser login or captcha
                    val targets = withContext(Dispatchers.IO) { repo.webSyncTargets(listOf(a.id)) }
                    if (targets.isNotEmpty()) {
                        webSyncTargets = targets
                    } else {
                        syncBannerMessage = if (isFa) {
                            "⚠️ ایمیل یا رمز عبور «${a.displayName}» در سایت رد شد؛ لطفاً دوباره وارد شوید."
                        } else {
                            "⚠️ Website rejected credentials for \"${a.displayName}\"; please sign in again."
                        }
                    }
                }
            }
        }
    }

    fun syncAllAccounts(quiet: Boolean = false) {
        if (syncingAllAccounts || tbAccounts.isEmpty()) return
        scope.launch {
            syncingAllAccounts = true
            if (!quiet) syncBannerMessage = null
            val repo = OpenVpnRepository.get(context)
            var syncedCount = 0
            val fallbackIds = mutableListOf<String>()
            for (acc in tbAccounts) {
                syncingAccountId = acc.id
                val res = withContext(Dispatchers.IO) { repo.syncTunnelBearAccount(acc.id) }
                when {
                    res is TunnelBearSyncResult.Success && res.snapshot.hasUsefulQuota -> syncedCount++
                    else -> fallbackIds += acc.id
                }
            }
            syncingAccountId = null
            syncingAllAccounts = false
            if (syncedCount > 0) {
                com.mlmvpn.scanner.cloud.GoogleSyncManager.autoSync(context)
            }
            if (!quiet && fallbackIds.isNotEmpty()) {
                val targets = withContext(Dispatchers.IO) { repo.webSyncTargets(fallbackIds) }
                if (targets.isNotEmpty()) {
                    webSyncTargets = targets
                    return@launch
                }
            }
            if (syncedCount > 0) {
                syncBannerMessage = if (isFa) {
                    "✅ اطلاعات $syncedCount حساب از سایت TunnelBear بروزرسانی شد."
                } else {
                    "✅ Synced $syncedCount account(s) from TunnelBear website."
                }
            }
        }
    }

    var showImportMethodDialog by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf(false) }
    var linkInput by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Profile?>(null) }
    var newName by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    var dnsBusy by remember { mutableStateOf(false) }
    var lastDnsMode by remember {
        mutableStateOf(
            runCatching { DnsMode.valueOf(securePrefs(context).getString("last_dns_mode", "SMART")!!) }
                .getOrDefault(DnsMode.SMART)
        )
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.import(uris, bind = null, workspaceId = null)
    }

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    var realIpv4 by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(conn.phase, conn.workspaceId) {
        realIpv4 = null
        delay(if (connected) 1200L else 300L)
        withContext(Dispatchers.IO) {
            val fetched = IpLookup.fetchIpv4(context)
            if (!fetched.isNullOrBlank()) {
                withContext(Dispatchers.Main) { realIpv4 = fetched }
            }
        }
    }

    var lastConnectTapTime by remember { mutableLongStateOf(0L) }
    var failoverCount by remember { mutableStateOf(0) }
    var failedServerIds by remember { mutableStateOf(mutableSetOf<String>()) }
    var failoverWatchdogJob by remember { mutableStateOf<Job?>(null) }

    fun connectProfile(p: Profile) {
        if (DnsVpnService.running.value) DnsVpnService.stop(context)
        val acc = accountFor(p)
        val a = if (p.selfContained) OpenVpnRuntime.SELF
        else if (p.accountId != null) p.accountId
        else if (ProfileRuntime.isTunnelBear(p)) acc?.id ?: run {
            vm.message.value = "ACCOUNT_UNAVAILABLE"
            subPage = TunnelBearSubPage.ACCOUNTS
            return
        }
        else acc?.id ?: OpenVpnRuntime.SELF

        vm.change { it.selectProfile(p.id) }
        val prep = VpnService.prepare(context)
        if (prep != null) {
            onRequestVpnPermission(prep) {
                SmartConnector.connectOpenVpn(context, p.id, a, workspaceId = null)
            }
        } else {
            SmartConnector.connectOpenVpn(context, p.id, a, workspaceId = null)
        }
    }

    fun smartConnect() {
        val t = System.currentTimeMillis()
        if (t - lastConnectTapTime < 500L) return
        lastConnectTapTime = t
        if (smartBusyHere || active) return
        if (DnsVpnService.running.value) DnsVpnService.stop(context)
        val prep = VpnService.prepare(context)
        if (prep != null) {
            onRequestVpnPermission(prep) { SmartConnector.start(context, workspaceId = null) }
            return
        }
        scope.launch {
            failoverCount = 0
            failedServerIds.clear()
            failoverWatchdogJob?.cancel()
            failoverWatchdogJob = null
            SmartConnector.start(context, workspaceId = null)
        }
    }

    fun toggleVpn() {
        val t = System.currentTimeMillis()
        if (t - lastConnectTapTime < 500L) return
        lastConnectTapTime = t

        scope.launch {
            val hasOngoingHere = smartBusyHere || (connInTb && (conn.active || (conn.phase != ConnectionPhase.DISCONNECTED && conn.phase != ConnectionPhase.ERROR)))
            if (hasOngoingHere) {
                vm.stopVpn(context)
                failoverCount = 0
                failedServerIds.clear()
                failoverWatchdogJob?.cancel()
                failoverWatchdogJob = null
                return@launch
            }
            if (DnsVpnService.running.value) DnsVpnService.stop(context)
            SmartConnector.manualDisconnectRequested.value = false
            failoverCount = 0
            failedServerIds.clear()
            failoverWatchdogJob?.cancel()
            failoverWatchdogJob = null

            if (VpnPrefs.multiHopEnabled.value) {
                if (VpnPrefs.multiHopMode.value == "smart") {
                    if (tbProfiles.isEmpty()) {
                        vm.message.value = "NO_SERVER"
                        return@launch
                    }
                    if (tbAccounts.isEmpty() && tbProfiles.none { it.selfContained }) {
                        vm.message.value = "ACCOUNT_UNAVAILABLE"
                        subPage = TunnelBearSubPage.ACCOUNTS
                        return@launch
                    }
                    val prep = VpnService.prepare(context)
                    if (prep != null) {
                        onRequestVpnPermission(prep) { SmartConnector.start(context, workspaceId = null) }
                        return@launch
                    }
                    vm.message.value = if (isFa) "⚡ در حال انتخاب هوشمند گره‌های Multi-Hop..." else "⚡ Selecting Smart Multi-Hop servers..."
                    SmartConnector.start(context, workspaceId = null)
                    return@launch
                } else {
                    val entryP = multiHopEntryId?.let { id -> tbProfiles.firstOrNull { it.id == id } }
                    val exitP = multiHopExitId?.let { id -> tbProfiles.firstOrNull { it.id == id } }
                    if (entryP == null || exitP == null || entryP.id == exitP.id) {
                        vm.message.value = if (isFa) {
                            "ابتدا دو سرور متفاوت (ورودی و خروجی) را در مسیردهی چندگانه انتخاب کنید."
                        } else {
                            "Select distinct Entry and Exit servers in Multi-Hop settings first."
                        }
                        subPage = TunnelBearSubPage.MULTI_HOP
                        return@launch
                    }
                    val exitAcc = if (exitP.selfContained) OpenVpnRuntime.SELF
                    else accountFor(exitP)?.id ?: tbAccounts.firstOrNull()?.id ?: run {
                        vm.message.value = "ACCOUNT_UNAVAILABLE"
                        subPage = TunnelBearSubPage.ACCOUNTS
                        return@launch
                    }
                    val prep = VpnService.prepare(context)
                    if (prep != null) {
                        onRequestVpnPermission(prep) {
                            vm.change { it.selectProfile(exitP.id) }
                            SmartConnector.connectOpenVpn(context, exitP.id, exitAcc, entryP.id, workspaceId = null)
                        }
                        return@launch
                    }
                    vm.message.value = if (isFa) "در حال اتصال زنجیره‌ای Multi-Hop..." else "Connecting Multi-Hop chain..."
                    vm.change { it.selectProfile(exitP.id) }
                    SmartConnector.connectOpenVpn(context, exitP.id, exitAcc, entryP.id, workspaceId = null)
                    return@launch
                }
            }

            val p = selectedProfile ?: tbProfiles.firstOrNull { it.favorite } ?: tbProfiles.firstOrNull()
            if (p == null) {
                vm.message.value = "NO_SERVER"
                return@launch
            }
            val acc = if (p.selfContained) OpenVpnRuntime.SELF
            else accountFor(p)?.id ?: tbAccounts.firstOrNull()?.id ?: run {
                vm.message.value = "ACCOUNT_UNAVAILABLE"
                subPage = TunnelBearSubPage.ACCOUNTS
                return@launch
            }

            val prep = VpnService.prepare(context)
            if (prep != null) {
                onRequestVpnPermission(prep) {
                    vm.change { it.selectProfile(p.id) }
                    SmartConnector.connectOpenVpn(context, p.id, acc, workspaceId = null)
                }
                return@launch
            }

            vm.message.value = if (isFa) "در حال اتصال به سرور انتخابی..." else "Connecting to selected server..."
            vm.change { it.selectProfile(p.id) }
            SmartConnector.connectOpenVpn(context, p.id, acc, workspaceId = null)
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
            val prep = VpnService.prepare(context)
            if (prep != null) {
                onRequestVpnPermission(prep) {
                    scope.launch {
                        MozillaManager.stopIfRunning(context)
                        UrnetworkManager.stopIfRunning(context)
                        com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(context)
                        dnsBusy = true
                        val pair = withContext(Dispatchers.IO) { DnsStore.effective(context) }
                        dnsBusy = false
                        if (pair == null) vm.message.value = "DNS_UNAVAILABLE" else DnsVpnService.start(context, pair)
                    }
                }
            } else {
                scope.launch {
                    MozillaManager.stopIfRunning(context)
                    UrnetworkManager.stopIfRunning(context)
                    com.mlmvpn.scanner.windscribe.WindscribeManager.stopIfRunning(context)
                    dnsBusy = true
                    val pair = withContext(Dispatchers.IO) { DnsStore.effective(context) }
                    dnsBusy = false
                    if (pair == null) vm.message.value = "DNS_UNAVAILABLE" else DnsVpnService.start(context, pair)
                }
            }
        }
    }

    fun toggleDns() {
        val dnsOn = dnsRunning || (conn.active && dnsInTunnel != null) || (dns.mode != DnsMode.OFF)
        if (!dnsOn) {
            val restoreMode = if (lastDnsMode == DnsMode.OFF) DnsMode.SMART else lastDnsMode
            DnsStore.save(context, dns.copy(mode = restoreMode))
            applyAndStartDns()
        } else {
            if (dns.mode != DnsMode.OFF) {
                lastDnsMode = dns.mode
                securePrefs(context).edit().putString("last_dns_mode", dns.mode.name).apply()
            }
            DnsStore.save(context, dns.copy(mode = DnsMode.OFF))
            DnsStore.activeInTunnel.value = null
            if (dnsRunning) DnsVpnService.stop(context)
            VpnTileService.refresh(context)
        }
    }

    // Back navigation hierarchy
    BackHandler(enabled = subPage != TunnelBearSubPage.NONE) { closeSubPage() }
    BackHandler(enabled = selection.isNotEmpty() && showServersSheet) { selection = emptySet() }
    BackHandler(enabled = drawerState.isOpen && subPage == TunnelBearSubPage.NONE) {
        scope.launch { drawerState.close() }
    }
    BackHandler(enabled = !drawerState.isOpen && subPage == TunnelBearSubPage.NONE && !showServersSheet) {
        onBackToLauncher()
    }

    // Sorted & filtered TunnelBear servers (isolated strictly to tbProfiles)
    fun sortP(l: List<Profile>) = l.sortedWith(
        compareBy<Profile> { if (it.favorite) 0 else 1 }
            .thenBy { if (it.probe?.millis == null) 1 else 0 }
            .thenBy { it.probe?.millis ?: Long.MAX_VALUE }
            .thenBy { it.name }
    )
    val tbSorted = remember(tbProfiles) { sortP(tbProfiles) }
    val allTesting = testing + smartTesting
    val protoSearchServers = remember(tbSorted, serverSearchQuery, currentTransportMode) {
        val protoFiltered = tbSorted.filter { p ->
            val hasUdp = p.config.contains("proto udp", ignoreCase = true)
            val hasTcp = p.config.contains("proto tcp", ignoreCase = true) || p.config.contains("tcp-client", ignoreCase = true)
            when (currentTransportMode) {
                "udp" -> hasUdp || (!ProfileRuntime.isTunnelBear(p) && !hasTcp)
                "tcp" -> hasTcp || !ProfileRuntime.isTunnelBear(p)
                else -> true
            }
        }
        if (serverSearchQuery.isBlank()) protoFiltered
        else protoFiltered.filter { p ->
            val place = OpenVpnPlaces.of(p, isFa)
            p.name.contains(serverSearchQuery, ignoreCase = true) || place.name.contains(serverSearchQuery, ignoreCase = true)
        }
    }
    val filteredServers = remember(protoSearchServers, serverFilter) {
        when (serverFilter) {
            1 -> protoSearchServers.filter { it.favorite }
            2 -> protoSearchServers.filter { (it.probe?.millis ?: -1L) > 0L }
            3 -> ServerFilterPolicy.fastestOnline(protoSearchServers)
            else -> protoSearchServers
        }
    }

    // ---------------- Dialogs ----------------
    if (showAddAccDialog) {
        AlertDialog(
            onDismissRequest = { fPass = ""; fQuota = ""; fDays = ""; showPass = false; showAddAccDialog = false },
            title = { Text(stringResource(R.string.account_tb_add_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fUser,
                        onValueChange = { fUser = it },
                        label = { Text(stringResource(R.string.account_email)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fPass,
                        onValueChange = { fPass = it },
                        label = { Text(stringResource(R.string.password)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            Text(
                                if (showPass) "🙈" else "👁",
                                fontSize = 20.sp,
                                modifier = Modifier.clickable { showPass = !showPass }.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fQuota,
                        onValueChange = { fQuota = it.toEnglishDigitsAndFilter() },
                        label = { Text(if (isFa) "حجم کل (گیگابایت) - اختیاری" else "Total Quota in GB (Optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        trailingIcon = { Text("GB", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(end = 12.dp)) },
                        visualTransformation = ThousandSeparatorTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fDays,
                        onValueChange = { fDays = it.toEnglishDigitsAndFilter() },
                        label = { Text(if (isFa) "تعداد روز اشتراک - اختیاری" else "Subscription Days (Optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        trailingIcon = { Text(if (isFa) "روز" else "Days", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(end = 12.dp)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = fUser.isNotBlank() && fPass.isNotEmpty(), onClick = {
                    val u = fUser; val pw = fPass
                    val amount = fQuota.toLongOrNull() ?: 0L
                    val bytes = amount * BYTES_PER_GB
                    val days = fDays.toIntOrNull()?.takeIf { it > 0 }
                    vm.change { r -> r.saveAccount(null, u, pw, AccountKind.TUNNELBEAR, "", bytes, days, workspaceId = null) }
                    com.mlmvpn.scanner.cloud.GoogleSyncManager.autoSync(context)
                    fPass = ""; fQuota = ""; fDays = ""; showPass = false; showAddAccDialog = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { fPass = ""; fQuota = ""; fDays = ""; showPass = false; showAddAccDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            containerColor = CardBg
        )
    }

    delAcc?.let { a ->
        AlertDialog(
            onDismissRequest = { delAcc = null },
            title = { Text(stringResource(R.string.delete_acc_title, a.displayName)) },
            text = { Text(stringResource(R.string.delete_acc_desc)) },
            confirmButton = {
                TextButton(onClick = { vm.change { it.removeAccount(a.id) }; delAcc = null }) {
                    Text(stringResource(R.string.delete), color = Bad)
                }
            },
            dismissButton = { TextButton(onClick = { delAcc = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    editQuotaAcc?.let { a ->
        AlertDialog(
            onDismissRequest = { editQuotaAcc = null },
            title = { Text(stringResource(R.string.quota_edit), color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(a.displayName, color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    OutlinedTextField(
                        value = editQuotaValue,
                        onValueChange = { editQuotaValue = it.toEnglishDigitsAndFilter() },
                        label = { Text(if (isFa) "حجم کل (گیگابایت) - اختیاری" else "Total Quota in GB (Optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        trailingIcon = { Text("GB", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(end = 12.dp)) },
                        visualTransformation = ThousandSeparatorTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editDaysValue,
                        onValueChange = { editDaysValue = it.toEnglishDigitsAndFilter() },
                        label = { Text(if (isFa) "تعداد روز اشتراک - اختیاری" else "Subscription Days (Optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        trailingIcon = { Text(if (isFa) "روز" else "Days", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(end = 12.dp)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val amount = editQuotaValue.toEnglishDigitsAndFilter().toLongOrNull()?.coerceAtLeast(0L)
                    val bytes = if (amount != null && amount > 0L) amount * BYTES_PER_GB else null
                    val days = editDaysValue.toEnglishDigitsAndFilter().toIntOrNull()?.takeIf { it > 0 }
                    val targetId = a.id
                    editQuotaAcc = null
                    vm.change { r -> r.setQuotaAndDays(targetId, bytes, days) }
                }) { Text(stringResource(R.string.save), color = Cyan, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { editQuotaAcc = null }) { Text(stringResource(R.string.cancel), color = Muted) } },
            containerColor = CardBg
        )
    }

    if (confirmDelete) {
        val n = selection.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_servers_title, n)) },
            text = { Text(stringResource(R.string.delete_servers_desc)) },
            confirmButton = {
                TextButton(onClick = {
                    val ids = selection
                    vm.change { r -> vm.message.value = "DELETED:" + r.removeProfiles(ids) }
                    selection = emptySet(); confirmDelete = false
                }) { Text(stringResource(R.string.delete), color = Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    if (showImportMethodDialog) {
        AlertDialog(
            onDismissRequest = { showImportMethodDialog = false },
            title = { Text(stringResource(R.string.import_method_title), color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            showImportMethodDialog = false
                            runCatching { picker.launch(arrayOf("*/*")) }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = Card2
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("📁", fontSize = 22.sp)
                            Text(stringResource(R.string.import_from_file), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            showImportMethodDialog = false
                            linkInput = ""
                            linkDialog = true
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = Card2
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("🔗", fontSize = 22.sp)
                            Text(stringResource(R.string.import_from_url), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showImportMethodDialog = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = CardBg
        )
    }

    if (linkDialog) {
        AlertDialog(
            onDismissRequest = { linkDialog = false },
            title = { Text(stringResource(R.string.import_from_url)) },
            text = {
                OutlinedTextField(linkInput, { linkInput = it }, label = { Text(stringResource(R.string.link_hint)) }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(enabled = linkInput.isNotBlank(), onClick = {
                    vm.importLink(linkInput, bind = null, workspaceId = null)
                    linkInput = ""
                    linkDialog = false
                }) { Text(stringResource(R.string.download_and_save)) }
            },
            dismissButton = { TextButton(onClick = { linkDialog = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    renaming?.let { target ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.edit_server_name)) },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = newName.isNotBlank(), onClick = {
                    val name = newName
                    vm.change { r -> r.updateProfile(target.id) { it.withName(name) } }
                    renaming = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
            containerColor = CardBg
        )
    }

    // ---------------- UI ----------------
    Box(modifier = Modifier.fillMaxSize().background(Bg)) {
        TunnelBearBackground(connected = connected)

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = subPage == TunnelBearSubPage.NONE,
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.widthIn(min = 285.dp, max = 325.dp),
                    drawerContainerColor = Bg,
                    drawerContentColor = TextPrimary
                ) {
                    TunnelBearDrawerContent(
                        isFa = isFa,
                        active = active,
                        connected = connected,
                        accountsCount = tbAccounts.size,
                        activeAccount = tbAccount,
                        transportMode = currentTransportMode,
                        multiHopEnabled = multiHopOn,
                        useSmartTile = useSmartTile,
                        onOpenAccounts = { openFromDrawer(TunnelBearSubPage.ACCOUNTS) },
                        onOpenTransport = { openFromDrawer(TunnelBearSubPage.TRANSPORT) },
                        onOpenMultiHop = { openFromDrawer(TunnelBearSubPage.MULTI_HOP) },
                        onOpenTile = { openFromDrawer(TunnelBearSubPage.TILE) },
                        onOpenHistory = { openFromDrawer(TunnelBearSubPage.HISTORY) },
                        onOpenDataUsage = { openFromDrawer(TunnelBearSubPage.DATA_USAGE) },
                        onOpenLinkedSettings = { openFromDrawer(TunnelBearSubPage.LINKED_SETTINGS) }
                    )
                }
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // TOP GROUP
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (blocking) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = Bad.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, Bad.copy(alpha = 0.7f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (isFa) "🛡️ Kill Switch فعال است — اینترنت مسدود شده" else "🛡️ Kill Switch Active — Internet Blocked",
                                    color = Bad,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = { SmartConnector.disconnectAll(context) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Bad, contentColor = Color.White),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Text(if (isFa) "آزادسازی" else "Release", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    if (otherVpnActive) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Amber.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = if (isFa) "⚡ یک VPN دیگر در حال اجراست؛ با زدن اتصال، به‌صورت خودکار به TunnelBear سوئیچ می‌شود."
                                else "⚡ Another VPN is active — tapping Connect cleanly switches to TunnelBear.",
                                color = Amber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (failoverMsg != null) {
                        LaunchedEffect(failoverMsg) {
                            delay(3000)
                            vm.failoverMessage.value = null
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Amber.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, Amber.copy(alpha = 0.6f))
                        ) {
                            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                Text(failoverMsg!!, color = Amber, fontWeight = FontWeight.Bold, fontSize = 12.sp, textAlign = TextAlign.Center)
                            }
                        }
                    }

                    if (smartMessage != null && connInTb) {
                        LaunchedEffect(smartMessage) {
                            delay(5000)
                            if (SmartConnector.message.value == smartMessage) SmartConnector.message.value = null
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Cyan.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.65f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = smartMessage!!,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "✕",
                                    color = Muted,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable { SmartConnector.message.value = null }.padding(start = 8.dp)
                                )
                            }
                        }
                    }

                    VpnTroubleshootingBanner(
                        diag = if (connInTb) diag else null,
                        onDismiss = { VpnDiagnosticsEngine.dismissCurrent() },
                        onRetry = { toggleVpn() },
                        onChangeServer = { showServersSheet = true },
                        onCheckCreds = {
                            subPage = TunnelBearSubPage.ACCOUNTS
                        },
                        onCheckDns = onOpenDns,
                        onOpenAdvisor = onOpenAdvisor
                    )

                    // Top Header Bar with Back-to-Launcher + Drawer Menu + Status + Theme Switcher + TunnelBear Brand
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg.copy(alpha = 0.78f),
                        border = BorderStroke(
                            1.dp,
                            Brush.horizontalGradient(
                                listOf(
                                    (if (connected) Good else Cyan).copy(alpha = 0.50f),
                                    Amber.copy(alpha = 0.35f),
                                    Teal.copy(alpha = 0.45f)
                                )
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                            contentDescription = if (isFa) "منوی تانل‌بر" else "TunnelBear Menu",
                                            tint = Cyan,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }

                                val topStatusText = when {
                                    isFallbackHere -> if (isFa) "تعویض پروتکل..." else "Switching..."
                                    smartBusyHere -> if (isFa) "هوشمند..." else "Smart..."
                                    active && conn.phase == ConnectionPhase.CONNECTED && conn.detail == "VERIFYING" -> if (isFa) "بررسی..." else "Verifying"
                                    connected -> if (isFa) "متصل" else "Connected"
                                    active && conn.phase == ConnectionPhase.CONNECTING -> if (isFa) "در حال اتصال" else "Connecting"
                                    active && conn.phase == ConnectionPhase.RECONNECTING -> if (isFa) "اتصال مجدد" else "Reconnecting"
                                    active && conn.phase == ConnectionPhase.DISCONNECTING -> if (isFa) "در حال قطع" else "Disconnecting"
                                    connInTb && conn.phase == ConnectionPhase.ERROR -> if (isFa) "خطا" else "Error"
                                    else -> if (isFa) "قطع" else "Disconnected"
                                }
                                val topStatusColor = when {
                                    connected && conn.detail == null -> Good
                                    isFallbackHere || smartBusyHere || active -> Amber
                                    else -> Bad
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = topStatusColor.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, topStatusColor.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Box(Modifier.size(6.dp).background(topStatusColor, CircleShape))
                                        Text(
                                            text = topStatusText,
                                            color = topStatusColor,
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
                                        .background(Amber.copy(alpha = 0.14f))
                                        .border(1.dp, Amber.copy(alpha = 0.35f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    TunnelBearBrandIcon(modifier = Modifier.size(18.dp))
                                }
                                Text(
                                    text = "TunnelBear",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Surface(
                                    onClick = onBackToLauncher,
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

                // MIDDLE: Hero Connection Ring Dial
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val cAt = if (connInTb) conn.connectedAt else null
                    val durationSec = if (cAt != null) ((nowMs - cAt) / 1000).coerceAtLeast(0) else 0L
                    val durationStr = "%02d:%02d:%02d".format(durationSec / 3600, (durationSec % 3600) / 60, durationSec % 60)
                    val manualDisc by SmartConnector.manualDisconnectRequested.collectAsState()
                    val dialPhase = when {
                        connInTb && conn.phase == ConnectionPhase.DISCONNECTING -> ConnectionPhase.DISCONNECTING
                        smartBusyHere && !manualDisc -> ConnectionPhase.CONNECTING
                        connInTb -> conn.phase
                        else -> ConnectionPhase.DISCONNECTED
                    }
                    val dialPing = if (connInTb) (telemetryState.pingMs?.toString() ?: "—") else "—"

                    TelemetryDial(
                        phase = dialPhase,
                        durationStr = durationStr,
                        lastPing = dialPing,
                        onClick = { toggleVpn() }
                    )
                }

                // BOTTOM GROUP
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    val connectedProfileObj = if (connInTb) tbProfiles.firstOrNull { it.id == conn.profileId } else null
                    val selectedProfileObj = selectedProfile
                    val connectedPlace = connectedProfileObj?.let { OpenVpnPlaces.of(it, isFa) }
                    val selectedPlace = selectedProfileObj?.let { OpenVpnPlaces.of(it, isFa) }
                    val activeObj = connectedProfileObj ?: selectedProfileObj
                    val fallbackProto = SmartConnector.fallbackTransportMode.collectAsState().value
                    val activeProtoTag = activeObj?.let {
                        ProfileRuntime.resolveDisplayProtocol(it, fallbackProto ?: currentTransportMode)
                    }
                    val entryPlaceHome = remember(tbProfiles, multiHopEntryId, isFa) {
                        tbProfiles.firstOrNull { it.id == multiHopEntryId }?.let { OpenVpnPlaces.of(it, isFa) }
                    }
                    val exitPlaceHome = remember(tbProfiles, multiHopExitId, isFa) {
                        tbProfiles.firstOrNull { it.id == multiHopExitId }?.let { OpenVpnPlaces.of(it, isFa) }
                    }
                    val activeRouteLabel = (if (connInTb) conn.multiHopRouteLabel else null)
                        ?: if (multiHopOn && entryPlaceHome != null && exitPlaceHome != null && multiHopEntryId != multiHopExitId) {
                            "${entryPlaceHome.flag} ${entryPlaceHome.name} → ${exitPlaceHome.flag} ${exitPlaceHome.name}"
                        } else if (multiHopOn && multiHopMode == "smart") {
                            if (isFa) "⚡ Multi-Hop هوشمند (خودکار)" else "⚡ Smart Auto Multi-Hop"
                        } else null

                    // 1. Server Selector Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = CardBg.copy(alpha = 0.88f),
                        border = BorderStroke(
                            1.dp,
                            if (connected) Good.copy(alpha = 0.55f)
                            else if (activeRouteLabel != null) Cyan.copy(alpha = 0.45f)
                            else CardBorder
                        )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val onOpenServerList = {
                                if (multiHopOn) subPage = TunnelBearSubPage.MULTI_HOP else showServersSheet = true
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onOpenServerList() }.padding(horizontal = 12.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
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
                                        Text(if (activeRouteLabel != null) "🔀" else (connectedPlace?.flag ?: selectedPlace?.flag ?: "🇷🇴"), fontSize = 20.sp)
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Text(
                                                text = if (activeRouteLabel != null) (if (isFa) "مسیر چندگانه" else "Multi-Hop Route")
                                                else (if (isFa) "سرور انتخابی TunnelBear" else "TunnelBear Server"),
                                                color = Muted,
                                                fontSize = 10.sp
                                            )
                                            if (activeProtoTag != null && activeRouteLabel == null) {
                                                val pTint = if (activeProtoTag == "TCP") Cyan else Amber
                                                Surface(shape = RoundedCornerShape(4.dp), color = pTint.copy(alpha = 0.14f)) {
                                                    Text(
                                                        text = activeProtoTag,
                                                        color = pTint,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                        val connectedTag = stringResource(R.string.tag_connected)
                                        val primaryServerLabel = when {
                                            activeRouteLabel != null && connected -> "$activeRouteLabel $connectedTag"
                                            activeRouteLabel != null -> activeRouteLabel
                                            connected && connectedPlace != null -> "${connectedPlace.name} $connectedTag"
                                            selectedPlace != null -> selectedPlace.name
                                            else -> if (isFa) "انتخاب سرور" else "Select Server"
                                        }
                                        Text(
                                            text = primaryServerLabel,
                                            color = TextPrimary,
                                            fontSize = if (activeRouteLabel != null) 12.sp else 15.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Surface(
                                    modifier = Modifier.clickable { showServersSheet = true },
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

                            Divider(color = Color.White.copy(alpha = 0.06f))

                            val displayedIp = if (connected) {
                                realIpv4 ?: conn.exitIp ?: selectedProfileObj?.remotes?.firstOrNull()?.host ?: "—"
                            } else {
                                realIpv4 ?: "—"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Bg.copy(alpha = 0.55f))
                                    .clickable { onOpenIpLookup() }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(6.dp).background(if (connected) Good else Muted, CircleShape))
                                    Text(
                                        text = if (connected) (if (isFa) "🌐 آدرس IP سرور" else "🌐 Server IP Address")
                                        else (if (isFa) "🌐 آدرس IP عمومی" else "🌐 Public IP Address"),
                                        fontSize = 11.sp,
                                        color = Muted
                                    )
                                }
                                Text(
                                    text = "IP: $displayedIp ❯",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (connected) Good else Cyan
                                )
                            }
                        }
                    }

                    // 2. Twin Connect Action Cards (Smart Connect & Manual Connect)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val buttonScale by animateFloatAsState(
                            targetValue = if (smartBusyHere) 0.96f else 1f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "tb_smart_scale"
                        )
                        val smartCardBrush = when {
                            smartBusyHere -> Brush.linearGradient(listOf(Bad.copy(alpha = 0.92f), Color(0xFFBE123C)))
                            connected -> Brush.linearGradient(listOf(Card2, CardBg))
                            else -> Brush.linearGradient(listOf(Cyan, Teal))
                        }
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (smartBusyHere || active) {
                                    scope.launch { vm.stopVpn(context) }
                                } else if (canGo) {
                                    smartConnect()
                                } else if (tbProfiles.isNotEmpty() && tbAccount == null) {
                                    vm.message.value = "ACCOUNT_UNAVAILABLE"
                                    subPage = TunnelBearSubPage.ACCOUNTS
                                }
                            },
                            modifier = Modifier.weight(1f).height(62.dp).scale(buttonScale),
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, if (smartBusyHere) Bad else if (connected) CardBorder else Color.White.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().background(smartCardBrush, RoundedCornerShape(18.dp)).padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(34.dp).clip(CircleShape)
                                        .background(if (connected && !smartBusyHere) Cyan.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(if (smartBusyHere) "✕" else if (connected) "🔌" else "⚡", fontSize = 16.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when {
                                            smartBusyHere -> if (isFa) "لغو اسکن..." else "Cancel Scan..."
                                            active && conn.phase == ConnectionPhase.DISCONNECTING -> if (isFa) "در حال قطع..." else "Stopping..."
                                            connected -> if (isFa) "قطع هوشمند" else "Disconnect"
                                            else -> if (isFa) "اتصال هوشمند" else "Smart Connect"
                                        },
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        color = if (connected && !smartBusyHere) TextPrimary else Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            smartBusyHere -> if (isFa) "توقف اتصال هوشمند" else "Stop smart connect"
                                            connected -> if (isFa) "بستن تونل" else "Close tunnel"
                                            else -> if (isFa) "بهترین سرور خودکار" else "Auto best server"
                                        },
                                        fontSize = 10.sp,
                                        color = if (connected && !smartBusyHere) Muted else Color.White.copy(alpha = 0.84f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        val manualBrush = if (active && !smartBusyHere) {
                            Brush.linearGradient(listOf(Bad.copy(alpha = 0.92f), Color(0xFFBE123C)))
                        } else {
                            Brush.linearGradient(listOf(Card2.copy(alpha = 0.95f), CardBg.copy(alpha = 0.92f)))
                        }
                        Surface(
                            onClick = {
                                if (!smartBusyHere) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (active || canGo) toggleVpn()
                                    else if (tbProfiles.isNotEmpty() && tbAccount == null) {
                                        vm.message.value = "ACCOUNT_UNAVAILABLE"
                                        subPage = TunnelBearSubPage.ACCOUNTS
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).height(62.dp),
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, if (active && !smartBusyHere) Bad else Cyan.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().background(manualBrush, RoundedCornerShape(18.dp)).padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(34.dp).clip(CircleShape)
                                        .background(if (active && !smartBusyHere) Color.Black.copy(alpha = 0.22f) else Cyan.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (active && !smartBusyHere) "✕" else (selectedPlace?.flag ?: "🎛️"),
                                        fontSize = 16.sp,
                                        color = if (active && !smartBusyHere) Color.White else TextPrimary
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (active && !smartBusyHere) (if (isFa) "قطع اتصال" else "Disconnect") else (if (isFa) "اتصال دستی" else "Manual Connect"),
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        color = if (active && !smartBusyHere) Color.White else TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (active && !smartBusyHere) (if (isFa) "خروج از سرور" else "Leave server")
                                        else (selectedPlace?.name ?: (if (isFa) "سرور انتخابی" else "Selected node")),
                                        fontSize = 10.sp,
                                        color = if (active && !smartBusyHere) Color.White.copy(alpha = 0.84f) else Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // 3. Global Synced Quick Strip (Smart DNS & Active MTU)
                    val dnsOn = dnsRunning || (conn.active && dnsInTunnel != null) || (dns.mode != DnsMode.OFF)
                    val currentPair = when {
                        conn.active && dnsInTunnel != null -> dnsInTunnel
                        dnsRunning && dnsOnlyServers.isNotEmpty() -> DnsPair(dnsOnlyServers[0], dnsOnlyServers.getOrNull(1))
                        dns.mode == DnsMode.SMART -> smartPair ?: DnsPair("1.1.1.1", "8.8.8.8")
                        dns.mode == DnsMode.MANUAL -> DnsPair(dns.primary.ifBlank { "1.1.1.1" }, dns.secondary.ifBlank { null })
                        else -> DnsPair("1.1.1.1", "8.8.8.8")
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenDns() },
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg.copy(alpha = 0.86f),
                        border = BorderStroke(1.dp, if (dnsOn) Good.copy(alpha = 0.55f) else CardBorder)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                Text("🛡️", fontSize = 18.sp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isFa) "DNS هوشمند (سراسری)" else "Global Smart DNS",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = if (dnsBusy) stringResource(R.string.dns_testing) else (currentPair?.list?.joinToString(" • ") ?: "1.1.1.1"),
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
                                onCheckedChange = { toggleDns() },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                            )
                        }
                    }

                    val mtuNumber = activeMtu?.toString() ?: "1364"
                    Surface(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpenMtu() },
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg.copy(alpha = 0.86f),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(8.dp).background(Good, CircleShape))
                                Text(if (isFa) "MTU فعال (سراسری):" else "Global Active MTU:", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Surface(shape = RoundedCornerShape(7.dp), color = Good.copy(alpha = 0.14f), border = BorderStroke(1.dp, Good.copy(alpha = 0.35f))) {
                                    Text(
                                        text = mtuNumber,
                                        color = Good,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(if (isFa) "تنظیمات ❯" else "MTU ❯", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // ---------------- FULL-SCREEN SCOPED SUB-PAGES ----------------
        if (subPage != TunnelBearSubPage.NONE) {
            AnimatedContent(
                targetState = subPage,
                transitionSpec = {
                    (fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f)) + slideInVertically { it / 20 }) togetherWith
                        (fadeOut(tween(180)) + scaleOut(targetScale = 0.96f) + slideOutVertically { -it / 20 })
                },
                label = "tb_subpage_anim"
            ) { target ->
                Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
                    when (target) {
                        TunnelBearSubPage.ACCOUNTS -> TunnelBearAccountsPage(
                            isFa = isFa,
                            accounts = tbAccounts,
                            activeAccount = tbAccount,
                            autoSwitch = d.autoSwitch,
                            locked = active,
                            lockedAccountId = conn.accountId,
                            syncingAll = syncingAllAccounts,
                            syncingAccountId = syncingAccountId,
                            syncBannerMessage = syncBannerMessage,
                            onBack = { closeSubPage() },
                            onAddAccount = {
                                fUser = ""; fPass = ""; fQuota = ""; fDays = ""; showPass = false
                                showAddAccDialog = true
                            },
                            onWebSignUp = {
                                tbWebInitialMode = "signup"
                                showTbWebSignIn = true
                            },
                            onWebLogin = {
                                tbWebInitialMode = "login"
                                showTbWebSignIn = true
                            },
                            onSyncAll = { syncAllAccounts(quiet = false) },
                            onSyncAccount = { acc -> syncOneAccount(acc, quiet = false) },
                            onAutoSyncNeeded = { syncAllAccounts(quiet = true) },
                            onSelect = { a ->
                                if (a.usable(System.currentTimeMillis())) vm.change { it.selectAccount(a.id) }
                                else vm.message.value = "ACCOUNT_DEPLETED"
                            },
                            onRetry = { a ->
                                vm.change { r -> r.updateAccount(a.id) { it.copy(auth = AuthState.UNKNOWN, lastError = null, unavailableUntil = 0) } }
                            },
                            onDelete = { delAcc = it },
                            onEditQuota = { a ->
                                editQuotaValue = if (a.usage != null && a.usage.total > 0) (a.usage.total / BYTES_PER_GB).toString() else ""
                                editDaysValue = a.remainingDays(System.currentTimeMillis())?.takeIf { it > 0 }?.toString().orEmpty()
                                editQuotaAcc = a
                            },
                            onResetQuota = { a -> vm.change { r -> r.resetUsage(a.id) } },
                            onToggleAutoSwitch = { v -> vm.change { it.autoSwitch(v) } }
                        )

                        TunnelBearSubPage.TRANSPORT -> TransportPage(
                            onBack = { closeSubPage() },
                            workspaceId = null
                        )

                        TunnelBearSubPage.MULTI_HOP -> MultiHopPage(
                            vm = vm,
                            locked = active,
                            onBack = { closeSubPage() }
                        )

                        TunnelBearSubPage.TILE -> QuickTilePage(
                            onBack = { closeSubPage() }
                        )

                        TunnelBearSubPage.HISTORY -> ConnectionHistoryPage(
                            onBack = { closeSubPage() },
                            workspaceId = null,
                            filterWorkspace = true
                        )

                        TunnelBearSubPage.DATA_USAGE -> DataUsageScreen(
                            onBack = { closeSubPage() }
                        )

                        TunnelBearSubPage.LINKED_SETTINGS -> ScopedLinkedSettingsPage(
                            title = if (isFa) "تنظیمات همگام از اپ اصلی (TunnelBear)" else "Synced Main App Settings (TunnelBear)",
                            isFa = isFa,
                            onBack = { closeSubPage() },
                            onOpenGlobalSettings = {
                                scope.launch { drawerState.snapTo(DrawerValue.Closed) }
                                subPage = TunnelBearSubPage.NONE
                                onOpenGlobalSettings()
                            }
                        )

                        TunnelBearSubPage.NONE -> Unit
                    }
                }
            }
        }

        // ---------------- SERVERS BOTTOM SHEET ----------------
        if (showServersSheet) {
            ModalBottomSheet(
                onDismissRequest = {
                    selection = emptySet()
                    showServersSheet = false
                },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = CardBg,
                contentColor = TextPrimary
            ) {
                val sheetListState = rememberLazyListState()
                LaunchedEffect(serverFilter) { sheetListState.scrollToItem(0) }
                val totalProtoServers = protoSearchServers.size
                val respondingCount = remember(protoSearchServers) { protoSearchServers.count { (it.probe?.millis ?: -1L) > 0L } }
                val unresponsiveCount = remember(protoSearchServers) { protoSearchServers.count { it.probe != null && (it.probe.millis ?: 0L) <= 0L } }
                val untestedCount = remember(protoSearchServers, respondingCount, unresponsiveCount) {
                    (totalProtoServers - respondingCount - unresponsiveCount).coerceAtLeast(0)
                }
                val isScanningMany = testing.isNotEmpty() && testTotal > 1
                LaunchedEffect(filteredServers) {
                    if (isScanningMany) sheetListState.scrollToItem(0)
                }

                Column(
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (picking) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isFa) "${selection.size} سرور انتخاب شده" else "${selection.size} selected",
                                fontWeight = FontWeight.Bold,
                                color = Cyan,
                                fontSize = 14.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { selection = filteredServers.map { it.id }.toSet() }) {
                                    Text(stringResource(R.string.select_all), color = Color.White, fontSize = 11.sp)
                                }
                                Button(
                                    onClick = { confirmDelete = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = Bad, contentColor = Color.White),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("🗑 ${selection.size}", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                                TextButton(onClick = { selection = emptySet() }) {
                                    Text(stringResource(R.string.cancel), color = Muted, fontSize = 11.sp)
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isFa) "سرورهای TunnelBear (${filteredServers.size})" else "TunnelBear Servers (${filteredServers.size})",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Badge(currentTransportMode.uppercase(), Cyan)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    onClick = { showImportMethodDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = Card2,
                                    border = BorderStroke(1.dp, CardBorder)
                                ) {
                                    Text(
                                        text = if (isFa) "＋ افزودن" else "＋ Add",
                                        color = TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                                if (isScanningMany) {
                                    OutlinedButton(
                                        onClick = { vm.cancelTests() },
                                        border = BorderStroke(1.dp, Bad.copy(alpha = 0.6f)),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text(stringResource(R.string.stop_test), color = Bad, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            val targets = if (serverFilter == 1 && filteredServers.isNotEmpty()) filteredServers else protoSearchServers
                                            vm.test(targets, workspaceId = null)
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Cyan.copy(alpha = 0.2f), contentColor = Cyan),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text(stringResource(R.string.ping_all), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    if (isScanningMany) {
                        val tot = testTotal.coerceAtLeast(1)
                        val done = (tot - testing.size).coerceIn(0, tot)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = (done.toFloat() / tot.toFloat()).coerceIn(0f, 1f),
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                                color = Cyan,
                                trackColor = Card2
                            )
                            Text(
                                text = if (isFa) "در حال تست پینگ موازی سرورها ($done از $tot)…" else "Scanning servers in parallel ($done / $tot)…",
                                color = Cyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (totalProtoServers > 0) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = Card2,
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val totalF = totalProtoServers.coerceAtLeast(1).toFloat()
                                Row(modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(6.dp)).background(CardBg)) {
                                    if (respondingCount > 0) Box(Modifier.weight(respondingCount / totalF).fillMaxHeight().background(Good))
                                    if (unresponsiveCount > 0) Box(Modifier.weight(unresponsiveCount / totalF).fillMaxHeight().background(Bad))
                                    if (untestedCount > 0) Box(Modifier.weight(untestedCount / totalF).fillMaxHeight().background(Muted.copy(alpha = 0.45f)))
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(if (isFa) "🟢 پاسخ‌گو: $respondingCount" else "🟢 Active: $respondingCount", color = Good, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(if (isFa) "🔴 بی‌پاسخ: $unresponsiveCount" else "🔴 Unreachable: $unresponsiveCount", color = Bad, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(if (isFa) "⚪ تست‌نشده: $untestedCount" else "⚪ Untested: $untestedCount", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    PingCacheControlCard(
                        workspaceId = null,
                        onClearAndReping = {
                            if (testing.isEmpty() && filteredServers.isNotEmpty()) {
                                vm.test(filteredServers, workspaceId = null)
                            }
                        }
                    )

                    OutlinedTextField(
                        value = serverSearchQuery,
                        onValueChange = { serverSearchQuery = it },
                        placeholder = { Text(stringResource(R.string.search_servers), color = Muted, fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (serverSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { serverSearchQuery = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = null, tint = Muted, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Cyan,
                            unfocusedBorderColor = CardBorder,
                            focusedContainerColor = Card2,
                            unfocusedContainerColor = Card2
                        )
                    )

                    val filters = listOf(
                        0 to stringResource(R.string.filter_all),
                        1 to "★ ${stringResource(R.string.filter_favorites)}",
                        2 to "● ${stringResource(R.string.filter_online)}",
                        3 to "⚡ ${stringResource(R.string.filter_fastest)}"
                    )
                    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = Card2, border = BorderStroke(1.dp, CardBorder)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            filters.forEach { (idx, label) ->
                                val selected = serverFilter == idx
                                Surface(
                                    onClick = { serverFilter = idx },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) Cyan else Color.Transparent
                                ) {
                                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            color = if (selected) Color.Black else TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    LazyColumn(state = sheetListState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (filteredServers.isEmpty()) {
                            item {
                                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = Card2, border = BorderStroke(1.dp, CardBorder)) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text("📡", fontSize = 26.sp)
                                        Text(
                                            text = if (isFa) "سروری با این فیلتر یا جستجو پیدا نشد." else "No servers match the active filter or search.",
                                            color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center
                                        )
                                        if (serverFilter != 0 || serverSearchQuery.isNotBlank()) {
                                            OutlinedButton(onClick = { serverFilter = 0; serverSearchQuery = "" }) {
                                                Text(if (isFa) "نمایش همه سرورها" else "Show All Servers", color = Cyan, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            items(filteredServers, key = { it.id }) { p ->
                                OpenVpnServerCompactRow(
                                    p = p,
                                    isFa = isFa,
                                    picked = p.id in selection,
                                    picking = picking,
                                    isCurrent = p.id == selectedProfile?.id,
                                    isConnected = conn.active && connInTb && conn.profileId == p.id,
                                    isTesting = p.id in allTesting,
                                    transportMode = currentTransportMode,
                                    onClick = {
                                        if (picking) toggleSelection(p.id)
                                        else if (!active) {
                                            connectProfile(p)
                                            showServersSheet = false
                                        }
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        toggleSelection(p.id)
                                    },
                                    onToggleFavorite = { vm.change { r -> r.updateProfile(p.id) { it.withFavorite(!it.favorite) } } },
                                    onTestOne = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        vm.testOne(p)
                                    },
                                    onRename = { newName = p.name; renaming = p }
                                )
                            }
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }

        if (showTbWebSignIn) {
            TunnelBearBrowserSignInOverlay(
                isFa = isFa,
                initialMode = tbWebInitialMode,
                onDismiss = { showTbWebSignIn = false },
                onAccountCaptured = { capture ->
                    showTbWebSignIn = false
                    scope.launch {
                        val repo = OpenVpnRepository.get(context)
                        val savedId = withContext(Dispatchers.IO) {
                            repo.saveWebAccount(capture)
                        }
                        if (!capture.snapshot.hasUsefulQuota || capture.snapshot.resetAt == null) {
                            withContext(Dispatchers.IO) {
                                repo.syncTunnelBearAccount(savedId)
                            }
                        }
                        com.mlmvpn.scanner.cloud.GoogleSyncManager.autoSync(context)
                        syncBannerMessage = if (isFa) {
                            "✅ حساب ${capture.email} از سایت اضافه و همگام‌سازی شد."
                        } else {
                            "✅ Account ${capture.email} added and synced from website."
                        }
                    }
                }
            )
        }

        if (webSyncTargets.isNotEmpty()) {
            TunnelBearWebSyncOverlay(
                targets = webSyncTargets,
                isFa = isFa,
                onAccountSynced = { accId, snap ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            OpenVpnRepository.get(context).applyWebSyncSnapshot(accId, snap)
                        }
                    }
                },
                onFinished = { syncedCount, skippedCount ->
                    webSyncTargets = emptyList()
                    if (syncedCount > 0) {
                        com.mlmvpn.scanner.cloud.GoogleSyncManager.autoSync(context)
                    }
                    syncBannerMessage = when {
                        syncedCount > 0 && skippedCount == 0 ->
                            if (isFa) "✅ حجم و روزهای $syncedCount حساب مستقیماً از سایت TunnelBear بروزرسانی شد."
                            else "✅ Synced quota & reset days for $syncedCount account(s) from TunnelBear site."
                        syncedCount > 0 ->
                            if (isFa) "✅ $syncedCount حساب بروزرسانی شد ($skippedCount مورد رد شد)."
                            else "✅ Synced $syncedCount account(s) ($skippedCount skipped)."
                        else ->
                            if (isFa) "⚠️ همگام‌سازی کامل نشد؛ مقادیر قبلی حفظ شدند."
                            else "⚠️ Sync did not complete; existing values were kept."
                    }
                },
                onDismiss = {
                    webSyncTargets = emptyList()
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun OpenVpnServerCompactRow(
    p: Profile,
    isFa: Boolean,
    picked: Boolean,
    picking: Boolean,
    isCurrent: Boolean,
    isConnected: Boolean,
    isTesting: Boolean,
    transportMode: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTestOne: () -> Unit,
    onRename: () -> Unit
) {
    val place = OpenVpnPlaces.of(p, isFa)
    val protocolTag = ProfileRuntime.resolveDisplayProtocol(p, transportMode)
    val isTcp = protocolTag == "TCP"
    val ms = p.probe?.millis
    val connectedCardBg = Color(0xFF132E24)
    val connectedCardBorder = Good.copy(alpha = 0.8f)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = if (isConnected) connectedCardBg else if (picked) Color(0xFF1E2F4D) else if (isCurrent) Card2 else CardBg,
        border = BorderStroke(1.dp, if (isConnected) connectedCardBorder else if (isCurrent || picked) Cyan.copy(alpha = 0.6f) else CardBorder)
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (picking) {
                    Checkbox(checked = picked, onCheckedChange = { onClick() }, modifier = Modifier.size(20.dp))
                } else {
                    Text(
                        if (p.favorite) "★" else "☆",
                        color = Amber,
                        fontSize = 17.sp,
                        modifier = Modifier.clickable { onToggleFavorite() }.padding(2.dp)
                    )
                }
                Text(place.flag, fontSize = 18.sp)
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = place.name,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isConnected) Box(Modifier.size(7.dp).background(Good, CircleShape))
                        else if (isCurrent) Box(Modifier.size(6.dp).background(Cyan, CircleShape))
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val protoTint = if (isTcp) Cyan else Amber
                Surface(shape = RoundedCornerShape(6.dp), color = protoTint.copy(alpha = 0.13f), border = BorderStroke(1.dp, protoTint.copy(alpha = 0.42f))) {
                    Text(protocolTag, color = protoTint, fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                }
                val pingStr = when {
                    isTesting -> "…"
                    ms != null -> "$ms ms"
                    else -> "—"
                }
                val pingColor = when {
                    ms == null -> Muted
                    ms < 120 -> Good
                    ms < 250 -> Amber
                    else -> Bad
                }
                Surface(shape = RoundedCornerShape(7.dp), color = pingColor.copy(alpha = 0.14f), border = BorderStroke(1.dp, pingColor.copy(alpha = 0.4f))) {
                    Text(pingStr, color = pingColor, fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                }
                if (!picking) {
                    Surface(
                        onClick = { if (!isTesting) onTestOne() },
                        shape = RoundedCornerShape(8.dp),
                        color = Cyan.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, Cyan.copy(alpha = 0.35f)),
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isTesting) CircularProgressIndicator(modifier = Modifier.size(12.dp), color = Cyan, strokeWidth = 1.5.dp)
                            else Text("⚡", fontSize = 12.sp, color = Cyan)
                        }
                    }
                    Surface(
                        onClick = onRename,
                        shape = RoundedCornerShape(8.dp),
                        color = SubCardBg,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("✎", color = Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TunnelBearDrawerContent(
    isFa: Boolean,
    active: Boolean,
    connected: Boolean,
    accountsCount: Int,
    activeAccount: Account?,
    transportMode: String,
    multiHopEnabled: Boolean,
    useSmartTile: Boolean,
    onOpenAccounts: () -> Unit,
    onOpenTransport: () -> Unit,
    onOpenMultiHop: () -> Unit,
    onOpenTile: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDataUsage: () -> Unit,
    onOpenLinkedSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = CardBg,
            border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.size(44.dp).clip(CircleShape)
                        .background(Amber.copy(alpha = 0.16f))
                        .border(1.5.dp, Amber.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    TunnelBearBrandIcon(modifier = Modifier.size(28.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("TunnelBear VPN", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    Text(
                        text = activeAccount?.displayName ?: (if (isFa) "تنظیمات اختصاصی تانل‌بر" else "Dedicated TunnelBear"),
                        color = if (connected) Good else Muted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (active) {
                    Badge(if (connected) (if (isFa) "متصل" else "On") else "...", if (connected) Good else Amber)
                }
            }
        }

        val items = listOf(
            Triple("👤", if (isFa) "حساب‌های TunnelBear" else "TunnelBear Accounts", if (isFa) "$accountsCount حساب" else "$accountsCount acct") to onOpenAccounts,
            Triple("⚡", if (isFa) "پروتکل و پایداری" else "Protocol & Stability", transportMode.uppercase()) to onOpenTransport,
            Triple("🔀", stringResource(R.string.multi_hop_title), if (multiHopEnabled) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off")) to onOpenMultiHop,
            Triple("🐻", stringResource(R.string.smart_tile_title), if (useSmartTile) (if (isFa) "هوشمند" else "Smart") else (if (isFa) "دستی" else "Manual")) to onOpenTile,
            Triple("📜", stringResource(R.string.history_card_title), if (isFa) "گزارش" else "Logs") to onOpenHistory,
            Triple("📊", stringResource(R.string.data_usage_details_title), if (isFa) "آمار" else "Stats") to onOpenDataUsage,
            Triple("🔗", if (isFa) "تنظیمات اصلی همگام" else "Linked Global Settings", if (isFa) "سراسری" else "Synced") to onOpenLinkedSettings
        )

        items.forEach { (meta, action) ->
            Surface(
                onClick = action,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Card2,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        Text(meta.first, fontSize = 18.sp)
                        Text(meta.second, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Badge(meta.third, Cyan)
                }
            }
        }
    }
}

@Composable
private fun TunnelBearAccountsPage(
    isFa: Boolean,
    accounts: List<Account>,
    activeAccount: Account?,
    autoSwitch: Boolean,
    locked: Boolean,
    lockedAccountId: String?,
    syncingAll: Boolean,
    syncingAccountId: String?,
    syncBannerMessage: String?,
    onBack: () -> Unit,
    onAddAccount: () -> Unit,
    onWebSignUp: () -> Unit,
    onWebLogin: () -> Unit,
    onSyncAll: () -> Unit,
    onSyncAccount: (Account) -> Unit,
    onAutoSyncNeeded: () -> Unit,
    onSelect: (Account) -> Unit,
    onRetry: (Account) -> Unit,
    onDelete: (Account) -> Unit,
    onEditQuota: (Account) -> Unit,
    onResetQuota: (Account) -> Unit,
    onToggleAutoSwitch: (Boolean) -> Unit
) {
    LaunchedEffect(accounts.size) {
        val nowSync = System.currentTimeMillis()
        if (accounts.any { it.lastSyncedAt == null || nowSync - it.lastSyncedAt > 60_000L }) {
            onAutoSyncNeeded()
        }
    }

    Scaffold(
        topBar = {
            Surface(modifier = Modifier.fillMaxWidth().height(56.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder)) {
                Row(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("←", fontSize = 26.sp, color = TextPrimary, modifier = Modifier.clickable { onBack() }.padding(10.dp))
                    Text(stringResource(R.string.tb_accounts), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    FeatureInfoButton(
                        title = stringResource(R.string.help_title_accounts),
                        description = stringResource(R.string.help_desc_accounts)
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Add / Sign Up directly via official TunnelBear Website
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = CardBg,
                border = BorderStroke(1.dp, Amber.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("🌐", fontSize = 18.sp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isFa) "افزودن از سایت رسمی TunnelBear" else "Add via Official TunnelBear Site",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = if (isFa) "در سایت ثبت‌نام یا وارد شوید تا حساب، حجم و تاریخ ریست ماهانه به‌طور خودکار اینجا اضافه شود."
                                else "Sign up or log in on tunnelbear.com to automatically add your account, quota, and monthly reset.",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onWebSignUp,
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text(
                                text = if (isFa) "✨ ثبت‌نام در سایت" else "✨ Sign Up on Site",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onWebLogin,
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text(
                                text = if (isFa) "🔑 ورود به سایت" else "🔑 Log In on Site",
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

            // 2. Automatic Website Quota & Monthly Reset Sync Bar
            if (accounts.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.35f))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = if (isFa) "همگام‌سازی خودکار با سایت" else "Auto-Sync with Website",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = if (isFa) "حجم مصرف‌شده و روزهای باقی‌مانده تا ریست ماهانه هنگام اتصال/قطع VPN و از اینجا از سایت بروز می‌شود."
                                    else "Consumed data & monthly reset days sync automatically from tunnelbear.com on connect/disconnect.",
                                    color = Muted,
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = onSyncAll,
                                enabled = !syncingAll,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Cyan.copy(alpha = 0.18f), contentColor = Cyan),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                if (syncingAll) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Cyan, strokeWidth = 1.8.dp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = if (syncingAll) (if (isFa) "در حال بروزرسانی…" else "Syncing…")
                                    else (if (isFa) "🔄 بروزرسانی الان" else "🔄 Sync Now"),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (!syncBannerMessage.isNullOrBlank()) {
                            Text(
                                text = syncBannerMessage,
                                color = if (syncBannerMessage.startsWith("✅")) Good else Amber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else if (!syncBannerMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Text(
                        text = syncBannerMessage,
                        color = if (syncBannerMessage.startsWith("✅")) Good else Amber,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // 3. Accounts List (with manual '+' Add & Edit kept intact)
            AccountSection(stringResource(R.string.tb_accounts), accounts.size, onAdd = onAddAccount) {
                if (accounts.isEmpty()) {
                    Text(stringResource(R.string.account_required), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                }
                accounts.forEach { a ->
                    AccountRow(
                        a = a,
                        active = a.id == activeAccount?.id,
                        locked = locked && lockedAccountId == a.id,
                        onSelect = if (locked) null else ({ onSelect(a) }),
                        onRetry = { onRetry(a) },
                        onDelete = { onDelete(a) },
                        onEditQuota = { onEditQuota(a) },
                        onResetQuota = { onResetQuota(a) },
                        onSyncWeb = { onSyncAccount(a) },
                        syncing = syncingAccountId == a.id
                    )
                }
                if (accounts.size > 1) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(stringResource(R.string.auto_switch), fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.auto_switch_desc), color = Muted, fontSize = 11.sp)
                        }
                        Switch(
                            checked = autoSwitch,
                            onCheckedChange = onToggleAutoSwitch,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Cyan, uncheckedThumbColor = Muted, uncheckedTrackColor = SubCardBg, uncheckedBorderColor = CardBorder)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScopedLinkedSettingsPage(
    title: String,
    isFa: Boolean,
    onBack: () -> Unit,
    onOpenGlobalSettings: () -> Unit
) {
    val killSwitch by VpnPrefs.killSwitch.collectAsState()
    val mtuMode by VpnPrefs.mtuMode.collectAsState()
    val activeMtu by VpnPrefs.activeMtu.collectAsState()
    val perApp by VpnPrefs.perAppEnabled.collectAsState()
    val bypassIr by VpnPrefs.bypassIranianWebsites.collectAsState()
    val bypassLan by VpnPrefs.bypassLan.collectAsState()
    val leakProtect by VpnPrefs.leakProtection.collectAsState()
    val blockIpv6 by VpnPrefs.blockIpv6.collectAsState()
    val stealthAntiDpi by VpnPrefs.stealthAntiDpi.collectAsState()
    val dnsCfg by DnsStore.config.collectAsState()

    Scaffold(
        topBar = {
            Surface(modifier = Modifier.fillMaxWidth().height(56.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder)) {
                Row(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("←", fontSize = 26.sp, color = TextPrimary, modifier = Modifier.clickable { onBack() }.padding(10.dp))
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    FeatureInfoButton(
                        title = if (isFa) "تنظیمات همگام‌سازی‌شده سراسری" else "Synced Global Settings",
                        description = if (isFa) "این گزینه‌ها از بخش «تنظیمات» صفحه اصلی خوانده می‌شوند و به‌طور خودکار روی TunnelBear، Mozilla VPN و URnetwork اعمال می‌شوند تا نیازی به تنظیم تکراری نداشته باشید." else "Inherited from Host Global Settings and enforced consistently across TunnelBear, Mozilla VPN, and URnetwork."
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Cyan.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, Cyan.copy(alpha = 0.4f))
            ) {
                Text(
                    text = if (isFa) "تمامی این تنظیمات از بخش «تنظیمات کلی برنامه» خوانده شده و به‌صورت یکسان روی این VPN و بقیه VPNها اعمال می‌شوند."
                    else "All settings below are inherited from Global Main Settings and enforced uniformly across every VPN.",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }

            val rows = listOf(
                Triple("🚀", if (isFa) "MTU فعال" else "Active MTU", "${activeMtu ?: 1364} (${mtuMode.uppercase()})"),
                Triple("⚠️", stringResource(R.string.kill_switch), if (killSwitch) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off")),
                Triple("🔀", stringResource(R.string.split_tunneling), if (perApp || bypassIr) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off")),
                Triple("🏠", stringResource(R.string.lan_bypass_title), if (bypassLan) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off")),
                Triple("🛡️", stringResource(R.string.leak_protect_title), if (leakProtect && blockIpv6) (if (isFa) "قفل کامل" else "Full Lock") else (if (isFa) "سفارشی" else "Custom")),
                Triple("🥷", stringResource(R.string.stealth_security_title), if (stealthAntiDpi) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off")),
                Triple("🌐", stringResource(R.string.dns_changer_title), dnsCfg.mode.name)
            )
            rows.forEach { (icon, label, value) ->
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = Card2, border = BorderStroke(1.dp, CardBorder)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(icon, fontSize = 18.sp)
                            Text(label, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        Badge(value, Cyan)
                    }
                }
            }

            Button(
                onClick = onOpenGlobalSettings,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
            ) {
                Text(
                    text = if (isFa) "⚙️ ویرایش در تنظیمات کلی برنامه" else "⚙️ Edit in Global Main Settings",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
