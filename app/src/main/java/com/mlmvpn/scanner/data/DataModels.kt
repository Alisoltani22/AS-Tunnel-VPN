package com.mlmvpn.scanner.data

import android.content.Context

class CloudManager(val context: Context) {
    fun loadedAccounts(): List<Any> = listOf("cloud_account")
}

class SecureStore(val context: Context)
