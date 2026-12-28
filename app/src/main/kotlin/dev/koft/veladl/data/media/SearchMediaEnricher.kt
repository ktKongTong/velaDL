package dev.koft.veladl.data.media

import dev.koft.veladl.domain.media.AdultReleaseCodeExtractor
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

sealed interface MetadataLookupResult {
    data class Found(val info: MediaInfo) : MetadataLookupResult
    data object NotFound : MetadataLookupResult
    data object Skipped : MetadataLookupResult
    data object TransientError : MetadataLookupResult
}

/**
 * Abstraction over remote metadata lookup so [SearchMediaEnricher] can be unit-tested
 * without network calls.
 */
interface MediaMetadataResolver {
    /**
     * Resolve metadata for a single [result] using its [parsed] title and optional [sourceOrigin].
     */
    suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        sourceOrigin: String? = null,
    ): MetadataLookupResult

    /** Whether this resolver handles hash-keyed cache lookups for [result]. */
    fun usesHashCache(result: MagnetResult): Boolean =
        result.enrichStrategy == "mikan"

    /** Scoped cache key for [result], or `null` if it cannot be cached by key. */
    fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        if (result.enrichStrategy == "adult") {
            val code = AdultReleaseCodeExtractor.extract(result.title) ?: return null
            return "adult:${code.lowercase()}"
        }
        val mediaKey = parsed.mediaKey ?: return null
        val seasonKey = parsed.season ?: 0
        return when (result.enrichStrategy) {
            "mikan", "anime" -> "anime:$mediaKey:s$seasonKey"
            "video" -> if (hasDefaultVideoSignal(parsed)) {
                "video:$mediaKey:y${parsed.year ?: 0}:s$seasonKey"
            } else {
                null
            }
            else -> null
        }
    }

    /** Whether [result] is eligible for enrichment by this resolver. */
    fun supports(result: MagnetResult, parsed: ParsedReleaseTitle): Boolean = when (result.enrichStrategy) {
        "mikan" -> cacheKey(result, parsed) != null || result.infoHash.trim().length == 40
        "anime", "video", "adult" -> cacheKey(result, parsed) != null
        else -> false
    }

    private fun hasDefaultVideoSignal(parsed: ParsedReleaseTitle): Boolean =
        parsed.resolution != null ||
            parsed.codec != null ||
            parsed.season != null ||
            parsed.episode != null ||
            parsed.year != null
}

/**
 * Strategy-dispatching [MediaMetadataResolver] backed by an extensible list of [MetadataProvider]s.
 */
class DefaultMediaMetadataResolver(
    providers: List<MetadataProvider>,
    private val runtimeConfigProvider: suspend () -> ScraperRuntimeConfig = { ScraperRuntimeConfig() },
) : MediaMetadataResolver {
    // Ordered chain per strategy: earlier providers win; later ones serve as fallback on NotFound/TransientError.
    private val providersByStrategy: Map<String, List<MetadataProvider>> = buildMap {
        val grouped = LinkedHashMap<String, MutableList<MetadataProvider>>()
        for (provider in providers) {
            for (strategy in provider.supportedStrategies) {
                grouped.getOrPut(strategy) { mutableListOf() }.add(provider)
            }
        }
        putAll(grouped)
    }

    private fun candidatesFor(result: MagnetResult): List<MetadataProvider> =
        result.enrichStrategy?.let { providersByStrategy[it] }.orEmpty()

    override fun usesHashCache(result: MagnetResult): Boolean =
        candidatesFor(result).any { it.supportsHashCache }

    override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? =
        candidatesFor(result).firstNotNullOfOrNull { it.cacheKey(result, parsed) }

    override fun supports(result: MagnetResult, parsed: ParsedReleaseTitle): Boolean =
        candidatesFor(result).any { it.supports(result, parsed) }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        sourceOrigin: String?,
    ): MetadataLookupResult {
        val runtime = runtimeConfigProvider()
        val context = MetadataLookupContext(
            sourceOrigin = sourceOrigin?.takeIf { it.isNotBlank() },
            scraperConfig = runtime,
        )
        val chain = candidatesFor(result).filter { it.supports(result, parsed) }
        if (chain.isEmpty()) return MetadataLookupResult.NotFound

        var lastResult: MetadataLookupResult = MetadataLookupResult.NotFound
        var sawTransient = false
        for (provider in chain) {
            val r = provider.resolve(result, parsed, context)
            if (r is MetadataLookupResult.Found) return r
            if (r is MetadataLookupResult.Skipped) continue
            lastResult = r
            if (r is MetadataLookupResult.TransientError) sawTransient = true
        }
        return if (sawTransient) MetadataLookupResult.TransientError else lastResult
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
        val usesHashCache = resolver.usesHashCache(result)
        val cacheKey = resolver.cacheKey(result, parsed)
        return mutex.withLock {
            if (usesHashCache && normalizedHash.length == 40) {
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
     * Notice we coalesce on the provider-scoped cache key so 15 episodes of the same
     * title only fire a single upstream lookup; if a hash-cacheable item has no title key,
     * we still coalesce by `infoHash`.
     */
    suspend fun enrich(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        sourceOrigin: String? = null,
    ): MediaInfo? {
        result.inlineMedia?.let { return it }

        if (!resolver.supports(result, parsed)) return null

        val normalizedHash = result.infoHash.trim().lowercase()
        val usesHashCache = resolver.usesHashCache(result)
        val cacheKey = resolver.cacheKey(result, parsed)

        // If we have neither a usable cache key nor a hash-cacheable 40-hex hash, skip safely.
        if (cacheKey == null && !(usesHashCache && normalizedHash.length == 40)) {
            return null
        }

        val flightKey = cacheKey ?: "hash:$normalizedHash"

        val (deferred, isOwner) = mutex.withLock {
            if (usesHashCache && normalizedHash.length == 40) {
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
                resolver.resolve(result, parsed, sourceOrigin)
            }
            val resolved = when (lookup) {
                is MetadataLookupResult.Found -> lookup.info
                MetadataLookupResult.NotFound,
                MetadataLookupResult.Skipped,
                MetadataLookupResult.TransientError,
                -> null
            }
            if (lookup !is MetadataLookupResult.TransientError && lookup !is MetadataLookupResult.Skipped) {
                mutex.withLock {
                    val entry = if (lookup is MetadataLookupResult.Found) {
                        CacheEntry.Hit(lookup.info)
                    } else {
                        CacheEntry.Miss
                    }
                    if (cacheKey != null) {
                        putLru(cacheByKey, cacheKey, entry, maxKeyCacheSize)
                    }
                    if (usesHashCache && normalizedHash.length == 40) {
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

    private fun <K, V> putLru(map: LinkedHashMap<K, V>, key: K, value: V, maxSize: Int) {
        map[key] = value
        while (map.size > maxSize) {
            val eldestKey = map.keys.firstOrNull() ?: break
            map.remove(eldestKey)
        }
    }
}
