package dev.koft.veladl.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetworkType(val displayLabel: String) {
    NONE("未连接"),
    WIFI("Wi-Fi"),
    CELLULAR("移动网络"),
    OTHER("其他网络"),
}

data class NetworkSnapshot(
    val type: NetworkType,
    val isConnected: Boolean,
    val isMetered: Boolean,
) {
    val isCellular: Boolean
        get() = isConnected && type == NetworkType.CELLULAR

    val displayLabel: String
        get() = type.displayLabel

    companion object {
        val DISCONNECTED = NetworkSnapshot(
            type = NetworkType.NONE,
            isConnected = false,
            isMetered = false,
        )
    }
}

internal object NetworkStateClassifier {
    fun classify(
        hasInternet: Boolean,
        hasWifi: Boolean,
        hasEthernet: Boolean,
        hasCellular: Boolean,
        hasVpn: Boolean,
        isNotMetered: Boolean,
        activeNetworkMetered: Boolean,
    ): NetworkSnapshot {
        if (!hasInternet) return NetworkSnapshot.DISCONNECTED
        val type = when {
            hasWifi || hasEthernet -> NetworkType.WIFI
            hasCellular -> NetworkType.CELLULAR
            hasVpn -> if (activeNetworkMetered || !isNotMetered) NetworkType.CELLULAR else NetworkType.WIFI
            else -> NetworkType.OTHER
        }
        val isMetered = type == NetworkType.CELLULAR || !isNotMetered || activeNetworkMetered
        return NetworkSnapshot(
            type = type,
            isConnected = true,
            isMetered = isMetered,
        )
    }
}

interface NetworkMonitor {
    val state: StateFlow<NetworkSnapshot>
    fun currentSnapshot(): NetworkSnapshot = state.value
}

class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _state = MutableStateFlow(queryCurrentSnapshot())
    override val state: StateFlow<NetworkSnapshot> = _state.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _state.value = queryCurrentSnapshot()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
        ) {
            val cm = connectivityManager ?: return
            val active = runCatching { cm.activeNetwork }.getOrNull()
            _state.value = if (active == null || active == network) {
                val activeMetered = runCatching { cm.isActiveNetworkMetered }.getOrDefault(false)
                classifyFromCapabilities(networkCapabilities, activeMetered)
            } else {
                queryCurrentSnapshot()
            }
        }

        override fun onLost(network: Network) {
            val cm = connectivityManager ?: return
            val active = runCatching { cm.activeNetwork }.getOrNull()
            _state.value = if (active == null || active == network) {
                NetworkSnapshot.DISCONNECTED
            } else {
                queryCurrentSnapshot()
            }
        }
    }

    init {
        try {
            connectivityManager?.registerDefaultNetworkCallback(callback)
        } catch (_: Throwable) {
        }
    }

    fun close() {
        try {
            connectivityManager?.unregisterNetworkCallback(callback)
        } catch (_: Throwable) {
        }
    }

    private fun queryCurrentSnapshot(): NetworkSnapshot {
        val cm = connectivityManager ?: return NetworkSnapshot.DISCONNECTED
        val active = runCatching { cm.activeNetwork }.getOrNull() ?: return NetworkSnapshot.DISCONNECTED
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
            ?: return NetworkSnapshot.DISCONNECTED
        val activeMetered = runCatching { cm.isActiveNetworkMetered }.getOrDefault(false)
        return classifyFromCapabilities(caps, activeMetered)
    }

    private fun classifyFromCapabilities(
        caps: NetworkCapabilities,
        activeNetworkMetered: Boolean,
    ): NetworkSnapshot = NetworkStateClassifier.classify(
        hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        hasEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        hasCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        hasVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        isNotMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        activeNetworkMetered = activeNetworkMetered,
    )
}
