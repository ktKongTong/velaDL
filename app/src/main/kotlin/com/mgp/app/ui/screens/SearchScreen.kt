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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Sailing
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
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
import com.mgp.app.data.media.SearchMediaEnricher
import com.mgp.app.data.remote.downloadTorrentBytes
import com.mgp.app.domain.media.ReleaseTitleParser
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.ParsedReleaseTitle
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.model.SubtitleLanguage
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.model.isEligibleForMediaScraping
import com.mgp.app.domain.model.resolveMediaFilterKey
import com.mgp.app.domain.model.resolveMediaFilterLabel
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.torrent.TorrentEngineRouter
import com.mgp.app.ui.components.LiquidMenuItem
import com.mgp.app.ui.components.LocalLiquidMenuController
import com.mgp.app.ui.components.PosterThumbnail
import com.mgp.app.ui.components.translucentGlassPill
import com.mgp.app.ui.screens.search.DetailStatPill
import com.mgp.app.ui.screens.search.GenericSearchResultCard
import com.mgp.app.ui.screens.search.MediaFilter
import com.mgp.app.ui.screens.search.MikanFilterSheetContent
import com.mgp.app.ui.screens.search.MikanFilterState
import com.mgp.app.ui.screens.search.MikanQuality
import com.mgp.app.ui.screens.search.MikanResultCard
import com.mgp.app.ui.screens.search.buildMikanFacets
import com.mgp.app.ui.screens.search.formatPublishedDateTime
import com.mgp.app.ui.screens.search.mediaSourceLabel
import com.mgp.app.ui.screens.search.seederHealthColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

enum class SearchSortOrder(val label: String) {
    DEFAULT("综合"),
    SEEDERS("做种最多"),
    PUBLISHED_DESC("最新发布"),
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
    val parsedTitles: Map<String, ParsedReleaseTitle> = emptyMap(),
    val resolvedMedia: Map<String, MediaInfo> = emptyMap(),
    val activeMediaFilter: MediaFilter? = null,
    val mikanFilter: MikanFilterState = MikanFilterState(),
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
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val loadMoreError: String? = null,
)

private data class PaginationState(
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
)

class SearchViewModel(
    private val appContext: Context,
    private val searchRepository: SearchRepository,
    private val settingsRepository: SettingsRepository,
    private val taskRepository: TaskRepository,
    private val torrentEngineManager: TorrentEngineRouter,
    private val downloadTaskManager: DownloadTaskManager,
    private val okHttpClient: OkHttpClient,
    private val mediaEnricher: SearchMediaEnricher,
) : ViewModel() {
    val queryState = TextFieldState()

    private val isSearchingFlow = MutableStateFlow(false)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val hasSearchedFlow = MutableStateFlow(false)
    private val lastQueryFlow = MutableStateFlow("")
    private val resultsFlow = MutableStateFlow<List<MagnetResult>>(emptyList())
    private val paginationFlow = MutableStateFlow(PaginationState())
    private val parsedTitlesFlow = MutableStateFlow<Map<String, ParsedReleaseTitle>>(emptyMap())
    private val resolvedMediaFlow = MutableStateFlow<Map<String, MediaInfo>>(emptyMap())
    private val activeMediaFilterFlow = MutableStateFlow<MediaFilter?>(null)
    private val mikanFilterFlow = MutableStateFlow(MikanFilterState())
    private val errorsFlow = MutableStateFlow<List<String>>(emptyList())
    private val sortOrderFlow = MutableStateFlow(SearchSortOrder.DEFAULT)
    private val selectedSearchSourceIdFlow = MutableStateFlow<String?>(null)
    private val isMultiSourceSearchFlow = MutableStateFlow(true)
    private val selectedSourceFlow = MutableStateFlow<String?>(null)
    private val toastFlow = MutableStateFlow<SearchToast?>(null)
    private val enqueuingIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val addedIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var enrichmentScope: CoroutineScope = newEnrichmentScope()
    private var toastDismissJob: Job? = null
    private var currentMikanOrigin: String? = null
    private var currentTargetSources: List<SearchSource> = emptyList()
    private var nextCursors: Map<String, String> = emptyMap()
    private val requestedEnrichIds = HashSet<String>()

    private fun newEnrichmentScope(): CoroutineScope =
        CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))

    private fun resetEnrichmentScope() {
        enrichmentScope.cancel()
        enrichmentScope = newEnrichmentScope()
        requestedEnrichIds.clear()
    }

    private data class SearchQueryState(
        val isSearching: Boolean,
        val isRefreshing: Boolean,
        val hasSearched: Boolean,
        val isMultiSourceSearch: Boolean,
        val lastQuery: String,
        val results: List<MagnetResult>,
        val errors: List<String>,
        val pagination: PaginationState,
    )

    private data class SearchMediaState(
        val parsedTitles: Map<String, ParsedReleaseTitle>,
        val resolvedMedia: Map<String, MediaInfo>,
        val activeMediaFilter: MediaFilter?,
        val mikanFilter: MikanFilterState,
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
        combine(lastQueryFlow, resultsFlow, errorsFlow, paginationFlow) { lastQuery, results, errors, pagination ->
            listOf<Any>(lastQuery, results, errors, pagination)
        },
    ) { flags, tail ->
        @Suppress("UNCHECKED_CAST")
        SearchQueryState(
            isSearching = flags[0],
            isRefreshing = flags[1],
            hasSearched = flags[2],
            isMultiSourceSearch = flags[3],
            lastQuery = tail[0] as String,
            results = tail[1] as List<MagnetResult>,
            errors = tail[2] as List<String>,
            pagination = tail[3] as PaginationState,
        )
    }

    private val mediaStateFlow = combine(
        parsedTitlesFlow,
        resolvedMediaFlow,
        activeMediaFilterFlow,
        mikanFilterFlow,
    ) { parsed, media, filter, mikanFilter ->
        SearchMediaState(
            parsedTitles = parsed,
            resolvedMedia = media,
            activeMediaFilter = filter,
            mikanFilter = mikanFilter,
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
        mediaStateFlow,
        interactiveStateFlow,
        settingsRepository.settings,
    ) { queryMeta, mediaState, interactive, settings: AppSettings ->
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
            parsedTitles = mediaState.parsedTitles,
            resolvedMedia = mediaState.resolvedMedia,
            activeMediaFilter = mediaState.activeMediaFilter,
            mikanFilter = mediaState.mikanFilter,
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
            isLoadingMore = queryMeta.pagination.isLoadingMore,
            hasMore = queryMeta.pagination.hasMore,
            loadMoreError = queryMeta.pagination.error,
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
        mikanFilterFlow.value = MikanFilterState()
        activeMediaFilterFlow.value = null
        val targetType = uiState.value.sources.firstOrNull { it.id == sourceId }?.type
        if (targetType == SearchSourceType.MIKAN_RSS && sortOrderFlow.value == SearchSortOrder.SEEDERS) {
            sortOrderFlow.value = SearchSortOrder.DEFAULT
        } else if (targetType != SearchSourceType.MIKAN_RSS && sortOrderFlow.value == SearchSortOrder.PUBLISHED_DESC) {
            sortOrderFlow.value = SearchSortOrder.DEFAULT
        }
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

    fun setMediaFilter(filter: MediaFilter?) {
        activeMediaFilterFlow.value = if (activeMediaFilterFlow.value?.key == filter?.key) null else filter
    }

    fun clearMediaFilter() {
        activeMediaFilterFlow.value = null
    }

    fun setMikanReleaseGroup(group: String?) {
        mikanFilterFlow.update { current ->
            current.copy(releaseGroup = if (current.releaseGroup == group) null else group)
        }
    }

    fun setMikanQuality(quality: MikanQuality?) {
        mikanFilterFlow.update { current ->
            current.copy(quality = quality)
        }
    }

    fun toggleMikanSubtitleLanguage(language: SubtitleLanguage) {
        mikanFilterFlow.update { current ->
            val next = if (language in current.subtitleLanguages) {
                current.subtitleLanguages - language
            } else {
                current.subtitleLanguages + language
            }
            current.copy(subtitleLanguages = next)
        }
    }

    fun toggleMikanBatchOnly() {
        mikanFilterFlow.update { it.copy(batchOnly = !it.batchOnly) }
    }

    fun clearMikanFilters() {
        mikanFilterFlow.value = MikanFilterState()
    }

    /**
     * Triggers lazy, singleflight-coalesced metadata lookup for visible search results.
     * Safe to call repeatedly on scroll; already requested IDs in this search are skipped.
     */
    fun requestEnrichment(items: List<MagnetResult>) {
        if (items.isEmpty()) return
        val scope = enrichmentScope
        val mikanOrigin = currentMikanOrigin
        val parsedMap = parsedTitlesFlow.value
        val toFetch = items.filter { item ->
            item.inlineMedia == null &&
                item.isEligibleForMediaScraping() &&
                item.id !in resolvedMediaFlow.value &&
                requestedEnrichIds.add(item.id)
        }
        if (toFetch.isEmpty()) return
        for (item in toFetch) {
            val parsed = parsedMap[item.id] ?: ReleaseTitleParser.parse(item.title)
            scope.launch {
                val info = mediaEnricher.enrich(item, parsed, mikanOrigin)
                if (info != null) {
                    resolvedMediaFlow.update { current ->
                        if (current[item.id] == info) current else current + (item.id to info)
                    }
                }
            }
        }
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
        loadMoreJob?.cancel()
        paginationFlow.update { it.copy(isLoadingMore = false) }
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
        loadMoreJob?.cancel()
        resetEnrichmentScope()
        nextCursors = emptyMap()
        paginationFlow.value = PaginationState()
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
            currentTargetSources = targetSources
            currentMikanOrigin = targetSources.firstOrNull { it.type == SearchSourceType.MIKAN_RSS }?.baseUrl
            val multiSource = targetSources.size > 1
            isMultiSourceSearchFlow.value = multiSource
            if (!fromPullToRefresh || !multiSource) {
                selectedSourceFlow.value = null
            }
            if (!fromPullToRefresh) {
                activeMediaFilterFlow.value = null
                mikanFilterFlow.value = MikanFilterState()
            }
            addedIdsFlow.value = emptySet()
            settingsRepository.addSearchHistory(query)
            val outcome = searchRepository.searchPage(query, targetSources, cursors = emptyMap())
            outcome.onSuccess {
                val parsed = it.results.associate { r -> r.id to ReleaseTitleParser.parse(r.title) }
                val immediateMedia = LinkedHashMap<String, MediaInfo>()
                for (r in it.results) {
                    val cached = mediaEnricher.getCached(r, parsed.getValue(r.id))
                    if (cached != null) immediateMedia[r.id] = cached
                }
                nextCursors = it.nextCursors
                parsedTitlesFlow.value = parsed
                resolvedMediaFlow.value = immediateMedia
                resultsFlow.value = it.results
                errorsFlow.value = it.errors
                paginationFlow.value = PaginationState(
                    isLoadingMore = false,
                    hasMore = it.hasMore,
                    error = null,
                )
                // Warm up the first screenful right away before LazyColumn emits scroll deltas.
                requestEnrichment(it.results.take(8))
            }.onFailure { err ->
                if (!fromPullToRefresh) {
                    resultsFlow.value = emptyList()
                    parsedTitlesFlow.value = emptyMap()
                    resolvedMediaFlow.value = emptyMap()
                    activeMediaFilterFlow.value = null
                    nextCursors = emptyMap()
                    paginationFlow.value = PaginationState()
                }
                errorsFlow.value = listOf(err.message ?: "搜索失败")
            }
            isSearchingFlow.value = false
            isRefreshingFlow.value = false
        }
    }

    /**
     * Fetches the next page for every source that still has an active pagination cursor.
     * Appends brand-new unique items to preserve scroll stability on earlier pages.
     */
    fun loadMoreResults() {
        val query = lastQueryFlow.value
        val cursors = nextCursors
        if (query.isBlank() ||
            cursors.isEmpty() ||
            isSearchingFlow.value ||
            paginationFlow.value.isLoadingMore
        ) {
            return
        }
        val targetSources = currentTargetSources.filter { it.id in cursors }
        if (targetSources.isEmpty()) {
            nextCursors = emptyMap()
            paginationFlow.value = PaginationState(hasMore = false)
            return
        }
        loadMoreJob?.cancel()
        paginationFlow.value = PaginationState(isLoadingMore = true, hasMore = true, error = null)
        loadMoreJob = viewModelScope.launch {
            val outcome = searchRepository.searchPage(query, targetSources, cursors)
            outcome.onSuccess { page ->
                val existing = resultsFlow.value
                val existingKeys = existing.mapTo(HashSet(existing.size * 2)) {
                    if (it.infoHash.isNotBlank()) it.infoHash.lowercase() else it.id
                }
                val appended = page.results.filter { item ->
                    val key = if (item.infoHash.isNotBlank()) item.infoHash.lowercase() else item.id
                    existingKeys.add(key)
                }
                if (appended.isNotEmpty()) {
                    val newParsed = appended.associate { r -> r.id to ReleaseTitleParser.parse(r.title) }
                    val newMedia = LinkedHashMap<String, MediaInfo>()
                    for (r in appended) {
                        val cached = mediaEnricher.getCached(r, newParsed.getValue(r.id))
                        if (cached != null) newMedia[r.id] = cached
                    }
                    parsedTitlesFlow.update { it + newParsed }
                    if (newMedia.isNotEmpty()) {
                        resolvedMediaFlow.update { it + newMedia }
                    }
                    resultsFlow.update { it + appended }
                }
                val allFailed = appended.isEmpty() && page.errors.isNotEmpty() && page.nextCursors.isEmpty()
                if (allFailed) {
                    // Keep existing cursors so tapping Retry in the footer re-requests the failed page.
                    paginationFlow.value = PaginationState(
                        isLoadingMore = false,
                        hasMore = nextCursors.isNotEmpty(),
                        error = page.errors.joinToString("；"),
                    )
                } else {
                    // Advance cursors for sources we queried this round; keep any untouched sources intact.
                    val updatedCursors = nextCursors.toMutableMap()
                    for (src in targetSources) {
                        val next = page.nextCursors[src.id]
                        if (next != null) {
                            updatedCursors[src.id] = next
                        } else {
                            updatedCursors.remove(src.id)
                        }
                    }
                    nextCursors = updatedCursors
                    paginationFlow.value = PaginationState(
                        isLoadingMore = false,
                        hasMore = updatedCursors.isNotEmpty(),
                        error = null,
                    )
                }
            }.onFailure { err ->
                paginationFlow.value = PaginationState(
                    isLoadingMore = false,
                    hasMore = nextCursors.isNotEmpty(),
                    error = err.message ?: "加载更多失败",
                )
            }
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
    override fun onCleared() {
        searchJob?.cancel()
        loadMoreJob?.cancel()
        enrichmentScope.cancel()
        toastDismissJob?.cancel()
        super.onCleared()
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
    var showMikanFilterSheet by remember { mutableStateOf(false) }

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

    val isMikanMode = remember(state.selectedSearchSourceId, state.sources, state.results) {
        val selectedType = state.sources.firstOrNull { it.id == state.selectedSearchSourceId }?.type
        selectedType == SearchSourceType.MIKAN_RSS ||
            (state.results.isNotEmpty() && state.results.all { it.sourceType == SearchSourceType.MIKAN_RSS })
    }

    val availableSortOrders = remember(isMikanMode) {
        if (isMikanMode) {
            listOf(SearchSortOrder.DEFAULT, SearchSortOrder.PUBLISHED_DESC, SearchSortOrder.SIZE)
        } else {
            listOf(SearchSortOrder.DEFAULT, SearchSortOrder.SEEDERS, SearchSortOrder.SIZE)
        }
    }

    val mikanFacets = remember(isMikanMode, state.results, state.parsedTitles) {
        if (!isMikanMode) {
            null
        } else {
            val parsedList = state.results.mapNotNull { state.parsedTitles[it.id] }
            buildMikanFacets(parsedList)
        }
    }

    val sortedResults = remember(
        state.results,
        state.sortOrder,
        state.selectedSource,
        state.activeMediaFilter,
        state.mikanFilter,
        isMikanMode,
        state.parsedTitles,
        state.resolvedMedia,
    ) {
        val bySource = if (state.selectedSource == null) {
            state.results
        } else {
            state.results.filter { it.sourceName == state.selectedSource }
        }
        val mediaFilter = state.activeMediaFilter
        val byMedia = if (mediaFilter == null) {
            bySource
        } else {
            bySource.filter { item ->
                val media = state.resolvedMedia[item.id] ?: item.inlineMedia
                val parsed = state.parsedTitles[item.id]
                val effectiveKey = parsed?.let { resolveMediaFilterKey(it, media) } ?: media?.mediaId
                effectiveKey == mediaFilter.key ||
                    (mediaFilter.fallbackMediaKey != null && parsed?.mediaKey == mediaFilter.fallbackMediaKey)
            }
        }
        val filtered = if (isMikanMode && state.mikanFilter.hasActiveFilter) {
            byMedia.filter { item -> state.mikanFilter.matches(state.parsedTitles[item.id]) }
        } else {
            byMedia
        }
        when (state.sortOrder) {
            SearchSortOrder.DEFAULT -> filtered
            SearchSortOrder.SEEDERS -> filtered.sortedByDescending { it.seeders }
            SearchSortOrder.PUBLISHED_DESC -> filtered.sortedByDescending { it.publishedAtEpochMs ?: 0L }
            SearchSortOrder.SIZE -> filtered.sortedByDescending { it.sizeBytes }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(sortedResults, listState) {
        if (sortedResults.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }
        }
            .distinctUntilChanged()
            .collect { visibleKeys ->
                if (visibleKeys.isEmpty()) return@collect
                val keySet = visibleKeys.toHashSet()
                var minIdx = Int.MAX_VALUE
                var maxIdx = -1
                for (i in sortedResults.indices) {
                    if (sortedResults[i].id in keySet) {
                        if (i < minIdx) minIdx = i
                        if (i > maxIdx) maxIdx = i
                    }
                }
                if (maxIdx >= minIdx) {
                    val from = (minIdx - 2).coerceAtLeast(0)
                    val to = (maxIdx + 4).coerceAtMost(sortedResults.lastIndex)
                    viewModel.requestEnrichment(sortedResults.subList(from, to + 1))
                    if (maxIdx >= sortedResults.lastIndex - 3 &&
                        state.hasMore &&
                        !state.isLoadingMore &&
                        !state.isSearching &&
                        state.loadMoreError == null
                    ) {
                        viewModel.loadMoreResults()
                    }
                }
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
    val showInlineHistory = state.history.isNotEmpty() && (!state.hasSearched || state.results.isEmpty())
    val currentQueryText = viewModel.queryState.text.toString().trim()
    val filteredHistory = remember(state.history, currentQueryText) {
        if (currentQueryText.isEmpty()) {
            state.history
        } else {
            val matches = state.history.filter {
                it.contains(currentQueryText, ignoreCase = true) && !it.equals(currentQueryText, ignoreCase = true)
            }
            matches.ifEmpty {
                // If user already typed the exact current query (e.g. just tapped search bar again), show all history.
                if (state.history.any { it.equals(currentQueryText, ignoreCase = true) }) {
                    state.history
                } else {
                    emptyList()
                }
            }
        }
    }
    val showFloatingHistory = isSearchFocused &&
        state.results.isNotEmpty() &&
        filteredHistory.isNotEmpty()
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
                        state = listState,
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

                        if (showInlineHistory) {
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
                                ResultSummaryStrip(
                                    resultCount = sortedResults.size,
                                    totalCount = state.results.size,
                                    isFiltered = state.activeMediaFilter != null ||
                                        (isMikanMode && state.mikanFilter.hasActiveFilter) ||
                                        state.selectedSource != null,
                                )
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
                                val parsed = state.parsedTitles[item.id]
                                val media = state.resolvedMedia[item.id] ?: item.inlineMedia
                                val mediaFilter = parsed?.let { p ->
                                    val key = resolveMediaFilterKey(p, media)
                                    val label = resolveMediaFilterLabel(p, media)
                                    if (key != null && label != null) {
                                        MediaFilter(
                                            key = key,
                                            label = label,
                                            fallbackMediaKey = if (media == null) p.mediaKey else null,
                                        )
                                    } else {
                                        null
                                    }
                                } ?: media?.let { m ->
                                    MediaFilter(key = m.mediaId, label = m.title)
                                }
                                if (item.sourceType == SearchSourceType.MIKAN_RSS) {
                                    MikanResultCard(
                                        item = item,
                                        parsed = parsed,
                                        media = media,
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
                                } else {
                                    GenericSearchResultCard(
                                        item = item,
                                        parsed = parsed,
                                        media = media,
                                        isActiveMediaFilter = mediaFilter != null && state.activeMediaFilter?.key == mediaFilter.key,
                                        isEnqueuing = item.id in state.enqueuingResultIds,
                                        isAdded = isAdded,
                                        onClick = {
                                            keyboard?.hide()
                                            focusManager.clearFocus()
                                            detailResult = item
                                        },
                                        onLongClick = { copyResultLink(item) },
                                        onMediaChipClick = null,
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

                            item(key = "pagination_footer") {
                                val loadMoreError = state.loadMoreError
                                when {
                                    state.isLoadingMore -> {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 14.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "正在加载更多...",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    loadMoreError != null -> {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 10.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = loadMoreError,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.error,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            TextButton(
                                                onClick = viewModel::loadMoreResults,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            ) {
                                                Text("重试", maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                    !state.hasMore -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "已加载全部结果",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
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

        // Soft dimming scrim between scrolling results and the floating search bar + history layer
        AnimatedVisibility(
            visible = showFloatingHistory,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(140)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(backgroundColor.copy(alpha = 0.42f))
                    .pointerInput(keyboard, focusManager) {
                        detectTapGestures {
                            keyboard?.hide()
                            focusManager.clearFocus()
                        }
                    },
            )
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
                                    items = availableSortOrders.map { order ->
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

                    val activeFilterCount = if (isMikanMode) {
                        state.mikanFilter.activeFilterCount + if (state.activeMediaFilter != null) 1 else 0
                    } else {
                        (if (state.selectedSource != null) 1 else 0) + if (state.activeMediaFilter != null) 1 else 0
                    }
                    if (showSourceFilter || isMikanMode) {
                        val isFilterActive = activeFilterCount > 0
                        IconButton(
                            onClick = {
                                keyboard?.hide()
                                focusManager.clearFocus()
                                if (isMikanMode) {
                                    showMikanFilterSheet = true
                                } else {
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
                                }
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .onGloballyPositioned { sourceFilterAnchor = it.boundsInRoot() },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.FilterAlt,
                                    contentDescription = if (isMikanMode) "筛选蜜柑资源" else state.selectedSource?.let { "筛选源：$it" } ?: "筛选源：全部源",
                                    tint = if (isFilterActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.size(20.dp),
                                )
                                if (activeFilterCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 5.dp, y = (-4).dp)
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = activeFilterCount.toString(),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 9.sp,
                                                lineHeight = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = MaterialTheme.colorScheme.onPrimary,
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

        // Floating Liquid Glass recent-search panel sitting on the same layer as the search bar
        AnimatedVisibility(
            visible = showFloatingHistory,
            enter = fadeIn(animationSpec = tween(180)) +
                slideInVertically(animationSpec = tween(200), initialOffsetY = { -it / 8 }) +
                expandVertically(animationSpec = tween(200), expandFrom = Alignment.Top),
            exit = fadeOut(animationSpec = tween(130)) +
                slideOutVertically(animationSpec = tween(150), targetOffsetY = { -it / 10 }) +
                shrinkVertically(animationSpec = tween(150), shrinkTowards = Alignment.Top),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topInset + 10.dp + 48.dp + 10.dp, start = 20.dp, end = 20.dp)
                .fillMaxWidth(),
        ) {
            val panelShape = RoundedCornerShape(24.dp)
            val panelSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .drawBackdrop(
                        backdrop = resultsBackdrop,
                        shape = { panelShape },
                        effects = {
                            vibrancy()
                            blur(16f.dp.toPx())
                            lens(12f.dp.toPx(), 20f.dp.toPx())
                        },
                        highlight = { Highlight.Default.copy(alpha = 0.65f) },
                        shadow = { Shadow(alpha = 0.22f) },
                        onDrawSurface = { drawRect(panelSurfaceColor) },
                    )
                    .clip(panelShape)
                    .padding(vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 10.dp, top = 4.dp, bottom = 6.dp),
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
                            .clickable {
                                viewModel.clearHistory()
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    filteredHistory.forEachIndexed { index, historyItem ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .combinedClickable(
                                    onClick = {
                                        viewModel.queryState.setTextAndPlaceCursorAtEnd(historyItem)
                                        triggerSearch(historyItem)
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.removeHistory(historyItem)
                                    },
                                )
                                .padding(start = 16.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = historyItem,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    viewModel.queryState.setTextAndPlaceCursorAtEnd(historyItem)
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NorthWest,
                                    contentDescription = "填入搜索框",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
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

    if (showMikanFilterSheet && mikanFacets != null) {
        val filterSheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
        ModalBottomSheet(
            onDismissRequest = { showMikanFilterSheet = false },
            sheetState = filterSheetState,
        ) {
            MikanFilterSheetContent(
                resultCount = sortedResults.size,
                facets = mikanFacets,
                filter = state.mikanFilter,
                hasActiveMediaFilter = state.activeMediaFilter != null,
                onSelectReleaseGroup = viewModel::setMikanReleaseGroup,
                onSelectQuality = viewModel::setMikanQuality,
                onToggleSubtitleLanguage = viewModel::toggleMikanSubtitleLanguage,
                onToggleBatchOnly = viewModel::toggleMikanBatchOnly,
                onClearAll = {
                    viewModel.clearMikanFilters()
                    viewModel.clearMediaFilter()
                },
                onDismiss = { showMikanFilterSheet = false },
            )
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
        val detailParsed = state.parsedTitles[item.id]
        val detailMedia = state.resolvedMedia[item.id] ?: item.inlineMedia
        val hasBackdropCover = !detailMedia?.coverUrl.isNullOrBlank()
        val sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow

        ModalBottomSheet(
            onDismissRequest = { detailResult = null },
            sheetState = sheetState,
            containerColor = sheetContainerColor,
            dragHandle = null,
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                if (hasBackdropCover && detailMedia != null) {
                    PosterThumbnail(
                        coverUrl = detailMedia.coverUrl,
                        contentDescription = detailMedia.title,
                        shape = RectangleShape,
                        showPlaceholder = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .align(Alignment.TopCenter),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    0f to sheetContainerColor.copy(alpha = 0.28f),
                                    0.42f to sheetContainerColor.copy(alpha = 0.68f),
                                    0.78f to sheetContainerColor.copy(alpha = 0.94f),
                                    1f to sheetContainerColor,
                                ),
                            ),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Drag handle overlaid cleanly on top of the backdrop
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = if (hasBackdropCover) 28.dp else 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (hasBackdropCover) {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                    },
                                ),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (detailMedia != null) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = detailMedia.title,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                detailMedia.originalTitle?.let { orig ->
                                    Text(
                                        text = orig,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 2.dp),
                                ) {
                                    detailMedia.year?.let { DetailStatPill(text = "$it") }
                                    detailMedia.rating?.let { r ->
                                        DetailStatPill(
                                            text = String.format(Locale.US, "★ %.1f", r),
                                            contentColor = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    detailMedia.totalEpisodes?.let { eps ->
                                        DetailStatPill(text = "$eps 集")
                                    }
                                    DetailStatPill(text = mediaSourceLabel(detailMedia.source))
                                }
                                detailMedia.summary?.let { summary ->
                                    Text(
                                        text = summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            }
                        }

                        Text(
                            text = item.title,
                            style = if (detailMedia != null) {
                                MaterialTheme.typography.bodyMedium
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                            color = if (detailMedia != null) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val isMikanItem = item.sourceType == SearchSourceType.MIKAN_RSS
                            if (item.sizeBytes > 0L) {
                                DetailStatPill(text = formatBytes(item.sizeBytes))
                            }
                            if (!isMikanItem) {
                                DetailStatPill(
                                    text = "${item.seeders} 做种",
                                    contentColor = seederHealthColor(item.seeders),
                                )
                                if (item.leechers > 0) {
                                    DetailStatPill(text = "${item.leechers} 下载")
                                }
                            } else {
                                item.publishedAtEpochMs?.let { ts ->
                                    DetailStatPill(text = formatPublishedDateTime(ts))
                                }
                            }
                            DetailStatPill(text = item.sourceName)
                            detailParsed?.releaseGroup?.let { DetailStatPill(text = it) }
                            detailParsed?.compactTags?.forEach { tag -> DetailStatPill(text = tag) }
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
    }
}

@Composable
private fun ResultSummaryStrip(
    resultCount: Int,
    totalCount: Int,
    isFiltered: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isFiltered) {
                "$resultCount / $totalCount 条结果"
            } else {
                "$resultCount 条结果"
            },
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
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
