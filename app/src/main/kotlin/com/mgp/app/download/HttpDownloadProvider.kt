package com.mgp.app.download

import android.content.Context
import android.net.Uri
import android.os.Environment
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Direct HTTP/HTTPS resumable download provider using OkHttp Range requests.
 */
class HttpDownloadProvider(
    private val context: Context,
    private val client: OkHttpClient,
) : DownloadProvider {

    override val providerType = DownloadProviderType.HTTP

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val states = ConcurrentHashMap<String, HttpRuntimeState>()

    private data class HttpRuntimeState(
        val file: File,
        @Volatile var totalBytes: Long = 0L,
        @Volatile var downloadedBytes: Long = 0L,
        @Volatile var speedBytes: Long = 0L,
        @Volatile var status: TaskStatus = TaskStatus.WAITING,
        @Volatile var errorMessage: String? = null,
    )

    override fun canHandle(uri: String): Boolean {
        val trimmed = uri.trim().lowercase()
        return trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }

    fun resolveDownloadDirectory(): File {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val mgpDir = File(downloadsDir, "mgp")
        if (!mgpDir.exists()) mgpDir.mkdirs()
        return if (mgpDir.exists() && mgpDir.canWrite()) {
            mgpDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "mgp").apply { mkdirs() }
        }
    }

    fun inferFileName(url: String): String {
        val parsed = runCatching { Uri.parse(url).lastPathSegment }.getOrNull().orEmpty()
        val clean = parsed.substringBefore('?').trim()
        return if (clean.isNotBlank() && clean.contains('.')) clean else "download_${url.hashCode().toUInt()}.mp4"
    }

    override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) {
        val id = task.infoHash
        if (jobs[id]?.isActive == true) return

        val saveDir = File(task.savePath).takeIf { it.exists() || it.mkdirs() } ?: resolveDownloadDirectory()
        val fileName = task.primaryMediaFile?.takeIf { it.isNotBlank() } ?: inferFileName(task.magnetUri)
        val targetFile = File(saveDir, fileName)
        val existingLen = if (targetFile.exists()) targetFile.length() else 0L

        val runtime = HttpRuntimeState(
            file = targetFile,
            totalBytes = task.totalBytes,
            downloadedBytes = existingLen,
            status = TaskStatus.WAITING,
        )
        states[id] = runtime

        jobs[id] = scope.launch {
            try {
                val reqBuilder = Request.Builder()
                    .url(task.magnetUri)
                    .header("User-Agent", "mgp/1.0 (Android)")
                if (existingLen > 0L) {
                    reqBuilder.header("Range", "bytes=$existingLen-")
                }

                client.newCall(reqBuilder.build()).execute().use { response ->
                    if (response.code == 416 && existingLen > 0L) {
                        runtime.totalBytes = existingLen
                        runtime.downloadedBytes = existingLen
                        runtime.speedBytes = 0L
                        runtime.status = TaskStatus.COMPLETED
                        return@launch
                    }
                    if (!response.isSuccessful) {
                        runtime.status = TaskStatus.ERROR
                        runtime.errorMessage = "HTTP ${response.code}"
                        return@launch
                    }

                    val body = response.body
                    val isPartial = response.code == 206
                    val offset = if (isPartial) existingLen else 0L
                    val contentLen = body.contentLength().coerceAtLeast(0L)
                    val total = if (contentLen > 0L) offset + contentLen else runtime.totalBytes
                    runtime.totalBytes = total
                    runtime.status = TaskStatus.DOWNLOADING

                    if (!isPartial && targetFile.exists()) {
                        targetFile.delete()
                    }

                    RandomAccessFile(targetFile, "rw").use { raf ->
                        raf.seek(offset)
                        val stream = body.byteStream()
                        val buf = ByteArray(64 * 1024)
                        var currentBytes = offset
                        var windowBytes = 0L
                        var lastTick = System.currentTimeMillis()

                        while (isActive) {
                            val read = stream.read(buf)
                            if (read <= 0) break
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

                            if (runtime.totalBytes <= 0L) {
                                runtime.totalBytes = currentBytes
                            }
                            if (isVideoFileName(targetFile.name) && currentBytes >= PLAYABLE_THRESHOLD_BYTES) {
                                runtime.status = TaskStatus.PLAYABLE
                            } else {
                                runtime.status = TaskStatus.DOWNLOADING
                            }
                        }

                        runtime.speedBytes = 0L
                        if (isActive) {
                            if (runtime.totalBytes <= 0L || currentBytes >= runtime.totalBytes) {
                                runtime.totalBytes = currentBytes
                                runtime.status = TaskStatus.COMPLETED
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isActive) {
                    runtime.speedBytes = 0L
                    runtime.status = TaskStatus.ERROR
                    runtime.errorMessage = t.message ?: "HTTPS 下载失败"
                }
            }
        }
    }

    override suspend fun pause(taskId: String) {
        jobs.remove(taskId)?.cancel()
        states[taskId]?.let {
            it.speedBytes = 0L
            it.status = TaskStatus.PAUSED
        }
    }

    override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {
        jobs.remove(task.infoHash)?.cancel()
        val state = states.remove(task.infoHash)
        if (deleteLocalFiles) {
            state?.file?.delete()
            val fileName = task.primaryMediaFile
            if (!fileName.isNullOrBlank()) {
                File(task.savePath, fileName).delete()
            }
        }
    }

    override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask {
        val state = states[task.infoHash]
        val file = resolveMediaFile(task, 0)
        val diskBytes = file?.takeIf { it.exists() }?.length() ?: task.downloadedBytes
        val total = state?.totalBytes?.takeIf { it > 0L } ?: task.totalBytes.takeIf { it > 0L } ?: diskBytes
        val done = state?.downloadedBytes ?: diskBytes
        val isVideo = file?.name?.let { isVideoFileName(it) } ?: isVideoFileName(task.title)
        val playable = isVideo && (done >= PLAYABLE_THRESHOLD_BYTES || (total > 0L && done >= total))

        val nextStatus = when {
            task.status == TaskStatus.PAUSED && state?.status != TaskStatus.DOWNLOADING -> TaskStatus.PAUSED
            streamingFileIndex != null -> TaskStatus.STREAMING
            state != null -> state.status
            total > 0L && done >= total -> TaskStatus.COMPLETED
            else -> task.status
        }

        val entry = TorrentFileEntry(
            index = 0,
            path = file?.name ?: task.primaryMediaFile ?: task.title,
            sizeBytes = total,
            downloadedBytes = done,
            selected = true,
            isVideo = isVideo,
            playable = playable,
        )

        return task.copy(
            totalBytes = total,
            downloadedBytes = done,
            downloadSpeedBytes = if (nextStatus == TaskStatus.PAUSED) 0L else (state?.speedBytes ?: 0L),
            status = nextStatus,
            selectedFileIndices = listOf(0),
            primaryMediaFile = entry.path,
            files = listOf(entry),
            streamingFileIndex = streamingFileIndex,
            errorMessage = state?.errorMessage,
        )
    }

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        states[task.infoHash]?.file?.let { return it }
        val fileName = task.primaryMediaFile ?: return null
        return File(task.savePath, fileName)
    }

    override fun getFileSize(task: DownloadTask, fileIndex: Int): Long {
        val state = states[task.infoHash]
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

    override fun ensureRangeAvailable(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): Boolean {
        val file = resolveMediaFile(task, fileIndex) ?: return false
        val total = getFileSize(task, fileIndex)
        val targetEnd = if (total > 0L) min(startByte + length, total) else startByte + 1
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !isCancelled()) {
            if (file.exists() && file.length() >= targetEnd) {
                return true
            }
            val st = states[task.infoHash]?.status
            if (st == TaskStatus.ERROR || st == TaskStatus.COMPLETED) {
                return file.exists() && file.length() > startByte
            }
            Thread.sleep(50L)
        }
        return file.exists() && file.length() > startByte
    }

    override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) {
        // HTTP sequential download already streams from offset 0 forward
    }

    companion object {
        private const val PLAYABLE_THRESHOLD_BYTES = 2L * 1024L * 1024L
    }
}
