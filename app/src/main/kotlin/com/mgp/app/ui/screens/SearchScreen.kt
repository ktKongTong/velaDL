package com.mgp.app.ui.screens

import android.content.Context
import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mgp.app.data.remote.downloadTorrentBytes
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.torrent.TorrentEngineManager
import com.mgp.app.ui.components.translucentGlassPill
import kotlinx.coroutines.Job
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

data class SearchUiState(
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val sources: List<SearchSource> = emptyList(),
    val results: List<MagnetResult> = emptyList(),
    val history: List<String> = emptyList(),
    val sourceErrors: List<String> = emptyList(),
    val feedbackBanner: String? = null,
    val enqueuingResultIds: Set<String> = emptySet(),
    val addedResultIds: Set<String> = emptySet(),
)

class SearchViewModel(
    private val appContext: Context,
    private val searchRepository: SearchRepository,
    private val settingsRepository: SettingsRepository,
    private val torrentEngineManager: TorrentEngineManager,
    private val downloadTaskManager: DownloadTaskManager,
    private val okHttpClient: OkHttpClient,
) : ViewModel() {
    val queryState = TextFieldState()

    private val isSearchingFlow = MutableStateFlow(false)
    private val hasSearchedFlow = MutableStateFlow(false)
    private val resultsFlow = MutableStateFlow<List<MagnetResult>>(emptyList())
    private val errorsFlow = MutableStateFlow<List<String>>(emptyList())
    private val feedbackFlow = MutableStateFlow<String?>(null)
    private val enqueuingIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val addedIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private var searchJob: Job? = null

    private data class SearchActionState(
        val isSearching: Boolean,
        val hasSearched: Boolean,
        val results: List<MagnetResult>,
        val errors: List<String>,
        val feedback: String?,
        val enqueuingIds: Set<String>,
        val addedIds: Set<String>,
    )

    private val actionStateFlow = combine(
        isSearchingFlow,
        hasSearchedFlow,
        resultsFlow,
        errorsFlow,
        feedbackFlow,
        enqueuingIdsFlow,
        addedIdsFlow,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        SearchActionState(
            isSearching = arr[0] as Boolean,
            hasSearched = arr[1] as Boolean,
            results = arr[2] as List<MagnetResult>,
            errors = arr[3] as List<String>,
            feedback = arr[4] as String?,
            enqueuingIds = arr[5] as Set<String>,
            addedIds = arr[6] as Set<String>,
        )
    }

    val uiState: StateFlow<SearchUiState> = combine(
        actionStateFlow,
        settingsRepository.settings,
    ) { action, settings: AppSettings ->
        SearchUiState(
            isSearching = action.isSearching,
            hasSearched = action.hasSearched,
            sources = settings.sources,
            results = action.results,
            history = settings.searchHistory,
            sourceErrors = action.errors,
            feedbackBanner = action.feedback,
            enqueuingResultIds = action.enqueuingIds,
            addedResultIds = action.addedIds,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SearchUiState(),
    )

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
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            feedbackFlow.value = null
            isSearchingFlow.value = true
            hasSearchedFlow.value = true
            addedIdsFlow.value = emptySet()
            val currentSources = settingsRepository.settings.first().sources
            settingsRepository.addSearchHistory(trimmed)
            val outcome = searchRepository.search(trimmed, currentSources)
            outcome.onSuccess {
                resultsFlow.value = it.results
                errorsFlow.value = it.errors
            }.onFailure { err ->
                resultsFlow.value = emptyList()
                errorsFlow.value = listOf(err.message ?: "搜索失败")
            }
            isSearchingFlow.value = false
        }
    }

    fun startResultDownload(result: MagnetResult, onNavigateToTasks: () -> Unit) {
        if (result.id in enqueuingIdsFlow.value) return
        viewModelScope.launch {
            enqueuingIdsFlow.update { it + result.id }
            try {
                TorrentForegroundService.ensureRunning(appContext)
                val sequential = settingsRepository.settings.first().sequentialStreaming
                val torrentUrl = result.torrentUrl
                if (result.magnetUri.isBlank() && !torrentUrl.isNullOrBlank()) {
                    feedbackFlow.value = "正在下载种子文件..."
                    val downloadResult = runCatching {
                        val bytes = okHttpClient.downloadTorrentBytes(torrentUrl)
                        torrentEngineManager.parseTorrentBytes(bytes).getOrThrow()
                    }
                    downloadResult.onSuccess { meta ->
                        val chosen = meta.files.filter { it.selected }.map { it.index }
                        val res = downloadTaskManager.enqueueTorrentMetadata(meta, chosen, sequential)
                        addedIdsFlow.update { it + result.id }
                        feedbackFlow.value = if (res.alreadyExisted) {
                            "任务已在列表中：${res.task.title}"
                        } else {
                            "已添加下载：${res.task.title}"
                        }
                        onNavigateToTasks()
                    }.onFailure { err ->
                        feedbackFlow.value = err.message ?: "下载种子文件失败"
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
                    feedbackFlow.value = if (res.alreadyExisted) {
                        "任务已在列表中：${res.task.title}"
                    } else {
                        "已添加下载：${res.task.title}"
                    }
                    onNavigateToTasks()
                }.onFailure { err ->
                    feedbackFlow.value = err.message ?: "添加任务失败"
                }
            } finally {
                enqueuingIdsFlow.update { it - result.id }
            }
        }
    }

    fun clearFeedback() {
        feedbackFlow.value = null
    }
}

@Composable
fun SearchScreen(
    contentPadding: PaddingValues,
    onOpenMagnet: (String) -> Unit = {},
    onNavigateToTasks: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    viewModel: SearchViewModel = koinViewModel(),
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var hasStorageAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasStorageAccess = Environment.isExternalStorageManager()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun triggerSearch(text: String) {
        keyboard?.hide()
        focusManager.clearFocus()
        viewModel.submitQuery(text, onOpenMagnet)
    }

    val dismissKeyboardModifier = Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
    ) {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(dismissKeyboardModifier)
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
                text = "搜索",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!hasStorageAccess) {
                SuggestionChip(
                    onClick = onNavigateToSettings,
                    shape = CircleShape,
                    label = { Text("需授权存储权限", maxLines = 1, softWrap = false) },
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))

        // Liquid Glass zone 1: Clean Search bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .translucentGlassPill(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                    borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                )
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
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
                                text = "输入关键词搜索资源",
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
                    .padding(horizontal = 10.dp),
            )
            if (viewModel.queryState.text.isNotEmpty()) {
                IconButton(
                    onClick = { viewModel.queryState.clearText() },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Clear,
                        contentDescription = "清除",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            FilledIconButton(
                onClick = { triggerSearch(viewModel.queryState.text.toString()) },
                enabled = viewModel.queryState.text.isNotBlank() && !state.isSearching,
                shape = CircleShape,
                modifier = Modifier.size(38.dp),
            ) {
                if (state.isSearching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "搜索",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = state.isSearching && state.results.isNotEmpty(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (state.history.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "最近搜索",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.history, key = { it }) { item ->
                    SuggestionChip(
                        onClick = {
                            viewModel.queryState.setTextAndPlaceCursorAtEnd(item)
                            triggerSearch(item)
                        },
                        shape = CircleShape,
                        label = {
                            Text(
                                text = item,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = state.feedbackBanner != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            state.feedbackBanner?.let { msg ->
                Column {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = viewModel::clearFeedback,
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(Icons.Rounded.Clear, contentDescription = "关闭提示", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when {
                state.isSearching && state.results.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "正在聚合搜索多个资源站...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                state.results.isEmpty() -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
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
                    }
                }
                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                    ) {
                        if (state.sourceErrors.isNotEmpty()) {
                            item {
                                Surface(
                                    onClick = onNavigateToSettings,
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = "部分源未响应：${state.sourceErrors.joinToString("；")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "设置",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                        items(state.results, key = { it.id }) { item ->
                            SearchResultCard(
                                item = item,
                                isEnqueuing = item.id in state.enqueuingResultIds,
                                isAdded = item.id in state.addedResultIds,
                                onDownload = {
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                    viewModel.startResultDownload(item, onNavigateToTasks)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    item: MagnetResult,
    isEnqueuing: Boolean,
    isAdded: Boolean,
    onDownload: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(12.dp))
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
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = "${item.seeders} 做种",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = onDownload,
                    enabled = !isEnqueuing,
                    shape = CircleShape,
                    colors = if (isAdded) {
                        ButtonDefaults.filledTonalButtonColors()
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    when {
                        isEnqueuing -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("添加中", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                        isAdded -> {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("已添加", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                        else -> {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("下载", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}
