package dev.koft.veladl.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class XunleiHeatmapClientTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `parseAnchorLineResponse preserves float precision, deduplicates max per bucket, sorts, and handles empty`() {
        val client = XunleiHeatmapClient(OkHttpClient(), json)
        val rawJson = """
            {
              "result": 0,
              "msg": "ok",
              "data": {
                "report_detail": [
                  { "report_film_progress": 50, "total": 2.5 },
                  { "report_film_progress": 2, "total": 1.25 },
                  { "report_film_progress": 50, "total": 5.125 },
                  { "report_film_progress": 1, "total": 2.0 },
                  { "report_film_progress": 0, "total": 99.0 },
                  { "report_film_progress": 101, "total": 99.0 },
                  { "report_film_progress": 3, "total": -1.0 },
                  { "report_film_progress": 100, "total": 2.5625 }
                ],
                "total_report": 134
              }
            }
        """.trimIndent()

        val points = client.parseAnchorLineResponse(rawJson)!!
        assertEquals(listOf(1, 2, 50, 100), points.map { it.progressPercent })
        assertEquals(5.125, points[2].rawScore, 1e-9)
        assertEquals(1.0f, points[2].normalized, 1e-5f)
        assertEquals(0.5f, points[3].normalized, 1e-5f)

        val emptyResp = """{"data":{},"msg":"该视频暂无上报曲线","result":-1001}"""
        assertEquals(emptyList<HeatmapPoint>(), client.parseAnchorLineResponse(emptyResp))

        assertNull(client.parseAnchorLineResponse("{not valid json"))
        assertNull(client.parseAnchorLineResponse("""{"result":500,"msg":"err","data":{}}"""))
        assertNull(client.parseAnchorLineResponse("[]"))
    }

    @Test
    fun `fetchHeatmap sends required params, caches hits and -1001, and rejects zero gcid`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            var nowMs = 1_000L
            val baseUrl = server.url("/").toString().trimEnd('/')
            val validGcid = "ADDD4687CB5AEEAF62486B5172E02E046E897E10"
            val missingGcid = "DEADBEF1234567890ABCDEF1234567890ABCDEF1"

            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        {
                          "result": 0,
                          "msg": "ok",
                          "data": {
                            "report_detail": [
                              { "report_film_progress": 1, "total": 1.0 },
                              { "report_film_progress": 50, "total": 4.0 },
                              { "report_film_progress": 100, "total": 2.0 }
                            ],
                            "total_report": 10
                          }
                        }
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"data":{},"msg":"该视频暂无上报曲线","result":-1001}""")
                    .build(),
            )

            val client = XunleiHeatmapClient(
                okHttpClient = OkHttpClient(),
                json = json,
                anchorBaseUrl = baseUrl,
                gcidBaseUrl = baseUrl,
                clockMs = { nowMs },
            )

            // All-zero GCID must be rejected locally without hitting the server.
            assertTrue(client.fetchHeatmap("0".repeat(40), isLocal = false).isEmpty())
            assertEquals(0, server.requestCount)

            val first = client.fetchHeatmap(validGcid.lowercase(), isLocal = true)
            assertEquals(3, first.size)
            assertEquals(1, server.requestCount)

            val recorded = server.takeRequest()
            assertEquals("/active/GetAnchorLine", recorded.url.encodedPath)
            assertEquals(validGcid, recorded.url.queryParameter("gcid"))
            assertEquals("1", recorded.url.queryParameter("is_local"))
            assertEquals("veladl", recorded.url.queryParameter("peerid"))
            assertEquals("shoulei", recorded.url.queryParameter("referfrom"))

            // Cached hit should not trigger another request.
            val cached = client.fetchHeatmap(validGcid, isLocal = true)
            assertEquals(first, cached)
            assertEquals(1, server.requestCount)

            // -1001 degrades silently to empty and is cached briefly.
            assertTrue(client.fetchHeatmap(missingGcid, isLocal = false).isEmpty())
            assertEquals(2, server.requestCount)
            assertTrue(client.fetchHeatmap(missingGcid, isLocal = false).isEmpty())
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `fetchHeatmap degrades silently on network failure and malformed payload`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val gcid = "111122223333444455556666777788889999AAAA"
            server.enqueue(MockResponse.Builder().code(500).body("boom").build())
            server.enqueue(MockResponse.Builder().code(200).body("not-json").build())

            val client = XunleiHeatmapClient(
                okHttpClient = OkHttpClient(),
                json = json,
                anchorBaseUrl = baseUrl,
                gcidBaseUrl = baseUrl,
            )

            assertTrue(client.fetchHeatmap(gcid, isLocal = false).isEmpty())
            assertTrue(client.fetchHeatmap(gcid, isLocal = false).isEmpty())
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `parseGcidResponse handles string result ok, uppercase normalization, and invalid payloads`() {
        val client = XunleiHeatmapClient(OkHttpClient(), json)
        val valid = """{"result":"ok","info":"success","data":{"gcid":"addd4687cb5aeeaf62486b5172e02e046e897e10","filesize":123}}"""
        assertEquals("ADDD4687CB5AEEAF62486B5172E02E046E897E10", client.parseGcidResponse(valid))

        assertNull(client.parseGcidResponse("""{"result":"ok","data":{"gcid":""}}"""))
        assertNull(client.parseGcidResponse("""{"result":"ok","data":{"gcid":"0000000000000000000000000000000000000000"}}"""))
        assertNull(client.parseGcidResponse("""{"result":"ok","data":{"gcid":"not-hex"}}"""))
        assertNull(client.parseGcidResponse("""{"result":"ok"}"""))
        assertNull(client.parseGcidResponse("invalid"))
    }

    @Test
    fun `queryGcidForUrl posts json body and skips loopback or non-http urls`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val expectedGcid = "E1FD068563CC8BC267F0E2FD268A9FE436D7BCB3"
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"result":"ok","info":"success","data":{"gcid":"$expectedGcid"}}""")
                    .build(),
            )

            val client = XunleiHeatmapClient(
                okHttpClient = OkHttpClient(),
                json = json,
                anchorBaseUrl = baseUrl,
                gcidBaseUrl = baseUrl,
            )

            assertNull(client.queryGcidForUrl("http://127.0.0.1:8080/stream?token=1"))
            assertNull(client.queryGcidForUrl("http://localhost:9000/video.mp4"))
            assertNull(client.queryGcidForUrl("http://[::1]:8080/video.mp4"))
            assertNull(client.queryGcidForUrl("http://[0:0:0:0:0:ffff:7f00:1]:8080/video.mp4"))
            assertNull(client.queryGcidForUrl("file:///sdcard/movie.mp4"))
            assertEquals(0, server.requestCount)

            val targetUrl = "https://example.com/videos/sample.mp4"
            assertEquals(expectedGcid, client.queryGcidForUrl(targetUrl))
            assertEquals(1, server.requestCount)
            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("/file_info/cli_api/hfe_query_gcid", recorded.url.encodedPath)
            assertEquals("1", recorded.url.queryParameter("rd"))
            assertTrue(recorded.headers["Content-Type"]?.startsWith("application/json") == true)
            assertEquals("""{"url":"$targetUrl"}""", recorded.body?.utf8())
        } finally {
            server.close()
        }
    }

    @Test
    fun `HeatmapCurveMath handles empty, single point, flat line, and clear multi-peak curves`() {
        // Empty
        assertTrue(HeatmapCurveMath.normalizeAndDetectPeaks(emptyList()).isEmpty())
        val emptyGeom = HeatmapCurveMath.buildCurveGeometry(emptyList(), 200f, 30f, 20f)
        assertTrue(emptyGeom.coordinates.isEmpty())
        assertTrue(emptyGeom.segments.isEmpty())

        // Single point
        val single = HeatmapCurveMath.normalizeAndDetectPeaks(listOf(HeatmapPoint(40, 3.5)))
        assertEquals(1, single.size)
        assertEquals(1.0f, single[0].normalized, 1e-5f)
        assertFalse(single[0].isPeak)
        val singleGeom = HeatmapCurveMath.buildCurveGeometry(single, 100f, 30f, 20f)
        assertEquals(1, singleGeom.coordinates.size)
        assertTrue(singleGeom.segments.isEmpty())

        // Flat zero line
        val zeros = HeatmapCurveMath.normalizeAndDetectPeaks((1..10).map { HeatmapPoint(it * 10, 0.0) })
        assertTrue(zeros.all { it.normalized == 0f && !it.isPeak })

        // Flat non-zero line
        val flat = HeatmapCurveMath.normalizeAndDetectPeaks((1..10).map { HeatmapPoint(it * 10, 4.0) })
        assertTrue(flat.all { it.normalized == 1f && !it.isPeak })

        // Clear multi-peak curve
        val scores = (1..100).map { p ->
            val v = when (p) {
                20 -> 10.0
                19, 21 -> 6.0
                65 -> 8.0
                64, 66 -> 5.0
                else -> 1.0
            }
            HeatmapPoint(p, v)
        }
        val normalized = HeatmapCurveMath.normalizeAndDetectPeaks(scores)
        val peakBuckets = normalized.filter { it.isPeak }.map { it.progressPercent }
        assertEquals(listOf(20, 65), peakBuckets)

        val baselineY = 40f
        val maxH = 20f
        val geom = HeatmapCurveMath.buildCurveGeometry(normalized, width = 300f, baselineY = baselineY, maxHeight = maxH)
        assertEquals(100, geom.coordinates.size)
        assertEquals(99, geom.segments.size)
        assertEquals(0f, geom.coordinates.first().first, 1e-4f)
        assertEquals(300f, geom.coordinates.last().first, 1e-4f)
        for (seg in geom.segments) {
            assertTrue(seg.y1 in (baselineY - maxH - 1e-3f)..(baselineY + 1e-3f))
            assertTrue(seg.y2 in (baselineY - maxH - 1e-3f)..(baselineY + 1e-3f))
            assertTrue(seg.y3 in (baselineY - maxH - 1e-3f)..(baselineY + 1e-3f))
        }
    }

    @Test
    fun `XunleiGcidHasher selects documented block sizes and computes outer sha1 over block sha1 digests`() {
        val mb = 1024L * 1024L
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_256K, XunleiGcidHasher.selectBlockSize(1L))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_256K, XunleiGcidHasher.selectBlockSize(128L * mb))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_512K, XunleiGcidHasher.selectBlockSize(128L * mb + 1L))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_512K, XunleiGcidHasher.selectBlockSize(256L * mb))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_1M, XunleiGcidHasher.selectBlockSize(256L * mb + 1L))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_1M, XunleiGcidHasher.selectBlockSize(512L * mb))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_2M, XunleiGcidHasher.selectBlockSize(512L * mb + 1L))
        assertEquals(XunleiGcidHasher.BLOCK_SIZE_2M, XunleiGcidHasher.selectBlockSize(2048L * mb))

        // Multi-block composition test: 256KB + 12345 bytes (2 blocks).
        val blockSize = XunleiGcidHasher.BLOCK_SIZE_256K
        val payload = ByteArray(blockSize + 12_345) { idx -> (idx * 31 % 251).toByte() }
        val inner1 = MessageDigest.getInstance("SHA-1").digest(payload.copyOfRange(0, blockSize))
        val inner2 = MessageDigest.getInstance("SHA-1").digest(payload.copyOfRange(blockSize, payload.size))
        val outer = MessageDigest.getInstance("SHA-1").apply {
            update(inner1)
            update(inner2)
        }.digest().joinToString("") { "%02X".format(it) }

        assertEquals(outer, XunleiGcidHasher.computeGcidFromBytes(payload))

        val tempFile = File.createTempFile("vela_gcid_test", ".bin")
        val emptyFile = File.createTempFile("vela_gcid_empty", ".bin")
        try {
            XunleiGcidHasher.clearCacheForTest()
            tempFile.writeBytes(payload)
            assertEquals(outer, XunleiGcidHasher.computeGcidFromFile(tempFile))
            assertEquals(outer, XunleiGcidHasher.computeGcidCached(tempFile))
            assertNull(XunleiGcidHasher.computeGcidFromFile(emptyFile))
            assertNull(XunleiGcidHasher.computeGcidFromFile(File(tempFile.parentFile, "does_not_exist.bin")))

            // Modifying file size/content changes cached key and result.
            val modified = payload.copyOf(payload.size + 1)
            modified[modified.lastIndex] = 7
            tempFile.writeBytes(modified)
            val newGcid = XunleiGcidHasher.computeGcidCached(tempFile)
            assertNotEquals(outer, newGcid)
            assertEquals(XunleiGcidHasher.computeGcidFromBytes(modified), newGcid)

            // Cancellation callback propagates cleanly.
            var calls = 0
            var cancelled = false
            try {
                XunleiGcidHasher.computeGcidFromFile(tempFile) {
                    calls++
                    if (calls >= 2) throw CancellationException("cancelled")
                }
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
        } finally {
            tempFile.delete()
            emptyFile.delete()
            XunleiGcidHasher.clearCacheForTest()
        }
    }
}
