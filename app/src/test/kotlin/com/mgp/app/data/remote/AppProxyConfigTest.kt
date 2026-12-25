package com.mgp.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

class AppProxyConfigTest {

    @Test
    fun parse_blank_returnsDirect() {
        assertEquals(AppProxyConfig.DIRECT, AppProxyConfig.parse(""))
        assertEquals(AppProxyConfig.DIRECT, AppProxyConfig.parse("   "))
    }

    @Test
    fun parse_hostPort_usesFallbackMode() {
        val http = AppProxyConfig.parse("127.0.0.1:7890", AppProxyMode.HTTP)
        assertEquals(AppProxyConfig(AppProxyMode.HTTP, "127.0.0.1", 7890), http)
        assertEquals("http://127.0.0.1:7890", http?.toUrlString())
        assertEquals("http://127.0.0.1:7890", http?.toSummaryLabel())

        val socks = AppProxyConfig.parse("127.0.0.1:7891", AppProxyMode.SOCKS5)
        assertEquals(AppProxyConfig(AppProxyMode.SOCKS5, "127.0.0.1", 7891), socks)
        assertEquals("socks5://127.0.0.1:7891", socks?.toUrlString())
        assertEquals("socks5://127.0.0.1:7891", socks?.toSummaryLabel())
        assertEquals("直连", AppProxyConfig.DIRECT.toSummaryLabel())
    }

    @Test
    fun parse_explicitScheme_overridesFallback() {
        val socks = AppProxyConfig.parse("socks5://10.0.0.2:1080/", AppProxyMode.HTTP)
        assertEquals(AppProxyConfig(AppProxyMode.SOCKS5, "10.0.0.2", 1080), socks)

        val socksAlias = AppProxyConfig.parse("socks://proxy.local:1080", AppProxyMode.HTTP)
        assertEquals(AppProxyConfig(AppProxyMode.SOCKS5, "proxy.local", 1080), socksAlias)

        val http = AppProxyConfig.parse("http://127.0.0.1:7890/path", AppProxyMode.SOCKS5)
        assertEquals(AppProxyConfig(AppProxyMode.HTTP, "127.0.0.1", 7890), http)
    }

    @Test
    fun parse_bracketedIpv6_succeeds() {
        val cfg = AppProxyConfig.parse("http://[::1]:7890")
        assertEquals(AppProxyConfig(AppProxyMode.HTTP, "::1", 7890), cfg)
        assertEquals("http://[::1]:7890", cfg?.toUrlString())
    }

    @Test
    fun parse_invalidInputs_returnNull() {
        assertNull(AppProxyConfig.parse("127.0.0.1"))
        assertNull(AppProxyConfig.parse("127.0.0.1:0"))
        assertNull(AppProxyConfig.parse("127.0.0.1:70000"))
        assertNull(AppProxyConfig.parse("127.0.0.1:abc"))
        assertNull(AppProxyConfig.parse("ftp://127.0.0.1:7890"))
        assertNull(AppProxyConfig.parse(":7890"))
        assertNull(AppProxyConfig.parse("::1:7890"))
    }

    @Test
    fun selector_routesRemoteThroughProxy_andBypassesLoopback() {
        val selector = DynamicAppProxySelector()
        assertSame(Proxy.NO_PROXY, selector.select(URI("https://api.themoviedb.org/3")).single())

        selector.updateFromUrl("socks5://127.0.0.1:7890")
        val remoteProxy = selector.select(URI("https://api.themoviedb.org/3")).single()
        assertEquals(Proxy.Type.SOCKS, remoteProxy.type())
        val addr = remoteProxy.address() as InetSocketAddress
        assertTrue(addr.isUnresolved)
        assertEquals("127.0.0.1", addr.hostString)
        assertEquals(7890, addr.port)

        assertSame(Proxy.NO_PROXY, selector.select(URI("http://127.0.0.1:18080/stream")).single())
        assertSame(Proxy.NO_PROXY, selector.select(URI("http://localhost:8080/")).single())
        assertSame(Proxy.NO_PROXY, selector.select(URI("http://[::1]:8080/")).single())

        selector.updateFromUrl("")
        assertSame(Proxy.NO_PROXY, selector.select(URI("https://api.themoviedb.org/3")).single())
    }
}
