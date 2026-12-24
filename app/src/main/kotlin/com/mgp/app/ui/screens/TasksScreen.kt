package com.mgp.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mgp.app.data.remote.TorrentFileClient
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.fileKindLabel
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.model.formatSpeed
import java.util.Locale
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.player.ExternalPlayerLauncher
import com.mgp.app.player.PlayerLaunchResult
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.server.StreamServerStatus
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.torrent.ParsedTorrentMetadata
import com.mgp.app.torrent.TorrentEngineRouter
import com.mgp.app.torrent.WebSeedHelper
import com.mgp.app.ui.components.liquid.LiquidMenuItem
import com.mgp.app.ui.components.liquid.LocalLiquidMenuController
import com.mgp.app.ui.components.MagnetSheetState
import com.mgp.app.ui.components.isValidHttpLink
import com.mgp.app.ui.components.isValidMagnetLink
import com.mgp.app.ui.components.liquid.translucentGlassPill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
import org.koin.androidx.compose.koinViewModel
import java.io.ByteArrayOutputStream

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

class TasksViewModel(
    private val appContext: Context,
    private val taskRepository: TaskRepository,
    private val settingsRepository: SettingsRepository,
    private val torrentEngineManager: TorrentEngineRouter,
    private val downloadTaskManager: DownloadTaskManager,
    private val localStreamServer: LocalStreamServer,
    private val torrentFileClient: TorrentFileClient? = null,
) : ViewModel() {
    private val selectedFilterFlow = MutableStateFlow(TaskFilter.ALL)
    private val sortOrderFlow = MutableStateFlow(TaskSortOrder.DEFAULT)
    private val isSelectionModeFlow = MutableStateFlow(false)
    private val selectedTaskHashesFlow = MutableStateFlow<Set<String>>(emptySet())
    private val expandedHashesFlow = MutableStateFlow<Set<String>>(emptySet())
    private val noticeBannerFlow = MutableStateFlow<String?>(null)
    private val pendingPlayKeyFlow = MutableStateFlow<Pair<String, Int?>?>(null)
    private val preferredPlayerFlow = settingsRepository.settings
        .map { it.preferredPlayerPackage }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = "",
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

    private val uiFlagsFlow = combine(
        combine(selectedFilterFlow, sortOrderFlow, isSelectionModeFlow, selectedTaskHashesFlow) {
                filter, sortOrder, isSelectionMode, selectedHashes ->
            listOf(filter, sortOrder, isSelectionMode, selectedHashes)
        },
        combine(expandedHashesFlow, noticeBannerFlow, pendingPlayKeyFlow) { expandedHashes, notice, pendingPlayKey ->
            Triple(expandedHashes, notice, pendingPlayKey)
        },
    ) { header, (expandedHashes, notice, pendingPlayKey) ->
        @Suppress("UNCHECKED_CAST")
        SelectionUiFlags(
            filter = header[0] as TaskFilter,
            sortOrder = header[1] as TaskSortOrder,
            isSelectionMode = header[2] as Boolean,
            selectedHashes = header[3] as Set<String>,
            expandedHashes = expandedHashes,
            notice = notice,
            pendingPlayKey = pendingPlayKey,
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
    private var noticeDismissJob: Job? = null

    private fun showNotice(message: String, autoDismissMs: Long? = null) {
        noticeDismissJob?.cancel()
        noticeBannerFlow.value = message
        if (autoDismissMs != null) {
            noticeDismissJob = viewModelScope.launch {
                delay(autoDismissMs)
                if (noticeBannerFlow.value == message) {
                    noticeBannerFlow.value = null
                }
            }
        }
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
        noticeDismissJob?.cancel()
        noticeBannerFlow.value = null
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
                    val useContentProxy = ExternalPlayerLauncher.isSystemHttpProxyActive(appContext)
                    if (useContentProxy) {
                        val contentUri = withContext(Dispatchers.IO) {
                            TorrentForegroundService.ensureRunning(appContext)
                            downloadTaskManager.preparePlaybackPriority(task.infoHash, targetFile.index, seq)
                            localStreamServer.buildContentStreamUri(
                                context = appContext,
                                infoHash = task.infoHash,
                                fileIndex = targetFile.index,
                                fileName = targetFile.name,
                            )
                        }
                        ExternalPlayerLauncher.launchStreamContent(
                            context = appContext,
                            contentUri = contentUri,
                            fileName = targetFile.name,
                            preferredPackage = preferredPkg,
                        )
                    } else {
                        val streamUrl = withContext(Dispatchers.IO) {
                            TorrentForegroundService.ensureRunning(appContext)
                            downloadTaskManager.preparePlaybackPriority(task.infoHash, targetFile.index, seq)
                            localStreamServer.buildStreamUrl(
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
        val client = torrentFileClient
        if (client == null) {
            _sheetState.value = MagnetSheetState.Error(
                magnetUri = "",
                message = "未初始化网络客户端，无法获取远程 .torrent 文件",
            )
            return
        }
        parseJob?.cancel()
        parseJob = viewModelScope.launch {
            _sheetState.value = MagnetSheetState.Loading(magnetUri = "", isTorrentFile = true)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = client.downloadTorrentBytes(trimmed)
                    require(bytes.isNotEmpty()) { "远程 .torrent 文件为空" }
                    require(bytes.size <= MAX_TORRENT_BYTES) {
                        "远程 .torrent 文件过大（上限 10 MB）"
                    }
                    torrentEngineManager.parseTorrentBytes(bytes).getOrThrow()
                }
            }
            result.onSuccess { meta ->
                val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                _sheetState.value = MagnetSheetState.Ready(
                    metadata = meta,
                    selectedIndices = autoSelected,
                    freeSpaceBytes = torrentEngineManager.availableFreeSpaceBytes(),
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
            torrentEngineManager.fetchMagnetMetadata(trimmed)
                .onSuccess { meta ->
                    val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                    _sheetState.value = MagnetSheetState.Ready(
                        metadata = meta,
                        selectedIndices = autoSelected,
                        freeSpaceBytes = torrentEngineManager.availableFreeSpaceBytes(),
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
                    require(bytes.isNotEmpty()) { "所选 .torrent 文件为空" }
                    torrentEngineManager.parseTorrentBytes(bytes).getOrThrow()
                }
            }
            result.onSuccess { meta ->
                val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                _sheetState.value = MagnetSheetState.Ready(
                    metadata = meta,
                    selectedIndices = autoSelected,
                    freeSpaceBytes = torrentEngineManager.availableFreeSpaceBytes(),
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
            val res = downloadTaskManager.enqueueUrl(rawUrl = trimmed, sequential = seq)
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

@Composable
fun TasksScreen(
    contentPadding: PaddingValues,
    viewModel: TasksViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val liquidMenu = LocalLiquidMenuController.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var deleteCandidate by remember { mutableStateOf<DownloadTask?>(null) }
    var deleteLocalFilesChecked by remember { mutableStateOf(false) }
    var cloudMirrorCandidate by remember { mutableStateOf<DownloadTask?>(null) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var batchDeleteLocalFiles by remember { mutableStateOf(false) }
    var showClearCompletedDialog by remember { mutableStateOf(false) }
    var clearCompletedLocalFiles by remember { mutableStateOf(false) }
    var filterAnchor by remember { mutableStateOf<Rect?>(null) }
    var sortAnchor by remember { mutableStateOf<Rect?>(null) }
    var overflowAnchor by remember { mutableStateOf<Rect?>(null) }

    BackHandler(enabled = state.isSelectionMode) {
        viewModel.exitSelectionMode()
    }

    val selectedFilter = state.selectedFilter
    val activeStatuses = remember {
        setOf(
            TaskStatus.PARSING,
            TaskStatus.WAITING,
            TaskStatus.DOWNLOADING,
            TaskStatus.PLAYABLE,
            TaskStatus.STREAMING,
        )
    }

    val allCount = state.tasks.size
    val activeCount = remember(state.tasks) { state.tasks.count { it.status in activeStatuses } }
    val playableCount = remember(state.tasks) { state.tasks.count { it.isPlayable } }
    val completedCount = remember(state.tasks) { state.tasks.count { it.status == TaskStatus.COMPLETED } }

    val incompleteTasks = remember(state.tasks) {
        state.tasks.filter { it.status != TaskStatus.COMPLETED }
    }
    val runningIncompleteTasks = remember(incompleteTasks) {
        incompleteTasks.filter { it.status in activeStatuses }
    }
    val pausedOrErrorIncompleteTasks = remember(incompleteTasks) {
        incompleteTasks.filter { it.status == TaskStatus.PAUSED || it.status == TaskStatus.ERROR }
    }
    val queuedIncompleteCount = remember(runningIncompleteTasks, state.queuedTaskIds) {
        runningIncompleteTasks.count { it.infoHash.lowercase() in state.queuedTaskIds }
    }
    val activeRunningCount = (runningIncompleteTasks.size - queuedIncompleteCount).coerceAtLeast(0)
    val totalDownloadSpeed = remember(runningIncompleteTasks) {
        runningIncompleteTasks.sumOf { it.downloadSpeedBytes }
    }
    val totalUploadSpeed = remember(runningIncompleteTasks) {
        runningIncompleteTasks.sumOf { it.uploadSpeedBytes }
    }

    val filterCounts = remember(allCount, activeCount, playableCount, completedCount) {
        mapOf(
            TaskFilter.ALL to allCount,
            TaskFilter.ACTIVE to activeCount,
            TaskFilter.PLAYABLE to playableCount,
            TaskFilter.COMPLETED to completedCount,
        )
    }

    val filteredTasks = remember(state.tasks, selectedFilter, state.sortOrder) {
        val base = when (selectedFilter) {
            TaskFilter.ALL -> state.tasks
            TaskFilter.ACTIVE -> state.tasks.filter { it.status in activeStatuses }
            TaskFilter.PLAYABLE -> state.tasks.filter { it.isPlayable }
            TaskFilter.COMPLETED -> state.tasks.filter { it.status == TaskStatus.COMPLETED }
        }
        when (state.sortOrder) {
            TaskSortOrder.DEFAULT -> base
            TaskSortOrder.PROGRESS -> base.sortedByDescending { it.progress }
            TaskSortOrder.SIZE -> base.sortedByDescending { it.totalBytes }
        }
    }

    val allVisibleSelected = filteredTasks.isNotEmpty() &&
        filteredTasks.all { it.infoHash in state.selectedTaskHashes }

    val backgroundColor = MaterialTheme.colorScheme.background
    val topInset = contentPadding.calculateTopPadding()
    val tasksBackdrop = rememberLayerBackdrop {
        drawRect(backgroundColor)
        drawContent()
    }
    val floatingTopPadding = topInset + 10.dp + 44.dp + 12.dp
    val showGroupHeader = !state.isSelectionMode &&
        (selectedFilter == TaskFilter.ALL || selectedFilter == TaskFilter.ACTIVE) &&
        incompleteTasks.isNotEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed scrolling layer behind floating Liquid Glass toolbar
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(tasksBackdrop),
        ) {
            if (filteredTasks.isEmpty()) {
                val (emptyTitle, emptyBody) = when (selectedFilter) {
                    TaskFilter.ALL -> "暂无下载任务" to
                        "从搜索页选择资源或点击右下角 + 添加磁力 / 种子，文件将保存至 Download/mgp/ 并支持边下边播。"
                    TaskFilter.ACTIVE -> "当前没有进行中的任务" to
                        "已暂停或已完成的任务可在「全部」中查看，或恢复暂停的任务继续下载。"
                    TaskFilter.PLAYABLE -> "暂无可播放任务" to
                        "任务完成首尾元数据缓冲或下载完成后，将自动出现在这里。"
                    TaskFilter.COMPLETED -> "暂无已完成任务" to
                        "下载完成的磁力或直链资源会归档在此处。"
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = floatingTopPadding,
                        bottom = contentPadding.calculateBottomPadding(),
                    ),
                ) {
                    item {
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(20.dp)) {
                                Text(
                                    text = emptyTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = emptyBody,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (selectedFilter != TaskFilter.ALL && state.tasks.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(12.dp))
                                    FilledTonalButton(
                                        onClick = { viewModel.setFilter(TaskFilter.ALL) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text("查看全部 (${state.tasks.size})", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = floatingTopPadding,
                        bottom = contentPadding.calculateBottomPadding() +
                            if (state.isSelectionMode) 60.dp else 0.dp,
                    ),
                ) {
                    if (showGroupHeader) {
                        item(key = "group_status_header") {
                            val summaryText = if (runningIncompleteTasks.isNotEmpty()) {
                                buildString {
                                    append("下载中 $activeRunningCount")
                                    if (queuedIncompleteCount > 0) {
                                        append(" · 排队 $queuedIncompleteCount")
                                    }
                                    append(" · ↓ ${formatSpeed(totalDownloadSpeed)}")
                                    if (totalUploadSpeed > 0L ||
                                        runningIncompleteTasks.any { it.providerType == DownloadProviderType.TORRENT }
                                    ) {
                                        append(" · ↑ ${formatSpeed(totalUploadSpeed)}")
                                    }
                                }
                            } else {
                                "已暂停 ${pausedOrErrorIncompleteTasks.size} 个任务"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(32.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = summaryText,
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(
                                    onClick = {
                                        if (runningIncompleteTasks.isNotEmpty()) {
                                            viewModel.pauseAll()
                                        } else {
                                            viewModel.resumeAll()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text(
                                        text = if (runningIncompleteTasks.isNotEmpty()) "全部暂停" else "全部继续",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }

                    items(filteredTasks, key = { it.infoHash }) { task ->
                        val pendingFileIndex = if (state.pendingPlayKey?.first == task.infoHash) {
                            state.pendingPlayKey?.second
                        } else {
                            null
                        }
                        val isQueued = task.infoHash.lowercase() in state.queuedTaskIds
                        SwipeableTaskItem(
                            task = task,
                            isQueued = isQueued,
                            isSelectionMode = state.isSelectionMode,
                            isSelected = task.infoHash in state.selectedTaskHashes,
                            expanded = task.infoHash in state.expandedTaskHashes,
                            isLaunchingPlay = state.pendingPlayKey?.first == task.infoHash,
                            pendingPlayFileIndex = pendingFileIndex,
                            modifier = Modifier.animateItem(),
                            onToggleExpand = { viewModel.toggleExpanded(task.infoHash) },
                            onEnterSelectionMode = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.enterSelectionMode(task.infoHash)
                            },
                            onToggleSelection = { viewModel.toggleTaskSelection(task.infoHash) },
                            onPause = { viewModel.pauseTask(task.infoHash) },
                            onResume = { viewModel.resumeTask(task.infoHash) },
                            onPlayFile = { file -> viewModel.playTaskFile(task, file) },
                            onCopyLink = {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("mgp_link", task.magnetUri))
                                viewModel.notifyLinkCopied()
                            },
                            onEditCloudMirror = { cloudMirrorCandidate = task },
                            onRequestDelete = {
                                deleteLocalFilesChecked = false
                                deleteCandidate = task
                            },
                        )
                    }
                }
            }
        }

        // Soft top vertical gradient scrim behind status bar & floating toolbar
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topInset + 54.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            backgroundColor.copy(alpha = 0.78f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Floating macOS/iOS 26 Liquid Glass toolbar refracting scrolling task cards underneath
        val glassSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.68f)
        val filteredGlassColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.76f)
        if (state.isSelectionMode) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topInset + 10.dp, start = 20.dp, end = 20.dp)
                    .fillMaxWidth()
                    .height(44.dp)
                    .drawBackdrop(
                        backdrop = tasksBackdrop,
                        shape = { Capsule() },
                        effects = {
                            vibrancy()
                            blur(10f.dp.toPx())
                            lens(14f.dp.toPx(), 20f.dp.toPx())
                        },
                        highlight = { Highlight.Default.copy(alpha = 0.65f) },
                        shadow = { Shadow(alpha = 0.18f) },
                        onDrawSurface = { drawRect(glassSurfaceColor) },
                    )
                    .clip(Capsule())
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = viewModel::exitSelectionMode,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "退出多选",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "已选 ${state.selectedTaskHashes.size} 项",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                TextButton(
                    onClick = {
                        if (allVisibleSelected) {
                            viewModel.clearTaskSelection()
                        } else {
                            viewModel.selectAllVisible(filteredTasks.map { it.infoHash })
                        }
                    },
                    enabled = filteredTasks.isNotEmpty(),
                ) {
                    Text(
                        text = if (allVisibleSelected) "取消全选" else "全选",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topInset + 10.dp, start = 20.dp, end = 20.dp)
                    .fillMaxWidth()
                    .height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val selectedCount = filterCounts[selectedFilter] ?: 0
                val filterChipText = if (selectedCount > 0) {
                    "${selectedFilter.label} $selectedCount"
                } else {
                    selectedFilter.label
                }
                val isFiltered = selectedFilter != TaskFilter.ALL
                val filterTintColor = if (isFiltered) filteredGlassColor else glassSurfaceColor

                // Left floating glass capsule: Filter selector
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .onGloballyPositioned { filterAnchor = it.boundsInRoot() }
                        .drawBackdrop(
                            backdrop = tasksBackdrop,
                            shape = { Capsule() },
                            effects = {
                                vibrancy()
                                blur(10f.dp.toPx())
                                lens(14f.dp.toPx(), 20f.dp.toPx())
                            },
                            highlight = { Highlight.Default.copy(alpha = 0.65f) },
                            shadow = { Shadow(alpha = 0.18f) },
                            onDrawSurface = { drawRect(filterTintColor) },
                        )
                        .clip(Capsule())
                        .clickable {
                            filterAnchor?.let { anchor ->
                                liquidMenu?.show(
                                    anchorBoundsInRoot = anchor,
                                    alignEnd = false,
                                    items = TaskFilter.entries.map { filter ->
                                        val count = filterCounts[filter] ?: 0
                                        val itemLabel = if (count > 0) {
                                            "${filter.label} ($count)"
                                        } else {
                                            filter.label
                                        }
                                        LiquidMenuItem(
                                            label = itemLabel,
                                            selected = filter == selectedFilter,
                                            onClick = { viewModel.setFilter(filter) },
                                        )
                                    },
                                )
                            }
                        }
                        .padding(start = 16.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = filterChipText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isFiltered) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "筛选任务状态",
                        tint = if (isFiltered) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Right floating glass capsule: Grouped toolbar actions
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .drawBackdrop(
                            backdrop = tasksBackdrop,
                            shape = { Capsule() },
                            effects = {
                                vibrancy()
                                blur(10f.dp.toPx())
                                lens(14f.dp.toPx(), 20f.dp.toPx())
                            },
                            highlight = { Highlight.Default.copy(alpha = 0.65f) },
                            shadow = { Shadow(alpha = 0.18f) },
                            onDrawSurface = { drawRect(glassSurfaceColor) },
                        )
                        .clip(Capsule())
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    IconButton(
                        onClick = { viewModel.enterSelectionMode() },
                        enabled = state.tasks.isNotEmpty(),
                        modifier = Modifier.size(38.dp),
                    ) {
                        val checklistEnabled = state.tasks.isNotEmpty()
                        Icon(
                            imageVector = Icons.Rounded.Checklist,
                            contentDescription = "多选管理",
                            tint = if (checklistEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            sortAnchor?.let { anchor ->
                                liquidMenu?.show(
                                    anchorBoundsInRoot = anchor,
                                    alignEnd = true,
                                    items = TaskSortOrder.entries.map { order ->
                                        LiquidMenuItem(
                                            label = order.label,
                                            selected = order == state.sortOrder,
                                            onClick = { viewModel.setSortOrder(order) },
                                        )
                                    },
                                )
                            }
                        },
                        enabled = state.tasks.size > 1,
                        modifier = Modifier
                            .size(38.dp)
                            .onGloballyPositioned { sortAnchor = it.boundsInRoot() },
                    ) {
                        val sortEnabled = state.tasks.size > 1
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "排序",
                            tint = if (sortEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            overflowAnchor?.let { anchor ->
                                val menuItems = buildList {
                                    if (runningIncompleteTasks.isNotEmpty()) {
                                        add(
                                            LiquidMenuItem(
                                                label = "全部暂停",
                                                icon = Icons.Rounded.Pause,
                                                onClick = viewModel::pauseAll,
                                            ),
                                        )
                                    } else if (pausedOrErrorIncompleteTasks.isNotEmpty()) {
                                        add(
                                            LiquidMenuItem(
                                                label = "全部继续",
                                                icon = Icons.Rounded.PlayArrow,
                                                onClick = viewModel::resumeAll,
                                            ),
                                        )
                                    }
                                    if (completedCount > 0) {
                                        add(
                                            LiquidMenuItem(
                                                label = "清理已完成",
                                                icon = Icons.Rounded.DeleteSweep,
                                                isDestructive = true,
                                                onClick = {
                                                    clearCompletedLocalFiles = false
                                                    showClearCompletedDialog = true
                                                },
                                            ),
                                        )
                                    }
                                }
                                if (menuItems.isNotEmpty()) {
                                    liquidMenu?.show(
                                        anchorBoundsInRoot = anchor,
                                        alignEnd = true,
                                        items = menuItems,
                                    )
                                }
                            }
                        },
                        enabled = incompleteTasks.isNotEmpty() || completedCount > 0,
                        modifier = Modifier
                            .size(38.dp)
                            .onGloballyPositioned { overflowAnchor = it.boundsInRoot() },
                    ) {
                        val overflowEnabled = incompleteTasks.isNotEmpty() || completedCount > 0
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "更多操作",
                            tint = if (overflowEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Liquid Glass batch action dock during multi-select mode
        AnimatedVisibility(
            visible = state.isSelectionMode,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp)
                .padding(bottom = (contentPadding.calculateBottomPadding() - 12.dp).coerceAtLeast(16.dp)),
        ) {
            val hasSelection = state.selectedTaskHashes.isNotEmpty()
            Row(
                modifier = Modifier
                    .translucentGlassPill(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = viewModel::resumeSelected,
                    enabled = hasSelection,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("继续", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = viewModel::pauseSelected,
                    enabled = hasSelection,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("暂停", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = {
                        batchDeleteLocalFiles = false
                        showBatchDeleteDialog = true
                    },
                    enabled = hasSelection,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("删除", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                }
            }
        }

        // Non-displacing bottom floating overlay for notices or launcher errors
        val overlayMessage = when {
            state.streamStatus.isError -> {
                if (state.streamStatus.statusSubtitle.isNotBlank()) {
                    "${state.streamStatus.statusTitle}：${state.streamStatus.statusSubtitle}"
                } else {
                    state.streamStatus.statusTitle
                }
            }
            !state.noticeBanner.isNullOrBlank() -> state.noticeBanner.orEmpty()
            else -> null
        }
        AnimatedVisibility(
            visible = overlayMessage != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp)
                .padding(bottom = contentPadding.calculateBottomPadding() - 8.dp),
        ) {
            overlayMessage?.let { msg ->
                Surface(
                    shape = CircleShape,
                    color = if (state.streamStatus.isError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.inverseSurface
                    },
                    contentColor = if (state.streamStatus.isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.inverseOnSurface
                    },
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.streamStatus.isError) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (state.streamStatus.isError) {
                                    viewModel.dismissErrorBanner()
                                } else {
                                    viewModel.dismissNotice()
                                }
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭提示",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    deleteCandidate?.let { candidate ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("删除任务") },
            text = {
                Column {
                    Text(
                        text = candidate.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { deleteLocalFilesChecked = !deleteLocalFilesChecked }
                            .padding(vertical = 4.dp),
                    ) {
                        Checkbox(
                            checked = deleteLocalFilesChecked,
                            onCheckedChange = { deleteLocalFilesChecked = it },
                        )
                        Text(
                            text = "同时删除 Download/mgp/ 下的本地文件",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteTask(candidate, deleteLocalFilesChecked)
                        deleteCandidate = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("确认删除", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showBatchDeleteDialog) {
        val selectedCount = state.selectedTaskHashes.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteDialog = false },
            title = { Text("批量删除 ($selectedCount 项)") },
            text = {
                Column {
                    Text(
                        text = "确认移除选中的 $selectedCount 个下载任务？",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { batchDeleteLocalFiles = !batchDeleteLocalFiles }
                            .padding(vertical = 4.dp),
                    ) {
                        Checkbox(
                            checked = batchDeleteLocalFiles,
                            onCheckedChange = { batchDeleteLocalFiles = it },
                        )
                        Text(
                            text = "同时删除 Download/mgp/ 下的本地文件",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteSelected(batchDeleteLocalFiles)
                        showBatchDeleteDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("确认删除", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showClearCompletedDialog) {
        AlertDialog(
            onDismissRequest = { showClearCompletedDialog = false },
            title = { Text("清理已完成任务 ($completedCount 项)") },
            text = {
                Column {
                    Text(
                        text = "将已完成的下载记录移出列表，正在下载或暂停的任务不受影响。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { clearCompletedLocalFiles = !clearCompletedLocalFiles }
                            .padding(vertical = 4.dp),
                    ) {
                        Checkbox(
                            checked = clearCompletedLocalFiles,
                            onCheckedChange = { clearCompletedLocalFiles = it },
                        )
                        Text(
                            text = "同时删除 Download/mgp/ 下的本地文件",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearCompletedTasks(clearCompletedLocalFiles)
                        showClearCompletedDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("清理", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCompletedDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    cloudMirrorCandidate?.let { target ->
        var mirrorInput by remember(target.infoHash, target.cloudMirrorUrl) {
            mutableStateOf(target.cloudMirrorUrl.orEmpty())
        }
        val trimmed = mirrorInput.trim()
        val valid = trimmed.isEmpty() ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        val embeddedWs = remember(target.magnetUri) {
            WebSeedHelper.extractWebSeedsFromMagnet(target.magnetUri)
        }
        AlertDialog(
            onDismissRequest = { cloudMirrorCandidate = null },
            title = { Text("绑定加速源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "可粘贴该视频的 HTTP/HTTPS 直链（支持 AList / NAS / WebDAV / 网盘直链）或以 / 结尾的 BEP 19 WebSeed 目录地址。Seek 时未缓存片段将直接走 HTTP Range 秒开。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (embeddedWs.isNotEmpty()) {
                        Text(
                            text = "磁力链接已自带 ${embeddedWs.size} 个 WebSeed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    OutlinedTextField(
                        value = mirrorInput,
                        onValueChange = { mirrorInput = it },
                        label = { Text("HTTP/HTTPS 加速直链或 WebSeed") },
                        placeholder = { Text("https://example.com/video.mp4") },
                        singleLine = true,
                        isError = !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateTaskCloudMirror(target.infoHash, trimmed.ifBlank { null })
                        cloudMirrorCandidate = null
                    },
                    enabled = valid,
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!target.cloudMirrorUrl.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                viewModel.updateTaskCloudMirror(target.infoHash, null)
                                cloudMirrorCandidate = null
                            },
                        ) {
                            Text("清除", maxLines = 1, softWrap = false)
                        }
                    }
                    TextButton(onClick = { cloudMirrorCandidate = null }) {
                        Text("取消", maxLines = 1, softWrap = false)
                    }
                }
            },
        )
    }
}

private fun formatProgressPercent(progress: Float): String {
    val pct = (progress * 100f).coerceIn(0f, 100f)
    return when {
        pct <= 0f -> "0%"
        pct >= 99.95f -> "100%"
        else -> String.format(Locale.US, "%.1f%%", pct)
    }
}

private fun formatEta(remainingBytes: Long, speedBytes: Long): String? {
    if (remainingBytes <= 0L || speedBytes <= 0L) return null
    val seconds = (remainingBytes / speedBytes).coerceAtLeast(1L)
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return when {
        hours > 0L -> "${hours}h${minutes}m"
        minutes > 0L -> "${minutes}m${secs}s"
        else -> "${secs}s"
    }
}

@Composable
private fun TaskMetricItem(
    icon: ImageVector,
    label: String,
    tint: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SwipeableTaskItem(
    task: DownloadTask,
    isQueued: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    expanded: Boolean,
    isLaunchingPlay: Boolean,
    pendingPlayFileIndex: Int?,
    modifier: Modifier = Modifier,
    onToggleExpand: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onToggleSelection: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlayFile: (TorrentFileEntry?) -> Unit,
    onCopyLink: () -> Unit,
    onEditCloudMirror: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val dismissState = rememberSwipeToDismissBoxState(
        initialValue = SwipeToDismissBoxValue.Settled,
        positionalThreshold = { totalDistance -> totalDistance * 0.35f },
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier.fillMaxWidth(),
        gesturesEnabled = !isSelectionMode,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = !isSelectionMode,
        onDismiss = { dismissValue ->
            if (dismissValue == SwipeToDismissBoxValue.EndToStart) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onRequestDelete()
                scope.launch { dismissState.reset() }
            }
        },
        backgroundContent = {
            val isLeftSwipe = dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val isThresholdReached = dismissState.targetValue == SwipeToDismissBoxValue.EndToStart
            val bgColor by animateColorAsState(
                targetValue = when {
                    !isLeftSwipe -> Color.Transparent
                    isThresholdReached -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.errorContainer
                },
                label = "swipe_delete_bg",
            )
            val fgColor = if (isThresholdReached) {
                MaterialTheme.colorScheme.onError
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            }
            val iconScale by animateFloatAsState(
                targetValue = if (isThresholdReached) 1.15f else 0.92f,
                label = "swipe_delete_icon_scale",
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.shapes.large)
                    .background(bgColor)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                if (isLeftSwipe) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (isThresholdReached) "松手删除" else "左滑删除",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = fgColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除任务",
                            tint = fgColor,
                            modifier = Modifier
                                .size(22.dp)
                                .scale(iconScale),
                        )
                    }
                }
            }
        },
    ) {
        TaskCard(
            task = task,
            isQueued = isQueued,
            isSelectionMode = isSelectionMode,
            isSelected = isSelected,
            expanded = expanded,
            isLaunchingPlay = isLaunchingPlay,
            pendingPlayFileIndex = pendingPlayFileIndex,
            onToggleExpand = onToggleExpand,
            onEnterSelectionMode = onEnterSelectionMode,
            onToggleSelection = onToggleSelection,
            onPause = onPause,
            onResume = onResume,
            onPlayFile = onPlayFile,
            onCopyLink = onCopyLink,
            onEditCloudMirror = onEditCloudMirror,
            onRequestDelete = onRequestDelete,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(
    task: DownloadTask,
    isQueued: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    expanded: Boolean,
    isLaunchingPlay: Boolean,
    pendingPlayFileIndex: Int?,
    modifier: Modifier = Modifier,
    onToggleExpand: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onToggleSelection: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlayFile: (TorrentFileEntry?) -> Unit,
    onCopyLink: () -> Unit,
    onEditCloudMirror: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val subtaskFiles = remember(task.files) {
        task.files.filter { it.selected }.ifEmpty { task.files }
    }
    val hasSubtasks = subtaskFiles.size > 1
    val completedSubtaskCount = remember(subtaskFiles) {
        subtaskFiles.count { it.sizeBytes > 0L && it.downloadedBytes >= it.sizeBytes }
    }
    val liquidMenu = LocalLiquidMenuController.current
    var menuAnchor by remember { mutableStateOf<Rect?>(null) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "expand_chevron_rotation",
    )
    val animatedProgress by animateFloatAsState(
        targetValue = task.progress,
        label = "task_progress",
    )

    val isPaused = task.status == TaskStatus.PAUSED
    val isError = task.status == TaskStatus.ERROR
    val isCompleted = task.status == TaskStatus.COMPLETED ||
        (task.status != TaskStatus.PAUSED && task.status != TaskStatus.ERROR &&
            task.totalBytes > 0L && task.downloadedBytes >= task.totalBytes)
    val isParsing = task.status == TaskStatus.PARSING
    val isWaiting = task.status == TaskStatus.WAITING
    val hasAcceleratedSeed = remember(task.cloudMirrorUrl, task.magnetUri) {
        !task.cloudMirrorUrl.isNullOrBlank() ||
            WebSeedHelper.extractWebSeedsFromMagnet(task.magnetUri).isNotEmpty()
    }
    val protocolTag = when {
        task.providerType == DownloadProviderType.HTTP -> "HTTPS"
        hasAcceleratedSeed -> "BT·加速"
        else -> "BT"
    }
    val showPlayableDot = !isCompleted && !isPaused && !isError && task.isPlayable

    val etaText = if (!isPaused && !isError && !isCompleted && task.totalBytes > task.downloadedBytes) {
        formatEta(task.totalBytes - task.downloadedBytes, task.downloadSpeedBytes)
    } else {
        null
    }

    val progressBytesText = when {
        isCompleted && task.totalBytes > 0L -> formatBytes(task.totalBytes)
        task.totalBytes > 0L -> "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
        task.downloadedBytes > 0L -> formatBytes(task.downloadedBytes)
        else -> ""
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = when {
                isSelectionMode && isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                isPaused -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surfaceContainer
            },
        ),
        border = when {
            isSelectionMode && isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            isPaused -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            else -> null
        },
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = {
                    when {
                        isSelectionMode -> onToggleSelection()
                        hasSubtasks -> onToggleExpand()
                    }
                },
                onLongClick = {
                    if (!isSelectionMode) {
                        onEnterSelectionMode()
                    } else {
                        onToggleSelection()
                    }
                },
            ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            // Layer 1: Title + Lightweight Protocol Tag + More Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isPaused) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (showPlayableDot) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                            Text(
                                text = protocolTag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (isSelectionMode) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleSelection() },
                            modifier = Modifier.size(30.dp),
                        )
                    } else {
                        IconButton(
                            onClick = {
                                menuAnchor?.let { anchor ->
                                    val menuItems = buildList {
                                        if (task.providerType == DownloadProviderType.TORRENT) {
                                            add(
                                                LiquidMenuItem(
                                                    label = "绑定加速源",
                                                    icon = Icons.Rounded.Bolt,
                                                    onClick = onEditCloudMirror,
                                                ),
                                            )
                                        }
                                        add(
                                            LiquidMenuItem(
                                                label = "复制链接",
                                                icon = Icons.Rounded.ContentCopy,
                                                onClick = onCopyLink,
                                            ),
                                        )
                                        add(
                                            LiquidMenuItem(
                                                label = "删除任务",
                                                icon = Icons.Rounded.DeleteOutline,
                                                isDestructive = true,
                                                onClick = onRequestDelete,
                                            ),
                                        )
                                    }
                                    liquidMenu?.show(
                                        anchorBoundsInRoot = anchor,
                                        alignEnd = true,
                                        items = menuItems,
                                    )
                                }
                            },
                            modifier = Modifier
                                .size(30.dp)
                                .onGloballyPositioned { menuAnchor = it.boundsInRoot() },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "更多操作",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Layer 2: Progress Bar + Percentage on SAME Row, then Metadata Row (tabular-nums)
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isParsing || (isWaiting && task.totalBytes <= 0L)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(CircleShape),
                        color = if (isParsing) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(CircleShape),
                        color = when {
                            isPaused -> MaterialTheme.colorScheme.outline
                            isError -> MaterialTheme.colorScheme.error
                            isCompleted -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.primary
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
                if (task.totalBytes > 0L) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = formatProgressPercent(task.progress),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = when {
                            isPaused -> MaterialTheme.colorScheme.onSurfaceVariant
                            isError -> MaterialTheme.colorScheme.error
                            isCompleted -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.primary
                        },
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        isParsing -> {
                            if (task.peers > 0) {
                                TaskMetricItem(
                                    icon = Icons.Rounded.Hub,
                                    label = "${task.peers}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "解析元数据中",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        isWaiting && isQueued -> {
                            TaskMetricItem(
                                icon = Icons.Rounded.Schedule,
                                label = "排队中",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        isError -> {
                            Text(
                                text = "失败 · ${task.errorMessage ?: "请重试"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        isPaused -> {
                            Text(
                                text = "已暂停",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        isCompleted -> {
                            Text(
                                text = "已完成",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        else -> {
                            if (task.providerType == DownloadProviderType.TORRENT) {
                                TaskMetricItem(
                                    icon = Icons.Rounded.Hub,
                                    label = "${task.peers}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = if (task.providerType == DownloadProviderType.TORRENT || task.uploadSpeedBytes > 0L) {
                                    "↓ ${formatSpeed(task.downloadSpeedBytes)}"
                                } else {
                                    formatSpeed(task.downloadSpeedBytes)
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                            if (task.providerType == DownloadProviderType.TORRENT || task.uploadSpeedBytes > 0L) {
                                Text(
                                    text = "↑ ${formatSpeed(task.uploadSpeedBytes)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (etaText != null) {
                                TaskMetricItem(
                                    icon = Icons.Rounded.Schedule,
                                    label = etaText,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (progressBytesText.isNotEmpty()) {
                    Text(
                        text = progressBytesText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // Layer 3: Merged Subtask Pill (left) + Tonal Icon Control & Filled Play (right)
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (hasSubtasks) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onToggleExpand),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (isCompleted) {
                                    "${subtaskFiles.size} 个文件"
                                } else {
                                    "$completedSubtaskCount/${subtaskFiles.size} 文件"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "收起子任务" else "展开子任务",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                if (!isSelectionMode) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            isPaused -> {
                                FilledTonalIconButton(
                                    onClick = onResume,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Download,
                                        contentDescription = "继续",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            isError -> {
                                FilledTonalIconButton(
                                    onClick = onResume,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "重试",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            isCompleted -> Unit
                            else -> {
                                FilledTonalIconButton(
                                    onClick = onPause,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Pause,
                                        contentDescription = "暂停",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        if (task.files.any { it.isVideo }) {
                            Button(
                                onClick = { onPlayFile(null) },
                                enabled = !isPaused && !isLaunchingPlay && (task.isPlayable || task.downloadedBytes > 0L),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(38.dp),
                            ) {
                                if (isLaunchingPlay) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "播放",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && subtaskFiles.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    subtaskFiles.forEach { file ->
                        SubtaskProgressRow(
                            file = file,
                            isParentPaused = isPaused,
                            isParentError = isError,
                            isParentCompleted = isCompleted,
                            isLaunchingPlay = pendingPlayFileIndex == file.index,
                            onPlay = { onPlayFile(file) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtaskProgressRow(
    file: TorrentFileEntry,
    isParentPaused: Boolean,
    isParentError: Boolean,
    isParentCompleted: Boolean,
    isLaunchingPlay: Boolean,
    onPlay: () -> Unit,
) {
    val isFileDone = isParentCompleted || (file.sizeBytes > 0L && file.downloadedBytes >= file.sizeBytes)
    val animatedFileProgress by animateFloatAsState(
        targetValue = if (isFileDone) 1f else file.progress,
        label = "subtask_progress_${file.index}",
    )

    val kind = remember(file.path) { fileKindLabel(file.path) }
    val leadingIcon = when {
        file.isVideo -> Icons.Rounded.Movie
        kind == "字幕" -> Icons.Rounded.Subtitles
        else -> Icons.Rounded.Description
    }

    val statusText: String
    val statusColor: Color
    when {
        isFileDone -> {
            statusText = "已完成"
            statusColor = MaterialTheme.colorScheme.secondary
        }
        isParentError -> {
            statusText = "失败"
            statusColor = MaterialTheme.colorScheme.error
        }
        isParentPaused -> {
            statusText = "已暂停"
            statusColor = MaterialTheme.colorScheme.onSurfaceVariant
        }
        file.downloadedBytes > 0L -> {
            statusText = "下载中"
            statusColor = MaterialTheme.colorScheme.primary
        }
        else -> {
            statusText = "等待中"
            statusColor = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    val canTapToPlay = file.isVideo && !isParentPaused && !isLaunchingPlay
    val innerShape = RoundedCornerShape(12.dp)

    Surface(
        shape = innerShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clip(innerShape)
            .then(
                if (canTapToPlay) {
                    Modifier.clickable(onClick = onPlay)
                } else {
                    Modifier
                },
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isLaunchingPlay) {
                    Spacer(modifier = Modifier.width(8.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else if (!file.isVideo) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = kind,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LinearProgressIndicator(
                    progress = { animatedFileProgress },
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(CircleShape),
                    color = when {
                        isParentError -> MaterialTheme.colorScheme.error
                        isParentPaused -> MaterialTheme.colorScheme.outline
                        isFileDone -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    },
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = formatProgressPercent(if (isFileDone) 1f else file.progress),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = statusColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = buildString {
                    append(statusText)
                    append(" · ")
                    if (file.sizeBytes > 0L) {
                        append("${formatBytes(file.downloadedBytes)} / ${formatBytes(file.sizeBytes)}")
                    } else {
                        append(formatBytes(file.downloadedBytes))
                    }
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
