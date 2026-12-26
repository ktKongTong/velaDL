package com.mgp.app.data.repository

import com.mgp.app.data.local.DownloadTaskDao
import com.mgp.app.data.local.toDomain
import com.mgp.app.data.local.toEntity
import com.mgp.app.data.plugin.PluginRegistry
import com.mgp.app.data.plugin.QuickJsPluginRuntime
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.plugin.PluginSourceOverride
import com.mgp.app.domain.repository.SearchOutcome
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout

class SearchRepositoryImpl(
    private val pluginRegistry: PluginRegistry,
    private val pluginRuntime: QuickJsPluginRuntime,
    private val perSourceTimeoutMs: Long = 18_000L,
) : SearchRepository {
    override suspend fun search(
        query: String,
        sources: List<SearchSource>,
    ): Result<SearchOutcome> = searchPage(query, sources, cursors = emptyMap())

    override suspend fun searchPage(
        query: String,
        sources: List<SearchSource>,
        cursors: Map<String, String>,
    ): Result<SearchOutcome> = runCatching {
        coroutineScope {
            val isInitialPage = cursors.isEmpty()
            val enabledSources = sources.filter { it.enabled }
            var allSupportSeeders = true

            val outcomes = enabledSources
                .mapNotNull { source ->
                    val plugin = pluginRegistry.resolveForSource(source) ?: return@mapNotNull null
                    val supportsPaging = plugin.manifest.capabilities.pagination
                    if (!isInitialPage && (!supportsPaging || source.id !in cursors)) {
                        return@mapNotNull null
                    }
                    if (!plugin.manifest.capabilities.supportsSeeders) {
                        allSupportSeeders = false
                    }
                    val requestedCursor = cursors[source.id]
                    async {
                        try {
                            val page = withTimeout(perSourceTimeoutMs) {
                                pluginRuntime.search(
                                    plugin = plugin,
                                    source = source,
                                    query = query,
                                    cursor = requestedCursor,
                                )
                            }
                            val manifestStrategy = if (plugin.manifest.mediaEnrich.enabled &&
                                !plugin.manifest.mediaEnrich.preferInline
                            ) {
                                plugin.manifest.mediaEnrich.strategy ?: "anime"
                            } else {
                                null
                            }
                            val mappedResults = page.items.map { item ->
                                val itemStrategy = item.enrichStrategy
                                val resolvedStrategy = when {
                                    itemStrategy != null -> itemStrategy.trim().takeIf {
                                        it.isNotEmpty() && !it.equals("none", ignoreCase = true)
                                    }
                                    else -> manifestStrategy
                                }
                                MagnetResult(
                                    id = item.id,
                                    title = item.title,
                                    magnetUri = item.magnetUri,
                                    infoHash = item.infoHash,
                                    sizeBytes = item.sortMetrics.sizeBytes,
                                    seeders = item.sortMetrics.seeders,
                                    leechers = item.sortMetrics.leechers,
                                    sourceName = source.name,
                                    sourceId = source.id,
                                    category = item.category,
                                    qualityTag = item.qualityTag,
                                    torrentUrl = item.torrentUrl,
                                    inlineMedia = item.mediaSeed?.let { seed ->
                                        MediaInfo(
                                            mediaId = seed.mediaId,
                                            title = seed.title,
                                            originalTitle = seed.originalTitle,
                                            coverUrl = seed.coverUrl,
                                            year = seed.year,
                                            rating = seed.rating,
                                            summary = seed.summary,
                                            source = runCatching { MediaSource.valueOf(seed.source) }
                                                .getOrDefault(MediaSource.YTS),
                                            subjectUrl = seed.subjectUrl,
                                            totalEpisodes = seed.totalEpisodes,
                                        )
                                    },
                                    publishedAtEpochMs = item.sortMetrics.publishedAtEpochMs,
                                    enrichStrategy = resolvedStrategy,
                                    pluginItem = item,
                                )
                            }
                            val validNext = page.nextCursor
                                ?.takeIf { supportsPaging && it.isNotBlank() && it != requestedCursor }
                            Triple(source.id, mappedResults to validNext, page.error?.let { "${source.name}: $it" })
                        } catch (_: TimeoutCancellationException) {
                            Triple(source.id, emptyList<MagnetResult>() to null, "${source.name}: 请求超时")
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Triple(source.id, emptyList<MagnetResult>() to null, "${source.name}: ${t.message ?: "请求失败"}")
                        }
                    }
                }
                .awaitAll()

            val merged = outcomes
                .flatMap { it.second.first }
                .distinctBy { item ->
                    when {
                        item.pluginItem != null && item.pluginItem.dedupKey.isNotBlank() ->
                            item.pluginItem.dedupKey.lowercase()
                        item.infoHash.isNotBlank() -> item.infoHash.lowercase()
                        else -> item.id
                    }
                }
            val ordered = if (isInitialPage && allSupportSeeders) {
                merged.sortedByDescending { it.seeders }
            } else {
                merged
            }
            val nextCursors = LinkedHashMap<String, String>()
            for ((sourceId, pagePair, error) in outcomes) {
                val next = pagePair.second
                if (error == null && next != null) {
                    nextCursors[sourceId] = next
                }
            }
            val errors = outcomes.mapNotNull { it.third }
            SearchOutcome(results = ordered, errors = errors, nextCursors = nextCursors)
        }
    }
}

class TaskRepositoryImpl(
    private val dao: DownloadTaskDao,
) : TaskRepository {
    override fun observeTasks(): Flow<List<DownloadTask>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun getTask(infoHash: String): DownloadTask? =
        dao.getByInfoHash(infoHash)?.toDomain()

    override suspend fun getAllTasks(): List<DownloadTask> =
        dao.getAll().map { it.toDomain() }

    override suspend fun upsertTask(task: DownloadTask) {
        dao.upsert(task.toEntity())
    }

    override suspend fun deleteTask(infoHash: String) {
        dao.deleteByInfoHash(infoHash)
    }
}

class SettingsRepositoryImpl(
    private val dataStore: SettingsDataStore,
) : SettingsRepository {
    override val settings: Flow<AppSettings> = dataStore.settingsFlow

    override suspend fun setDynamicColorEnabled(enabled: Boolean) =
        dataStore.setDynamicColorEnabled(enabled)

    override suspend fun setStorageMode(mode: DownloadStorageMode) =
        dataStore.setStorageMode(mode)

    override suspend fun setTorrentEngineId(engineId: String) =
        dataStore.setTorrentEngineId(engineId)

    override suspend fun setSequentialStreaming(enabled: Boolean) =
        dataStore.setSequentialStreaming(enabled)

    override suspend fun setStreamingStrategy(strategy: StreamingStrategy) =
        dataStore.setStreamingStrategy(strategy)

    override suspend fun setWebSeedEnabled(enabled: Boolean) =
        dataStore.setWebSeedEnabled(enabled)

    override suspend fun setCloudSeedBaseUrl(url: String) =
        dataStore.setCloudSeedBaseUrl(url)

    override suspend fun setMaxConcurrentDownloads(count: Int) =
        dataStore.setMaxConcurrentDownloads(count)

    override suspend fun setMaxConnections(connections: Int) =
        dataStore.setMaxConnections(connections)

    override suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) =
        dataStore.setSpeedLimits(downloadKbps, uploadKbps)

    override suspend fun setCellularDownloadLimitMb(limitMb: Int) =
        dataStore.setCellularDownloadLimitMb(limitMb)

    override suspend fun setPreferTcpSpeed(enabled: Boolean) =
        dataStore.setPreferTcpSpeed(enabled)

    override suspend fun setEnableUtp(enabled: Boolean) =
        dataStore.setEnableUtp(enabled)

    override suspend fun setForceEncryption(enabled: Boolean) =
        dataStore.setForceEncryption(enabled)

    override suspend fun setIpv6Mode(mode: Ipv6Mode) =
        dataStore.setIpv6Mode(mode)

    override suspend fun resetDownloadParameters() =
        dataStore.resetDownloadParameters()

    override suspend fun setPreferredPlayerPackage(packageName: String) =
        dataStore.setPreferredPlayerPackage(packageName)

    override suspend fun addSearchHistory(query: String) =
        dataStore.addSearchHistory(query)

    override suspend fun removeSearchHistory(query: String) =
        dataStore.removeSearchHistory(query)

    override suspend fun clearSearchHistory() =
        dataStore.clearSearchHistory()

    override suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) =
        dataStore.updatePluginSourceOverride(pluginId, override)

    override suspend fun clearPluginSourceOverrides() =
        dataStore.clearPluginSourceOverrides()

    override suspend fun setScraperProviderConfig(provider: com.mgp.app.data.prefs.ScraperProviderKey, baseUrl: String, token: String) =
        dataStore.setScraperProviderConfig(provider, baseUrl, token)

    override suspend fun setDhtEnabled(enabled: Boolean) =
        dataStore.setDhtEnabled(enabled)

    override suspend fun setDhtBootstrapNodes(nodes: String) =
        dataStore.setDhtBootstrapNodes(nodes)

    override suspend fun setSearchProxyUrl(url: String) =
        dataStore.setSearchProxyUrl(url)

    override suspend fun updateDhtBootstrapNodes(transform: (String) -> String) =
        dataStore.updateDhtBootstrapNodes(transform)

    override suspend fun saveTrackerList(url: String, trackers: List<String>, updatedAtMs: Long) =
        dataStore.saveTrackerList(url, trackers, updatedAtMs)

    override suspend fun saveCustomTrackers(trackers: List<String>) =
        dataStore.saveCustomTrackers(trackers)

    override suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) =
        dataStore.updateCustomTrackers(transform)

    override suspend fun setAutoCheckUpdate(enabled: Boolean) =
        dataStore.setAutoCheckUpdate(enabled)

    override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) =
        dataStore.saveUpdateCheckCache(checkedAtMs, etag, cachedReleaseJson)

    override suspend fun setIgnoredUpdateTag(tag: String) =
        dataStore.setIgnoredUpdateTag(tag)
}
