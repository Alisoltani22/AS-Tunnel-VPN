package com.mlmvpn.scanner.openvpn

import androidx.annotation.Keep
import android.content.Context
import android.util.Log
import com.mlmvpn.scanner.store.StoreEngines
import com.mlmvpn.scanner.store.StoreFiles

@Keep
object OpenVpnNative {
    private const val TAG = "OpenVpnNative"
    private var checked: Boolean? = null

    @Synchronized
    fun available(context: Context): Boolean {
        if (checked == true) return true
        val ok = try {
            StoreEngines.loadLibrary("openvpn", "mlmopenvpn")
            apiVersion() == 1
        } catch (e: Throwable) {
            Log.e(TAG, "Native library load failed: ${e.message}", e)
            false
        }
        if (!ok) {
            runCatching {
                StoreFiles.quarantine(context, "openvpn", "Incompatible OpenVPN native interface; restart required")
            }
        }
        checked = ok
        return ok
    }

    fun resetCheck() {
        checked = null
    }

    external fun apiVersion(): Int
    external fun evaluate(config: String): String
    external fun create(): Long
    external fun run(handle: Long, config: String, username: String, password: String, callback: Any): String
    external fun stop(handle: Long)
    external fun release(handle: Long)
}
