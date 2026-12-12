package com.mlmvpn.scanner

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object CrashDiagnostics {
    private const val TAG = "CrashDiagnostics"

    private val _lastDiagnostic = MutableStateFlow<String?>(null)
    val lastDiagnostic: StateFlow<String?> = _lastDiagnostic

    fun init(context: Context) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val errorMsg = "Uncaught Exception in thread ${thread.name}: ${throwable.message}\n${Log.getStackTraceString(throwable)}"
            Log.e(TAG, errorMsg)
            _lastDiagnostic.value = errorMsg
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    fun logDiagnostic(reason: String, cause: Throwable? = null) {
        val msg = "$reason ${cause?.let { "\n" + Log.getStackTraceString(it) } ?: ""}"
        Log.e(TAG, msg)
        _lastDiagnostic.value = msg
    }
}
