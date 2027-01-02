package dev.koft.veladl.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.matchesPluginFilters
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.navigation.LocalWallpaperBackdrop
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.LocalVelaWindowSizeClass
import dev.koft.veladl.ui.platform.PlatformBackHandler
import dev.koft.veladl.ui.screens.search.SearchDetailBottomSheet
import dev.koft.veladl.ui.screens.search.SearchFloatingBar
import dev.koft.veladl.ui.screens.search.SearchFloatingHistoryPanel
import dev.koft.veladl.ui.screens.search.SearchInitialLoadingState
import dev.koft.veladl.ui.screens.search.SearchResultsList
import dev.koft.veladl.ui.screens.search.WIDE_SEARCH_BAR_WIDTH
import dev.koft.veladl.ui.screens.search.copyTextToClipboard
import dev.koft.veladl.ui.screens.search.filterHistoryItems
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun SearchScreen(
    contentPadding: PaddingValues,
    onOpenMagnet: (String) -> Unit = {},
    onNavigateToTasks: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    viewModel: SearchViewModel = koinViewModel(),
) {
    val actions = LocalPlatformActions.current
    val windowSizeClass = LocalVelaWindowSizeClass.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val liquidMenu = LocalLiquidMenuController.current
    val appToast = LocalAppToastController.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val livePluginFilterState = viewModel.pluginFilterStateFlow.collectAsStateWithLifecycle()
    val loadedPlugins by viewModel.pluginManager.pluginsFlow.collectAsStateWithLifecycle()

    var isSearchFocused by remember { mutableStateOf(false) }
    var detailResult by remember { mutableStateOf<MagnetResult?>(null) }

    fun dismissKeyboard() {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    fun triggerSearch(text: String) {
        dismissKeyboard()
        viewModel.submitQuery(text, onOpenMagnet)
    }

    fun copyWithFeedback(text: String, toast: String? = null) {
        if (!copyTextToClipboard(actions, "vela_copy", text)) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val message = toast ?: "已复制磁力链接"
        appToast?.show(message, autoDismissMs = 2_000L) ?: viewModel.notifyCopied(message)
    }

    fun isResultInTasks(item: MagnetResult): Boolean {
        val normalizedHash = item.infoHash.trim().lowercase()
        return if (normalizedHash.isNotEmpty()) {
            normalizedHash in state.existingTaskHashes
        } else {
            item.id in state.addedResultIds
        }
    }

    val enabledSources = remember(state.sources) { state.sources.filter { it.enabled } }
    val activeSearchSource = remember(enabledSources, state.selectedSearchSourceId) {
        enabledSources.firstOrNull { it.id == state.selectedSearchSourceId }
    }
    val activePluginManifest: PluginManifest? = remember(activeSearchSource, loadedPlugins) {
        activeSearchSource?.let { viewModel.pluginManager.resolveForSource(it)?.manifest }
    }
    val availableSortOrders = remember(activePluginManifest) {
        val sortOptions = activePluginManifest?.sortOptions
        if (!sortOptions.isNullOrEmpty()) {
            sortOptions.mapNotNull { opt ->
                when (opt.metric.lowercase()) {
                    "default" -> SearchSortOrder.DEFAULT
                    "published_desc" -> SearchSortOrder.PUBLISHED_DESC
                    "seeders" -> SearchSortOrder.SEEDERS
                    "size" -> SearchSortOrder.SIZE
                    else -> null
                }
            }.ifEmpty { listOf(SearchSortOrder.DEFAULT) }
        } else {
            listOf(SearchSortOrder.DEFAULT, SearchSortOrder.SEEDERS, SearchSortOrder.SIZE)
        }
    }
    val activePluginItems = remember(activePluginManifest, state.results) {
        if (activePluginManifest == null) emptyList() else state.results.mapNotNull { it.pluginItem }
    }
    val sortedResults = remember(
        state.results,
        state.sortOrder,
        state.pluginFilterState,
        activePluginManifest,
    ) {
        val filtered = if (activePluginManifest != null &&
            activePluginManifest.filters.isNotEmpty() &&
            state.pluginFilterState.hasActiveFilter
        ) {
            state.results.filter { item ->
                val pItem = item.pluginItem ?: return@filter false
                matchesPluginFilters(pItem, activePluginManifest.filters, state.pluginFilterState)
            }
        } else {
            state.results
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
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
            .distinctUntilChanged()
            .debounce(100L)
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

    val dismissKeyboardOnScroll = remember(keyboard, focusManager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && abs(available.y) > 4f) {
                    dismissKeyboard()
                }
                return Offset.Zero
            }
        }
    }

    val topInset = contentPadding.calculateTopPadding()
    val wallpaperBackdrop = LocalWallpaperBackdrop.current
    val resultsListBackdrop = rememberLayerBackdrop { drawContent() }
    // Combine wallpaper and transparent result list so top glass refracts both without self-sampling.
    val resultsBackdrop = rememberCombinedBackdrop(wallpaperBackdrop, resultsListBackdrop)
    val floatingHeaderTopPadding = topInset + 10.dp + 44.dp + 14.dp
    val showInlineHistory = state.history.isNotEmpty() && (!state.hasSearched || state.results.isEmpty())
    val currentQueryText = viewModel.queryState.text.toString()
    val isWideSearchLayout = windowSizeClass.isMediumOrExpanded
    var manualSearchExpanded by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val isSearchExpanded = !isWideSearchLayout ||
        manualSearchExpanded ||
        isSearchFocused ||
        currentQueryText.isNotEmpty() ||
        state.isSearching
    LaunchedEffect(isWideSearchLayout, manualSearchExpanded) {
        if (isWideSearchLayout && manualSearchExpanded) {
            withFrameNanos { }
            runCatching { searchFocusRequester.requestFocus() }
        }
    }
    PlatformBackHandler(enabled = isWideSearchLayout && isSearchExpanded && currentQueryText.isEmpty() && !state.isSearching) {
        manualSearchExpanded = false
        dismissKeyboard()
    }
    val filteredHistory = remember(state.history, currentQueryText) {
        filterHistoryItems(state.history, currentQueryText)
    }
    val showFloatingHistory = isSearchFocused && state.results.isNotEmpty() && filteredHistory.isNotEmpty()
    val needsStoragePermChip = state.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD &&
        !actions.hasPublicStorageAccess()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(keyboard, focusManager) {
                detectTapGestures(onTap = { dismissKeyboard() })
            },
    ) {
        val canPullRefresh = (state.hasSearched || state.lastQuery.isNotBlank()) &&
            !(state.isSearching && !state.isRefreshing && state.results.isEmpty())
        val pullRefreshState = rememberPullToRefreshState()

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refreshSearch,
            state = pullRefreshState,
            enabled = canPullRefresh,
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(resultsListBackdrop),
            indicator = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = floatingHeaderTopPadding),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    PullToRefreshDefaults.Indicator(
                        state = pullRefreshState,
                        isRefreshing = state.isRefreshing,
                    )
                }
            },
        ) {
            if (state.isSearching && !state.isRefreshing && state.results.isEmpty()) {
                SearchInitialLoadingState(
                    sourceName = activeSearchSource?.name,
                    topPadding = floatingHeaderTopPadding,
                )
            } else {
                SearchResultsList(
                    listState = listState,
                    topPadding = floatingHeaderTopPadding,
                    bottomPadding = contentPadding.calculateBottomPadding(),
                    needsStoragePermChip = needsStoragePermChip,
                    showInlineHistory = showInlineHistory,
                    history = state.history,
                    hasSearched = state.hasSearched,
                    sourceErrors = state.sourceErrors,
                    alternativeSources = enabledSources.filter { it.id != activeSearchSource?.id },
                    results = sortedResults,
                    resolvedMedia = state.resolvedMedia,
                    enqueuingResultIds = state.enqueuingResultIds,
                    isLoadingMore = state.isLoadingMore,
                    hasMore = state.hasMore,
                    loadMoreError = state.loadMoreError,
                    isResultInTasks = ::isResultInTasks,
                    onNavigateToSettings = onNavigateToSettings,
                    onSwitchSourceAndSearch = { sourceId ->
                        viewModel.setSearchSource(sourceId)
                        if (state.lastQuery.isNotBlank() && viewModel.queryState.text.toString().trim() != state.lastQuery) {
                            viewModel.queryState.setTextAndPlaceCursorAtEnd(state.lastQuery)
                            triggerSearch(state.lastQuery)
                        }
                    },
                    onSelectHistory = { item ->
                        viewModel.queryState.setTextAndPlaceCursorAtEnd(item)
                        triggerSearch(item)
                    },
                    onRemoveHistory = { item ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.removeHistory(item)
                    },
                    onClearHistory = viewModel::clearHistory,
                    onCardClick = { item, pluginItem ->
                        dismissKeyboard()
                        detailResult = item
                        if (pluginItem.primaryAction.type == "open_detail") {
                            viewModel.loadPluginDetail(item)
                        }
                    },
                    onCardLongClick = { item, pluginItem ->
                        val longPress = pluginItem.longPressAction
                        val copyText = longPress?.text ?: item.magnetUri.ifBlank { item.torrentUrl.orEmpty() }
                        copyWithFeedback(copyText, longPress?.toast)
                    },
                    onCtaClick = { item, pluginItem, isAdded ->
                        dismissKeyboard()
                        when (pluginItem.card.ctaAction?.type) {
                            "open_detail" -> {
                                detailResult = item
                                viewModel.loadPluginDetail(item)
                            }
                            else -> if (isAdded) {
                                onNavigateToTasks()
                            } else {
                                viewModel.startResultDownload(item, onNavigateToTasks)
                            }
                        }
                    },
                    onRetryLoadMore = viewModel::loadMoreResults,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .nestedScroll(dismissKeyboardOnScroll),
                )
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
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.42f))
                    .pointerInput(keyboard, focusManager) {
                        detectTapGestures { dismissKeyboard() }
                    },
            )
        }

        // Soft bottom fade scrim so scrolling results fade smoothly above the floating nav bar / FAB
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(contentPadding.calculateBottomPadding().coerceAtLeast(48.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.background.copy(alpha = 0.62f),
                        ),
                    ),
                ),
        )

        SearchFloatingBar(
            backdrop = resultsBackdrop,
            queryState = viewModel.queryState,
            isSearching = state.isSearching,
            isRefreshing = state.isRefreshing,
            enabledSources = enabledSources,
            activeSearchSource = activeSearchSource,
            selectedSearchSourceId = state.selectedSearchSourceId,
            loadedPlugins = loadedPlugins,
            pluginManager = viewModel.pluginManager,
            activePluginManifest = activePluginManifest,
            activePluginItems = activePluginItems,
            pluginFilterState = state.pluginFilterState,
            liveFilterStateProvider = { livePluginFilterState.value },
            sortOrder = state.sortOrder,
            availableSortOrders = availableSortOrders,
            hasResults = state.results.isNotEmpty(),
            liquidMenu = liquidMenu,
            splitLayout = isWideSearchLayout,
            isSearchExpanded = isSearchExpanded,
            searchFocusRequester = searchFocusRequester,
            onExpandSearch = { manualSearchExpanded = true },
            onDismissKeyboard = ::dismissKeyboard,
            onFocusChanged = { focused ->
                val wasFocused = isSearchFocused
                isSearchFocused = focused
                // Only collapse on a real blur (true -> false); ignore the initial false fired when mounting.
                if (wasFocused && !focused && isWideSearchLayout && viewModel.queryState.text.isEmpty() && !state.isSearching) {
                    manualSearchExpanded = false
                }
            },
            onSubmitQuery = ::triggerSearch,
            onCancelSearch = viewModel::cancelSearchIfRunning,
            onSelectSource = viewModel::setSearchSource,
            onSelectSortOrder = viewModel::setSortOrder,
            onSelectSingleFilter = viewModel::setPluginSingleFilter,
            onToggleMultiFilter = viewModel::togglePluginMultiFilter,
            onToggleSwitchFilter = viewModel::togglePluginSwitchFilter,
            onClearFilters = viewModel::clearPluginFilters,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(top = topInset + 10.dp, start = 20.dp, end = 20.dp),
        )

        val showToolbarButtonsForHistory = activePluginManifest != null || state.results.isNotEmpty()
        val hasPluginFiltersForHistory = activePluginManifest?.filters?.isNotEmpty() == true
        val trailingToolbarWidth = (if (showToolbarButtonsForHistory) 52.dp else 0.dp) +
            (if (showToolbarButtonsForHistory && hasPluginFiltersForHistory) 52.dp else 0.dp)

        AnimatedVisibility(
            visible = showFloatingHistory,
            enter = fadeIn(animationSpec = tween(180)) +
                slideInVertically(animationSpec = tween(200), initialOffsetY = { -it / 8 }) +
                expandVertically(animationSpec = tween(200), expandFrom = Alignment.Top),
            exit = fadeOut(animationSpec = tween(130)) +
                slideOutVertically(animationSpec = tween(150), targetOffsetY = { -it / 10 }) +
                shrinkVertically(animationSpec = tween(150), shrinkTowards = Alignment.Top),
            modifier = if (isWideSearchLayout) {
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = topInset + 10.dp + 44.dp + 10.dp,
                        end = 20.dp + trailingToolbarWidth,
                    )
                    .width(WIDE_SEARCH_BAR_WIDTH)
            } else {
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topInset + 10.dp + 44.dp + 10.dp, start = 20.dp, end = 20.dp)
                    .fillMaxWidth()
            },
        ) {
            SearchFloatingHistoryPanel(
                backdrop = resultsBackdrop,
                items = filteredHistory,
                onSelect = { item ->
                    viewModel.queryState.setTextAndPlaceCursorAtEnd(item)
                    triggerSearch(item)
                },
                onFillQuery = { item -> viewModel.queryState.setTextAndPlaceCursorAtEnd(item) },
                onRemove = { item ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.removeHistory(item)
                },
                onClear = viewModel::clearHistory,
            )
        }
    }

    detailResult?.let { item ->
        val itemSource = state.sources.firstOrNull { it.name == item.sourceName }
        val itemManifest = itemSource?.let { viewModel.pluginManager.resolveForSource(it)?.manifest }
        SearchDetailBottomSheet(
            item = item,
            manifest = itemManifest,
            pluginDetail = state.pluginDetail,
            mediaInfo = state.resolvedMedia[item.id] ?: item.inlineMedia,
            isAdded = isResultInTasks(item),
            isEnqueuing = item.id in state.enqueuingResultIds,
            existingTaskHashes = state.existingTaskHashes,
            enqueuingResultIds = state.enqueuingResultIds,
            onDismiss = {
                detailResult = null
                viewModel.clearPluginDetail()
            },
            onRetryPluginDetail = { viewModel.loadPluginDetail(item, forceRefresh = true) },
            onCopyText = { text, toast -> copyWithFeedback(text, toast) },
            onOpenMagnet = onOpenMagnet,
            onDownloadResource = { res ->
                viewModel.startPluginResourceDownload(res, item.sourceName, onNavigateToTasks, sourceItem = item)
            },
            onStartDownload = { viewModel.startResultDownload(item, onNavigateToTasks) },
            onNavigateToTasks = onNavigateToTasks,
        )
    }
}
