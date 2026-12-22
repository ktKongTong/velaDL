package com.mgp.app.download

import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import java.io.File

data class TaskStartResult(
    val task: DownloadTask,
    val alreadyExisted: Boolean,
)

/**
 * Abstraction for a download backend (Torrent/Magnet, HTTP/HTTPS, etc.).
 * Business lifecycle (deduplication, persistence, restore, delete coordination) lives in [DownloadTaskManager].
 */
interface DownloadProvider {
    val providerType: DownloadProviderType

    fun canHandle(uri: String): Boolean

    suspend fun startOrResume(task: DownloadTask, sequential: Boolean)

    suspend fun pause(taskId: String)

    suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean)

    suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask

    fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File?

    fun getFileSize(task: DownloadTask, fileIndex: Int): Long

    fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean

    fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean = false

    fun supportsDirectRangeRead(): Boolean = false

    fun readRange(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): ByteArray? = null

    fun ensureRangeAvailable(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): Boolean

    fun boostFileForPlayback(task: DownloadTask, fileIndex: Int)

    fun setPlaybackPriorityTask(taskId: String?, yieldBackground: Boolean = false) {}

    fun markPaused(taskId: String) {}

    fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {}

    fun inferFileName(url: String): String = url
}
