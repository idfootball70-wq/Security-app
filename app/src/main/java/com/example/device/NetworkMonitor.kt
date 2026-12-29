package com.example.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.data.model.NetworkKind
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

data class LiveNetworkStatus(
    val connected: Boolean = false,
    val kind: NetworkKind = NetworkKind.OFFLINE,
    val detail: String = "Offline"
)

class NetworkMonitor(private val context: Context) {

    fun currentStatus(): LiveNetworkStatus {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return LiveNetworkStatus(false, NetworkKind.UNKNOWN, "Unavailable")
        val network = cm.activeNetwork ?: return LiveNetworkStatus(false, NetworkKind.OFFLINE, "No Internet")
        val caps = cm.getNetworkCapabilities(network)
            ?: return LiveNetworkStatus(false, NetworkKind.OFFLINE, "Offline")
        return buildStatus(caps)
    }

    fun observeNetworkStatus(): Flow<LiveNetworkStatus> = callbackFlow {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            trySend(LiveNetworkStatus(false, NetworkKind.UNKNOWN, "Unavailable"))
            close()
            return@callbackFlow
        }

        // Emit immediate state
        trySend(currentStatus())

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = cm.getNetworkCapabilities(network)
                if (caps != null) {
                    trySend(buildStatus(caps))
                } else {
                    trySend(currentStatus())
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(buildStatus(networkCapabilities))
            }

            override fun onLost(network: Network) {
                trySend(currentStatus())
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        try {
            cm.registerNetworkCallback(request, callback)
        } catch (_: Exception) {
            try {
                cm.registerDefaultNetworkCallback(callback)
            } catch (_: Exception) {
                trySend(currentStatus())
            }
        }

        awaitClose {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
    }.distinctUntilChanged()

    private fun buildStatus(caps: NetworkCapabilities): LiveNetworkStatus {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (!hasInternet) {
            return LiveNetworkStatus(false, NetworkKind.OFFLINE, "No Internet")
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                LiveNetworkStatus(
                    connected = true,
                    kind = NetworkKind.CELLULAR,
                    detail = if (validated) "Mobile Data • Ready" else "Mobile Data • Connecting"
                )
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                LiveNetworkStatus(
                    connected = true,
                    kind = NetworkKind.WIFI,
                    detail = if (validated) "Wi-Fi • Ready" else "Wi-Fi • Connecting"
                )
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                LiveNetworkStatus(
                    connected = true,
                    kind = NetworkKind.ETHERNET,
                    detail = "Ethernet • Ready"
                )
            else ->
                LiveNetworkStatus(
                    connected = true,
                    kind = NetworkKind.UNKNOWN,
                    detail = "Internet Connected"
                )
        }
    }
}
