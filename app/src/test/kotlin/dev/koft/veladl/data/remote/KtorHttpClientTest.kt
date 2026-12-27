package dev.koft.veladl.data.remote

import dev.koft.veladl.data.plugin.QuickJsPluginRuntime
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.nio.charset.StandardCharsets

class KtorHttpClientTest {

    private lateinit var server: MockWebServer
    private lateinit var baseClient: OkHttpClient
    private lateinit var httpClient: HttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        baseClient = OkHttpClient.Builder()
            .dns { listOf(InetAddress.getByName("127.0.0.1")) }
            .build()
        httpClient = createAppHttpClient(baseClient)
    }

    @After
    fun tearDown() {
        httpClient.close()
        server.close()
    }

    @Test
    fun ktorEngine_usesSharedOkHttpClientAsTransport() = runBlocking {
        val interceptedPaths = mutableListOf<String>()
        val interceptedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                interceptedPaths += chain.request().url.encodedPath
                chain.proceed(
                    chain.request().newBuilder().header("X-Shared-Transport", "okhttp").build(),
                )
            }
            .build()
        val sharedHttpClient = createAppHttpClient(interceptedClient)
        try {
            server.enqueue(MockResponse.Builder().body("tracker-one").build())
            val text = TrackerListClient(sharedHttpClient).fetchTrackerListText(server.url("/shared.txt").toString())
            assertEquals("tracker-one", text)
            assertEquals(listOf("/shared.txt"), interceptedPaths)
            val req = server.takeRequest()
            assertEquals("okhttp", req.headers["X-Shared-Transport"])
        } finally {
            sharedHttpClient.close()
        }
    }

    @Test
    fun trackerListClient_sendsUserAgentAndSurfacesHttpFailures() = runBlocking {
        val client = TrackerListClient(httpClient)
        server.enqueue(MockResponse.Builder().body("udp://tracker.example:80/announce\n").build())
        val body = client.fetchTrackerListText(server.url("/trackers.txt").toString())
        assertTrue(body.contains("udp://tracker.example:80/announce"))
        val req = server.takeRequest()
        assertEquals("velaDL/1.0", req.headers["User-Agent"])

        server.enqueue(MockResponse.Builder().code(500).body("oops").build())
        val error = runCatching { client.fetchTrackerListText(server.url("/fail.txt").toString()) }.exceptionOrNull()
        assertEquals("HTTP 500", error?.message)
    }

    @Test
    fun torrentFileClient_downloadsBytesAndRejectsEmptyOrHttpError() = runBlocking {
        val client = TorrentFileClient(httpClient)
        val payload = ByteArray(256) { ('a'.code + (it % 26)).toByte() }
        server.enqueue(MockResponse.Builder().body(String(payload, StandardCharsets.UTF_8)).build())
        assertArrayEquals(payload, client.downloadTorrentBytes(server.url("/a.torrent").toString()))
        server.takeRequest()

        server.enqueue(MockResponse.Builder().body("").build())
        val emptyError = runCatching { client.downloadTorrentBytes(server.url("/empty.torrent").toString()) }.exceptionOrNull()
        assertEquals("种子文件为空", emptyError?.message)

        server.enqueue(MockResponse.Builder().code(404).body("missing").build())
        val httpError = runCatching { client.downloadTorrentBytes(server.url("/404.torrent").toString()) }.exceptionOrNull()
        assertEquals("下载种子失败：HTTP 404", httpError?.message)
    }

    @Test
    fun readBytesBounded_rejectsDeclaredAndStreamedOversize() = runBlocking {
        val declared = server.url("/too-large").toString()
        server.enqueue(MockResponse.Builder().body("x".repeat(2048)).build())
        val declaredResponse: HttpResponse = httpClient.get(declared)
        val declaredError = runCatching { declaredResponse.readBytesBounded(1024) }.exceptionOrNull()
        assertTrue(declaredError is ResponseTooLargeException)

        val chunked = server.url("/chunked").toString()
        server.enqueue(
            MockResponse.Builder()
                .chunkedBody("y".repeat(2048), 64)
                .build(),
        )
        val chunkedResponse: HttpResponse = httpClient.get(chunked)
        val chunkedError = runCatching { chunkedResponse.readBytesBounded(1024) }.exceptionOrNull()
        assertTrue(chunkedError is ResponseTooLargeException)

        server.enqueue(MockResponse.Builder().body("small").build())
        val okResponse: HttpResponse = httpClient.get(server.url("/ok").toString())
        assertArrayEquals("small".toByteArray(), okResponse.readBytesBounded(1024))
    }

    @Test
    fun pluginFetch_buildsGetAndPostRequestsAndCapsResponseSize() = runBlocking {
        val runtime = QuickJsPluginRuntime(httpClient, Json { ignoreUnknownKeys = true; isLenient = true })
        val origin = "http://plugin.test:${server.port}"

        server.enqueue(
            MockResponse.Builder()
                .setHeader("X-Upstream", "alpha")
                .body("""{"ok":true}""")
                .build(),
        )
        val getPayload = runtime.executePluginFetch(
            requestJson = """{"url":"$origin/api/search?q=hello&page=2","method":"GET","headers":{"X-Custom":"v1","Host":"evil.example"}}""",
            allowedHosts = setOf("plugin.test"),
        )
        val getReq = server.takeRequest()
        assertEquals("/api/search?q=hello&page=2", getReq.target)
        assertEquals("v1", getReq.headers["X-Custom"])
        assertEquals("velaDL/1.0 (Android)", getReq.headers["User-Agent"])
        assertTrue(getPayload.contains(""""status":200"""))
        assertTrue(getPayload.contains(""""x-upstream":"alpha"""))
        assertTrue(getPayload.contains(""""body":"{\"ok\":true}""""))

        server.enqueue(MockResponse.Builder().body("""{"posted":true}""").build())
        runtime.executePluginFetch(
            requestJson = """{"url":"$origin/api/submit","method":"POST","headers":{"Content-Type":"application/json"},"body":"{\"name\":\"dune\"}"}""",
            allowedHosts = setOf("plugin.test"),
        )
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("application/json", postReq.headers["Content-Type"]?.substringBefore(';')?.trim())
        assertEquals("""{"name":"dune"}""", postReq.body?.utf8())

        server.enqueue(MockResponse.Builder().body("z".repeat(4 * 1024 * 1024 + 1)).build())
        val tooLarge = runCatching {
            runtime.executePluginFetch(
                requestJson = """{"url":"$origin/api/huge","method":"GET"}""",
                allowedHosts = setOf("plugin.test"),
            )
        }.exceptionOrNull()
        assertEquals("响应体积超出上限", tooLarge?.message)
    }

    @Test
    fun pluginFetch_cancelsInFlightRequestWithCoroutine() = runBlocking {
        val runtime = QuickJsPluginRuntime(httpClient, Json { ignoreUnknownKeys = true; isLenient = true })
        val origin = "http://plugin.test:${server.port}"
        server.enqueue(
            MockResponse.Builder()
                .headersDelay(2, java.util.concurrent.TimeUnit.SECONDS)
                .body("late")
                .build(),
        )
        val result = withTimeoutOrNull(250L) {
            runtime.executePluginFetch(
                requestJson = """{"url":"$origin/slow","method":"GET"}""",
                allowedHosts = setOf("plugin.test"),
            )
        }
        assertNull(result)
        assertNotNull(server)
    }
}
