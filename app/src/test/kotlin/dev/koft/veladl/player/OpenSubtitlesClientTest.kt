package dev.koft.veladl.player

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class OpenSubtitlesClientTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `search sends headers and params, ranks hash match then chinese then downloads`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/api/v1").toString().trimEnd('/')
            val responseJson = """
                {
                  "data": [
                    {
                      "id": "1",
                      "attributes": {
                        "language": "en",
                        "download_count": 5000,
                        "ratings": 7.5,
                        "release": "Show.S01E01.1080p.WEB",
                        "hearing_impaired": true,
                        "machine_translated": false,
                        "ai_translated": false,
                        "moviehash_match": false,
                        "uploader": { "name": "engUser" },
                        "files": [{ "file_id": 101, "file_name": "show.en.srt" }]
                      }
                    },
                    {
                      "id": "2",
                      "attributes": {
                        "language": "zh-cn",
                        "download_count": 1200,
                        "ratings": 9.2,
                        "release": "Show.S01E01.1080p.CHS",
                        "hearing_impaired": false,
                        "machine_translated": true,
                        "ai_translated": false,
                        "moviehash_match": false,
                        "uploader": { "name": "zhUser" },
                        "files": [{ "file_id": 202, "file_name": "show.zh.ass" }]
                      }
                    },
                    {
                      "id": "3",
                      "attributes": {
                        "language": "en",
                        "download_count": 10,
                        "ratings": 0.0,
                        "release": "Show.S01E01.HASHMATCH",
                        "moviehash_match": true,
                        "files": [{ "file_id": 303, "file_name": "hash.srt" }]
                      }
                    }
                  ]
                }
            """.trimIndent()
            server.enqueue(MockResponse.Builder().code(200).body(responseJson).build())

            val client = OpenSubtitlesClient(
                okHttpClient = OkHttpClient(),
                json = json,
                configProvider = { OpenSubtitlesConfig(apiKey = "test-api-key") },
                userAgent = "velaDL vTest",
                baseUrlOverride = baseUrl,
            )
            val result = client.search(
                SubtitleSearchRequest(
                    query = "Show.S01E01.1080p",
                    fileName = "Show.S01E01.1080p.mkv",
                    movieHash = "0123456789abcdef",
                ),
            )
            assertTrue(result.isSuccess)
            val list = result.getOrThrow()
            assertEquals(3, list.size)
            assertEquals(303L, list[0].remoteFileId)
            assertTrue(list[0].isExactMatch)
            assertEquals("Hash匹配 · 英语 · SRT · 10下载", list[0].displayDetail())

            assertEquals(202L, list[1].remoteFileId)
            assertEquals("简体中文 · ASS · ★9.2 · 1.2k下载 · 机翻 · zhUser", list[1].displayDetail())

            assertEquals(101L, list[2].remoteFileId)
            assertEquals("英语 · SRT · ★7.5 · 5.0k下载 · HI · engUser", list[2].displayDetail())

            val recorded = server.takeRequest()
            assertEquals("test-api-key", recorded.headers["Api-Key"])
            assertEquals("velaDL vTest", recorded.headers["User-Agent"])
            assertEquals("0123456789abcdef", recorded.url.queryParameter("moviehash"))
            assertEquals("Show", recorded.url.queryParameter("query"))
            assertEquals("1", recorded.url.queryParameter("season_number"))
            assertEquals("1", recorded.url.queryParameter("episode_number"))
            assertEquals("zh-cn,zh-tw,ze,en", recorded.url.queryParameter("languages"))
            assertNull(recorded.headers["Authorization"])
        } finally {
            server.close()
        }
    }

    @Test
    fun `search fails cleanly when api key is missing`() = runTest {
        val client = OpenSubtitlesClient(
            okHttpClient = OkHttpClient(),
            json = json,
            configProvider = { OpenSubtitlesConfig() },
        )
        val result = client.search(SubtitleSearchRequest(query = "Matrix"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("API Key"))
    }

    @Test
    fun `login caches jwt token and download omits api key on signed cdn request`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = File.createTempFile("vela_os_sub", "").apply {
            delete()
            mkdirs()
        }
        try {
            val baseUrl = server.url("/api/v1").toString().trimEnd('/')
            val cdnUrl = server.url("/cdn/file.srt").toString()
            val sampleText = "1\n00:00:01,000 --> 00:00:03,000\n你好世界\n"
            val gbBytes = sampleText.toByteArray(Charset.forName("GB18030"))

            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"token":"jwt-abc","base_url":"vip-api.opensubtitles.com","user":{"allowed_downloads":1000,"vip":true}}""")
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"link":"$cdnUrl","file_name":"matrix.chs.srt","remaining":999}""")
                    .build(),
            )
            server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(gbBytes)).build())
            // Second download reuses cached JWT without calling /login again.
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"link":"$cdnUrl","file_name":"matrix2.chs.srt","remaining":998}""")
                    .build(),
            )
            server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(gbBytes)).build())

            val client = OpenSubtitlesClient(
                okHttpClient = OkHttpClient(),
                json = json,
                configProvider = {
                    OpenSubtitlesConfig(
                        authMode = OpenSubtitlesAuthMode.ACCOUNT,
                        apiKey = "key-1",
                        username = "kt",
                        password = "secret",
                    )
                },
                userAgent = "velaDL vTest",
                baseUrlOverride = baseUrl,
            )
            val candidate = OnlineSubtitleCandidate(
                id = "online:os:555",
                name = "Matrix",
                url = "",
                ext = "srt",
                languages = listOf("简体中文"),
                providerId = OnlineSubtitleProviderId.OPENSUBTITLES.wireId,
                remoteFileId = 555L,
            )
            val item1 = client.downloadToCache(candidate, tempDir).getOrThrow()
            val savedFile = File(java.net.URI(item1.uri))
            assertEquals(sampleText, savedFile.readText(StandardCharsets.UTF_8))

            val loginReq = server.takeRequest()
            assertEquals("/api/v1/login", loginReq.url.encodedPath)
            val dlReq = server.takeRequest()
            assertEquals("/api/v1/download", dlReq.url.encodedPath)
            assertEquals("Bearer jwt-abc", dlReq.headers["Authorization"])
            val cdnReq = server.takeRequest()
            assertEquals("/cdn/file.srt", cdnReq.url.encodedPath)
            assertNull(cdnReq.headers["Api-Key"])
            assertNull(cdnReq.headers["Authorization"])

            assertTrue(client.downloadToCache(candidate, tempDir).isSuccess)
            val dlReq2 = server.takeRequest()
            assertEquals("/api/v1/download", dlReq2.url.encodedPath)
            assertEquals("Bearer jwt-abc", dlReq2.headers["Authorization"])
        } finally {
            tempDir.deleteRecursively()
            server.close()
        }
    }

    @Test
    fun `download surfaces readable quota error on 406 and retries login on 401`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = File.createTempFile("vela_os_err", "").apply {
            delete()
            mkdirs()
        }
        try {
            val baseUrl = server.url("/api/v1").toString().trimEnd('/')
            val anonClient = OpenSubtitlesClient(
                okHttpClient = OkHttpClient(),
                json = json,
                configProvider = { OpenSubtitlesConfig(apiKey = "key-anon") },
                baseUrlOverride = baseUrl,
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(406)
                    .body("""{"message":"Quota exceeded","remaining":0,"reset_time":"12 hours"}""")
                    .build(),
            )
            val candidate = OnlineSubtitleCandidate(
                id = "online:os:777",
                name = "Demo",
                url = "",
                ext = "srt",
                providerId = OnlineSubtitleProviderId.OPENSUBTITLES.wireId,
                remoteFileId = 777L,
            )
            val quotaErr = anonClient.downloadToCache(candidate, tempDir)
            assertTrue(quotaErr.isFailure)
            val msg = quotaErr.exceptionOrNull()?.message.orEmpty()
            assertTrue(msg.contains("配额已用完"))
            assertTrue(msg.contains("12 hours"))
            assertTrue(msg.contains("账号"))

            // 401 triggers refresh login once.
            val cdnUrl = server.url("/cdn/ok.srt").toString()
            server.enqueue(MockResponse.Builder().code(200).body("""{"token":"old-jwt"}""").build())
            server.enqueue(MockResponse.Builder().code(401).body("""{"message":"expired"}""").build())
            server.enqueue(MockResponse.Builder().code(200).body("""{"token":"new-jwt"}""").build())
            server.enqueue(MockResponse.Builder().code(200).body("""{"link":"$cdnUrl","file_name":"ok.srt"}""").build())
            server.enqueue(MockResponse.Builder().code(200).body("1\n00:00:01,000 --> 00:00:02,000\nHi\n").build())

            val acctClient = OpenSubtitlesClient(
                okHttpClient = OkHttpClient(),
                json = json,
                configProvider = {
                    OpenSubtitlesConfig(
                        authMode = OpenSubtitlesAuthMode.ACCOUNT,
                        apiKey = "k",
                        username = "u",
                        password = "p",
                    )
                },
                baseUrlOverride = baseUrl,
            )
            val ok = acctClient.downloadToCache(candidate, tempDir)
            assertTrue(ok.isSuccess)
        } finally {
            tempDir.deleteRecursively()
            server.close()
        }
    }

    @Test
    fun `moviehash computes exact 64-bit checksum and rejects small files`() {
        val small = File.createTempFile("vela_os_small", ".bin").apply { deleteOnExit() }
        small.writeBytes(ByteArray(1024))
        assertNull(OpenSubtitlesMovieHasher.computeHashFromFile(small))

        val chunk = OpenSubtitlesMovieHasher.HASH_CHUNK_BYTES
        val head = ByteArray(chunk)
        val tail = ByteArray(chunk)
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putLong(0, 0x0102030405060708L)
        ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN).putLong(chunk - 8, 0x1020304050607080L)
        val size = chunk * 2L + 16L
        val expected = size + 0x0102030405060708L + 0x1020304050607080L
        assertEquals("%016x".format(java.util.Locale.US, expected), OpenSubtitlesMovieHasher.computeHash(size, head, tail))

        val fullFile = File.createTempFile("vela_os_full", ".bin").apply { deleteOnExit() }
        fullFile.writeBytes(head + ByteArray(16) + tail)
        val fromFile = OpenSubtitlesMovieHasher.computeHashFromFile(fullFile)
        assertNotNull(fromFile)
        assertEquals("%016x".format(java.util.Locale.US, expected), fromFile?.first)
        assertEquals(size, fromFile?.second)
    }

    @Test
    fun `OnlineSubtitleUiState keeps per-provider search results when switching`() {
        val xlItem = OnlineSubtitleCandidate(id = "xl1", name = "XL", url = "https://x/1.srt", ext = "srt")
        val osItem = OnlineSubtitleCandidate(
            id = "online:os:1",
            name = "OS",
            url = "",
            ext = "srt",
            providerId = OnlineSubtitleProviderId.OPENSUBTITLES.wireId,
            remoteFileId = 1L,
        )
        val s1 = OnlineSubtitleUiState(query = "Demo")
            .withProviderState(
                OnlineSubtitleProviderId.XUNLEI,
                OnlineSubtitleProviderState(hasSearched = true, results = listOf(xlItem)),
            )
        val s2 = s1.switchProvider(OnlineSubtitleProviderId.OPENSUBTITLES)
        assertFalse(s2.hasSearched)
        assertTrue(s2.results.isEmpty())

        val s3 = s2.withProviderState(
            OnlineSubtitleProviderId.OPENSUBTITLES,
            OnlineSubtitleProviderState(hasSearched = true, results = listOf(osItem)),
        )
        val backToXl = s3.switchProvider(OnlineSubtitleProviderId.XUNLEI)
        assertTrue(backToXl.hasSearched)
        assertEquals(listOf(xlItem), backToXl.results)
    }

    @Test
    fun `api key auth mode ignores leftover account credentials and skips login`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/api/v1").toString().trimEnd('/')
            server.enqueue(MockResponse.Builder().code(200).body("""{"data":[]}""").build())
            val client = OpenSubtitlesClient(
                okHttpClient = OkHttpClient(),
                json = json,
                configProvider = {
                    OpenSubtitlesConfig(
                        authMode = OpenSubtitlesAuthMode.API_KEY,
                        apiKey = "only-key",
                        username = "stale-user",
                        password = "stale-password",
                    )
                },
                baseUrlOverride = baseUrl,
            )
            assertTrue(client.search(SubtitleSearchRequest(query = "Matrix")).isSuccess)
            val req = server.takeRequest()
            assertEquals("/api/v1/subtitles", req.url.encodedPath)
            assertEquals("only-key", req.headers["Api-Key"])
            assertNull(req.headers["Authorization"])
        } finally {
            server.close()
        }
    }
}
