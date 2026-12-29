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
    val validated: Boolean = false,
    val kind: NetworkKind = NetworkKind.OFFLINE,
    val detail: String = "Offline",
    val dataSaverBlocked: Boolean = false
)

class NetworkMonitor(private val context: Context) {

    fun currentStatus(): LiveNetworkStatus {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return LiveNetworkStatus(false, false, NetworkKind.UNKNOWN, "Unavailable", false)
        val dataSaverBlocked = isDataSaverBlocking(cm)
        val network = cm.activeNetwork
            ?: return LiveNetworkStatus(false, false, NetworkKind.OFFLINE, "Connection Lost — No Internet", dataSaverBlocked)
        val caps = cm.getNetworkCapabilities(network)
            ?: return LiveNetworkStatus(false, false, NetworkKind.OFFLINE, "Connection Lost — Offline", dataSaverBlocked)
        return buildStatus(caps, dataSaverBlocked)
    }

    fun observeNetworkStatus(): Flow<LiveNetworkStatus> = callbackFlow {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            trySend(LiveNetworkStatus(false, false, NetworkKind.UNKNOWN, "Unavailable", false))
            close()
            return@callbackFlow
        }

        // Emit immediate state
        trySend(currentStatus())

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(currentStatus())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                // Only emit capabilities for the active default route to prevent stale Wi-Fi/Cell flapping
                val active = cm.activeNetwork
                if (active == null || active == network) {
                    trySend(buildStatus(networkCapabilities, isDataSaverBlocking(cm)))
                } else {
                    trySend(currentStatus())
                }
            }

            override fun onLost(network: Network) {
                trySend(currentStatus())
            }

            override fun onUnavailable() {
                trySend(LiveNetworkStatus(false, false, NetworkKind.OFFLINE, "Connection Lost — No Internet", isDataSaverBlocking(cm)))
            }
        }

        // Prefer registerDefaultNetworkCallback so Wi-Fi <-> Mobile Data handoffs report the real active route
        val registeredDefault = try {
            cm.registerDefaultNetworkCallback(callback)
            true
        } catch (_: Exception) {
            false
        }

        if (!registeredDefault) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            try {
                cm.registerNetworkCallback(request, callback)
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

    private fun isDataSaverBlocking(cm: ConnectivityManager): Boolean {
        return try {
            cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        } catch (_: Exception) {
            false
        }
    }

    private fun buildStatus(caps: NetworkCapabilities, dataSaverBlocked: Boolean): LiveNetworkStatus {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (!hasInternet) {
            return LiveNetworkStatus(false, false, NetworkKind.OFFLINE, "Connection Lost — No Internet", dataSaverBlocked)
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                LiveNetworkStatus(
                    connected = true,
                    validated = validated,
                    kind = NetworkKind.CELLULAR,
                    detail = when {
                        dataSaverBlocked -> "Mobile Data • Background Restricted"
                        validated -> "Mobile Data • Stable"
                        else -> "Mobile Data • Reconnecting…"
                    },
                    dataSaverBlocked = dataSaverBlocked
                )
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                LiveNetworkStatus(
                    connected = true,
                    validated = validated,
                    kind = NetworkKind.WIFI,
                    detail = if (validated) "Wi-Fi • Ready" else "Wi-Fi • Checking Internet…",
                    dataSaverBlocked = dataSaverBlocked
                )
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                LiveNetworkStatus(
                    connected = true,
                    validated = validated,
                    kind = NetworkKind.ETHERNET,
                    detail = "Ethernet • Ready",
                    dataSaverBlocked = dataSaverBlocked
                )
            else ->
                LiveNetworkStatus(
                    connected = true,
                    validated = validated,
                    kind = NetworkKind.UNKNOWN,
                    detail = "Internet Connected",
                    dataSaverBlocked = dataSaverBlocked
                )
        }
    }
}
