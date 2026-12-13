package com.example.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ConnectivityStatus(
    val isOnline: Boolean = true,
    val isValidated: Boolean = true,
    val isMetered: Boolean = false,
    val transportLabel: String = "Online"
)

class ConnectivityMonitor(context: Context) {
    private val cm = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _status = MutableStateFlow(queryCurrentStatus())
    val status: StateFlow<ConnectivityStatus> = _status.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _status.value = queryCurrentStatus()
        }

        override fun onLost(network: Network) {
            _status.value = queryCurrentStatus()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            _status.value = fromCapabilities(networkCapabilities)
        }
    }

    init {
        runCatching {
            cm?.registerDefaultNetworkCallback(callback)
        }
    }

    fun refresh() {
        _status.value = queryCurrentStatus()
    }

    private fun queryCurrentStatus(): ConnectivityStatus {
        val manager = cm ?: return ConnectivityStatus(isOnline = false, isValidated = false, transportLabel = "Offline")
        val net = manager.activeNetwork ?: return ConnectivityStatus(isOnline = false, isValidated = false, transportLabel = "Offline")
        val caps = manager.getNetworkCapabilities(net)
            ?: return ConnectivityStatus(isOnline = false, isValidated = false, transportLabel = "Offline")
        return fromCapabilities(caps)
    }

    private fun fromCapabilities(caps: NetworkCapabilities): ConnectivityStatus {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isOnline = hasInternet && validated
        val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val transport = when {
            !hasInternet -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> if (validated) "Wi-Fi" else "Wi-Fi (No Internet)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> if (validated) "Ethernet" else "Ethernet (Limited)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> if (validated) "Cellular" else "Cellular (No Internet)"
            else -> if (validated) "Online" else "Offline"
        }
        return ConnectivityStatus(
            isOnline = isOnline,
            isValidated = validated,
            isMetered = isMetered,
            transportLabel = transport
        )
    }

    fun release() {
        runCatching {
            cm?.unregisterNetworkCallback(callback)
        }
    }
}
