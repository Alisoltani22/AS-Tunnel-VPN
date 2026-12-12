package com.mlmvpn.scanner.quick

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mlmvpn.scanner.MainActivity
import com.mlmvpn.scanner.R
import com.mlmvpn.scanner.mozilla.MozillaFailureCodes
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.mozilla.MozillaVpnPhase
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Dedicated Android Control Center (Quick Settings) tile strictly for Mozilla VPN (`Mozilla AS`).
 * Uses either Mozilla Smart Connect or Mozilla Manual Connect depending on `VpnPrefs.mozillaUseSmartTile`,
 * and cleanly hands off the single Android VPN slot without racing against `SmartConnector.disconnectAll`.
 */
class MozillaTileService : TileService() {
    private var watch: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        val app = applicationContext
        VpnPrefs.load(app)
        NetworkWatch.start(app)
        MozillaManager.init(app)
        update()
        watch?.cancel()
        watch = scope.launch {
            combine(
                MozillaManager.vpnPhase,
                MozillaManager.serviceRunning,
                MozillaManager.pingingLocations,
                MozillaManager.status,
                MozillaManager.error,
                VpnPrefs.mozillaUseSmartTile
            ) { _ -> }
                .collect { update() }
        }
    }

    override fun onStopListening() {
        watch?.cancel()
        watch = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext
        NetworkWatch.start(app)
        MozillaManager.init(app)

        val phase = MozillaManager.vpnPhase.value
        val active = MozillaManager.serviceRunning.value ||
            phase == MozillaVpnPhase.CONNECTED ||
            phase == MozillaVpnPhase.CONNECTING

        if (active) {
            MozillaManager.disconnectVpn(app)
            update()
            return
        }

        if (VpnService.prepare(this) != null) {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_MOZILLA_CONNECT, true)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this,
                        813,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }

        // Do NOT call SmartConnector.disconnectAll() here (it asynchronously calls MozillaManager.stopIfRunning()!).
        // MozillaManager.smartConnectVpn / manualConnectVpn synchronously stop OpenVPN via stopOtherVpns() first.
        if (VpnPrefs.mozillaUseSmartTile.value) {
            MozillaManager.smartConnectVpn(app)
        } else {
            MozillaManager.manualConnectVpn(app)
        }
        update()
    }

    private fun update() {
        runCatching {
            val tile = qsTile ?: return@runCatching
            val phase = MozillaManager.vpnPhase.value
            val pinging = MozillaManager.pingingLocations.value
            val err = MozillaManager.error.value
            val connected = phase == MozillaVpnPhase.CONNECTED
            val connecting = phase == MozillaVpnPhase.CONNECTING || pinging
            val isFa = LocaleHelper.getLanguage(this) == "fa"
            val exitCode = MozillaManager.status.value.exit?.countryCode
                ?.takeIf { it.length == 2 }
                ?: MozillaManager.status.value.proxy?.countryCode?.takeIf { it.length == 2 }

            tile.state = if (connected || connecting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = "Mozilla AS"
            if (Build.VERSION.SDK_INT >= 23) {
                tile.icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_qs_tile_mozilla)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                tile.subtitle = when {
                    connected && exitCode != null -> if (isFa) "وصل · $exitCode" else "Connected · $exitCode"
                    connected -> if (isFa) "وصل" else "Connected"
                    pinging -> if (isFa) "تست پینگ…" else "Pinging…"
                    connecting -> if (isFa) "در حال اتصال…" else "Connecting…"
                    phase == MozillaVpnPhase.ERROR && err == MozillaFailureCodes.NO_ACCOUNT ->
                        if (isFa) "نیاز به حساب" else "Add Account"
                    phase == MozillaVpnPhase.ERROR ->
                        if (isFa) "خطا در اتصال" else "Connect Error"
                    VpnPrefs.mozillaUseSmartTile.value -> if (isFa) "هوشمند" else "Smart"
                    else -> if (isFa) "دستی" else "Manual"
                }
            }
            tile.updateTile()
        }
    }

    companion object {
        fun refresh(c: Context) {
            runCatching {
                requestListeningState(
                    c.applicationContext,
                    ComponentName(c.applicationContext, MozillaTileService::class.java)
                )
            }
        }
    }
}
