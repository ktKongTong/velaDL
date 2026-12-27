package dev.koft.veladl.server

import android.util.Log
import dev.koft.veladl.domain.model.guessVideoMimeType
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.WebSeedHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlinx.io.IOException
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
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
 * Supports HTTP/1.1 keep-alive, concurrent player Range probes, and non-truncating buffering
 * waits via [DownloadTaskManager.readRange].
 */
@OptIn(ExperimentalAtomicApi::class)
class LocalStreamServer(
    private val downloadTaskManager: DownloadTaskManager,
    private val okHttpClient: OkHttpClient = OkHttpClient(),
    private val settingsRepository: SettingsRepository? = null,
) {
    private val _status = MutableStateFlow(StreamServerStatus())
    val status: StateFlow<StreamServerStatus> = _status.asStateFlow()

    private val runningFlag = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null
    private val activeStreamSeq = ConcurrentHashMap<String, AtomicLong>()

    // Keep direct remote mirror playback independent of the search/metadata proxy.
    private val mirrorHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(4.seconds.toJavaDuration())
            .readTimeout(8.seconds.toJavaDuration())
            .build()
    }

    @Volatile
    private var sessionToken: String = ""

    @Synchronized
    fun ensureStarted(): StreamServerStatus {
        val current = _status.value
        if (runningFlag.load() && serverSocket?.isClosed == false && current.port > 0) {
            return current
        }

        val token = generateToken()
        val socket = try {
            ServerSocket(18080, 32, InetAddress.getByName("127.0.0.1"))
        } catch (_: Throwable) {
            ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        }

        val pool = Executors.newCachedThreadPool()
        sessionToken = token
        serverSocket = socket
        executor = pool
        runningFlag.store(true)

        val next = StreamServerStatus(
            running = true,
            port = socket.localPort,
            token = token,
            statusTitle = "本地流服务就绪",
            statusSubtitle = "127.0.0.1:${socket.localPort}",
        )
        _status.value = next

        acceptThread = Thread {
            while (runningFlag.load() && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Throwable) {
                    break
                }
                try {
                    pool.execute { handleClient(client) }
                } catch (_: RejectedExecutionException) {
                    closeQuietly(client)
                }
            }
        }.apply {
            name = "vela-http-stream-accept"
            isDaemon = true
            start()
        }

        return next
    }

    fun buildStreamUrl(infoHash: String, fileIndex: Int, fileName: String): String {
        val started = ensureStarted()
        val encodedName = fileName.encodeURLParameter(spaceToPlus = true)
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
        runningFlag.store(false)
        sessionToken = ""
        activeStreamSeq.clear()
        downloadTaskManager.markStreamingFile(null, null)
        closeQuietly(serverSocket)
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        acceptThread?.interrupt()
        acceptThread = null
        _status.value = StreamServerStatus()
    }

    private fun handleClient(socket: Socket) {
        val connectionAborted = AtomicBoolean(false)
        try {
            socket.use { client ->
                client.soTimeout = SOCKET_SO_TIMEOUT_MS
                val input = client.getInputStream().asSource().buffered()
                val output = client.getOutputStream().asSink().buffered()

                while (runningFlag.load() && !client.isClosed && !connectionAborted.load()) {
                    val requestLine = readHttpLine(input) ?: break
                    if (requestLine.isBlank()) continue
                    val parts = requestLine.split(" ")
                    if (parts.size < 2) break
                    val method = parts[0].uppercase()
                    val rawPath = parts[1].substringBefore('?')
                    val httpVersion = parts.getOrNull(2)?.uppercase() ?: "HTTP/1.1"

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

                    val connectionHeader = headers["connection"]
                    val keepAlive = (httpVersion != "HTTP/1.0" && !connectionHeader.equals("close", ignoreCase = true)) ||
                        connectionHeader.equals("keep-alive", ignoreCase = true)

                    if (method != "GET" && method != "HEAD") {
                        writeSimpleResponse(output, 405, "Method Not Allowed")
                        break
                    }

                    // Expected: /stream/<token>/<infoHash>/<fileIndex>/<filename>
                    val segments = rawPath.trimStart('/').split("/")
                    if (segments.size < 4 || segments[0] != "stream") {
                        writeSimpleResponse(output, 404, "Not Found")
                        break
                    }
                    val token = segments[1]
                    val currentToken = sessionToken
                    if (currentToken.isBlank() || token != currentToken) {
                        writeSimpleResponse(output, 403, "Forbidden")
                        break
                    }

                    val infoHash = segments[2].lowercase()
                    val fileIndex = segments[3].toIntOrNull()
                    if (fileIndex == null) {
                        writeSimpleResponse(output, 400, "Bad Request")
                        break
                    }

                    val fileName = if (segments.size >= 5) {
                        runCatching { segments[4].decodeURLQueryComponent(plusIsSpace = true) }
                            .getOrDefault("video.mp4")
                    } else {
                        "video.mp4"
                    }

                    val totalLength = runBlocking { downloadTaskManager.getFileSize(infoHash, fileIndex) }
                    if (totalLength <= 0L) {
                        writeSimpleResponse(output, 404, "Media Not Ready")
                        break
                    }

                    val rangeHeader = headers["range"]
                    val (start, end, isPartial) = parseRangeHeader(rangeHeader, totalLength)
                    if (start < 0L || end < start || end >= totalLength) {
                        val headerText = buildString {
                            append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                            append("Content-Range: bytes */$totalLength\r\n")
                            append("Content-Length: 0\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        output.write(headerText.toByteArray(Charsets.US_ASCII))
                        output.flush()
                        break
                    }

                    val contentLength = end - start + 1L
                    val mimeType = guessVideoMimeType(fileName)
                    logDebug("$method $rawPath range=${rangeHeader ?: "none"} -> $start-$end/$totalLength")

                    // Treat small bounded ranges (e.g. moov/cues metadata probes) separately so they
                    // never supersede the main playback cursor, while any new large/open-ended seek
                    // immediately supersedes abandoned earlier playback connections.
                    val isBoundedProbe = isPartial &&
                        contentLength <= SMALL_PROBE_MAX_BYTES &&
                        totalLength > SMALL_PROBE_MAX_BYTES * 2
                    val streamKey = "$infoHash:$fileIndex"
                    val seqHolder: AtomicLong?
                    val mySeq: Long?
                    if (method == "GET" && !isBoundedProbe) {
                        val holder = activeStreamSeq.computeIfAbsent(streamKey) { AtomicLong(0L) }
                        seqHolder = holder
                        mySeq = holder.incrementAndFetch()
                    } else {
                        seqHolder = null
                        mySeq = null
                    }

                    val isCancelled = {
                        !runningFlag.load() ||
                            client.isClosed ||
                            connectionAborted.load() ||
                            (seqHolder != null && mySeq != null && seqHolder.load() != mySeq)
                    }

                    var remoteMirrorPair: Pair<Call, Response>? = null
                    var initialBytes: ByteArray? = null
                    if (method == "GET") {
                        val firstChunk = min(STREAM_CHUNK_BYTES.toLong(), contentLength).toInt()
                        val localReady = runBlocking {
                            downloadTaskManager.isRangeLocallyReady(infoHash, fileIndex, start, firstChunk)
                        }
                        if (!localReady) {
                            remoteMirrorPair = tryOpenRemoteMirror(
                                infoHash = infoHash,
                                fileIndex = fileIndex,
                                start = start,
                                end = end,
                                totalLength = totalLength,
                            )
                        }
                        if (remoteMirrorPair == null) {
                            initialBytes = runBlocking {
                                downloadTaskManager.readRange(
                                    taskId = infoHash,
                                    fileIndex = fileIndex,
                                    startByte = start,
                                    length = firstChunk,
                                    isCancelled = isCancelled,
                                    timeoutMs = INITIAL_PROBE_TIMEOUT_MS,
                                )
                            }
                            if (initialBytes == null || initialBytes.isEmpty()) {
                                logWarn("Stream timeout waiting for range $start+$firstChunk of $infoHash[$fileIndex]")
                                writeSimpleResponse(
                                    output = output,
                                    code = 503,
                                    reason = "Buffering Timeout",
                                    extraHeaders = "Retry-After: 2\r\n",
                                )
                                break
                            }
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
                        append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n")
                    }
                    output.write(responseHeader.toByteArray(Charsets.US_ASCII))
                    output.flush()

                    if (method == "HEAD") {
                        remoteMirrorPair?.second?.close()
                        if (!keepAlive) break
                        continue
                    }

                    val completedFully = if (remoteMirrorPair != null) {
                        streamRemoteResponse(
                            call = remoteMirrorPair.first,
                            response = remoteMirrorPair.second,
                            expectedLength = contentLength,
                            output = output,
                            isCancelled = isCancelled,
                            onAbort = { connectionAborted.store(true) },
                        )
                    } else {
                        val firstBytes = initialBytes ?: ByteArray(0)
                        if (firstBytes.isNotEmpty()) {
                            output.write(firstBytes)
                            output.flush()
                        }
                        streamRange(
                            infoHash = infoHash,
                            fileIndex = fileIndex,
                            startOffset = start + firstBytes.size.toLong(),
                            end = end,
                            output = output,
                            isCancelled = isCancelled,
                            onAbort = { connectionAborted.store(true) },
                        )
                    }
                    if (!completedFully || !keepAlive) {
                        break
                    }
                }
            }
        } catch (_: IOException) {
            // Client closed connection or timed out
        } catch (_: Throwable) {
            // Ensure worker thread exits cleanly
        } finally {
            connectionAborted.store(true)
        }
    }

    private fun tryOpenRemoteMirror(
        infoHash: String,
        fileIndex: Int,
        start: Long,
        end: Long,
        totalLength: Long,
    ): Pair<Call, Response>? {
        val task = runBlocking { downloadTaskManager.getTaskSnapshotForStreaming(infoHash) } ?: return null
        val currentSettings = settingsRepository?.let { repo ->
            runBlocking { runCatching { repo.settings.first() }.getOrNull() }
        }
        val filePath = task.files.firstOrNull { it.index == fileIndex }?.path ?: task.primaryMediaFile
        val mirrorUrls = WebSeedHelper.resolveDirectMirrorUrls(
            magnetUri = task.magnetUri,
            taskCloudMirrorUrl = task.cloudMirrorUrl,
            globalCloudBaseUrl = currentSettings?.cloudSeedBaseUrl.orEmpty(),
            webSeedEnabled = currentSettings?.webSeedEnabled ?: true,
            filePath = filePath,
        )
        if (mirrorUrls.isEmpty()) return null

        for (url in mirrorUrls) {
            val req = Request.Builder()
                .url(url)
                .header("Range", "bytes=$start-$end")
                .header("User-Agent", "velaDL/1.0 (Android)")
                .build()
            val call = mirrorHttpClient.newCall(req)
            try {
                val resp = call.execute()
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.startsWith("text/html")) {
                    resp.close()
                    continue
                }
                val valid = when (resp.code) {
                    206 -> {
                        val remoteTotal = parseContentRangeTotal(resp.header("Content-Range"))
                        totalLength <= 0L || remoteTotal == null || remoteTotal == totalLength
                    }
                    200 -> {
                        start == 0L && (totalLength <= 0L || resp.body.contentLength() <= 0L || resp.body.contentLength() == totalLength)
                    }
                    else -> false
                }
                if (valid) {
                    logDebug("Remote mirror hit ($url) for $infoHash[$fileIndex] range=$start-$end")
                    return call to resp
                }
                resp.close()
            } catch (_: Throwable) {
                call.cancel()
            }
        }
        return null
    }

    private fun streamRemoteResponse(
        call: Call,
        response: Response,
        expectedLength: Long,
        output: Sink,
        isCancelled: () -> Boolean,
        onAbort: () -> Unit,
    ): Boolean {
        val buf = ByteArray(REMOTE_MIRROR_BUFFER_BYTES)
        var sent = 0L
        return try {
            response.use { resp ->
                val stream = resp.body.byteStream()
                while (sent < expectedLength && !isCancelled()) {
                    val toRead = min(buf.size.toLong(), expectedLength - sent).toInt()
                    val read = stream.read(buf, 0, toRead)
                    if (read == -1) break
                    if (read == 0) continue
                    output.write(buf, 0, read)
                    sent += read.toLong()
                }
                output.flush()
            }
            sent >= expectedLength
        } catch (_: Throwable) {
            onAbort()
            false
        } finally {
            if (isCancelled()) {
                call.cancel()
            }
        }
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.indexOf('/')
        if (slash < 0) return null
        val totalPart = header.substring(slash + 1).trim()
        if (totalPart == "*") return null
        return totalPart.toLongOrNull()
    }

    private fun streamRange(
        infoHash: String,
        fileIndex: Int,
        startOffset: Long,
        end: Long,
        output: Sink,
        isCancelled: () -> Boolean,
        onAbort: () -> Unit,
    ): Boolean {
        var offset = startOffset
        var stallStartMs = 0L
        return try {
            while (offset <= end && !isCancelled()) {
                val chunkLen = min(STREAM_CHUNK_BYTES.toLong(), end - offset + 1L).toInt()
                val bytes = runBlocking {
                    downloadTaskManager.readRange(
                        taskId = infoHash,
                        fileIndex = fileIndex,
                        startByte = offset,
                        length = chunkLen,
                        isCancelled = isCancelled,
                        timeoutMs = CHUNK_WAIT_SLICE_MS,
                    )
                }
                if (bytes == null || bytes.isEmpty()) {
                    if (isCancelled()) break
                    val activelyDownloading = runBlocking {
                        downloadTaskManager.isTaskActivelyDownloading(infoHash)
                    }
                    if (!activelyDownloading) break
                    val now = System.currentTimeMillis()
                    if (stallStartMs == 0L) stallStartMs = now
                    if ((now - stallStartMs) >= MAX_STREAM_STALL_MS) {
                        logWarn("Max mid-stream stall exceeded for $infoHash[$fileIndex] at $offset")
                        break
                    }
                    continue
                }
                stallStartMs = 0L
                output.write(bytes)
                offset += bytes.size.toLong()
            }
            output.flush()
            offset > end
        } catch (_: Throwable) {
            onAbort()
            false
        }
    }

    private fun writeSimpleResponse(
        output: Sink,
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

    private fun readHttpLine(input: Source): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            if (input.exhausted()) return if (sb.isEmpty()) null else sb.toString()
            val b = input.readByte().toInt() and 0xFF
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

    private fun closeQuietly(closeable: AutoCloseable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (_: Throwable) {
            // Ignore close error
        }
    }

    private fun logDebug(message: String) {
        try {
            Log.d("VelaStream", message)
        } catch (_: Throwable) {
            // Not running on Android runtime
        }
    }

    private fun logWarn(message: String) {
        try {
            Log.w("VelaStream", message)
        } catch (_: Throwable) {
            // Not running on Android runtime
        }
    }

    companion object {
        private const val STREAM_CHUNK_BYTES = 256 * 1024
        private const val REMOTE_MIRROR_BUFFER_BYTES = 64 * 1024
        private const val SMALL_PROBE_MAX_BYTES = 2L * 1024L * 1024L
        private const val SOCKET_SO_TIMEOUT_MS = 35_000
        private const val INITIAL_PROBE_TIMEOUT_MS = 20_000L
        private const val CHUNK_WAIT_SLICE_MS = 2_500L
        private const val MAX_STREAM_STALL_MS = 90_000L

        /**
         * Parses an HTTP `Range` header into `(startInclusive, endInclusive, isPartial)`.
         * Returns `start = -1L` when the range is unsatisfiable or syntactically malformed (`416`).
         */
        internal fun parseRangeHeader(rangeHeader: String?, totalLength: Long): Triple<Long, Long, Boolean> {
            if (totalLength <= 0L) {
                return Triple(-1L, -1L, true)
            }
            if (rangeHeader.isNullOrBlank()) {
                return Triple(0L, totalLength - 1L, false)
            }
            val trimmed = rangeHeader.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) {
                return Triple(0L, totalLength - 1L, false)
            }
            val spec = trimmed.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return Triple(-1L, -1L, true)

            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()

            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
                if (suffix <= 0L) return Triple(-1L, -1L, true)
                val start = (totalLength - suffix).coerceAtLeast(0L)
                Triple(start, totalLength - 1L, true)
            } else {
                val start = startStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
                if (start < 0L) return Triple(-1L, -1L, true)
                val end = if (endStr.isEmpty()) {
                    totalLength - 1L
                } else {
                    val parsedEnd = endStr.toLongOrNull() ?: return Triple(-1L, -1L, true)
                    if (parsedEnd < start) return Triple(-1L, -1L, true)
                    parsedEnd.coerceAtMost(totalLength - 1L)
                }
                Triple(start, end, true)
            }
        }
    }
}
