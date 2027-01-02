package dev.koft.veladl.cast

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class DlnaCastTest {

    @Test
    fun lanNetworkUtils_validatesPrivateAddressesAndSelectsBestInterface() {
        assertTrue(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("192.168.1.25")))
        assertTrue(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("10.0.0.5")))
        assertTrue(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("172.16.12.8")))
        assertTrue(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("172.31.255.1")))
        assertTrue(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("169.254.10.2")))

        assertFalse(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("8.8.8.8")))
        assertFalse(LanNetworkUtils.isPrivateLanAddress(InetAddress.getByName("172.32.0.1")))

        assertTrue(LanNetworkUtils.isAllowedLanHttpUrl("http://192.168.31.100:49152/desc.xml"))
        assertFalse(LanNetworkUtils.isAllowedLanHttpUrl("https://192.168.31.100:49152/desc.xml"))
        assertFalse(LanNetworkUtils.isAllowedLanHttpUrl("http://example.com/desc.xml"))
        assertFalse(LanNetworkUtils.isAllowedLanHttpUrl("http://127.0.0.1:8080/desc.xml"))
        assertTrue(LanNetworkUtils.isAllowedLanHttpUrl("http://127.0.0.1:8080/desc.xml", allowLoopbackForTest = true))

        val picked = LanNetworkUtils.selectBestLanIpv4(
            listOf(
                LanNetworkUtils.InterfaceCandidate(
                    name = "tun0",
                    address = InetAddress.getByName("10.8.0.2") as Inet4Address,
                    isUp = true,
                    isLoopback = false,
                    isPointToPoint = false,
                    isVirtual = false,
                ),
                LanNetworkUtils.InterfaceCandidate(
                    name = "rmnet0",
                    address = InetAddress.getByName("10.12.34.56") as Inet4Address,
                    isUp = true,
                    isLoopback = false,
                    isPointToPoint = false,
                    isVirtual = false,
                ),
                LanNetworkUtils.InterfaceCandidate(
                    name = "wlan0",
                    address = InetAddress.getByName("192.168.31.42") as Inet4Address,
                    isUp = true,
                    isLoopback = false,
                    isPointToPoint = false,
                    isVirtual = false,
                ),
            ),
        )
        assertEquals("192.168.31.42", picked?.hostAddress)
    }

    @Test
    fun dlnaXml_formatsAndParsesTimeDidlAndDeviceDescription() {
        assertEquals("01:02:05", DlnaXml.formatDlnaTime(3_725_000L))
        assertEquals("00:00:00", DlnaXml.formatDlnaTime(-100L))
        assertEquals(3_725_000L, DlnaXml.parseDlnaTimeMs("01:02:05"))
        assertEquals(3_725_500L, DlnaXml.parseDlnaTimeMs("01:02:05.5"))
        assertEquals(0L, DlnaXml.parseDlnaTimeMs("NOT_IMPLEMENTED"))

        val didl = DlnaXml.buildDidlLite(
            title = "Test & Movie <1>",
            mediaUrl = "http://192.168.1.5:45678/cast/tok/file/id/a%20b.mp4",
            mimeType = "video/mp4",
            subtitle = CastSubtitle(
                url = "http://192.168.1.5:45678/cast/tok/sub/s1/a.srt",
                mimeType = "text/srt",
                extension = "srt",
            ),
            sizeBytes = 1024L,
        )
        assertTrue(didl.contains("Test &amp; Movie &lt;1&gt;"))
        assertTrue(didl.contains("xmlns:sec=\"http://www.sec.co.kr/dlna\""))
        assertTrue(didl.contains("sec:CaptionInfoEx"))
        assertTrue(didl.contains("size=\"1024\""))

        val descXml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <friendlyName>Living Room TV</friendlyName>
                <manufacturer>Acme</manufacturer>
                <modelName>TV-Pro</modelName>
                <UDN>uuid:tv-1234</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/AVTransport1</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>upnp/control/RenderingControl1</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val device = DlnaXml.parseDeviceDescription(descXml, "http://192.168.1.20:49152/description.xml")
        assertNotNull(device)
        assertEquals("uuid:tv-1234", device!!.id)
        assertEquals("Living Room TV", device.friendlyName)
        assertEquals("192.168.1.20", device.host)
        assertEquals("http://192.168.1.20:49152/upnp/control/AVTransport1", device.avTransportControlUrl)
        assertEquals("http://192.168.1.20:49152/upnp/control/RenderingControl1", device.renderingControlUrl)
        assertTrue(device.supportsVolume)

        // Device without AVTransport must be ignored
        val noAvXml = """
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <friendlyName>Router</friendlyName>
                <UDN>uuid:router</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:WANIPConnection:1</serviceType>
                    <controlURL>/ctl/IPConn</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        assertNull(DlnaXml.parseDeviceDescription(noAvXml, "http://192.168.1.1:5000/desc.xml"))
    }

    @Test
    fun ssdpDiscovery_parsesLocationAndBuildsMSearch() {
        val search = SsdpDiscovery.buildMSearchRequest("urn:schemas-upnp-org:device:MediaRenderer:1")
        assertTrue(search.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(search.contains("239.255.255.250:1900"))

        val resp = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nlocation: http://192.168.1.9:8200/rootDesc.xml\r\n\r\n"
        assertEquals("http://192.168.1.9:8200/rootDesc.xml", SsdpDiscovery.parseLocationHeader(resp))
    }

    @Test
    fun dlnaCastController_executesFullSoapLifecycleAndFallsBackOnMetadataRejection() = runBlocking {
        val receivedActions = CopyOnWriteArrayList<String>()
        val setUriBodies = CopyOnWriteArrayList<String>()
        var failFirstSetUriWithMetadata = true

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port

        server.createContext("/av") { ex ->
            val soapAction = ex.requestHeaders.getFirst("SOAPACTION").orEmpty().trim('"')
            val action = soapAction.substringAfter('#')
            receivedActions += action
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val respXml: String
            val statusCode: Int
            when (action) {
                "SetAVTransportURI" -> {
                    setUriBodies += body
                    if (failFirstSetUriWithMetadata && body.contains("DIDL-Lite")) {
                        failFirstSetUriWithMetadata = false
                        statusCode = 500
                        respXml = "<s:Envelope><s:Body><s:Fault><detail><UPnPError><errorCode>714</errorCode><errorDescription>Illegal MIME-type</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"
                    } else {
                        statusCode = 200
                        respXml = "<s:Envelope><s:Body><u:SetAVTransportURIResponse/></s:Body></s:Envelope>"
                    }
                }
                "Play" -> {
                    statusCode = 200
                    respXml = "<s:Envelope><s:Body><u:PlayResponse/></s:Body></s:Envelope>"
                }
                "Pause" -> {
                    statusCode = 200
                    respXml = "<s:Envelope><s:Body><u:PauseResponse/></s:Body></s:Envelope>"
                }
                "Seek" -> {
                    statusCode = 200
                    respXml = "<s:Envelope><s:Body><u:SeekResponse/></s:Body></s:Envelope>"
                }
                "Stop" -> {
                    statusCode = 200
                    respXml = "<s:Envelope><s:Body><u:StopResponse/></s:Body></s:Envelope>"
                }
                "GetTransportInfo" -> {
                    statusCode = 200
                    respXml = "<s:Envelope><s:Body><u:GetTransportInfoResponse><CurrentTransportState>PLAYING</CurrentTransportState></u:GetTransportInfoResponse></s:Body></s:Envelope>"
                }
                "GetPositionInfo" -> {
                    statusCode = 200
                    respXml = "<s:Envelope><s:Body><u:GetPositionInfoResponse><TrackDuration>00:10:00</TrackDuration><RelTime>00:01:30</RelTime></u:GetPositionInfoResponse></s:Body></s:Envelope>"
                }
                else -> {
                    statusCode = 404
                    respXml = ""
                }
            }
            val bytes = respXml.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/xml; charset=utf-8")
            ex.sendResponseHeaders(statusCode, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        server.createContext("/rc") { ex ->
            val action = ex.requestHeaders.getFirst("SOAPACTION").orEmpty().trim('"').substringAfter('#')
            receivedActions += action
            val respXml = when (action) {
                "GetVolume" -> "<s:Envelope><s:Body><u:GetVolumeResponse><CurrentVolume>72</CurrentVolume></u:GetVolumeResponse></s:Body></s:Envelope>"
                "SetVolume" -> "<s:Envelope><s:Body><u:SetVolumeResponse/></s:Body></s:Envelope>"
                else -> ""
            }
            val bytes = respXml.toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()

        try {
            val controller = DlnaCastController(LanHttpClient(allowLoopbackForTest = true))
            val device = CastDevice(
                id = "uuid:test",
                friendlyName = "Mock TV",
                host = "127.0.0.1",
                location = "http://127.0.0.1:$port/desc.xml",
                avTransportControlUrl = "http://127.0.0.1:$port/av",
                renderingControlUrl = "http://127.0.0.1:$port/rc",
            )
            val media = CastMediaItem(
                taskId = "abc",
                fileIndex = 0,
                title = "Episode 1",
                fileName = "ep1.mp4",
                mediaUrl = "http://127.0.0.1:$port/video.mp4",
                mimeType = "video/mp4",
                initialPositionMs = 15_000L,
            )

            assertTrue(controller.cast(device, media).isSuccess)
            assertEquals(2, setUriBodies.size)
            assertTrue(setUriBodies[0].contains("DIDL-Lite"))
            assertTrue(setUriBodies[1].contains("<CurrentURIMetaData></CurrentURIMetaData>"))
            assertEquals(CastTransportState.PLAYING, controller.getTransportState(device).getOrThrow())
            assertEquals(CastPositionInfo(90_000L, 600_000L), controller.getPositionInfo(device).getOrThrow())
            assertEquals(72, controller.getVolume(device).getOrThrow())
            assertTrue(controller.setVolume(device, 40).isSuccess)
            assertTrue(controller.pause(device).isSuccess)
            assertTrue(controller.stop(device).isSuccess)
            assertTrue("Seek" in receivedActions)
        } finally {
            server.stop(0)
        }
    }
}
