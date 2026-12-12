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
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.urnetwork.UrnetworkVpnPhase
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Dedicated Android Control Center (Quick Settings) tile strictly for URnetwork (`URnetwork AS`).
 */
class UrnetworkTileService : TileService() {
    private var watch: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        val app = applicationContext
        VpnPrefs.load(app)
        NetworkWatch.start(app)
        UrnetworkManager.init(app)
        update()
        watch?.cancel()
        watch = scope.launch {
            combine(
                UrnetworkManager.vpnPhase,
                UrnetworkManager.serviceRunning,
                UrnetworkManager.status,
                UrnetworkManager.error,
                VpnPrefs.urnetworkUseSmartTile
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
        UrnetworkManager.init(app)

        val phase = UrnetworkManager.vpnPhase.value
        val active = UrnetworkManager.serviceRunning.value ||
            phase == UrnetworkVpnPhase.CONNECTED ||
            phase == UrnetworkVpnPhase.CONNECTING

        if (active) {
            UrnetworkManager.disconnectVpn(app)
            update()
            return
        }

        if (VpnService.prepare(this) != null) {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_URNETWORK_CONNECT, true)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this,
                        814,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                collapseAndLaunchLegacy(intent)
            }
            return
        }

        if (VpnPrefs.urnetworkUseSmartTile.value) {
            UrnetworkManager.smartConnectVpn(app)
        } else {
            UrnetworkManager.manualConnectVpn(app)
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
            val phase = UrnetworkManager.vpnPhase.value
            val connected = phase == UrnetworkVpnPhase.CONNECTED
            val connecting = phase == UrnetworkVpnPhase.CONNECTING
            val isFa = LocaleHelper.getLanguage(this) == "fa"
            val snap = UrnetworkManager.status.value
            val exitLabel = snap.exitCountryCode.takeIf { it.length == 2 }
                ?: snap.selectedLocationName.takeIf { it.isNotBlank() }?.take(14)

            tile.state = if (connected || connecting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = "URnetwork AS"
            if (Build.VERSION.SDK_INT >= 23) {
                tile.icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_qs_tile_urnetwork)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                tile.subtitle = when {
                    connected && exitLabel != null -> if (isFa) "وصل · $exitLabel" else "Connected · $exitLabel"
                    connected -> if (isFa) "وصل" else "Connected"
                    connecting -> if (isFa) "در حال اتصال…" else "Connecting…"
                    phase == UrnetworkVpnPhase.ERROR -> if (isFa) "خطا در اتصال" else "Connect Error"
                    VpnPrefs.urnetworkUseSmartTile.value -> if (isFa) "خودکار (Best)" else "Best Available"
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
                    ComponentName(c.applicationContext, UrnetworkTileService::class.java)
                )
            }
        }
    }
}
