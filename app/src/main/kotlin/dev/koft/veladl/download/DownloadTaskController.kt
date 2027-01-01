package dev.koft.veladl.download

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.engine.DownloadSpec
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class TaskStartResult(
    val task: DownloadTask,
    val alreadyExisted: Boolean,
)

/**
 * Shared task orchestration contract consumed by the shared UI ViewModels on both
 * Android (`DownloadTaskManager`) and Desktop (`DesktopTaskManager`).
 */
interface DownloadTaskController {
    val queuedTaskIds: StateFlow<Set<String>>

    suspend fun enqueue(spec: DownloadSpec): Result<TaskStartResult>

    suspend fun enqueueTorrentMetadata(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        sequential: Boolean,
        mediaInfo: MediaInfo? = null,
    ): TaskStartResult

    fun updateStorageMode(mode: DownloadStorageMode)

    suspend fun updateMaxConcurrentDownloads(limit: Int)

    suspend fun pauseTask(taskId: String)

    suspend fun resumeTask(taskId: String, sequential: Boolean)

    suspend fun pauseTasks(taskIds: Collection<String>)

    suspend fun resumeTasks(taskIds: Collection<String>, sequential: Boolean)

    suspend fun pauseAll()

    suspend fun resumeAll(sequential: Boolean)

    suspend fun deleteTask(taskId: String, deleteLocalFiles: Boolean)

    suspend fun deleteTasks(taskIds: Collection<String>, deleteLocalFiles: Boolean)

    suspend fun clearCompletedTasks(deleteLocalFiles: Boolean): Int

    suspend fun updateTaskSelectedFiles(
        infoHash: String,
        selectedIndices: List<Int>,
        sequential: Boolean,
    ): Result<DownloadTask>

    suspend fun updateTaskMediaInfo(
        infoHash: String,
        mediaInfo: MediaInfo?,
        overwriteExisting: Boolean = false,
    ): DownloadTask?

    suspend fun resolveCompletedLocalFile(task: DownloadTask, targetFile: TorrentFileEntry): File?

    fun resolveDirectStreamUrl(task: DownloadTask, fileIndex: Int): String?

    suspend fun preparePlaybackPriority(
        taskId: String,
        fileIndex: Int,
        sequential: Boolean = false,
    )

    suspend fun clearPlaybackPriority()
}
