package com.mlmvpn.scanner.quick

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.mlmvpn.scanner.R

/**
 * Unified helper to inspect, enable/add, and disable/remove Quick Settings tiles
 * (`TunnelBear AS`, `Mozilla AS`, `URnetwork AS`).
 */
object QuickTileHelper {

    fun isTileEnabled(context: Context, serviceClass: Class<out TileService>): Boolean {
        val pm = context.applicationContext.packageManager
        val comp = ComponentName(context.applicationContext, serviceClass)
        val state = runCatching { pm.getComponentEnabledSetting(comp) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    }

    fun enableAndRequestAddTile(
        context: Context,
        serviceClass: Class<out TileService>,
        label: String,
        isFa: Boolean,
        iconRes: Int = R.drawable.ic_qs_tile_as,
        onResult: (String) -> Unit
    ) {
        val app = context.applicationContext
        val pm = app.packageManager
        val comp = ComponentName(app, serviceClass)
        runCatching {
            pm.setComponentEnabledSetting(
                comp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            TileService.requestListeningState(app, comp)
        }

        if (Build.VERSION.SDK_INT >= 33) {
            val sbm = app.getSystemService(StatusBarManager::class.java)
            if (sbm == null) {
                onResult(
                    if (isFa) "✅ دکمه «$label» فعال شد؛ از ویرایش کنترل سنتر اضافه کنید."
                    else "✅ «$label» enabled; add it from Quick Settings edit."
                )
                return
            }
            sbm.requestAddTileService(
                comp,
                label,
                Icon.createWithResource(app, iconRes),
                ContextCompat.getMainExecutor(app)
            ) { statusCode ->
                val msg = when (statusCode) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        if (isFa) "✅ دکمه «$label» با موفقیت به کنترل سنتر اضافه شد."
                        else "✅ «$label» added to Quick Settings."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        if (isFa) "دکمه «$label» از قبل در کنترل سنتر فعال است."
                        else "«$label» is already in Quick Settings."
                    else ->
                        if (isFa) "سرویس «$label» فعال شد؛ از ویرایش کنترل سنتر آن را اضافه کنید."
                        else "«$label» is enabled; drag it from Quick Settings Edit."
                }
                onResult(msg)
            }
        } else {
            onResult(
                if (isFa) "✅ سرویس «$label» فعال شد. پنل بالا را پایین بکشید، مداد (ویرایش) را بزنید و «$label» را اضافه کنید."
                else "✅ «$label» enabled. Swipe down Quick Settings, tap Edit, and drag «$label»."
            )
        }
    }

    fun disableTile(
        context: Context,
        serviceClass: Class<out TileService>,
        label: String,
        isFa: Boolean,
        onDone: (String) -> Unit
    ) {
        val app = context.applicationContext
        val pm = app.packageManager
        val comp = ComponentName(app, serviceClass)
        runCatching {
            pm.setComponentEnabledSetting(
                comp,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
        onDone(
            if (isFa) "🗑️ دکمه «$label» از کنترل سنتر گوشی غیرفعال و حذف شد."
            else "🗑️ «$label» disabled and removed from Quick Settings."
        )
    }
}
