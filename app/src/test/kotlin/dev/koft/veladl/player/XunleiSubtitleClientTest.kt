package dev.koft.veladl.player

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XunleiSubtitleClientTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `search parses xunlei oracle response, filters unsupported exts, and ranks exact matches first`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val responseJson = """
                {
                  "code": 0,
                  "data": [
                    {
                      "cid": "1111111111111111111111111111111111111111",
                      "url": "$baseUrl/sub/general.srt",
                      "ext": "srt",
                      "name": "Movie.2024.srt",
                      "languages": ["英语"],
                      "score": 5,
                      "fingerprintf_score": 0,
                      "extra_name": "（网友上传）"
                    },
                    {
                      "cid": "2222222222222222222222222222222222222222",
                      "url": "$baseUrl/sub/binary.idx",
                      "ext": "idx",
                      "name": "Movie.2024.idx",
                      "languages": ["默认"]
                    },
                    {
                      "cid": "3333333333333333333333333333333333333333",
                      "url": "$baseUrl/sub/exact.ass",
                      "ext": "ass",
                      "name": "Movie.2024.chs.ass",
                      "languages": ["简体中文"],
                      "score": 10,
                      "fingerprintf_score": 100,
                      "extra_name": "（精校）"
                    }
                  ]
                }
            """.trimIndent()
            server.enqueue(MockResponse.Builder().code(200).body(responseJson).build())

            val client = XunleiSubtitleClient(OkHttpClient(), json, baseUrl = baseUrl)
            val result = client.search(query = "Movie.2024", cid = "A".repeat(40))
            assertTrue(result.isSuccess)
            val list = result.getOrThrow()
            assertEquals(2, list.size)
            assertEquals("Movie.2024.chs.ass", list[0].name)
            assertTrue(list[0].isExactMatch)
            assertEquals("精确匹配 · 简体中文 · ASS · 精校", list[0].displayDetail())
            assertEquals("Movie.2024.srt", list[1].name)

            val recorded = server.takeRequest()
            assertEquals("/oracle/subtitle", recorded.url.encodedPath)
            assertEquals("Movie.2024", recorded.url.queryParameter("name"))
            assertEquals("A".repeat(40), recorded.url.queryParameter("cid"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `search retries fallback query when primary returns empty`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            server.enqueue(MockResponse.Builder().code(200).body("""{"code":0,"data":[]}""").build())
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"code":0,"data":[{"cid":"CID1","url":"$baseUrl/s.srt","ext":"srt","name":"Frieren S01E01.srt","languages":["简体中文"]}]}""")
                    .build(),
            )

            val client = XunleiSubtitleClient(OkHttpClient(), json, baseUrl = baseUrl)
            val result = client.search(query = "Raw.Release.Name", cid = null, fallbackQuery = "Frieren S01E01")
            assertTrue(result.isSuccess)
            assertEquals(1, result.getOrThrow().size)
            assertEquals("Raw.Release.Name", server.takeRequest().url.queryParameter("name"))
            assertEquals("Frieren S01E01", server.takeRequest().url.queryParameter("name"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `search keeps distinct urls sharing a cid with unique ids and deduplicates identical urls`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val sharedCid = "9".repeat(40)
            val responseJson = """
                {
                  "code": 0,
                  "data": [
                    {
                      "cid": "$sharedCid",
                      "url": "$baseUrl/sub/a.srt",
                      "ext": "srt",
                      "name": "Show.A.srt"
                    },
                    {
                      "cid": "$sharedCid",
                      "url": "$baseUrl/sub/b.srt",
                      "ext": "srt",
                      "name": "Show.B.srt"
                    },
                    {
                      "cid": "$sharedCid",
                      "url": "$baseUrl/sub/a.srt",
                      "ext": "srt",
                      "name": "Show.A.duplicate.srt"
                    }
                  ]
                }
            """.trimIndent()
            server.enqueue(MockResponse.Builder().code(200).body(responseJson).build())

            val client = XunleiSubtitleClient(OkHttpClient(), json, baseUrl = baseUrl)
            val list = client.search(query = "Show").getOrThrow()
            assertEquals(2, list.size)
            assertEquals(2, list.map { it.id }.toSet().size)
        } finally {
            server.close()
        }
    }

    @Test
    fun `search tolerates explicit null json fields`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            server.enqueue(MockResponse.Builder().code(200).body("""{"code":0,"data":null}""").build())
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        {
                          "code": 0,
                          "data": [
                            {
                              "cid": null,
                              "url": "$baseUrl/sub/nullsafe.srt",
                              "ext": null,
                              "name": "NullSafe.srt",
                              "duration": null,
                              "languages": [null, "简体中文"],
                              "score": null,
                              "fingerprintf_score": null,
                              "extra_name": null
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    .build(),
            )

            val client = XunleiSubtitleClient(OkHttpClient(), json, baseUrl = baseUrl)
            assertTrue(client.search(query = "NullData").getOrThrow().isEmpty())
            val list = client.search(query = "NullFields").getOrThrow()
            assertEquals(1, list.size)
            assertEquals("srt", list[0].ext)
            assertEquals(listOf("简体中文"), list[0].languages)
            assertEquals("", list[0].extraName)
            assertEquals(0.0, list[0].score, 0.0)
            assertEquals(0.0, list[0].fingerprintScore, 0.0)
        } finally {
            server.close()
        }
    }

    @Test
    fun `search parses floating point fingerprint score, score, and duration and preserves ranking`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val responseJson = """
                {
                  "code": 0,
                  "data": [
                    {
                      "cid": "1111111111111111111111111111111111111111",
                      "url": "$baseUrl/sub/lower.srt",
                      "ext": "srt",
                      "name": "Movie.Lower.srt",
                      "duration": 316579.5,
                      "languages": ["简体中文"],
                      "score": 8.5,
                      "fingerprintf_score": 23.09,
                      "fingerprintf_status": "success"
                    },
                    {
                      "cid": "2222222222222222222222222222222222222222",
                      "url": "$baseUrl/sub/higher.srt",
                      "ext": "srt",
                      "name": "Movie.Higher.srt",
                      "duration": 316580,
                      "languages": ["简体中文"],
                      "score": 9.25,
                      "fingerprintf_score": 23.85,
                      "fingerprintf_status": "success"
                    }
                  ]
                }
            """.trimIndent()
            server.enqueue(MockResponse.Builder().code(200).body(responseJson).build())

            val client = XunleiSubtitleClient(OkHttpClient(), json, baseUrl = baseUrl)
            val result = client.search(query = "Movie")
            assertTrue(result.isSuccess)
            val list = result.getOrThrow()
            assertEquals(2, list.size)
            assertEquals("Movie.Higher.srt", list[0].name)
            assertEquals(23.85, list[0].fingerprintScore, 0.0001)
            assertEquals(9.25, list[0].score, 0.0001)
            assertEquals(316580L, list[0].durationMs)
            assertTrue(list[0].isExactMatch)
            assertEquals("Movie.Lower.srt", list[1].name)
            assertEquals(23.09, list[1].fingerprintScore, 0.0001)
            assertEquals(8.5, list[1].score, 0.0001)
            assertEquals(316579L, list[1].durationMs)
            assertTrue(list[1].isExactMatch)
        } finally {
            server.close()
        }
    }

    @Test
    fun `downloadToCache normalizes gb18030 srt and extracts chinese subtitle from zip`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = File.createTempFile("vela_xl_sub", "").apply {
            delete()
            mkdirs()
        }
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val sampleText = "1\n00:00:01,000 --> 00:00:03,000\n你好世界\n"
            val gbBytes = sampleText.toByteArray(Charset.forName("GB18030"))
            server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(gbBytes)).build())

            val client = XunleiSubtitleClient(OkHttpClient(), json, baseUrl = baseUrl)
            val gbItem = client.downloadToCache(
                candidate = OnlineSubtitleCandidate(
                    id = "online:ABC123",
                    name = "Demo.chs.srt",
                    url = "$baseUrl/demo.srt",
                    ext = "srt",
                    languages = listOf("简体中文"),
                ),
                cacheDir = tempDir,
            ).getOrThrow()
            val savedFile = File(java.net.URI(gbItem.uri))
            assertEquals(sampleText, savedFile.readText(StandardCharsets.UTF_8))
            assertEquals("zh-Hans", gbItem.language)

            // Zip containing an English file and a Simplified Chinese file -> prefers Chinese
            val zipBytes = ByteArrayOutputStream().use { bos ->
                ZipOutputStream(bos).use { zos ->
                    zos.putNextEntry(ZipEntry("movie.eng.srt"))
                    zos.write("1\n00:00:01,000 --> 00:00:02,000\nHello\n".toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("movie.chs.ass"))
                    zos.write(gbBytes)
                    zos.closeEntry()
                }
                bos.toByteArray()
            }
            server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(zipBytes)).build())
            val zipItem = client.downloadToCache(
                candidate = OnlineSubtitleCandidate(
                    id = "online:ZIP123",
                    name = "movie.zip",
                    url = "$baseUrl/movie.zip",
                    ext = "zip",
                ),
                cacheDir = tempDir,
            ).getOrThrow()
            val zipSaved = File(java.net.URI(zipItem.uri))
            assertEquals(sampleText, zipSaved.readText(StandardCharsets.UTF_8))
            assertTrue(zipItem.label.contains("ASS"))
        } finally {
            tempDir.deleteRecursively()
            server.close()
        }
    }

    @Test
    fun `XunleiCidHasher computes matching sha1 for small and three-window files`() {
        val tempSmall = File.createTempFile("vela_cid_small", ".bin").apply { deleteOnExit() }
        val smallBytes = "hello-xunlei-cid".toByteArray(StandardCharsets.UTF_8)
        tempSmall.writeBytes(smallBytes)
        val expectedSmall = MessageDigest.getInstance("SHA-1").digest(smallBytes)
            .joinToString("") { "%02X".format(it) }
        assertEquals(expectedSmall, XunleiCidHasher.computeCidFromFile(tempSmall))

        val tempLarge = File.createTempFile("vela_cid_large", ".bin").apply { deleteOnExit() }
        val largeBytes = ByteArray(100_000) { i -> (i % 251).toByte() }
        tempLarge.writeBytes(largeBytes)
        val w = XunleiCidHasher.CID_WINDOW_BYTES
        val expectedLarge = XunleiCidHasher.computeCidFromWindows(
            head = largeBytes.copyOfRange(0, w),
            mid = largeBytes.copyOfRange(largeBytes.size / 3, largeBytes.size / 3 + w),
            tail = largeBytes.copyOfRange(largeBytes.size - w, largeBytes.size),
        )
        assertEquals(expectedLarge, XunleiCidHasher.computeCidFromFile(tempLarge))

        val emptyFile = File.createTempFile("vela_cid_empty", ".bin").apply { deleteOnExit() }
        assertNull(XunleiCidHasher.computeCidFromFile(emptyFile))
    }

    @Test
    fun `buildDefaultQuery keeps raw filename without extension and falls back to title`() {
        assertEquals(
            "[Group] FX战士久留美 S01E01 [1080p]",
            XunleiSubtitleClient.buildDefaultQuery("[Group] FX战士久留美 S01E01 [1080p].mkv", "Fallback"),
        )
        assertEquals(
            "Fallback Title",
            XunleiSubtitleClient.buildDefaultQuery("   ", "Fallback Title.mp4"),
        )
        assertEquals("", XunleiSubtitleClient.buildDefaultQuery("", "  "))
    }

    @Test
    fun `buildFallbackQuery formats string episode without throwing`() {
        assertEquals(
            "FX战士久留美 S01E01",
            XunleiSubtitleClient.buildFallbackQuery("[Group] FX战士久留美 S01E01 [1080p].mkv", ""),
        )
        assertEquals(
            "Show Name S02E01-02",
            XunleiSubtitleClient.buildFallbackQuery("Show.Name.S02E01-E02.1080p.WEB-DL.mkv", ""),
        )
        assertEquals(
            "FX战士久留美",
            XunleiSubtitleClient.buildFallbackQuery("[Group] FX战士久留美 - 01 [1080p].mkv", ""),
        )
        assertNull(XunleiSubtitleClient.buildFallbackQuery("", ""))
    }
}
