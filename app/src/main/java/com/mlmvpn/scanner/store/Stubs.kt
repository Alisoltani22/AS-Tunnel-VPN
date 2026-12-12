package com.mlmvpn.scanner.store

import android.content.Context
import android.util.Log

/** Standalone build: the native library ships inside the APK (jniLibs), not from an engine store. */
object StoreEngines {
    fun loadLibrary(@Suppress("UNUSED_PARAMETER") engine: String, lib: String) {
        try {
            System.loadLibrary(lib)
        } catch (e: UnsatisfiedLinkError) {
            Log.w("OpenVPN", "Primary loadLibrary($lib) failed: ${e.message}")
            try {
                System.loadLibrary("mlmopenvpn")
            } catch (_: Throwable) {
                try {
                    System.loadLibrary("openvpn")
                } catch (_: Throwable) {
                    throw e
                }
            }
        }
    }
}

object StoreFiles {
    fun quarantine(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") engine: String, reason: String) {
        Log.w("OpenVPN", reason)
    }
}
