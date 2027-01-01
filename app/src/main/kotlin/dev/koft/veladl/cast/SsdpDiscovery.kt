package dev.koft.veladl.cast

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * Discovers DLNA / UPnP AV MediaRenderer devices on the active Wi-Fi LAN using SSDP `M-SEARCH`.
 */
class SsdpDiscovery(
    private val context: Context? = null,
    private val httpClient: LanHttpClient = LanHttpClient(),
) {
    suspend fun discover(
        timeoutMs: Long = DEFAULT_DISCOVERY_TIMEOUT_MS,
        onDeviceFound: ((CastDevice) -> Unit)? = null,
    ): List<CastDevice> = withContext(Dispatchers.IO) {
        val wifiLock = acquireMulticastLock()
        val foundLocations = linkedSetOf<String>()
        val discovered = ConcurrentHashMap<String, CastDevice>()
        try {
            val bindIp = LanNetworkUtils.findBestLanIpv4Address()
            val bindInterface = bindIp?.let { ip ->
                runCatching { NetworkInterface.getByInetAddress(ip) }.getOrNull()
            }
            val socket = MulticastSocket(null).apply {
                reuseAddress = true
                if (bindIp != null) {
                    runCatching { bind(InetSocketAddress(bindIp, 0)) }
                        .onFailure { bind(InetSocketAddress(0)) }
                } else {
                    bind(InetSocketAddress(0))
                }
                if (bindInterface != null) {
                    runCatching { networkInterface = bindInterface }
                }
                runCatching { timeToLive = SSDP_MULTICAST_TTL }
                soTimeout = 400
            }

            socket.use { sock ->
                val multicastAddr = InetAddress.getByName(SSDP_HOST)
                // Send two rounds for packet-loss resilience on busy home Wi-Fi.
                for (round in 0 until 2) {
                    if (!currentCoroutineContext().isActive) break
                    for (st in SEARCH_TARGETS) {
                        val payload = buildMSearchRequest(st, mxSeconds = 2).toByteArray(Charsets.US_ASCII)
                        val packet = DatagramPacket(payload, payload.size, multicastAddr, SSDP_PORT)
                        runCatching { sock.send(packet) }
                    }
                    val deadline = System.currentTimeMillis() + (timeoutMs / 2)
                    val buf = ByteArray(4096)
                    while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(packet)
                            val response = String(packet.data, 0, packet.length, Charsets.UTF_8)
                            val location = parseLocationHeader(response)
                            if (!location.isNullOrBlank() &&
                                LanNetworkUtils.isAllowedLanHttpUrl(location)
                            ) {
                                foundLocations += location
                            }
                        } catch (_: SocketTimeoutException) {
                            // Continue until deadline
                        } catch (_: Throwable) {
                            break
                        }
                    }
                }
            }

            coroutineScope {
                foundLocations.map { location ->
                    async {
                        val resp = httpClient.get(location).getOrNull() ?: return@async null
                        if (!resp.isSuccessful) return@async null
                        val device = DlnaXml.parseDeviceDescription(resp.body, location) ?: return@async null
                        if (discovered.putIfAbsent(device.id, device) == null) {
                            onDeviceFound?.invoke(device)
                        }
                        device
                    }
                }.awaitAll()
            }
        } finally {
            runCatching {
                if (wifiLock?.isHeld == true) wifiLock.release()
            }
        }

        discovered.values.sortedBy { it.friendlyName.lowercase() }
    }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        val ctx = context ?: return null
        return runCatching {
            val wifiManager = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return null
            wifiManager.createMulticastLock("veladl-ssdp").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    companion object {
        const val SSDP_HOST = "239.255.255.250"
        const val SSDP_PORT = 1900
        private const val SSDP_MULTICAST_TTL = 4
        const val DEFAULT_DISCOVERY_TIMEOUT_MS = 3_000L

        internal val SEARCH_TARGETS = listOf(
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "urn:schemas-upnp-org:service:AVTransport:1",
        )

        internal fun buildMSearchRequest(searchTarget: String, mxSeconds: Int = 2): String = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: $SSDP_HOST:$SSDP_PORT\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: $mxSeconds\r\n")
            append("ST: $searchTarget\r\n")
            append("USER-AGENT: velaDL/1.0 UPnP/1.1\r\n\r\n")
        }

        internal fun parseLocationHeader(response: String): String? {
            for (line in response.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("LOCATION:", ignoreCase = true)) {
                    return trimmed.substringAfter(':').trim().takeIf { it.isNotBlank() }
                }
            }
            return null
        }
    }
}
