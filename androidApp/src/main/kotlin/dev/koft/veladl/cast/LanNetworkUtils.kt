package dev.koft.veladl.cast

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI

/**
 * Helpers for selecting an active LAN IPv4 address and restricting local-cast
 * HTTP sockets strictly to private/link-local networks (RFC1918 + 169.254.0.0/16).
 */
object LanNetworkUtils {

    private val EXCLUDED_INTERFACE_PREFIXES = listOf(
        "lo",
        "tun",
        "tap",
        "ppp",
        "utun",
        "rmnet",
        "ccmni",
        "pdp_ip",
        "dummy",
        "veth",
        "docker",
        "br-",
        "virbr",
        "p2p",
        "awdl",
        "ipsec",
        "wg",
        "tailscale",
    )

    private val PREFERRED_INTERFACE_PREFIXES = listOf(
        "wlan",
        "wifi",
        "eth",
        "en",
        "ap",
    )

    data class InterfaceCandidate(
        val name: String,
        val address: Inet4Address,
        val isUp: Boolean,
        val isLoopback: Boolean,
        val isPointToPoint: Boolean,
        val isVirtual: Boolean,
    )

    fun findBestLanIpv4Address(): Inet4Address? {
        val candidates = mutableListOf<InterfaceCandidate>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            val isUp = runCatching { iface.isUp }.getOrDefault(false)
            val isLoopback = runCatching { iface.isLoopback }.getOrDefault(true)
            val isP2p = runCatching { iface.isPointToPoint }.getOrDefault(false)
            val isVirtual = runCatching { iface.isVirtual }.getOrDefault(false)
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address) {
                    candidates += InterfaceCandidate(
                        name = iface.name.orEmpty(),
                        address = addr,
                        isUp = isUp,
                        isLoopback = isLoopback,
                        isPointToPoint = isP2p,
                        isVirtual = isVirtual,
                    )
                }
            }
        }
        return selectBestLanIpv4(candidates)
    }

    internal fun selectBestLanIpv4(candidates: List<InterfaceCandidate>): Inet4Address? {
        return candidates
            .asSequence()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.isVirtual }
            .filter { !isExcludedInterfaceName(it.name) }
            .filter { isPrivateLanAddress(it.address) }
            .sortedByDescending { scoreCandidate(it) }
            .firstOrNull()
            ?.address
    }

    private fun isExcludedInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return EXCLUDED_INTERFACE_PREFIXES.any { lower.startsWith(it) }
    }

    private fun scoreCandidate(candidate: InterfaceCandidate): Int {
        val lowerName = candidate.name.lowercase()
        val ifaceScore = when {
            lowerName.startsWith("wlan") || lowerName.startsWith("wifi") -> 300
            lowerName.startsWith("eth") || lowerName.startsWith("en") -> 250
            PREFERRED_INTERFACE_PREFIXES.any { lowerName.startsWith(it) } -> 200
            else -> 100
        }
        val ipBytes = candidate.address.address
        val subnetScore = when {
            ipBytes.size == 4 && (ipBytes[0].toInt() and 0xFF) == 192 && (ipBytes[1].toInt() and 0xFF) == 168 -> 40
            ipBytes.size == 4 && (ipBytes[0].toInt() and 0xFF) == 10 -> 30
            ipBytes.size == 4 && (ipBytes[0].toInt() and 0xFF) == 172 && (ipBytes[1].toInt() and 0xFF) in 16..31 -> 20
            ipBytes.size == 4 && (ipBytes[0].toInt() and 0xFF) == 169 && (ipBytes[1].toInt() and 0xFF) == 254 -> 5
            else -> 0
        }
        return ifaceScore + subnetScore
    }

    /**
     * Returns true for IPv4 RFC1918 private addresses (`10/8`, `172.16/12`, `192.168/16`)
     * and link-local (`169.254/16`).
     */
    fun isPrivateLanAddress(address: InetAddress?): Boolean {
        if (address !is Inet4Address) return false
        val b = address.address
        if (b.size != 4) return false
        val o0 = b[0].toInt() and 0xFF
        val o1 = b[1].toInt() and 0xFF
        return o0 == 10 ||
            (o0 == 172 && o1 in 16..31) ||
            (o0 == 192 && o1 == 168) ||
            (o0 == 169 && o1 == 254)
    }

    fun isAllowedClientAddress(address: InetAddress?, allowLoopbackForTest: Boolean = false): Boolean {
        if (address == null) return false
        if (isPrivateLanAddress(address)) return true
        return allowLoopbackForTest && address.isLoopbackAddress
    }

    fun isAllowedLanHttpUrl(rawUrl: String, allowLoopbackForTest: Boolean = false): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("http", ignoreCase = true)) return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        if (allowLoopbackForTest && (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true))) {
            return true
        }
        val literal = parseIpv4Literal(host) ?: return false
        return isPrivateLanAddress(literal)
    }

    internal fun parseIpv4Literal(host: String): Inet4Address? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
            val num = part.toIntOrNull() ?: return null
            if (num !in 0..255) return null
            bytes[i] = num.toByte()
        }
        return runCatching { InetAddress.getByAddress(bytes) as Inet4Address }.getOrNull()
    }
}
