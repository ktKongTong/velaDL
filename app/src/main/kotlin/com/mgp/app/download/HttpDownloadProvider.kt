package com.mgp.app.download

import android.content.Context
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.isVideoFileName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Direct HTTP/HTTPS resumable download provider using OkHttp Range requests.
 */
class HttpDownloadProvider internal constructor(
    private val client: OkHttpClient,
    private val downloadDirResolver: () -> File,
) : DownloadProvider {

    constructor(
        context: Context,
        client: OkHttpClient,
    ) : this(
        client = client,
        downloadDirResolver = { resolveAndroidDownloadDirectory(context) },
    )

    override val providerType = DownloadProviderType.HTTP

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, Call>()
    private val states = ConcurrentHashMap<String, HttpRuntimeState>()
    private val taskLocks = ConcurrentHashMap<String, Any>()
    @Volatile
    private var prioritizedTaskId: String? = null
    @Volatile
    private var yieldBackgroundBandwidth: Boolean = false

    private data class HttpRuntimeState(
        @Volatile var file: File,
        @Volatile var totalBytes: Long = 0L,
        @Volatile var downloadedBytes: Long = 0L,
        @Volatile var speedBytes: Long = 0L,
        @Volatile var status: TaskStatus = TaskStatus.WAITING,
        @Volatile var errorMessage: String? = null,
        @Volatile var acceptsRanges: Boolean? = null,
    )

    private fun lockFor(taskId: String): Any =
        taskLocks.computeIfAbsent(taskId.lowercase()) { Any() }

    override fun canHandle(uri: String): Boolean {
        val trimmed = uri.trim().lowercase()
        return trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }

    fun resolveDownloadDirectory(): File = downloadDirResolver()

    override fun inferFileName(url: String): String {
        val segment = url.toHttpUrlOrNull()
            ?.pathSegments
            ?.lastOrNull { it.isNotBlank() }
            ?.let(::sanitizeFileName)
        if (!segment.isNullOrBlank() && segment.contains('.')) {
            return segment
        }
        return "download_${url.hashCode().toUInt()}.mp4"
    }

    override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) {
        val id = task.infoHash.lowercase()
        synchronized(lockFor(id)) {
            if (jobs[id]?.isActive == true) return

            val saveDir = File(task.savePath).takeIf { it.exists() || it.mkdirs() } ?: resolveDownloadDirectory()
            val fileName = task.primaryMediaFile?.takeIf { it.isNotBlank() } ?: inferFileName(task.magnetUri)
            val initialFile = File(saveDir, fileName)
            val existingLen = if (initialFile.exists()) initialFile.length() else 0L

            val previousState = states[id]
            val runtime = HttpRuntimeState(
                file = initialFile,
                totalBytes = task.totalBytes,
                downloadedBytes = existingLen,
                status = TaskStatus.WAITING,
                acceptsRanges = previousState?.acceptsRanges,
            )
            states[id] = runtime

            lateinit var launchedJob: Job
            launchedJob = scope.launch {
                try {
                    executeDownloadWithRetry(
                        id = id,
                        task = task,
                        saveDir = saveDir,
                        runtime = runtime,
                        allowRetryFromZeroOn416 = true,
                    )
                } catch (t: Throwable) {
                    if (isActive && jobs[id] === launchedJob) {
                        runtime.speedBytes = 0L
                        runtime.status = TaskStatus.ERROR
                        runtime.errorMessage = t.message ?: "HTTPS 下载失败"
                    }
                } finally {
                    synchronized(lockFor(id)) {
                        if (jobs[id] === launchedJob) {
                            calls.remove(id)
                            jobs.remove(id)
                        }
                    }
                }
            }
            jobs[id] = launchedJob
        }
    }

    private fun CoroutineScope.executeDownloadWithRetry(
        id: String,
        task: DownloadTask,
        saveDir: File,
        runtime: HttpRuntimeState,
        allowRetryFromZeroOn416: Boolean,
    ) {
        var targetFile = runtime.file
        val existingLen = if (targetFile.exists()) targetFile.length() else 0L
        val shouldRequestRange = existingLen > 0L && runtime.acceptsRanges != false

        val reqBuilder = Request.Builder()
            .url(task.magnetUri)
            .header("User-Agent", "mgp/1.0 (Android)")
        if (shouldRequestRange) {
            reqBuilder.header("Range", "bytes=$existingLen-")
        }

        val call = client.newCall(reqBuilder.build())
        calls[id] = call

        call.execute().use { response ->
            if (response.code == 416 && shouldRequestRange) {
                val rangeTotal = parseTotalFromContentRange(response.header("Content-Range"))
                if (rangeTotal != null && existingLen > rangeTotal && allowRetryFromZeroOn416) {
                    // Local partial file is larger/corrupt compared to origin; restart cleanly from 0.
                    targetFile.delete()
                    runtime.downloadedBytes = 0L
                    runtime.totalBytes = rangeTotal
                    executeDownloadWithRetry(
                        id = id,
                        task = task,
                        saveDir = saveDir,
                        runtime = runtime,
                        allowRetryFromZeroOn416 = false,
                    )
                    return
                }
                if (rangeTotal == existingLen || (rangeTotal == null && task.totalBytes == existingLen)) {
                    runtime.totalBytes = existingLen
                    runtime.downloadedBytes = existingLen
                    runtime.speedBytes = 0L
                    runtime.status = TaskStatus.COMPLETED
                    return
                }
                runtime.status = TaskStatus.ERROR
                runtime.errorMessage = "HTTP 416 Range 校验失败"
                return
            }

            if (!response.isSuccessful) {
                runtime.status = TaskStatus.ERROR
                runtime.errorMessage = "HTTP ${response.code}"
                return
            }

            val acceptRangesHeader = response.header("Accept-Ranges")
            if (acceptRangesHeader.equals("none", ignoreCase = true)) {
                runtime.acceptsRanges = false
            } else if (acceptRangesHeader.equals("bytes", ignoreCase = true) || response.code == 206) {
                runtime.acceptsRanges = true
            }

            val isPartial = response.code == 206
            if (shouldRequestRange && !isPartial) {
                // Origin ignored Range header and responded 200 OK.
                runtime.acceptsRanges = false
            }

            val resolvedFileName = resolveEffectiveFileName(
                response = response,
                initialName = targetFile.name,
                originalUrl = task.magnetUri,
            )
            if (existingLen == 0L && resolvedFileName != targetFile.name) {
                val candidate = File(saveDir, resolvedFileName)
                if (!candidate.exists()) {
                    targetFile = candidate
                    runtime.file = candidate
                }
            }

            val contentRange = if (isPartial) parseContentRange(response.header("Content-Range")) else null
            val offset = when {
                contentRange != null -> contentRange.start
                isPartial -> existingLen
                else -> 0L
            }

            val body = response.body
            val contentLen = body.contentLength()
            val total = when {
                contentRange?.total != null -> contentRange.total
                contentLen > 0L -> offset + contentLen
                contentLen == 0L -> offset
                else -> if (offset > 0L) runtime.totalBytes else 0L
            }
            runtime.totalBytes = total
            runtime.downloadedBytes = offset
            runtime.status = TaskStatus.DOWNLOADING
            runtime.errorMessage = null

            RandomAccessFile(targetFile, "rw").use { raf ->
                if (!isPartial) {
                    raf.setLength(0L)
                }
                raf.seek(offset)

                val stream = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var currentBytes = offset
                var windowBytes = 0L
                var lastTick = System.currentTimeMillis()

                while (isActive) {
                    val read = try {
                        stream.read(buf)
                    } catch (io: IOException) {
                        if (!isActive) break
                        throw io
                    }
                    if (read == -1) break
                    if (read == 0) continue

                    raf.write(buf, 0, read)
                    currentBytes += read
                    windowBytes += read
                    runtime.downloadedBytes = currentBytes

                    val now = System.currentTimeMillis()
                    val elapsed = now - lastTick
                    if (elapsed >= 500L) {
                        runtime.speedBytes = (windowBytes * 1000L) / elapsed
                        windowBytes = 0L
                        lastTick = now
                    }

                    val playableThresholdReached = isVideoFileName(targetFile.name) &&
                        currentBytes >= PLAYABLE_THRESHOLD_BYTES
                    runtime.status = if (playableThresholdReached) {
                        TaskStatus.PLAYABLE
                    } else {
                        TaskStatus.DOWNLOADING
                    }

                    val activePriority = prioritizedTaskId
                    if (activePriority != null && id != activePriority && yieldBackgroundBandwidth) {
                        val paceMs = (read.toLong() * 1000L / BACKGROUND_YIELD_BYTES_PER_SEC)
                            .coerceIn(5L, 250L)
                        Thread.sleep(paceMs)
                    }
                }

                runtime.speedBytes = 0L
                if (isActive) {
                    val expectedTotal = runtime.totalBytes
                    when {
                        expectedTotal > 0L && currentBytes >= expectedTotal -> {
                            runtime.totalBytes = expectedTotal
                            runtime.status = TaskStatus.COMPLETED
                        }
                        expectedTotal > 0L && currentBytes < expectedTotal -> {
                            runtime.status = TaskStatus.ERROR
                            runtime.errorMessage = "连接提前断开 ($currentBytes/$expectedTotal)"
                        }
                        expectedTotal <= 0L && currentBytes > 0L -> {
                            runtime.totalBytes = currentBytes
                            runtime.status = TaskStatus.COMPLETED
                        }
                        else -> {
                            runtime.status = TaskStatus.ERROR
                            runtime.errorMessage = "服务器未返回有效内容"
                        }
                    }
                }
            }
        }
    }

    private fun resolveEffectiveFileName(
        response: Response,
        initialName: String,
        originalUrl: String,
    ): String {
        val fromDisposition = extractFileNameFromContentDisposition(response.header("Content-Disposition"))
        if (!fromDisposition.isNullOrBlank()) return fromDisposition

        val finalUrl = response.request.url.toString()
        if (finalUrl != originalUrl) {
            val fromRedirect = response.request.url.pathSegments
                .lastOrNull { it.isNotBlank() }
                ?.let(::sanitizeFileName)
            if (!fromRedirect.isNullOrBlank() && fromRedirect.contains('.')) {
                return fromRedirect
            }
        }
        return initialName
    }

    override suspend fun pause(taskId: String) {
        val id = taskId.lowercase()
        synchronized(lockFor(id)) {
            calls.remove(id)?.cancel()
            jobs.remove(id)?.cancel()
            states[id]?.let {
                it.speedBytes = 0L
                it.status = TaskStatus.PAUSED
            }
        }
    }

    override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {
        val id = task.infoHash.lowercase()
        synchronized(lockFor(id)) {
            calls.remove(id)?.cancel()
            jobs.remove(id)?.cancel()
            val state = states.remove(id)
            if (deleteLocalFiles) {
                state?.file?.delete()
                val fileName = task.primaryMediaFile
                if (!fileName.isNullOrBlank()) {
                    File(task.savePath, fileName).delete()
                }
            }
        }
    }

    override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask {
        val id = task.infoHash.lowercase()
        val state = states[id]
        val file = resolveMediaFile(task, 0)
        val diskBytes = file?.takeIf { it.exists() }?.length() ?: task.downloadedBytes
        val total = state?.totalBytes?.takeIf { it > 0L } ?: task.totalBytes.takeIf { it > 0L } ?: diskBytes
        val done = state?.downloadedBytes ?: diskBytes
        val isVideo = file?.name?.let { isVideoFileName(it) } ?: isVideoFileName(task.title)
        val playable = isVideo && (done >= PLAYABLE_THRESHOLD_BYTES || (total > 0L && done >= total))

        val nextStatus = when {
            task.status == TaskStatus.PAUSED && state?.status != TaskStatus.DOWNLOADING -> TaskStatus.PAUSED
            state?.status == TaskStatus.ERROR -> TaskStatus.ERROR
            state?.status == TaskStatus.COMPLETED -> TaskStatus.COMPLETED
            streamingFileIndex != null -> TaskStatus.STREAMING
            state != null -> state.status
            total > 0L && done >= total -> TaskStatus.COMPLETED
            else -> task.status
        }

        val resolvedName = file?.name ?: task.primaryMediaFile ?: task.title
        val entry = TorrentFileEntry(
            index = 0,
            path = resolvedName,
            sizeBytes = total,
            downloadedBytes = done,
            selected = true,
            isVideo = isVideo,
            playable = playable,
        )

        return task.copy(
            title = if (task.title.startsWith("download_") && resolvedName != task.title) resolvedName else task.title,
            totalBytes = total,
            downloadedBytes = done,
            downloadSpeedBytes = if (nextStatus == TaskStatus.PAUSED) 0L else (state?.speedBytes ?: 0L),
            status = nextStatus,
            selectedFileIndices = listOf(0),
            primaryMediaFile = entry.path,
            files = listOf(entry),
            streamingFileIndex = streamingFileIndex,
            errorMessage = if (nextStatus == TaskStatus.ERROR) state?.errorMessage ?: task.errorMessage else null,
        )
    }

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        val id = task.infoHash.lowercase()
        states[id]?.file?.let { return it }
        val fileName = task.primaryMediaFile ?: return null
        return File(task.savePath, fileName)
    }

    override fun getFileSize(task: DownloadTask, fileIndex: Int): Long {
        val id = task.infoHash.lowercase()
        val state = states[id]
        if (state != null && state.totalBytes > 0L) return state.totalBytes
        if (task.totalBytes > 0L) return task.totalBytes
        return resolveMediaFile(task, fileIndex)?.length() ?: 0L
    }

    override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean {
        val file = resolveMediaFile(task, fileIndex) ?: return false
        if (!file.exists()) return false
        val total = getFileSize(task, fileIndex)
        val len = file.length()
        return len >= PLAYABLE_THRESHOLD_BYTES || (total > 0L && len >= total)
    }

    override fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean {
        val file = resolveMediaFile(task, fileIndex) ?: return false
        val total = getFileSize(task, fileIndex)
        if (total <= 0L || startByte < 0L || startByte >= total) return false
        val targetEnd = min(total, startByte + length.toLong().coerceAtLeast(1L))
        return file.exists() && file.length() >= targetEnd
    }

    override fun ensureRangeAvailable(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): Boolean {
        val id = task.infoHash.lowercase()
        val file = resolveMediaFile(task, fileIndex) ?: return false
        val total = getFileSize(task, fileIndex)
        if (startByte < 0L) return false
        val targetEnd = if (total > 0L) min(startByte + length, total) else startByte + 1L
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !isCancelled()) {
            val st = states[id]?.status
            if (file.exists() && file.length() >= targetEnd) {
                return true
            }
            if (st == TaskStatus.ERROR || st == TaskStatus.PAUSED || st == TaskStatus.COMPLETED) {
                return file.exists() && file.length() > startByte
            }
            Thread.sleep(50L)
        }
        return file.exists() && file.length() >= targetEnd
    }

    override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) {
        // HTTP sequential download already streams from offset 0 forward
    }

    override fun setPlaybackPriorityTask(taskId: String?, yieldBackground: Boolean) {
        prioritizedTaskId = taskId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        yieldBackgroundBandwidth = yieldBackground
    }

    internal data class ContentRangeSpec(
        val start: Long,
        val end: Long,
        val total: Long?,
    )

    companion object {
        private const val PLAYABLE_THRESHOLD_BYTES = 2L * 1024L * 1024L
        private const val BACKGROUND_YIELD_BYTES_PER_SEC = 256L * 1024L

        internal fun resolveAndroidDownloadDirectory(context: Context): File =
            DownloadTaskManager.resolveAndroidDownloadDirectory(context)

        internal fun extractFileNameFromContentDisposition(header: String?): String? {
            if (header.isNullOrBlank()) return null

            // Prefer RFC 5987/6266 filename*=charset'lang'encoded-value
            val extMatch = Regex(
                """filename\*\s*=\s*([^;]+)""",
                RegexOption.IGNORE_CASE,
            ).find(header)
            if (extMatch != null) {
                val raw = extMatch.groupValues[1].trim().trim('"')
                val firstQuote = raw.indexOf('\'')
                val secondQuote = if (firstQuote >= 0) raw.indexOf('\'', firstQuote + 1) else -1
                val charsetName = if (firstQuote > 0) raw.substring(0, firstQuote).ifBlank { "UTF-8" } else "UTF-8"
                val encodedValue = if (secondQuote >= 0) raw.substring(secondQuote + 1) else raw
                val decoded = try {
                    URLDecoder.decode(encodedValue.replace("+", "%2B"), charsetName)
                } catch (_: Throwable) {
                    try {
                        URLDecoder.decode(encodedValue.replace("+", "%2B"), StandardCharsets.UTF_8.name())
                    } catch (_: Throwable) {
                        encodedValue
                    }
                }
                sanitizeFileName(decoded)?.let { return it }
            }

            // Fallback to filename="..." or filename=...
            val plainMatch = Regex(
                """filename\s*=\s*(?:"([^"]*)"|([^;]+))""",
                RegexOption.IGNORE_CASE,
            ).find(header)
            if (plainMatch != null) {
                val candidate = plainMatch.groupValues[1].ifBlank { plainMatch.groupValues[2] }.trim()
                sanitizeFileName(candidate)?.let { return it }
            }
            return null
        }

        internal fun sanitizeFileName(raw: String): String? {
            val base = raw
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[\\x00-\\x1F\\x7F<>:\"|?*]"), "_")
                .trim()
            if (base.isBlank() || base == "." || base == "..") return null
            return base.take(180)
        }

        internal fun parseContentRange(header: String?): ContentRangeSpec? {
            if (header.isNullOrBlank()) return null
            val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
                .find(header.trim()) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
            if (end < start) return null
            return ContentRangeSpec(start = start, end = end, total = total)
        }

        internal fun parseTotalFromContentRange(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val match = Regex("""bytes\s+(?:\d+-\d+|\*)/(\d+)""", RegexOption.IGNORE_CASE)
                .find(header.trim()) ?: return null
            return match.groupValues[1].toLongOrNull()
        }
    }
}
