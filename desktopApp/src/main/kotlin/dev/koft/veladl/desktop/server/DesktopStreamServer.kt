package dev.koft.veladl.desktop.server

import dev.koft.veladl.desktop.download.DesktopTaskManager
import dev.koft.veladl.domain.model.guessVideoMimeType
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Loopback-only (`127.0.0.1`) HTTP/1.1 Range server secured with a random session token,
 * allowing external players (Infuse / IINA / mpv / VLC) to stream active or completed tasks.
 */
class DesktopStreamServer(
    private val taskManager: DesktopTaskManager,
    private val initialProbeTimeoutMs: Long = INITIAL_PROBE_TIMEOUT_MS,
) {
    private val running = AtomicBoolean(false)
    private val activeStreams = AtomicInteger(0)
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    @Volatile
    private var sessionToken: String = ""

    @Volatile
    private var boundPort: Int = 0

    @Synchronized
    fun ensureStarted(): Int {
        if (running.get() && serverSocket?.isClosed == false && boundPort > 0) return boundPort
        val socket = try {
            ServerSocket(18081, 32, InetAddress.getByName("127.0.0.1"))
        } catch (_: Throwable) {
            ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        }
        val pool = Executors.newCachedThreadPool()
        sessionToken = generateToken()
        serverSocket = socket
        executor = pool
        boundPort = socket.localPort
        running.set(true)

        Thread {
            while (running.get() && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                pool.execute { handleClient(client) }
            }
        }.apply {
            name = "vela-desktop-stream-accept"
            isDaemon = true
            start()
        }
        return boundPort
    }

    fun buildStreamUrl(infoHash: String, fileIndex: Int, fileName: String): String {
        val port = ensureStarted()
        val encoded = fileName.encodeURLParameter(spaceToPlus = true).replace("+", "%20")
        return "http://127.0.0.1:$port/stream/$sessionToken/$infoHash/$fileIndex/$encoded"
    }

    internal fun currentTokenForTest(): String = sessionToken

    @Synchronized
    fun stop() {
        running.set(false)
        sessionToken = ""
        boundPort = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        if (activeStreams.getAndSet(0) > 0) {
            runCatching { runBlocking { taskManager.markStreamingFile(null, null) } }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            runCatching {
                client.soTimeout = 30_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.US_ASCII))
                val output = client.getOutputStream()
                val reqLine = reader.readLine() ?: return
                val parts = reqLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawPath = parts[1].substringBefore('?')

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }

                if (method != "GET" && method != "HEAD") {
                    writeSimple(output, 405, "Method Not Allowed")
                    return
                }
                val segments = rawPath.trimStart('/').split("/")
                if (segments.size < 4 || segments[0] != "stream" || sessionToken.isBlank() || segments[1] != sessionToken) {
                    writeSimple(output, 403, "Forbidden")
                    return
                }
                val infoHash = segments[2].lowercase()
                val fileIndex = segments[3].toIntOrNull() ?: run {
                    writeSimple(output, 400, "Bad Request")
                    return
                }
                val fileName = segments.getOrNull(4)?.let {
                    runCatching { it.decodeURLQueryComponent(plusIsSpace = true) }.getOrNull()
                } ?: "video.mp4"

                val totalLength = runBlocking { taskManager.getFileSize(infoHash, fileIndex) }
                if (totalLength <= 0L) {
                    writeSimple(output, 404, "Media Not Ready")
                    return
                }
                val (start, end, isPartial) = parseRangeHeader(headers["range"], totalLength)
                if (start < 0L || end < start || end >= totalLength) {
                    val h = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalLength\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    output.write(h.toByteArray(Charsets.US_ASCII))
                    output.flush()
                    return
                }

                val contentLength = end - start + 1L
                val mime = guessVideoMimeType(fileName)
                val isCancelled = { !running.get() || client.isClosed }

                if (method == "HEAD") {
                    writeStreamHeaders(output, isPartial, start, end, totalLength, contentLength, mime)
                    return
                }

                activeStreams.incrementAndGet()
                runBlocking { taskManager.markStreamingFile(infoHash, fileIndex) }
                try {
                    // Wait for the initial chunk BEFORE sending Content-Length so buffering timeouts
                    // return HTTP 503 Retry-After cleanly instead of truncating a 200/206 body.
                    val firstChunkLen = min(CHUNK_BYTES.toLong(), contentLength).toInt()
                    val firstBytes = runBlocking {
                        taskManager.readRange(infoHash, fileIndex, start, firstChunkLen, isCancelled, timeoutMs = initialProbeTimeoutMs)
                    }
                    if (firstBytes == null || firstBytes.isEmpty()) {
                        writeSimple(output, 503, "Service Unavailable", extraHeaders = "Retry-After: 2\r\n")
                        return
                    }

                    writeStreamHeaders(output, isPartial, start, end, totalLength, contentLength, mime)
                    output.write(firstBytes)
                    var offset = start + firstBytes.size.toLong()
                    while (offset <= end && !isCancelled()) {
                        val chunkLen = min(CHUNK_BYTES.toLong(), end - offset + 1L).toInt()
                        val bytes = runBlocking {
                            taskManager.readRange(infoHash, fileIndex, offset, chunkLen, isCancelled, timeoutMs = CHUNK_TIMEOUT_MS)
                        }
                        if (bytes == null || bytes.isEmpty()) break
                        output.write(bytes)
                        offset += bytes.size.toLong()
                    }
                    output.flush()
                } finally {
                    if (activeStreams.decrementAndGet() <= 0) {
                        runCatching { runBlocking { taskManager.markStreamingFile(null, null) } }
                    }
                }
            }
        }
    }

    private fun writeStreamHeaders(
        output: OutputStream,
        isPartial: Boolean,
        start: Long,
        end: Long,
        totalLength: Long,
        contentLength: Long,
        mime: String,
    ) {
        val headerText = buildString {
            if (isPartial) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$totalLength\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $mime\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headerText.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun writeSimple(
        output: OutputStream,
        code: Int,
        reason: String,
        extraHeaders: String = "",
    ) {
        val body = "$code $reason\n".toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            if (extraHeaders.isNotEmpty()) append(extraHeaders)
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val CHUNK_BYTES = 256 * 1024
        private const val INITIAL_PROBE_TIMEOUT_MS = 20_000L
        private const val CHUNK_TIMEOUT_MS = 20_000L

        internal fun parseRangeHeader(rangeHeader: String?, totalLength: Long): Triple<Long, Long, Boolean> {
            if (totalLength <= 0L) return Triple(-1L, -1L, true)
            if (rangeHeader.isNullOrBlank()) return Triple(0L, totalLength - 1L, false)
            val trimmed = rangeHeader.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) return Triple(0L, totalLength - 1L, false)
            val spec = trimmed.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return Triple(-1L, -1L, true)
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()
            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
                if (suffix <= 0L) return Triple(-1L, -1L, true)
                Triple((totalLength - suffix).coerceAtLeast(0L), totalLength - 1L, true)
            } else {
                val start = startStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
                if (start < 0L) return Triple(-1L, -1L, true)
                val end = if (endStr.isEmpty()) totalLength - 1L else {
                    val parsed = endStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
                    if (parsed < start) return Triple(-1L, -1L, true)
                    parsed.coerceAtMost(totalLength - 1L)
                }
                Triple(start, end, true)
            }
        }
    }
}
