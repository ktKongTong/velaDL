package com.mgp.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Anchor
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dataset
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Sailing
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mgp.app.data.remote.downloadTorrentBytes
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.torrent.TorrentEngineRouter
import com.mgp.app.ui.components.LiquidMenuItem
import com.mgp.app.ui.components.LocalLiquidMenuController
import com.mgp.app.ui.components.translucentGlassPill
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.koin.androidx.compose.koinViewModel

enum class SearchSortOrder(val label: String) {
    DEFAULT("综合"),
    SEEDERS("做种最多"),
    SIZE("体积最大"),
}

data class SearchToast(
    val message: String,
    val showViewTasksAction: Boolean = false,
)

data class SearchUiState(
    val isSearching: Boolean = false,
    val isRefreshing: Boolean = false,
    val hasSearched: Boolean = false,
    val lastQuery: String = "",
    val sources: List<SearchSource> = emptyList(),
    val results: List<MagnetResult> = emptyList(),
    val history: List<String> = emptyList(),
    val sourceErrors: List<String> = emptyList(),
    val sortOrder: SearchSortOrder = SearchSortOrder.DEFAULT,
    val selectedSearchSourceId: String? = null,
    val isMultiSourceSearch: Boolean = true,
    val selectedSource: String? = null,
    val toast: SearchToast? = null,
    val enqueuingResultIds: Set<String> = emptySet(),
    val addedResultIds: Set<String> = emptySet(),
    val existingTaskHashes: Set<String> = emptySet(),
    val storageMode: DownloadStorageMode = DownloadStorageMode.PRIVATE,
)

class SearchViewModel(
    private val appContext: Context,
    private val searchRepository: SearchRepository,
    private val settingsRepository: SettingsRepository,
    private val taskRepository: TaskRepository,
    private val torrentEngineManager: TorrentEngineRouter,
    private val downloadTaskManager: DownloadTaskManager,
    private val okHttpClient: OkHttpClient,
) : ViewModel() {
    val queryState = TextFieldState()

    private val isSearchingFlow = MutableStateFlow(false)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val hasSearchedFlow = MutableStateFlow(false)
    private val lastQueryFlow = MutableStateFlow("")
    private val resultsFlow = MutableStateFlow<List<MagnetResult>>(emptyList())
    private val errorsFlow = MutableStateFlow<List<String>>(emptyList())
    private val sortOrderFlow = MutableStateFlow(SearchSortOrder.DEFAULT)
    private val selectedSearchSourceIdFlow = MutableStateFlow<String?>(null)
    private val isMultiSourceSearchFlow = MutableStateFlow(true)
    private val selectedSourceFlow = MutableStateFlow<String?>(null)
    private val toastFlow = MutableStateFlow<SearchToast?>(null)
    private val enqueuingIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val addedIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private var searchJob: Job? = null
    private var toastDismissJob: Job? = null

    private data class SearchQueryState(
        val isSearching: Boolean,
        val isRefreshing: Boolean,
        val hasSearched: Boolean,
        val isMultiSourceSearch: Boolean,
        val lastQuery: String,
        val results: List<MagnetResult>,
        val errors: List<String>,
    )

    private data class SearchInteractiveState(
        val sortOrder: SearchSortOrder,
        val selectedSearchSourceId: String?,
        val selectedSource: String?,
        val toast: SearchToast?,
        val enqueuingIds: Set<String>,
        val addedIds: Set<String>,
        val existingHashes: Set<String>,
    )

    private val queryMetaFlow = combine(
        combine(
            isSearchingFlow,
            isRefreshingFlow,
            hasSearchedFlow,
            isMultiSourceSearchFlow,
        ) { isSearching, isRefreshing, hasSearched, isMultiSourceSearch ->
            listOf(isSearching, isRefreshing, hasSearched, isMultiSourceSearch)
        },
        combine(lastQueryFlow, resultsFlow, errorsFlow) { lastQuery, results, errors ->
            Triple(lastQuery, results, errors)
        },
    ) { flags, (lastQuery, results, errors) ->
        SearchQueryState(
            isSearching = flags[0],
            isRefreshing = flags[1],
            hasSearched = flags[2],
            isMultiSourceSearch = flags[3],
            lastQuery = lastQuery,
            results = results,
            errors = errors,
        )
    }

    private val interactiveStateFlow = combine(
        combine(
            sortOrderFlow,
            selectedSearchSourceIdFlow,
            selectedSourceFlow,
            toastFlow,
        ) { sortOrder, selectedSearchSourceId, selectedSource, toast ->
            SearchInteractiveHeader(sortOrder, selectedSearchSourceId, selectedSource, toast)
        },
        combine(enqueuingIdsFlow, addedIdsFlow, taskRepository.observeTasks()) { enqueuingIds, addedIds, tasks ->
            Triple(enqueuingIds, addedIds, tasks.map { it.infoHash.lowercase() }.toSet())
        },
    ) { header, (enqueuingIds, addedIds, existingHashes) ->
        SearchInteractiveState(
            sortOrder = header.sortOrder,
            selectedSearchSourceId = header.selectedSearchSourceId,
            selectedSource = header.selectedSource,
            toast = header.toast,
            enqueuingIds = enqueuingIds,
            addedIds = addedIds,
            existingHashes = existingHashes,
        )
    }

    private data class SearchInteractiveHeader(
        val sortOrder: SearchSortOrder,
        val selectedSearchSourceId: String?,
        val selectedSource: String?,
        val toast: SearchToast?,
    )

    val uiState: StateFlow<SearchUiState> = combine(
        queryMetaFlow,
        interactiveStateFlow,
        settingsRepository.settings,
    ) { queryMeta, interactive, settings: AppSettings ->
        val enabledIds = settings.sources.asSequence().filter { it.enabled }.map { it.id }.toSet()
        val effectiveSearchSourceId = interactive.selectedSearchSourceId?.takeIf {
            settings.sources.isEmpty() || it in enabledIds
        }
        SearchUiState(
            isSearching = queryMeta.isSearching,
            isRefreshing = queryMeta.isRefreshing,
            hasSearched = queryMeta.hasSearched,
            lastQuery = queryMeta.lastQuery,
            sources = settings.sources,
            results = queryMeta.results,
            history = settings.searchHistory,
            sourceErrors = queryMeta.errors,
            sortOrder = interactive.sortOrder,
            selectedSearchSourceId = effectiveSearchSourceId,
            isMultiSourceSearch = queryMeta.isMultiSourceSearch,
            selectedSource = interactive.selectedSource,
            toast = interactive.toast,
            enqueuingResultIds = interactive.enqueuingIds,
            addedResultIds = interactive.addedIds,
            existingTaskHashes = interactive.existingHashes,
            storageMode = settings.storageMode,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SearchUiState(),
    )

    private fun showToast(message: String, showViewTasksAction: Boolean = false, autoDismissMs: Long = 3_000L) {
        toastDismissJob?.cancel()
        val next = SearchToast(message = message, showViewTasksAction = showViewTasksAction)
        toastFlow.value = next
        toastDismissJob = viewModelScope.launch {
            delay(autoDismissMs)
            if (toastFlow.value == next) {
                toastFlow.value = null
            }
        }
    }

    fun dismissToast() {
        toastDismissJob?.cancel()
        toastFlow.value = null
    }

    fun notifyLinkCopied() {
        showToast("已复制磁力链接", showViewTasksAction = false, autoDismissMs = 2_000L)
    }

    fun setSortOrder(order: SearchSortOrder) {
        sortOrderFlow.value = order
    }

    fun setSearchSource(sourceId: String?) {
        if (selectedSearchSourceIdFlow.value == sourceId) return
        selectedSearchSourceIdFlow.value = sourceId
        selectedSourceFlow.value = null
        val currentText = queryState.text.toString().trim()
        if (hasSearchedFlow.value &&
            currentText.isNotEmpty() &&
            currentText == lastQueryFlow.value &&
            !currentText.startsWith("magnet:", ignoreCase = true) &&
            !currentText.startsWith("https://", ignoreCase = true) &&
            !currentText.startsWith("http://", ignoreCase = true)
        ) {
            runSearch(query = currentText, fromPullToRefresh = false)
        }
    }

    fun setSourceFilter(sourceName: String?) {
        selectedSourceFlow.value = sourceName
    }

    fun removeHistory(query: String) {
        viewModelScope.launch {
            settingsRepository.removeSearchHistory(query)
            showToast("已移除搜索记录：$query", showViewTasksAction = false, autoDismissMs = 2_000L)
        }
    }

    fun clearHistory() {
        viewModelScope.launch { settingsRepository.clearSearchHistory() }
    }

    fun cancelSearchIfRunning() {
        if (isSearchingFlow.value) {
            searchJob?.cancel()
            isSearchingFlow.value = false
            isRefreshingFlow.value = false
        }
    }

    fun refreshSearch() {
        val target = queryState.text.toString().trim().ifEmpty { lastQueryFlow.value }
        if (target.isEmpty() ||
            target.startsWith("magnet:", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true) ||
            target.startsWith("http://", ignoreCase = true)
        ) {
            return
        }
        runSearch(query = target, fromPullToRefresh = true)
    }

    fun submitQuery(rawInput: String, onOpenLink: (String) -> Unit = {}) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.startsWith("magnet:", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            onOpenLink(trimmed)
            return
        }
        runSearch(query = trimmed, fromPullToRefresh = false)
    }

    private fun runSearch(query: String, fromPullToRefresh: Boolean) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            dismissToast()
            lastQueryFlow.value = query
            isSearchingFlow.value = true
            isRefreshingFlow.value = fromPullToRefresh
            hasSearchedFlow.value = true
            val enabledSources = settingsRepository.settings.first().sources.filter { it.enabled }
            val requestedSourceId = selectedSearchSourceIdFlow.value
            val selectedSingle = requestedSourceId?.let { id -> enabledSources.firstOrNull { it.id == id } }
            if (requestedSourceId != null && selectedSingle == null) {
                selectedSearchSourceIdFlow.value = null
            }
            val targetSources = if (selectedSingle != null) {
                listOf(selectedSingle)
            } else {
                enabledSources
            }
            val multiSource = targetSources.size > 1
            isMultiSourceSearchFlow.value = multiSource
            if (!fromPullToRefresh || !multiSource) {
                selectedSourceFlow.value = null
            }
            addedIdsFlow.value = emptySet()
            settingsRepository.addSearchHistory(query)
            val outcome = searchRepository.search(query, targetSources)
            outcome.onSuccess {
                resultsFlow.value = it.results
                errorsFlow.value = it.errors
            }.onFailure { err ->
                if (!fromPullToRefresh) {
                    resultsFlow.value = emptyList()
                }
                errorsFlow.value = listOf(err.message ?: "搜索失败")
            }
            isSearchingFlow.value = false
            isRefreshingFlow.value = false
        }
    }

    fun startResultDownload(result: MagnetResult) {
        if (result.id in enqueuingIdsFlow.value) return
        viewModelScope.launch {
            enqueuingIdsFlow.update { it + result.id }
            try {
                TorrentForegroundService.ensureRunning(appContext)
                val sequential = settingsRepository.settings.first().sequentialStreaming
                val torrentUrl = result.torrentUrl
                if (result.magnetUri.isBlank() && !torrentUrl.isNullOrBlank()) {
                    showToast("正在下载种子文件...", showViewTasksAction = false, autoDismissMs = 5_000L)
                    val downloadResult = runCatching {
                        val bytes = okHttpClient.downloadTorrentBytes(torrentUrl)
                        torrentEngineManager.parseTorrentBytes(bytes).getOrThrow()
                    }
                    downloadResult.onSuccess { meta ->
                        val chosen = meta.files.filter { it.selected }.map { it.index }
                        val res = downloadTaskManager.enqueueTorrentMetadata(meta, chosen, sequential)
                        addedIdsFlow.update { it + result.id }
                        showToast(
                            message = if (res.alreadyExisted) {
                                "任务已在列表中：${res.task.title}"
                            } else {
                                "已添加到任务：${res.task.title}"
                            },
                            showViewTasksAction = true,
                        )
                    }.onFailure { err ->
                        showToast(err.message ?: "下载种子文件失败")
                    }
                    return@launch
                }
                downloadTaskManager.enqueueMagnet(
                    magnetUri = result.magnetUri,
                    titleHint = result.title,
                    totalBytesHint = result.sizeBytes,
                    sequential = sequential,
                ).onSuccess { res ->
                    addedIdsFlow.update { it + result.id }
                    showToast(
                        message = if (res.alreadyExisted) {
                            "任务已在列表中：${res.task.title}"
                        } else {
                            "已添加到任务：${res.task.title}"
                        },
                        showViewTasksAction = true,
                    )
                }.onFailure { err ->
                    showToast(err.message ?: "添加任务失败")
                }
            } finally {
                enqueuingIdsFlow.update { it - result.id }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    contentPadding: PaddingValues,
    onOpenMagnet: (String) -> Unit = {},
    onNavigateToTasks: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    viewModel: SearchViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val liquidMenu = LocalLiquidMenuController.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var isSearchFocused by remember { mutableStateOf(false) }
    var detailResult by remember { mutableStateOf<MagnetResult?>(null) }

    fun triggerSearch(text: String) {
        keyboard?.hide()
        focusManager.clearFocus()
        viewModel.submitQuery(text, onOpenMagnet)
    }

    fun copyResultLink(item: MagnetResult) {
        val link = item.magnetUri.ifBlank { item.torrentUrl.orEmpty() }
        if (link.isBlank()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("mgp_magnet", link))
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        viewModel.notifyLinkCopied()
    }

    fun isResultInTasks(item: MagnetResult): Boolean {
        val normalizedHash = item.infoHash.trim().lowercase()
        return if (normalizedHash.isNotEmpty()) {
            normalizedHash in state.existingTaskHashes
        } else {
            item.id in state.addedResultIds
        }
    }

    val availableSources = remember(state.results) {
        state.results.map { it.sourceName }.distinct()
    }

    val sortedResults = remember(state.results, state.sortOrder, state.selectedSource) {
        val filtered = if (state.selectedSource == null) {
            state.results
        } else {
            state.results.filter { it.sourceName == state.selectedSource }
        }
        when (state.sortOrder) {
            SearchSortOrder.DEFAULT -> filtered
            SearchSortOrder.SEEDERS -> filtered.sortedByDescending { it.seeders }
            SearchSortOrder.SIZE -> filtered.sortedByDescending { it.sizeBytes }
        }
    }

    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val dismissKeyboardOnScroll = remember(keyboard, focusManager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.y) > 4f) {
                    keyboard?.hide()
                    focusManager.clearFocus()
                }
                return Offset.Zero
            }
        }
    }

    val dismissKeyboardModifier = Modifier.pointerInput(keyboard, focusManager) {
        detectTapGestures(
            onTap = {
                keyboard?.hide()
                focusManager.clearFocus()
            },
        )
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val topInset = contentPadding.calculateTopPadding()
    val resultsBackdrop = rememberLayerBackdrop {
        drawRect(backgroundColor)
        drawContent()
    }
    val enabledSources = remember(state.sources) { state.sources.filter { it.enabled } }
    val activeSearchSource = remember(enabledSources, state.selectedSearchSourceId) {
        enabledSources.firstOrNull { it.id == state.selectedSearchSourceId }
    }
    var searchSourceAnchor by remember { mutableStateOf<Rect?>(null) }
    var sortAnchor by remember { mutableStateOf<Rect?>(null) }
    var sourceFilterAnchor by remember { mutableStateOf<Rect?>(null) }
    val showHistory = state.history.isNotEmpty() &&
        (!state.hasSearched || state.results.isEmpty() || (isSearchFocused && isImeVisible))
    val needsStoragePermChip = state.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD &&
        !DownloadTaskManager.hasPublicStorageAccess(context)
    val floatingHeaderTopPadding = topInset + 10.dp + 48.dp + 12.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(dismissKeyboardModifier),
    ) {
        val canPullRefresh = (state.hasSearched || state.lastQuery.isNotBlank()) &&
            !(state.isSearching && !state.isRefreshing && state.results.isEmpty())
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refreshSearch,
            enabled = canPullRefresh,
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(resultsBackdrop),
        ) {
            when {
                state.isSearching && !state.isRefreshing && state.results.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = floatingHeaderTopPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = if (activeSearchSource != null) {
                                    "正在搜索 ${activeSearchSource.name}..."
                                } else {
                                    "正在聚合搜索多个资源站..."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(dismissKeyboardOnScroll),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = floatingHeaderTopPadding,
                            bottom = contentPadding.calculateBottomPadding(),
                        ),
                    ) {
                        if (needsStoragePermChip) {
                            item(key = "storage_perm_chip") {
                                SuggestionChip(
                                    onClick = onNavigateToSettings,
                                    shape = CircleShape,
                                    label = { Text("需授权存储权限", maxLines = 1, softWrap = false) },
                                )
                            }
                        }

                        if (showHistory) {
                            item(key = "recent_history") {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "最近搜索",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = "清空",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable(onClick = viewModel::clearHistory)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        items(state.history, key = { it }) { item ->
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .combinedClickable(
                                                        onClick = {
                                                            viewModel.queryState.setTextAndPlaceCursorAtEnd(item)
                                                            triggerSearch(item)
                                                        },
                                                        onLongClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            viewModel.removeHistory(item)
                                                        },
                                                    ),
                                            ) {
                                                Text(
                                                    text = item,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (state.results.isNotEmpty()) {
                            item(key = "result_summary_strip") {
                                ResultSummaryStrip(resultCount = sortedResults.size)
                            }
                        }

                        if (sortedResults.isEmpty()) {
                            item(key = "empty_state") {
                                val hasSourceErrors = state.hasSearched && state.sourceErrors.isNotEmpty()
                                Card(
                                    shape = MaterialTheme.shapes.large,
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(20.dp)) {
                                        Text(
                                            text = if (state.hasSearched) "未找到匹配资源" else "准备就绪",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = if (hasSourceErrors) {
                                                "部分数据源请求失败（${state.sourceErrors.joinToString("；")}），可调整镜像域名或切换启用状态。"
                                            } else if (state.hasSearched) {
                                                "可尝试更换关键词，或点击右下角 + 直接粘贴磁力链接。"
                                            } else {
                                                "输入关键词聚合搜索资源，或点击右下角 + 添加磁力链接 / 导入 .torrent 文件。"
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (hasSourceErrors) {
                                            Spacer(modifier = Modifier.height(12.dp))
                                            FilledTonalButton(
                                                onClick = onNavigateToSettings,
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            ) {
                                                Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("前往设置搜索源", maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            items(sortedResults, key = { it.id }) { item ->
                                val isAdded = isResultInTasks(item)
                                SearchResultCard(
                                    item = item,
                                    isEnqueuing = item.id in state.enqueuingResultIds,
                                    isAdded = isAdded,
                                    onClick = {
                                        keyboard?.hide()
                                        focusManager.clearFocus()
                                        detailResult = item
                                    },
                                    onLongClick = { copyResultLink(item) },
                                    onActionClick = {
                                        keyboard?.hide()
                                        focusManager.clearFocus()
                                        if (isAdded) {
                                            onNavigateToTasks()
                                        } else {
                                            viewModel.startResultDownload(item)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Soft vertical scrim behind status bar & floating search pill
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topInset + 56.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            backgroundColor.copy(alpha = 0.78f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Floating Liquid Glass search bar + filter icons capsule refracting scrolling results underneath
        val searchBarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.68f)
        val showSourceFilter = state.isMultiSourceSearch && availableSources.size > 1
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topInset + 10.dp, start = 20.dp, end = 20.dp)
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .drawBackdrop(
                        backdrop = resultsBackdrop,
                        shape = { Capsule() },
                        effects = {
                            vibrancy()
                            blur(10f.dp.toPx())
                            lens(14f.dp.toPx(), 20f.dp.toPx())
                        },
                        highlight = { Highlight.Default.copy(alpha = 0.65f) },
                        shadow = { Shadow(alpha = 0.18f) },
                        onDrawSurface = { drawRect(searchBarContainerColor) },
                    )
                    .clip(Capsule()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .onGloballyPositioned { searchSourceAnchor = it.boundsInRoot() }
                        .clickable(enabled = enabledSources.isNotEmpty()) {
                            keyboard?.hide()
                            focusManager.clearFocus()
                            searchSourceAnchor?.let { anchor ->
                                liquidMenu?.show(
                                    anchorBoundsInRoot = anchor,
                                    alignEnd = false,
                                    items = buildList {
                                        add(
                                            LiquidMenuItem(
                                                label = "全部",
                                                icon = searchSourceIcon(null),
                                                selected = state.selectedSearchSourceId == null,
                                                onClick = { viewModel.setSearchSource(null) },
                                            ),
                                        )
                                        enabledSources.forEach { source ->
                                            add(
                                                LiquidMenuItem(
                                                    label = source.name,
                                                    icon = searchSourceIcon(source),
                                                    selected = state.selectedSearchSourceId == source.id,
                                                    onClick = { viewModel.setSearchSource(source.id) },
                                                ),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                        .padding(start = 14.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = searchSourceIcon(activeSearchSource),
                        contentDescription = activeSearchSource?.let { "搜索源：${it.name}" } ?: "切换搜索源：全部",
                        tint = if (activeSearchSource != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(19.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = if (activeSearchSource != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(14.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                )
                BasicTextField(
                    state = viewModel.queryState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = KeyboardActionHandler {
                        triggerSearch(viewModel.queryState.text.toString())
                    },
                    decorator = TextFieldDecorator { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (viewModel.queryState.text.isEmpty()) {
                                Text(
                                    text = if (activeSearchSource != null) {
                                        "在 ${activeSearchSource.name} 中搜索"
                                    } else {
                                        "输入关键词或粘贴磁力链接"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .padding(
                            start = 10.dp,
                            end = if (state.isSearching || viewModel.queryState.text.isNotEmpty()) 4.dp else 16.dp,
                        )
                        .onFocusChanged { isSearchFocused = it.isFocused },
                )
                if (state.isSearching) {
                    IconButton(
                        onClick = viewModel::cancelSearchIfRunning,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "停止搜索",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                } else if (viewModel.queryState.text.isNotEmpty()) {
                    IconButton(
                        onClick = { viewModel.queryState.clearText() },
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "清除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = state.results.isNotEmpty(),
                enter = fadeIn() + expandHorizontally(expandFrom = Alignment.End, clip = false),
                exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.End, clip = false),
            ) {
                Row(
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .height(48.dp)
                        .drawBackdrop(
                            backdrop = resultsBackdrop,
                            shape = { Capsule() },
                            effects = {
                                vibrancy()
                                blur(10f.dp.toPx())
                                lens(14f.dp.toPx(), 20f.dp.toPx())
                            },
                            highlight = { Highlight.Default.copy(alpha = 0.65f) },
                            shadow = { Shadow(alpha = 0.18f) },
                            onDrawSurface = { drawRect(searchBarContainerColor) },
                        )
                        .clip(Capsule())
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            keyboard?.hide()
                            focusManager.clearFocus()
                            sortAnchor?.let { anchor ->
                                liquidMenu?.show(
                                    anchorBoundsInRoot = anchor,
                                    alignEnd = true,
                                    items = SearchSortOrder.entries.map { order ->
                                        LiquidMenuItem(
                                            label = order.label,
                                            selected = order == state.sortOrder,
                                            onClick = { viewModel.setSortOrder(order) },
                                        )
                                    },
                                )
                            }
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .onGloballyPositioned { sortAnchor = it.boundsInRoot() },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "排序：${state.sortOrder.label}",
                            tint = if (state.sortOrder != SearchSortOrder.DEFAULT) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    if (showSourceFilter) {
                        IconButton(
                            onClick = {
                                keyboard?.hide()
                                focusManager.clearFocus()
                                sourceFilterAnchor?.let { anchor ->
                                    liquidMenu?.show(
                                        anchorBoundsInRoot = anchor,
                                        alignEnd = true,
                                        items = buildList {
                                            add(
                                                LiquidMenuItem(
                                                    label = "全部源",
                                                    selected = state.selectedSource == null,
                                                    onClick = { viewModel.setSourceFilter(null) },
                                                ),
                                            )
                                            availableSources.forEach { source ->
                                                add(
                                                    LiquidMenuItem(
                                                        label = source,
                                                        selected = state.selectedSource == source,
                                                        onClick = { viewModel.setSourceFilter(source) },
                                                    ),
                                                )
                                            }
                                        },
                                    )
                                }
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .onGloballyPositioned { sourceFilterAnchor = it.boundsInRoot() },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FilterAlt,
                                contentDescription = state.selectedSource?.let { "筛选源：$it" } ?: "筛选源：全部源",
                                tint = if (state.selectedSource != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        // Non-displacing floating toast above the Liquid Glass bottom dock
        AnimatedVisibility(
            visible = state.toast != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp)
                .padding(bottom = contentPadding.calculateBottomPadding() - 8.dp),
        ) {
            state.toast?.let { toast ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = toast.message,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (toast.showViewTasksAction) {
                            TextButton(
                                onClick = {
                                    viewModel.dismissToast()
                                    onNavigateToTasks()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = "查看",
                                    color = MaterialTheme.colorScheme.inversePrimary,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        IconButton(
                            onClick = viewModel::dismissToast,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    detailResult?.let { item ->
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
        val isAdded = isResultInTasks(item)
        val isEnqueuing = item.id in state.enqueuingResultIds
        val shareableLink = item.magnetUri.ifBlank { item.torrentUrl.orEmpty() }

        ModalBottomSheet(
            onDismissRequest = { detailResult = null },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.sizeBytes > 0L) {
                        DetailStatPill(text = formatBytes(item.sizeBytes))
                    }
                    DetailStatPill(
                        text = "${item.seeders} 做种",
                        contentColor = seederHealthColor(item.seeders),
                    )
                    if (item.leechers > 0) {
                        DetailStatPill(text = "${item.leechers} 下载")
                    }
                    DetailStatPill(text = item.sourceName)
                }

                if (shareableLink.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { copyResultLink(item) },
                    ) {
                        Text(
                            text = shareableLink,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.magnetUri.isNotBlank()) {
                        FilledTonalButton(
                            onClick = {
                                detailResult = null
                                onOpenMagnet(item.magnetUri)
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("选文件", maxLines = 1, softWrap = false)
                        }
                    }
                    if (shareableLink.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                copyResultLink(item)
                                detailResult = null
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("复制", maxLines = 1, softWrap = false)
                        }
                    }
                    Button(
                        onClick = {
                            detailResult = null
                            if (isAdded) {
                                onNavigateToTasks()
                            } else {
                                viewModel.startResultDownload(item)
                            }
                        },
                        enabled = !isEnqueuing,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1.15f),
                    ) {
                        Text(
                            text = when {
                                isEnqueuing -> "添加中"
                                isAdded -> "查看任务"
                                else -> "直接下载"
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultSummaryStrip(
    resultCount: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$resultCount 条结果",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun seederHealthColor(seeders: Int) = when {
    seeders >= 20 -> MaterialTheme.colorScheme.primary
    seeders > 0 -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
}

@Composable
private fun DetailStatPill(
    text: String,
    contentColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResultCard(
    item: MagnetResult,
    isEnqueuing: Boolean,
    isAdded: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onActionClick: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (item.sizeBytes > 0L) {
                        Text(
                            text = formatBytes(item.sizeBytes),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = "${item.seeders} 做种",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = seederHealthColor(item.seeders),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = item.sourceName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = onActionClick,
                    enabled = !isEnqueuing,
                    shape = CircleShape,
                    colors = if (isAdded) {
                        ButtonDefaults.filledTonalButtonColors()
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    when {
                        isEnqueuing -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("添加中", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                        isAdded -> {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("已添加", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                        else -> {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("下载", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

private fun searchSourceIcon(source: SearchSource?): ImageVector {
    if (source == null) return Icons.Rounded.TravelExplore
    return when {
        source.id == "nyaa" -> Icons.Rounded.Pets
        source.id == "sukebei" -> Icons.Rounded.LocalFireDepartment
        source.type == SearchSourceType.KNABEN -> Icons.Rounded.Hub
        source.type == SearchSourceType.TORRENTS_CSV -> Icons.Rounded.Dataset
        source.type == SearchSourceType.YTS -> Icons.Rounded.Movie
        source.type == SearchSourceType.NYAA_RSS -> Icons.Rounded.Pets
        source.type == SearchSourceType.MIKAN_RSS -> Icons.Rounded.LiveTv
        source.type == SearchSourceType.ACGRIP_RSS -> Icons.Rounded.Subtitles
        source.type == SearchSourceType.APIBAY -> Icons.Rounded.Anchor
        source.type == SearchSourceType.TPB_HTML -> Icons.Rounded.Sailing
        else -> Icons.Rounded.RssFeed
    }
}
