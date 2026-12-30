package dev.koft.veladl.ui.screens

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.koft.veladl.data.media.SearchMediaEnricher
import dev.koft.veladl.data.media.TaskReleaseTagExtractor
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginFilterState
import dev.koft.veladl.domain.plugin.PluginResourceItem
import dev.koft.veladl.domain.repository.SearchRepository
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.domain.resolver.DownloadInput
import dev.koft.veladl.domain.resolver.ResolverContext
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.download.resolveToSpec
import dev.koft.veladl.engine.DownloadSpec
import dev.koft.veladl.resolver.DownloadLinkResolverPipeline
import dev.koft.veladl.service.TorrentForegroundService
import dev.koft.veladl.ui.components.AppToastController
import dev.koft.veladl.ui.screens.search.PluginDetailUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchSortOrder(val label: String) {
    DEFAULT("综合"),
    SEEDERS("做种最多"),
    PUBLISHED_DESC("最新发布"),
    SIZE("体积最大"),
}

data class SearchUiState(
    val isSearching: Boolean = false,
    val isRefreshing: Boolean = false,
    val hasSearched: Boolean = false,
    val lastQuery: String = "",
    val sources: List<SearchSource> = emptyList(),
    val results: List<MagnetResult> = emptyList(),
    val resolvedMedia: Map<String, MediaInfo> = emptyMap(),
    val pluginFilterState: PluginFilterState = PluginFilterState(),
    val pluginDetail: PluginDetailUiState = PluginDetailUiState(),
    val history: List<String> = emptyList(),
    val sourceErrors: List<String> = emptyList(),
    val sortOrder: SearchSortOrder = SearchSortOrder.DEFAULT,
    val selectedSearchSourceId: String? = null,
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

private data class SearchQueryState(
    val isSearching: Boolean,
    val isRefreshing: Boolean,
    val hasSearched: Boolean,
    val lastQuery: String,
    val results: List<MagnetResult>,
    val errors: List<String>,
    val pagination: PaginationState,
)

private data class SearchMediaState(
    val parsedTitles: Map<String, ParsedReleaseTitle>,
    val resolvedMedia: Map<String, MediaInfo>,
    val pluginFilter: PluginFilterState,
)

private data class SearchInteractiveState(
    val sortOrder: SearchSortOrder,
    val selectedSearchSourceId: String?,
    val enqueuingIds: Set<String>,
    val addedIds: Set<String>,
    val existingHashes: Set<String>,
)

class SearchViewModel(
    private val appContext: Context,
    private val searchRepository: SearchRepository,
    private val settingsRepository: SettingsRepository,
    private val taskRepository: TaskRepository,
    private val downloadTaskManager: DownloadTaskManager,
    private val linkResolverPipeline: DownloadLinkResolverPipeline,
    private val mediaEnricher: SearchMediaEnricher,
    val pluginManager: PluginManager,
    private val appToastController: AppToastController,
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
    private val pluginFilterFlow = MutableStateFlow(PluginFilterState())
    val pluginFilterStateFlow: StateFlow<PluginFilterState> = pluginFilterFlow
    private val pluginDetailFlow = MutableStateFlow(PluginDetailUiState())
    private var pluginDetailJob: Job? = null
    private val errorsFlow = MutableStateFlow<List<String>>(emptyList())
    private val sortOrderFlow = MutableStateFlow(SearchSortOrder.DEFAULT)
    private val selectedSearchSourceIdFlow = MutableStateFlow<String?>(null)
    private val enqueuingIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val addedIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var enrichmentScope: CoroutineScope = newEnrichmentScope()
    private var currentEnrichOrigin: String? = null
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

    private fun isDirectLink(input: String): Boolean =
        input.startsWith("magnet:", ignoreCase = true) ||
            input.startsWith("https://", ignoreCase = true) ||
            input.startsWith("http://", ignoreCase = true)

    private val queryMetaFlow = combine(
        combine(
            isSearchingFlow,
            isRefreshingFlow,
            hasSearchedFlow,
        ) { isSearching, isRefreshing, hasSearched ->
            Triple(isSearching, isRefreshing, hasSearched)
        },
        combine(lastQueryFlow, resultsFlow, errorsFlow, paginationFlow) { lastQuery, results, errors, pagination ->
            listOf<Any>(lastQuery, results, errors, pagination)
        },
    ) { (isSearching, isRefreshing, hasSearched), tail ->
        @Suppress("UNCHECKED_CAST")
        SearchQueryState(
            isSearching = isSearching,
            isRefreshing = isRefreshing,
            hasSearched = hasSearched,
            lastQuery = tail[0] as String,
            results = tail[1] as List<MagnetResult>,
            errors = tail[2] as List<String>,
            pagination = tail[3] as PaginationState,
        )
    }

    private val mediaStateFlow = combine(
        parsedTitlesFlow,
        resolvedMediaFlow,
        pluginFilterFlow,
    ) { parsed, media, pluginFilter ->
        SearchMediaState(
            parsedTitles = parsed,
            resolvedMedia = media,
            pluginFilter = pluginFilter,
        )
    }

    private val interactiveStateFlow = combine(
        combine(sortOrderFlow, selectedSearchSourceIdFlow) { sortOrder, selectedSearchSourceId ->
            sortOrder to selectedSearchSourceId
        },
        combine(enqueuingIdsFlow, addedIdsFlow, taskRepository.observeTasks()) { enqueuingIds, addedIds, tasks ->
            Triple(enqueuingIds, addedIds, tasks.map { it.infoHash.lowercase() }.toSet())
        },
    ) { (sortOrder, selectedSearchSourceId), (enqueuingIds, addedIds, existingHashes) ->
        SearchInteractiveState(
            sortOrder = sortOrder,
            selectedSearchSourceId = selectedSearchSourceId,
            enqueuingIds = enqueuingIds,
            addedIds = addedIds,
            existingHashes = existingHashes,
        )
    }

    val uiState: StateFlow<SearchUiState> = combine(
        queryMetaFlow,
        mediaStateFlow,
        interactiveStateFlow,
        pluginDetailFlow,
        settingsRepository.settings,
    ) { queryMeta, mediaState, interactive, pluginDetail, settings: AppSettings ->
        val expandedSources = pluginManager.expandSearchSources(settings.sources)
        val enabledSources = expandedSources.filter { it.enabled }
        val effectiveSearchSourceId = dev.koft.veladl.data.plugin.PluginRegistry.resolveEffectiveSearchSourceId(
            enabledSourceIds = enabledSources.map { it.id },
            sessionSelectedId = interactive.selectedSearchSourceId,
            savedSelectedId = settings.selectedSearchSourceId,
        )
        SearchUiState(
            isSearching = queryMeta.isSearching,
            isRefreshing = queryMeta.isRefreshing,
            hasSearched = queryMeta.hasSearched,
            lastQuery = queryMeta.lastQuery,
            sources = expandedSources,
            results = queryMeta.results,
            resolvedMedia = mediaState.resolvedMedia,
            pluginFilterState = mediaState.pluginFilter,
            pluginDetail = pluginDetail,
            history = settings.searchHistory,
            sourceErrors = queryMeta.errors,
            sortOrder = interactive.sortOrder,
            selectedSearchSourceId = effectiveSearchSourceId,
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

    private fun showToast(
        message: String,
        showViewTasksAction: Boolean = false,
        autoDismissMs: Long = 3_000L,
        onViewTasks: (() -> Unit)? = null,
    ) {
        appToastController.show(
            message = message,
            actionLabel = if (showViewTasksAction && onViewTasks != null) "查看" else null,
            onAction = if (showViewTasksAction) onViewTasks else null,
            autoDismissMs = autoDismissMs,
        )
    }

    private fun dismissToast() {
        appToastController.dismiss()
    }

    fun notifyCopied(message: String = "已复制磁力链接") {
        appToastController.show(message = message, autoDismissMs = 2_000L)
    }

    fun setSortOrder(order: SearchSortOrder) {
        sortOrderFlow.value = order
    }

    fun setSearchSource(sourceId: String) {
        val currentEffective = uiState.value.selectedSearchSourceId
        if (selectedSearchSourceIdFlow.value == sourceId && currentEffective == sourceId) return
        selectedSearchSourceIdFlow.value = sourceId
        viewModelScope.launch {
            settingsRepository.setSelectedSearchSourceId(sourceId)
        }
        pluginFilterFlow.value = PluginFilterState()
        val targetSource = uiState.value.sources.firstOrNull { it.id == sourceId }
        val manifest = targetSource?.let { pluginManager.resolveForSource(it)?.manifest }
        if (manifest != null) {
            val supportedMetrics = manifest.sortOptions.map { it.metric.lowercase() }.toSet()
            val currentMetric = sortOrderFlow.value.name.lowercase()
            if (currentMetric != "default" && currentMetric !in supportedMetrics) {
                sortOrderFlow.value = SearchSortOrder.DEFAULT
            }
        } else if (sortOrderFlow.value == SearchSortOrder.PUBLISHED_DESC) {
            sortOrderFlow.value = SearchSortOrder.DEFAULT
        }
        val currentText = queryState.text.toString().trim()
        if (hasSearchedFlow.value &&
            currentText.isNotEmpty() &&
            currentText == lastQueryFlow.value &&
            !isDirectLink(currentText)
        ) {
            runSearch(query = currentText, fromPullToRefresh = false)
        }
    }

    private fun activeManifestFilters() =
        uiState.value.sources
            .firstOrNull { it.id == uiState.value.selectedSearchSourceId }
            ?.let { pluginManager.resolveForSource(it)?.manifest?.filters }
            .orEmpty()

    private fun refreshIfRemoteFilterChanged(before: PluginFilterState, after: PluginFilterState) {
        val specs = activeManifestFilters()
        if (specs.none { it.scope == "remote" }) return
        if (before.toRemoteFiltersMap(specs) == after.toRemoteFiltersMap(specs)) return
        val query = lastQueryFlow.value.trim()
        if (hasSearchedFlow.value && query.isNotEmpty() && !isDirectLink(query)) {
            runSearch(query = query, fromPullToRefresh = false)
        }
    }

    fun setPluginSingleFilter(fieldId: String, value: String?) {
        val before = pluginFilterFlow.value
        val after = before.withSingle(fieldId, value)
        pluginFilterFlow.value = after
        refreshIfRemoteFilterChanged(before, after)
    }

    fun togglePluginMultiFilter(fieldId: String, value: String) {
        val before = pluginFilterFlow.value
        val after = before.toggleMulti(fieldId, value)
        pluginFilterFlow.value = after
        refreshIfRemoteFilterChanged(before, after)
    }

    fun togglePluginSwitchFilter(fieldId: String) {
        val before = pluginFilterFlow.value
        val after = before.toggleSwitch(fieldId)
        pluginFilterFlow.value = after
        refreshIfRemoteFilterChanged(before, after)
    }

    fun clearPluginFilters() {
        val before = pluginFilterFlow.value
        val after = PluginFilterState()
        pluginFilterFlow.value = after
        refreshIfRemoteFilterChanged(before, after)
    }

    fun loadPluginDetail(result: MagnetResult, forceRefresh: Boolean = false) {
        val pluginItem = result.pluginItem ?: return
        val source = currentTargetSources.firstOrNull { it.name == result.sourceName }
            ?: uiState.value.sources.firstOrNull { it.name == result.sourceName }
            ?: return
        val plugin = pluginManager.resolveForSource(source) ?: return
        if (!plugin.manifest.capabilities.detail) return

        pluginDetailJob?.cancel()
        pluginDetailFlow.value = PluginDetailUiState(isLoading = true)
        pluginDetailJob = viewModelScope.launch {
            try {
                val detail = pluginManager.loadDetail(plugin, source, pluginItem, forceRefresh)
                pluginDetailFlow.value = PluginDetailUiState(isLoading = false, detail = detail)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                pluginDetailFlow.value = PluginDetailUiState(
                    isLoading = false,
                    error = t.message ?: "请求失败",
                )
            }
        }
    }

    fun clearPluginDetail() {
        pluginDetailJob?.cancel()
        pluginDetailFlow.value = PluginDetailUiState()
    }

    fun startPluginResourceDownload(
        resource: PluginResourceItem,
        sourceName: String,
        onViewTasks: (() -> Unit)? = null,
        sourceItem: MagnetResult? = null,
    ) {
        val action = resource.downloadAction
        val detail = pluginDetailFlow.value.detail
        val cardCover = sourceItem?.pluginItem?.card?.coverUrl?.takeIf { it.isNotBlank() }
        val detailMedia = detail?.takeIf {
            !it.backdropUrl.isNullOrBlank() || !cardCover.isNullOrBlank() || it.title.isNotBlank()
        }?.let { d ->
            val code = d.eyebrow?.trim()?.takeIf { it.isNotBlank() }
            val rawTitle = d.title.ifBlank { resource.title }.trim()
            val displayTitle = when {
                code != null && !rawTitle.contains(code, ignoreCase = true) -> "$code $rawTitle"
                else -> rawTitle
            }
            val releaseDate = d.meta.firstOrNull { it.icon == "calendar" }
                ?.label?.trim()?.takeIf { it.isNotBlank() }
            val year = releaseDate?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }
            val runtimeMinutes = d.meta.firstOrNull { it.icon == "schedule" }
                ?.label?.let { Regex("""(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull() }
                ?.takeIf { it > 0 }
            val actors = d.meta.firstOrNull { it.icon == "person" }
                ?.label
                ?.split(Regex("""[\s、,，/]+"""))
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                .orEmpty()
            val secondaryParts = d.secondaryLines
                .firstOrNull { it.isNotBlank() }
                ?.split(Regex("""\s{2,}"""))
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            val studio = secondaryParts.getOrNull(0)
            val series = secondaryParts.getOrNull(1)
            val genres = d.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val detailBackdrop = d.backdropUrl?.takeIf { it.isNotBlank() }
            val cover = cardCover ?: detailBackdrop
            val backdrop = detailBackdrop ?: cardCover
            val previewImages = d.gallery
                .mapNotNull { g ->
                    g.fullUrl.ifBlank { g.thumbUrl }.trim()
                        .takeIf { it.isNotBlank() && it != backdrop }
                }
                .distinct()
                .take(12)
            MediaInfo(
                mediaId = "plugin:${sourceName}:${code ?: d.title.ifBlank { resource.id }}",
                title = displayTitle,
                originalTitle = d.originalTitle,
                coverUrl = cover,
                backdropUrl = backdrop,
                code = code,
                releaseDate = releaseDate,
                year = year,
                runtimeMinutes = runtimeMinutes,
                summary = d.summary,
                actors = actors,
                studio = studio,
                series = series,
                genres = genres,
                previewImages = previewImages,
                source = MediaSource.PLUGIN,
            )
        }
        val synthetic = MagnetResult(
            id = resource.id,
            title = action?.title?.takeIf { it.isNotBlank() } ?: resource.title,
            magnetUri = action?.uri ?: resource.magnetUri,
            infoHash = action?.infoHash ?: resource.infoHash,
            sizeBytes = if (resource.sizeBytes > 0L) resource.sizeBytes else (action?.sizeBytes ?: 0L),
            seeders = 0,
            leechers = 0,
            sourceName = sourceName,
            torrentUrl = action?.torrentUrl ?: resource.torrentUrl,
            inlineMedia = detailMedia,
        )
        startResultDownload(synthetic, onViewTasks)
    }

    /**
     * Triggers lazy, singleflight-coalesced metadata lookup for visible search results.
     * Safe to call repeatedly on scroll; already requested IDs in this search are skipped.
     */
    fun requestEnrichment(items: List<MagnetResult>) {
        if (items.isEmpty()) return
        val scope = enrichmentScope
        val enrichOrigin = currentEnrichOrigin
        val parsedMap = parsedTitlesFlow.value
        val toFetch = items.filter { item ->
            item.inlineMedia == null &&
                !item.enrichStrategy.isNullOrBlank() &&
                item.id !in resolvedMediaFlow.value &&
                requestedEnrichIds.add(item.id)
        }
        if (toFetch.isEmpty()) return
        for (item in toFetch) {
            val parsed = parsedMap[item.id] ?: ReleaseTitleParser.parse(item.title)
            scope.launch {
                val info = mediaEnricher.enrich(item, parsed, enrichOrigin)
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
        if (target.isEmpty() || isDirectLink(target)) return
        runSearch(query = target, fromPullToRefresh = true)
    }

    fun submitQuery(rawInput: String, onOpenLink: (String) -> Unit = {}) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        if (isDirectLink(trimmed)) {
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
            // Ensure plugins are loaded before reading enabled sources (plugin init runs off the main thread).
            pluginManager.ensureInitialized(appContext)
            val settings = settingsRepository.settings.first()
            val enabledSources = pluginManager.expandSearchSources(settings.sources)
                .filter { it.enabled }
            val effectiveId = dev.koft.veladl.data.plugin.PluginRegistry.resolveEffectiveSearchSourceId(
                enabledSourceIds = enabledSources.map { it.id },
                sessionSelectedId = selectedSearchSourceIdFlow.value,
                savedSelectedId = settings.selectedSearchSourceId,
            )
            val targetSource = enabledSources.firstOrNull { it.id == effectiveId }
            if (targetSource == null) {
                isSearchingFlow.value = false
                isRefreshingFlow.value = false
                resultsFlow.value = emptyList()
                errorsFlow.value = listOf("请先在设置中启用至少一个搜索源")
                return@launch
            }
            // Keep session flow aligned without overwriting a temporarily disabled persisted choice.
            if (selectedSearchSourceIdFlow.value != targetSource.id &&
                (settings.selectedSearchSourceId.isBlank() || settings.selectedSearchSourceId == targetSource.id)
            ) {
                selectedSearchSourceIdFlow.value = targetSource.id
            }
            val targetSources = listOf(targetSource)
            currentTargetSources = targetSources
            currentEnrichOrigin = targetSources.firstOrNull {
                pluginManager.resolveForSource(it)?.manifest?.mediaEnrich?.strategy == "mikan"
            }?.baseUrl
            addedIdsFlow.value = emptySet()
            val remoteFilters = pluginManager.resolveForSource(targetSource)?.manifest
                ?.let { pluginFilterFlow.value.toRemoteFiltersMap(it.filters) }
                .orEmpty()
            val outcome = searchRepository.searchPage(
                query = query,
                sources = targetSources,
                cursors = emptyMap(),
                filters = remoteFilters,
            )
            outcome.onSuccess {
                if (it.results.isNotEmpty()) {
                    settingsRepository.addSearchHistory(query)
                }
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
            val remoteFilters = targetSources.firstOrNull()
                ?.let { pluginManager.resolveForSource(it)?.manifest }
                ?.let { pluginFilterFlow.value.toRemoteFiltersMap(it.filters) }
                .orEmpty()
            val outcome = searchRepository.searchPage(
                query = query,
                sources = targetSources,
                cursors = cursors,
                filters = remoteFilters,
            )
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

    private fun resolveMediaForResult(result: MagnetResult): MediaInfo? {
        val baseMedia = resolvedMediaFlow.value[result.id]
            ?: result.inlineMedia
            ?: run {
                val card = result.pluginItem?.card ?: return null
                val cover = card.coverUrl?.takeIf { it.isNotBlank() } ?: return null
                MediaInfo(
                    mediaId = "plugin:${result.sourceId.ifBlank { result.sourceName }}:${result.id}",
                    title = card.title.ifBlank { result.title },
                    coverUrl = cover,
                    source = MediaSource.PLUGIN,
                )
            }
        val extractedTags = TaskReleaseTagExtractor.extractFromTitles(listOf(result.title)).toOrderedList()
        return if (extractedTags.isEmpty()) {
            baseMedia
        } else {
            baseMedia.copy(tags = (baseMedia.tags + extractedTags).distinct())
        }
    }

    fun startResultDownload(
        result: MagnetResult,
        onViewTasks: (() -> Unit)? = null,
    ) {
        if (result.id in enqueuingIdsFlow.value) return
        val media = resolveMediaForResult(result)
        viewModelScope.launch {
            enqueuingIdsFlow.update { it + result.id }
            try {
                TorrentForegroundService.ensureRunning(appContext)
                val sequential = settingsRepository.settings.first().sequentialStreaming
                val torrentUrl = result.torrentUrl
                if (result.magnetUri.isBlank() && !torrentUrl.isNullOrBlank()) {
                    showToast("正在下载种子文件...", showViewTasksAction = false, autoDismissMs = 5_000L)
                    val specResult = linkResolverPipeline.resolveToSpec(
                        input = DownloadInput.Url(
                            raw = torrentUrl,
                            sourcePluginId = result.sourceId,
                            titleHint = result.title,
                            totalBytesHint = result.sizeBytes,
                        ),
                        sequential = sequential,
                        context = ResolverContext(),
                        mediaInfo = media,
                    )
                    specResult.onSuccess { spec ->
                        val res = downloadTaskManager.enqueue(spec).getOrThrow()
                        addedIdsFlow.update { it + result.id }
                        showToast(
                            message = if (res.alreadyExisted) {
                                "任务已在列表中：${res.task.title}"
                            } else {
                                "已添加到任务：${res.task.title}"
                            },
                            showViewTasksAction = true,
                            onViewTasks = onViewTasks,
                        )
                    }.onFailure { err ->
                        showToast(err.message ?: "下载种子文件失败")
                    }
                    return@launch
                }
                downloadTaskManager.enqueue(
                    DownloadSpec.Magnet(
                        uri = result.magnetUri,
                        titleHint = result.title,
                        totalBytesHint = result.sizeBytes,
                        sequential = sequential,
                        mediaInfo = media,
                    ),
                ).onSuccess { res ->
                    addedIdsFlow.update { it + result.id }
                    showToast(
                        message = if (res.alreadyExisted) {
                            "任务已在列表中：${res.task.title}"
                        } else {
                            "已添加到任务：${res.task.title}"
                        },
                        showViewTasksAction = true,
                        onViewTasks = onViewTasks,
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
        pluginDetailJob?.cancel()
        enrichmentScope.cancel()
        super.onCleared()
    }
}
