package com.mlmvpn.scanner.engines.game.booster.memory

import android.content.Context

class NetworkKey(val key: String) {
    companion object {
        fun current(context: Context): NetworkKey = NetworkKey("wifi_default")
    }
}
