package dev.koft.veladl.torrent

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import android.os.StatFs
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.engine.resolveAndroidDownloadDirectory
import java.io.File
import java.net.Inet6Address
import java.util.concurrent.atomic.AtomicBoolean

class AndroidTorrentPlatformEnv(
    private val context: Context,
) : TorrentPlatformEnv {
    private val appContext = context.applicationContext
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun filesDir(): File = appContext.filesDir

    override fun cacheDir(): File = appContext.cacheDir

    override fun resolveDownloadDirectory(storageMode: DownloadStorageMode): File =
        resolveAndroidDownloadDirectory(appContext, storageMode)

    override fun availableFreeSpaceBytes(dir: File): Long =
        StatFs(dir.absolutePath).availableBytes

    override fun probeGlobalIpv6(): Ipv6ProbeResult {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val lp = activeNetwork?.let { runCatching { cm.getLinkProperties(it) }.getOrNull() }

        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val hasIpv6DefaultRoute = lp?.routes?.any { route ->
            val isDefaultV6 = route.isDefaultRoute && route.destination.address is Inet6Address
            if (!isDefaultV6) {
                false
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                route.type == RouteInfo.RTN_UNICAST
            } else {
                true
            }
        } ?: false

        val addresses = lp?.linkAddresses?.map { it.address }.orEmpty()
        val hasAnyUla = addresses.any { addr ->
            addr is Inet6Address && !addr.isLinkLocalAddress && (addr.address.firstOrNull()?.toInt()?.and(0xfe) == 0xfc)
        }
        val isVpnBlackholed = isVpn && !hasIpv6DefaultRoute
        val globalIpv6 = NetworkListenHelper.selectGlobalIpv6(
            addresses = addresses,
            hasIpv6DefaultRoute = hasIpv6DefaultRoute,
            isVpnBlackholed = isVpnBlackholed,
        )

        val reason = when {
            activeNetwork == null -> "无活跃网络"
            globalIpv6 != null -> "公网 IPv6 可用"
            isVpnBlackholed -> "当前 VPN 仅支持 IPv4（已自动屏蔽假双栈）"
            hasAnyUla -> "仅检测到内网 ULA (fd00::/8)，无公网 IPv6"
            !hasIpv6DefaultRoute -> "当前网络无 IPv6 默认路由"
            else -> "未检测到可用公网 IPv6"
        }
        return Ipv6ProbeResult(globalIpv6 = globalIpv6, reason = reason)
    }

    override fun registerNetworkChangeListener(onChange: () -> Unit) {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        if (networkCallback != null) return
        val seenInitial = AtomicBoolean(false)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!seenInitial.compareAndSet(false, true)) {
                    onChange()
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (seenInitial.get()) {
                    onChange()
                }
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        if (registered) {
            networkCallback = callback
        }
    }

    override fun unregisterNetworkChangeListener() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {
        }
    }
}
