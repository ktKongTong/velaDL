package com.mgp.app.data.remote

import okhttp3.Credentials
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Authenticator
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
    fun parse_and_serialize_credentialsWithSpecialChars_andHideFromSummary() {
        val original = AppProxyConfig(
            mode = AppProxyMode.SOCKS5,
            host = "proxy.example.com",
            port = 1080,
            username = "u:ser@1",
            password = "p+a%s:s@word",
        )
        val encoded = original.toUrlString()
        assertEquals("socks5://u%3Aser%401:p%2Ba%25s%3As%40word@proxy.example.com:1080", encoded)
        assertEquals("socks5://proxy.example.com:1080", original.toSummaryLabel())
        assertEquals(original, AppProxyConfig.parse(encoded))
        assertNull(AppProxyConfig.parse("http://@127.0.0.1:7890"))
        assertNull(AppProxyConfig.parse("http://:secret@127.0.0.1:7890"))
    }

    @Test
    fun fromParts_handlesIpv4DomainIpv6AndAuthValidation() {
        assertEquals(
            AppProxyConfig.DIRECT,
            AppProxyConfig.fromParts(AppProxyMode.DIRECT, "", "", false, "", ""),
        )
        assertEquals(
            AppProxyConfig(AppProxyMode.HTTP, "127.0.0.1", 7890),
            AppProxyConfig.fromParts(AppProxyMode.HTTP, " 127.0.0.1 ", "7890", false, "ignored", "ignored"),
        )
        assertEquals(
            AppProxyConfig(AppProxyMode.SOCKS5, "::1", 1080, "alice", " pass "),
            AppProxyConfig.fromParts(AppProxyMode.SOCKS5, "::1", "1080", true, " alice ", " pass "),
        )
        assertEquals(
            AppProxyConfig(AppProxyMode.HTTP, "2001:db8::1", 8080),
            AppProxyConfig.fromParts(AppProxyMode.HTTP, "[2001:db8::1]", "8080", false, "", ""),
        )
        assertNull(AppProxyConfig.fromParts(AppProxyMode.HTTP, "127.0.0.1", "0", false, "", ""))
        assertNull(AppProxyConfig.fromParts(AppProxyMode.HTTP, "bad host", "7890", false, "", ""))
        assertNull(AppProxyConfig.fromParts(AppProxyMode.HTTP, "127.0.0.1", "7890", true, "   ", "pw"))
    }

    @Test
    fun parsePastedLink_splitsValidLinksAndPreservesBareIpv6() {
        val full = AppProxyConfig.parsePastedLink(
            raw = "socks5://alice:p%2B1@10.0.0.1:1080",
            fallbackMode = AppProxyMode.HTTP,
            isPasteLike = false,
        )
        assertEquals(AppProxyConfig(AppProxyMode.SOCKS5, "10.0.0.1", 1080, "alice", "p+1"), full)

        val pastedHostPort = AppProxyConfig.parsePastedLink(
            raw = "127.0.0.1:7890",
            fallbackMode = AppProxyMode.HTTP,
            isPasteLike = true,
        )
        assertEquals(AppProxyConfig(AppProxyMode.HTTP, "127.0.0.1", 7890), pastedHostPort)

        assertNull(AppProxyConfig.parsePastedLink("127.0.0.1:7890", AppProxyMode.HTTP, isPasteLike = false))
        assertEquals(
            AppProxyConfig(AppProxyMode.HTTP, "::1", 7890),
            AppProxyConfig.parsePastedLink("[::1]:7890", AppProxyMode.HTTP, isPasteLike = true),
        )
        assertNull(AppProxyConfig.parsePastedLink("::1", AppProxyMode.HTTP, isPasteLike = true))
        assertNull(AppProxyConfig.parsePastedLink("2001:db8::1", AppProxyMode.HTTP, isPasteLike = true))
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

    @Test
    fun httpProxyAuthenticator_addsBasicHeaderOnceAndSkipsWhenAlreadySet() {
        val selector = DynamicAppProxySelector(
            AppProxyConfig(AppProxyMode.HTTP, "127.0.0.1", 7890, "alice", "s3cr+t"),
        )
        val authenticator = selector.httpProxyAuthenticator()
        val req = Request.Builder().url("https://api.themoviedb.org/3").build()
        val resp = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(407)
            .message("Proxy Authentication Required")
            .build()

        val authed = authenticator.authenticate(null, resp)
        assertEquals(
            Credentials.basic("alice", "s3cr+t", Charsets.UTF_8),
            authed?.header("Proxy-Authorization"),
        )

        val retryResp = resp.newBuilder().request(authed!!).build()
        assertNull(authenticator.authenticate(null, retryResp))

        selector.update(AppProxyConfig.DIRECT)
        assertNull(authenticator.authenticate(null, resp))
    }

    @Test
    fun resolveSocksPasswordAuth_matchesOnlyActiveSocksProxyAndPort() {
        val selector = DynamicAppProxySelector(
            AppProxyConfig(AppProxyMode.SOCKS5, "127.0.0.1", 1080, "bob", "pw+1"),
        )
        try {
            val matched = DynamicAppProxySelector.resolveSocksPasswordAuth(
                Authenticator.RequestorType.PROXY,
                1080,
            )
            assertEquals("bob", matched?.userName)
            assertEquals("pw+1", matched?.password?.concatToString())

            assertNull(
                DynamicAppProxySelector.resolveSocksPasswordAuth(
                    Authenticator.RequestorType.SERVER,
                    1080,
                ),
            )
            assertNull(
                DynamicAppProxySelector.resolveSocksPasswordAuth(
                    Authenticator.RequestorType.PROXY,
                    7890,
                ),
            )

            selector.update(AppProxyConfig(AppProxyMode.HTTP, "127.0.0.1", 1080, "bob", "pw+1"))
            assertNull(
                DynamicAppProxySelector.resolveSocksPasswordAuth(
                    Authenticator.RequestorType.PROXY,
                    1080,
                ),
            )
        } finally {
            selector.update(AppProxyConfig.DIRECT)
        }
    }
}
