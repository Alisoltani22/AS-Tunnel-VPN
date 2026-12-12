package com.mlmvpn.scanner.mozilla

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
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
import android.util.Log
import androidx.core.app.NotificationCompat
import com.arman.firefoxvpn.Tun2Socks
import com.mlmvpn.scanner.MainActivity
import com.mlmvpn.scanner.R
import com.mlmvpn.scanner.openvpn.IpCidrExclusion
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.GeoLabel
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import mobile.Mobile
import java.net.InetAddress
import java.util.Locale

class MozillaVpnService : VpnService() {

    private val main = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var shownCountry: String? = null
    private var shownSpeed = ""
    private var shownOffline = false

    @Volatile private var offline = false
    @Volatile private var destroyed = false
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var lastRxBytes: Long = 0L
    @Volatile private var lastTxBytes: Long = 0L
    @Volatile private var sessionRxBytes: Long = 0L
    @Volatile private var sessionTxBytes: Long = 0L
    @Volatile private var lastRecordedCode: String = ""

    private val watchCountry = object : Runnable {
        override fun run() {
            if (destroyed || !MozillaManager.serviceRunning.value) return
            if (!Mobile.running()) {
                Log.e(TAG, "Mozilla core stopped; turning VPN off")
                turnOff(this@MozillaVpnService, "CORE_STOPPED")
                return
            }
            if (!Mobile.isOn()) {
                if (MozillaManager.isRetryingTunnel()) return
                val err = runCatching { Mobile.lastError() }.getOrNull().orEmpty()
                Log.w(TAG, "Mozilla connect ended: $err")
                turnOff(this@MozillaVpnService, err.ifEmpty { "CONNECTION_CLOSED" })
                return
            }
            if (Tun2Socks.ended()) {
                if (MozillaManager.isRetryingTunnel()) return
                Log.e(TAG, "Tun2Socks tunnel ended; turning VPN off")
                turnOff(this@MozillaVpnService, "TUNNEL_ENDED")
                return
            }

            val pending = Mobile.connectPending()
            val code = when {
                pending -> ""
                offline -> NO_NETWORK
                else -> Mobile.exitCountry()
            }
            val speed = if (VpnPrefs.showNotifSpeed.value && !offline && Mobile.running()) {
                formatSpeedLine(Mobile.speed())
            } else ""

            if (code != shownCountry || speed != shownSpeed || offline != shownOffline) {
                shownCountry = code
                shownSpeed = speed
                shownOffline = offline
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(code, speed))
            }

            if (code.length == 2 && sessionId == null) {
                startHistorySession(code)
            } else if (code.length == 2 && code != lastRecordedCode && sessionId != null) {
                // Country changed cleanly via location switch; start fresh history entry if needed
                endHistorySession("COMPLETED")
                startHistorySession(code)
            }

            serviceScope.launch {
                val status = runCatching { MozillaCoreClient.status(applicationContext) }.getOrNull()
                if (status != null) {
                    val curDown = status.traffic.totalDown
                    val curUp = status.traffic.totalUp
                    val dRx = if (curDown >= lastRxBytes) curDown - lastRxBytes else curDown
                    val dTx = if (curUp >= lastTxBytes) curUp - lastTxBytes else curUp
                    lastRxBytes = curDown
                    lastTxBytes = curUp
                    if (dRx > 0 || dTx > 0) {
                        sessionRxBytes += dRx
                        sessionTxBytes += dTx
                        MozillaDataUsageTracker.recordTraffic(applicationContext, dRx, dTx)
                    }
                    MozillaManager.onServicePollStatus(applicationContext, status, offline)
                }
            }

            val interval = when {
                MozillaManager.vpnPhase.value != MozillaVpnPhase.CONNECTED -> CONNECTING_POLL_MS
                VpnPrefs.showNotifSpeed.value -> SPEED_POLL_MS
                else -> COUNTRY_POLL_MS
            }
            main.postDelayed(this, interval)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        VpnPrefs.load(applicationContext)
        when (intent?.action) {
            ACTION_STOP -> {
                turnOff(this, null)
                return START_NOT_STICKY
            }
            ACTION_RECONNECT -> {
                if (MozillaManager.serviceRunning.value) {
                    if (!startTunnel()) {
                        turnOff(this, "TUNNEL_RECONNECT_FAILED")
                    }
                }
                return START_STICKY
            }
        }

        startInForeground()
        runCatching {
            MozillaCoreClient.startCoreBlocking(applicationContext, on = true)
            if (!Mobile.isOn()) {
                if (intent == null || intent.action == ACTION_START) {
                    Mobile.connect()
                    if (!Mobile.isOn()) Mobile.setOn(true)
                }
            }
            if (!Mobile.isOn()) {
                val err = runCatching { Mobile.lastError() }.getOrNull().orEmpty()
                turnOff(this, err.ifEmpty { "CORE_START_FAILED" })
                return START_NOT_STICKY
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed starting Mozilla Go core", e)
            turnOff(this, e.message ?: "CORE_START_FAILED")
            return START_NOT_STICKY
        }

        if (!startTunnel()) {
            turnOff(this, "VPN_PERMISSION")
            return START_NOT_STICKY
        }

        MozillaManager.onServiceStarted(this)
        offline = reportedDown
        lastRxBytes = 0L
        lastTxBytes = 0L
        sessionRxBytes = 0L
        sessionTxBytes = 0L
        main.removeCallbacks(watchCountry)
        main.post(watchCountry)
        watchNetwork()
        return START_STICKY
    }

    override fun onRevoke() {
        turnOff(this, null)
        super.onRevoke()
    }

    override fun onDestroy() {
        destroyed = true
        main.removeCallbacks(watchCountry)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        stopWatchingNetwork()
        stopTunnel()
        endHistorySession(if (MozillaManager.manualDisconnectRequested) "COMPLETED" else "INTERRUPTED")
        MozillaManager.onServiceStopped(service = this)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTunnel(): Boolean {
        if (prepare(this) != null) {
            Log.w(TAG, "Missing VpnService permission")
            return false
        }
        return try {
            NetworkWatch.refreshNow(applicationContext)
            val mtu = resolveTunnelMtu()
            val configPath = Mobile.tunConfig(mtu)
            val builder = Builder()
                .setSession("AS Tunnel · Mozilla VPN")
                .setMtu(mtu)
                .addAddress(TUN_ADDR_V4, 30)
                .addDnsServer(FAKE_DNS_V4)

            applyIpv4Routes(builder)
            applyIpv6Policy(builder)
            applyBypassPolicy(builder)
            applyPerAppRules(builder)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }
            NetworkWatch.activeNetwork.value?.let { phys ->
                runCatching { builder.setUnderlyingNetworks(arrayOf(phys)) }
            }

            val tun = builder.establish() ?: return false
            if (!Tun2Socks.start(configPath, tun)) {
                Log.e(TAG, "Tun2Socks failed to start")
                return false
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startTunnel error", t)
            false
        }
    }

    private fun stopTunnel() {
        runCatching { Tun2Socks.stop() }
        runCatching { Mobile.stopTun() }
    }

    private fun resolveTunnelMtu(): Int {
        val coreMtu = runCatching { Mobile.tunMTU() }.getOrDefault(0)
        if (coreMtu in 1280..1500) return coreMtu
        val prefMtu = if (VpnPrefs.mtuMode.value == "manual") {
            if (isWifiActive()) VpnPrefs.wifiMtu.value else VpnPrefs.mobileMtu.value
        } else {
            VpnPrefs.activeMtu.value ?: if (isWifiActive()) VpnPrefs.wifiMtu.value else VpnPrefs.mobileMtu.value
        }
        return prefMtu.coerceIn(1280, 1500)
    }

    private fun isWifiActive(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@any false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
    }

    private fun applyIpv4Routes(builder: Builder) {
        val bypassIr = VpnPrefs.bypassIranianWebsites.value
        val bypassLan = VpnPrefs.bypassLan.value
        val rawExclusions = buildList {
            if (bypassLan) addAll(IpCidrExclusion.LAN_CIDRS)
            if (bypassIr) addAll(IpCidrExclusion.IRAN_CIDRS)
        }
        // Protect FakeDNS and TUN gateway from EVER being excluded out of TUN!
        val exclusions = IpCidrExclusion.filterSafeExclusions(
            rawExclusions,
            listOf(TUN_ADDR_V4, FAKE_DNS_V4)
        )

        if (exclusions.isEmpty()) {
            builder.addRoute("0.0.0.0", 0)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.addRoute("0.0.0.0", 0)
            exclusions.forEach { cidr ->
                runCatching {
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(cidr.ip), cidr.prefix))
                }
            }
        } else {
            val remaining = IpCidrExclusion.subtractFromBase("0.0.0.0", 0, exclusions)
            if (remaining.isEmpty()) {
                builder.addRoute("0.0.0.0", 0)
            } else {
                remaining.forEach { cidr ->
                    builder.addRoute(cidr.ip, cidr.prefix)
                }
            }
        }
    }

    private fun applyIpv6Policy(builder: Builder) {
        if (VpnPrefs.blockIpv6.value || VpnPrefs.webrtcProtect.value) {
            // Sinkhole global IPv6 inside TUN (matching OpenVpnService) so WebRTC/carrier IPv6 cannot leak.
            runCatching {
                builder.addAddress("fd00:1::1", 128)
                builder.addRoute("2000::", 3)
            }
        } else {
            runCatching {
                builder.addAddress("fdfe:dcba:9876::1", 126)
                builder.addRoute("::", 0)
            }
        }
    }

    private fun applyBypassPolicy(builder: Builder) {
        val strict = VpnPrefs.strictTunnelDns.value ||
            VpnPrefs.killSwitch.value ||
            VpnPrefs.leakProtection.value ||
            VpnPrefs.webrtcProtect.value
        if (!strict) {
            builder.allowBypass()
        }
    }

    private fun applyPerAppRules(builder: Builder) {
        if (!VpnPrefs.perAppEnabled.value) {
            builder.addDisallowedApplication(packageName)
            return
        }
        val selected = VpnPrefs.perAppPackages.value - packageName
        if (!VpnPrefs.perAppBypass.value) {
            // Only selected apps use VPN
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
        // Always exclude our own app so Go core connects straight to Mozilla relays
        builder.addDisallowedApplication(packageName)
        if (VpnPrefs.perAppBypass.value) {
            for (pkg in selected) {
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                }
            }
        }
    }

    private fun watchNetwork() {
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            private var lastIsWifi: Boolean? = null
            private var lost = false

            private fun handleNetworkActive(network: Network, caps: NetworkCapabilities) {
                val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val changed = (current != null && current != network) || (current == null && lost) || reportedDown
                val transportChanged = lastIsWifi != null && lastIsWifi != isWifi
                current = network
                lastIsWifi = isWifi
                lost = false
                setUnderlyingNetworks(arrayOf(network))
                if (changed || transportChanged) {
                    NetworkWatch.refreshNow(applicationContext)
                    runCatching { Mobile.networkChanged(true) }
                    if (transportChanged) {
                        MozillaManager.onUnderlyingNetworkChanged(applicationContext, isWifi)
                    }
                    reportedDown = false
                }
                if (offline) {
                    offline = false
                    refreshNotification()
                }
            }

            override fun onAvailable(network: Network) {
                val cm = getSystemService(ConnectivityManager::class.java) ?: return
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
                if (network != current) return
                val cm = getSystemService(ConnectivityManager::class.java)
                val backup = cm?.let { pickBestPhysicalNetwork(it) }
                if (backup != null) {
                    val (backupNet, backupCaps) = backup
                    handleNetworkActive(backupNet, backupCaps)
                    return
                }
                current = null
                lastIsWifi = null
                lost = true
                setUnderlyingNetworks(null)
                runCatching { Mobile.networkChanged(false) }
                reportedDown = true
                offline = true
                refreshNotification()
            }
        }
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
                cm.registerBestMatchingNetworkCallback(request, callback, main)
            } else {
                cm.registerDefaultNetworkCallback(callback)
            }
            networkCallback = callback
            if (!hasInternetNetwork(cm)) {
                runCatching { Mobile.networkChanged(false) }
                reportedDown = true
                offline = true
                refreshNotification()
            }
        } catch (e: Exception) {
            Log.w(TAG, "watchNetwork failed", e)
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

    @Suppress("DEPRECATION")
    private fun hasInternetNetwork(cm: ConnectivityManager): Boolean =
        cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }

    private fun stopWatchingNetwork() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    private fun refreshNotification() {
        if (destroyed) return
        main.removeCallbacks(watchCountry)
        main.post(watchCountry)
    }

    private fun startHistorySession(countryCode: String) {
        val isFa = LocaleHelper.getLanguage(applicationContext) == "fa"
        val geo = GeoLabel.countryFromCode(countryCode, if (isFa) Locale("fa") else Locale("en"))
        val name = geo?.name ?: countryCode
        val flag = geo?.flag ?: "🌐"
        val id = "mozilla_${System.currentTimeMillis()}"
        sessionId = id
        lastRecordedCode = countryCode
        val exitIp = MozillaManager.status.value.exit?.ipv4?.takeIf { it.isNotBlank() }
        val pingMs = MozillaManager.livePingMs.value
            ?: MozillaManager.status.value.lastTest?.totalMs?.takeIf { it > 0 }?.toLong()
        val netKind = NetworkWatch.info.value?.kind
        MozillaHistoryStore.startSession(
            context = applicationContext,
            sessionId = id,
            serverName = name,
            serverFlag = flag,
            exitIp = exitIp,
            protocol = "Mozilla VPN",
            latencyMs = pingMs,
            networkType = netKind
        )
    }

    private fun endHistorySession(status: String) {
        val id = sessionId ?: return
        sessionId = null
        lastRecordedCode = ""
        val exitIp = MozillaManager.status.value.exit?.ipv4?.takeIf { it.isNotBlank() }
        MozillaHistoryStore.endSession(
            context = applicationContext,
            sessionId = id,
            finalStatus = status,
            exitIp = exitIp,
            rxBytes = sessionRxBytes,
            txBytes = sessionTxBytes
        )
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Mozilla VPN",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
        shownCountry = ""
        shownSpeed = ""
        shownOffline = false
        val notif = buildNotification("", "")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun buildNotification(code: String, speed: String): Notification {
        val isFa = LocaleHelper.getLanguage(this) == "fa"
        val openIntent = PendingIntent.getActivity(
            this,
            6120,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            6121,
            Intent(this, MozillaVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = when {
            code == NO_NETWORK -> if (isFa) "موزیلا VPN · بدون اینترنت" else "Mozilla VPN · No Internet"
            code.length == 2 -> {
                val geo = GeoLabel.countryFromCode(code, if (isFa) Locale("fa") else Locale("en"))
                val place = if (geo != null) "${geo.flag} ${geo.name}" else code
                if (isFa) "متصل به $place (موزیلا)" else "Connected to $place (Mozilla)"
            }
            else -> if (isFa) "موزیلا VPN · در حال اتصال…" else "Mozilla VPN · Connecting…"
        }
        val text = if (speed.isNotBlank()) speed else getString(R.string.app_name)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, if (isFa) "قطع اتصال" else "Disconnect", stopIntent)
            .build()
    }

    private fun formatSpeedLine(raw: String): String {
        val parts = raw.trim().split(',', ' ').filter { it.isNotBlank() }
        if (parts.size < 2) return ""
        val down = parts[0].toLongOrNull() ?: 0L
        val up = parts[1].toLongOrNull() ?: 0L
        if (down == 0L && up == 0L) return ""
        return "↓ ${formatRate(down)} · ↑ ${formatRate(up)}"
    }

    private fun formatRate(bytesPerSec: Long): String = when {
        bytesPerSec >= 1_048_576 -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576.0)
        bytesPerSec >= 1_024 -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1_024.0)
        else -> "$bytesPerSec B/s"
    }

    companion object {
        private const val TAG = "MozillaVpnService"
        private const val CHANNEL_ID = "mlmvpn_mozilla"
        private const val NOTIFICATION_ID = 612
        private const val TUN_ADDR_V4 = "172.19.0.1"
        private const val FAKE_DNS_V4 = "172.19.0.2"
        private const val NO_NETWORK = "-"
        private const val CONNECTING_POLL_MS = 500L
        private const val COUNTRY_POLL_MS = 2_000L
        private const val SPEED_POLL_MS = 1_000L

        const val ACTION_START = "com.mlmvpn.mozilla.START"
        const val ACTION_STOP = "com.mlmvpn.mozilla.STOP"
        const val ACTION_RECONNECT = "com.mlmvpn.mozilla.RECONNECT"

        @Volatile
        private var reportedDown = false

        fun turnOff(context: Context, errorCode: String? = null) {
            val app = context.applicationContext
            if (errorCode == null && !MozillaManager.isRetryingTunnel()) {
                MozillaManager.manualDisconnectRequested = true
            }
            runCatching { Tun2Socks.stop() }
            runCatching { Mobile.stopTun() }
            runCatching { Mobile.setOn(false) }
            runCatching { app.stopService(Intent(app, MozillaVpnService::class.java)) }
            MozillaManager.onServiceStopped(errorCode)
        }
    }
}
