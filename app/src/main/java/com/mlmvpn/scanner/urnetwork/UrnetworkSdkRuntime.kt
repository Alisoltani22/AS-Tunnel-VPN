package com.mlmvpn.scanner.urnetwork

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import com.bringyour.sdk.AccountPointsResult
import com.bringyour.sdk.Api
import com.bringyour.sdk.AuthCodeLoginArgs
import com.bringyour.sdk.AuthCodeLoginCallback
import com.bringyour.sdk.AuthCodeLoginResult
import com.bringyour.sdk.AuthLoginWithPasswordArgs
import com.bringyour.sdk.AuthLoginWithPasswordCallback
import com.bringyour.sdk.AuthLoginWithPasswordResult
import com.bringyour.sdk.AuthNetworkClientArgs
import com.bringyour.sdk.AuthVerifyArgs
import com.bringyour.sdk.AuthVerifyCallback
import com.bringyour.sdk.AuthVerifyResult
import com.bringyour.sdk.AuthVerifySendArgs
import com.bringyour.sdk.AuthVerifySendCallback
import com.bringyour.sdk.AuthVerifySendResult
import com.bringyour.sdk.ByJwt
import com.bringyour.sdk.ConnectChangeListener
import com.bringyour.sdk.ConnectLocation
import com.bringyour.sdk.ConnectLocationId
import com.bringyour.sdk.ConnectLocationList
import com.bringyour.sdk.ConnectViewController
import com.bringyour.sdk.ConnectionStatusListener
import com.bringyour.sdk.CreateApiKeyArgs
import com.bringyour.sdk.CreateApiKeyCallback
import com.bringyour.sdk.CreateApiKeyResult
import com.bringyour.sdk.DeleteApiKeyArgs
import com.bringyour.sdk.DeleteApiKeyCallback
import com.bringyour.sdk.DeleteApiKeyResult
import com.bringyour.sdk.DeviceLocal
import com.bringyour.sdk.FilteredLocations
import com.bringyour.sdk.FilteredLocationsListener
import com.bringyour.sdk.FindLocationsArgs
import com.bringyour.sdk.FindLocationsCallback
import com.bringyour.sdk.FindLocationsResult
import com.bringyour.sdk.GetAccountPointsCallback
import com.bringyour.sdk.GetNetworkReferralCodeCallback
import com.bringyour.sdk.GetNetworkReferralCodeResult
import com.bringyour.sdk.GetNetworkSessionsCallback
import com.bringyour.sdk.GridListener
import com.bringyour.sdk.IoLoop
import com.bringyour.sdk.IoLoopDoneCallback
import com.bringyour.sdk.ListApiKeysCallback
import com.bringyour.sdk.ListApiKeysResult
import com.bringyour.sdk.LocalState
import com.bringyour.sdk.LocationsViewController
import com.bringyour.sdk.NetworkCreateArgs
import com.bringyour.sdk.NetworkCreateCallback
import com.bringyour.sdk.NetworkCreateResult
import com.bringyour.sdk.NetworkSessionsResult
import com.bringyour.sdk.NetworkSpace
import com.bringyour.sdk.NetworkSpaceManager
import com.bringyour.sdk.NetworkUserListener
import com.bringyour.sdk.NetworkUserViewController
import com.bringyour.sdk.PerformanceProfile
import com.bringyour.sdk.RedeemBalanceCodeArgs
import com.bringyour.sdk.RedeemBalanceCodeCallback
import com.bringyour.sdk.RedeemBalanceCodeResult
import com.bringyour.sdk.Sdk
import com.bringyour.sdk.SelectedLocationListener
import com.bringyour.sdk.SessionSignOutCallback
import com.bringyour.sdk.SessionSignOutResult
import com.bringyour.sdk.StringList
import com.bringyour.sdk.Sub
import com.bringyour.sdk.SubscriptionBalanceChangeListener
import com.bringyour.sdk.SubscriptionBalanceViewController
import com.bringyour.sdk.UpgradeGuestArgs
import com.bringyour.sdk.UpgradeGuestCallback
import com.bringyour.sdk.UpgradeGuestResult
import com.bringyour.sdk.WindowStatusChangeListener
import go.Seq
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * URnetwork Go SDK runtime. MUST ONLY be touched inside the `:urnetwork` process.
 */
internal object UrnetworkSdkRuntime {
    private const val TAG = "UrnetworkRuntime"
    private const val MEMORY_TARGET_BYTES = 64L * 1024L * 1024L

    interface Listener {
        fun onStatusChanged(snapshot: UrnetworkStatusSnapshot)
        fun onLocationsChanged(locations: List<UrnetworkLocation>)
        fun onApiKeysChanged(keys: List<UrnetworkApiKeyItem>)
        fun onAccountsChanged(accounts: List<UrnetworkSavedAccountSummary>)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = ConcurrentHashMap.newKeySet<Listener>()

    @Volatile private var appContext: Context? = null
    @Volatile private var initialized = false
    @Volatile private var coreError: String = ""
    @Volatile private var accountStore: UrnetworkAccountStore? = null

    @Volatile private var networkSpaceManager: NetworkSpaceManager? = null
    @Volatile private var networkSpace: NetworkSpace? = null
    @Volatile private var localState: LocalState? = null
    @Volatile private var api: Api? = null

    @Volatile var deviceLocal: DeviceLocal? = null
        private set
    @Volatile private var connectVc: ConnectViewController? = null
    @Volatile private var locationsVc: LocationsViewController? = null
    @Volatile private var balanceVc: SubscriptionBalanceViewController? = null
    @Volatile private var networkUserVc: NetworkUserViewController? = null
    private val subHandles = mutableListOf<Sub>()

    @Volatile var serviceRunning: Boolean = false
    @Volatile var lastTunnelConfig: UrnetworkTunnelConfig = UrnetworkTunnelConfig()
        private set
    @Volatile private var selectedLocation: UrnetworkLocation? = null
    @Volatile private var selectedBestAvailable: Boolean = true
    @Volatile private var cachedLocations: List<UrnetworkLocation> = emptyList()
    @Volatile private var cachedApiKeys: List<UrnetworkApiKeyItem> = emptyList()

    @Volatile private var parsedJwt: ByJwt? = null
    @Volatile private var pendingVerifyUserAuth: String = ""
    @Volatile private var cachedVerified: Boolean = false
    @Volatile private var cachedUserAuth: String = ""
    @Volatile private var cachedPoints: Double = 0.0
    @Volatile private var cachedReferralCode: String = ""
    @Volatile private var cachedTotalReferrals: Long = 0L
    @Volatile private var cachedBonusGib: Long = 0L
    @Volatile private var cachedSessionsCount: Int = 0
    @Volatile private var cachedVlessError: String = ""
    @Volatile private var cachedLastError: String = ""
    @Volatile private var cachedExitIp: String = ""
    @Volatile private var cachedExitCountryCode: String = ""
    @Volatile private var cachedExitCountryName: String = ""
    @Volatile private var cachedExitCity: String = ""
    @Volatile private var cachedExitIsp: String = ""
    @Volatile private var configuredTransportMode: String = Sdk.TransportModeAuto
    @Volatile private var runtimeTransportMode: String = Sdk.TransportModeAuto
    @Volatile private var configuredIpFamilyPolicy: Long = Sdk.IpFamilyPolicyAuto

    @Volatile private var statusTickerJob: Job? = null

    fun addListener(l: Listener) {
        listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    @Synchronized
    fun ensureInitialized(context: Context): Boolean {
        val app = context.applicationContext
        appContext = app
        if (initialized && networkSpace != null && api != null) {
            return true
        }
        return try {
            Seq.setContext(app)
            runCatching { Sdk.setMemoryLimit(MEMORY_TARGET_BYTES) }
            updateNetworkCountryCode(app)
            val versionName = runCatching {
                app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1.0.0"
            }.getOrDefault("1.0.0")
            runCatching { Sdk.setVersion(versionName) }

            val storageDir = File(app.filesDir, "urnetwork").apply { mkdirs() }
            runCatching { Sdk.setLogDir(File(storageDir, "logs").apply { mkdirs() }.absolutePath) }
            val store = UrnetworkAccountStore(storageDir)
            accountStore = store

            val nsm = Sdk.newNetworkSpaceManagerWithApiAlt(storageDir.absolutePath, true)
            val defaultKey = Sdk.newNetworkSpaceKey("ur.network", "main")
            val ns = nsm.activeNetworkSpace
                ?: nsm.getNetworkSpace(defaultKey)
                ?: nsm.updateNetworkSpace(defaultKey) { values ->
                    values.migrationHostName = "bringyour.com"
                }
                ?: error("Failed to initialize URnetwork NetworkSpace")
            if (nsm.activeNetworkSpace == null) {
                runCatching { nsm.setActiveNetworkSpace(ns) }
            }
            val ls = ns.asyncLocalState?.localState ?: error("LocalState unavailable")
            val apiObj = ns.api ?: error("API client unavailable")

            networkSpaceManager = nsm
            networkSpace = ns
            localState = ls
            api = apiObj
            coreError = ""
            initialized = true

            val savedSettings = store.loadSettings()
            applyPersistedSettingsToSpaceAndStateLocked(ns, ls, savedSettings)

            var byJwt = ls.byJwt.orEmpty()
            var savedClientJwt = ""
            if (byJwt.isBlank()) {
                val activeSaved = store.getActiveAccount()
                if (activeSaved != null && activeSaved.byJwt.isNotBlank()) {
                    byJwt = activeSaved.byJwt
                    savedClientJwt = activeSaved.byClientJwt
                }
            }
            if (byJwt.isNotBlank()) {
                attachDeviceLocalLocked(app, ns, ls, apiObj, byJwt, savedClientJwt)
            } else {
                refreshPublicLocationsAsync()
            }
            startStatusTicker()
            notifyAccounts()
            notifyStatus()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed initializing URnetwork SDK", t)
            coreError = t.message ?: "URnetwork SDK init error"
            initialized = false
            notifyStatus()
            false
        }
    }

    private fun applyPersistedSettingsToSpaceAndStateLocked(
        ns: NetworkSpace,
        ls: LocalState,
        s: UrnetworkPersistedSettings
    ) {
        configuredTransportMode = s.transportMode
        runtimeTransportMode = s.transportMode
        configuredIpFamilyPolicy = s.ipFamilyPolicy

        val prof = PerformanceProfile().apply {
            windowType = s.windowType
            allowDirect = s.allowDirect
            postQuantumEncryption = s.postQuantum
        }
        runCatching { ls.setPerformanceProfile(prof) }
        runCatching { ls.setProvideControlMode(s.provideControlMode) }
        runCatching { ls.setProvideNetworkMode(s.provideNetworkMode) }
        val provideModeId = if (s.provideControlMode == Sdk.ProvideControlModeNever) Sdk.ProvideModeNone else Sdk.ProvideModePublic
        runCatching { ls.setProvideMode(provideModeId) }

        val ts = Sdk.transportSettingsWithMode(Sdk.defaultTransportSettings(), s.transportMode)
        runCatching { ls.setTransportSettings(ts) }

        applyEffectiveIpFamilyLocked(s.ipFamilyPolicy, ns, ls, null)

        if (s.vlessEnabled && s.vlessLink.isNotBlank()) {
            val parsed = Sdk.parseVlessLink(s.vlessLink.trim())
            if (parsed.error.isNullOrBlank() && parsed.settings != null) {
                val vSettings = parsed.settings.apply { enabled = true }
                if (Sdk.validateVlessSettings(vSettings).isNullOrBlank()) {
                    runCatching { ns.setVlessSettings(vSettings) }
                }
            }
        } else {
            runCatching {
                ns.vlessSettings?.let { cur ->
                    if (cur.enabled) {
                        cur.enabled = false
                        ns.setVlessSettings(cur)
                    }
                }
            }
        }

        if (s.controlDohSet) {
            val sl = StringList()
            s.controlDohUrls.forEach { sl.add(it) }
            runCatching { ns.setControlDohUrls(sl) }
        }
    }

    fun updateNetworkCountryCode(context: Context? = appContext) {
        val ctx = context ?: return
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val code = tm?.networkCountryIso?.trim()?.lowercase(Locale.US)
        if (!code.isNullOrEmpty() && code.length == 2) {
            runCatching { Sdk.setNetworkCountryCode(code) }
        }
    }

    private fun effectiveIpFamilyPolicy(userPolicy: Long): Long =
        userPolicy.coerceIn(0L, 2L)

    private fun applyEffectiveIpFamilyLocked(
        userPolicy: Long,
        ns: NetworkSpace?,
        ls: LocalState?,
        dev: DeviceLocal?
    ) {
        val effective = effectiveIpFamilyPolicy(userPolicy)
        runCatching { Sdk.setControlIpFamilyPolicy(effective) }
        runCatching { ns?.setControlIpFamilyPolicy(effective) }
        runCatching { ls?.setControlIpFamilyPolicy(effective) }
        runCatching { dev?.setControlIpFamilyPolicy(effective) }
    }

    private fun attachDeviceLocalLocked(
        app: Context,
        ns: NetworkSpace,
        ls: LocalState,
        apiObj: Api,
        byJwt: String,
        preferredClientJwt: String = ""
    ) {
        runCatching { ls.setByJwt(byJwt) }
        runCatching { apiObj.setByJwt(byJwt) }
        runCatching { apiObj.setNetworkCredentialStore(ls) }
        parsedJwt = runCatching { ls.parseByJwt() }.getOrNull()

        val instanceId = runCatching { ls.instanceId }.getOrNull()
            ?: Sdk.newId().also { newId -> runCatching { ls.setInstanceId(newId) } }

        var clientJwt = preferredClientJwt.trim().ifBlank {
            runCatching {
                ls.selectClientJwtForInstance(byJwt, instanceId)
            }.getOrNull().orEmpty()
        }
        if (clientJwt.isBlank()) {
            // Only fall back to ls.byClientJwt if it belongs to the same active account
            val savedByJwt = accountStore?.getActiveAccount()?.byJwt.orEmpty()
            if (savedByJwt.isBlank() || savedByJwt == byJwt) {
                clientJwt = runCatching { ls.byClientJwt }.getOrNull().orEmpty()
            }
        }

        if (clientJwt.isBlank()) {
            val args = AuthNetworkClientArgs().apply {
                deviceDescription = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                deviceSpec = "android-${Build.VERSION.SDK_INT}"
                timeZone = TimeZone.getDefault().id
                locale = Locale.getDefault().toLanguageTag()
            }
            val authRes = runCatching { apiObj.authNetworkClientSync(args) }.getOrNull()
            val errMsg = authRes?.error?.message.orEmpty()
            if (errMsg.isNotBlank()) {
                cachedLastError = errMsg
            }
            clientJwt = authRes?.byClientJwt.orEmpty()
        }

        if (clientJwt.isNotBlank()) {
            runCatching { ls.setByClientJwt(clientJwt) }
            runCatching { ls.setByClientJwtForInstance(clientJwt, instanceId) }
        }

        if (clientJwt.isBlank()) {
            Log.w(TAG, "No byClientJwt yet; deferring DeviceLocal attach")
            return
        }

        closeControllersLocked()

        val versionName = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")

        val keyMaterial = runCatching { ls.readDeviceLocalKeyMaterial()?.keyMaterial }.getOrNull()
        val dev = Sdk.newDeviceLocalWithMemoryTarget(
            ns,
            clientJwt,
            "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            "android-${Build.VERSION.SDK_INT}",
            versionName,
            instanceId,
            false,
            keyMaterial,
            MEMORY_TARGET_BYTES
        )
        runCatching { dev.setAutoSave(true) }
        runCatching {
            dev.keyMaterial?.let { km -> ls.setDeviceLocalKeyMaterial(km) }
        }
        runCatching { dev.initProvideSecretKeys() }
        runCatching { dev.load() }

        deviceLocal = dev
        val savedSettings = accountStore?.loadSettings() ?: UrnetworkPersistedSettings()
        val prof = PerformanceProfile().apply {
            windowType = savedSettings.windowType
            allowDirect = savedSettings.allowDirect
            postQuantumEncryption = savedSettings.postQuantum
        }
        runCatching { dev.setPerformanceProfile(prof) }
        runCatching { dev.setProvideControlMode(savedSettings.provideControlMode) }
        runCatching { dev.setProvideNetworkMode(savedSettings.provideNetworkMode) }
        val provideModeId = if (savedSettings.provideControlMode == Sdk.ProvideControlModeNever) Sdk.ProvideModeNone else Sdk.ProvideModePublic
        runCatching { dev.setProvideMode(provideModeId) }

        configuredTransportMode = savedSettings.transportMode
        runtimeTransportMode = savedSettings.transportMode
        val ts = Sdk.transportSettingsWithMode(Sdk.defaultTransportSettings(), runtimeTransportMode)
        runCatching { dev.setTransportSettings(ts) }

        configuredIpFamilyPolicy = savedSettings.ipFamilyPolicy
        applyEffectiveIpFamilyLocked(configuredIpFamilyPolicy, ns, ls, dev)
        applyTunnelConfigToDevice(dev, lastTunnelConfig)

        val jwtSnapshot = parsedJwt
        accountStore?.upsertAccount(
            networkId = jwtSnapshot?.networkId?.string().orEmpty(),
            networkName = jwtSnapshot?.networkName.orEmpty(),
            userAuth = cachedUserAuth,
            isGuest = jwtSnapshot?.guestMode ?: false,
            isPro = jwtSnapshot?.pro ?: false,
            verified = cachedVerified,
            byJwt = byJwt,
            byClientJwt = clientJwt,
            makeActive = true
        )

        val cvc = dev.openConnectViewController()
        val lvc = dev.openLocationsViewController()
        val bvc = dev.openSubscriptionBalanceViewController()
        val nvc = dev.openNetworkUserViewController()

        connectVc = cvc
        locationsVc = lvc
        balanceVc = bvc
        networkUserVc = nvc

        subHandles += cvc.addConnectionStatusListener(ConnectionStatusListener {
            notifyStatus()
        })
        subHandles += cvc.addGridListener(GridListener {
            notifyStatus()
        })
        subHandles += cvc.addSelectedLocationListener(SelectedLocationListener { _ ->
            syncSelectedLocationFromSdk()
            notifyStatus()
        })
        subHandles += dev.addWindowStatusChangeListener(WindowStatusChangeListener { _ ->
            notifyStatus()
        })
        subHandles += dev.addConnectChangeListener(ConnectChangeListener {
            notifyStatus()
        })
        subHandles += lvc.addFilteredLocationsListener(FilteredLocationsListener { filtered, _ ->
            mergeFilteredLocations(filtered)
        })
        subHandles += bvc.addSubscriptionBalanceChangeListener(SubscriptionBalanceChangeListener {
            if (bvc.isLoaded) {
                accountStore?.updateActiveMetadata(
                    isGuest = bvc.isGuest,
                    isPro = bvc.isPro,
                    availableBytes = bvc.availableByteCount,
                    usedBytes = bvc.usedBalanceByteCount,
                    startBytes = bvc.startBalanceByteCount
                )
                notifyAccounts()
            }
            notifyStatus()
        })
        subHandles += nvc.addNetworkUserListener(NetworkUserListener {
            nvc.networkUser?.let { nu ->
                cachedUserAuth = nu.userAuth.orEmpty()
                cachedVerified = nu.verified
                accountStore?.updateActiveMetadata(
                    userAuth = cachedUserAuth,
                    verified = cachedVerified
                )
                notifyAccounts()
            }
            notifyStatus()
        })

        runCatching { cvc.start() }
        runCatching { lvc.start() }
        runCatching { bvc.start() }
        runCatching { nvc.start() }
        runCatching { bvc.refresh() }
        runCatching { nvc.fetchNetworkUser() }

        syncSelectedLocationFromSdk()
        refreshAccountMetadataAsync()
        refreshPublicLocationsAsync()
        notifyAccounts()
    }

    private fun closeControllersLocked() {
        subHandles.forEach { runCatching { it.close() } }
        subHandles.clear()
        val dev = deviceLocal
        connectVc?.let { vc ->
            runCatching { vc.stop() }
            runCatching { dev?.closeConnectViewController(vc) ?: vc.close() }
        }
        locationsVc?.let { vc ->
            runCatching { vc.stop() }
            runCatching { dev?.closeLocationsViewController(vc) ?: vc.close() }
        }
        balanceVc?.let { vc ->
            runCatching { vc.stop() }
            runCatching { vc.close() }
        }
        networkUserVc?.let { vc ->
            runCatching { vc.stop() }
            runCatching { vc.close() }
        }
        connectVc = null
        locationsVc = null
        balanceVc = null
        networkUserVc = null
        dev?.let {
            runCatching { it.cancel() }
            runCatching { it.close() }
        }
        deviceLocal = null
    }

    private fun startStatusTicker() {
        if (statusTickerJob?.isActive == true) return
        statusTickerJob = scope.launch {
            while (true) {
                if (serviceRunning) {
                    notifyStatus()
                    delay(1_000L)
                } else {
                    delay(3_000L)
                }
            }
        }
    }

    fun applyTunnelConfig(cfg: UrnetworkTunnelConfig) {
        lastTunnelConfig = cfg
        val dev = deviceLocal
        if (dev != null) {
            applyTunnelConfigToDevice(dev, cfg)
        }
        applyEffectiveIpFamilyLocked(configuredIpFamilyPolicy, networkSpace, localState, dev)
        runCatching { localState?.setRouteLocal(!cfg.killSwitch) }
    }

    private fun applyTunnelConfigToDevice(dev: DeviceLocal, cfg: UrnetworkTunnelConfig) {
        // Match official DeviceManager/MainService: let SDK manage UpgradeMux DNS natively.
        // Only apply kill-switch (routeLocal / vpnInterfaceWhileOffline) safely.
        runCatching { dev.setRouteLocal(!cfg.killSwitch) }
        runCatching { dev.setVpnInterfaceWhileOffline(cfg.killSwitch) }
    }

    fun refreshAll() {
        val app = appContext ?: return
        if (!ensureInitialized(app)) return
        scope.launch {
            runCatching { balanceVc?.refresh() }
            runCatching { networkUserVc?.fetchNetworkUser() }
            refreshAccountMetadataAsync()
            refreshPublicLocationsSync()
            listApiKeysInternal()
            notifyStatus()
        }
    }

    fun refreshBalanceOnly() {
        scope.launch {
            runCatching { balanceVc?.refresh() }
            refreshAccountMetadataAsync()
            notifyStatus()
        }
    }

    private fun refreshAccountMetadataAsync() {
        val apiObj = api ?: return
        if (localState?.byJwt.isNullOrBlank()) return
        scope.launch {
            runCatching {
                val pts = suspendApi<AccountPointsResult> { cb -> apiObj.getAccountPoints(GetAccountPointsCallback { r, _ -> cb(r) }) }
                val list = pts?.accountPoints
                if (list != null) {
                    var totalNano = 0L
                    for (i in 0 until list.len()) {
                        totalNano += list.get(i).pointValue
                    }
                    cachedPoints = Sdk.nanoPointsToPoints(totalNano)
                }
            }
            runCatching {
                val ref = suspendApi<GetNetworkReferralCodeResult> { cb ->
                    apiObj.getNetworkReferralCode(GetNetworkReferralCodeCallback { r, _ -> cb(r) })
                }
                if (ref != null && ref.error == null) {
                    cachedReferralCode = ref.referralCode.orEmpty()
                    cachedTotalReferrals = ref.totalReferrals
                    cachedBonusGib = ref.bonusGibPerDay()
                }
            }
            runCatching {
                val sess = suspendApi<NetworkSessionsResult> { cb ->
                    apiObj.getNetworkSessions(GetNetworkSessionsCallback { r, _ -> cb(r) })
                }
                if (sess?.sessions != null) {
                    cachedSessionsCount = sess.sessions.len().toInt()
                }
            }
            notifyStatus()
        }
    }

    fun refreshLocationsOnly() {
        val app = appContext ?: return
        if (!ensureInitialized(app)) return
        refreshPublicLocationsAsync()
    }

    private fun refreshPublicLocationsAsync() {
        scope.launch { refreshPublicLocationsSync() }
    }

    private suspend fun refreshPublicLocationsSync() {
        val apiObj = api ?: return
        val fromVc = locationsVc?.filteredLocations
        val list = mutableListOf<UrnetworkLocation>()
        if (fromVc != null) {
            list += convertFilteredLocations(fromVc)
        }
        val res = withTimeoutOrNull(8_000L) {
            suspendApi<FindLocationsResult> { cb ->
                apiObj.findLocations(FindLocationsArgs(), FindLocationsCallback { r, _ -> cb(r) })
            }
        }
        if (res != null) {
            val filtered = Sdk.getFilteredLocationsFromResult(res, "")
            if (filtered != null) {
                val converted = convertFilteredLocations(filtered)
                if (converted.isNotEmpty()) {
                    val merged = LinkedHashMap<String, UrnetworkLocation>()
                    for (item in list) merged[item.id] = item
                    for (item in converted) merged[item.id] = item
                    list.clear()
                    list.addAll(merged.values)
                }
            }
        }
        if (list.isNotEmpty()) {
            cachedLocations = list
            notifyLocations()
        }
    }

    private fun mergeFilteredLocations(filtered: FilteredLocations?) {
        if (filtered == null) return
        val converted = convertFilteredLocations(filtered)
        if (converted.isEmpty()) return
        cachedLocations = converted
        notifyLocations()
    }

    private fun convertFilteredLocations(filtered: FilteredLocations): List<UrnetworkLocation> {
        val seen = LinkedHashMap<String, UrnetworkLocation>()
        fun appendList(col: ConnectLocationList?, fallbackType: String) {
            if (col == null) return
            val len = col.len()
            for (i in 0 until len) {
                val cl = col.get(i) ?: continue
                val loc = toModel(cl, fallbackType)
                if (UrnetworkLocations.isConcreteLocation(loc)) {
                    val prev = seen[loc.id]
                    if (prev == null || loc.providerCount > prev.providerCount) {
                        seen[loc.id] = loc
                    }
                }
            }
        }
        appendList(filtered.countries, "country")
        appendList(filtered.regions, "region")
        appendList(filtered.cities, "city")
        appendList(filtered.promoted, "country")
        appendList(filtered.bestMatches, "country")
        return seen.values.toList()
    }

    private fun toModel(cl: ConnectLocation, fallbackType: String): UrnetworkLocation {
        val cid = cl.connectLocationId
        val locIdStr = cid?.locationId?.string().orEmpty().ifBlank { cl.countryLocationId?.string().orEmpty() }
        val groupIdStr = cid?.locationGroupId?.string().orEmpty()
        val clientIdStr = cid?.clientId?.string().orEmpty()
        val rawId = cid?.string().orEmpty().ifBlank {
            locIdStr.ifBlank { "${cl.countryCode.uppercase()}_${cl.name}" }
        }
        return UrnetworkLocation(
            id = rawId,
            locationIdStr = locIdStr,
            locationGroupIdStr = groupIdStr,
            clientIdStr = clientIdStr,
            bestAvailable = cid?.bestAvailable ?: false,
            name = cl.name.orEmpty(),
            city = cl.city.orEmpty(),
            region = cl.region.orEmpty(),
            country = cl.country.orEmpty(),
            countryCode = cl.countryCode.orEmpty().uppercase(),
            locationType = cl.locationType.orEmpty().ifBlank { fallbackType },
            providerCount = cl.providerCount,
            matchDistance = cl.matchDistance,
            stable = cl.stable,
            strongPrivacy = cl.strongPrivacy,
            promoted = cl.promoted
        )
    }

    fun buildConnectLocation(loc: UrnetworkLocation?): ConnectLocation {
        if (loc == null || loc.bestAvailable) {
            return ConnectLocation().apply {
                connectLocationId = ConnectLocationId().apply {
                    bestAvailable = true
                }
                name = "Best Available"
            }
        }
        val lid = loc.locationIdStr.takeIf { it.isNotBlank() }?.let { runCatching { Sdk.parseId(it) }.getOrNull() }
        val gid = loc.locationGroupIdStr.takeIf { it.isNotBlank() }?.let { runCatching { Sdk.parseId(it) }.getOrNull() }
        val cid = loc.clientIdStr.takeIf { it.isNotBlank() }?.let { runCatching { Sdk.parseId(it) }.getOrNull() }
        return ConnectLocation().apply {
            connectLocationId = ConnectLocationId().apply {
                locationId = lid
                locationGroupId = gid
                clientId = cid
                bestAvailable = false
            }
            name = loc.name
            city = loc.city
            region = loc.region
            country = loc.country
            countryCode = loc.countryCode
            locationType = loc.locationType
            providerCount = loc.providerCount
            matchDistance = loc.matchDistance
            stable = loc.stable
            strongPrivacy = loc.strongPrivacy
            promoted = loc.promoted
        }
    }

    private fun syncSelectedLocationFromSdk() {
        val cl = runCatching { connectVc?.selectedLocation }.getOrNull()
            ?: runCatching { deviceLocal?.connectLocation }.getOrNull()
            ?: runCatching { localState?.connectLocation }.getOrNull()
        if (cl == null || cl.connectLocationId?.bestAvailable == true) {
            selectedBestAvailable = true
            selectedLocation = null
        } else {
            val m = toModel(cl, cl.locationType.ifBlank { "country" })
            if (m.id.isNotBlank()) {
                selectedBestAvailable = false
                selectedLocation = m
            }
        }
    }

    // ---------- Auth & Account Commands ----------

    suspend fun guestLogin(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        if (!ensureInitialized(app)) return@withContext false to coreError.ifBlank { "SDK init failed" }
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"

        val args = NetworkCreateArgs().apply {
            guestMode = true
            terms = true
            verifyOtpNumeric = true
            timeZone = TimeZone.getDefault().id
        }
        val res = suspendApi<NetworkCreateResult> { cb ->
            apiObj.networkCreate(args, NetworkCreateCallback { r, err ->
                if (err != null && r == null) {
                    cachedLastError = err.message ?: "Guest create error"
                }
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Network timeout during guest sign-in" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) {
            cachedLastError = errMsg
            notifyStatus()
            return@withContext false to errMsg
        }
        val jwt = res.network?.byJwt.orEmpty()
        if (jwt.isBlank()) {
            return@withContext false to "Empty guest token"
        }
        pendingVerifyUserAuth = ""
        cachedUserAuth = ""
        cachedVerified = false
        attachDeviceLocalLocked(app, ns, ls, apiObj, jwt)
        cachedLastError = ""
        notifyStatus()
        true to "Guest mode activated"
    }

    suspend fun passwordLogin(userAuth: String, password: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        if (!ensureInitialized(app)) return@withContext false to coreError
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"

        val args = AuthLoginWithPasswordArgs().apply {
            this.userAuth = userAuth.trim()
            this.password = password
            verifyOtpNumeric = true
            timeZone = TimeZone.getDefault().id
        }
        val res = suspendApi<AuthLoginWithPasswordResult> { cb ->
            apiObj.authLoginWithPassword(args, AuthLoginWithPasswordCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Sign-in failed"
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Sign-in request failed" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) {
            cachedLastError = errMsg
            notifyStatus()
            return@withContext false to errMsg
        }
        val verifyAuth = res.verificationRequired?.userAuth.orEmpty()
        if (verifyAuth.isNotBlank()) {
            pendingVerifyUserAuth = verifyAuth
            notifyStatus()
            return@withContext false to "VERIFY_REQUIRED:$verifyAuth"
        }
        val jwt = res.network?.byJwt.orEmpty()
        if (jwt.isBlank()) return@withContext false to "Sign-in returned empty JWT"

        pendingVerifyUserAuth = ""
        cachedUserAuth = userAuth.trim()
        cachedVerified = true
        attachDeviceLocalLocked(app, ns, ls, apiObj, jwt)
        listApiKeysInternal()
        cachedLastError = ""
        notifyStatus()
        true to "Signed in"
    }

    suspend fun signup(
        userAuth: String,
        password: String,
        networkName: String,
        referralCode: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        if (!ensureInitialized(app)) return@withContext false to coreError
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"

        val args = NetworkCreateArgs().apply {
            this.userAuth = userAuth.trim()
            this.password = password
            this.networkName = networkName.trim()
            this.referralCode = referralCode.trim()
            terms = true
            guestMode = false
            verifyOtpNumeric = true
            timeZone = TimeZone.getDefault().id
        }
        val res = suspendApi<NetworkCreateResult> { cb ->
            apiObj.networkCreate(args, NetworkCreateCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Sign-up failed"
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Sign-up request failed" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) {
            cachedLastError = errMsg
            notifyStatus()
            return@withContext false to errMsg
        }
        val verifyAuth = res.verificationRequired?.userAuth.orEmpty()
        if (verifyAuth.isNotBlank()) {
            pendingVerifyUserAuth = verifyAuth
            notifyStatus()
            return@withContext false to "VERIFY_REQUIRED:$verifyAuth"
        }
        val jwt = res.network?.byJwt.orEmpty()
        if (jwt.isBlank()) return@withContext false to "Account created; verification may be required"

        pendingVerifyUserAuth = ""
        cachedUserAuth = userAuth.trim()
        cachedVerified = false
        attachDeviceLocalLocked(app, ns, ls, apiObj, jwt)
        cachedLastError = ""
        notifyStatus()
        true to "Account created"
    }

    suspend fun upgradeGuest(userAuth: String, password: String, networkName: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"
        val prevActiveId = accountStore?.getActiveAccount()?.summary?.id

        val args = UpgradeGuestArgs().apply {
            this.userAuth = userAuth.trim()
            this.password = password
            this.networkName = networkName.trim()
        }
        val res = suspendApi<UpgradeGuestResult> { cb ->
            apiObj.upgradeGuest(args, UpgradeGuestCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Upgrade failed"
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Upgrade request failed" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) {
            cachedLastError = errMsg
            notifyStatus()
            return@withContext false to errMsg
        }
        val verifyAuth = res.verificationRequired?.userAuth.orEmpty()
        if (verifyAuth.isNotBlank()) {
            pendingVerifyUserAuth = verifyAuth
            notifyStatus()
            return@withContext false to "VERIFY_REQUIRED:$verifyAuth"
        }
        val jwt = res.network?.byJwt.orEmpty()
        if (jwt.isNotBlank()) {
            pendingVerifyUserAuth = ""
            cachedUserAuth = userAuth.trim()
            cachedVerified = false
            val clientJwt = runCatching { ls.byClientJwt }.getOrNull().orEmpty()
            accountStore?.upsertAccount(
                networkId = "",
                networkName = networkName.trim(),
                userAuth = userAuth.trim(),
                isGuest = false,
                isPro = parsedJwt?.pro ?: false,
                verified = false,
                byJwt = jwt,
                byClientJwt = clientJwt,
                makeActive = true,
                replaceAccountId = prevActiveId
            )
            attachDeviceLocalLocked(app, ns, ls, apiObj, jwt, clientJwt)
            notifyStatus()
            return@withContext true to "Account upgraded"
        }
        false to "Upgrade pending"
    }

    suspend fun verifyOtp(userAuth: String, code: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"

        val targetAuth = userAuth.trim().ifBlank { pendingVerifyUserAuth }
        val args = AuthVerifyArgs().apply {
            this.userAuth = targetAuth
            verifyCode = code.trim()
            timeZone = TimeZone.getDefault().id
        }
        val res = suspendApi<AuthVerifyResult> { cb ->
            apiObj.authVerify(args, AuthVerifyCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Verify failed"
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Verification failed" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) return@withContext false to errMsg
        val jwt = res.network?.byJwt.orEmpty()
        if (jwt.isBlank()) return@withContext false to "Verification returned empty token"
        pendingVerifyUserAuth = ""
        cachedUserAuth = targetAuth
        cachedVerified = true
        attachDeviceLocalLocked(app, ns, ls, apiObj, jwt)
        cachedLastError = ""
        notifyStatus()
        true to "Verified & signed in"
    }

    suspend fun resendOtp(userAuth: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val apiObj = api ?: return@withContext false to "API unavailable"
        val targetAuth = userAuth.trim().ifBlank { pendingVerifyUserAuth }
        val args = AuthVerifySendArgs().apply {
            this.userAuth = targetAuth
            useNumeric = true
            resultErrors = true
        }
        val res = suspendApi<AuthVerifySendResult> { cb ->
            apiObj.authVerifySend(args, AuthVerifySendCallback { r, _ -> cb(r) })
        }
        if (res != null) true to "Verification code sent" else false to "Failed sending verification code"
    }

    suspend fun authCodeLogin(authCode: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        if (!ensureInitialized(app)) return@withContext false to coreError
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"

        val args = AuthCodeLoginArgs().apply {
            this.authCode = authCode.trim()
        }
        val res = suspendApi<AuthCodeLoginResult> { cb ->
            apiObj.authCodeLogin(args, AuthCodeLoginCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Auth code failed"
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Auth code login failed" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) return@withContext false to errMsg
        val jwt = res.jwt.orEmpty()
        if (jwt.isBlank()) return@withContext false to "Empty JWT"
        pendingVerifyUserAuth = ""
        cachedUserAuth = ""
        cachedVerified = false
        attachDeviceLocalLocked(app, ns, ls, apiObj, jwt)
        listApiKeysInternal()
        notifyStatus()
        true to "Signed in with auth code"
    }

    suspend fun jwtLogin(rawToken: String, hintLabel: String = ""): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanToken = rawToken.trim().trim('"')
        if (cleanToken.isBlank()) return@withContext false to "Empty token"
        if (cleanToken.count { it == '.' } != 2) {
            return@withContext authCodeLogin(cleanToken)
        }

        val app = appContext ?: return@withContext false to "Context missing"
        if (!ensureInitialized(app)) return@withContext false to coreError.ifBlank { "SDK init failed" }
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"

        val prevByJwt = runCatching { ls.byJwt }.getOrNull().orEmpty()
        val prevClientJwt = runCatching { ls.byClientJwt }.getOrNull().orEmpty()
        val prevUserAuth = cachedUserAuth
        val prevVerified = cachedVerified
        val prevParsedJwt = parsedJwt

        fun restorePrevious() {
            runCatching { ls.setByJwt(prevByJwt) }
            runCatching { ls.setByClientJwt(prevClientJwt) }
            runCatching { apiObj.setByJwt(prevByJwt) }
            parsedJwt = prevParsedJwt
            cachedUserAuth = prevUserAuth
            cachedVerified = prevVerified
        }

        runCatching { ls.setByJwt(cleanToken) }
        runCatching { apiObj.setByJwt(cleanToken) }
        runCatching { apiObj.setNetworkCredentialStore(ls) }
        val candidateParsed = runCatching { ls.parseByJwt() }.getOrNull()
        val netId = candidateParsed?.networkId?.string().orEmpty()
        if (candidateParsed == null || netId.isBlank()) {
            restorePrevious()
            return@withContext false to "Invalid URnetwork session token"
        }

        val clientArgs = AuthNetworkClientArgs().apply {
            deviceDescription = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            deviceSpec = "android-${Build.VERSION.SDK_INT}"
            timeZone = TimeZone.getDefault().id
            locale = Locale.getDefault().toLanguageTag()
        }
        val authRes = runCatching { apiObj.authNetworkClientSync(clientArgs) }.getOrNull()
        val authErr = authRes?.error?.message.orEmpty()
        val clientJwt = authRes?.byClientJwt.orEmpty()
        if (authErr.isNotBlank() || clientJwt.isBlank()) {
            restorePrevious()
            val msg = authErr.ifBlank { "Could not authorize device with URnetwork web token" }
            cachedLastError = msg
            notifyStatus()
            return@withContext false to msg
        }

        pendingVerifyUserAuth = ""
        cachedUserAuth = hintLabel.trim()
        cachedVerified = !candidateParsed.guestMode
        attachDeviceLocalLocked(app, ns, ls, apiObj, cleanToken, preferredClientJwt = clientJwt)
        listApiKeysInternal()
        cachedLastError = ""
        notifyAccounts()
        notifyStatus()
        true to "Signed in via URnetwork website"
    }

    suspend fun switchAccount(accountId: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val app = appContext ?: return@withContext false to "Context missing"
        if (!ensureInitialized(app)) return@withContext false to coreError
        val apiObj = api ?: return@withContext false to "API unavailable"
        val ns = networkSpace ?: return@withContext false to "NetworkSpace unavailable"
        val ls = localState ?: return@withContext false to "LocalState unavailable"
        val store = accountStore ?: return@withContext false to "Account store unavailable"

        val target = store.switchActive(accountId) ?: return@withContext false to "Account not found"
        pendingVerifyUserAuth = ""
        cachedUserAuth = target.summary.userAuth
        cachedVerified = target.summary.verified
        cachedPoints = 0.0
        cachedReferralCode = ""
        cachedTotalReferrals = 0L
        cachedBonusGib = 0L
        cachedSessionsCount = 0
        cachedLastError = ""
        attachDeviceLocalLocked(app, ns, ls, apiObj, target.byJwt, target.byClientJwt)
        listApiKeysInternal()
        notifyAccounts()
        notifyStatus()
        true to "Switched account"
    }

    suspend fun removeSavedAccount(accountId: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val store = accountStore ?: return@withContext false to "Account store unavailable"
        val activeId = store.getActiveAccount()?.summary?.id
        if (activeId == accountId) {
            return@withContext logout()
        }
        val removed = store.removeAccount(accountId)
        notifyAccounts()
        if (removed) true to "Account removed" else false to "Account not found"
    }

    suspend fun logout(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val apiObj = api
        val ls = localState
        val activeId = accountStore?.getActiveAccount()?.summary?.id
        if (apiObj != null) {
            withTimeoutOrNull(3_000L) {
                suspendApi<SessionSignOutResult> { cb ->
                    apiObj.signOut(SessionSignOutCallback { r, _ -> cb(r) })
                }
            }
        }
        if (!activeId.isNullOrBlank()) {
            accountStore?.removeAccount(activeId)
        } else {
            accountStore?.clearActiveAccount()
        }
        closeControllersLocked()
        runCatching { ls?.logout() }
        runCatching { ls?.setByJwt("") }
        runCatching { ls?.setByClientJwt("") }
        runCatching { apiObj?.setByJwt("") }
        parsedJwt = null
        pendingVerifyUserAuth = ""
        cachedUserAuth = ""
        cachedVerified = false
        cachedPoints = 0.0
        cachedReferralCode = ""
        cachedTotalReferrals = 0L
        cachedBonusGib = 0L
        cachedSessionsCount = 0
        cachedApiKeys = emptyList()
        cachedLastError = ""
        notifyApiKeys()
        notifyAccounts()
        notifyStatus()
        true to "Signed out"
    }

    suspend fun redeemBalanceCode(secret: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val apiObj = api ?: return@withContext false to "API unavailable"
        val clean = secret.trim()
        if (clean.isBlank()) return@withContext false to "Empty balance code"
        val args = RedeemBalanceCodeArgs().apply { this.secret = clean }
        val res = suspendApi<RedeemBalanceCodeResult> { cb ->
            apiObj.redeemBalanceCode(args, RedeemBalanceCodeCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Redeem failed"
                cb(r)
            })
        } ?: return@withContext false to cachedLastError.ifBlank { "Redeem request failed" }

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) return@withContext false to errMsg
        runCatching { balanceVc?.refresh() }
        notifyStatus()
        true to "Balance code redeemed"
    }

    // ---------- API Keys ----------

    suspend fun listApiKeysInternal(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val apiObj = api ?: return@withContext false to "API unavailable"
        if (localState?.byJwt.isNullOrBlank()) {
            cachedApiKeys = emptyList()
            notifyApiKeys()
            return@withContext false to "Sign in first"
        }
        val res = withTimeoutOrNull(8_000L) {
            suspendApi<ListApiKeysResult> { cb ->
                apiObj.listApiKeys(ListApiKeysCallback { r, _ -> cb(r) })
            }
        } ?: return@withContext false to "Timed out listing API keys"

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) return@withContext false to errMsg
        val list = res.apiKeys
        val items = mutableListOf<UrnetworkApiKeyItem>()
        if (list != null) {
            for (i in 0 until list.len()) {
                val k = list.get(i) ?: continue
                items += UrnetworkApiKeyItem(
                    id = k.id?.string().orEmpty(),
                    name = k.name.orEmpty(),
                    createTime = k.createTime?.format("2006-01-02 15:04").orEmpty()
                        .ifBlank { k.createTime?.string().orEmpty() }
                )
            }
        }
        cachedApiKeys = items
        notifyApiKeys()
        true to "Loaded ${items.size} keys"
    }

    suspend fun createApiKey(name: String): Triple<Boolean, String, String> = withContext(Dispatchers.IO) {
        val apiObj = api ?: return@withContext Triple(false, "API unavailable", "")
        val cleanName = name.trim().ifBlank { "AS Tunnel Key" }
        val args = CreateApiKeyArgs().apply { this.name = cleanName }
        val res = suspendApi<CreateApiKeyResult> { cb ->
            apiObj.createApiKey(args, CreateApiKeyCallback { r, err ->
                if (err != null && r == null) cachedLastError = err.message ?: "Create API key failed"
                cb(r)
            })
        } ?: return@withContext Triple(false, cachedLastError.ifBlank { "Request failed" }, "")

        val errMsg = res.error?.message.orEmpty()
        if (errMsg.isNotBlank()) return@withContext Triple(false, errMsg, "")
        val secretKey = res.apiKey.orEmpty()
        listApiKeysInternal()
        Triple(true, res.name.orEmpty().ifBlank { cleanName }, secretKey)
    }

    suspend fun deleteApiKey(idStr: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val apiObj = api ?: return@withContext false to "API unavailable"
        val id = runCatching { Sdk.parseId(idStr) }.getOrNull() ?: return@withContext false to "Invalid key ID"
        val args = DeleteApiKeyArgs().apply { this.id = id }
        val res = suspendApi<DeleteApiKeyResult> { cb ->
            apiObj.deleteApiKey(args, DeleteApiKeyCallback { r, _ -> cb(r) })
        }
        val errMsg = res?.error?.message.orEmpty()
        if (errMsg.isNotBlank()) return@withContext false to errMsg
        listApiKeysInternal()
        true to "Deleted"
    }

    // ---------- Location Selection & Connection (Official ConnectViewController) ----------

    fun selectLocation(locId: String) {
        val clean = locId.trim()
        if (clean.isBlank() || clean == UrnetworkLocations.BEST_AVAILABLE_ID) {
            selectedBestAvailable = true
            selectedLocation = null
            val cl = buildConnectLocation(null)
            runCatching {
                deviceLocal?.setConnectLocation(cl)
                connectVc?.connectLocationChanged(cl)
            }
            notifyStatus()
            return
        }
        val target = cachedLocations.firstOrNull { it.id == clean } ?: return
        selectedBestAvailable = false
        selectedLocation = target
        runCatching {
            val cl = buildConnectLocation(target)
            deviceLocal?.setConnectLocation(cl)
            connectVc?.connectLocationChanged(cl)
        }
        notifyStatus()
    }

    fun startConnection(bestAvailable: Boolean, locId: String?, initialTransportMode: String? = null) {
        cachedLastError = ""
        cachedExitIp = ""
        cachedExitCountryCode = ""
        cachedExitCountryName = ""
        cachedExitCity = ""
        cachedExitIsp = ""

        if (!initialTransportMode.isNullOrBlank()) {
            setTransportMode(initialTransportMode, persistSetting = false)
        } else if (runtimeTransportMode != configuredTransportMode) {
            setTransportMode(configuredTransportMode, persistSetting = false)
        }
        applyEffectiveIpFamilyLocked(configuredIpFamilyPolicy, networkSpace, localState, deviceLocal)

        val cleanId = locId?.trim().orEmpty()
        val target = if (!bestAvailable && cleanId.isNotBlank() && cleanId != UrnetworkLocations.BEST_AVAILABLE_ID) {
            cachedLocations.firstOrNull { it.id == cleanId } ?: selectedLocation
        } else null
        val useBest = bestAvailable || cleanId == UrnetworkLocations.BEST_AVAILABLE_ID || target == null

        selectedBestAvailable = useBest
        selectedLocation = if (useBest) null else target

        val cvc = connectVc
        val dev = deviceLocal
        if (cvc != null) {
            if (useBest) cvc.connectBestAvailable() else cvc.connect(buildConnectLocation(target))
        } else if (dev != null) {
            dev.setConnectLocation(buildConnectLocation(if (useBest) null else target))
        }
        notifyStatus()
    }

    fun switchConnectionRoute(bestAvailable: Boolean, locId: String?) {
        cachedLastError = ""
        val cleanId = locId?.trim().orEmpty()
        val target = if (!bestAvailable && cleanId.isNotBlank() && cleanId != UrnetworkLocations.BEST_AVAILABLE_ID) {
            cachedLocations.firstOrNull { it.id == cleanId } ?: selectedLocation
        } else null
        val useBest = bestAvailable || cleanId == UrnetworkLocations.BEST_AVAILABLE_ID || target == null

        selectedBestAvailable = useBest
        selectedLocation = if (useBest) null else target

        val cvc = connectVc
        val dev = deviceLocal
        if (cvc != null) {
            if (useBest) cvc.connectBestAvailable() else cvc.connect(buildConnectLocation(target))
        } else if (dev != null) {
            dev.setConnectLocation(buildConnectLocation(if (useBest) null else target))
        }
        notifyStatus()
    }

    fun stopConnection() {
        runCatching { connectVc?.disconnect() }
        cachedExitIp = ""
        cachedExitCountryCode = ""
        cachedExitCountryName = ""
        cachedExitCity = ""
        cachedExitIsp = ""
        if (runtimeTransportMode != configuredTransportMode) {
            setTransportMode(configuredTransportMode, persistSetting = false)
        }
        notifyStatus()
    }

    fun startIoLoop(fd: Int, onDone: () -> Unit): IoLoop? {
        val dev = deviceLocal ?: return null
        return try {
            Sdk.newIoLoop(dev, fd, IoLoopDoneCallback { onDone() })
        } catch (t: Throwable) {
            Log.e(TAG, "newIoLoop failed", t)
            null
        }
    }

    // ---------- Advanced Settings (Perf / VLESS / DoH / IP Family) ----------

    fun updatePerformance(
        windowType: String,
        allowDirect: Boolean,
        postQuantum: Boolean,
        provideControlMode: String,
        provideNetworkMode: String
    ) {
        val dev = deviceLocal
        val ls = localState
        val prof = PerformanceProfile().apply {
            this.windowType = windowType
            this.allowDirect = allowDirect
            this.postQuantumEncryption = postQuantum
        }
        runCatching { dev?.setPerformanceProfile(prof) }
        runCatching { ls?.setPerformanceProfile(prof) }
        runCatching { dev?.setProvideControlMode(provideControlMode) }
        runCatching { ls?.setProvideControlMode(provideControlMode) }
        runCatching { dev?.setProvideNetworkMode(provideNetworkMode) }
        runCatching { ls?.setProvideNetworkMode(provideNetworkMode) }
        val modeId = if (provideControlMode == Sdk.ProvideControlModeNever) Sdk.ProvideModeNone else Sdk.ProvideModePublic
        runCatching { dev?.setProvideMode(modeId) }
        runCatching { ls?.setProvideMode(modeId) }
        accountStore?.updateSettings {
            it.copy(
                windowType = windowType,
                allowDirect = allowDirect,
                postQuantum = postQuantum,
                provideControlMode = provideControlMode,
                provideNetworkMode = provideNetworkMode
            )
        }
        notifyStatus()
    }

    fun setTransportMode(mode: String, persistSetting: Boolean = true) {
        val clean = if (mode in setOf(
                Sdk.TransportModeAuto,
                Sdk.TransportModeH1,
                Sdk.TransportModeH3,
                Sdk.TransportModeDns,
                Sdk.TransportModeDnsPump
            )
        ) mode else Sdk.TransportModeAuto

        if (persistSetting) {
            configuredTransportMode = clean
            accountStore?.updateSettings { it.copy(transportMode = clean) }
        }
        runtimeTransportMode = clean

        val ts = Sdk.transportSettingsWithMode(Sdk.defaultTransportSettings(), clean)
        if (persistSetting) {
            runCatching { localState?.setTransportSettings(ts) }
        }
        runCatching { deviceLocal?.setTransportSettings(ts) }
        if (serviceRunning) {
            runCatching { deviceLocal?.networkChanged() }
        }
        notifyStatus()
    }

    fun applyVlessLink(enabled: Boolean, link: String): Pair<Boolean, String> {
        val ns = networkSpace ?: return false to "NetworkSpace unavailable"
        val clean = link.trim()
        if (!enabled) {
            val cur = runCatching { ns.vlessSettings }.getOrNull() ?: Sdk.newVlessSettings()
            cur.enabled = false
            val err = ns.setVlessSettings(cur).orEmpty()
            cachedVlessError = err
            if (err.isBlank()) {
                accountStore?.updateSettings { it.copy(vlessEnabled = false, vlessLink = clean) }
            }
            notifyStatus()
            return (err.isBlank()) to err.ifBlank { "VLESS disabled" }
        }
        if (clean.isBlank()) {
            cachedVlessError = "Empty VLESS link"
            notifyStatus()
            return false to cachedVlessError
        }
        val parsed = Sdk.parseVlessLink(clean)
        val parseErr = parsed.error.orEmpty()
        if (parseErr.isNotBlank() || parsed.settings == null) {
            cachedVlessError = parseErr.ifBlank { "Invalid VLESS link" }
            notifyStatus()
            return false to cachedVlessError
        }
        val settings = parsed.settings.apply { this.enabled = true }
        val validErr = Sdk.validateVlessSettings(settings).orEmpty()
        if (validErr.isNotBlank()) {
            cachedVlessError = validErr
            notifyStatus()
            return false to validErr
        }
        val applyErr = ns.setVlessSettings(settings).orEmpty()
        cachedVlessError = applyErr
        if (applyErr.isBlank()) {
            accountStore?.updateSettings { it.copy(vlessEnabled = true, vlessLink = clean) }
        }
        notifyStatus()
        return applyErr.isBlank() to applyErr.ifBlank { "VLESS configured" }
    }

    fun validateVlessLink(link: String): Pair<Boolean, String> {
        val clean = link.trim()
        if (clean.isBlank()) return false to "Empty VLESS link"
        val parsed = Sdk.parseVlessLink(clean)
        val pErr = parsed.error.orEmpty()
        if (pErr.isNotBlank() || parsed.settings == null) {
            cachedVlessError = pErr.ifBlank { "Invalid VLESS URI" }
            notifyStatus()
            return false to cachedVlessError
        }
        val vErr = Sdk.validateVlessSettings(parsed.settings).orEmpty()
        cachedVlessError = vErr
        notifyStatus()
        return vErr.isBlank() to vErr.ifBlank { "Valid: ${parsed.settings.address}:${parsed.settings.port}" }
    }

    fun setControlDohUrls(urls: List<String>): Pair<Boolean, String> {
        val ns = networkSpace ?: return false to "NetworkSpace unavailable"
        val cleanUrls = urls.map { it.trim() }.filter { it.isNotBlank() }
        val sl = StringList()
        cleanUrls.forEach { url ->
            val err = Sdk.validateControlDohUrl(url).orEmpty()
            if (err.isNotBlank()) return false to "$url: $err"
            sl.add(url)
        }
        val err = ns.setControlDohUrls(sl).orEmpty()
        if (err.isBlank()) {
            accountStore?.updateSettings { it.copy(controlDohSet = true, controlDohUrls = cleanUrls) }
        }
        notifyStatus()
        return err.isBlank() to err.ifBlank { "Control DoH updated" }
    }

    fun setControlIpFamily(policy: Long) {
        val clamped = policy.coerceIn(0L, 2L)
        configuredIpFamilyPolicy = clamped
        accountStore?.updateSettings { it.copy(ipFamilyPolicy = clamped) }
        applyEffectiveIpFamilyLocked(clamped, networkSpace, localState, deviceLocal)
        if (serviceRunning) {
            runCatching { deviceLocal?.networkChanged() }
        }
        notifyStatus()
    }

    // ---------- Snapshot Builder ----------

    fun buildSnapshot(): UrnetworkStatusSnapshot {
        val dev = deviceLocal
        val ls = localState
        val ns = networkSpace
        val bvc = balanceVc
        val cvc = connectVc

        val byJwt = ls?.byJwt.orEmpty()
        val jwtObj = parsedJwt ?: runCatching { ls?.parseByJwt() }.getOrNull()?.also { parsedJwt = it }
        val signedIn = byJwt.isNotBlank()

        val connStatus = cvc?.connectionStatus.orEmpty()
        val devConnected = cvc?.connected == true || dev?.connectEnabled == true
        val win = dev?.windowStatus
        val stats = dev?.stats
        val contract = dev?.contractStatus

        val addedCount = win?.providerStateAdded ?: 0L
        val evalCount = win?.providerStateInEvaluation ?: 0L
        val targetSize = win?.targetSize ?: 0L
        val stall = win?.stallReason.orEmpty()

        val gridObj = runCatching { cvc?.grid }.getOrNull()
        val gridWidth = gridObj?.width ?: 0
        val gridHeight = gridObj?.height ?: 0
        val winCurSize = gridObj?.windowCurrentSize ?: addedCount.toInt()
        val gridPts = buildList {
            val plist = runCatching { gridObj?.providerGridPointList }.getOrNull()
            if (plist != null) {
                val n = plist.len()
                for (i in 0 until n) {
                    val pt = plist.get(i) ?: continue
                    add(
                        UrnetworkGridPoint(
                            x = pt.x,
                            y = pt.y,
                            state = pt.state.orEmpty(),
                            extenderColorHexes = pt.extenderColorHexes.orEmpty()
                        )
                    )
                }
            }
        }

        val phase = when {
            serviceRunning && (connStatus.equals("connected", true) || addedCount > 0L) -> UrnetworkVpnPhase.CONNECTED
            serviceRunning && connStatus.equals("connect_failed", true) -> UrnetworkVpnPhase.ERROR
            serviceRunning -> UrnetworkVpnPhase.CONNECTING
            cachedLastError.isNotBlank() && !signedIn -> UrnetworkVpnPhase.ERROR
            else -> UrnetworkVpnPhase.DISCONNECTED
        }

        val exitIp = cachedExitIp

        val delayObj = runCatching { dev?.transportDelay }.getOrNull()
        val livePing = delayObj?.downQueueDelayMillis?.takeIf { it > 0L }
            ?: delayObj?.upQueueDelayMillis?.takeIf { it > 0L }
            ?: -1L

        val pkt = runCatching { dev?.packetStats }.getOrNull()
        val totalDown = pkt?.remoteIngressByteCount ?: stats?.netRemoteReceiveByteCount ?: 0L
        val totalUp = pkt?.remoteEgressByteCount ?: stats?.netRemoteSendByteCount ?: 0L
        val downBps = (delayObj?.downBitsPerSecond ?: 0L) / 8L
        val upBps = (delayObj?.upBitsPerSecond ?: 0L) / 8L

        val sel = if (selectedBestAvailable) null else selectedLocation
        val isGuest = bvc?.isGuest ?: jwtObj?.guestMode ?: false
        val isPro = bvc?.isPro ?: jwtObj?.pro ?: false

        val acc = UrnetworkAccountState(
            signedIn = signedIn,
            isGuest = isGuest,
            isPro = isPro,
            networkName = jwtObj?.networkName.orEmpty(),
            networkId = jwtObj?.networkId?.string().orEmpty(),
            userAuth = cachedUserAuth.ifBlank { accountStore?.getActiveAccount()?.summary?.userAuth.orEmpty() },
            verified = cachedVerified,
            points = cachedPoints,
            referralCode = cachedReferralCode,
            totalReferrals = cachedTotalReferrals,
            bonusGibPerDay = cachedBonusGib,
            activeSessionsCount = cachedSessionsCount,
            pendingVerifyUserAuth = pendingVerifyUserAuth
        )

        val bal = UrnetworkBalance(
            startBalanceByteCount = bvc?.startBalanceByteCount ?: 0L,
            availableByteCount = bvc?.availableByteCount ?: 0L,
            usedBalanceByteCount = bvc?.usedBalanceByteCount ?: 0L,
            pendingByteCount = bvc?.pendingByteCount ?: 0L,
            isPro = isPro,
            isGuest = isGuest,
            isLoaded = bvc?.isLoaded ?: false,
            shownPlan = bvc?.shownPlan.orEmpty(),
            updateTime = "",
            lastFetchError = bvc?.lastFetchError.orEmpty()
        )

        val perfObj = dev?.performanceProfile ?: ls?.performanceProfile
        val provStatus = runCatching { dev?.extenderProvideStatus }.getOrNull()
        val perf = UrnetworkPerfConfig(
            windowType = perfObj?.windowType.orEmpty().ifBlank { "auto" },
            allowDirect = perfObj?.allowDirect ?: false,
            postQuantum = perfObj?.postQuantumEncryption ?: true,
            provideControlMode = dev?.provideControlMode ?: ls?.provideControlMode ?: "never",
            provideNetworkMode = dev?.provideNetworkMode ?: ls?.provideNetworkMode ?: "wifi",
            provideState = provStatus?.state.orEmpty()
        )

        val vless = runCatching { ns?.vlessSettings }.getOrNull()
        val vlessLink = if (vless != null && vless.address.isNotBlank()) {
            runCatching { Sdk.vlessSettingsLink(vless) }.getOrDefault("")
        } else ""
        val vlessSummary = if (vless != null && vless.address.isNotBlank()) {
            "${vless.address}:${vless.port} (${vless.security.ifBlank { "none" }}/${vless.network.ifBlank { "tcp" }})"
        } else ""
        val dohList = buildList {
            val sl = runCatching { ns?.controlDohUrls }.getOrNull()
            if (sl != null) {
                for (i in 0 until sl.len()) {
                    sl.get(i)?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val tStatus = runCatching { dev?.transportStatus }.getOrNull()
        val eligibleModes = buildList {
            val sl = tStatus?.autoEligibleModes
            if (sl != null) {
                for (i in 0 until sl.len()) {
                    sl.get(i)?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val tSummary = buildString {
            append(runtimeTransportMode.uppercase(Locale.US))
            if (eligibleModes.isNotEmpty()) {
                append(" · ")
                append(eligibleModes.joinToString("/"))
            }
            if (tStatus?.autoDegraded == true) append(" (degraded)")
            tStatus?.autoConstraint?.takeIf { it.isNotBlank() }?.let { append(" [$it]") }
        }
        val ipStatus = runCatching { Sdk.getControlIpFamilyStatus() }.getOrDefault("")
        val protocol = UrnetworkProtocolConfig(
            transportMode = configuredTransportMode,
            activeTransportMode = runtimeTransportMode,
            transportStatusSummary = tSummary,
            vlessEnabled = vless?.enabled ?: false,
            vlessLink = vlessLink,
            vlessSummary = vlessSummary,
            vlessValidError = cachedVlessError,
            controlDohUrls = dohList,
            ipFamilyPolicy = configuredIpFamilyPolicy,
            ipFamilyStatus = ipStatus
        )

        val contractErr = when {
            contract?.insufficientBalance == true -> "INSUFFICIENT_BALANCE"
            contract?.noPermission == true -> "NO_PERMISSION"
            connStatus.equals("connect_failed", true) -> "CONNECT_FAILED"
            else -> ""
        }

        return UrnetworkStatusSnapshot(
            coreReady = initialized,
            coreError = coreError,
            serviceRunning = serviceRunning,
            phase = phase,
            connectionStatus = connStatus.ifBlank { if (devConnected) "connected" else "disconnected" },
            exitIp = exitIp,
            exitCountryCode = cachedExitCountryCode.ifBlank { sel?.countryCode.orEmpty() },
            exitCountryName = cachedExitCountryName.ifBlank { sel?.country.orEmpty() },
            exitCity = cachedExitCity.ifBlank { sel?.city.orEmpty() },
            exitIsp = cachedExitIsp,
            selectedLocationId = if (selectedBestAvailable) UrnetworkLocations.BEST_AVAILABLE_ID else sel?.id.orEmpty(),
            selectedLocationName = if (selectedBestAvailable) "Best Available" else sel?.name.orEmpty(),
            selectedBestAvailable = selectedBestAvailable,
            downRate = downBps,
            upRate = upBps,
            totalDown = totalDown,
            totalUp = totalUp,
            livePingMs = livePing,
            windowTargetSize = targetSize,
            windowAdded = addedCount,
            windowEval = evalCount,
            windowCurrentSize = winCurSize,
            gridWidth = gridWidth,
            gridHeight = gridHeight,
            gridPoints = gridPts,
            stallReason = stall,
            account = acc,
            balance = bal,
            perf = perf,
            protocol = protocol,
            lastError = cachedLastError.ifBlank { contractErr }
        )
    }

    fun getCurrentLocations(): List<UrnetworkLocation> = cachedLocations
    fun getCurrentApiKeys(): List<UrnetworkApiKeyItem> = cachedApiKeys
    fun getSavedAccountSummaries(): List<UrnetworkSavedAccountSummary> = accountStore?.listSummaries().orEmpty()

    fun setExitGeoHint(
        ip: String,
        countryCode: String = "",
        countryName: String = "",
        city: String = "",
        isp: String = ""
    ) {
        if (ip.isNotBlank()) {
            cachedExitIp = ip
            if (countryCode.isNotBlank()) cachedExitCountryCode = countryCode.uppercase()
            if (countryName.isNotBlank()) cachedExitCountryName = countryName
            if (city.isNotBlank()) cachedExitCity = city
            if (isp.isNotBlank()) cachedExitIsp = isp
            notifyStatus()
        }
    }

    fun notifyStatus() {
        val snap = buildSnapshot()
        listeners.forEach { runCatching { it.onStatusChanged(snap) } }
    }

    private fun notifyAccounts() {
        val list = getSavedAccountSummaries()
        listeners.forEach { runCatching { it.onAccountsChanged(list) } }
    }

    private fun notifyLocations() {
        val list = cachedLocations
        listeners.forEach { runCatching { it.onLocationsChanged(list) } }
    }

    private fun notifyApiKeys() {
        val keys = cachedApiKeys
        listeners.forEach { runCatching { it.onApiKeysChanged(keys) } }
    }

    private suspend fun <T> suspendApi(block: ((T?) -> Unit) -> Unit): T? =
        suspendCancellableCoroutine { cont ->
            block { result ->
                if (cont.isActive) cont.resume(result)
            }
        }
}
