package com.mgp.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mgp.app.data.media.TaskMediaScraper
import com.mgp.app.data.media.TaskScrapeOutcome
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.ParsedTorrentMetadata
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.domain.resolver.DownloadInput
import com.mgp.app.domain.resolver.ResolverContext
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.download.resolveToSpec
import com.mgp.app.engine.EngineRegistry
import com.mgp.app.engine.ProtocolFamily
import com.mgp.app.player.ExternalPlayerLauncher
import com.mgp.app.player.PlayerLaunchResult
import com.mgp.app.resolver.DownloadLinkResolverPipeline
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.server.StreamServerStatus
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.ui.components.AppToastController
import com.mgp.app.ui.components.MagnetSheetState
import com.mgp.app.ui.components.isValidHttpLink
import com.mgp.app.ui.components.isValidMagnetLink
import com.mgp.app.ui.screens.tasks.ACTIVE_TASK_STATUSES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

enum class TaskFilter(val label: String) {
    ALL("全部"),
    ACTIVE("下载中"),
    PLAYABLE("可播放"),
    COMPLETED("已完成"),
}

enum class TaskSortOrder(val label: String) {
    DEFAULT("最近添加"),
    PROGRESS("下载进度"),
    SIZE("文件大小"),
}

data class TasksUiState(
    val tasks: List<DownloadTask> = emptyList(),
    val queuedTaskIds: Set<String> = emptySet(),
    val streamStatus: StreamServerStatus = StreamServerStatus(),
    val selectedFilter: TaskFilter = TaskFilter.ALL,
    val sortOrder: TaskSortOrder = TaskSortOrder.DEFAULT,
    val isSelectionMode: Boolean = false,
    val selectedTaskHashes: Set<String> = emptySet(),
    val expandedTaskHashes: Set<String> = emptySet(),
    val noticeBanner: String? = null,
    val pendingPlayKey: Pair<String, Int?>? = null,
)

private data class SelectionUiFlags(
    val filter: TaskFilter,
    val sortOrder: TaskSortOrder,
    val isSelectionMode: Boolean,
    val selectedHashes: Set<String>,
    val expandedHashes: Set<String>,
    val notice: String?,
    val pendingPlayKey: Pair<String, Int?>?,
)

private data class HeaderUiFlags(
    val filter: TaskFilter,
    val sortOrder: TaskSortOrder,
    val isSelectionMode: Boolean,
    val selectedHashes: Set<String>,
)

private data class FooterUiFlags(
    val expandedHashes: Set<String>,
    val notice: String?,
    val pendingPlayKey: Pair<String, Int?>?,
)

class TasksViewModel(
    private val appContext: Context,
    private val taskRepository: TaskRepository,
    private val settingsRepository: SettingsRepository,
    private val engineRegistry: EngineRegistry,
    private val downloadTaskManager: DownloadTaskManager,
    private val localStreamServer: LocalStreamServer,
    private val linkResolverPipeline: DownloadLinkResolverPipeline,
    private val taskMediaScraper: TaskMediaScraper,
    private val appToastController: AppToastController,
) : ViewModel() {
    private val selectedFilterFlow = MutableStateFlow(TaskFilter.ALL)
    private val sortOrderFlow = MutableStateFlow(TaskSortOrder.DEFAULT)
    private val isSelectionModeFlow = MutableStateFlow(false)
    private val selectedTaskHashesFlow = MutableStateFlow<Set<String>>(emptySet())
    private val expandedHashesFlow = MutableStateFlow<Set<String>>(emptySet())
    private val noticeBannerFlow = MutableStateFlow<String?>(null)
    private val pendingPlayKeyFlow = MutableStateFlow<Pair<String, Int?>?>(null)
    private val autoScrapeJobs = ConcurrentHashMap<String, Job>()
    private val preferredPlayerFlow = settingsRepository.settings
        .map { it.preferredPlayerPackage }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = "",
        )

    private val uiFlagsFlow = combine(
        combine(selectedFilterFlow, sortOrderFlow, isSelectionModeFlow, selectedTaskHashesFlow) {
                filter, sortOrder, isSelectionMode, selectedHashes ->
            HeaderUiFlags(filter, sortOrder, isSelectionMode, selectedHashes)
        },
        combine(expandedHashesFlow, noticeBannerFlow, pendingPlayKeyFlow) {
                expandedHashes, notice, pendingPlayKey ->
            FooterUiFlags(expandedHashes, notice, pendingPlayKey)
        },
    ) { header, footer ->
        SelectionUiFlags(
            filter = header.filter,
            sortOrder = header.sortOrder,
            isSelectionMode = header.isSelectionMode,
            selectedHashes = header.selectedHashes,
            expandedHashes = footer.expandedHashes,
            notice = footer.notice,
            pendingPlayKey = footer.pendingPlayKey,
        )
    }

    val uiState: StateFlow<TasksUiState> = combine(
        taskRepository.observeTasks(),
        downloadTaskManager.queuedTaskIds,
        localStreamServer.status,
        uiFlagsFlow,
    ) { tasks, queuedTaskIds, streamStatus, flags ->
        val existingIds = tasks.asSequence().map { it.infoHash }.toSet()
        val prunedSelection = flags.selectedHashes.intersect(existingIds)
        TasksUiState(
            tasks = tasks,
            queuedTaskIds = queuedTaskIds,
            streamStatus = streamStatus,
            selectedFilter = flags.filter,
            sortOrder = flags.sortOrder,
            isSelectionMode = flags.isSelectionMode && tasks.isNotEmpty(),
            selectedTaskHashes = prunedSelection,
            expandedTaskHashes = flags.expandedHashes,
            noticeBanner = flags.notice,
            pendingPlayKey = flags.pendingPlayKey,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TasksUiState(),
    )

    private val _sheetState = MutableStateFlow<MagnetSheetState>(MagnetSheetState.Hidden)
    val sheetState: StateFlow<MagnetSheetState> = _sheetState
    private var parseJob: Job? = null
    private var enqueueJob: Job? = null
    private var playPrepJob: Job? = null

    init {
        viewModelScope.launch {
            taskRepository.observeTasks().collect { tasks ->
                for (task in tasks) {
                    val existingMedia = task.mediaInfo
                    if (existingMedia != null && !existingMedia.isSparsePluginSeed) continue
                    if (!taskMediaScraper.shouldAutoScrape(task)) continue
                    val hash = task.infoHash.lowercase()
                    if (autoScrapeJobs[hash]?.isActive == true) continue
                    val job = launch(Dispatchers.IO) {
                        val outcome = taskMediaScraper.scrape(task, force = false)
                        if (outcome is TaskScrapeOutcome.Found) {
                            downloadTaskManager.updateTaskMediaInfo(
                                infoHash = task.infoHash,
                                mediaInfo = outcome.mediaInfo,
                                overwriteExisting = existingMedia != null,
                            )
                        }
                    }
                    autoScrapeJobs[hash] = job
                    job.invokeOnCompletion { autoScrapeJobs.remove(hash, job) }
                }
            }
        }
    }

    private fun showNotice(message: String, autoDismissMs: Long? = null) {
        appToastController.show(
            message = message,
            autoDismissMs = autoDismissMs ?: 3_000L,
        )
    }

    fun setFilter(filter: TaskFilter) {
        selectedFilterFlow.value = filter
    }

    fun setSortOrder(order: TaskSortOrder) {
        sortOrderFlow.value = order
    }

    fun enterSelectionMode(initialHash: String? = null) {
        isSelectionModeFlow.value = true
        selectedTaskHashesFlow.value = if (initialHash != null) setOf(initialHash) else emptySet()
    }

    fun exitSelectionMode() {
        isSelectionModeFlow.value = false
        selectedTaskHashesFlow.value = emptySet()
    }

    fun toggleTaskSelection(infoHash: String) {
        selectedTaskHashesFlow.update { current ->
            if (infoHash in current) current - infoHash else current + infoHash
        }
    }

    fun selectAllVisible(visibleHashes: Collection<String>) {
        selectedTaskHashesFlow.value = visibleHashes.toSet()
    }

    fun clearTaskSelection() {
        selectedTaskHashesFlow.value = emptySet()
    }

    fun pauseSelected() {
        val selected = selectedTaskHashesFlow.value.toList()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            downloadTaskManager.pauseTasks(selected)
            exitSelectionMode()
        }
    }

    fun resumeSelected() {
        val selected = selectedTaskHashesFlow.value.toList()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = settingsRepository.settings.first().sequentialStreaming
            downloadTaskManager.resumeTasks(selected, seq)
            exitSelectionMode()
        }
    }

    fun deleteSelected(deleteLocalFiles: Boolean) {
        val selected = selectedTaskHashesFlow.value.toList()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            if (localStreamServer.status.value.activeInfoHash in selected) {
                playPrepJob?.cancel()
                playPrepJob = null
                localStreamServer.clearBannerOnly()
            }
            expandedHashesFlow.update { it - selected.toSet() }
            downloadTaskManager.deleteTasks(selected, deleteLocalFiles)
            exitSelectionMode()
            showNotice(
                if (deleteLocalFiles) {
                    "已移除 ${selected.size} 个任务并删除本地文件"
                } else {
                    "已移除 ${selected.size} 个任务（保留本地文件）"
                },
                autoDismissMs = 3_000L,
            )
        }
    }

    fun clearCompletedTasks(deleteLocalFiles: Boolean) {
        viewModelScope.launch {
            val count = downloadTaskManager.clearCompletedTasks(deleteLocalFiles)
            if (count > 0) {
                showNotice(
                    if (deleteLocalFiles) {
                        "已清理 $count 个已完成任务及本地文件"
                    } else {
                        "已清理 $count 个已完成任务（保留本地文件）"
                    },
                    autoDismissMs = 3_000L,
                )
            }
        }
    }

    fun onAppForegroundResumed() {
        if (playPrepJob?.isActive == true) return
        viewModelScope.launch {
            downloadTaskManager.clearPlaybackPriority()
        }
    }

    fun toggleExpanded(infoHash: String) {
        expandedHashesFlow.update { current ->
            if (infoHash in current) current - infoHash else current + infoHash
        }
    }

    fun pauseTask(infoHash: String) {
        viewModelScope.launch { downloadTaskManager.pauseTask(infoHash) }
    }

    fun resumeTask(infoHash: String) {
        viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = settingsRepository.settings.first().sequentialStreaming
            downloadTaskManager.resumeTask(infoHash, seq)
        }
    }

    fun pauseAll() {
        viewModelScope.launch { downloadTaskManager.pauseAll() }
    }

    fun resumeAll() {
        viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = settingsRepository.settings.first().sequentialStreaming
            downloadTaskManager.resumeAll(seq)
        }
    }

    fun deleteTask(task: DownloadTask, deleteLocalFiles: Boolean) {
        viewModelScope.launch {
            if (localStreamServer.status.value.activeInfoHash == task.infoHash) {
                playPrepJob?.cancel()
                playPrepJob = null
                localStreamServer.clearBannerOnly()
            }
            expandedHashesFlow.update { it - task.infoHash }
            downloadTaskManager.deleteTask(task.infoHash, deleteLocalFiles)
            showNotice(
                if (deleteLocalFiles) {
                    "已移除任务并删除本地文件：${task.title}"
                } else {
                    "已移除任务（保留本地文件）：${task.title}"
                },
            )
        }
    }

    fun dismissNotice() {
        appToastController.dismiss()
        noticeBannerFlow.value = null
    }

    fun supportsCloudMirror(task: DownloadTask): Boolean =
        downloadTaskManager.supportsCloudMirror(task)

    fun engineDisplayName(task: DownloadTask): String =
        engineRegistry.get(task.engineId)?.descriptor?.displayName?.takeIf { it.isNotBlank() }
            ?: if (task.protocolFamily == ProtocolFamily.HTTP) "HTTPS" else "BT"

    fun notifyCopied(message: String = "已复制") {
        showNotice(message, autoDismissMs = 2_000L)
    }

    fun notifyLinkCopied() {
        showNotice("已复制下载链接", autoDismissMs = 2_000L)
    }

    fun updateTaskCloudMirror(infoHash: String, mirrorUrl: String?) {
        viewModelScope.launch {
            downloadTaskManager.updateTaskCloudMirror(infoHash, mirrorUrl)
            showNotice(
                if (mirrorUrl.isNullOrBlank()) "已清除任务加速源" else "已绑定 HTTP/WebSeed 加速源",
                autoDismissMs = 2_500L,
            )
        }
    }

    fun updateTaskSelectedFiles(infoHash: String, selectedIndices: List<Int>) {
        viewModelScope.launch {
            val previous = taskRepository.getTask(infoHash.lowercase())
            val wasCompleted = previous?.status == TaskStatus.COMPLETED
            val seq = settingsRepository.settings.first().sequentialStreaming
            val result = downloadTaskManager.updateTaskSelectedFiles(
                infoHash = infoHash,
                selectedIndices = selectedIndices,
                sequential = seq,
            )
            result.onSuccess { updated ->
                if (updated.status in ACTIVE_TASK_STATUSES) {
                    TorrentForegroundService.ensureRunning(appContext)
                }
                val count = updated.selectedFileIndices.size
                val message = when {
                    updated.status == TaskStatus.COMPLETED -> "已更新下载文件（所选 $count 个文件均已完成）"
                    wasCompleted -> "已更新下载文件，开始下载新增文件（共 $count 个）"
                    else -> "已更新下载文件（已选 $count 个）"
                }
                showNotice(message, autoDismissMs = 2_800L)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                showNotice(err.message ?: "更新下载文件失败", autoDismissMs = 2_800L)
            }
        }
    }

    fun playTaskFile(task: DownloadTask, fileEntry: TorrentFileEntry? = null) {
        playPrepJob?.cancel()
        playPrepJob = viewModelScope.launch {
            val targetFile = fileEntry ?: task.files
                .filter { it.isVideo && it.selected }
                .maxByOrNull { it.sizeBytes }
                ?: task.files.firstOrNull { it.isVideo }
                ?: task.files.firstOrNull()

            if (targetFile == null) {
                showNotice("文件列表尚未就绪，请稍候", autoDismissMs = 2_500L)
                return@launch
            }

            pendingPlayKeyFlow.value = task.infoHash to targetFile.index
            try {
                val completedLocalFile = withContext(Dispatchers.IO) {
                    downloadTaskManager.resolveCompletedLocalFile(task, targetFile)
                }
                val preferredPkg = preferredPlayerFlow.value
                val result = if (completedLocalFile != null) {
                    ExternalPlayerLauncher.launchFile(
                        context = appContext,
                        file = completedLocalFile,
                        fileName = targetFile.name,
                        preferredPackage = preferredPkg,
                    )
                } else {
                    val seq = settingsRepository.settings.first().sequentialStreaming
                    val streamUrl = withContext(Dispatchers.IO) {
                        TorrentForegroundService.ensureRunning(appContext)
                        downloadTaskManager.preparePlaybackPriority(task.infoHash, targetFile.index, seq)
                        downloadTaskManager.resolveDirectStreamUrl(task, targetFile.index)
                            ?: localStreamServer.buildStreamUrl(
                                infoHash = task.infoHash,
                                fileIndex = targetFile.index,
                                fileName = targetFile.name,
                            )
                    }
                    ExternalPlayerLauncher.launchStream(
                        context = appContext,
                        streamUrl = streamUrl,
                        fileName = targetFile.name,
                        preferredPackage = preferredPkg,
                    )
                }

                when (result) {
                    PlayerLaunchResult.Launched -> {
                        localStreamServer.clearBannerOnly()
                    }
                    is PlayerLaunchResult.NotFound -> {
                        if (completedLocalFile == null) {
                            downloadTaskManager.clearPlaybackPriority()
                        }
                        localStreamServer.setHandoffBanner(
                            infoHash = null,
                            fileIndex = null,
                            fileName = null,
                            streamUrl = null,
                            title = result.message,
                            subtitle = "请先安装 VLC、mpv 或 MX Player",
                            isError = true,
                        )
                    }
                }
            } finally {
                if (pendingPlayKeyFlow.value?.first == task.infoHash &&
                    pendingPlayKeyFlow.value?.second == targetFile.index
                ) {
                    pendingPlayKeyFlow.value = null
                }
            }
        }
    }

    fun dismissErrorBanner() {
        playPrepJob?.cancel()
        playPrepJob = null
        localStreamServer.clearBannerOnly()
    }

    fun openAddMagnetSheet(initialText: String = "") {
        parseJob?.cancel()
        parseJob = null
        enqueueJob?.cancel()
        enqueueJob = null
        _sheetState.value = MagnetSheetState.InputMagnet(initialText = initialText)
    }

    fun openRemoteTorrentUrl(url: String) {
        val trimmed = url.trim()
        parseJob?.cancel()
        parseJob = viewModelScope.launch {
            _sheetState.value = MagnetSheetState.Loading(magnetUri = "", isTorrentFile = true)
            val result = withContext(Dispatchers.IO) {
                linkResolverPipeline.resolveTorrentMetadata(
                    input = DownloadInput.Url(raw = trimmed),
                    context = ResolverContext(maxTorrentBytes = MAX_TORRENT_BYTES),
                )
            }
            result.onSuccess { meta ->
                val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                _sheetState.value = MagnetSheetState.Ready(
                    metadata = meta,
                    selectedIndices = autoSelected,
                    freeSpaceBytes = engineRegistry.availableFreeSpaceBytes(),
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _sheetState.value = MagnetSheetState.Error(
                    magnetUri = "",
                    message = err.message ?: "无法下载或解析远程 .torrent 文件",
                )
            }
        }
    }

    fun openLinkOrPreview(
        rawUrl: String,
        onNavigateToTasks: () -> Unit = {},
    ) {
        val trimmed = rawUrl.trim()
        when {
            isValidHttpLink(trimmed) -> directDownloadUrl(trimmed, onNavigateToTasks)
            isValidMagnetLink(trimmed) -> openMagnetPreview(trimmed)
            else -> {
                parseJob?.cancel()
                parseJob = null
                _sheetState.value = MagnetSheetState.Error(
                    magnetUri = "",
                    message = "链接格式无效，仅支持合法的 magnet: 或 http(s):// 链接",
                )
            }
        }
    }

    fun openMagnetPreview(magnetUri: String) {
        val trimmed = magnetUri.trim()
        if (!isValidMagnetLink(trimmed)) {
            parseJob?.cancel()
            parseJob = null
            _sheetState.value = MagnetSheetState.Error(
                magnetUri = "",
                message = "磁力链接缺少有效的 btih hash",
            )
            return
        }
        parseJob?.cancel()
        parseJob = viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            _sheetState.value = MagnetSheetState.Loading(magnetUri = trimmed, isTorrentFile = false)
            linkResolverPipeline.resolveTorrentMetadata(
                input = DownloadInput.Url(raw = trimmed),
                context = ResolverContext(timeoutMs = 40_000L),
            )
                .onSuccess { meta ->
                    val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                    _sheetState.value = MagnetSheetState.Ready(
                        metadata = meta,
                        selectedIndices = autoSelected,
                        freeSpaceBytes = engineRegistry.availableFreeSpaceBytes(),
                    )
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    _sheetState.value = MagnetSheetState.Error(
                        magnetUri = trimmed,
                        message = err.message ?: "解析超时",
                    )
                }
        }
    }

    fun openTorrentUri(uri: Uri) {
        parseJob?.cancel()
        parseJob = viewModelScope.launch {
            _sheetState.value = MagnetSheetState.Loading(magnetUri = "", isTorrentFile = true)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            require(total <= MAX_TORRENT_BYTES) {
                                "所选文件过大（上限 10 MB），请选择有效的 .torrent 文件"
                            }
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    } ?: error("无法读取所选文件")
                    linkResolverPipeline.resolveTorrentMetadata(
                        input = DownloadInput.LocalTorrent(uriString = uri.toString(), bytes = bytes),
                        context = ResolverContext(maxTorrentBytes = MAX_TORRENT_BYTES),
                    ).getOrThrow()
                }
            }
            result.onSuccess { meta ->
                val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                _sheetState.value = MagnetSheetState.Ready(
                    metadata = meta,
                    selectedIndices = autoSelected,
                    freeSpaceBytes = engineRegistry.availableFreeSpaceBytes(),
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _sheetState.value = MagnetSheetState.Error(
                    magnetUri = "",
                    message = err.message ?: "无法解析该 .torrent 文件",
                )
            }
        }
    }

    fun dismissSheet() {
        parseJob?.cancel()
        parseJob = null
        enqueueJob?.cancel()
        enqueueJob = null
        _sheetState.value = MagnetSheetState.Hidden
    }

    fun toggleFileSelection(index: Int) {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        val next = if (index in current.selectedIndices) {
            current.selectedIndices - index
        } else {
            current.selectedIndices + index
        }
        _sheetState.value = current.copy(selectedIndices = next)
    }

    fun toggleVideoOnlyFilter() {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        _sheetState.value = current.copy(videoOnlyFilter = !current.videoOnlyFilter)
    }

    fun selectFileIndices(indices: Collection<Int>) {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        _sheetState.value = current.copy(selectedIndices = current.selectedIndices + indices)
    }

    fun clearAllFiles() {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        _sheetState.value = current.copy(selectedIndices = emptySet())
    }

    fun directDownloadUrl(
        rawUrl: String,
        onNavigateToTasks: () -> Unit = {},
    ) {
        if (enqueueJob?.isActive == true) return
        val trimmed = rawUrl.trim()
        parseJob?.cancel()
        parseJob = null
        enqueueJob = viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = settingsRepository.settings.first().sequentialStreaming
            val res = linkResolverPipeline.resolveToSpec(
                input = DownloadInput.Url(raw = trimmed),
                sequential = seq,
                context = ResolverContext(maxTorrentBytes = MAX_TORRENT_BYTES),
            ).mapCatching { spec ->
                downloadTaskManager.enqueue(spec).getOrThrow()
            }
            res.onSuccess { started ->
                if (selectedFilterFlow.value != TaskFilter.ALL) {
                    selectedFilterFlow.value = TaskFilter.ALL
                }
                showNotice(
                    if (started.alreadyExisted) {
                        "任务已在列表中：${started.task.title}"
                    } else {
                        "已添加到任务：${started.task.title}"
                    },
                    autoDismissMs = 3_000L,
                )
                _sheetState.value = MagnetSheetState.Hidden
                onNavigateToTasks()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _sheetState.value = MagnetSheetState.Error(
                    magnetUri = if (isValidMagnetLink(trimmed)) trimmed else "",
                    message = err.message ?: "添加任务失败",
                )
            }
        }
    }

    fun confirmParsedDownload(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        streamMode: Boolean,
        onNavigateToTasks: () -> Unit = {},
    ) {
        if (enqueueJob?.isActive == true) return
        parseJob?.cancel()
        parseJob = null
        val readySnapshot = _sheetState.value as? MagnetSheetState.Ready
        if (readySnapshot != null) {
            _sheetState.value = readySnapshot.copy(isSubmitting = true)
        }
        enqueueJob = viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = streamMode || settingsRepository.settings.first().sequentialStreaming
            val res = runCatching {
                downloadTaskManager.enqueueTorrentMetadata(metadata, selectedIndices, seq)
            }
            res.onSuccess { started ->
                if (selectedFilterFlow.value != TaskFilter.ALL) {
                    selectedFilterFlow.value = TaskFilter.ALL
                }
                showNotice(
                    if (started.alreadyExisted) {
                        "任务已在列表中：${started.task.title}"
                    } else {
                        "已添加到任务：${started.task.title}"
                    },
                    autoDismissMs = 3_000L,
                )
                _sheetState.value = MagnetSheetState.Hidden
                onNavigateToTasks()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _sheetState.value = MagnetSheetState.Error(
                    magnetUri = metadata.magnetUri,
                    message = err.message ?: "添加任务失败",
                )
            }
        }
    }

    companion object {
        private const val MAX_TORRENT_BYTES = 10 * 1024 * 1024
    }
}
