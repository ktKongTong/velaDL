package dev.koft.veladl.desktop.download

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.extractInfoHash
import dev.koft.veladl.domain.model.extractMagnetDisplayName
import dev.koft.veladl.domain.model.isVideoFileName
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.download.DownloadTaskController
import dev.koft.veladl.download.TaskStartResult
import dev.koft.veladl.engine.DownloadSpec
import dev.koft.veladl.engine.EngineId
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.StreamUrlProvider
import dev.koft.veladl.engine.TaskPrioritySchedulable
import dev.koft.veladl.engine.TaskStorageLayout
import dev.koft.veladl.engine.TorrentCapability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Desktop download orchestrator sharing [TaskRepository], [EngineRegistry], and
 * [DownloadTask] domain models with Android.
 */
class DesktopTaskManager(
    private val taskRepository: TaskRepository,
    private val engineRegistry: EngineRegistry,
    private val downloadDirProvider: () -> File,
) : DownloadTaskController {
    private val mutex = Mutex()
    private val deletedHashes = ConcurrentHashMap.newKeySet<String>()
    private val pausedByUserHashes = ConcurrentHashMap.newKeySet<String>()
    private var pollJob: Job? = null
    private val _queuedTaskIds = MutableStateFlow<Set<String>>(emptySet())
    override val queuedTaskIds: StateFlow<Set<String>> = _queuedTaskIds.asStateFlow()
    private val _streamingFile = MutableStateFlow<Pair<String, Int>?>(null)
    val streamingFile = _streamingFile.asStateFlow()

    val tasks: Flow<List<DownloadTask>> = taskRepository.observeTasks()

    fun startPolling(scope: CoroutineScope) {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch(Dispatchers.IO) {
            restoreActiveTasks()
            while (isActive) {
                runCatching { refreshAll() }
                delay(1000L)
            }
        }
    }

    suspend fun stopPolling() {
        val job = pollJob
        pollJob = null
        job?.cancelAndJoin()
    }

    private suspend fun restoreActiveTasks() {
        val all = taskRepository.getAllTasks()
        all.filter { it.status == TaskStatus.DOWNLOADING || it.status == TaskStatus.WAITING || it.status == TaskStatus.PARSING }
            .forEach { task ->
                val hash = task.infoHash.lowercase()
                if (hash in deletedHashes || hash in pausedByUserHashes) return@forEach
                val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily) ?: return@forEach
                runCatching { engine.startOrResume(task, sequential = false) }
            }
    }

    suspend fun addMagnet(
        magnetUri: String,
        titleHint: String? = null,
        totalBytesHint: Long = 0L,
        sequential: Boolean = false,
    ): Result<DownloadTask> = runCatching {
        val trimmed = magnetUri.trim()
        val infoHash = extractInfoHash(trimmed)?.lowercase()
            ?: throw IllegalArgumentException("无效的磁力链接，未找到 infoHash")
        mutex.withLock {
            deletedHashes.remove(infoHash)
            pausedByUserHashes.remove(infoHash)
            val existing = taskRepository.getTask(infoHash)
            val engine = if (existing != null) {
                engineRegistry.resolveForTask(existing.engineId, existing.protocolFamily)
                    ?: throw IllegalStateException("任务绑定的下载引擎 '${existing.engineId}' 不可用")
            } else {
                engineRegistry.defaultEngineFor(ProtocolFamily.TORRENT)
                    ?: throw IllegalStateException("没有可用的 BT 下载引擎")
            }
            val saveDir = existing?.savePath?.takeIf { it.isNotBlank() }?.let(::File)
                ?: downloadDirProvider().apply { mkdirs() }
            val task = existing?.copy(status = TaskStatus.WAITING, errorMessage = null) ?: DownloadTask(
                infoHash = infoHash,
                title = titleHint?.takeIf { it.isNotBlank() }
                    ?: extractMagnetDisplayName(trimmed)
                    ?: infoHash,
                magnetUri = trimmed,
                savePath = saveDir.absolutePath,
                totalBytes = totalBytesHint,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.PARSING,
                protocolFamily = ProtocolFamily.TORRENT,
                engineId = engine.descriptor.id.value,
                createdAtEpochMs = System.currentTimeMillis(),
            )
            taskRepository.upsertTask(task)
            engine.startOrResume(task, sequential = sequential)
            task
        }
    }

    suspend fun addTorrentMetadata(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int> = emptyList(),
        sequential: Boolean = false,
    ): Result<DownloadTask> = runCatching {
        val infoHash = metadata.infoHash.lowercase()
        mutex.withLock {
            deletedHashes.remove(infoHash)
            pausedByUserHashes.remove(infoHash)
            val existing = taskRepository.getTask(infoHash)
            val engine = if (existing != null) {
                engineRegistry.resolveForTask(existing.engineId, existing.protocolFamily)
                    ?: throw IllegalStateException("任务绑定的下载引擎 '${existing.engineId}' 不可用")
            } else {
                engineRegistry.defaultEngineFor(ProtocolFamily.TORRENT)
                    ?: throw IllegalStateException("没有可用的 BT 下载引擎")
            }
            val saveDir = existing?.savePath?.takeIf { it.isNotBlank() }?.let(::File)
                ?: downloadDirProvider().apply { mkdirs() }
            val indices = selectedIndices
                .ifEmpty { existing?.selectedFileIndices.orEmpty() }
                .ifEmpty { metadata.files.map { it.index } }
            val primaryVideo = metadata.files
                .filter { it.index in indices && isVideoFileName(it.path) }
                .maxByOrNull { it.sizeBytes }
                ?.path
                ?: existing?.primaryMediaFile
            val totalSelected = metadata.files.filter { it.index in indices }.sumOf { it.sizeBytes }.ifZero(metadata.totalBytes)
            val task = if (existing != null) {
                existing.copy(
                    title = metadata.title.ifBlank { existing.title },
                    totalBytes = totalSelected.ifZero(existing.totalBytes),
                    status = TaskStatus.WAITING,
                    selectedFileIndices = indices,
                    primaryMediaFile = primaryVideo,
                    files = metadata.files.ifEmpty { existing.files },
                    errorMessage = null,
                )
            } else {
                DownloadTask(
                    infoHash = infoHash,
                    title = metadata.title.ifBlank { infoHash },
                    magnetUri = "magnet:?xt=urn:btih:$infoHash",
                    savePath = saveDir.absolutePath,
                    totalBytes = totalSelected,
                    downloadedBytes = 0L,
                    downloadSpeedBytes = 0L,
                    uploadSpeedBytes = 0L,
                    peers = 0,
                    status = TaskStatus.WAITING,
                    protocolFamily = ProtocolFamily.TORRENT,
                    engineId = engine.descriptor.id.value,
                    selectedFileIndices = indices,
                    primaryMediaFile = primaryVideo,
                    files = metadata.files,
                    createdAtEpochMs = System.currentTimeMillis(),
                )
            }
            (engine as? TorrentCapability)?.cacheMetadata(infoHash, metadata.torrentBytes, indices)
            taskRepository.upsertTask(task)
            engine.startOrResume(task, sequential = sequential)
            task
        }
    }

    suspend fun parseTorrentFile(file: File): Result<ParsedTorrentMetadata> = withContext(Dispatchers.IO) {
        val cap = engineRegistry.defaultTorrentCapability()
            ?: return@withContext Result.failure(IllegalStateException("没有可用的种子解析引擎"))
        val bytes = runCatching { file.readBytes() }
            .getOrElse { return@withContext Result.failure(it) }
        cap.parseTorrentBytes(bytes)
    }

    override suspend fun enqueue(spec: DownloadSpec): Result<TaskStartResult> = runCatching {
        when (spec) {
            is DownloadSpec.Magnet -> {
                val hash = extractInfoHash(spec.uri)?.lowercase()
                val existed = hash != null && taskRepository.getTask(hash) != null
                val task = addMagnet(
                    magnetUri = spec.uri,
                    titleHint = spec.titleHint,
                    totalBytesHint = spec.totalBytesHint,
                    sequential = spec.sequential,
                ).getOrThrow()
                val withMedia = if (spec.mediaInfo != null && task.mediaInfo == null) {
                    task.copy(mediaInfo = spec.mediaInfo).also { taskRepository.upsertTask(it) }
                } else {
                    task
                }
                TaskStartResult(task = withMedia, alreadyExisted = existed)
            }
            is DownloadSpec.Torrent -> enqueueTorrentMetadata(
                metadata = spec.metadata,
                selectedIndices = spec.selectedIndices,
                sequential = spec.sequential,
                mediaInfo = spec.mediaInfo,
            )
            is DownloadSpec.Http -> {
                throw UnsupportedOperationException("桌面端暂未接入 HTTP 直链下载引擎")
            }
        }
    }

    override suspend fun enqueueTorrentMetadata(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        sequential: Boolean,
        mediaInfo: MediaInfo?,
    ): TaskStartResult {
        val hash = metadata.infoHash.lowercase()
        val existed = taskRepository.getTask(hash) != null
        val task = addTorrentMetadata(metadata, selectedIndices, sequential).getOrThrow()
        val withMedia = if (mediaInfo != null && task.mediaInfo == null) {
            task.copy(mediaInfo = mediaInfo).also { taskRepository.upsertTask(it) }
        } else {
            task
        }
        return TaskStartResult(task = withMedia, alreadyExisted = existed)
    }

    override fun updateStorageMode(mode: DownloadStorageMode) = Unit

    override suspend fun updateMaxConcurrentDownloads(limit: Int) = Unit

    override suspend fun pauseTask(taskId: String) {
        val hash = taskId.lowercase()
        mutex.withLock {
            val task = taskRepository.getTask(hash) ?: return
            pausedByUserHashes.add(hash)
            val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
            engine?.pause(hash)
            taskRepository.upsertTask(
                task.copy(
                    status = TaskStatus.PAUSED,
                    downloadSpeedBytes = 0L,
                    uploadSpeedBytes = 0L,
                    peers = 0,
                ),
            )
        }
    }

    override suspend fun resumeTask(taskId: String, sequential: Boolean) {
        val hash = taskId.lowercase()
        mutex.withLock {
            val task = taskRepository.getTask(hash) ?: return
            pausedByUserHashes.remove(hash)
            deletedHashes.remove(hash)
            val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily) ?: return
            engine.startOrResume(task, sequential = sequential)
            taskRepository.upsertTask(task.copy(status = TaskStatus.WAITING, errorMessage = null))
        }
    }

    suspend fun resumeTask(infoHash: String) = resumeTask(infoHash, sequential = false)

    override suspend fun pauseTasks(taskIds: Collection<String>) {
        taskIds.forEach { pauseTask(it) }
    }

    override suspend fun resumeTasks(taskIds: Collection<String>, sequential: Boolean) {
        taskIds.forEach { resumeTask(it, sequential) }
    }

    override suspend fun pauseAll() {
        taskRepository.getAllTasks()
            .filter { it.status != TaskStatus.COMPLETED && it.status != TaskStatus.PAUSED }
            .forEach { pauseTask(it.infoHash) }
    }

    override suspend fun resumeAll(sequential: Boolean) {
        taskRepository.getAllTasks()
            .filter { it.status == TaskStatus.PAUSED || it.status == TaskStatus.ERROR }
            .forEach { resumeTask(it.infoHash, sequential) }
    }

    override suspend fun deleteTask(taskId: String, deleteLocalFiles: Boolean) {
        val hash = taskId.lowercase()
        mutex.withLock {
            deletedHashes.add(hash)
            pausedByUserHashes.remove(hash)
            val task = taskRepository.getTask(hash)
            if (task != null) {
                val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
                engine?.remove(task, deleteLocalFiles)
            }
            if (_streamingFile.value?.first.equals(hash, ignoreCase = true)) {
                _streamingFile.value = null
            }
            taskRepository.deleteTask(hash)
        }
    }

    override suspend fun deleteTasks(taskIds: Collection<String>, deleteLocalFiles: Boolean) {
        taskIds.forEach { deleteTask(it, deleteLocalFiles) }
    }

    override suspend fun clearCompletedTasks(deleteLocalFiles: Boolean): Int {
        val completed = taskRepository.getAllTasks().filter { it.status == TaskStatus.COMPLETED }
        completed.forEach { deleteTask(it.infoHash, deleteLocalFiles) }
        return completed.size
    }

    override suspend fun updateTaskSelectedFiles(
        infoHash: String,
        selectedIndices: List<Int>,
        sequential: Boolean,
    ): Result<DownloadTask> = runCatching {
        val hash = infoHash.lowercase()
        updateSelectedFiles(hash, selectedIndices)
        taskRepository.getTask(hash) ?: error("任务不存在")
    }

    override suspend fun updateTaskMediaInfo(
        infoHash: String,
        mediaInfo: MediaInfo?,
        overwriteExisting: Boolean,
    ): DownloadTask? {
        val hash = infoHash.lowercase()
        return mutex.withLock {
            if (hash in deletedHashes) return@withLock null
            val latest = taskRepository.getTask(hash) ?: return@withLock null
            if (!overwriteExisting && latest.mediaInfo != null) return@withLock latest
            if (latest.mediaInfo == mediaInfo) return@withLock latest
            latest.copy(mediaInfo = mediaInfo).also { taskRepository.upsertTask(it) }
        }
    }

    override suspend fun resolveCompletedLocalFile(task: DownloadTask, targetFile: TorrentFileEntry): File? =
        if (task.status == TaskStatus.COMPLETED || targetFile.progress >= 0.999f) {
            resolveMediaFile(task, targetFile.index)?.takeIf { it.isFile }
        } else {
            null
        }

    override fun resolveDirectStreamUrl(task: DownloadTask, fileIndex: Int): String? =
        (engineRegistry.resolveForTask(task.engineId, task.protocolFamily) as? StreamUrlProvider)
            ?.localStreamUrl(task, fileIndex)
            ?.takeIf { it.isNotBlank() }

    override suspend fun preparePlaybackPriority(taskId: String, fileIndex: Int, sequential: Boolean) {
        val hash = taskId.lowercase()
        val task = mutex.withLock {
            val existing = taskRepository.getTask(hash) ?: return
            if (existing.status == TaskStatus.PAUSED || existing.status == TaskStatus.ERROR) {
                pausedByUserHashes.remove(hash)
                deletedHashes.remove(hash)
                existing.copy(status = TaskStatus.WAITING, errorMessage = null).also {
                    taskRepository.upsertTask(it)
                }
            } else {
                existing
            }
        }
        if (task.status != TaskStatus.COMPLETED) {
            val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
            if (engine != null) {
                runCatching { engine.startOrResume(task, sequential = sequential) }
            }
        }
        markStreamingFile(hash, fileIndex)
    }

    override suspend fun clearPlaybackPriority() {
        markStreamingFile(null, null)
    }

    suspend fun updateSelectedFiles(infoHash: String, selectedIndices: List<Int>) {
        val hash = infoHash.lowercase()
        mutex.withLock {
            val task = taskRepository.getTask(hash) ?: return
            val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
            (engine as? TorrentCapability)?.updateSelectedFiles(task, selectedIndices)
            taskRepository.upsertTask(task.copy(selectedFileIndices = selectedIndices))
        }
    }

    suspend fun getFileSize(infoHash: String, fileIndex: Int): Long {
        val task = taskRepository.getTask(infoHash) ?: return 0L
        val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
        return engine?.getFileSize(task, fileIndex)
            ?: task.files.firstOrNull { it.index == fileIndex }?.sizeBytes
            ?: 0L
    }

    suspend fun readRange(
        infoHash: String,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 20_000L,
    ): ByteArray? {
        val task = taskRepository.getTask(infoHash) ?: return null
        val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
        val rangeReadable = engine as? RangeReadable ?: return null
        return rangeReadable.readRange(task, fileIndex, startByte, length, isCancelled, timeoutMs)
    }

    fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
        engine?.resolveMediaFile(task, fileIndex)?.let { return it }
        val entry = task.files.firstOrNull { it.index == fileIndex } ?: return null
        val root = task.savePath.takeIf { it.isNotBlank() }?.let(::File) ?: downloadDirProvider()
        return TaskStorageLayout.resolveTaskFile(
            downloadRoot = root,
            infoHash = task.infoHash,
            recordedSavePath = task.savePath,
            relativePaths = listOf(entry.path),
        )
    }

    suspend fun markStreamingFile(infoHash: String?, fileIndex: Int?) {
        _streamingFile.value = if (infoHash != null && fileIndex != null) infoHash.lowercase() to fileIndex else null
        if (infoHash != null) {
            val task = taskRepository.getTask(infoHash.lowercase()) ?: return
            val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily)
            (engine as? TaskPrioritySchedulable)?.setPriorityTask(infoHash.lowercase(), throttleBackground = true)
        } else {
            engineRegistry.allEngines().forEach { engine ->
                (engine as? TaskPrioritySchedulable)?.setPriorityTask(null, throttleBackground = false)
            }
        }
    }

    internal suspend fun refreshAll() {
        val snapshot = taskRepository.getAllTasks()
        val activeStream = _streamingFile.value
        for (task in snapshot) {
            val hash = task.infoHash.lowercase()
            if (hash in deletedHashes) continue
            if (task.status == TaskStatus.COMPLETED && task.downloadSpeedBytes == 0L) continue
            val engine = engineRegistry.resolveForTask(task.engineId, task.protocolFamily) ?: continue
            val streamIdx = if (activeStream?.first.equals(hash, ignoreCase = true)) {
                activeStream?.second
            } else {
                null
            }
            val refreshed = engine.refreshTask(task, streamIdx)
            mutex.withLock {
                if (hash in deletedHashes) return@withLock
                val latest = taskRepository.getTask(hash) ?: return@withLock
                val merged = if (hash in pausedByUserHashes || latest.status == TaskStatus.PAUSED) {
                    refreshed.copy(
                        status = TaskStatus.PAUSED,
                        downloadSpeedBytes = 0L,
                        uploadSpeedBytes = 0L,
                        peers = 0,
                        selectedFileIndices = latest.selectedFileIndices,
                    )
                } else {
                    refreshed.copy(selectedFileIndices = latest.selectedFileIndices)
                }
                if (merged != latest) {
                    taskRepository.upsertTask(merged)
                }
            }
        }
    }

    private fun Long.ifZero(fallback: Long): Long = if (this == 0L) fallback else this

    companion object {
        val DEFAULT_ENGINE_ID: String = EngineId.LIBTORRENT_VALUE
    }
}
