package com.mlmvpn.scanner.urnetwork

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.system.OsConstants.AF_INET
import android.system.OsConstants.AF_INET6
import android.util.Log
import androidx.core.app.NotificationCompat
import com.bringyour.sdk.DeviceLocal
import com.bringyour.sdk.IoLoop
import com.bringyour.sdk.Sdk
import com.bringyour.sdk.Sub
import com.mlmvpn.scanner.MainActivity
import com.mlmvpn.scanner.R
import com.mlmvpn.scanner.openvpn.IpCidrExclusion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.util.Locale

/**
 * URnetwork Android VpnService running strictly in `:urnetwork` process.
 * Aligned 1:1 with official `MainService.kt` + `VpnRoutes.kt`:
 * - Uses `ESCAPE` mode (interface up, no routes/DNS) before any provider joins so Android never
 *   traps outgoing SDK control/extender dials into an unconnected TUN.
 * - Seamlessly hands over to dual-stack `CAPTURE` mode once `providerStateAdded > 0` or `killSwitch == true`.
 * - Uses `Sdk.getDefaultTunnelMtu()`, `setBlocking(false)`, `setUnderlyingNetworks(null)`,
 *   SDK `tunnelDnsAddressesIpv4/6()`, RFC1918-excluded IPv4 routes, and `vpnIpv6CaptureRoutes()`.
 */
@SuppressLint("VpnServicePolicy")
class UrnetworkVpnService : VpnService() {

    private data class DesiredTunnelConfig(
        val isEscape: Boolean,
        val clientIpv4: String?,
        val clientIpv6: String?,
        val dnsIpv4s: List<String>,
        val dnsIpv6s: List<String>,
        val bypassLan: Boolean,
        val bypassIran: Boolean,
        val perAppEnabled: Boolean,
        val perAppBypass: Boolean,
        val perAppPackages: Set<String>
    )

    private val main = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var ioLoop: IoLoop? = null
    @Volatile private var appliedConfig: DesiredTunnelConfig? = null
    @Volatile private var boundDevice: DeviceLocal? = null
    @Volatile private var destroyed = false
    @Volatile private var manualStop = false
    @Volatile private var osOffline = false
    @Volatile private var activeConfig: UrnetworkTunnelConfig = UrnetworkTunnelConfig()
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val deviceSubs = mutableListOf<Sub>()
    private var retryRunnable: Runnable? = null
    private var retryFailures: Int = 0

    @Volatile private var sessionId: String? = null
    @Volatile private var lastRxBytes: Long = 0L
    @Volatile private var lastTxBytes: Long = 0L
    @Volatile private var sessionRxBytes: Long = 0L
    @Volatile private var sessionTxBytes: Long = 0L
    @Volatile private var lastNotifSpeed = ""
    @Volatile private var lastNotifLoc = ""
    @Volatile private var lastIpFetchAtMs = 0L

    private val watchLoop = object : Runnable {
        override fun run() {
            if (destroyed || !UrnetworkSdkRuntime.serviceRunning) return
            val dev = UrnetworkSdkRuntime.deviceLocal
            if (dev == null) {
                stopSelfCleanly("CORE_STOPPED")
                return
            }

            val pkt = runCatching { dev.packetStats }.getOrNull()
            val curRx = pkt?.remoteIngressByteCount ?: 0L
            val curTx = pkt?.remoteEgressByteCount ?: 0L
            val dRx = if (curRx >= lastRxBytes) curRx - lastRxBytes else curRx
            val dTx = if (curTx >= lastTxBytes) curTx - lastTxBytes else curTx
            lastRxBytes = curRx
            lastTxBytes = curTx
            if (dRx > 0L || dTx > 0L) {
                sessionRxBytes += dRx
                sessionTxBytes += dTx
                UrnetworkCoreService.activeInstance?.emitTrafficDelta(dRx, dTx)
            }

            val delayObj = runCatching { dev.transportDelay }.getOrNull()
            val downBps = (delayObj?.downBitsPerSecond ?: 0L) / 8L
            val upBps = (delayObj?.upBitsPerSecond ?: 0L) / 8L
            val snap = UrnetworkSdkRuntime.buildSnapshot()
            val speedStr = if (activeConfig.showNotifSpeed && !osOffline) {
                "↓ ${formatRate(downBps)}  ↑ ${formatRate(upBps)}"
            } else ""
            val locStr = snap.exitCountryName.ifBlank { snap.selectedLocationName }

            if (speedStr != lastNotifSpeed || locStr != lastNotifLoc) {
                lastNotifSpeed = speedStr
                lastNotifLoc = locStr
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(snap, speedStr))
            }

            if (snap.phase == UrnetworkVpnPhase.CONNECTED) {
                if (sessionId == null) {
                    emitStartSession(snap)
                } else {
                    emitUpdateSession(snap)
                }
                val now = System.currentTimeMillis()
                if (snap.exitIp.isBlank() && now - lastIpFetchAtMs > 12_000L) {
                    lastIpFetchAtMs = now
                    probeExitIpOverSdk()
                }
            }

            UrnetworkSdkRuntime.notifyStatus()
            main.postDelayed(this, if (activeConfig.showNotifSpeed) 1_500L else 2_500L)
        }
    }

    private fun probeExitIpOverSdk() {
        val dev = UrnetworkSdkRuntime.deviceLocal ?: return
        serviceScope.launch {
            var foundIp = ""
            var cc = ""
            var cn = ""
            var city = ""
            var isp = ""

            runCatching {
                val sock = dev.openSocket("ip-api.com", "80", 0L, null)
                try {
                    sock.setDeadlineMillis(5_000L)
                    sock.write("GET /json/?fields=status,country,countryCode,city,isp,query HTTP/1.1\r\nHost: ip-api.com\r\nConnection: close\r\n\r\n".toByteArray())
                    val buf = ByteArrayOutputStream()
                    while (true) {
                        val rd = sock.read(4096L) ?: break
                        val bytes = rd.data
                        if (bytes != null && bytes.isNotEmpty()) buf.write(bytes)
                        if (rd.eof || buf.size() > 16_384) break
                    }
                    val raw = buf.toString("UTF-8")
                    val jsonPart = raw.substringAfter("\r\n\r\n", raw).trim()
                    val obj = JSONObject(jsonPart)
                    val q = obj.optString("query").trim()
                    if (q.isNotBlank() && !q.contains(":")) {
                        foundIp = q
                        cc = obj.optString("countryCode").trim()
                        cn = obj.optString("country").trim()
                        city = obj.optString("city").trim()
                        isp = obj.optString("isp").trim()
                    }
                } finally {
                    runCatching { sock.close() }
                }
            }

            if (foundIp.isBlank()) {
                runCatching {
                    val sock = dev.openSocket("1.1.1.1", "80", 0L, null)
                    try {
                        sock.setDeadlineMillis(5_000L)
                        sock.write("GET /cdn-cgi/trace HTTP/1.1\r\nHost: 1.1.1.1\r\nConnection: close\r\n\r\n".toByteArray())
                        val buf = ByteArrayOutputStream()
                        while (true) {
                            val rd = sock.read(4096L) ?: break
                            val bytes = rd.data
                            if (bytes != null && bytes.isNotEmpty()) buf.write(bytes)
                            if (rd.eof || buf.size() > 16_384) break
                        }
                        val body = buf.toString("UTF-8")
                        val ip = body.lines().firstOrNull { line -> line.startsWith("ip=") }
                            ?.substringAfter("ip=")?.trim().orEmpty()
                        val loc = body.lines().firstOrNull { line -> line.startsWith("loc=") }
                            ?.substringAfter("loc=")?.trim().orEmpty()
                        if (ip.isNotBlank() && !ip.contains(":")) {
                            foundIp = ip
                            if (loc.length == 2) cc = loc
                        }
                    } finally {
                        runCatching { sock.close() }
                    }
                }
            }

            if (foundIp.isNotBlank()) {
                UrnetworkSdkRuntime.setExitGeoHint(
                    ip = foundIp,
                    countryCode = cc,
                    countryName = cn,
                    city = city,
                    isp = isp
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_CONFIG_JSON)?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.let { obj ->
                activeConfig = UrnetworkTunnelConfig.fromJson(obj)
                UrnetworkSdkRuntime.applyTunnelConfig(activeConfig)
            }
        } ?: run {
            activeConfig = UrnetworkSdkRuntime.lastTunnelConfig
        }

        when (intent?.action) {
            ACTION_STOP -> {
                manualStop = true
                stopSelfCleanly(null)
                return START_NOT_STICKY
            }
            ACTION_RECONNECT -> {
                if (UrnetworkSdkRuntime.serviceRunning) {
                    cancelTunnelRetry()
                    reconcileTunnel(forceRebuild = true)
                }
                return START_STICKY
            }
        }

        manualStop = false
        startInForeground()

        if (!UrnetworkSdkRuntime.ensureInitialized(applicationContext) || UrnetworkSdkRuntime.deviceLocal == null) {
            stopSelfCleanly("SIGN_IN_REQUIRED")
            return START_NOT_STICKY
        }

        val bestAvailable = intent?.getBooleanExtra(EXTRA_BEST_AVAILABLE, true) ?: true
        val locId = intent?.getStringExtra(EXTRA_LOC_ID)
        val initialTransport = intent?.getStringExtra(EXTRA_TRANSPORT_MODE)?.takeIf { it.isNotBlank() }

        if (ioLoop != null && UrnetworkSdkRuntime.serviceRunning) {
            if (initialTransport != null) {
                UrnetworkSdkRuntime.setTransportMode(initialTransport, persistSetting = false)
            }
            UrnetworkSdkRuntime.switchConnectionRoute(bestAvailable = bestAvailable, locId = locId)
            attachDeviceListeners()
            reconcileTunnel()
            return START_STICKY
        }

        UrnetworkSdkRuntime.updateNetworkCountryCode(this)
        UrnetworkSdkRuntime.startConnection(
            bestAvailable = bestAvailable,
            locId = locId,
            initialTransportMode = initialTransport
        )

        attachDeviceListeners()
        if (!reconcileTunnel(forceRebuild = true)) {
            if (prepare(this) != null) {
                stopSelfCleanly("VPN_PERMISSION")
                return START_NOT_STICKY
            }
        }

        UrnetworkSdkRuntime.serviceRunning = true
        lastRxBytes = 0L
        lastTxBytes = 0L
        sessionRxBytes = 0L
        sessionTxBytes = 0L
        watchNetwork()
        UrnetworkSdkRuntime.notifyStatus()
        main.removeCallbacks(watchLoop)
        main.post(watchLoop)
        return START_STICKY
    }

    override fun onRevoke() {
        manualStop = true
        stopSelfCleanly(null)
        super.onRevoke()
    }

    override fun onDestroy() {
        destroyed = true
        main.removeCallbacks(watchLoop)
        cancelTunnelRetry()
        stopWatchingNetwork()
        detachDeviceListeners()
        stopTunnel()
        UrnetworkSdkRuntime.stopConnection()
        UrnetworkSdkRuntime.serviceRunning = false
        emitEndSession(if (manualStop) "COMPLETED" else "INTERRUPTED")
        UrnetworkSdkRuntime.notifyStatus()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun attachDeviceListeners() {
        val dev = UrnetworkSdkRuntime.deviceLocal ?: return
        if (boundDevice === dev && deviceSubs.isNotEmpty()) return
        detachDeviceListeners()
        boundDevice = dev

        val scheduleReconcile = {
            main.post {
                if (!destroyed && !manualStop && boundDevice === dev) {
                    reconcileTunnel()
                }
            }
        }

        deviceSubs += dev.addWindowStatusChangeListener { scheduleReconcile() }
        deviceSubs += dev.addRouteLocalChangeListener { scheduleReconcile() }
        deviceSubs += dev.addConnectChangeListener { scheduleReconcile() }
        deviceSubs += dev.addOfflineChangeListener { _, _ -> scheduleReconcile() }
        deviceSubs += dev.addDnsResolverSettingsChangeListener { scheduleReconcile() }
    }

    private fun detachDeviceListeners() {
        deviceSubs.forEach { runCatching { it.close() } }
        deviceSubs.clear()
        boundDevice = null
    }

    private fun desiredConfiguration(dev: DeviceLocal): DesiredTunnelConfig {
        val connected = (dev.windowStatus?.providerStateAdded ?: 0L) > 0L
        val killSwitch = activeConfig.killSwitch || !dev.routeLocal
        val devOffline = osOffline || (dev.offline && !dev.vpnInterfaceWhileOffline)
        val isEscape = !killSwitch && (devOffline || !connected)

        val clientIpv4 = runCatching { dev.tunnelLocalAddress() }.getOrNull()
            ?.substringBefore('/')?.trim()?.takeIf { it.isNotBlank() }
        val boundIpv4 = clientIpv4 ?: ESCAPE_FALLBACK_ADDRESS
        val rawDnsV4 = buildList {
            val list = runCatching { dev.tunnelDnsAddressesIpv4() }.getOrNull()
            if (list != null) {
                for (i in 0 until list.len()) {
                    list.get(i)?.substringBefore('/')?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            if (isEmpty()) add(FALLBACK_DNS_IPV4)
        }.filterNot { it == boundIpv4 }.ifEmpty { listOf(FALLBACK_DNS_IPV4) }

        val clientIpv6 = runCatching { dev.tunnelLocalAddressIpv6() }.getOrNull()
            ?.substringBefore('/')?.trim()?.takeIf { it.isNotBlank() }
        val boundIpv6 = clientIpv6 ?: ESCAPE_FALLBACK_ADDRESS_IPV6
        val rawDnsV6 = buildList {
            val list = runCatching { dev.tunnelDnsAddressesIpv6() }.getOrNull()
            if (list != null) {
                for (i in 0 until list.len()) {
                    list.get(i)?.substringBefore('/')?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            if (isEmpty()) add(FALLBACK_DNS_IPV6)
        }.filterNot { it == boundIpv6 }.ifEmpty { listOf(FALLBACK_DNS_IPV6) }

        return DesiredTunnelConfig(
            isEscape = isEscape,
            clientIpv4 = clientIpv4,
            clientIpv6 = clientIpv6,
            dnsIpv4s = rawDnsV4,
            dnsIpv6s = rawDnsV6,
            bypassLan = activeConfig.bypassLan,
            bypassIran = activeConfig.bypassIran,
            perAppEnabled = activeConfig.perAppEnabled,
            perAppBypass = activeConfig.perAppBypass,
            perAppPackages = activeConfig.perAppPackages.toSet()
        )
    }

    private fun reconcileTunnel(forceRebuild: Boolean = false): Boolean {
        if (destroyed || manualStop) return false
        if (prepare(this) != null) {
            Log.w(TAG, "VpnService permission missing")
            return false
        }
        val dev = UrnetworkSdkRuntime.deviceLocal ?: return false
        val desired = desiredConfiguration(dev)
        if (!forceRebuild && ioLoop != null && appliedConfig == desired) {
            return true
        }
        return updateTunnelInterface(dev, desired)
    }

    private fun updateTunnelInterface(dev: DeviceLocal, desired: DesiredTunnelConfig): Boolean {
        return try {
            val mtu = runCatching { Sdk.getDefaultTunnelMtu() }.getOrDefault(1420).coerceIn(1280, 1500)
            val boundIpv4 = desired.clientIpv4 ?: ESCAPE_FALLBACK_ADDRESS
            val boundIpv6 = desired.clientIpv6 ?: ESCAPE_FALLBACK_ADDRESS_IPV6
            val v6Prefix = runCatching { Sdk.getTunnelLocalPrefixLengthIpv6().toInt() }
                .getOrDefault(64).coerceIn(1, 128)

            val builder = Builder()
                .setSession("URnetwork")
                .setMtu(mtu)
                .setBlocking(false)
                .setUnderlyingNetworks(null)
                .allowFamily(AF_INET)
                .allowFamily(AF_INET6)
                .addAddress(boundIpv4, 32)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            if (!desired.isEscape) {
                applyPerAppRules(builder, desired)
                desired.dnsIpv4s.forEach { dns -> runCatching { builder.addDnsServer(dns) } }

                runCatching {
                    builder.addAddress(boundIpv6, v6Prefix)
                    desired.dnsIpv6s.forEach { dns -> builder.addDnsServer(dns) }
                }

                applyIpv4CaptureRoutes(builder, boundIpv4, desired.dnsIpv4s, desired)
                vpnIpv6CaptureRoutes().forEach { route ->
                    runCatching { builder.addRoute(route.address, route.prefixLength) }
                }
            }

            val pfd = builder.establish()
            if (pfd == null) {
                Log.w(TAG, "Builder.establish() returned null; scheduling retry")
                scheduleTunnelRetry()
                return false
            }

            val previousLoop = ioLoop
            var createdLoop: IoLoop? = null
            createdLoop = UrnetworkSdkRuntime.startIoLoop(pfd.detachFd()) {
                main.post {
                    if (ioLoop === createdLoop) {
                        ioLoop = null
                        appliedConfig = null
                        runCatching { UrnetworkSdkRuntime.deviceLocal?.setTunnelStarted(false) }
                        if (!destroyed && !manualStop && UrnetworkSdkRuntime.serviceRunning) {
                            Log.w(TAG, "Active IoLoop ended; scheduling tunnel rebuild")
                            scheduleTunnelRetry()
                        }
                    }
                }
            }

            if (createdLoop == null) {
                scheduleTunnelRetry()
                return false
            }

            ioLoop = createdLoop
            appliedConfig = desired
            cancelTunnelRetry()
            dev.tunnelStarted = true
            runCatching { previousLoop?.close() }
            Log.i(
                TAG,
                "Tunnel applied escape=${desired.isEscape} mtu=$mtu v4=$boundIpv4 v6=$boundIpv6"
            )
            true
        } catch (t: Throwable) {
            Log.e(TAG, "updateTunnelInterface failed", t)
            scheduleTunnelRetry()
            false
        }
    }

    private fun scheduleTunnelRetry() {
        if (destroyed || manualStop || retryRunnable != null) return
        val delayMs = minOf(30_000L, 500L shl retryFailures.coerceAtMost(6))
        retryFailures = (retryFailures + 1).coerceAtMost(10)
        val r = Runnable {
            retryRunnable = null
            if (!destroyed && !manualStop && UrnetworkSdkRuntime.serviceRunning) {
                reconcileTunnel()
            }
        }
        retryRunnable = r
        main.postDelayed(r, delayMs)
    }

    private fun cancelTunnelRetry() {
        retryRunnable?.let(main::removeCallbacks)
        retryRunnable = null
        retryFailures = 0
    }

    private fun stopTunnel() {
        val currentLoop = ioLoop
        ioLoop = null
        appliedConfig = null
        runCatching { UrnetworkSdkRuntime.deviceLocal?.setTunnelStarted(false) }
        runCatching { currentLoop?.close() }
    }

    private fun stopSelfCleanly(error: String?) {
        UrnetworkSdkRuntime.serviceRunning = false
        cancelTunnelRetry()
        detachDeviceListeners()
        UrnetworkSdkRuntime.stopConnection()
        stopTunnel()
        if (!error.isNullOrBlank()) {
            UrnetworkCoreService.activeInstance?.emitSessionEvent(JSONObject().apply {
                put("type", "error")
                put("error", error)
            })
        }
        UrnetworkSdkRuntime.notifyStatus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun applyIpv4CaptureRoutes(
        builder: Builder,
        boundIpv4: String,
        dnsAddresses: List<String>,
        desired: DesiredTunnelConfig
    ) {
        val rfc1918 = IpCidrExclusion.LAN_CIDRS.filter {
            it.ip == "10.0.0.0" || it.ip == "172.16.0.0" || it.ip == "192.168.0.0"
        }
        val rawExclusions = buildList {
            addAll(rfc1918)
            if (desired.bypassLan) addAll(IpCidrExclusion.LAN_CIDRS)
            if (desired.bypassIran) addAll(IpCidrExclusion.IRAN_CIDRS)
        }.distinct()

        val exclusions = IpCidrExclusion.filterSafeExclusions(
            rawExclusions,
            listOf(boundIpv4) + dnsAddresses
        )
        if (exclusions.isEmpty()) {
            builder.addRoute("0.0.0.0", 0)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.addRoute("0.0.0.0", 0)
            exclusions.forEach { cidr ->
                runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByName(cidr.ip), cidr.prefix)) }
            }
        } else {
            val remaining = IpCidrExclusion.subtractFromBase("0.0.0.0", 0, exclusions)
            if (remaining.isEmpty()) {
                builder.addRoute("0.0.0.0", 0)
            } else {
                remaining.forEach { cidr -> builder.addRoute(cidr.ip, cidr.prefix) }
            }
        }
    }

    private fun applyPerAppRules(builder: Builder, desired: DesiredTunnelConfig) {
        if (!desired.perAppEnabled) {
            builder.addDisallowedApplication(packageName)
            return
        }
        val selected = desired.perAppPackages - packageName
        if (!desired.perAppBypass) {
            var added = 0
            for (pkg in selected) {
                try {
                    builder.addAllowedApplication(pkg)
                    added++
                } catch (_: PackageManager.NameNotFoundException) {
                }
            }
            if (added > 0) return
        }
        builder.addDisallowedApplication(packageName)
        if (desired.perAppBypass) {
            for (pkg in selected) {
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pickBestPhysicalNetwork(cm: ConnectivityManager): Pair<Network, NetworkCapabilities>? {
        val nets = cm.allNetworks.mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } }
            .filter { (_, caps) ->
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        val validated = nets.filter { (_, caps) ->
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        }
        val pool = validated.ifEmpty { nets }
        return pool.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
            ?: pool.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
            ?: pool.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
    }

    private fun watchNetwork() {
        stopWatchingNetwork()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            private var lastTransport: Int? = null

            private fun handleNetworkActive(network: Network, caps: NetworkCapabilities) {
                val transport = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
                    else -> 0
                }
                val switched = (current != null && current != network) ||
                    (lastTransport != null && lastTransport != transport) ||
                    osOffline
                current = network
                lastTransport = transport
                osOffline = false
                UrnetworkSdkRuntime.updateNetworkCountryCode(this@UrnetworkVpnService)
                runCatching { UrnetworkSdkRuntime.deviceLocal?.setOffline(false) }
                if (switched) {
                    runCatching { UrnetworkSdkRuntime.deviceLocal?.notifyNetworkChange() }
                    main.post { reconcileTunnel() }
                }
            }

            override fun onAvailable(network: Network) {
                val caps = cm.getNetworkCapabilities(network) ?: return
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                handleNetworkActive(network, caps)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return
                if (network == current || current == null) {
                    handleNetworkActive(network, caps)
                }
            }

            override fun onLost(network: Network) {
                if (current != null && network != current) return
                val backup = pickBestPhysicalNetwork(cm)
                if (backup != null) {
                    handleNetworkActive(backup.first, backup.second)
                    return
                }
                current = null
                lastTransport = null
                osOffline = true
                runCatching { UrnetworkSdkRuntime.deviceLocal?.setOffline(true) }
                runCatching { UrnetworkSdkRuntime.deviceLocal?.notifyNetworkChange() }
                main.post { reconcileTunnel() }
            }
        }
        networkCallback = cb
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                cm.registerBestMatchingNetworkCallback(req, cb, main)
            } else {
                cm.registerDefaultNetworkCallback(cb)
            }
        }
    }

    private fun stopWatchingNetwork() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(ConnectivityManager::class.java)
        runCatching { cm?.unregisterNetworkCallback(cb) }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "URnetwork VPN",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notif = buildNotification(UrnetworkSdkRuntime.buildSnapshot(), "")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun buildNotification(snap: UrnetworkStatusSnapshot, speedLine: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            901,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_URNETWORK_TAB, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            902,
            Intent(this, UrnetworkVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val locLabel = snap.exitCountryName.ifBlank { snap.selectedLocationName }.ifBlank { "URnetwork P2P" }
        val title = when (snap.phase) {
            UrnetworkVpnPhase.CONNECTED -> "URnetwork · $locLabel"
            UrnetworkVpnPhase.CONNECTING -> "URnetwork · Connecting…"
            else -> "URnetwork VPN"
        }
        val text = speedLine.ifBlank {
            if (snap.exitIp.isNotBlank()) "Exit: ${snap.exitIp}" else "Decentralized P2P Encrypted Tunnel"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_tile_urnetwork)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .addAction(0, "Disconnect", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun emitStartSession(snap: UrnetworkStatusSnapshot) {
        val sid = "ur_${System.currentTimeMillis()}"
        sessionId = sid
        UrnetworkCoreService.activeInstance?.emitSessionEvent(JSONObject().apply {
            put("type", "start")
            put("id", sid)
            put("server", snap.exitCountryName.ifBlank { snap.selectedLocationName }.ifBlank { "URnetwork P2P" })
            put("flag", countryFlag(snap.exitCountryCode))
            put("exit_ip", snap.exitIp)
            put("protocol", if (snap.protocol.vlessEnabled) "URnetwork + VLESS" else "URnetwork P2P")
            if (snap.livePingMs > 0) put("latency_ms", snap.livePingMs)
        })
    }

    private fun emitUpdateSession(snap: UrnetworkStatusSnapshot) {
        val sid = sessionId ?: return
        UrnetworkCoreService.activeInstance?.emitSessionEvent(JSONObject().apply {
            put("type", "update")
            put("id", sid)
            put("exit_ip", snap.exitIp)
            if (snap.livePingMs > 0) put("latency_ms", snap.livePingMs)
            put("rx", sessionRxBytes)
            put("tx", sessionTxBytes)
        })
    }

    private fun emitEndSession(status: String) {
        val sid = sessionId ?: return
        sessionId = null
        UrnetworkCoreService.activeInstance?.emitSessionEvent(JSONObject().apply {
            put("type", "end")
            put("id", sid)
            put("status", status)
            put("rx", sessionRxBytes)
            put("tx", sessionTxBytes)
        })
    }

    private fun formatRate(bps: Long): String {
        val b = bps.coerceAtLeast(0L)
        return when {
            b < 1024L -> "${b} B/s"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", b / 1024.0)
            else -> String.format(Locale.US, "%.2f MB/s", b / (1024.0 * 1024.0))
        }
    }

    private fun countryFlag(code: String): String {
        val c = code.trim().uppercase()
        if (c.length != 2) return "🌐"
        val first = Character.codePointAt(c, 0) - 0x41 + 0x1F1E6
        val second = Character.codePointAt(c, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }

    // ---------- Official VpnRoutes.kt IPv6 carving ----------

    private data class VpnRoute(val address: String, val prefixLength: Int)

    private data class Prefix(val network: BigInteger, val length: Int, val bits: Int) {
        private fun mask(length: Int): BigInteger =
            BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
                .shiftRight(length)
                .shiftLeft(length)
                .and(BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE))

        fun normalized(): Prefix = Prefix(network.and(mask(bits - length)), length, bits)

        fun contains(address: BigInteger): Boolean =
            address.and(mask(bits - length)) == network

        fun containsPrefix(other: Prefix): Boolean =
            length <= other.length && contains(other.network)

        private fun children(): Pair<Prefix, Prefix> {
            val childLength = length + 1
            val high = network.setBit(bits - childLength)
            return Pair(Prefix(network, childLength, bits), Prefix(high, childLength, bits))
        }

        fun exclude(excluded: Prefix): List<Prefix> {
            if (!containsPrefix(excluded) && !excluded.containsPrefix(this)) {
                return listOf(this)
            }
            if (excluded.containsPrefix(this)) {
                return listOf()
            }
            val (low, high) = children()
            val (keep, descend) = if (low.containsPrefix(excluded)) Pair(high, low) else Pair(low, high)
            return listOf(keep) + descend.exclude(excluded)
        }

        fun toRoute(): VpnRoute {
            val bytes = ByteArray(bits / 8)
            val value = network.toByteArray()
            val copy = minOf(value.size, bytes.size)
            System.arraycopy(value, value.size - copy, bytes, bytes.size - copy, copy)
            return VpnRoute(InetAddress.getByAddress(bytes).hostAddress.orEmpty(), length)
        }
    }

    private fun vpnIpv6CaptureRoutes(): List<VpnRoute> {
        val exclusions = listOf(
            VpnRoute("fe80::", 10),
            VpnRoute("fc00::", 7),
            VpnRoute("ff00::", 8),
            VpnRoute("::1", 128)
        )
        var routes = listOf(Prefix(BigInteger(1, InetAddress.getByName("::").address), 0, 128).normalized())
        for (ex in exclusions) {
            val p = Prefix(BigInteger(1, InetAddress.getByName(ex.address).address), ex.prefixLength, 128).normalized()
            routes = routes.flatMap { it.exclude(p) }
        }
        return routes.map { it.toRoute() }
    }

    companion object {
        private const val TAG = "UrnetworkVpnService"
        private const val CHANNEL_ID = "urnetwork_vpn_channel"
        private const val NOTIFICATION_ID = 4207

        private const val ESCAPE_FALLBACK_ADDRESS = "192.0.2.1"
        private const val ESCAPE_FALLBACK_ADDRESS_IPV6 = "2001:db8::1"
        private const val FALLBACK_DNS_IPV4 = "65.49.70.65"
        private const val FALLBACK_DNS_IPV6 = "2001:db8::65:49:70:65"

        const val ACTION_START = "com.mlmvpn.scanner.urnetwork.START"
        const val ACTION_STOP = "com.mlmvpn.scanner.urnetwork.STOP"
        const val ACTION_RECONNECT = "com.mlmvpn.scanner.urnetwork.RECONNECT"
        const val EXTRA_CONFIG_JSON = "extra_config_json"
        const val EXTRA_BEST_AVAILABLE = "extra_best_available"
        const val EXTRA_LOC_ID = "extra_loc_id"
        const val EXTRA_TRANSPORT_MODE = "extra_transport_mode"
    }
}
