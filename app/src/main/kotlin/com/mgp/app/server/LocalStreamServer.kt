package com.mgp.app.server

import android.util.Log
import com.mgp.app.domain.model.guessVideoMimeType
import com.mgp.app.download.DownloadTaskManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

data class StreamServerStatus(
    val running: Boolean = false,
    val port: Int = 0,
    val token: String = "",
    val activeInfoHash: String? = null,
    val activeFileIndex: Int? = null,
    val activeFileName: String? = null,
    val activeStreamUrl: String? = null,
    val statusTitle: String = "流服务运行中",
    val statusSubtitle: String = "",
    val isError: Boolean = false,
)

/**
 * Localhost-only HTTP/1.1 Range server (`127.0.0.1`) secured with a per-session random token.
 * Supports seeking into un-downloaded positions by blocking on [DownloadTaskManager.ensureRangeAvailable].
 */
class LocalStreamServer(
    private val downloadTaskManager: DownloadTaskManager,
) {
    private val _status = MutableStateFlow(StreamServerStatus())
    val status: StateFlow<StreamServerStatus> = _status.asStateFlow()

    private val runningFlag = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null
    private var sessionToken: String = ""

    @Synchronized
    fun ensureStarted(): StreamServerStatus {
        val current = _status.value
        if (runningFlag.get() && serverSocket?.isClosed == false && current.port > 0) {
            return current
        }

        val token = generateToken()
        val socket = runCatching {
            ServerSocket(18080, 32, InetAddress.getByName("127.0.0.1"))
        }.getOrElse {
            ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        }

        sessionToken = token
        serverSocket = socket
        runningFlag.set(true)
        executor = Executors.newCachedThreadPool()

        val next = StreamServerStatus(
            running = true,
            port = socket.localPort,
            token = token,
            statusTitle = "本地流服务就绪",
            statusSubtitle = "127.0.0.1:${socket.localPort}",
        )
        _status.value = next

        acceptThread = Thread {
            while (runningFlag.get() && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor?.execute { handleClient(client) }
            }
        }.apply {
            name = "mgp-http-stream-accept"
            isDaemon = true
            start()
        }

        return next
    }

    fun buildStreamUrl(infoHash: String, fileIndex: Int, fileName: String): String {
        val started = ensureStarted()
        val encodedName = URLEncoder.encode(fileName, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "http://127.0.0.1:${started.port}/stream/${started.token}/$infoHash/$fileIndex/$encodedName"
    }

    fun setHandoffBanner(
        infoHash: String?,
        fileIndex: Int?,
        fileName: String?,
        streamUrl: String?,
        title: String,
        subtitle: String,
        isError: Boolean = false,
    ) {
        val current = _status.value
        downloadTaskManager.markStreamingFile(infoHash, fileIndex)
        _status.value = current.copy(
            activeInfoHash = infoHash,
            activeFileIndex = fileIndex,
            activeFileName = fileName,
            activeStreamUrl = streamUrl,
            statusTitle = title,
            statusSubtitle = subtitle,
            isError = isError,
        )
    }

    fun clearBannerOnly() {
        val current = _status.value
        downloadTaskManager.markStreamingFile(null, null)
        _status.value = current.copy(
            activeInfoHash = null,
            activeFileIndex = null,
            activeFileName = null,
            activeStreamUrl = null,
            statusTitle = "",
            statusSubtitle = "",
            isError = false,
        )
    }

    @Synchronized
    fun stop() {
        runningFlag.set(false)
        downloadTaskManager.markStreamingFile(null, null)
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        acceptThread = null
        _status.value = StreamServerStatus()
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 35_000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())

            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore('?')

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            if (method != "GET" && method != "HEAD") {
                writeSimpleResponse(output, 405, "Method Not Allowed")
                return
            }

            // Expected: /stream/<token>/<infoHash>/<fileIndex>/<filename>
            val segments = rawPath.trimStart('/').split("/")
            if (segments.size < 4 || segments[0] != "stream") {
                writeSimpleResponse(output, 404, "Not Found")
                return
            }
            val token = segments[1]
            if (token != sessionToken || token.isBlank()) {
                writeSimpleResponse(output, 403, "Forbidden")
                return
            }

            val infoHash = segments[2].lowercase()
            val fileIndex = segments[3].toIntOrNull()
            if (fileIndex == null) {
                writeSimpleResponse(output, 400, "Bad Request")
                return
            }

            val fileName = if (segments.size >= 5) {
                runCatching { URLDecoder.decode(segments[4], StandardCharsets.UTF_8.name()) }
                    .getOrDefault("video.mp4")
            } else {
                "video.mp4"
            }

            val file = runBlocking { downloadTaskManager.resolveMediaFile(infoHash, fileIndex) }
            val totalLength = runBlocking { downloadTaskManager.getFileSize(infoHash, fileIndex) }
            if (file == null || totalLength <= 0L) {
                writeSimpleResponse(output, 404, "Media Not Ready")
                return
            }

            val rangeHeader = headers["range"]
            val (start, end, isPartial) = parseRangeHeader(rangeHeader, totalLength)
            if (start < 0L || end < start || end >= totalLength) {
                val headerText = buildString {
                    append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                    append("Content-Range: bytes */$totalLength\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerText.toByteArray(StandardCharsets.US_ASCII))
                output.flush()
                return
            }

            val contentLength = end - start + 1L
            val mimeType = guessVideoMimeType(fileName)
            Log.d("mgpStream", "$method $rawPath range=${rangeHeader ?: "none"} -> $start-$end/$totalLength")

            if (method == "GET") {
                val firstChunk = min(STREAM_CHUNK_BYTES.toLong(), contentLength).toInt()
                val initialReady = runBlocking {
                    downloadTaskManager.ensureRangeAvailable(
                        taskId = infoHash,
                        fileIndex = fileIndex,
                        startByte = start,
                        length = firstChunk,
                        isCancelled = { !runningFlag.get() },
                    )
                }
                if (!initialReady) {
                    Log.w("mgpStream", "Timeout waiting for range $start+$firstChunk of $infoHash[$fileIndex]")
                    writeSimpleResponse(output, 503, "Buffering Timeout")
                    return
                }
            }

            val responseHeader = buildString {
                if (isPartial) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/$totalLength\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Content-Type: $mimeType\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $contentLength\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(responseHeader.toByteArray(StandardCharsets.US_ASCII))
            output.flush()

            if (method == "HEAD") return

            streamFileRange(
                infoHash = infoHash,
                fileIndex = fileIndex,
                file = file,
                start = start,
                end = end,
                output = output,
            )
        }
    }

    private fun streamFileRange(
        infoHash: String,
        fileIndex: Int,
        file: File,
        start: Long,
        end: Long,
        output: BufferedOutputStream,
    ) {
        val buffer = ByteArray(STREAM_CHUNK_BYTES)
        var offset = start
        var raf: RandomAccessFile? = null

        try {
            while (offset <= end && runningFlag.get()) {
                val chunkLen = min(STREAM_CHUNK_BYTES.toLong(), end - offset + 1L).toInt()
                val available = runBlocking {
                    downloadTaskManager.ensureRangeAvailable(
                        taskId = infoHash,
                        fileIndex = fileIndex,
                        startByte = offset,
                        length = chunkLen,
                        isCancelled = { !runningFlag.get() },
                    )
                }
                if (!available) break

                val opened = raf ?: RandomAccessFile(file, "r").also { raf = it }
                opened.seek(offset)
                val read = opened.read(buffer, 0, chunkLen)
                if (read <= 0) break

                output.write(buffer, 0, read)
                offset += read.toLong()
            }
            output.flush()
        } catch (_: EOFException) {
            // Client closed connection cleanly
        } catch (_: Throwable) {
            // Player disconnected or seeked to a new Range
        } finally {
            runCatching { raf?.close() }
        }
    }

    private fun parseRangeHeader(rangeHeader: String?, totalLength: Long): Triple<Long, Long, Boolean> {
        if (rangeHeader.isNullOrBlank() || !rangeHeader.startsWith("bytes=", ignoreCase = true)) {
            return Triple(0L, totalLength - 1L, false)
        }
        val spec = rangeHeader.substringAfter("bytes=").substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return Triple(0L, totalLength - 1L, false)

        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()

        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
            val start = (totalLength - suffix).coerceAtLeast(0L)
            Triple(start, totalLength - 1L, true)
        } else {
            val start = startStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
            val end = endStr.toLongOrNull()?.coerceAtMost(totalLength - 1L) ?: (totalLength - 1L)
            Triple(start, end, true)
        }
    }

    private fun writeSimpleResponse(output: BufferedOutputStream, code: Int, reason: String) {
        val body = "$code $reason\n".toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) {
                    sb.setLength(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
            prev = b
        }
    }

    private fun generateToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val STREAM_CHUNK_BYTES = 64 * 1024
    }
}
