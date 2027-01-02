package dev.koft.veladl.ui.screens

import androidx.compose.animation.AnimatedVisibility
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.LocalVelaWindowSizeClass
import dev.koft.veladl.ui.platform.PlatformBackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.ui.components.EmptyIllustrationKind
import dev.koft.veladl.ui.components.PrismEmptyState
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.navigation.LocalWallpaperBackdrop
import dev.koft.veladl.ui.screens.tasks.ACTIVE_TASK_STATUSES
import dev.koft.veladl.ui.screens.tasks.DeleteTasksConfirmDialog
import dev.koft.veladl.ui.screens.tasks.EditTaskFilesSheet
import dev.koft.veladl.ui.screens.tasks.TaskCard
import dev.koft.veladl.ui.screens.tasks.TaskDetailSheet
import dev.koft.veladl.ui.screens.tasks.TasksGroupStatusHeader
import dev.koft.veladl.ui.screens.tasks.TasksSelectionBatchBar
import dev.koft.veladl.ui.screens.tasks.TasksTopBar
import dev.koft.veladl.ui.screens.tasks.formatTaskGroupSummary
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun TasksScreen(
    contentPadding: PaddingValues,
    viewModel: TasksViewModel = koinViewModel(),
) {
    val actions = LocalPlatformActions.current
    val windowSizeClass = LocalVelaWindowSizeClass.current
    val haptic = LocalHapticFeedback.current
    val liquidMenu = LocalLiquidMenuController.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var deleteCandidate by remember { mutableStateOf<DownloadTask?>(null) }
    var deleteLocalFilesChecked by remember { mutableStateOf(false) }
    var detailTaskHash by remember { mutableStateOf<String?>(null) }
    var editFilesTaskHash by remember { mutableStateOf<String?>(null) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var batchDeleteLocalFiles by remember { mutableStateOf(false) }
    var showClearCompletedDialog by remember { mutableStateOf(false) }
    var clearCompletedLocalFiles by remember { mutableStateOf(false) }

    PlatformBackHandler(enabled = state.isSelectionMode) {
        viewModel.exitSelectionMode()
    }

    val selectedFilter = state.selectedFilter
    val allCount = state.tasks.size
    val activeCount = remember(state.tasks) { state.tasks.count { it.status in ACTIVE_TASK_STATUSES } }
    val playableCount = remember(state.tasks) { state.tasks.count { it.isPlayable } }
    val completedCount = remember(state.tasks) { state.tasks.count { it.status == TaskStatus.COMPLETED } }

    val incompleteTasks = remember(state.tasks) {
        state.tasks.filter { it.status != TaskStatus.COMPLETED }
    }
    val runningIncompleteTasks = remember(incompleteTasks) {
        incompleteTasks.filter { it.status in ACTIVE_TASK_STATUSES }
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
            TaskFilter.ACTIVE -> state.tasks.filter { it.status in ACTIVE_TASK_STATUSES }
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

    val topInset = contentPadding.calculateTopPadding()
    val wallpaperBackdrop = LocalWallpaperBackdrop.current
    val tasksListBackdrop = rememberLayerBackdrop { drawContent() }
    // Combine wallpaper and transparent task list so top glass refracts both without self-sampling.
    val tasksBackdrop = rememberCombinedBackdrop(wallpaperBackdrop, tasksListBackdrop)
    val floatingTopPadding = topInset + 10.dp + 44.dp + 12.dp
    val showGroupHeader = !state.isSelectionMode &&
        (selectedFilter == TaskFilter.ALL || selectedFilter == TaskFilter.ACTIVE) &&
        incompleteTasks.isNotEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(tasksListBackdrop),
        ) {
            if (filteredTasks.isEmpty()) {
                val emptyTitle = when (selectedFilter) {
                    TaskFilter.ALL -> "暂无下载任务"
                    TaskFilter.ACTIVE -> "没有进行中的任务"
                    TaskFilter.PLAYABLE -> "暂无可播放任务"
                    TaskFilter.COMPLETED -> "暂无已完成任务"
                }
                PrismEmptyState(
                    kind = if (selectedFilter == TaskFilter.ALL) {
                        EmptyIllustrationKind.Download
                    } else {
                        EmptyIllustrationKind.Filter
                    },
                    label = emptyTitle,
                    subtitle = if (selectedFilter == TaskFilter.ALL) {
                        "点击右下角 + 添加磁力或种子，或切换到「搜索」查找资源"
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = floatingTopPadding, bottom = contentPadding.calculateBottomPadding()),
                    action = if (selectedFilter != TaskFilter.ALL && state.tasks.isNotEmpty()) {
                        {
                            LiquidButton(
                                isCapsule = true,
                                backdrop = tasksBackdrop,
                                onClick = { viewModel.setFilter(TaskFilter.ALL) },
                            ) {
                                Text(
                                    text = "查看全部（${state.tasks.size}）",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (windowSizeClass.isMediumOrExpanded) {
                                Modifier.align(Alignment.TopCenter).widthIn(max = 960.dp)
                            } else {
                                Modifier
                            }
                        ),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = floatingTopPadding,
                        bottom = contentPadding.calculateBottomPadding() +
                            if (state.isSelectionMode) 68.dp else 0.dp,
                    ),
                ) {
                    if (showGroupHeader) {
                        item(key = "group_status_header") {
                            val summaryText = formatTaskGroupSummary(
                                runningTasks = runningIncompleteTasks,
                                pausedOrErrorCount = pausedOrErrorIncompleteTasks.size,
                                activeRunningCount = activeRunningCount,
                                queuedCount = queuedIncompleteCount,
                                totalDownloadSpeed = totalDownloadSpeed,
                                totalUploadSpeed = totalUploadSpeed,
                            )
                            TasksGroupStatusHeader(
                                summaryText = summaryText,
                                isRunning = runningIncompleteTasks.isNotEmpty(),
                                onToggleAll = {
                                    if (runningIncompleteTasks.isNotEmpty()) {
                                        viewModel.pauseAll()
                                    } else {
                                        viewModel.resumeAll()
                                    }
                                },
                            )
                        }
                    }

                    items(filteredTasks, key = { it.infoHash }) { task ->
                        val pendingFileIndex = if (state.pendingPlayKey?.first == task.infoHash) {
                            state.pendingPlayKey?.second
                        } else {
                            null
                        }
                        val isQueued = task.infoHash.lowercase() in state.queuedTaskIds
                        TaskCard(
                            task = task,
                            isQueued = isQueued,
                            isSelectionMode = state.isSelectionMode,
                            isSelected = task.infoHash in state.selectedTaskHashes,
                            expanded = task.infoHash in state.expandedTaskHashes,
                            isLaunchingPlay = state.pendingPlayKey?.first == task.infoHash,
                            pendingPlayFileIndex = pendingFileIndex,
                            modifier = Modifier.animateItem(),
                            onOpenDetail = { detailTaskHash = task.infoHash },
                            onToggleExpand = { viewModel.toggleExpanded(task.infoHash) },
                            onEnterSelectionMode = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.enterSelectionMode(task.infoHash)
                            },
                            onToggleSelection = { viewModel.toggleTaskSelection(task.infoHash) },
                            onPause = { viewModel.pauseTask(task.infoHash) },
                            onResume = { viewModel.resumeTask(task.infoHash) },
                            onPlayFile = { file -> viewModel.playTaskFile(task, file) },
                            onPlayExternal = { viewModel.playTaskFile(task, null, forceExternal = true) },
                            onCopyLink = {
                                actions.copyText(text = task.magnetUri, label = "vela_link")
                                viewModel.notifyLinkCopied()
                            },
                            onEditFiles = { editFilesTaskHash = task.infoHash },
                            onRequestDelete = {
                                deleteLocalFilesChecked = false
                                deleteCandidate = task
                            },
                        )
                    }
                }
            }
        }

        TasksTopBar(
            backdrop = tasksBackdrop,
            isSelectionMode = state.isSelectionMode,
            selectedTaskCount = state.selectedTaskHashes.size,
            hasTasks = state.tasks.isNotEmpty(),
            canSort = state.tasks.size > 1,
            hasVisibleTasks = filteredTasks.isNotEmpty(),
            allVisibleSelected = allVisibleSelected,
            selectedFilter = selectedFilter,
            filterCounts = filterCounts,
            sortOrder = state.sortOrder,
            hasRunningIncomplete = runningIncompleteTasks.isNotEmpty(),
            hasPausedOrErrorIncomplete = pausedOrErrorIncompleteTasks.isNotEmpty(),
            completedCount = completedCount,
            hasIncompleteTasks = incompleteTasks.isNotEmpty(),
            liquidMenu = liquidMenu,
            onExitSelectionMode = viewModel::exitSelectionMode,
            onToggleSelectAllVisible = {
                if (allVisibleSelected) {
                    viewModel.clearTaskSelection()
                } else {
                    viewModel.selectAllVisible(filteredTasks.map { it.infoHash })
                }
            },
            onSelectFilter = viewModel::setFilter,
            onEnterSelectionMode = { viewModel.enterSelectionMode() },
            onSelectSortOrder = viewModel::setSortOrder,
            onPauseAll = viewModel::pauseAll,
            onResumeAll = viewModel::resumeAll,
            onRequestClearCompleted = {
                clearCompletedLocalFiles = false
                showClearCompletedDialog = true
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(
                    if (windowSizeClass.isMediumOrExpanded) Modifier.widthIn(max = 960.dp)
                    else Modifier
                )
                .padding(top = topInset + 10.dp, start = 20.dp, end = 20.dp),
        )

        AnimatedVisibility(
            visible = state.isSelectionMode,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(
                    if (windowSizeClass.isMediumOrExpanded) Modifier.widthIn(max = 640.dp)
                    else Modifier
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            TasksSelectionBatchBar(
                backdrop = tasksBackdrop,
                hasSelection = state.selectedTaskHashes.isNotEmpty(),
                onResumeSelected = viewModel::resumeSelected,
                onPauseSelected = viewModel::pauseSelected,
                onDeleteSelected = {
                    batchDeleteLocalFiles = false
                    showBatchDeleteDialog = true
                },
            )
        }
    }

    val detailTask = detailTaskHash?.let { hash -> state.tasks.firstOrNull { it.infoHash == hash } }
    detailTask?.let { task ->
        val pendingFileIndex = if (state.pendingPlayKey?.first == task.infoHash) {
            state.pendingPlayKey?.second
        } else {
            null
        }
        TaskDetailSheet(
            task = task,
            engineDisplayName = viewModel.engineDisplayName(task),
            isQueued = task.infoHash.lowercase() in state.queuedTaskIds,
            isLaunchingPlay = state.pendingPlayKey?.first == task.infoHash,
            pendingPlayFileIndex = pendingFileIndex,
            onDismiss = { detailTaskHash = null },
            onPause = { viewModel.pauseTask(task.infoHash) },
            onResume = { viewModel.resumeTask(task.infoHash) },
            onPlayFile = { file -> viewModel.playTaskFile(task, file) },
            onEditFiles = { editFilesTaskHash = task.infoHash },
            onCopyText = { label, text, toastMessage ->
                actions.copyText(text = text, label = label)
                viewModel.notifyCopied(toastMessage)
            },
            onRequestDelete = {
                deleteLocalFilesChecked = false
                deleteCandidate = task
            },
        )
    }

    deleteCandidate?.let { candidate ->
        DeleteTasksConfirmDialog(
            title = "删除任务",
            message = candidate.title,
            confirmLabel = "确认删除",
            deleteLocalFiles = deleteLocalFilesChecked,
            onDeleteLocalFilesChange = { deleteLocalFilesChecked = it },
            onConfirm = {
                if (detailTaskHash == candidate.infoHash) {
                    detailTaskHash = null
                }
                if (editFilesTaskHash == candidate.infoHash) {
                    editFilesTaskHash = null
                }
                viewModel.deleteTask(candidate, deleteLocalFilesChecked)
                deleteCandidate = null
            },
            onDismiss = { deleteCandidate = null },
        )
    }

    if (showBatchDeleteDialog) {
        val selectedCount = state.selectedTaskHashes.size
        DeleteTasksConfirmDialog(
            title = "批量删除 ($selectedCount 项)",
            message = "确认移除选中的 $selectedCount 个下载任务？",
            confirmLabel = "确认删除",
            deleteLocalFiles = batchDeleteLocalFiles,
            onDeleteLocalFilesChange = { batchDeleteLocalFiles = it },
            onConfirm = {
                viewModel.deleteSelected(batchDeleteLocalFiles)
                showBatchDeleteDialog = false
            },
            onDismiss = { showBatchDeleteDialog = false },
        )
    }

    if (showClearCompletedDialog) {
        DeleteTasksConfirmDialog(
            title = "清理已完成任务 ($completedCount 项)",
            message = "将已完成的下载记录移出列表，正在下载或暂停的任务不受影响。",
            confirmLabel = "清理",
            deleteLocalFiles = clearCompletedLocalFiles,
            onDeleteLocalFilesChange = { clearCompletedLocalFiles = it },
            onConfirm = {
                viewModel.clearCompletedTasks(clearCompletedLocalFiles)
                showClearCompletedDialog = false
            },
            onDismiss = { showClearCompletedDialog = false },
        )
    }

    val editFilesTask = editFilesTaskHash?.let { hash -> state.tasks.firstOrNull { it.infoHash == hash } }
    editFilesTask?.let { task ->
        EditTaskFilesSheet(
            task = task,
            onDismiss = { editFilesTaskHash = null },
            onSave = { selectedIndices ->
                editFilesTaskHash = null
                viewModel.updateTaskSelectedFiles(task.infoHash, selectedIndices)
            },
        )
    }
}
