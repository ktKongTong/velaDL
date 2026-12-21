package com.mgp.app.download

import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class HttpDownloadProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun contentDispositionExtraction_handlesPlainRfc5987AndTraversal() {
        assertEquals(
            "movie.mkv",
            HttpDownloadProvider.extractFileNameFromContentDisposition(
                """attachment; filename="movie.mkv"""",
            ),
        )
        assertEquals(
            "中文电影 2026.mp4",
            HttpDownloadProvider.extractFileNameFromContentDisposition(
                """attachment; filename="fallback.mp4"; filename*=UTF-8''%E4%B8%AD%E6%96%87%E7%94%B5%E5%BD%B1%202026.mp4""",
            ),
        )
        assertEquals(
            "evil.mkv",
            HttpDownloadProvider.extractFileNameFromContentDisposition(
                """attachment; filename="../../etc/evil.mkv"""",
            ),
        )
        assertNull(
            HttpDownloadProvider.extractFileNameFromContentDisposition(
                """attachment; filename=".."""",
            ),
        )
    }

    @Test
    fun parseContentRange_parsesStandardAndWildcardTotal() {
        val full = HttpDownloadProvider.parseContentRange("bytes 100-499/1000")
        assertEquals(HttpDownloadProvider.ContentRangeSpec(100L, 499L, 1000L), full)

        val unknownTotal = HttpDownloadProvider.parseContentRange("bytes 0-99/*")
        assertEquals(HttpDownloadProvider.ContentRangeSpec(0L, 99L, null), unknownTotal)

        assertEquals(2048L, HttpDownloadProvider.parseTotalFromContentRange("bytes */2048"))
    }

    @Test
    fun httpProvider_handlesRedirectAndContentDisposition() = runBlocking {
        val payload = ByteArray(1024) { (it % 251).toByte() }
        val server = startOneShotHttpServer { path, _ ->
            if (path == "/start") {
                "HTTP/1.1 302 Found\r\nLocation: /cdn/download?id=9\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII)
            } else {
                val hdr = (
                    "HTTP/1.1 200 OK\r\n" +
                        "Content-Disposition: attachment; filename=\"Sample.Show.S01E01.mkv\"\r\n" +
                        "Accept-Ranges: bytes\r\n" +
                        "Content-Length: ${payload.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
                hdr + payload
            }
        }
        try {
            val provider = HttpDownloadProvider(
                client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build(),
                downloadDirResolver = { tempFolder.root },
            )
            val task = DownloadTask(
                infoHash = "http_redirect_test",
                title = "download_1.mp4",
                magnetUri = "http://127.0.0.1:${server.localPort}/start",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 0L,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.WAITING,
                providerType = DownloadProviderType.HTTP,
                selectedFileIndices = listOf(0),
                primaryMediaFile = "download_1.mp4",
            )
            provider.startOrResume(task, sequential = true)
            val refreshed = waitForTerminalState(provider, task)

            assertEquals(TaskStatus.COMPLETED, refreshed.status)
            assertEquals("Sample.Show.S01E01.mkv", refreshed.primaryMediaFile)
            assertEquals(payload.size.toLong(), refreshed.downloadedBytes)
            val file = File(tempFolder.root, "Sample.Show.S01E01.mkv")
            assertTrue(file.exists())
            assertArrayEquals(payload, file.readBytes())
        } finally {
            server.close()
        }
    }

    @Test
    fun httpProvider_fallsBackCleanlyWhenServerIgnoresRangeAndFlagsTruncatedBody() = runBlocking {
        val fullPayload = ByteArray(512) { (it % 127).toByte() }
        val existingFile = File(tempFolder.root, "fallback.mp4")
        existingFile.writeBytes(ByteArray(128) { 0x55 }) // partial file from earlier attempt

        var seenRangeHeader: String? = null
        val server = startOneShotHttpServer { _, headers ->
            seenRangeHeader = headers["range"]
            // Ignore Range header and return 200 OK with full payload
            val hdr = (
                "HTTP/1.1 200 OK\r\n" +
                    "Accept-Ranges: none\r\n" +
                    "Content-Length: ${fullPayload.size}\r\n" +
                    "Connection: close\r\n\r\n"
                ).toByteArray(StandardCharsets.US_ASCII)
            hdr + fullPayload
        }
        try {
            val provider = HttpDownloadProvider(
                client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build(),
                downloadDirResolver = { tempFolder.root },
            )
            val task = DownloadTask(
                infoHash = "http_non_range_fallback",
                title = "fallback.mp4",
                magnetUri = "http://127.0.0.1:${server.localPort}/file.mp4",
                savePath = tempFolder.root.absolutePath,
                totalBytes = fullPayload.size.toLong(),
                downloadedBytes = 128L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.WAITING,
                providerType = DownloadProviderType.HTTP,
                selectedFileIndices = listOf(0),
                primaryMediaFile = "fallback.mp4",
            )
            provider.startOrResume(task, sequential = true)
            val refreshed = waitForTerminalState(provider, task)

            assertEquals("bytes=128-", seenRangeHeader)
            assertEquals(TaskStatus.COMPLETED, refreshed.status)
            assertArrayEquals(fullPayload, existingFile.readBytes())
        } finally {
            server.close()
        }
    }

    @Test
    fun httpProvider_marksTruncatedResponseAsError() = runBlocking {
        val server = startOneShotHttpServer { _, _ ->
            // Promises 1000 bytes but closes after 100 bytes
            val hdr = "HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n"
                .toByteArray(StandardCharsets.US_ASCII)
            hdr + ByteArray(100) { 1 }
        }
        try {
            val provider = HttpDownloadProvider(
                client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build(),
                downloadDirResolver = { tempFolder.root },
            )
            val task = DownloadTask(
                infoHash = "http_truncated_test",
                title = "trunc.mp4",
                magnetUri = "http://127.0.0.1:${server.localPort}/trunc.mp4",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 0L,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.WAITING,
                providerType = DownloadProviderType.HTTP,
                selectedFileIndices = listOf(0),
                primaryMediaFile = "trunc.mp4",
            )
            provider.startOrResume(task, sequential = true)
            val refreshed = waitForTerminalState(provider, task)

            assertEquals(TaskStatus.ERROR, refreshed.status)
        } finally {
            server.close()
        }
    }

    private suspend fun waitForTerminalState(
        provider: HttpDownloadProvider,
        task: DownloadTask,
    ): DownloadTask {
        repeat(60) {
            val refreshed = provider.refreshTask(task, null)
            if (refreshed.status == TaskStatus.COMPLETED || refreshed.status == TaskStatus.ERROR) {
                return refreshed
            }
            delay(50L)
        }
        return provider.refreshTask(task, null)
    }

    private fun startOneShotHttpServer(
        handler: (path: String, headers: Map<String, String>) -> ByteArray,
    ): ServerSocket {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                client.use { sock ->
                    val input = BufferedInputStream(sock.getInputStream())
                    val output = BufferedOutputStream(sock.getOutputStream())
                    val lines = mutableListOf<String>()
                    while (true) {
                        val sb = StringBuilder()
                        var prev = -1
                        while (true) {
                            val b = input.read()
                            if (b == -1) break
                            if (b == '\n'.code) {
                                if (prev == '\r'.code && sb.isNotEmpty()) sb.setLength(sb.length - 1)
                                break
                            }
                            sb.append(b.toChar())
                            prev = b
                        }
                        val line = sb.toString()
                        if (line.isEmpty()) break
                        lines += line
                    }
                    val reqParts = lines.firstOrNull()?.split(" ").orEmpty()
                    val path = reqParts.getOrNull(1) ?: "/"
                    val headers = lines.drop(1).mapNotNull { l ->
                        val idx = l.indexOf(':')
                        if (idx > 0) l.substring(0, idx).trim().lowercase() to l.substring(idx + 1).trim() else null
                    }.toMap()
                    output.write(handler(path, headers))
                    output.flush()
                }
            }
        }
        return server
    }
}
