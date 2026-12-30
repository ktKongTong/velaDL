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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AssrtSubtitleClientTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `search sends bearer token and parses assrt subtitle list`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        {
                          "status": 0,
                          "sub": {
                            "subs": [
                              {
                                "id": 602333,
                                "native_name": "黑客帝国",
                                "videoname": "The.Matrix.1999.1080p.BluRay",
                                "subtype": "ASS/SSA",
                                "lang": { "desc": "简 双语" }
                              }
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                    .build(),
            )

            val client = AssrtSubtitleClient(
                okHttpClient = OkHttpClient(),
                json = json,
                tokenProvider = { "assrt-token-123" },
                baseUrl = baseUrl,
            )
            val result = client.search(SubtitleSearchRequest(query = "The.Matrix"))
            assertTrue(result.isSuccess)
            val list = result.getOrThrow()
            assertEquals(1, list.size)
            assertEquals("online:assrt:602333", list[0].id)
            assertEquals(602333L, list[0].remoteFileId)
            assertEquals("ass", list[0].ext)
            assertEquals("The.Matrix.1999.1080p.BluRay", list[0].name)
            assertEquals("简/双语 · ASS · 黑客帝国", list[0].displayDetail())

            val recorded = server.takeRequest()
            assertEquals("/v1/sub/search", recorded.url.encodedPath)
            assertEquals("The.Matrix", recorded.url.queryParameter("q"))
            assertEquals("Bearer assrt-token-123", recorded.headers["Authorization"])
        } finally {
            server.close()
        }
    }

    @Test
    fun `search rejects missing token and too short query`() = runTest {
        val noTokenClient = AssrtSubtitleClient(
            okHttpClient = OkHttpClient(),
            json = json,
            tokenProvider = { "" },
        )
        assertTrue(noTokenClient.search(SubtitleSearchRequest(query = "Matrix")).isFailure)

        val shortClient = AssrtSubtitleClient(
            okHttpClient = OkHttpClient(),
            json = json,
            tokenProvider = { "tok" },
        )
        val err = shortClient.search(SubtitleSearchRequest(query = "ab"))
        assertTrue(err.isFailure)
        assertTrue(err.exceptionOrNull()?.message.orEmpty().contains("3"))
    }

    @Test
    fun `download fetches detail, strips auth header on download host, extracts zip and normalizes gb18030`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = File.createTempFile("vela_assrt", "").apply {
            delete()
            mkdirs()
        }
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val fileUrl = server.url("/dl/pack.zip").toString()
            val sampleText = "1\n00:00:01,000 --> 00:00:03,000\n你好射手网\n"
            val gbBytes = sampleText.toByteArray(Charset.forName("GB18030"))
            val zipBytes = ByteArrayOutputStream().use { bos ->
                ZipOutputStream(bos).use { zos ->
                    zos.putNextEntry(ZipEntry("movie.chs.srt"))
                    zos.write(gbBytes)
                    zos.closeEntry()
                }
                bos.toByteArray()
            }

            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        {
                          "status": 0,
                          "sub": {
                            "subs": [
                              {
                                "id": 123456,
                                "filename": "pack.zip",
                                "url": "$fileUrl",
                                "filelist": []
                              }
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(zipBytes)).build())

            val client = AssrtSubtitleClient(
                okHttpClient = OkHttpClient(),
                json = json,
                tokenProvider = { "assrt-secret" },
                baseUrl = baseUrl,
            )
            val candidate = OnlineSubtitleCandidate(
                id = "online:assrt:123456",
                name = "Matrix",
                url = "",
                ext = "srt",
                languages = listOf("简体中文"),
                providerId = OnlineSubtitleProviderId.ASSRT.wireId,
                remoteFileId = 123456L,
            )
            val item = client.downloadToCache(candidate, tempDir).getOrThrow()
            val savedFile = File(java.net.URI(item.uri))
            assertEquals(sampleText, savedFile.readText(StandardCharsets.UTF_8))

            val detailReq = server.takeRequest()
            assertEquals("/v1/sub/detail", detailReq.url.encodedPath)
            assertEquals("123456", detailReq.url.queryParameter("id"))
            assertEquals("Bearer assrt-secret", detailReq.headers["Authorization"])

            val dlReq = server.takeRequest()
            assertEquals("/dl/pack.zip", dlReq.url.encodedPath)
            assertNull(dlReq.headers["Authorization"])
        } finally {
            tempDir.deleteRecursively()
            server.close()
        }
    }

    @Test
    fun `download reports unsupported rar archive clearly`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = File.createTempFile("vela_assrt_rar", "").apply {
            delete()
            mkdirs()
        }
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        {
                          "status": 0,
                          "sub": {
                            "subs": [
                              {
                                "id": 999,
                                "filename": "sub.rar",
                                "url": "${server.url("/dl/sub.rar")}",
                                "filelist": []
                              }
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                    .build(),
            )
            val client = AssrtSubtitleClient(
                okHttpClient = OkHttpClient(),
                json = json,
                tokenProvider = { "tok" },
                baseUrl = baseUrl,
            )
            val res = client.downloadToCache(
                OnlineSubtitleCandidate(
                    id = "online:assrt:999",
                    name = "RarSub",
                    url = "",
                    ext = "srt",
                    providerId = OnlineSubtitleProviderId.ASSRT.wireId,
                    remoteFileId = 999L,
                ),
                tempDir,
            )
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("RAR"))
        } finally {
            tempDir.deleteRecursively()
            server.close()
        }
    }
}
