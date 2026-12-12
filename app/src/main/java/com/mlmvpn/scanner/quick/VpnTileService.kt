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
import com.mlmvpn.scanner.openvpn.ConnectionPhase
import com.mlmvpn.scanner.openvpn.OpenVpnRepository
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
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
 * Dedicated Android Control Center (Quick Settings) tile strictly for TunnelBear / OpenVPN (`VPN AS`).
 * Isolated from `MozillaTileService` (`Mozilla AS`) so each tile reflects and toggles its own VPN engine cleanly.
 */
class VpnTileService : TileService() {
    private var watch: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        VpnPrefs.load(applicationContext)
        update()
        watch?.cancel()
        watch = scope.launch {
            combine(
                OpenVpnRuntime.connection,
                SmartConnector.busy,
                OpenVpnRuntime.blocking,
                VpnPrefs.useSmartTile
            ) { _, _, _, _ -> }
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
        VpnPrefs.load(app)

        val o = OpenVpnRuntime.connection.value
        val openVpnInTb = o.active && o.workspaceId.isNullOrBlank()
        val openVpnEngaged = SmartConnector.busy.value || openVpnInTb || OpenVpnRuntime.blocking.value

        if (openVpnEngaged) {
            // Disconnect/cancel OpenVPN ONLY (leave Mozilla untouched if it wasn't running)
            SmartConnector.manualDisconnectRequested.value = true
            scope.launch {
                SmartConnector.stopForEngineSwitch(app)
                update()
            }
            return
        }

        if (VpnService.prepare(this) != null) {
            val i = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_SMART, true)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this,
                        812,
                        i,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(i)
            }
            return
        }

        val useSmartTile = VpnPrefs.useSmartTile.value
        if (useSmartTile) {
            SmartConnector.start(app)
        } else {
            val repo = OpenVpnRepository.get(app)
            val data = repo.data.value
            val tbProfiles = com.mlmvpn.scanner.openvpn.WorkspaceIsolationPolicy.filterProfiles(data.profiles, null)
            val profile = tbProfiles.firstOrNull { it.id == data.selectedProfile } ?: tbProfiles.firstOrNull()
            if (profile != null) {
                val account = SmartConnector.accountFor(data, profile)
                    ?: com.mlmvpn.scanner.openvpn.WorkspaceIsolationPolicy.filterAccounts(data.accounts, null).firstOrNull()?.id
                    ?: OpenVpnRuntime.SELF
                SmartConnector.connectOpenVpn(app, profile.id, account, workspaceId = null)
            } else {
                // No profiles yet -> open app so user can add one
                val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivityAndCollapse(
                        PendingIntent.getActivity(this, 814, i, PendingIntent.FLAG_IMMUTABLE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(i)
                }
            }
        }
        update()
    }

    private fun update() {
        runCatching {
            val tile = qsTile ?: return@runCatching
            val o = OpenVpnRuntime.connection.value
            val inTb = o.workspaceId.isNullOrBlank()
            val connected = inTb && o.phase == ConnectionPhase.CONNECTED && o.detail == null
            val working = SmartConnector.busy.value || (inTb && (o.active || o.phase == ConnectionPhase.CONNECTING))
            val blocking = OpenVpnRuntime.blocking.value
            val isFa = LocaleHelper.getLanguage(this) == "fa"

            tile.state = if (connected || working || blocking) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = "TunnelBear AS"
            if (Build.VERSION.SDK_INT >= 23) {
                tile.icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_qs_tile_tunnelbear)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                tile.subtitle = when {
                    connected -> if (isFa) "وصل" else "Connected"
                    SmartConnector.busy.value -> if (isFa) "تست پینگ…" else "Pinging…"
                    working -> if (isFa) "در حال اتصال…" else "Connecting…"
                    blocking -> if (isFa) "کیل سوئیچ" else "Kill Switch"
                    VpnPrefs.useSmartTile.value -> if (isFa) "هوشمند" else "Smart"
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
                    ComponentName(c.applicationContext, VpnTileService::class.java)
                )
            }
        }
    }
}
