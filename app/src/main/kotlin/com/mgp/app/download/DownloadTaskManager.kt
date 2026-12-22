package com.mgp.app.download

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.mgp.app.data.remote.extractInfoHash
import com.mgp.app.data.remote.extractMagnetDisplayName
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.isVideoFileName
import com.mgp.app.domain.model.sha256Hex
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.torrent.ParsedTorrentMetadata
import com.mgp.app.torrent.TorrentEngineManager
import com.mgp.app.torrent.TorrentEngineRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
 * Owns deduplication, persistence, concurrency queue scheduling, playback bandwidth
 * preemption, restore, pause/resume, and race-free deletion.
 */
class DownloadTaskManager internal constructor(
    private val taskRepository: TaskRepository,
    private val torrentProvider: DownloadProvider,
    private val httpProvider: DownloadProvider,
    private val downloadDirResolver: () -> File,
    maxConcurrentDownloads: Int = DEFAULT_MAX_CONCURRENT,
    private val settingsRepository: SettingsRepository? = null,
) {
    private var appContext: Context? = null
    @Volatile
    private var storageMode: DownloadStorageMode = DownloadStorageMode.PRIVATE
    @Volatile
    private var maxConcurrentDownloads: Int = maxConcurrentDownloads.coerceAtLeast(1)

    constructor(
        context: Context,
        taskRepository: TaskRepository,
        torrentProvider: TorrentEngineRouter,
        httpProvider: HttpDownloadProvider,
        settingsRepository: SettingsRepository? = null,
    ) : this(
        taskRepository = taskRepository,
        torrentProvider = torrentProvider,
        httpProvider = httpProvider,
        downloadDirResolver = { resolveAndroidDownloadDirectory(context, DownloadStorageMode.PRIVATE) },
        settingsRepository = settingsRepository,
    ) {
        this.appContext = context.applicationContext
    }

    fun updateStorageMode(mode: DownloadStorageMode) {
        storageMode = mode
    }

    private suspend fun ensureStorageModeSynced() {
        val repo = settingsRepository ?: return
        runCatching { repo.settings.first().storageMode }.getOrNull()?.let { mode ->
            storageMode = mode
        }
    }

    private val providers: List<DownloadProvider> = listOf(torrentProvider, httpProvider)
    private val deletingSet = ConcurrentHashMap.newKeySet<String>()
    private val taskLocks = ConcurrentHashMap<String, Mutex>()
    private val activeStreamingTarget = AtomicReference<Pair<String, Int>?>(null)
    private val streamingTaskCache = AtomicReference<DownloadTask?>(null)

    private val scheduleLock = Any()
    private val dispatchedIds = LinkedHashSet<String>()
    private val queuedTasks = LinkedHashMap<String, Boolean>()
    @Volatile
    private var defaultSequential: Boolean = false
    @Volatile
    private var prioritizedPlaybackId: String? = null
    @Volatile
    private var lastPlaybackBurstMs: Long = 0L

    private val _queuedTaskIds = MutableStateFlow<Set<String>>(emptySet())
    val queuedTaskIds: StateFlow<Set<String>> = _queuedTaskIds.asStateFlow()

    private fun emitQueueLocked() {
        _queuedTaskIds.value = queuedTasks.keys.toSet()
    }

    suspend fun updateMaxConcurrentDownloads(limit: Int) {
        maxConcurrentDownloads = limit.coerceAtLeast(1)
        promoteQueuedTasks()
    }

    private fun tryAcquireActiveSlot(taskId: String, sequential: Boolean): Boolean {
        val id = taskId.lowercase()
        synchronized(scheduleLock) {
            defaultSequential = sequential
            if (id in dispatchedIds) {
                queuedTasks.remove(id)
                emitQueueLocked()
                return true
            }
            return if (dispatchedIds.size < maxConcurrentDownloads.coerceAtLeast(1)) {
                queuedTasks.remove(id)
                dispatchedIds += id
                emitQueueLocked()
                true
            } else {
                queuedTasks[id] = sequential
                emitQueueLocked()
                false
            }
        }
    }

    private suspend fun startOrQueue(task: DownloadTask, sequential: Boolean): Boolean {
        return if (tryAcquireActiveSlot(task.infoHash, sequential)) {
            providerFor(task.providerType).startOrResume(task, sequential)
            true
        } else {
            false
        }
    }

    private suspend fun promoteQueuedTasks() {
        while (true) {
            val nextEntry: Pair<String, Boolean>? = synchronized(scheduleLock) {
                if (dispatchedIds.size >= maxConcurrentDownloads.coerceAtLeast(1) || queuedTasks.isEmpty()) {
                    null
                } else {
                    val first = queuedTasks.entries.first()
                    queuedTasks.remove(first.key)
                    dispatchedIds += first.key
                    emitQueueLocked()
                    first.key to first.value
                }
            }
            val (nextId, nextSeq) = nextEntry ?: break
            var started = false
            lockFor(nextId).withLock {
                if (nextId !in deletingSet) {
                    val latest = taskRepository.getTask(nextId)
                    if (latest != null &&
                        latest.status != TaskStatus.COMPLETED &&
                        latest.status != TaskStatus.PAUSED &&
                        latest.status != TaskStatus.ERROR
                    ) {
                        providerFor(latest.providerType).startOrResume(latest, nextSeq)
                        started = true
                    }
                }
            }
            if (!started) {
                synchronized(scheduleLock) {
                    dispatchedIds.remove(nextId)
                }
            }
        }
    }

    private fun lockFor(taskId: String): Mutex =
        taskLocks.computeIfAbsent(taskId.lowercase()) { Mutex() }

    private fun providerFor(type: DownloadProviderType): DownloadProvider =
        providers.first { it.providerType == type }

    private fun providerForUri(uri: String): DownloadProvider? =
        providers.firstOrNull { it.canHandle(uri) }

    fun resolveDownloadDirectory(): File {
        val ctx = appContext
        return if (ctx != null) {
            resolveAndroidDownloadDirectory(ctx, storageMode)
        } else {
            downloadDirResolver()
        }
    }

    suspend fun enqueueUrl(
        rawUrl: String,
        titleHint: String? = null,
        totalBytesHint: Long = 0L,
        sequential: Boolean = false,
    ): Result<TaskStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            ensureStorageModeSynced()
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
        sequential: Boolean = false,
    ): Result<TaskStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            ensureStorageModeSynced()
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
                        startOrQueue(updated, sequential)
                    }
                    return@runCatching TaskStartResult(updated, alreadyExisted = true)
                }

                val initial = DownloadTask(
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
                taskRepository.upsertTask(initial)
                val finalTask = if (startOrQueue(initial, sequential)) {
                    initial
                } else {
                    initial.copy(status = TaskStatus.WAITING).also { taskRepository.upsertTask(it) }
                }
                TaskStartResult(finalTask, alreadyExisted = false)
            }
        }
    }

    suspend fun enqueueTorrentMetadata(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        sequential: Boolean,
    ): TaskStartResult = withContext(Dispatchers.IO) {
        ensureStorageModeSynced()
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
                    startOrQueue(updated, sequential)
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
            startOrQueue(initialTask, sequential)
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
                    startOrQueue(updated, sequential)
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
            startOrQueue(task, sequential)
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
                startOrQueue(normalized, sequential)
            }
        }
    }

    private suspend fun pauseTaskInternal(taskId: String) {
        val id = taskId.lowercase()
        val clearedPriority = synchronized(scheduleLock) {
            dispatchedIds.remove(id)
            queuedTasks.remove(id)
            val wasPriority = prioritizedPlaybackId == id
            if (wasPriority) {
                prioritizedPlaybackId = null
                lastPlaybackBurstMs = 0L
            }
            emitQueueLocked()
            wasPriority
        }
        if (clearedPriority) {
            notifyProvidersPlaybackPriority(null, yieldBackground = false)
        }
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

    suspend fun pauseTask(taskId: String) = withContext(Dispatchers.IO) {
        pauseTaskInternal(taskId)
        promoteQueuedTasks()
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
            startOrQueue(resumed, sequential)
        }
    }

    suspend fun pauseTasks(taskIds: Collection<String>) = withContext(Dispatchers.IO) {
        for (taskId in taskIds) {
            val task = taskRepository.getTask(taskId.lowercase()) ?: continue
            if (task.status != TaskStatus.COMPLETED && task.status != TaskStatus.PAUSED) {
                pauseTaskInternal(task.infoHash)
            }
        }
        promoteQueuedTasks()
    }

    suspend fun resumeTasks(taskIds: Collection<String>, sequential: Boolean) = withContext(Dispatchers.IO) {
        for (taskId in taskIds) {
            val task = taskRepository.getTask(taskId.lowercase()) ?: continue
            if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.ERROR) {
                resumeTask(task.infoHash, sequential)
            }
        }
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        synchronized(scheduleLock) {
            prioritizedPlaybackId = null
            lastPlaybackBurstMs = 0L
            queuedTasks.clear()
            dispatchedIds.clear()
            emitQueueLocked()
        }
        notifyProvidersPlaybackPriority(null, yieldBackground = false)
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.status != TaskStatus.COMPLETED && task.status != TaskStatus.PAUSED) {
                pauseTaskInternal(task.infoHash)
            }
        }
    }

    suspend fun resumeAll(sequential: Boolean) = withContext(Dispatchers.IO) {
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.ERROR) {
                resumeTask(task.infoHash, sequential)
            }
        }
    }

    suspend fun deleteTask(taskId: String, deleteLocalFiles: Boolean) = withContext(Dispatchers.IO) {
        deleteTaskInternal(taskId, deleteLocalFiles)
        promoteQueuedTasks()
    }

    suspend fun deleteTasks(taskIds: Collection<String>, deleteLocalFiles: Boolean) = withContext(Dispatchers.IO) {
        for (taskId in taskIds) {
            deleteTaskInternal(taskId, deleteLocalFiles)
        }
        promoteQueuedTasks()
    }

    suspend fun clearCompletedTasks(deleteLocalFiles: Boolean): Int = withContext(Dispatchers.IO) {
        val completed = taskRepository.getAllTasks().filter { it.status == TaskStatus.COMPLETED }
        for (task in completed) {
            deleteTaskInternal(task.infoHash, deleteLocalFiles)
        }
        promoteQueuedTasks()
        completed.size
    }

    private suspend fun deleteTaskInternal(taskId: String, deleteLocalFiles: Boolean) {
        val id = taskId.lowercase()
        deletingSet += id
        val clearedPriority = synchronized(scheduleLock) {
            dispatchedIds.remove(id)
            queuedTasks.remove(id)
            val wasPriority = prioritizedPlaybackId == id
            if (wasPriority) {
                prioritizedPlaybackId = null
                lastPlaybackBurstMs = 0L
            }
            emitQueueLocked()
            wasPriority
        }
        if (clearedPriority) {
            notifyProvidersPlaybackPriority(null, yieldBackground = false)
        }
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
        val taskIdsInRepo = HashSet<String>(tasks.size)
        for (task in tasks) {
            val id = task.infoHash.lowercase()
            taskIdsInRepo += id
            if (id in deletingSet) continue
            val isQueued = synchronized(scheduleLock) { id in queuedTasks }
            if (isQueued) continue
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
                if (refreshed.status == TaskStatus.COMPLETED ||
                    refreshed.status == TaskStatus.ERROR ||
                    refreshed.status == TaskStatus.PAUSED
                ) {
                    val clearedPriority = synchronized(scheduleLock) {
                        dispatchedIds.remove(id)
                        queuedTasks.remove(id)
                        val wasPriority = prioritizedPlaybackId == id
                        if (wasPriority) {
                            prioritizedPlaybackId = null
                            lastPlaybackBurstMs = 0L
                        }
                        emitQueueLocked()
                        wasPriority
                    }
                    if (clearedPriority) {
                        notifyProvidersPlaybackPriority(null, yieldBackground = false)
                    }
                }
            }
        }
        val prioritySnapshot: Pair<String?, Boolean> = synchronized(scheduleLock) {
            dispatchedIds.retainAll(taskIdsInRepo)
            queuedTasks.keys.retainAll(taskIdsInRepo)
            val activePriority = prioritizedPlaybackId?.takeIf { it in taskIdsInRepo }
            if (activePriority == null) {
                prioritizedPlaybackId = null
                lastPlaybackBurstMs = 0L
            }
            emitQueueLocked()
            val yieldBg = activePriority != null &&
                (System.currentTimeMillis() - lastPlaybackBurstMs) < PLAYBACK_BURST_GRACE_MS
            activePriority to yieldBg
        }
        notifyProvidersPlaybackPriority(prioritySnapshot.first, prioritySnapshot.second)
        promoteQueuedTasks()
    }

    fun markStreamingFile(taskId: String?, fileIndex: Int?) {
        if (!taskId.isNullOrBlank() && fileIndex != null) {
            val normalized = taskId.lowercase()
            activeStreamingTarget.set(normalized to fileIndex)
            val cached = streamingTaskCache.get()
            if (cached != null && !cached.infoHash.equals(normalized, ignoreCase = true)) {
                streamingTaskCache.set(null)
            }
        } else {
            activeStreamingTarget.set(null)
            streamingTaskCache.set(null)
        }
    }

    private suspend fun getTaskFast(taskId: String): DownloadTask? {
        val normalized = taskId.lowercase()
        val cached = streamingTaskCache.get()
        if (cached != null && cached.infoHash.equals(normalized, ignoreCase = true)) {
            return cached
        }
        return taskRepository.getTask(normalized)?.also { fetched ->
            if (activeStreamingTarget.get()?.first == normalized) {
                streamingTaskCache.set(fetched)
            }
        }
    }

    suspend fun resolveMediaFile(taskId: String, fileIndex: Int): File? {
        val task = getTaskFast(taskId) ?: return null
        return providerFor(task.providerType).resolveMediaFile(task, fileIndex)
    }

    /**
     * Returns the on-disk [File] only when the target file is verified fully downloaded
     * (never for sparse/in-progress BitTorrent files, which must still be streamed).
     */
    suspend fun resolveCompletedLocalFile(task: DownloadTask, targetFile: TorrentFileEntry): File? {
        val fileFullyDownloaded = task.status == TaskStatus.COMPLETED ||
            (targetFile.sizeBytes > 0L && targetFile.downloadedBytes >= targetFile.sizeBytes) ||
            (task.providerType == DownloadProviderType.HTTP &&
                task.totalBytes > 0L &&
                targetFile.downloadedBytes >= task.totalBytes)
        if (!fileFullyDownloaded) return null

        val candidate = resolveMediaFile(task.infoHash, targetFile.index)
            ?: providerFor(task.providerType).resolveMediaFile(task, targetFile.index)
            ?: return null
        if (!candidate.exists() || !candidate.isFile) return null
        val expectedSize = targetFile.sizeBytes
        return if (expectedSize > 0L) {
            candidate.takeIf { it.length() >= expectedSize }
        } else {
            candidate.takeIf { it.length() > 0L }
        }
    }

    suspend fun getFileSize(taskId: String, fileIndex: Int): Long {
        val task = getTaskFast(taskId) ?: return 0L
        return providerFor(task.providerType).getFileSize(task, fileIndex)
    }

    suspend fun isTaskActivelyDownloading(taskId: String): Boolean {
        val id = taskId.lowercase()
        if (id in deletingSet) return false
        val task = getTaskFast(id) ?: return false
        return task.status != TaskStatus.PAUSED && task.status != TaskStatus.ERROR
    }

    suspend fun isRangeLocallyReady(
        taskId: String,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean {
        val task = getTaskFast(taskId) ?: return false
        return providerFor(task.providerType).isRangeLocallyReady(task, fileIndex, startByte, length)
    }

    suspend fun supportsDirectRangeRead(taskId: String): Boolean {
        val task = getTaskFast(taskId) ?: return false
        return providerFor(task.providerType).supportsDirectRangeRead()
    }

    suspend fun readRange(
        taskId: String,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): ByteArray? {
        val task = getTaskFast(taskId) ?: return null
        val id = task.infoHash.lowercase()
        val isPrioritized = prioritizedPlaybackId == id
        if (isPrioritized) {
            lastPlaybackBurstMs = System.currentTimeMillis()
        }
        val waitStartMs = System.currentTimeMillis()
        val bytes = providerFor(task.providerType).readRange(
            task = task,
            fileIndex = fileIndex,
            startByte = startByte,
            length = length,
            isCancelled = isCancelled,
            timeoutMs = timeoutMs,
        )
        if (isPrioritized && (System.currentTimeMillis() - waitStartMs) >= 100L) {
            lastPlaybackBurstMs = System.currentTimeMillis()
            notifyProvidersPlaybackPriority(id, yieldBackground = true)
        }
        return bytes
    }

    suspend fun rebindActiveTorrentTasks(sequential: Boolean) = withContext(Dispatchers.IO) {
        defaultSequential = sequential
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.providerType != DownloadProviderType.TORRENT) continue
            if (task.status == TaskStatus.COMPLETED || task.status == TaskStatus.PAUSED) continue
            val id = task.infoHash.lowercase()
            if (id in deletingSet) continue
            val isQueued = synchronized(scheduleLock) { id in queuedTasks }
            if (isQueued) continue
            lockFor(id).withLock {
                val latest = taskRepository.getTask(id) ?: return@withLock
                if (latest.status != TaskStatus.COMPLETED && latest.status != TaskStatus.PAUSED) {
                    providerFor(DownloadProviderType.TORRENT).startOrResume(latest, sequential)
                }
            }
        }
    }

    suspend fun getTaskSnapshotForStreaming(taskId: String): DownloadTask? =
        getTaskFast(taskId)

    suspend fun updateTaskCloudMirror(taskId: String, mirrorUrl: String?) = withContext(Dispatchers.IO) {
        val id = taskId.lowercase()
        val normalized = mirrorUrl?.trim()?.takeIf {
            val lower = it.lowercase()
            lower.startsWith("https://") || lower.startsWith("http://")
        }
        lockFor(id).withLock {
            val existing = taskRepository.getTask(id) ?: return@withLock
            val updated = existing.copy(cloudMirrorUrl = normalized)
            taskRepository.upsertTask(updated)
            val cached = streamingTaskCache.get()
            if (cached != null && cached.infoHash.equals(id, ignoreCase = true)) {
                streamingTaskCache.set(updated)
            }
            when (torrentProvider) {
                is TorrentEngineRouter -> torrentProvider.updateTaskCloudMirror(id, normalized)
                is TorrentEngineManager -> torrentProvider.updateTaskCloudMirror(id, normalized)
            }
        }
    }

    suspend fun ensureRangeAvailable(
        taskId: String,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): Boolean {
        val task = getTaskFast(taskId) ?: return false
        val id = task.infoHash.lowercase()
        val isPrioritized = prioritizedPlaybackId == id
        if (isPrioritized) {
            lastPlaybackBurstMs = System.currentTimeMillis()
        }
        val waitStartMs = System.currentTimeMillis()
        val ready = providerFor(task.providerType).ensureRangeAvailable(
            task = task,
            fileIndex = fileIndex,
            startByte = startByte,
            length = length,
            isCancelled = isCancelled,
            timeoutMs = timeoutMs,
        )
        if (isPrioritized && (System.currentTimeMillis() - waitStartMs) >= 100L) {
            lastPlaybackBurstMs = System.currentTimeMillis()
            notifyProvidersPlaybackPriority(id, yieldBackground = true)
        }
        return ready
    }

    suspend fun boostFileForPlayback(taskId: String, fileIndex: Int) {
        val task = taskRepository.getTask(taskId.lowercase()) ?: return
        providerFor(task.providerType).boostFileForPlayback(task, fileIndex)
    }

    private fun notifyProvidersPlaybackPriority(taskId: String?, yieldBackground: Boolean) {
        providers.forEach { provider ->
            provider.setPlaybackPriorityTask(taskId, yieldBackground)
        }
    }

    /**
     * Grants top scheduling, connection, and burst bandwidth priority to [taskId] during external
     * playback WITHOUT pausing other actively running downloads. Queued or paused targets start
     * immediately, while background tasks keep downloading with reduced connection/burst share.
     */
    suspend fun preparePlaybackPriority(
        taskId: String,
        fileIndex: Int,
        sequential: Boolean = defaultSequential,
    ) = withContext(Dispatchers.IO) {
        val id = taskId.lowercase()
        val needStartTarget: Boolean
        synchronized(scheduleLock) {
            defaultSequential = sequential
            needStartTarget = id !in dispatchedIds
            queuedTasks.remove(id)
            dispatchedIds += id
            prioritizedPlaybackId = id
            lastPlaybackBurstMs = System.currentTimeMillis()
            emitQueueLocked()
        }

        notifyProvidersPlaybackPriority(id, yieldBackground = true)

        lockFor(id).withLock {
            val current = taskRepository.getTask(id) ?: return@withLock
            val activeTask = when {
                current.status == TaskStatus.COMPLETED -> current
                current.status == TaskStatus.PAUSED || current.status == TaskStatus.ERROR -> {
                    val resumed = current.copy(
                        status = if (current.isPlayable) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                        errorMessage = null,
                    )
                    taskRepository.upsertTask(resumed)
                    providerFor(resumed.providerType).startOrResume(resumed, sequential)
                    resumed
                }
                needStartTarget -> {
                    providerFor(current.providerType).startOrResume(current, sequential)
                    current
                }
                else -> current
            }
            if (activeTask.status != TaskStatus.COMPLETED) {
                providerFor(activeTask.providerType).boostFileForPlayback(activeTask, fileIndex)
            }
        }
    }

    suspend fun clearPlaybackPriority() = withContext(Dispatchers.IO) {
        synchronized(scheduleLock) {
            prioritizedPlaybackId = null
            lastPlaybackBurstMs = 0L
        }
        notifyProvidersPlaybackPriority(null, yieldBackground = false)
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT = 5
        private const val PLAYBACK_BURST_GRACE_MS = 3_000L

        fun hasPublicStorageAccess(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) == PackageManager.PERMISSION_GRANTED
            }

        internal fun resolveAndroidDownloadDirectory(
            context: Context,
            mode: DownloadStorageMode = DownloadStorageMode.PRIVATE,
        ): File = when (mode) {
            DownloadStorageMode.PRIVATE ->
                File(context.filesDir, "downloads").apply { mkdirs() }
            DownloadStorageMode.PUBLIC_DOWNLOAD -> {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val mgpDir = File(downloadsDir, "mgp")
                if (!mgpDir.exists()) mgpDir.mkdirs()
                if (mgpDir.exists() && mgpDir.canWrite()) {
                    mgpDir
                } else {
                    File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "mgp").apply { mkdirs() }
                }
            }
        }
    }
}
