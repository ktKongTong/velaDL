package com.mgp.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.model.formatSpeed
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.player.ExternalPlayerLauncher
import com.mgp.app.player.PlayerLaunchResult
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.server.StreamServerStatus
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.torrent.ParsedTorrentMetadata
import com.mgp.app.torrent.TorrentEngineManager
import com.mgp.app.ui.components.MagnetSheetState
import com.mgp.app.ui.components.translucentGlassPill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

enum class TaskFilter(val label: String) {
    ALL("全部"),
    ACTIVE("下载中"),
    PLAYABLE("可播放"),
    COMPLETED("已完成"),
}

data class TasksUiState(
    val tasks: List<DownloadTask> = emptyList(),
    val streamStatus: StreamServerStatus = StreamServerStatus(),
    val selectedFilter: TaskFilter = TaskFilter.ALL,
    val expandedTaskHashes: Set<String> = emptySet(),
)

class TasksViewModel(
    private val appContext: Context,
    private val taskRepository: TaskRepository,
    private val settingsRepository: SettingsRepository,
    private val torrentEngineManager: TorrentEngineManager,
    private val downloadTaskManager: DownloadTaskManager,
    private val localStreamServer: LocalStreamServer,
) : ViewModel() {
    private val selectedFilterFlow = MutableStateFlow(TaskFilter.ALL)
    private val expandedHashesFlow = MutableStateFlow<Set<String>>(emptySet())

    val uiState: StateFlow<TasksUiState> = combine(
        taskRepository.observeTasks(),
        localStreamServer.status,
        selectedFilterFlow,
        expandedHashesFlow,
    ) { tasks, streamStatus, filter, expandedHashes ->
        TasksUiState(
            tasks = tasks,
            streamStatus = streamStatus,
            selectedFilter = filter,
            expandedTaskHashes = expandedHashes,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TasksUiState(),
    )

    private val _sheetState = MutableStateFlow<MagnetSheetState>(MagnetSheetState.Hidden)
    val sheetState: StateFlow<MagnetSheetState> = _sheetState
    private var parseJob: Job? = null
    private var playPrepJob: Job? = null

    fun setFilter(filter: TaskFilter) {
        selectedFilterFlow.value = filter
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

    fun deleteTask(infoHash: String, deleteLocalFiles: Boolean) {
        viewModelScope.launch {
            if (localStreamServer.status.value.activeInfoHash == infoHash) {
                playPrepJob?.cancel()
                playPrepJob = null
                localStreamServer.clearBannerOnly()
            }
            expandedHashesFlow.update { it - infoHash }
            downloadTaskManager.deleteTask(infoHash, deleteLocalFiles)
        }
    }

    fun playTaskFile(task: DownloadTask, fileEntry: TorrentFileEntry? = null) {
        playPrepJob?.cancel()
        playPrepJob = viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val targetFile = fileEntry ?: task.files
                .filter { it.isVideo && it.selected }
                .maxByOrNull { it.sizeBytes }
                ?: task.files.firstOrNull { it.isVideo }
                ?: task.files.firstOrNull()

            if (targetFile == null) {
                localStreamServer.setHandoffBanner(
                    infoHash = task.infoHash,
                    fileIndex = null,
                    fileName = task.title,
                    streamUrl = null,
                    title = "等待解析文件列表",
                    subtitle = "元数据就绪后即可播放",
                    isError = true,
                )
                return@launch
            }

            downloadTaskManager.boostFileForPlayback(task.infoHash, targetFile.index)
            val streamUrl = localStreamServer.buildStreamUrl(
                infoHash = task.infoHash,
                fileIndex = targetFile.index,
                fileName = targetFile.name,
            )

            // Guard cold-start torrent playback until head/tail metadata is buffered so external players don't hit EOF on header probes
            var readyToLaunch = task.providerType == DownloadProviderType.HTTP ||
                task.isPlayable ||
                targetFile.playable

            if (!readyToLaunch) {
                localStreamServer.setHandoffBanner(
                    infoHash = task.infoHash,
                    fileIndex = targetFile.index,
                    fileName = targetFile.name,
                    streamUrl = streamUrl,
                    title = "正在缓冲首尾元数据...",
                    subtitle = targetFile.name,
                    isError = false,
                )

                val deadlineMs = System.currentTimeMillis() + 6_000L
                while (isActive && System.currentTimeMillis() < deadlineMs) {
                    val latest = taskRepository.getTask(task.infoHash)
                    val latestFile = latest?.files?.firstOrNull { it.index == targetFile.index }
                    if (latest?.isPlayable == true || latestFile?.playable == true) {
                        readyToLaunch = true
                        break
                    }
                    delay(350L)
                }

                if (!readyToLaunch) {
                    val latest = taskRepository.getTask(task.infoHash)
                    val latestFile = latest?.files?.firstOrNull { it.index == targetFile.index }
                    if ((latestFile?.downloadedBytes ?: 0L) <= 0L) {
                        localStreamServer.setHandoffBanner(
                            infoHash = task.infoHash,
                            fileIndex = targetFile.index,
                            fileName = targetFile.name,
                            streamUrl = null,
                            title = "首尾元数据暂未就绪",
                            subtitle = "请等待任务连接更多节点并缓冲后再试",
                            isError = true,
                        )
                        return@launch
                    }
                }
            }

            val preferredPkg = settingsRepository.settings.first().preferredPlayerPackage
            when (
                val result = ExternalPlayerLauncher.launchStream(
                    context = appContext,
                    streamUrl = streamUrl,
                    fileName = targetFile.name,
                    preferredPackage = preferredPkg,
                )
            ) {
                is PlayerLaunchResult.Launched -> {
                    localStreamServer.setHandoffBanner(
                        infoHash = task.infoHash,
                        fileIndex = targetFile.index,
                        fileName = targetFile.name,
                        streamUrl = streamUrl,
                        title = result.bannerText,
                        subtitle = "流服务运行中 · 127.0.0.1:${localStreamServer.status.value.port}",
                        isError = false,
                    )
                }
                is PlayerLaunchResult.NotFound -> {
                    localStreamServer.setHandoffBanner(
                        infoHash = null,
                        fileIndex = null,
                        fileName = null,
                        streamUrl = null,
                        title = result.bannerText,
                        subtitle = "请先安装 VLC、mpv 或 MX Player",
                        isError = true,
                    )
                }
            }
        }
    }

    fun stopStreamingBanner() {
        playPrepJob?.cancel()
        playPrepJob = null
        localStreamServer.clearBannerOnly()
    }

    fun openAddMagnetSheet() {
        parseJob?.cancel()
        parseJob = null
        _sheetState.value = MagnetSheetState.InputMagnet()
    }

    fun openLinkOrPreview(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            directDownloadUrl(trimmed)
            return
        }
        openMagnetPreview(trimmed)
    }

    fun openMagnetPreview(magnetUri: String) {
        parseJob?.cancel()
        parseJob = viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            _sheetState.value = MagnetSheetState.Loading(magnetUri)
            torrentEngineManager.fetchMagnetMetadata(magnetUri)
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
                        magnetUri = magnetUri,
                        message = err.message ?: "解析超时",
                    )
                }
        }
    }

    fun openTorrentUri(uri: Uri) {
        parseJob?.cancel()
        parseJob = viewModelScope.launch {
            val bytes = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull() ?: return@launch
            torrentEngineManager.parseTorrentBytes(bytes).onSuccess { meta ->
                val autoSelected = meta.files.filter { it.selected }.map { it.index }.toSet()
                _sheetState.value = MagnetSheetState.Ready(
                    metadata = meta,
                    selectedIndices = autoSelected,
                    freeSpaceBytes = torrentEngineManager.availableFreeSpaceBytes(),
                )
            }
        }
    }

    fun dismissSheet() {
        parseJob?.cancel()
        parseJob = null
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

    fun selectVideoOnly() {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        _sheetState.value = current.copy(
            selectedIndices = current.metadata.files.filter { it.isVideo }.map { it.index }.toSet(),
        )
    }

    fun selectAllFiles() {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        _sheetState.value = current.copy(
            selectedIndices = current.metadata.files.map { it.index }.toSet(),
        )
    }

    fun clearAllFiles() {
        val current = _sheetState.value as? MagnetSheetState.Ready ?: return
        _sheetState.value = current.copy(selectedIndices = emptySet())
    }

    fun directDownloadUrl(rawUrl: String) {
        parseJob?.cancel()
        parseJob = null
        viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = settingsRepository.settings.first().sequentialStreaming
            downloadTaskManager.enqueueUrl(rawUrl = rawUrl, sequential = seq)
            _sheetState.value = MagnetSheetState.Hidden
        }
    }

    fun confirmParsedDownload(
        metadata: ParsedTorrentMetadata,
        selectedIndices: List<Int>,
        streamMode: Boolean,
    ) {
        viewModelScope.launch {
            TorrentForegroundService.ensureRunning(appContext)
            val seq = streamMode || settingsRepository.settings.first().sequentialStreaming
            downloadTaskManager.enqueueTorrentMetadata(metadata, selectedIndices, seq)
            _sheetState.value = MagnetSheetState.Hidden
        }
    }
}

@Composable
fun TasksScreen(
    contentPadding: PaddingValues,
    viewModel: TasksViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var deleteCandidate by remember { mutableStateOf<DownloadTask?>(null) }
    var deleteLocalFilesChecked by remember { mutableStateOf(false) }

    val selectedFilter = state.selectedFilter
    val filteredTasks = remember(state.tasks, selectedFilter) {
        when (selectedFilter) {
            TaskFilter.ALL -> state.tasks
            TaskFilter.ACTIVE -> state.tasks.filter {
                it.status in setOf(
                    TaskStatus.PARSING,
                    TaskStatus.WAITING,
                    TaskStatus.DOWNLOADING,
                    TaskStatus.PLAYABLE,
                    TaskStatus.STREAMING,
                )
            }
            TaskFilter.PLAYABLE -> state.tasks.filter { it.isPlayable }
            TaskFilter.COMPLETED -> state.tasks.filter { it.status == TaskStatus.COMPLETED }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
            .padding(top = contentPadding.calculateTopPadding()),
    ) {
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "任务",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (state.tasks.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = "${state.tasks.size} 项",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TaskFilter.entries, key = { it.name }) { filter ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { viewModel.setFilter(filter) },
                    shape = CircleShape,
                    label = { Text(filter.label, maxLines = 1, softWrap = false) },
                )
            }
        }

        if (state.tasks.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            // Liquid Glass zone 2: Task batch action bar
            Row(
                modifier = Modifier
                    .translucentGlassPill(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = viewModel::resumeAll,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("全部继续", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = viewModel::pauseAll,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("全部暂停", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }
        }

        val showHandoffBanner = state.streamStatus.activeStreamUrl != null || state.streamStatus.isError
        AnimatedVisibility(
            visible = showHandoffBanner,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                Spacer(modifier = Modifier.height(10.dp))
                // Liquid Glass zone 3: Playback handoff status banner
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .translucentGlassPill(
                            containerColor = if (state.streamStatus.isError) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                            },
                            borderColor = if (state.streamStatus.isError) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                            },
                        )
                        .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (state.streamStatus.isError) {
                            Icons.Rounded.ErrorOutline
                        } else {
                            Icons.Rounded.Sensors
                        },
                        contentDescription = null,
                        tint = if (state.streamStatus.isError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.streamStatus.statusTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (state.streamStatus.isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.streamStatus.statusSubtitle.isNotBlank()) {
                            Text(
                                text = state.streamStatus.statusSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.streamStatus.isError) {
                                    MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = viewModel::stopStreamingBanner,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = if (state.streamStatus.isError) "关闭" else "停止",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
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
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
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
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                ) {
                    items(filteredTasks, key = { it.infoHash }) { task ->
                        TaskCard(
                            task = task,
                            expanded = task.infoHash in state.expandedTaskHashes,
                            onToggleExpand = { viewModel.toggleExpanded(task.infoHash) },
                            onPause = { viewModel.pauseTask(task.infoHash) },
                            onResume = { viewModel.resumeTask(task.infoHash) },
                            onPlayFile = { file -> viewModel.playTaskFile(task, file) },
                            onDelete = {
                                deleteLocalFilesChecked = false
                                deleteCandidate = task
                            },
                        )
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
                        viewModel.deleteTask(candidate.infoHash, deleteLocalFilesChecked)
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
}

@Composable
private fun TaskCard(
    task: DownloadTask,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlayFile: (TorrentFileEntry?) -> Unit,
    onDelete: () -> Unit,
) {
    val videoFiles = remember(task.files) { task.files.filter { it.isVideo && it.selected } }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "expand_chevron_rotation",
    )

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = when (task.status) {
                        TaskStatus.PLAYABLE, TaskStatus.STREAMING -> MaterialTheme.colorScheme.primaryContainer
                        TaskStatus.ERROR -> MaterialTheme.colorScheme.errorContainer
                        TaskStatus.COMPLETED -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ) {
                    Text(
                        text = if (task.providerType == DownloadProviderType.HTTP) {
                            "HTTPS · ${task.status.label}"
                        } else {
                            task.status.label
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when (task.status) {
                            TaskStatus.PLAYABLE, TaskStatus.STREAMING -> MaterialTheme.colorScheme.onPrimaryContainer
                            TaskStatus.ERROR -> MaterialTheme.colorScheme.onErrorContainer
                            TaskStatus.COMPLETED -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = when {
                        task.status == TaskStatus.DOWNLOADING || task.status == TaskStatus.PLAYABLE || task.status == TaskStatus.STREAMING ->
                            formatSpeed(task.downloadSpeedBytes)
                        task.totalBytes > 0L -> formatBytes(task.totalBytes)
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = task.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (task.status == TaskStatus.ERROR && !task.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            if (task.totalBytes <= 0L && task.status !in setOf(TaskStatus.PAUSED, TaskStatus.ERROR, TaskStatus.COMPLETED)) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { task.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (task.totalBytes > 0L) {
                        "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
                    } else if (task.downloadedBytes > 0L) {
                        "已下载 ${formatBytes(task.downloadedBytes)}"
                    } else {
                        "等待文件大小..."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (task.totalBytes > 0L) "${(task.progress * 100).toInt()}%" else task.status.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (videoFiles.size > 1) {
                    TextButton(
                        onClick = onToggleExpand,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer { rotationZ = chevronRotation },
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (expanded) "收起文件" else "文件列表 (${videoFiles.size})",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (task.status) {
                        TaskStatus.PAUSED -> {
                            FilledTonalIconButton(
                                onClick = onResume,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "继续", modifier = Modifier.size(18.dp))
                            }
                        }
                        TaskStatus.ERROR -> {
                            FilledTonalIconButton(
                                onClick = onResume,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "重试", modifier = Modifier.size(18.dp))
                            }
                        }
                        TaskStatus.COMPLETED -> Unit
                        else -> {
                            FilledTonalIconButton(
                                onClick = onPause,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.Pause, contentDescription = "暂停", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (task.files.any { it.isVideo }) {
                        Button(
                            onClick = { onPlayFile(null) },
                            enabled = task.isPlayable || task.downloadedBytes > 0L,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (task.isPlayable) "播放" else "边播",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && videoFiles.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    videoFiles.forEach { file ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Movie,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                FilledTonalButton(
                                    onClick = { onPlayFile(file) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text(
                                        text = if (file.playable) "播放" else "边播 ${(file.progress * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
