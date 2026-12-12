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
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.utils.LocaleHelper
import com.mlmvpn.scanner.windscribe.WindscribeManager
import com.mlmvpn.scanner.windscribe.WindscribeVpnPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Dedicated Android Control Center (Quick Settings) tile strictly for Windscribe (`Windscribe AS`).
 */
class WindscribeTileService : TileService() {
    private var watch: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        VpnPrefs.load(applicationContext)
        update()
        watch?.cancel()
        watch = scope.launch {
            combine(
                WindscribeManager.vpnPhase,
                WindscribeManager.serviceRunning,
                WindscribeManager.pingingLocations,
                WindscribeManager.selectedLocationId,
                VpnPrefs.windscribeUseSmartTile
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
        WindscribeManager.init(app)

        val phase = WindscribeManager.vpnPhase.value
        val active = WindscribeManager.serviceRunning.value ||
            phase == WindscribeVpnPhase.CONNECTED ||
            phase == WindscribeVpnPhase.CONNECTING

        if (active) {
            WindscribeManager.disconnectVpn(app)
            update()
            return
        }

        if (VpnService.prepare(this) != null) {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_WINDSCRIBE_CONNECT, true)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this,
                        818,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                collapseAndLaunchLegacy(intent)
            }
            return
        }

        if (VpnPrefs.windscribeUseSmartTile.value) {
            WindscribeManager.smartConnectVpn(app)
        } else {
            WindscribeManager.manualConnectVpn(app)
        }
        update()
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun collapseAndLaunchLegacy(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    private fun update() {
        runCatching {
            val tile = qsTile ?: return@runCatching
            val phase = WindscribeManager.vpnPhase.value
            val pinging = WindscribeManager.pingingLocations.value
            val connected = phase == WindscribeVpnPhase.CONNECTED
            val connecting = phase == WindscribeVpnPhase.CONNECTING || pinging
            val isFa = LocaleHelper.getLanguage(this) == "fa"
            val loc = WindscribeManager.locations.value.firstOrNull {
                it.id == WindscribeManager.selectedLocationId.value
            }

            tile.state = if (connected || connecting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = "Windscribe AS"
            tile.icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_qs_tile_as)
            if (Build.VERSION.SDK_INT >= 29) {
                tile.subtitle = when {
                    connected && loc != null -> if (isFa) "وصل · ${loc.countryCode}" else "Connected · ${loc.countryCode}"
                    connected -> if (isFa) "وصل" else "Connected"
                    pinging -> if (isFa) "تست پینگ…" else "Pinging…"
                    connecting -> if (isFa) "در حال اتصال…" else "Connecting…"
                    phase == WindscribeVpnPhase.ERROR -> if (isFa) "خطا در اتصال" else "Connect Error"
                    VpnPrefs.windscribeUseSmartTile.value -> if (isFa) "هوشمند" else "Smart"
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
                    ComponentName(c.applicationContext, WindscribeTileService::class.java)
                )
            }
        }
    }
}
