package com.mgp.app.data.media

import com.mgp.app.data.remote.BangumiApiClient
import com.mgp.app.data.remote.MikanMetadataClient
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.ParsedReleaseTitle
import com.mgp.app.domain.model.SearchSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

sealed interface MetadataLookupResult {
    data class Found(val info: MediaInfo) : MetadataLookupResult
    data object NotFound : MetadataLookupResult
    data object TransientError : MetadataLookupResult
}

/**
 * Abstraction over remote metadata lookup so [SearchMediaEnricher] can be unit-tested
 * without network calls.
 */
interface MediaMetadataResolver {
    /**
     * Resolve metadata for a single [result] using its [parsed] title and optional [mikanOrigin].
     */
    suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        mikanOrigin: String? = null,
    ): MetadataLookupResult
}

class DefaultMediaMetadataResolver(
    private val mikanClient: MikanMetadataClient,
    private val bangumiClient: BangumiApiClient,
) : MediaMetadataResolver {
    private val mikanThrottleMutex = Mutex()
    private var lastMikanRequestMs = 0L

    private val bangumiIdCacheMutex = Mutex()
    private val mikanBangumiToMediaCache = LinkedHashMap<String, MediaInfo>(64, 0.75f, true)

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        mikanOrigin: String?,
    ): MetadataLookupResult {
        return when (result.sourceType) {
            SearchSourceType.MIKAN_RSS -> resolveMikan(result, parsed, mikanOrigin)
            SearchSourceType.NYAA_RSS,
            SearchSourceType.ACGRIP_RSS,
            -> resolveBangumiByTitle(parsed)
            else -> MetadataLookupResult.NotFound
        }
    }

    private suspend fun resolveMikan(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        mikanOrigin: String?,
    ): MetadataLookupResult {
        var sawTransientError = false

        // Fast path: Bangumi GET search (~0.7s) avoids slow Mikan HTML fetches (4-6s) and
        // removed/unlinked Mikan bangumi pages (e.g. 404 on /Home/Bangumi/3141).
        if (!parsed.cleanTitle.isNullOrBlank()) {
            when (val bgm = resolveBangumiByTitle(parsed)) {
                is MetadataLookupResult.Found -> return bgm
                MetadataLookupResult.TransientError -> sawTransientError = true
                MetadataLookupResult.NotFound -> Unit
            }
        }

        // Fallback: Mikan Episode -> Mikan Bangumi -> Bangumi subject by exact ID (or Mikan HTML fallback).
        val origin = mikanOrigin?.takeIf { it.isNotBlank() }?.let(MikanMetadataClient::normalizeOrigin)
            ?: "https://mikanani.me"
        val hash = result.infoHash.trim().lowercase()
        if (hash.length == 40) {
            val bangumiId = try {
                throttleMikan()
                mikanClient.fetchBangumiIdByEpisodeHash(hash, origin)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                sawTransientError = true
                null
            }
            if (!bangumiId.isNullOrBlank()) {
                bangumiIdCacheMutex.withLock { mikanBangumiToMediaCache[bangumiId] }?.let {
                    return MetadataLookupResult.Found(it)
                }

                val page = try {
                    throttleMikan()
                    mikanClient.fetchBangumiPage(bangumiId, origin)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    sawTransientError = true
                    null
                }
                if (page != null) {
                    val bgmMedia = page.bgmSubjectId?.let { subjectId ->
                        try {
                            bangumiClient.fetchSubjectById(subjectId)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            sawTransientError = true
                            null
                        }
                    }
                    val resolved = bgmMedia ?: page.fallbackMedia
                    if (resolved != null) {
                        bangumiIdCacheMutex.withLock {
                            mikanBangumiToMediaCache[bangumiId] = resolved
                            if (mikanBangumiToMediaCache.size > 128) {
                                val firstKey = mikanBangumiToMediaCache.keys.firstOrNull()
                                if (firstKey != null) mikanBangumiToMediaCache.remove(firstKey)
                            }
                        }
                        return MetadataLookupResult.Found(resolved)
                    }
                }
            }
        }

        return if (sawTransientError) MetadataLookupResult.TransientError else MetadataLookupResult.NotFound
    }

    private suspend fun resolveBangumiByTitle(parsed: ParsedReleaseTitle): MetadataLookupResult {
        val title = parsed.cleanTitle ?: return MetadataLookupResult.NotFound
        return try {
            val media = bangumiClient.searchAnimeSubject(title, season = parsed.season)
            if (media != null) MetadataLookupResult.Found(media) else MetadataLookupResult.NotFound
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            MetadataLookupResult.TransientError
        }
    }

    private suspend fun throttleMikan() {
        val waitMs = mikanThrottleMutex.withLock {
            val now = System.currentTimeMillis()
            val elapsed = now - lastMikanRequestMs
            val wait = (MIN_MIKAN_INTERVAL_MS - elapsed).coerceAtLeast(0L)
            lastMikanRequestMs = now + wait
            wait
        }
        if (waitMs > 0L) delay(waitMs)
    }

    companion object {
        private const val MIN_MIKAN_INTERVAL_MS = 350L
    }
}

/**
 * Coordinates metadata scraping for search results with:
 * 1. **LRU memory cache** (stores confirmed hits and misses; transient errors are never cached).
 * 2. **Singleflight request coalescing** (15 items with the same `mediaKey` trigger 1 request).
 * 3. **Bounded concurrency** ([maxConcurrency] permits) so scraping stays gentle on upstreams.
 * 4. **Fast path** for inline metadata (e.g. YTS) with zero network traffic.
 */
class SearchMediaEnricher(
    private val resolver: MediaMetadataResolver,
    private val maxConcurrency: Int = 3,
    private val maxKeyCacheSize: Int = 200,
    private val maxHashCacheSize: Int = 400,
) {
    private sealed interface CacheEntry {
        data class Hit(val info: MediaInfo) : CacheEntry
        data object Miss : CacheEntry
    }

    private val mutex = Mutex()
    private val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val cacheByKey = LinkedHashMap<String, CacheEntry>(64, 0.75f, true)
    private val cacheByHash = LinkedHashMap<String, CacheEntry>(64, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<MediaInfo?>>()

    /**
     * Synchronously reads already-cached metadata (or inline metadata) without launching network calls.
     */
    suspend fun getCached(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
    ): MediaInfo? {
        result.inlineMedia?.let { return it }
        val normalizedHash = result.infoHash.trim().lowercase()
        val cacheKey = buildCacheKey(result, parsed)
        return mutex.withLock {
            if (result.sourceType == SearchSourceType.MIKAN_RSS && normalizedHash.length == 40) {
                (cacheByHash[normalizedHash] as? CacheEntry.Hit)?.info?.let { return@withLock it }
            }
            if (cacheKey != null) {
                (cacheByKey[cacheKey] as? CacheEntry.Hit)?.info
            } else {
                null
            }
        }
    }

    /**
     * Resolves metadata for [result] via singleflight + LRU cache.
     *
     * Notice we coalesce on [mediaKey] across the same source group so 15 episodes of the same
     * anime from Mikan/Nyaa/ACG.RIP only fire a single upstream lookup; if a Mikan item has an
     * unparseable title (`mediaKey == null`), we still coalesce by `infoHash`.
     */
    suspend fun enrich(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        mikanOrigin: String? = null,
    ): MediaInfo? {
        result.inlineMedia?.let { return it }

        val isMikan = result.sourceType == SearchSourceType.MIKAN_RSS
        val isAnimeSource = isMikan ||
            result.sourceType == SearchSourceType.NYAA_RSS ||
            result.sourceType == SearchSourceType.ACGRIP_RSS
        if (!isAnimeSource) return null

        val normalizedHash = result.infoHash.trim().lowercase()
        val mediaKey = parsed.mediaKey
        val cacheKey = buildCacheKey(result, parsed)

        // If we have neither a usable mediaKey nor a Mikan 40-hex hash, skip scraping safely.
        if (cacheKey == null && !(isMikan && normalizedHash.length == 40)) {
            return null
        }

        val flightKey = cacheKey ?: "hash:$normalizedHash"

        val (deferred, isOwner) = mutex.withLock {
            // Check hash cache first for Mikan items.
            if (isMikan && normalizedHash.length == 40) {
                when (val h = cacheByHash[normalizedHash]) {
                    is CacheEntry.Hit -> return h.info
                    CacheEntry.Miss -> return null
                    null -> Unit
                }
            }
            // Check mediaKey cache.
            if (cacheKey != null) {
                when (val k = cacheByKey[cacheKey]) {
                    is CacheEntry.Hit -> return k.info
                    CacheEntry.Miss -> return null
                    null -> Unit
                }
            }
            // Reuse in-flight request if another card with the same key is already fetching.
            val existing = inFlight[flightKey]
            if (existing != null && existing.isActive) {
                existing to false
            } else {
                val created = CompletableDeferred<MediaInfo?>()
                inFlight[flightKey] = created
                created to true
            }
        }

        if (!isOwner) return deferred.await()

        return try {
            val lookup = semaphore.withPermit {
                resolver.resolve(result, parsed, mikanOrigin)
            }
            val resolved = when (lookup) {
                is MetadataLookupResult.Found -> lookup.info
                MetadataLookupResult.NotFound,
                MetadataLookupResult.TransientError,
                -> null
            }
            if (lookup !is MetadataLookupResult.TransientError) {
                mutex.withLock {
                    val entry = if (lookup is MetadataLookupResult.Found) {
                        CacheEntry.Hit(lookup.info)
                    } else {
                        CacheEntry.Miss
                    }
                    if (cacheKey != null) {
                        putLru(cacheByKey, cacheKey, entry, maxKeyCacheSize)
                    }
                    if (isMikan && normalizedHash.length == 40) {
                        putLru(cacheByHash, normalizedHash, entry, maxHashCacheSize)
                    }
                }
            }
            deferred.complete(resolved)
            resolved
        } catch (ce: CancellationException) {
            deferred.cancel(ce)
            throw ce
        } catch (_: Throwable) {
            deferred.complete(null)
            null
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (inFlight[flightKey] === deferred) {
                        inFlight.remove(flightKey)
                    }
                }
            }
        }
    }

    private fun buildCacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        val mediaKey = parsed.mediaKey ?: return null
        val seasonKey = parsed.season ?: 0
        return when (result.sourceType) {
            SearchSourceType.MIKAN_RSS,
            SearchSourceType.NYAA_RSS,
            SearchSourceType.ACGRIP_RSS,
            -> "anime:$mediaKey:s$seasonKey"
            else -> null
        }
    }

    private fun <K, V> putLru(map: LinkedHashMap<K, V>, key: K, value: V, maxSize: Int) {
        map[key] = value
        while (map.size > maxSize) {
            val eldestKey = map.keys.firstOrNull() ?: break
            map.remove(eldestKey)
        }
    }
}
