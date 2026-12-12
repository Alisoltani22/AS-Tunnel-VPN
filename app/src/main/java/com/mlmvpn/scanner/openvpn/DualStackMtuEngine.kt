package com.mlmvpn.scanner.openvpn

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object DualStackMtuEngine {

    val networkDetails = MutableStateFlow("Detecting...")
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    suspend fun scanMTU(context: Context) = withContext(Dispatchers.IO) {
        if (!VpnPrefs.autoTune.value) return@withContext

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@withContext
        @Suppress("DEPRECATION")
        val physicalNet = cm.allNetworks.firstOrNull { net ->
            val c = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } ?: cm.allNetworks.firstOrNull { net ->
            val c = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } ?: cm.activeNetwork ?: return@withContext

        val caps = cm.getNetworkCapabilities(physicalNet) ?: return@withContext
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@withContext
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)

        val defaultMtu = if (isWifi) 1420 else 1360
        val discovered = MtuDiscovery.discoverBestMtu(defaultMtu = defaultMtu)

        if (isWifi) {
            networkDetails.value = "وای‌فای (Wi-Fi)"
            VpnPrefs.setWifiMtu(context, discovered)
            VpnPrefs.activeMtu.value = discovered
        } else {
            networkDetails.value = "اینترنت همراه (Cellular)"
            VpnPrefs.setMobileMtu(context, discovered)
            VpnPrefs.activeMtu.value = discovered
        }
    }

    @SuppressLint("MissingPermission")
    fun registerNetworkCallback(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        if (networkCallback != null) return

        try {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = cm.getNetworkCapabilities(network) ?: return
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                    engineScope.launch { scanMTU(context) }
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        engineScope.launch { scanMTU(context) }
                    }
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (_: Exception) {}
    }

    fun unregisterNetworkCallback(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            networkCallback?.let { cm.unregisterNetworkCallback(it) }
            networkCallback = null
        } catch (_: Exception) {}
    }
}
