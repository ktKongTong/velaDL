package dev.koft.veladl.server

import android.util.Log
import dev.koft.veladl.cast.LanNetworkUtils
import dev.koft.veladl.domain.model.guessVideoMimeType
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.WebSeedHelper
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

data class LanStreamServerStatus(
    val running: Boolean = false,
    val host: String = "",
    val port: Int = 0,
    val token: String = "",
    val activeStreamUrl: String? = null,
)

/**
 * On-demand LAN HTTP/1.1 Range server used strictly during casting or LAN link sharing.
 *
 * Security invariants:
 * - Never binds `0.0.0.0`; binds only to the active private LAN IPv4 address.
 * - Accepts clients only from private RFC1918 / link-local addresses (plus loopback when
 *   explicitly enabled in JVM unit tests).
 * - Requires a fresh 128-bit random token per session, invalidated immediately on [stop].
 * - Serves task streams, local files, and subtitles strictly from session-registered opaque whitelist IDs.
 *
 * Supports:
 * - `/cast/<token>/stream/<streamId>/<fileName>` (downloading tasks via
 *   `RangeReadable`, completed local files via `RandomAccessFile`, or transparent HTTP Range
 *   reverse-proxy when an external engine exposes a loopback `StreamUrlProvider`).
 * - `/cast/<token>/file/<fileId>/<fileName>` (completed local video files).
 * - `/cast/<token>/sub/<subId>/<fileName>` (external/companion subtitle files).
 */
@OptIn(ExperimentalAtomicApi::class)
class LanStreamServer(
    private val downloadTaskManager: DownloadTaskManager,
    private val okHttpClient: OkHttpClient = OkHttpClient(),
    private val settingsRepository: SettingsRepository? = null,
    private val bindAddressProvider: () -> InetAddress? = { LanNetworkUtils.findBestLanIpv4Address() },
    private val allowLoopbackForTest: Boolean = false,
) {
    private val _status = MutableStateFlow(LanStreamServerStatus())
    val status: StateFlow<LanStreamServerStatus> = _status.asStateFlow()

    private val runningFlag = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    private val registeredStreams = ConcurrentHashMap<String, RegisteredStream>()
    private val registeredFiles = ConcurrentHashMap<String, File>()
    private val registeredSubtitles = ConcurrentHashMap<String, RegisteredSubtitle>()
    private val activeStreamSeq = ConcurrentHashMap<String, AtomicLong>()

    private data class RegisteredStream(
        val infoHash: String,
        val fileIndex: Int,
        val fileName: String,
    )

    private data class RegisteredSubtitle(
        val file: File,
        val mimeType: String,
    )

    // Keep LAN reverse proxy & mirror traffic off any configured search/metadata proxy.
    private val directHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5.seconds.toJavaDuration())
            .readTimeout(15.seconds.toJavaDuration())
            .build()
    }

    @Volatile
    private var sessionToken: String = ""

    @Synchronized
    fun ensureStarted(): Result<LanStreamServerStatus> {
        val current = _status.value
        val bindAddress = bindAddressProvider()
            ?: return Result.failure(IllegalStateException("未检测到可用的局域网 IPv4 地址，请先连接 Wi-Fi"))

        if (!LanNetworkUtils.isAllowedClientAddress(bindAddress, allowLoopbackForTest)) {
            return Result.failure(IllegalStateException("当前网络不是局域网地址，无法开启投屏服务"))
        }

        val hostStr = bindAddress.hostAddress.orEmpty()
        if (runningFlag.load() &&
            serverSocket?.isClosed == false &&
            current.port > 0 &&
            current.host == hostStr
        ) {
            return Result.success(current)
        }

        if (runningFlag.load()) {
            stop()
        }

        val token = generateToken()
        val socket = try {
            ServerSocket(0, 32, bindAddress)
        } catch (err: Throwable) {
            return Result.failure(IllegalStateException("无法启动局域网流服务：${err.message ?: "端口绑定失败"}"))
        }

        val pool = Executors.newCachedThreadPool()
        sessionToken = token
        serverSocket = socket
        executor = pool
        runningFlag.store(true)

        val next = LanStreamServerStatus(
            running = true,
            host = hostStr,
            port = socket.localPort,
            token = token,
        )
        _status.value = next

        acceptThread = Thread {
            while (runningFlag.load() && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Throwable) {
                    break
                }
                if (!LanNetworkUtils.isAllowedClientAddress(client.inetAddress, allowLoopbackForTest)) {
                    logWarn("Rejected non-LAN client: ${client.inetAddress?.hostAddress}")
                    closeQuietly(client)
                    continue
                }
                try {
                    pool.execute { handleClient(client) }
                } catch (_: RejectedExecutionException) {
                    closeQuietly(client)
                }
            }
        }.apply {
            name = "vela-lan-stream-accept"
            isDaemon = true
            start()
        }

        return Result.success(next)
    }

    fun registerTaskStreamUrl(infoHash: String, fileIndex: Int, fileName: String): Result<String> {
        val started = ensureStarted().getOrElse { return Result.failure(it) }
        val id = generateToken().take(16)
        registeredStreams[id] = RegisteredStream(
            infoHash = infoHash.lowercase(),
            fileIndex = fileIndex,
            fileName = fileName,
        )
        val encoded = encodePathSegment(fileName)
        val url = "http://${started.host}:${started.port}/cast/${started.token}/stream/$id/$encoded"
        _status.value = _status.value.copy(activeStreamUrl = url)
        return Result.success(url)
    }

    fun registerLocalFileUrl(file: File, fileName: String = file.name): Result<String> {
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalStateException("本地文件不存在，无法投屏"))
        }
        val started = ensureStarted().getOrElse { return Result.failure(it) }
        val id = generateToken().take(16)
        registeredFiles[id] = file
        val encoded = encodePathSegment(fileName)
        val url = "http://${started.host}:${started.port}/cast/${started.token}/file/$id/$encoded"
        _status.value = _status.value.copy(activeStreamUrl = url)
        return Result.success(url)
    }

    fun registerSubtitleUrl(
        file: File,
        mimeType: String,
        fileName: String = file.name,
    ): Result<String> {
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalStateException("字幕文件不存在"))
        }
        val started = ensureStarted().getOrElse { return Result.failure(it) }
        val id = generateToken().take(16)
        registeredSubtitles[id] = RegisteredSubtitle(file = file, mimeType = mimeType)
        val encoded = encodePathSegment(fileName)
        return Result.success("http://${started.host}:${started.port}/cast/${started.token}/sub/$id/$encoded")
    }

    fun clearRegisteredRoutes() {
        registeredStreams.clear()
        registeredFiles.clear()
        registeredSubtitles.clear()
        activeStreamSeq.clear()
    }

    @Synchronized
    fun stop() {
        runningFlag.store(false)
        sessionToken = ""
        registeredStreams.clear()
        registeredFiles.clear()
        registeredSubtitles.clear()
        activeStreamSeq.clear()
        closeQuietly(serverSocket)
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        acceptThread?.interrupt()
        acceptThread = null
        _status.value = LanStreamServerStatus()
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

                    // Expected: /cast/<token>/<kind>/<...>
                    val segments = rawPath.trimStart('/').split('/')
                    if (segments.size < 4 || segments[0] != "cast") {
                        writeSimpleResponse(output, 404, "Not Found")
                        break
                    }

                    val token = segments[1]
                    val currentToken = sessionToken
                    if (currentToken.isBlank() || token != currentToken) {
                        writeSimpleResponse(output, 403, "Forbidden")
                        break
                    }

                    val rangeHeader = headers["range"]
                    val isCancelled = {
                        !runningFlag.load() || client.isClosed || connectionAborted.load()
                    }

                    val keepConnection = when (segments[2]) {
                        "stream" -> handleTaskStream(
                            streamId = segments[3],
                            fallbackName = segments.getOrNull(4)?.let(::decodePathSegment),
                            method = method,
                            rangeHeader = rangeHeader,
                            keepAlive = keepAlive,
                            output = output,
                            client = client,
                            connectionAborted = connectionAborted,
                            onAbort = { connectionAborted.store(true) },
                        )
                        "file" -> handleRegisteredFile(
                            fileId = segments[3],
                            fallbackName = segments.getOrNull(4)?.let(::decodePathSegment) ?: "video.mp4",
                            method = method,
                            rangeHeader = rangeHeader,
                            keepAlive = keepAlive,
                            output = output,
                            isCancelled = isCancelled,
                            onAbort = { connectionAborted.store(true) },
                        )
                        "sub" -> handleRegisteredSubtitle(
                            subId = segments[3],
                            method = method,
                            rangeHeader = rangeHeader,
                            keepAlive = keepAlive,
                            output = output,
                            isCancelled = isCancelled,
                            onAbort = { connectionAborted.store(true) },
                        )
                        else -> {
                            writeSimpleResponse(output, 404, "Not Found")
                            false
                        }
                    }

                    if (!keepConnection || !keepAlive) {
                        break
                    }
                }
            }
        } catch (_: IOException) {
            // Client closed or timed out
        } catch (_: Throwable) {
            // Ensure worker thread exits cleanly
        } finally {
            connectionAborted.store(true)
        }
    }

    private fun handleTaskStream(
        streamId: String,
        fallbackName: String?,
        method: String,
        rangeHeader: String?,
        keepAlive: Boolean,
        output: Sink,
        client: Socket,
        connectionAborted: AtomicBoolean,
        onAbort: () -> Unit,
    ): Boolean {
        val registered = registeredStreams[streamId]
        if (registered == null) {
            writeSimpleResponse(output, 404, "Not Found")
            return false
        }
        val infoHash = registered.infoHash
        val fileIndex = registered.fileIndex
        val fileName = fallbackName?.takeIf { it.isNotBlank() } ?: registered.fileName.ifBlank { "video.mp4" }
        val mimeType = guessVideoMimeType(fileName)
        val baseCancelled = {
            !runningFlag.load() || client.isClosed || connectionAborted.load()
        }

        // Check completed local file or engine-hosted StreamUrlProvider first.
        val task = runBlocking { downloadTaskManager.getTaskSnapshotForStreaming(infoHash) }
        val fileEntry = task?.files?.firstOrNull { it.index == fileIndex }
        if (task != null && fileEntry != null) {
            val completedFile = runBlocking { downloadTaskManager.resolveCompletedLocalFile(task, fileEntry) }
            if (completedFile != null && completedFile.isFile) {
                return serveLocalFile(
                    file = completedFile,
                    mimeType = mimeType,
                    dlnaContentFeatures = DLNA_VIDEO_FEATURES,
                    dlnaTransferMode = "Streaming",
                    method = method,
                    rangeHeader = rangeHeader,
                    keepAlive = keepAlive,
                    output = output,
                    isCancelled = baseCancelled,
                    onAbort = onAbort,
                )
            }
            val engineLocalUrl = downloadTaskManager.resolveDirectStreamUrl(task, fileIndex)
            if (!engineLocalUrl.isNullOrBlank()) {
                return proxyLoopbackStream(
                    upstreamUrl = engineLocalUrl,
                    fallbackMimeType = mimeType,
                    method = method,
                    rangeHeader = rangeHeader,
                    keepAlive = keepAlive,
                    output = output,
                    isCancelled = baseCancelled,
                    onAbort = onAbort,
                )
            }
        }

        val totalLength = runBlocking { downloadTaskManager.getFileSize(infoHash, fileIndex) }
        if (totalLength <= 0L) {
            writeSimpleResponse(output, 404, "Media Not Ready")
            return false
        }

        val (start, end, isPartial) = LocalStreamServer.parseRangeHeader(rangeHeader, totalLength)
        if (start < 0L || end < start || end >= totalLength) {
            writeRangeNotSatisfiable(output, totalLength)
            return false
        }

        val contentLength = end - start + 1L
        // Isolate small metadata probes (e.g. moov/cues) so they do not supersede active playback,
        // while large/open-ended seek reads preempt stale range loops waiting on torrent pieces.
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
            baseCancelled() || (seqHolder != null && mySeq != null && seqHolder.load() != mySeq)
        }

        var remoteMirrorPair: Pair<Call, Response>? = null
        var initialBytes: ByteArray? = null

        if (method == "GET") {
            val firstChunk = min(STREAM_CHUNK_BYTES.toLong(), contentLength).toInt()
            val localReady = runBlocking {
                downloadTaskManager.isRangeLocallyReady(infoHash, fileIndex, start, firstChunk)
            }
            if (!localReady) {
                remoteMirrorPair = tryOpenRemoteMirror(infoHash, fileIndex, start, end, totalLength)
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
                    writeSimpleResponse(
                        output = output,
                        code = 503,
                        reason = "Buffering Timeout",
                        extraHeaders = "Retry-After: 2\r\n",
                    )
                    return false
                }
            }
        }

        writeMediaHeaders(
            output = output,
            isPartial = isPartial,
            start = start,
            end = end,
            totalLength = totalLength,
            contentLength = contentLength,
            mimeType = mimeType,
            dlnaTransferMode = "Streaming",
            dlnaContentFeatures = DLNA_VIDEO_FEATURES,
            keepAlive = keepAlive,
        )

        if (method == "HEAD") {
            remoteMirrorPair?.second?.close()
            return true
        }

        return if (remoteMirrorPair != null) {
            streamRemoteResponse(
                call = remoteMirrorPair.first,
                response = remoteMirrorPair.second,
                expectedLength = contentLength,
                output = output,
                isCancelled = isCancelled,
                onAbort = onAbort,
            )
        } else {
            val firstBytes = initialBytes ?: ByteArray(0)
            if (firstBytes.isNotEmpty()) {
                output.write(firstBytes)
                output.flush()
            }
            streamTaskRange(
                infoHash = infoHash,
                fileIndex = fileIndex,
                startOffset = start + firstBytes.size.toLong(),
                end = end,
                output = output,
                isCancelled = isCancelled,
                onAbort = onAbort,
            )
        }
    }

    private fun handleRegisteredFile(
        fileId: String,
        fallbackName: String,
        method: String,
        rangeHeader: String?,
        keepAlive: Boolean,
        output: Sink,
        isCancelled: () -> Boolean,
        onAbort: () -> Unit,
    ): Boolean {
        val file = registeredFiles[fileId]
        if (file == null || !file.exists() || !file.isFile) {
            writeSimpleResponse(output, 404, "Not Found")
            return false
        }
        return serveLocalFile(
            file = file,
            mimeType = guessVideoMimeType(fallbackName.ifBlank { file.name }),
            dlnaContentFeatures = DLNA_VIDEO_FEATURES,
            dlnaTransferMode = "Streaming",
            method = method,
            rangeHeader = rangeHeader,
            keepAlive = keepAlive,
            output = output,
            isCancelled = isCancelled,
            onAbort = onAbort,
        )
    }

    private fun handleRegisteredSubtitle(
        subId: String,
        method: String,
        rangeHeader: String?,
        keepAlive: Boolean,
        output: Sink,
        isCancelled: () -> Boolean,
        onAbort: () -> Unit,
    ): Boolean {
        val sub = registeredSubtitles[subId]
        if (sub == null || !sub.file.exists() || !sub.file.isFile) {
            writeSimpleResponse(output, 404, "Not Found")
            return false
        }
        return serveLocalFile(
            file = sub.file,
            mimeType = sub.mimeType,
            dlnaContentFeatures = DLNA_SUBTITLE_FEATURES,
            dlnaTransferMode = "Background",
            method = method,
            rangeHeader = rangeHeader,
            keepAlive = keepAlive,
            output = output,
            isCancelled = isCancelled,
            onAbort = onAbort,
        )
    }

    private fun serveLocalFile(
        file: File,
        mimeType: String,
        dlnaContentFeatures: String,
        dlnaTransferMode: String,
        method: String,
        rangeHeader: String?,
        keepAlive: Boolean,
        output: Sink,
        isCancelled: () -> Boolean,
        onAbort: () -> Unit,
    ): Boolean {
        val totalLength = file.length()
        if (totalLength <= 0L) {
            writeSimpleResponse(output, 404, "Empty File")
            return false
        }
        val (start, end, isPartial) = LocalStreamServer.parseRangeHeader(rangeHeader, totalLength)
        if (start < 0L || end < start || end >= totalLength) {
            writeRangeNotSatisfiable(output, totalLength)
            return false
        }
        val contentLength = end - start + 1L
        writeMediaHeaders(
            output = output,
            isPartial = isPartial,
            start = start,
            end = end,
            totalLength = totalLength,
            contentLength = contentLength,
            mimeType = mimeType,
            dlnaTransferMode = dlnaTransferMode,
            dlnaContentFeatures = dlnaContentFeatures,
            keepAlive = keepAlive,
        )
        if (method == "HEAD") return true

        return try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buffer = ByteArray(LOCAL_FILE_BUFFER_BYTES)
                var remaining = contentLength
                while (remaining > 0L && !isCancelled()) {
                    val toRead = min(buffer.size.toLong(), remaining).toInt()
                    val read = raf.read(buffer, 0, toRead)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    remaining -= read.toLong()
                }
                output.flush()
                remaining == 0L
            }
        } catch (_: Throwable) {
            onAbort()
            false
        }
    }

    /**
     * Transparently reverse-proxies an external engine's self-hosted loopback stream URL
     * (`StreamUrlProvider` listening on `127.0.0.1`) to the LAN TV client
     * without requiring any change to `:engine-api`.
     */
    private fun proxyLoopbackStream(
        upstreamUrl: String,
        fallbackMimeType: String,
        method: String,
        rangeHeader: String?,
        keepAlive: Boolean,
        output: Sink,
        isCancelled: () -> Boolean,
        onAbort: () -> Unit,
    ): Boolean {
        val reqBuilder = Request.Builder()
            .url(upstreamUrl)
            .method(method, null)
            .header("User-Agent", "velaDL/1.0 (Android)")
            .header("Accept-Encoding", "identity")
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        val call = directHttpClient.newCall(reqBuilder.build())
        return try {
            val response = call.execute()
            response.use { resp ->
                if (resp.code != 200 && resp.code != 206) {
                    if (resp.code == 416) {
                        val contentRange = resp.header("Content-Range")
                        val headerText = buildString {
                            append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                            if (!contentRange.isNullOrBlank()) append("Content-Range: $contentRange\r\n")
                            append("Content-Length: 0\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        output.write(headerText.toByteArray(Charsets.US_ASCII))
                        output.flush()
                    } else {
                        writeSimpleResponse(output, resp.code, resp.message.ifBlank { "Upstream Error" })
                    }
                    return false
                }

                val upstreamContentType = resp.header("Content-Type")?.takeIf { it.isNotBlank() } ?: fallbackMimeType
                val upstreamContentRange = resp.header("Content-Range")
                val upstreamContentLength = resp.header("Content-Length")?.toLongOrNull() ?: resp.body.contentLength()
                val headerText = buildString {
                    append("HTTP/1.1 ${resp.code} ${if (resp.code == 206) "Partial Content" else "OK"}\r\n")
                    if (!upstreamContentRange.isNullOrBlank()) {
                        append("Content-Range: $upstreamContentRange\r\n")
                    }
                    append("Content-Type: $upstreamContentType\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    if (upstreamContentLength >= 0L) {
                        append("Content-Length: $upstreamContentLength\r\n")
                    }
                    append("transferMode.dlna.org: Streaming\r\n")
                    append("contentFeatures.dlna.org: $DLNA_VIDEO_FEATURES\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("Connection: ${if (keepAlive && upstreamContentLength >= 0L) "keep-alive" else "close"}\r\n\r\n")
                }
                output.write(headerText.toByteArray(Charsets.US_ASCII))
                output.flush()

                if (method == "HEAD") return upstreamContentLength >= 0L

                val stream = resp.body.byteStream()
                val buf = ByteArray(LOCAL_FILE_BUFFER_BYTES)
                var sent = 0L
                while (!isCancelled()) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    if (read == 0) continue
                    output.write(buf, 0, read)
                    sent += read.toLong()
                }
                output.flush()
                // When Content-Length is unknown we emitted `Connection: close`, so return false
                // to close the client socket immediately instead of hanging keep-alive reads.
                upstreamContentLength >= 0L && sent >= upstreamContentLength
            }
        } catch (_: Throwable) {
            onAbort()
            false
        } finally {
            if (isCancelled()) {
                call.cancel()
            }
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
            val call = directHttpClient.newCall(req)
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
                if (valid) return call to resp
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
        val buf = ByteArray(LOCAL_FILE_BUFFER_BYTES)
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
            if (isCancelled()) call.cancel()
        }
    }

    private fun streamTaskRange(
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
                    val active = runBlocking { downloadTaskManager.isTaskActivelyDownloading(infoHash) }
                    if (!active) break
                    val now = System.currentTimeMillis()
                    if (stallStartMs == 0L) stallStartMs = now
                    if ((now - stallStartMs) >= MAX_STREAM_STALL_MS) break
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

    private fun writeMediaHeaders(
        output: Sink,
        isPartial: Boolean,
        start: Long,
        end: Long,
        totalLength: Long,
        contentLength: Long,
        mimeType: String,
        dlnaTransferMode: String,
        dlnaContentFeatures: String,
        keepAlive: Boolean,
    ) {
        val header = buildString {
            if (isPartial) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$totalLength\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $mimeType\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLength\r\n")
            append("transferMode.dlna.org: $dlnaTransferMode\r\n")
            append("contentFeatures.dlna.org: $dlnaContentFeatures\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun writeRangeNotSatisfiable(output: Sink, totalLength: Long) {
        val header = buildString {
            append("HTTP/1.1 416 Range Not Satisfiable\r\n")
            append("Content-Range: bytes */$totalLength\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.flush()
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

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.indexOf('/')
        if (slash < 0) return null
        val totalPart = header.substring(slash + 1).trim()
        if (totalPart == "*") return null
        return totalPart.toLongOrNull()
    }

    private fun encodePathSegment(name: String): String =
        name.ifBlank { "media" }
            .encodeURLParameter(spaceToPlus = true)
            .replace("+", "%20")

    private fun decodePathSegment(raw: String): String =
        runCatching { raw.decodeURLQueryComponent(plusIsSpace = true) }.getOrDefault(raw)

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
            // Ignore
        }
    }

    private fun logWarn(message: String) {
        try {
            Log.w("VelaLanStream", message)
        } catch (_: Throwable) {
            // JVM unit test
        }
    }

    companion object {
        internal const val DLNA_VIDEO_FEATURES =
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        internal const val DLNA_SUBTITLE_FEATURES =
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=00D00000000000000000000000000000"

        private const val STREAM_CHUNK_BYTES = 256 * 1024
        private const val SMALL_PROBE_MAX_BYTES = 2L * 1024L * 1024L
        private const val LOCAL_FILE_BUFFER_BYTES = 64 * 1024
        private const val SOCKET_SO_TIMEOUT_MS = 40_000
        private const val INITIAL_PROBE_TIMEOUT_MS = 20_000L
        private const val CHUNK_WAIT_SLICE_MS = 2_500L
        private const val MAX_STREAM_STALL_MS = 90_000L
    }
}
