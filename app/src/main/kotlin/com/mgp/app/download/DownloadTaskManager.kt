package com.mgp.app.download

import android.content.Context
import android.os.Environment
import com.mgp.app.data.remote.extractInfoHash
import com.mgp.app.data.remote.extractMagnetDisplayName
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.isVideoFileName
import com.mgp.app.domain.model.sha256Hex
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.torrent.ParsedTorrentMetadata
import com.mgp.app.torrent.TorrentEngineManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Business-layer orchestrator for all download tasks regardless of protocol provider
 * (Magnet/Torrent via [TorrentEngineManager] or HTTP/HTTPS via [HttpDownloadProvider]).
 *
 * Owns deduplication, persistence, restore, pause/resume, and race-free deletion.
 */
class DownloadTaskManager internal constructor(
    private val taskRepository: TaskRepository,
    private val torrentProvider: DownloadProvider,
    private val httpProvider: DownloadProvider,
    private val downloadDirResolver: () -> File,
) {
    constructor(
        context: Context,
        taskRepository: TaskRepository,
        torrentProvider: TorrentEngineManager,
        httpProvider: HttpDownloadProvider,
    ) : this(
        taskRepository = taskRepository,
        torrentProvider = torrentProvider,
        httpProvider = httpProvider,
        downloadDirResolver = { resolveAndroidDownloadDirectory(context) },
    )

    private val providers: List<DownloadProvider> = listOf(torrentProvider, httpProvider)
    private val deletingSet = ConcurrentHashMap.newKeySet<String>()
    private val taskLocks = ConcurrentHashMap<String, Mutex>()
    private val activeStreamingTarget = AtomicReference<Pair<String, Int>?>(null)

    private fun lockFor(taskId: String): Mutex =
        taskLocks.computeIfAbsent(taskId.lowercase()) { Mutex() }

    private fun providerFor(type: DownloadProviderType): DownloadProvider =
        providers.first { it.providerType == type }

    private fun providerForUri(uri: String): DownloadProvider? =
        providers.firstOrNull { it.canHandle(uri) }

    fun resolveDownloadDirectory(): File = downloadDirResolver()

    suspend fun enqueueUrl(
        rawUrl: String,
        titleHint: String? = null,
        totalBytesHint: Long = 0L,
        sequential: Boolean = true,
    ): Result<TaskStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = rawUrl.trim()
            val provider = providerForUri(cleanUrl) ?: error("不支持的链接协议（支持 magnet: 与 http/https）")

            if (provider.providerType == DownloadProviderType.TORRENT) {
                enqueueMagnet(cleanUrl, titleHint, totalBytesHint, sequential).getOrThrow()
            } else {
                enqueueHttp(cleanUrl, titleHint, totalBytesHint, sequential)
            }
        }
    }

    suspend fun enqueueMagnet(
        magnetUri: String,
        titleHint: String? = null,
        totalBytesHint: Long = 0L,
        sequential: Boolean = true,
    ): Result<TaskStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanMagnet = magnetUri.trim()
            val hash = extractInfoHash(cleanMagnet)?.lowercase()
                ?: error("无效的磁力链接，缺少 btih infoHash")
            val saveDir = resolveDownloadDirectory()
            val title = titleHint?.takeIf { it.isNotBlank() }
                ?: extractMagnetDisplayName(cleanMagnet)
                ?: hash

            lockFor(hash).withLock {
                deletingSet.remove(hash)

                val existing = taskRepository.getTask(hash)
                if (existing != null) {
                    val shouldResume = existing.status == TaskStatus.PAUSED || existing.status == TaskStatus.ERROR
                    val effectiveMagnet = existing.magnetUri.ifBlank { cleanMagnet }
                    val updated = if (shouldResume) {
                        existing.copy(
                            magnetUri = effectiveMagnet,
                            status = if (existing.isPlayable) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                            errorMessage = null,
                        ).also { taskRepository.upsertTask(it) }
                    } else if (existing.magnetUri.isBlank() && cleanMagnet.isNotBlank()) {
                        existing.copy(magnetUri = cleanMagnet).also { taskRepository.upsertTask(it) }
                    } else {
                        existing
                    }
                    if (existing.status != TaskStatus.COMPLETED) {
                        torrentProvider.startOrResume(updated, sequential)
                    }
                    return@runCatching TaskStartResult(updated, alreadyExisted = true)
                }

                val task = DownloadTask(
                    infoHash = hash,
                    title = title,
                    magnetUri = cleanMagnet,
                    savePath = saveDir.absolutePath,
                    totalBytes = totalBytesHint,
                    downloadedBytes = 0L,
                    downloadSpeedBytes = 0L,
                    uploadSpeedBytes = 0L,
                    peers = 0,
                    status = TaskStatus.PARSING,
                    providerType = DownloadProviderType.TORRENT,
                )
                taskRepository.upsertTask(task)
                torrentProvider.startOrResume(task, sequential)
                TaskStartResult(task, alreadyExisted = false)
            }
        }
    }

    suspend fun enqueueTorrentMetadata(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        sequential: Boolean,
    ): TaskStartResult = withContext(Dispatchers.IO) {
        val hash = metadata.infoHash.lowercase()
        val saveDir = resolveDownloadDirectory()
        val chosenIndices = selectedIndices.ifEmpty {
            metadata.files.filter { it.isVideo }.map { it.index }.ifEmpty {
                listOfNotNull(metadata.files.maxByOrNull { it.sizeBytes }?.index)
            }
        }

        lockFor(hash).withLock {
            deletingSet.remove(hash)
            torrentProvider.cacheMetadata(hash, metadata.torrentBytes, chosenIndices)

            val existing = taskRepository.getTask(hash)
            if (existing != null) {
                val mergedFiles = metadata.files.map { f ->
                    val prev = existing.files.firstOrNull { it.index == f.index }
                    f.copy(
                        selected = f.index in chosenIndices,
                        downloadedBytes = prev?.downloadedBytes ?: 0L,
                        playable = prev?.playable ?: false,
                    )
                }
                val selectedTotal = mergedFiles.filter { it.selected }.sumOf { it.sizeBytes }
                    .takeIf { it > 0L } ?: existing.totalBytes
                val primaryVideo = mergedFiles
                    .filter { it.selected && it.isVideo }
                    .maxByOrNull { it.sizeBytes }?.path
                    ?: existing.primaryMediaFile
                val hasIncompleteSelection = mergedFiles.any {
                    it.selected && it.sizeBytes > 0L && it.downloadedBytes < it.sizeBytes
                }

                val nextStatus = when {
                    existing.status == TaskStatus.PAUSED || existing.status == TaskStatus.ERROR -> TaskStatus.WAITING
                    existing.status == TaskStatus.COMPLETED && hasIncompleteSelection -> {
                        if (mergedFiles.any { it.selected && it.isVideo && it.playable }) {
                            TaskStatus.PLAYABLE
                        } else {
                            TaskStatus.WAITING
                        }
                    }
                    else -> existing.status
                }

                val updated = existing.copy(
                    selectedFileIndices = chosenIndices,
                    totalBytes = selectedTotal,
                    primaryMediaFile = primaryVideo,
                    files = mergedFiles,
                    status = nextStatus,
                    errorMessage = null,
                )
                taskRepository.upsertTask(updated)
                if (updated.status != TaskStatus.COMPLETED) {
                    torrentProvider.startOrResume(updated, sequential)
                }
                return@withContext TaskStartResult(updated, alreadyExisted = true)
            }

            val updatedFiles = metadata.files.map { f -> f.copy(selected = f.index in chosenIndices) }
            val selectedTotal = updatedFiles.filter { it.selected }.sumOf { it.sizeBytes }
                .takeIf { it > 0L } ?: metadata.totalBytes
            val primaryVideo = updatedFiles
                .filter { it.selected && it.isVideo }
                .maxByOrNull { it.sizeBytes }?.path
                ?: updatedFiles.firstOrNull { it.selected }?.path

            val initialTask = DownloadTask(
                infoHash = hash,
                title = metadata.title,
                magnetUri = metadata.magnetUri,
                savePath = saveDir.absolutePath,
                totalBytes = selectedTotal,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.WAITING,
                providerType = DownloadProviderType.TORRENT,
                selectedFileIndices = chosenIndices,
                primaryMediaFile = primaryVideo,
                files = updatedFiles,
            )
            taskRepository.upsertTask(initialTask)
            torrentProvider.startOrResume(initialTask, sequential)
            TaskStartResult(initialTask, alreadyExisted = false)
        }
    }

    private suspend fun enqueueHttp(
        url: String,
        titleHint: String?,
        totalBytesHint: Long,
        sequential: Boolean,
    ): TaskStartResult {
        val taskId = sha256Hex(url)
        val saveDir = resolveDownloadDirectory()
        val fileName = titleHint?.takeIf { it.isNotBlank() } ?: httpProvider.inferFileName(url)

        return lockFor(taskId).withLock {
            deletingSet.remove(taskId)

            val existing = taskRepository.getTask(taskId)
            if (existing != null) {
                val shouldResume = existing.status == TaskStatus.PAUSED || existing.status == TaskStatus.ERROR
                val updated = if (shouldResume) {
                    existing.copy(status = TaskStatus.WAITING, errorMessage = null).also {
                        taskRepository.upsertTask(it)
                    }
                } else {
                    existing
                }
                if (existing.status != TaskStatus.COMPLETED) {
                    httpProvider.startOrResume(updated, sequential)
                }
                return@withLock TaskStartResult(updated, alreadyExisted = true)
            }

            val entry = TorrentFileEntry(
                index = 0,
                path = fileName,
                sizeBytes = totalBytesHint,
                selected = true,
                isVideo = isVideoFileName(fileName),
            )
            val task = DownloadTask(
                infoHash = taskId,
                title = fileName,
                magnetUri = url,
                savePath = saveDir.absolutePath,
                totalBytes = totalBytesHint,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.WAITING,
                providerType = DownloadProviderType.HTTP,
                selectedFileIndices = listOf(0),
                primaryMediaFile = fileName,
                files = listOf(entry),
            )
            taskRepository.upsertTask(task)
            httpProvider.startOrResume(task, sequential)
            TaskStartResult(task, alreadyExisted = false)
        }
    }

    suspend fun restoreSavedTasks(sequential: Boolean) = withContext(Dispatchers.IO) {
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            val id = task.infoHash.lowercase()
            lockFor(id).withLock {
                if (id in deletingSet) return@withLock
                val current = taskRepository.getTask(id) ?: return@withLock
                if (current.status == TaskStatus.PAUSED || current.status == TaskStatus.COMPLETED || current.status == TaskStatus.ERROR) {
                    if (current.status == TaskStatus.PAUSED && current.providerType == DownloadProviderType.TORRENT) {
                        torrentProvider.markPaused(id)
                    }
                    return@withLock
                }
                val normalized = if (current.status == TaskStatus.STREAMING || current.streamingFileIndex != null) {
                    val hasPlayableFile = current.files.any { it.isVideo && it.playable }
                    current.copy(
                        status = if (hasPlayableFile) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                        streamingFileIndex = null,
                    ).also { taskRepository.upsertTask(it) }
                } else {
                    current
                }
                providerFor(normalized.providerType).startOrResume(normalized, sequential)
            }
        }
    }

    suspend fun pauseTask(taskId: String) = withContext(Dispatchers.IO) {
        val id = taskId.lowercase()
        lockFor(id).withLock {
            val task = taskRepository.getTask(id) ?: return@withLock
            providerFor(task.providerType).pause(id)
            if (id !in deletingSet && taskRepository.getTask(id) != null) {
                taskRepository.upsertTask(
                    task.copy(
                        status = TaskStatus.PAUSED,
                        downloadSpeedBytes = 0L,
                        uploadSpeedBytes = 0L,
                    ),
                )
            }
        }
    }

    suspend fun resumeTask(taskId: String, sequential: Boolean) = withContext(Dispatchers.IO) {
        val id = taskId.lowercase()
        lockFor(id).withLock {
            deletingSet.remove(id)
            val task = taskRepository.getTask(id) ?: return@withLock
            if (task.status == TaskStatus.COMPLETED) return@withLock
            val resumed = task.copy(
                status = if (task.isPlayable) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                errorMessage = null,
            )
            taskRepository.upsertTask(resumed)
            providerFor(resumed.providerType).startOrResume(resumed, sequential)
        }
    }

    suspend fun pauseAll() {
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.status != TaskStatus.COMPLETED && task.status != TaskStatus.PAUSED) {
                pauseTask(task.infoHash)
            }
        }
    }

    suspend fun resumeAll(sequential: Boolean) {
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.ERROR) {
                resumeTask(task.infoHash, sequential)
            }
        }
    }

    suspend fun deleteTask(taskId: String, deleteLocalFiles: Boolean) = withContext(Dispatchers.IO) {
        val id = taskId.lowercase()
        deletingSet += id
        val currentStreaming = activeStreamingTarget.get()
        if (currentStreaming != null && currentStreaming.first == id) {
            activeStreamingTarget.compareAndSet(currentStreaming, null)
        }
        lockFor(id).withLock {
            val task = taskRepository.getTask(id) ?: taskRepository.getTask(taskId)
            taskRepository.deleteTask(id)
            if (task != null && task.infoHash != id) {
                taskRepository.deleteTask(task.infoHash)
            }
            if (task != null) {
                providerFor(task.providerType).remove(task, deleteLocalFiles)
            }
        }
    }

    suspend fun syncTasksToDatabase() = withContext(Dispatchers.IO) {
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            val id = task.infoHash.lowercase()
            if (id in deletingSet) continue
            lockFor(id).withLock {
                if (id in deletingSet) return@withLock
                val latest = taskRepository.getTask(id) ?: return@withLock
                val streamingTarget = activeStreamingTarget.get()
                val streamingIdx = if (streamingTarget != null && streamingTarget.first == id) {
                    streamingTarget.second
                } else {
                    null
                }
                val refreshed = providerFor(latest.providerType).refreshTask(latest, streamingIdx)
                if (id in deletingSet || taskRepository.getTask(id) == null) return@withLock
                if (refreshed != latest) {
                    taskRepository.upsertTask(refreshed)
                }
            }
        }
    }

    fun markStreamingFile(taskId: String?, fileIndex: Int?) {
        if (!taskId.isNullOrBlank() && fileIndex != null) {
            activeStreamingTarget.set(taskId.lowercase() to fileIndex)
        } else {
            activeStreamingTarget.set(null)
        }
    }

    suspend fun resolveMediaFile(taskId: String, fileIndex: Int): File? {
        val task = taskRepository.getTask(taskId.lowercase()) ?: return null
        return providerFor(task.providerType).resolveMediaFile(task, fileIndex)
    }

    suspend fun getFileSize(taskId: String, fileIndex: Int): Long {
        val task = taskRepository.getTask(taskId.lowercase()) ?: return 0L
        return providerFor(task.providerType).getFileSize(task, fileIndex)
    }

    suspend fun isTaskActivelyDownloading(taskId: String): Boolean {
        val id = taskId.lowercase()
        if (id in deletingSet) return false
        val task = taskRepository.getTask(id) ?: return false
        return task.status != TaskStatus.PAUSED && task.status != TaskStatus.ERROR
    }

    suspend fun ensureRangeAvailable(
        taskId: String,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): Boolean {
        val task = taskRepository.getTask(taskId.lowercase()) ?: return false
        return providerFor(task.providerType).ensureRangeAvailable(
            task = task,
            fileIndex = fileIndex,
            startByte = startByte,
            length = length,
            isCancelled = isCancelled,
            timeoutMs = timeoutMs,
        )
    }

    suspend fun boostFileForPlayback(taskId: String, fileIndex: Int) {
        val task = taskRepository.getTask(taskId.lowercase()) ?: return
        providerFor(task.providerType).boostFileForPlayback(task, fileIndex)
    }

    companion object {
        internal fun resolveAndroidDownloadDirectory(context: Context): File {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val mgpDir = File(downloadsDir, "mgp")
            if (!mgpDir.exists()) mgpDir.mkdirs()
            return if (mgpDir.exists() && mgpDir.canWrite()) {
                mgpDir
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "mgp").apply { mkdirs() }
            }
        }
    }
}
