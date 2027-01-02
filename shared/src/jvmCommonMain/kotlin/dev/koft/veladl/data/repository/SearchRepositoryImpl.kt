package dev.koft.veladl.data.repository

import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.repository.SearchOutcome
import dev.koft.veladl.domain.repository.SearchRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement

class SearchRepositoryImpl(
    private val pluginManager: PluginManager,
    private val perSourceTimeoutMs: Long = 18_000L,
) : SearchRepository {
    override suspend fun searchPage(
        query: String,
        sources: List<SearchSource>,
        cursors: Map<String, String>,
        filters: Map<String, JsonElement>,
        sortId: String,
    ): Result<SearchOutcome> = runCatching {
        coroutineScope {
            val isInitialPage = cursors.isEmpty()
            val enabledSources = sources.filter { it.enabled }
            var allSupportSeeders = true

            val outcomes = enabledSources
                .mapNotNull { source ->
                    val plugin = pluginManager.resolveForSource(source) ?: return@mapNotNull null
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
                                pluginManager.search(
                                    plugin = plugin,
                                    source = source,
                                    query = query,
                                    cursor = requestedCursor,
                                    filters = filters,
                                    sortId = sortId,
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
