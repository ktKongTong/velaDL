package com.mgp.app.data.remote

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.Locale

enum class AppProxyMode(val label: String, val scheme: String) {
    DIRECT("直连", ""),
    HTTP("HTTP", "http"),
    SOCKS5("SOCKS5", "socks5"),
}

data class AppProxyConfig(
    val mode: AppProxyMode = AppProxyMode.DIRECT,
    val host: String = "",
    val port: Int = 0,
) {
    val isEnabled: Boolean
        get() = mode != AppProxyMode.DIRECT && host.isNotBlank() && port in 1..65535

    fun toUrlString(): String = if (!isEnabled) {
        ""
    } else {
        val formattedHost = if (':' in host && !host.startsWith('[')) "[$host]" else host
        "${mode.scheme}://$formattedHost:$port"
    }

    fun toSummaryLabel(): String = if (!isEnabled) "直连" else toUrlString()

    companion object {
        val DIRECT = AppProxyConfig()

        /**
         * Parses a user-entered proxy string such as `127.0.0.1:7890`, `http://127.0.0.1:7890`,
         * `socks5://127.0.0.1:7890`, or `[::1]:7890`.
         *
         * Returns [DIRECT] for blank input or [AppProxyMode.DIRECT]. Returns `null` when
         * non-blank input cannot be parsed into a valid host and port in `1..65535`.
         */
        fun parse(raw: String, fallbackMode: AppProxyMode = AppProxyMode.HTTP): AppProxyConfig? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return DIRECT
            val (mode, hostPortPart) = when {
                trimmed.startsWith("http://", ignoreCase = true) ->
                    AppProxyMode.HTTP to trimmed.substring(7)
                trimmed.startsWith("socks5://", ignoreCase = true) ->
                    AppProxyMode.SOCKS5 to trimmed.substring(9)
                trimmed.startsWith("socks://", ignoreCase = true) ->
                    AppProxyMode.SOCKS5 to trimmed.substring(8)
                "://" in trimmed -> return null
                fallbackMode == AppProxyMode.DIRECT -> return DIRECT
                else -> fallbackMode to trimmed
            }
            val cleaned = hostPortPart.substringBefore('/').substringBefore('?').substringBefore('#').trim()
            if (cleaned.isEmpty()) return null

            val host: String
            val portText: String
            if (cleaned.startsWith('[')) {
                val close = cleaned.indexOf(']')
                if (close <= 1 || close + 1 >= cleaned.length || cleaned[close + 1] != ':') return null
                host = cleaned.substring(1, close).trim()
                portText = cleaned.substring(close + 2).trim()
            } else {
                val colon = cleaned.lastIndexOf(':')
                if (colon <= 0 || colon >= cleaned.length - 1) return null
                host = cleaned.substring(0, colon).trim()
                portText = cleaned.substring(colon + 1).trim()
                // Reject unbracketed IPv6 literals.
                if (':' in host) return null
            }

            if (host.isEmpty() || host.any { it.isWhitespace() }) return null
            val port = portText.toIntOrNull() ?: return null
            if (port !in 1..65535) return null
            return AppProxyConfig(mode = mode, host = host, port = port)
        }
    }
}

/**
 * Thread-safe, live-updatable [ProxySelector] shared by search plugins and metadata clients.
 *
 * Loopback addresses always bypass the proxy so local servers never loop back through VPN apps.
 * Uses [InetSocketAddress.createUnresolved] so DNS resolution for proxied requests is delegated
 * to the proxy server (important for SOCKS5 and blocked domains).
 */
class DynamicAppProxySelector(
    initial: AppProxyConfig = AppProxyConfig.DIRECT,
) : ProxySelector() {

    @Volatile
    private var currentConfig: AppProxyConfig = initial

    @Volatile
    private var cachedProxy: Proxy = buildProxy(initial)

    fun update(config: AppProxyConfig) {
        currentConfig = config
        cachedProxy = buildProxy(config)
    }

    fun updateFromUrl(rawUrl: String) {
        update(AppProxyConfig.parse(rawUrl) ?: AppProxyConfig.DIRECT)
    }

    fun current(): AppProxyConfig = currentConfig

    override fun select(uri: URI?): List<Proxy> {
        val proxy = cachedProxy
        if (proxy === Proxy.NO_PROXY) return NO_PROXY_LIST
        val host = uri?.host?.lowercase(Locale.ROOT).orEmpty()
        if (isLoopbackHost(host)) return NO_PROXY_LIST
        return listOf(proxy)
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        // No-op; OkHttp surfaces the underlying connection failure directly to callers.
    }

    companion object {
        private val NO_PROXY_LIST = listOf(Proxy.NO_PROXY)

        internal fun isLoopbackHost(host: String): Boolean {
            val h = host.trim().trim('[', ']').lowercase(Locale.ROOT)
            return h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "0:0:0:0:0:0:0:1"
        }

        private fun buildProxy(config: AppProxyConfig): Proxy {
            if (!config.isEnabled) return Proxy.NO_PROXY
            val type = when (config.mode) {
                AppProxyMode.DIRECT -> return Proxy.NO_PROXY
                AppProxyMode.HTTP -> Proxy.Type.HTTP
                AppProxyMode.SOCKS5 -> Proxy.Type.SOCKS
            }
            return Proxy(type, InetSocketAddress.createUnresolved(config.host, config.port))
        }
    }
}
