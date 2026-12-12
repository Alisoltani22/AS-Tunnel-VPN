package com.mlmvpn.scanner.openvpn

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object OpenVpnRuntime {
    internal val mutable = MutableStateFlow(OpenVpnConnection())

    /** The "account" of a profile that brings its own credentials, or needs none. */
    const val SELF = "@profile"
    val connection = mutable.asStateFlow()
    /** The kill switch is holding the tunnel: traffic is blocked until the user reconnects or releases it. */
    val blocking = MutableStateFlow(false)
    @Volatile var minConnectUntilMs: Long = 0L
    @Volatile var minDisconnectUntilMs: Long = 0L

    fun markConnectInitiated() {
        minConnectUntilMs = System.currentTimeMillis() + 1_200L
    }

    fun connect(
        context: Context,
        profile: String,
        account: String,
        entryProfile: String? = null,
        workspaceId: String? = null
    ) {
        markConnectInitiated()
        val intent = Intent(context, OpenVpnService::class.java)
            .setAction(OpenVpnService.CONNECT)
            .putExtra("profile", profile)
            .putExtra("account", account)
        if (!entryProfile.isNullOrBlank() && entryProfile != profile) {
            intent.putExtra("entryProfile", entryProfile)
        }
        if (!workspaceId.isNullOrBlank()) {
            intent.putExtra("workspaceId", workspaceId)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun disconnect(context: Context) {
        val cur = connection.value
        if (cur.active || blocking.value) {
            val wasConnected = cur.phase == ConnectionPhase.CONNECTED
            minDisconnectUntilMs = if (wasConnected) System.currentTimeMillis() + 500L else 0L
            if (!OpenVpnService.isRunning && !blocking.value) {
                mutable.value = OpenVpnConnection()
                return
            }
            if (cur.active) {
                mutable.value = cur.copy(phase = ConnectionPhase.DISCONNECTING)
            }
            runCatching {
                context.startService(Intent(context, OpenVpnService::class.java).setAction(OpenVpnService.DISCONNECT))
            }.onFailure {
                blocking.value = false
                mutable.value = OpenVpnConnection()
            }
        } else if (cur.phase == ConnectionPhase.DISCONNECTING) {
            mutable.value = OpenVpnConnection()
        }
    }

    suspend fun release(context: Context) {
        if (!connection.value.active && !blocking.value) {
            if (connection.value.phase == ConnectionPhase.DISCONNECTING) {
                mutable.value = OpenVpnConnection()
            }
            return
        }
        disconnect(context)
        val cleared = kotlinx.coroutines.withTimeoutOrNull(4_000L) {
            while (connection.value.active || blocking.value) delay(40)
            true
        } == true
        if (!cleared) {
            blocking.value = false
            mutable.value = OpenVpnConnection()
        }
        val rem = minDisconnectUntilMs - System.currentTimeMillis()
        if (rem in 1..600L && !connection.value.active && !blocking.value) {
            delay(rem)
        }
    }
}
