package dev.koft.veladl.torrent

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.Ipv6Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class NetworkListenHelperTest {

    @Test
    fun `selectGlobalIpv6 ignores ULA, link-local, Teredo, and VPN blackholes`() {
        val ula = InetAddress.getByName("fd37:5f7f:2ae2:0:50bf:a633:7385:a4ba")
        val linkLocal = InetAddress.getByName("fe80::d8b7:35ff:fe86:6caa")
        val teredo = InetAddress.getByName("2001::80f2:f05d")
        val publicGua = InetAddress.getByName("2409:8a4c:a630:e20:51bd:baa:65bb:efa2")

        // Only ULA/link-local/Teredo -> returns null
        assertNull(
            NetworkListenHelper.selectGlobalIpv6(
                addresses = listOf(ula, linkLocal, teredo),
                hasIpv6DefaultRoute = true,
                isVpnBlackholed = false,
            ),
        )

        // VPN blackhole (e.g. IPv4-only tun0) -> returns null even if Wi-Fi had GUA
        assertNull(
            NetworkListenHelper.selectGlobalIpv6(
                addresses = listOf(ula, publicGua),
                hasIpv6DefaultRoute = true,
                isVpnBlackholed = true,
            ),
        )

        // No IPv6 default route -> returns null
        assertNull(
            NetworkListenHelper.selectGlobalIpv6(
                addresses = listOf(ula, publicGua),
                hasIpv6DefaultRoute = false,
                isVpnBlackholed = false,
            ),
        )

        // Valid GUA + IPv6 default route -> returns GUA (skipping ULA)
        assertEquals(
            "2409:8a4c:a630:e20:51bd:baa:65bb:efa2",
            NetworkListenHelper.selectGlobalIpv6(
                addresses = listOf(linkLocal, ula, publicGua),
                hasIpv6DefaultRoute = true,
                isVpnBlackholed = false,
            ),
        )
    }

    @Test
    fun `buildListenInterfaces respects Ipv6Mode and auto fallback`() {
        val gua = "2409:8a4c:a630:e20::1234"
        assertEquals(
            "0.0.0.0:37916,[$gua]:37916",
            NetworkListenHelper.buildListenInterfaces(37916, Ipv6Mode.AUTO, gua),
        )
        assertEquals(
            "0.0.0.0:37916",
            NetworkListenHelper.buildListenInterfaces(37916, Ipv6Mode.AUTO, null),
        )
        assertEquals(
            "0.0.0.0:37916,[::]:37916",
            NetworkListenHelper.buildListenInterfaces(37916, Ipv6Mode.DUAL_STACK, null),
        )
        assertEquals(
            "0.0.0.0:37916",
            NetworkListenHelper.buildListenInterfaces(37916, Ipv6Mode.IPV4_ONLY, gua),
        )
        assertEquals(
            "[$gua]:37916",
            NetworkListenHelper.buildListenInterfaces(37916, Ipv6Mode.IPV6_ONLY, gua),
        )
    }

    @Test
    fun `prioritizeTrackers puts reliable fallback first, drops wss, and ranks udp before http`() {
        val customSortedAlphabetically = listOf(
            "http://004430.xyz:80/announce",
            "http://retracker01-msk-virt.corbina.net:80/announce",
            "https://1337.abcvg.info:443/announce",
            "udp://custom.tracker:6969/announce",
            "wss://tracker.openwebtorrent.com:443/announce",
        )
        val result = NetworkListenHelper.prioritizeTrackers(
            fallbackTrackers = AppSettings.DEFAULT_FALLBACK_TRACKERS,
            extraTrackers = customSortedAlphabetically,
        )

        assertEquals(AppSettings.DEFAULT_FALLBACK_TRACKERS.first(), result.first())
        assertFalse(result.any { it.startsWith("wss://") })
        assertFalse(result.any { it.contains("retracker01-msk-virt.corbina.net") })

        val udpCustomIdx = result.indexOf("udp://custom.tracker:6969/announce")
        val httpCustomIdx = result.indexOf("http://004430.xyz:80/announce")
        assertTrue(udpCustomIdx in 0 until httpCustomIdx)
    }

    @Test
    fun `buildEffectiveDhtBootstrapNodes appends IPv6 bootstrap node when IPv6 is active`() {
        val legacyNodes = "dht.libtorrent.org:25401,router.bittorrent.com:6881"
        val withIpv6 = NetworkListenHelper.buildEffectiveDhtBootstrapNodes(legacyNodes, includeIpv6Router = true)
        assertTrue(withIpv6.contains(AppSettings.DEFAULT_IPV6_DHT_BOOTSTRAP_NODE))

        val withoutIpv6 = NetworkListenHelper.buildEffectiveDhtBootstrapNodes(legacyNodes, includeIpv6Router = false)
        assertFalse(withoutIpv6.contains(AppSettings.DEFAULT_IPV6_DHT_BOOTSTRAP_NODE))
    }
}
