package dev.koft.veladl.download

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import dev.koft.veladl.domain.model.extractInfoHash
import dev.koft.veladl.domain.model.extractMagnetDisplayName
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.isAutoSelectableSubtitle
import dev.koft.veladl.domain.model.isVideoFileName
import dev.koft.veladl.domain.model.sha256Hex
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.engine.CompanionFileSupport
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.DownloadSpec
import dev.koft.veladl.engine.EngineCapability
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.StreamUrlProvider
import dev.koft.veladl.engine.TaskPrioritySchedulable
import dev.koft.veladl.engine.TorrentCapability
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.engine.resolveAndroidDownloadDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

data class CellularLimitPauseResult(
    val pausedTasks: List<DownloadTask>,
    val unknownSizeTaskIds: Set<String>,
)

internal val ACTIVE_DOWNLOAD_STATUSES: Set<TaskStatus> = setOf(
    TaskStatus.PARSING,
    TaskStatus.WAITING,
    TaskStatus.DOWNLOADING,
    TaskStatus.PLAYABLE,
    TaskStatus.STREAMING,
)

internal fun remainingDownloadBytes(task: DownloadTask): Long =
    (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)

/**
 * Business-layer orchestrator for all download tasks regardless of engine backend
 * (registered in [EngineRegistry]: `libtorrent4j`, `OkHttp`, or future engines).
 *
 * Owns deduplication, sticky task-to-engine binding, persistence, concurrency queue scheduling,
 * playback bandwidth preemption, restore, pause/resume, and race-free deletion.
 */
@OptIn(ExperimentalAtomicApi::class)
class DownloadTaskManager internal constructor(
    private val taskRepository: TaskRepository,
    private val engineRegistry: EngineRegistry,
    private val downloadDirResolver: () -> File,
    maxConcurrentDownloads: Int = DEFAULT_MAX_CONCURRENT,
    private val settingsRepository: SettingsRepository? = null,
) : DownloadTaskController {
    private var appContext: Context? = null
    @Volatile
    private var storageMode: DownloadStorageMode = DownloadStorageMode.PRIVATE
    @Volatile
    private var maxConcurrentDownloads: Int = maxConcurrentDownloads.coerceAtLeast(1)

    constructor(
        context: Context,
        taskRepository: TaskRepository,
        engineRegistry: EngineRegistry,
        settingsRepository: SettingsRepository? = null,
    ) : this(
        taskRepository = taskRepository,
        engineRegistry = engineRegistry,
        downloadDirResolver = { resolveAndroidDownloadDirectory(context, DownloadStorageMode.PRIVATE) },
        settingsRepository = settingsRepository,
    ) {
        this.appContext = context.applicationContext
    }

    internal constructor(
        taskRepository: TaskRepository,
        torrentEngine: DownloadEngine,
        httpEngine: DownloadEngine,
        downloadDirResolver: () -> File,
        maxConcurrentDownloads: Int = DEFAULT_MAX_CONCURRENT,
        settingsRepository: SettingsRepository? = null,
    ) : this(
        taskRepository = taskRepository,
        engineRegistry = EngineRegistry(
            initialDefaultTorrentEngineId = torrentEngine.descriptor.id.value,
            initialDefaultHttpEngineId = httpEngine.descriptor.id.value,
        ).apply {
            register(torrentEngine)
            register(httpEngine)
        },
        downloadDirResolver = downloadDirResolver,
        maxConcurrentDownloads = maxConcurrentDownloads,
        settingsRepository = settingsRepository,
    )

    override fun updateStorageMode(mode: DownloadStorageMode) {
        storageMode = mode
    }

    private suspend fun ensureStorageModeSynced() {
        val repo = settingsRepository ?: return
        runCatching { repo.settings.first().storageMode }.getOrNull()?.let { mode ->
            storageMode = mode
        }
    }

    private val deletingSet = ConcurrentHashMap.newKeySet<String>()
    private val taskLocks = ConcurrentHashMap<String, Mutex>()
    private val inFlightStartJobs = ConcurrentHashMap<String, Job>()
    private val activeStreamingTarget = AtomicReference<Pair<String, Int>?>(null)
    private val streamingTaskCache = AtomicReference<DownloadTask?>(null)

    private data class PendingStart(
        val task: DownloadTask,
        val sequential: Boolean,
        val requestHeaders: Map<String, String> = emptyMap(),
    )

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
    override val queuedTaskIds: StateFlow<Set<String>> = _queuedTaskIds.asStateFlow()

    private fun emitQueueLocked() {
        _queuedTaskIds.value = queuedTasks.keys.toSet()
    }

    override suspend fun updateMaxConcurrentDownloads(limit: Int) {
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

    private fun tryReserveStart(
        task: DownloadTask,
        sequential: Boolean,
        requestHeaders: Map<String, String> = emptyMap(),
    ): PendingStart? {
        if (engineFor(task) == null) return null
        return if (tryAcquireActiveSlot(task.infoHash, sequential)) {
            PendingStart(task, sequential, requestHeaders)
        } else {
            null
        }
    }

    private fun releaseDispatchedSlot(taskId: String) {
        val id = taskId.lowercase()
        synchronized(scheduleLock) {
            dispatchedIds.remove(id)
        }
    }

    /**
     * Runs [DownloadEngine.startOrResume] **without holding** `lockFor(taskId)` so long-running
     * engine startup (e.g. magnet metadata resolution) never stalls [syncTasksToDatabase] or
     * [deleteTask]/[pauseTask]. The job is tracked in [inFlightStartJobs] for prompt cancellation,
     * and non-cancellation failures transition the task to [TaskStatus.ERROR] instead of crashing.
     */
    private suspend fun runEngineStart(pending: PendingStart): Boolean {
        val id = pending.task.infoHash.lowercase()
        var started = false
        supervisorScope {
            val job = launch {
                val readyTask = lockFor(id).withLock {
                    if (id in deletingSet) return@withLock null
                    val latest = taskRepository.getTask(id) ?: return@withLock null
                    if (latest.status == TaskStatus.PAUSED || latest.status == TaskStatus.COMPLETED) {
                        return@withLock null
                    }
                    latest
                }
                if (readyTask == null) {
                    releaseDispatchedSlot(id)
                    return@launch
                }
                val engine = engineFor(readyTask)
                if (engine == null) {
                    releaseDispatchedSlot(id)
                    return@launch
                }
                try {
                    engine.startOrResume(readyTask, pending.sequential, pending.requestHeaders)
                    started = true
                } catch (err: CancellationException) {
                    releaseDispatchedSlot(id)
                    throw err
                } catch (err: Throwable) {
                    releaseDispatchedSlot(id)
                    lockFor(id).withLock {
                        if (id !in deletingSet) {
                            val latest = taskRepository.getTask(id)
                            if (latest != null &&
                                latest.status != TaskStatus.PAUSED &&
                                latest.status != TaskStatus.COMPLETED
                            ) {
                                taskRepository.upsertTask(
                                    latest.copy(
                                        status = TaskStatus.ERROR,
                                        downloadSpeedBytes = 0L,
                                        uploadSpeedBytes = 0L,
                                        peers = 0,
                                        errorMessage = err.message?.takeIf { it.isNotBlank() }
                                            ?: "启动下载任务失败",
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            inFlightStartJobs.put(id, job)?.cancel()
            try {
                job.join()
            } finally {
                inFlightStartJobs.remove(id, job)
            }
        }
        return started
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
            val pending = lockFor(nextId).withLock {
                if (nextId in deletingSet) return@withLock null
                val latest = taskRepository.getTask(nextId) ?: return@withLock null
                if (latest.status == TaskStatus.COMPLETED ||
                    latest.status == TaskStatus.PAUSED ||
                    latest.status == TaskStatus.ERROR
                ) {
                    return@withLock null
                }
                if (engineFor(latest) == null) return@withLock null
                PendingStart(latest, nextSeq)
            }
            val started = if (pending != null) {
                runEngineStart(pending)
            } else {
                false
            }
            if (!started) {
                releaseDispatchedSlot(nextId)
            }
        }
    }

    private fun lockFor(taskId: String): Mutex =
        taskLocks.computeIfAbsent(taskId.lowercase()) { Mutex() }

    private fun engineFor(task: DownloadTask): DownloadEngine? =
        engineRegistry.resolveForTask(task.engineId, task.protocolFamily)

    fun resolveDownloadDirectory(): File {
        val ctx = appContext
        return if (ctx != null) {
            resolveAndroidDownloadDirectory(ctx, storageMode)
        } else {
            downloadDirResolver()
        }
    }

    /**
     * Normalized enqueue entry point consuming a [DownloadSpec] produced by the standalone
     * link-resolver pipeline.
     */
    override suspend fun enqueue(spec: DownloadSpec): Result<TaskStartResult> = when (spec) {
        is DownloadSpec.Magnet -> enqueueMagnet(
            magnetUri = spec.uri,
            titleHint = spec.titleHint,
            totalBytesHint = spec.totalBytesHint,
            sequential = spec.sequential,
            mediaInfo = spec.mediaInfo,
        )
        is DownloadSpec.Torrent -> withContext(Dispatchers.IO) {
            runCatching {
                enqueueTorrentMetadata(
                    metadata = spec.metadata,
                    selectedIndices = spec.selectedIndices,
                    sequential = spec.sequential,
                    mediaInfo = spec.mediaInfo,
                )
            }
        }
        is DownloadSpec.Http -> withContext(Dispatchers.IO) {
            runCatching {
                ensureStorageModeSynced()
                enqueueHttp(
                    url = spec.url.trim(),
                    titleHint = spec.fileName ?: spec.titleHint,
                    totalBytesHint = spec.totalBytesHint,
                    sequential = spec.sequential,
                    requestHeaders = spec.headers,
                    mediaInfo = spec.mediaInfo,
                )
            }
        }
    }

    suspend fun enqueueUrl(
        rawUrl: String,
        titleHint: String? = null,
        totalBytesHint: Long = 0L,
        sequential: Boolean = false,
        requestHeaders: Map<String, String> = emptyMap(),
    ): Result<TaskStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            ensureStorageModeSynced()
            val cleanUrl = rawUrl.trim()
            val engine = engineRegistry.resolveByUri(cleanUrl)
                ?: error("不支持的链接协议（支持 magnet: 与 http/https）")

            if (cleanUrl.startsWith("magnet:", ignoreCase = true) &&
                engine.descriptor.supportsProtocol(ProtocolFamily.TORRENT)
            ) {
                enqueueMagnet(cleanUrl, titleHint, totalBytesHint, sequential).getOrThrow()
            } else {
                enqueueHttp(cleanUrl, titleHint, totalBytesHint, sequential, requestHeaders)
            }
        }
    }

    suspend fun enqueueMagnet(
        magnetUri: String,
        titleHint: String? = null,
        totalBytesHint: Long = 0L,
        sequential: Boolean = false,
        mediaInfo: MediaInfo? = null,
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

            val (result, pendingStart) = lockFor(hash).withLock {
                deletingSet.remove(hash)

                val existing = taskRepository.getTask(hash)
                if (existing != null) {
                    val shouldResume = existing.status == TaskStatus.PAUSED || existing.status == TaskStatus.ERROR
                    val effectiveMagnet = existing.magnetUri.ifBlank { cleanMagnet }
                    val mergedMedia = existing.mediaInfo ?: mediaInfo
                    val updated = if (shouldResume) {
                        existing.copy(
                            magnetUri = effectiveMagnet,
                            status = if (existing.isPlayable) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                            errorMessage = null,
                            mediaInfo = mergedMedia,
                        ).also { taskRepository.upsertTask(it) }
                    } else if ((existing.magnetUri.isBlank() && cleanMagnet.isNotBlank()) ||
                        (existing.mediaInfo == null && mediaInfo != null)
                    ) {
                        existing.copy(
                            magnetUri = effectiveMagnet,
                            mediaInfo = mergedMedia,
                        ).also { taskRepository.upsertTask(it) }
                    } else {
                        existing
                    }
                    val pending = if (existing.status != TaskStatus.COMPLETED) {
                        tryReserveStart(updated, sequential)
                    } else {
                        null
                    }
                    return@withLock TaskStartResult(updated, alreadyExisted = true) to pending
                }

                val assignedEngineId = engineRegistry.defaultEngineIdFor(ProtocolFamily.TORRENT)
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
                    protocolFamily = ProtocolFamily.TORRENT,
                    engineId = assignedEngineId,
                    mediaInfo = mediaInfo,
                )
                taskRepository.upsertTask(initial)
                val pending = tryReserveStart(initial, sequential)
                val finalTask = if (pending != null) {
                    initial
                } else {
                    initial.copy(status = TaskStatus.WAITING).also { taskRepository.upsertTask(it) }
                }
                TaskStartResult(finalTask, alreadyExisted = false) to pending
            }
            if (pendingStart != null) {
                runEngineStart(pendingStart)
            }
            result
        }
    }

    override suspend fun enqueueTorrentMetadata(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        sequential: Boolean,
        mediaInfo: MediaInfo?,
    ): TaskStartResult = withContext(Dispatchers.IO) {
        ensureStorageModeSynced()
        val hash = metadata.infoHash.lowercase()
        val saveDir = resolveDownloadDirectory()
        val chosenIndices = selectedIndices.ifEmpty {
            metadata.files
                .filter { it.isVideo || isAutoSelectableSubtitle(it.path, it.sizeBytes) }
                .map { it.index }
                .ifEmpty {
                    listOfNotNull(metadata.files.maxByOrNull { it.sizeBytes }?.index)
                }
        }

        val (result, pendingStart) = lockFor(hash).withLock {
            deletingSet.remove(hash)
            val existing = taskRepository.getTask(hash)
            val targetEngine = if (existing != null) {
                engineFor(existing)
            } else {
                engineRegistry.defaultEngineFor(ProtocolFamily.TORRENT)
            }
            (targetEngine as? TorrentCapability)?.cacheMetadata(hash, metadata.torrentBytes, chosenIndices)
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
                    mediaInfo = existing.mediaInfo ?: mediaInfo,
                )
                taskRepository.upsertTask(updated)
                val pending = if (updated.status != TaskStatus.COMPLETED) {
                    tryReserveStart(updated, sequential)
                } else {
                    null
                }
                return@withLock TaskStartResult(updated, alreadyExisted = true) to pending
            }

            val updatedFiles = metadata.files.map { f -> f.copy(selected = f.index in chosenIndices) }
            val selectedTotal = updatedFiles.filter { it.selected }.sumOf { it.sizeBytes }
                .takeIf { it > 0L } ?: metadata.totalBytes
            val primaryVideo = updatedFiles
                .filter { it.selected && it.isVideo }
                .maxByOrNull { it.sizeBytes }?.path
                ?: updatedFiles.firstOrNull { it.selected }?.path

            val assignedEngineId = targetEngine?.descriptor?.id?.value
                ?: engineRegistry.defaultEngineIdFor(ProtocolFamily.TORRENT)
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
                protocolFamily = ProtocolFamily.TORRENT,
                engineId = assignedEngineId,
                selectedFileIndices = chosenIndices,
                primaryMediaFile = primaryVideo,
                files = updatedFiles,
                mediaInfo = mediaInfo,
            )
            taskRepository.upsertTask(initialTask)
            val pending = tryReserveStart(initialTask, sequential)
            TaskStartResult(initialTask, alreadyExisted = false) to pending
        }
        if (pendingStart != null) {
            runEngineStart(pendingStart)
        }
        result
    }

    private suspend fun enqueueHttp(
        url: String,
        titleHint: String?,
        totalBytesHint: Long,
        sequential: Boolean,
        requestHeaders: Map<String, String> = emptyMap(),
        mediaInfo: MediaInfo? = null,
    ): TaskStartResult {
        val taskId = sha256Hex(url)
        val saveDir = resolveDownloadDirectory()
        val httpEngine = engineRegistry.defaultEngineFor(ProtocolFamily.HTTP)
            ?: error("当前未注册支持 HTTP/HTTPS 下载的引擎")
        val fileName = titleHint?.takeIf { it.isNotBlank() }
            ?: httpEngine.inferFileName(url).takeIf { it.isNotBlank() }
            ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "download.bin" }

        val (result, pendingStart) = lockFor(taskId).withLock {
            deletingSet.remove(taskId)

            val existing = taskRepository.getTask(taskId)
            if (existing != null) {
                val shouldResume = existing.status == TaskStatus.PAUSED || existing.status == TaskStatus.ERROR
                val mergedMedia = existing.mediaInfo ?: mediaInfo
                val updated = if (shouldResume) {
                    existing.copy(
                        status = TaskStatus.WAITING,
                        errorMessage = null,
                        mediaInfo = mergedMedia,
                    ).also {
                        taskRepository.upsertTask(it)
                    }
                } else if (existing.mediaInfo == null && mediaInfo != null) {
                    existing.copy(mediaInfo = mergedMedia).also {
                        taskRepository.upsertTask(it)
                    }
                } else {
                    existing
                }
                val pending = if (existing.status != TaskStatus.COMPLETED) {
                    tryReserveStart(updated, sequential, requestHeaders)
                } else {
                    null
                }
                return@withLock TaskStartResult(updated, alreadyExisted = true) to pending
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
                protocolFamily = ProtocolFamily.HTTP,
                engineId = httpEngine.descriptor.id.value,
                selectedFileIndices = listOf(0),
                primaryMediaFile = fileName,
                files = listOf(entry),
                mediaInfo = mediaInfo,
            )
            taskRepository.upsertTask(task)
            val pending = tryReserveStart(task, sequential, requestHeaders)
            TaskStartResult(task, alreadyExisted = false) to pending
        }
        if (pendingStart != null) {
            runEngineStart(pendingStart)
        }
        return result
    }

    suspend fun restoreSavedTasks(sequential: Boolean) = withContext(Dispatchers.IO) {
        val tasks = taskRepository.getAllTasks()
        supervisorScope {
            for (task in tasks) {
                val id = task.infoHash.lowercase()
                val pending = lockFor(id).withLock {
                    if (id in deletingSet) return@withLock null
                    val current = taskRepository.getTask(id) ?: return@withLock null
                    if (current.status == TaskStatus.PAUSED || current.status == TaskStatus.COMPLETED || current.status == TaskStatus.ERROR) {
                        if (current.status == TaskStatus.PAUSED) {
                            engineFor(current)?.markPaused(id)
                        }
                        return@withLock null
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
                    tryReserveStart(normalized, sequential)
                }
                if (pending != null) {
                    launch { runEngineStart(pending) }
                }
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
            notifyProvidersPlaybackPriority(null, throttleBackground = false)
        }
        inFlightStartJobs.remove(id)?.cancel()
        lockFor(id).withLock {
            val task = taskRepository.getTask(id) ?: return@withLock
            if (task.status == TaskStatus.COMPLETED) return@withLock
            engineFor(task)?.pause(id)
            if (id !in deletingSet && taskRepository.getTask(id) != null) {
                taskRepository.upsertTask(
                    task.copy(
                        status = TaskStatus.PAUSED,
                        downloadSpeedBytes = 0L,
                        uploadSpeedBytes = 0L,
                        streamingFileIndex = null,
                    ),
                )
            }
        }
    }

    private suspend fun pauseTasksReturningPaused(taskIds: Collection<String>): List<DownloadTask> {
        val paused = ArrayList<DownloadTask>()
        for (rawId in taskIds) {
            val id = rawId.lowercase()
            val before = taskRepository.getTask(id) ?: continue
            if (before.status !in ACTIVE_DOWNLOAD_STATUSES) continue
            pauseTaskInternal(before.infoHash)
            val after = taskRepository.getTask(id)
            if (after != null && after.status == TaskStatus.PAUSED) {
                paused += after
            }
        }
        // Promote only after all violating tasks (including queued ones) are paused.
        promoteQueuedTasks()
        return paused
    }

    suspend fun pauseActiveTasksExceedingLimit(
        limitBytes: Long,
        shouldProceed: () -> Boolean = { true },
    ): CellularLimitPauseResult =
        withContext(Dispatchers.IO) {
            if (limitBytes <= 0L || !shouldProceed()) {
                return@withContext CellularLimitPauseResult(emptyList(), emptySet())
            }
            val exceedingIds = ArrayList<String>()
            val unknownSizeIds = LinkedHashSet<String>()
            for (task in taskRepository.getAllTasks()) {
                if (task.status !in ACTIVE_DOWNLOAD_STATUSES) continue
                if (task.totalBytes <= 0L) {
                    unknownSizeIds += task.infoHash.lowercase()
                } else if (remainingDownloadBytes(task) > limitBytes) {
                    exceedingIds += task.infoHash.lowercase()
                }
            }
            if (!shouldProceed()) {
                return@withContext CellularLimitPauseResult(emptyList(), emptySet())
            }
            val paused = if (exceedingIds.isNotEmpty()) {
                pauseTasksReturningPaused(exceedingIds)
            } else {
                emptyList()
            }
            CellularLimitPauseResult(
                pausedTasks = paused,
                unknownSizeTaskIds = unknownSizeIds,
            )
        }

    suspend fun pauseTasksIfExceedingLimit(
        taskIds: Collection<String>,
        limitBytes: Long,
        shouldProceed: () -> Boolean = { true },
    ): List<DownloadTask> = withContext(Dispatchers.IO) {
        if (limitBytes <= 0L || taskIds.isEmpty() || !shouldProceed()) return@withContext emptyList()
        val exceedingIds = ArrayList<String>()
        for (rawId in taskIds) {
            val task = taskRepository.getTask(rawId.lowercase()) ?: continue
            if (task.status in ACTIVE_DOWNLOAD_STATUSES &&
                task.totalBytes > 0L &&
                remainingDownloadBytes(task) > limitBytes
            ) {
                exceedingIds += task.infoHash.lowercase()
            }
        }
        if (exceedingIds.isEmpty() || !shouldProceed()) emptyList() else pauseTasksReturningPaused(exceedingIds)
    }

    override suspend fun pauseTask(taskId: String) = withContext(Dispatchers.IO) {
        pauseTaskInternal(taskId)
        promoteQueuedTasks()
    }

    override suspend fun resumeTask(taskId: String, sequential: Boolean) = withContext(Dispatchers.IO) {
        val id = taskId.lowercase()
        val pending = lockFor(id).withLock {
            deletingSet.remove(id)
            val task = taskRepository.getTask(id) ?: return@withLock null
            if (task.status == TaskStatus.COMPLETED) return@withLock null
            val resumed = task.copy(
                status = if (task.isPlayable) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                errorMessage = null,
            )
            taskRepository.upsertTask(resumed)
            tryReserveStart(resumed, sequential)
        }
        if (pending != null) {
            runEngineStart(pending)
        }
    }

    override suspend fun pauseTasks(taskIds: Collection<String>) = withContext(Dispatchers.IO) {
        for (taskId in taskIds) {
            val task = taskRepository.getTask(taskId.lowercase()) ?: continue
            if (task.status != TaskStatus.COMPLETED && task.status != TaskStatus.PAUSED) {
                pauseTaskInternal(task.infoHash)
            }
        }
        promoteQueuedTasks()
    }

    override suspend fun resumeTasks(taskIds: Collection<String>, sequential: Boolean) = withContext(Dispatchers.IO) {
        for (taskId in taskIds) {
            val task = taskRepository.getTask(taskId.lowercase()) ?: continue
            if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.ERROR) {
                resumeTask(task.infoHash, sequential)
            }
        }
    }

    override suspend fun pauseAll() = withContext(Dispatchers.IO) {
        synchronized(scheduleLock) {
            prioritizedPlaybackId = null
            lastPlaybackBurstMs = 0L
            queuedTasks.clear()
            dispatchedIds.clear()
            emitQueueLocked()
        }
        notifyProvidersPlaybackPriority(null, throttleBackground = false)
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.status != TaskStatus.COMPLETED && task.status != TaskStatus.PAUSED) {
                pauseTaskInternal(task.infoHash)
            }
        }
    }

    override suspend fun resumeAll(sequential: Boolean) = withContext(Dispatchers.IO) {
        val tasks = taskRepository.getAllTasks()
        for (task in tasks) {
            if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.ERROR) {
                resumeTask(task.infoHash, sequential)
            }
        }
    }

    override suspend fun deleteTask(taskId: String, deleteLocalFiles: Boolean) = withContext(Dispatchers.IO) {
        deleteTaskInternal(taskId, deleteLocalFiles)
        promoteQueuedTasks()
    }

    override suspend fun deleteTasks(taskIds: Collection<String>, deleteLocalFiles: Boolean) = withContext(Dispatchers.IO) {
        for (taskId in taskIds) {
            deleteTaskInternal(taskId, deleteLocalFiles)
        }
        promoteQueuedTasks()
    }

    override suspend fun clearCompletedTasks(deleteLocalFiles: Boolean): Int = withContext(Dispatchers.IO) {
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
            notifyProvidersPlaybackPriority(null, throttleBackground = false)
        }
        val currentStreaming = activeStreamingTarget.load()
        if (currentStreaming != null && currentStreaming.first == id) {
            activeStreamingTarget.compareAndSet(currentStreaming, null)
        }
        inFlightStartJobs.remove(id)?.cancel()
        lockFor(id).withLock {
            val task = taskRepository.getTask(id) ?: taskRepository.getTask(taskId)
            taskRepository.deleteTask(id)
            if (task != null && task.infoHash != id) {
                taskRepository.deleteTask(task.infoHash)
            }
            if (task != null) {
                engineFor(task)?.remove(task, deleteLocalFiles)
            }
        }
        cleanupCachedSubtitlesForTask(id)
    }

    private fun cleanupCachedSubtitlesForTask(taskIdLower: String) {
        val root = appContext?.let { File(it.filesDir, "subtitles") } ?: return
        if (!root.isDirectory) return
        val prefix = "${taskIdLower}_"
        root.listFiles()?.forEach { dir ->
            if (dir.isDirectory && (dir.name == taskIdLower || dir.name.startsWith(prefix))) {
                runCatching { dir.deleteRecursively() }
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
            val mutex = lockFor(id)
            // Never stall syncing other tasks when one task's lock is held by pause/delete/update.
            if (!mutex.tryLock()) continue
            try {
                if (id in deletingSet) continue
                val latest = taskRepository.getTask(id) ?: continue
                val streamingTarget = activeStreamingTarget.load()
                val streamingIdx = if (streamingTarget != null && streamingTarget.first == id) {
                    streamingTarget.second
                } else {
                    null
                }
                val engine = engineFor(latest) ?: continue
                val refreshed = try {
                    engine.refreshTask(latest, streamingIdx)
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Throwable) {
                    continue
                }
                if (id in deletingSet || taskRepository.getTask(id) == null) continue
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
                        notifyProvidersPlaybackPriority(null, throttleBackground = false)
                    }
                }
            } finally {
                mutex.unlock()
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
            activeStreamingTarget.store(normalized to fileIndex)
            val cached = streamingTaskCache.load()
            if (cached != null && !cached.infoHash.equals(normalized, ignoreCase = true)) {
                streamingTaskCache.store(null)
            }
        } else {
            activeStreamingTarget.store(null)
            streamingTaskCache.store(null)
        }
    }

    private suspend fun getTaskFast(taskId: String): DownloadTask? {
        val normalized = taskId.lowercase()
        val cached = streamingTaskCache.load()
        if (cached != null && cached.infoHash.equals(normalized, ignoreCase = true)) {
            return cached
        }
        return taskRepository.getTask(normalized)?.also { fetched ->
            if (activeStreamingTarget.load()?.first == normalized) {
                streamingTaskCache.store(fetched)
            }
        }
    }

    /**
     * Returns the on-disk [File] only when the target file is verified fully downloaded
     * (never for sparse/in-progress BitTorrent files, which must still be streamed).
     */
    override suspend fun resolveCompletedLocalFile(task: DownloadTask, targetFile: TorrentFileEntry): File? {
        val fileFullyDownloaded = task.status == TaskStatus.COMPLETED ||
            (targetFile.sizeBytes > 0L && targetFile.downloadedBytes >= targetFile.sizeBytes) ||
            (task.totalBytes > 0L && targetFile.downloadedBytes >= task.totalBytes)
        if (!fileFullyDownloaded) return null

        val engine = engineFor(task)
        val candidate = if (engine != null) {
            engine.resolveMediaFile(task, targetFile.index)
        } else {
            File(task.savePath, targetFile.path)
        } ?: return null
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
        return engineFor(task)?.getFileSize(task, fileIndex) ?: 0L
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
        return (engineFor(task) as? RangeReadable)
            ?.isRangeLocallyReady(task, fileIndex, startByte, length)
            ?: false
    }

    fun supportsCloudMirror(task: DownloadTask): Boolean =
        engineFor(task)?.descriptor?.supports(EngineCapability.CLOUD_MIRROR) == true

    /**
     * Returns an engine-hosted direct local playback URL when the task's bound engine implements
     * [StreamUrlProvider], allowing external players to bypass `LocalStreamServer`.
     */
    override fun resolveDirectStreamUrl(task: DownloadTask, fileIndex: Int): String? =
        (engineFor(task) as? StreamUrlProvider)
            ?.localStreamUrl(task, fileIndex)
            ?.takeIf { it.isNotBlank() }

    suspend fun readRange(
        taskId: String,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): ByteArray? {
        val task = getTaskFast(taskId) ?: return null
        val reader = engineFor(task) as? RangeReadable ?: return null
        val id = task.infoHash.lowercase()
        val isPrioritized = prioritizedPlaybackId == id
        if (isPrioritized) {
            lastPlaybackBurstMs = System.currentTimeMillis()
        }
        val waitStartMs = System.currentTimeMillis()
        val bytes = reader.readRange(
            task = task,
            fileIndex = fileIndex,
            startByte = startByte,
            length = length,
            isCancelled = isCancelled,
            timeoutMs = timeoutMs,
        )
        if (isPrioritized && (System.currentTimeMillis() - waitStartMs) >= 100L) {
            lastPlaybackBurstMs = System.currentTimeMillis()
            notifyProvidersPlaybackPriority(id, throttleBackground = true)
        }
        return bytes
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
            val cached = streamingTaskCache.load()
            if (cached != null && cached.infoHash.equals(id, ignoreCase = true)) {
                streamingTaskCache.store(updated)
            }
            val engine = engineFor(updated)
            if (engine != null && engine.descriptor.supports(EngineCapability.CLOUD_MIRROR)) {
                (engine as? TorrentCapability)?.setWebSeedMirror(id, normalized)
            }
        }
    }

    override suspend fun updateTaskMediaInfo(
        infoHash: String,
        mediaInfo: MediaInfo?,
        overwriteExisting: Boolean,
    ): DownloadTask? = withContext(Dispatchers.IO) {
        val id = infoHash.lowercase()
        lockFor(id).withLock {
            if (id in deletingSet) return@withLock null
            val latest = taskRepository.getTask(id) ?: return@withLock null
            if (!overwriteExisting && latest.mediaInfo != null) return@withLock latest
            if (latest.mediaInfo == mediaInfo) return@withLock latest
            latest.copy(mediaInfo = mediaInfo).also { taskRepository.upsertTask(it) }
        }
    }

    override suspend fun updateTaskSelectedFiles(
        infoHash: String,
        selectedIndices: List<Int>,
        sequential: Boolean,
    ): Result<DownloadTask> = withContext(Dispatchers.IO) {
        var shouldPromoteQueue = false
        var clearedPriority = false
        var pendingStart: PendingStart? = null
        runCatching {
            val id = infoHash.lowercase()
            val updated = lockFor(id).withLock {
                if (id in deletingSet) error("任务不存在")
                val existing = taskRepository.getTask(id) ?: error("任务不存在")
                if (existing.files.isEmpty()) error("任务文件列表尚未就绪")

                val validIndices = existing.files.map { it.index }.toSet()
                val chosenIndices = selectedIndices.filter { it in validIndices }.distinct().sorted()
                if (chosenIndices.isEmpty()) error("请至少选择一个文件")

                val chosenSet = chosenIndices.toSet()
                val updatedFiles = existing.files.map { file ->
                    file.copy(selected = file.index in chosenSet)
                }
                val selectedFiles = updatedFiles.filter { it.selected }
                val selectedTotal = selectedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                val selectedDownloaded = selectedFiles.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
                val primaryVideo = selectedFiles
                    .filter { it.isVideo }
                    .maxByOrNull { it.sizeBytes }?.path
                    ?: selectedFiles.firstOrNull()?.path
                    ?: existing.primaryMediaFile
                val allSelectedDone = selectedFiles.any { it.sizeBytes > 0L } &&
                    selectedFiles.all { it.sizeBytes <= 0L || it.downloadedBytes >= it.sizeBytes }
                val hasPlayableSelected = selectedFiles.any { it.isVideo && it.playable }

                val wasPaused = existing.status == TaskStatus.PAUSED
                val wasError = existing.status == TaskStatus.ERROR
                val wasCompleted = existing.status == TaskStatus.COMPLETED
                val nextStatus = when {
                    allSelectedDone -> TaskStatus.COMPLETED
                    wasPaused -> TaskStatus.PAUSED
                    wasError -> TaskStatus.ERROR
                    wasCompleted -> if (hasPlayableSelected) TaskStatus.PLAYABLE else TaskStatus.WAITING
                    else -> existing.status
                }
                val isInactive = nextStatus == TaskStatus.COMPLETED ||
                    nextStatus == TaskStatus.PAUSED ||
                    nextStatus == TaskStatus.ERROR

                val nextTask = existing.copy(
                    selectedFileIndices = chosenIndices,
                    totalBytes = selectedTotal,
                    downloadedBytes = selectedDownloaded.coerceAtMost(selectedTotal.coerceAtLeast(selectedDownloaded)),
                    downloadSpeedBytes = if (isInactive) 0L else existing.downloadSpeedBytes,
                    uploadSpeedBytes = if (isInactive) 0L else existing.uploadSpeedBytes,
                    primaryMediaFile = primaryVideo,
                    files = updatedFiles,
                    status = nextStatus,
                    errorMessage = if (allSelectedDone || wasCompleted) null else existing.errorMessage,
                )
                taskRepository.upsertTask(nextTask)
                val cached = streamingTaskCache.load()
                if (cached != null && cached.infoHash.equals(id, ignoreCase = true)) {
                    streamingTaskCache.store(nextTask)
                }

                val engine = engineFor(nextTask)
                (engine as? TorrentCapability)?.updateSelectedFiles(nextTask, chosenIndices)

                when {
                    allSelectedDone -> {
                        engine?.pause(id)
                        clearedPriority = synchronized(scheduleLock) {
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
                        shouldPromoteQueue = true
                    }
                    wasCompleted -> {
                        pendingStart = tryReserveStart(nextTask, sequential)
                    }
                }
                nextTask
            }
            if (clearedPriority) {
                notifyProvidersPlaybackPriority(null, throttleBackground = false)
            }
            pendingStart?.let { runEngineStart(it) }
            if (shouldPromoteQueue) {
                promoteQueuedTasks()
            }
            updated
        }
    }

    private fun notifyProvidersPlaybackPriority(taskId: String?, throttleBackground: Boolean) {
        engineRegistry.allEngines().forEach { engine ->
            (engine as? TaskPrioritySchedulable)?.setPriorityTask(taskId, throttleBackground)
        }
    }

    /**
     * Grants top scheduling, connection, and burst bandwidth priority to [taskId] during external
     * playback WITHOUT pausing other actively running downloads. Queued or paused targets start
     * immediately, while background tasks keep downloading with reduced connection/burst share.
     */
    override suspend fun preparePlaybackPriority(
        taskId: String,
        fileIndex: Int,
        sequential: Boolean,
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

        notifyProvidersPlaybackPriority(id, throttleBackground = true)

        val (activeTask, pendingStart) = lockFor(id).withLock {
            val current = taskRepository.getTask(id) ?: return@withLock null to null
            when {
                current.status == TaskStatus.COMPLETED -> current to null
                current.status == TaskStatus.PAUSED || current.status == TaskStatus.ERROR -> {
                    val resumed = current.copy(
                        status = if (current.isPlayable) TaskStatus.PLAYABLE else TaskStatus.WAITING,
                        errorMessage = null,
                    )
                    taskRepository.upsertTask(resumed)
                    resumed to PendingStart(resumed, sequential)
                }
                needStartTarget -> current to PendingStart(current, sequential)
                else -> current to null
            }
        }
        if (activeTask == null) return@withContext
        if (pendingStart != null) {
            runEngineStart(pendingStart)
        }
        lockFor(id).withLock {
            val latest = taskRepository.getTask(id) ?: return@withLock
            if (latest.status != TaskStatus.COMPLETED && latest.status != TaskStatus.PAUSED && latest.status != TaskStatus.ERROR) {
                (engineFor(latest) as? RangeReadable)?.prepareFile(latest, fileIndex)
            }
        }
    }

    override suspend fun clearPlaybackPriority() = withContext(Dispatchers.IO) {
        synchronized(scheduleLock) {
            prioritizedPlaybackId = null
            lastPlaybackBurstMs = 0L
        }
        notifyProvidersPlaybackPriority(null, throttleBackground = false)
    }

    suspend fun boostCompanionSubtitles(taskId: String, fileIndices: List<Int>) = withContext(Dispatchers.IO) {
        if (fileIndices.isEmpty()) return@withContext
        val task = getTaskFast(taskId) ?: return@withContext
        if (task.status == TaskStatus.COMPLETED || task.status == TaskStatus.PAUSED || task.status == TaskStatus.ERROR) {
            return@withContext
        }
        (engineFor(task) as? CompanionFileSupport)
            ?.prioritizeCompanionFiles(task, fileIndices)
    }

    fun supportsCompanionFileFetch(task: DownloadTask): Boolean =
        engineFor(task) is CompanionFileSupport

    suspend fun fetchCompanionFile(
        taskId: String,
        fileIndex: Int,
        activeVideoFileIndex: Int,
        destFile: File,
        maxBytes: Long,
        allowBriefPause: Boolean,
    ): Result<File> = withContext(Dispatchers.IO) {
        val task = getTaskFast(taskId)
            ?: return@withContext Result.failure(IllegalStateException("任务不存在"))
        val support = engineFor(task) as? CompanionFileSupport
            ?: return@withContext Result.failure(
                UnsupportedOperationException("当前下载引擎暂不支持播放时拉取未完成字幕"),
            )
        support.fetchCompanionFile(
            task = task,
            fileIndex = fileIndex,
            activeVideoFileIndex = activeVideoFileIndex,
            destFile = destFile,
            maxBytes = maxBytes,
            allowBriefPause = allowBriefPause,
        )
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
    }
}
