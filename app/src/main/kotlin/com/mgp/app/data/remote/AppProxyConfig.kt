package com.mgp.app.data.remote

import okhttp3.Authenticator
import okhttp3.Credentials
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Authenticator as JvmAuthenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class AppProxyMode(val label: String, val scheme: String) {
    DIRECT("直连", ""),
    HTTP("HTTP", "http"),
    SOCKS5("SOCKS5", "socks5"),
}

data class AppProxyConfig(
    val mode: AppProxyMode = AppProxyMode.DIRECT,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
) {
    val isEnabled: Boolean
        get() = mode != AppProxyMode.DIRECT && host.isNotBlank() && port in 1..65535

    val hasAuth: Boolean
        get() = username.isNotBlank()

    fun toUrlString(): String = if (!isEnabled) {
        ""
    } else {
        val formattedHost = formatHost(host)
        val authPrefix = if (hasAuth) {
            val encodedUser = percentEncodeUserInfo(username)
            if (password.isNotEmpty()) {
                "$encodedUser:${percentEncodeUserInfo(password)}@"
            } else {
                "$encodedUser@"
            }
        } else {
            ""
        }
        "${mode.scheme}://$authPrefix$formattedHost:$port"
    }

    fun toSummaryLabel(): String = if (!isEnabled) {
        "直连"
    } else {
        "${mode.scheme}://${formatHost(host)}:$port"
    }

    companion object {
        val DIRECT = AppProxyConfig()

        private val BRACKETED_HOST_PORT_REGEX = Regex("^\\[[^\\[\\]]+]:\\d+$")
        private val SINGLE_COLON_HOST_PORT_REGEX = Regex("^[^\\s/:?#@]+:\\d+$")
        private const val HEX_DIGITS = "0123456789ABCDEF"

        /**
         * Parses a user-entered proxy string such as `127.0.0.1:7890`, `http://127.0.0.1:7890`,
         * `socks5://user:pass@127.0.0.1:7890`, or `http://[::1]:7890`.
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

            val atIndex = cleaned.lastIndexOf('@')
            val username: String
            val password: String
            val endpointPart: String
            if (atIndex == 0) {
                return null
            } else if (atIndex > 0) {
                val userInfo = cleaned.substring(0, atIndex)
                endpointPart = cleaned.substring(atIndex + 1)
                val sep = userInfo.indexOf(':')
                if (sep < 0) {
                    username = percentDecodeUserInfo(userInfo)
                    password = ""
                } else {
                    username = percentDecodeUserInfo(userInfo.substring(0, sep))
                    password = percentDecodeUserInfo(userInfo.substring(sep + 1))
                }
                if (username.isBlank()) return null
            } else {
                username = ""
                password = ""
                endpointPart = cleaned
            }

            val host: String
            val portText: String
            if (endpointPart.startsWith('[')) {
                val close = endpointPart.indexOf(']')
                if (close <= 1 || close + 1 >= endpointPart.length || endpointPart[close + 1] != ':') return null
                host = endpointPart.substring(1, close).trim()
                portText = endpointPart.substring(close + 2).trim()
            } else {
                val colon = endpointPart.lastIndexOf(':')
                if (colon <= 0 || colon >= endpointPart.length - 1) return null
                host = endpointPart.substring(0, colon).trim()
                portText = endpointPart.substring(colon + 1).trim()
                // Reject unbracketed IPv6 literals.
                if (':' in host) return null
            }

            if (host.isEmpty() || host.any { it.isWhitespace() }) return null
            val port = portText.toIntOrNull() ?: return null
            if (port !in 1..65535) return null
            return AppProxyConfig(
                mode = mode,
                host = host,
                port = port,
                username = username,
                password = password,
            )
        }

        fun fromParts(
            mode: AppProxyMode,
            hostInput: String,
            portInput: String,
            authEnabled: Boolean,
            username: String,
            password: String,
        ): AppProxyConfig? {
            if (mode == AppProxyMode.DIRECT) return DIRECT
            val cleanedHost = normalizeHostInput(hostInput) ?: return null
            val port = portInput.trim().toIntOrNull() ?: return null
            if (port !in 1..65535) return null
            val finalUser = if (authEnabled) {
                username.trim().takeIf { it.isNotEmpty() } ?: return null
            } else {
                ""
            }
            val finalPass = if (authEnabled) password else ""
            return AppProxyConfig(
                mode = mode,
                host = cleanedHost,
                port = port,
                username = finalUser,
                password = finalPass,
            )
        }

        fun isValidHostInput(hostInput: String): Boolean = normalizeHostInput(hostInput) != null

        fun parsePastedLink(
            raw: String,
            fallbackMode: AppProxyMode,
            isPasteLike: Boolean,
        ): AppProxyConfig? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val bracketedHostPort = BRACKETED_HOST_PORT_REGEX.matches(trimmed)
            val singleColonHostPort = trimmed.count { it == ':' } == 1 &&
                SINGLE_COLON_HOST_PORT_REGEX.matches(trimmed)
            val shouldParse = "://" in trimmed ||
                "@" in trimmed ||
                bracketedHostPort ||
                (isPasteLike && singleColonHostPort)
            if (!shouldParse) return null
            return parse(trimmed, fallbackMode = fallbackMode)?.takeIf { it.isEnabled }
        }

        private fun normalizeHostInput(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val unbracketed = when {
                trimmed.startsWith('[') && trimmed.endsWith(']') ->
                    trimmed.substring(1, trimmed.length - 1).trim()
                '[' in trimmed || ']' in trimmed -> return null
                else -> trimmed
            }
            if (unbracketed.isEmpty()) return null
            if (unbracketed.any { it.isWhitespace() || it == '/' || it == '?' || it == '#' || it == '@' }) {
                return null
            }
            if ("://" in unbracketed) return null
            return unbracketed
        }

        private fun formatHost(host: String): String =
            if (':' in host && !host.startsWith('[')) "[$host]" else host

        internal fun percentEncodeUserInfo(value: String): String {
            val bytes = value.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                val isUnreserved = (c in 'A'.code..'Z'.code) ||
                    (c in 'a'.code..'z'.code) ||
                    (c in '0'.code..'9'.code) ||
                    c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
                if (isUnreserved) {
                    sb.append(c.toChar())
                } else {
                    sb.append('%')
                    sb.append(HEX_DIGITS[c ushr 4])
                    sb.append(HEX_DIGITS[c and 0x0F])
                }
            }
            return sb.toString()
        }

        internal fun percentDecodeUserInfo(value: String): String {
            val out = ByteArrayOutputStream(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '%' && i + 2 < value.length) {
                    val hi = value[i + 1].digitToIntOrNull(16)
                    val lo = value[i + 2].digitToIntOrNull(16)
                    if (hi != null && lo != null) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
                out.write(ch.toString().toByteArray(Charsets.UTF_8))
                i += 1
            }
            return String(out.toByteArray(), Charsets.UTF_8)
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

    init {
        syncSocksAuthConfig(initial)
    }

    fun update(config: AppProxyConfig) {
        currentConfig = config
        cachedProxy = buildProxy(config)
        syncSocksAuthConfig(config)
    }

    fun updateFromUrl(rawUrl: String) {
        update(AppProxyConfig.parse(rawUrl) ?: AppProxyConfig.DIRECT)
    }

    fun current(): AppProxyConfig = currentConfig

    fun httpProxyAuthenticator(): Authenticator = Authenticator { _, response ->
        val cfg = currentConfig
        if (!cfg.isEnabled || cfg.mode != AppProxyMode.HTTP || !cfg.hasAuth) {
            return@Authenticator null
        }
        if (response.request.header("Proxy-Authorization") != null) {
            return@Authenticator null
        }
        response.request.newBuilder()
            .header("Proxy-Authorization", Credentials.basic(cfg.username, cfg.password, Charsets.UTF_8))
            .build()
    }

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
        private val activeSocksConfig = AtomicReference(AppProxyConfig.DIRECT)
        private val socksAuthenticatorInstalled = AtomicBoolean(false)

        internal fun isLoopbackHost(host: String): Boolean {
            val h = host.trim().trim('[', ']').lowercase(Locale.ROOT)
            return h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "0:0:0:0:0:0:0:1"
        }

        private fun syncSocksAuthConfig(config: AppProxyConfig) {
            if (config.isEnabled && config.mode == AppProxyMode.SOCKS5 && config.hasAuth) {
                activeSocksConfig.set(config)
                if (socksAuthenticatorInstalled.compareAndSet(false, true)) {
                    JvmAuthenticator.setDefault(
                        object : JvmAuthenticator() {
                            override fun getPasswordAuthentication(): PasswordAuthentication? =
                                resolveSocksPasswordAuth(requestorType, requestingPort)
                        },
                    )
                }
            } else {
                activeSocksConfig.set(AppProxyConfig.DIRECT)
            }
        }

        internal fun resolveSocksPasswordAuth(
            requestorType: JvmAuthenticator.RequestorType?,
            port: Int,
        ): PasswordAuthentication? {
            val cfg = activeSocksConfig.get()
            if (requestorType != JvmAuthenticator.RequestorType.PROXY) return null
            if (!cfg.isEnabled || cfg.mode != AppProxyMode.SOCKS5 || !cfg.hasAuth) return null
            if (port > 0 && port != cfg.port) return null
            return PasswordAuthentication(cfg.username, cfg.password.toCharArray())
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
