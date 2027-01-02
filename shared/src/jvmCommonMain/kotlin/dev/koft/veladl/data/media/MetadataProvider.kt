package dev.koft.veladl.data.media

import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.ParsedReleaseTitle

/**
 * Optional per-request context passed to [MetadataProvider] implementations.
 */
data class MetadataLookupContext(
    val sourceOrigin: String? = null,
    val scraperConfig: ScraperRuntimeConfig = ScraperRuntimeConfig(),
)

/**
 * Runtime configuration for the four built-in scraper providers.
 * Read from [SettingsRepository.settings] per lookup so toggles apply immediately without restart.
 */
data class ScraperRuntimeConfig(
    val metaTubeBaseUrl: String = "",
    val metaTubeToken: String = "",
    val bangumiBaseUrl: String = "https://api.bgm.tv",
    val bangumiToken: String = "",
    val imdbCinemetaBaseUrl: String = "https://v3-cinemeta.strem.io",
    val tmdbBaseUrl: String = "https://api.themoviedb.org/3",
    val tmdbApiKey: String = "",
)

/**
 * Strategy-scoped metadata provider plugged into [DefaultMediaMetadataResolver]
 * and [SearchMediaEnricher].
 *
 * Adding a new metadata source (e.g. books, audio, games) only requires implementing
 * this interface and registering it in DI — no switch statements need updating.
 */
interface MetadataProvider {
    /** Strategy keys handled by this provider (e.g. `"mikan"`, `"anime"`, `"video"`, `"adult"`). */
    val supportedStrategies: Set<String>


    /** Whether this provider also supports hash-keyed caching (e.g. Mikan episode hashes). */
    val supportsHashCache: Boolean
        get() = false

    /**
     * Scoped cache key for deduplicating and caching lookups across identical releases.
     * Return `null` if the item lacks sufficient identity for this provider.
     */
    fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String?

    /** Whether [SearchMediaEnricher] should attempt enrichment with this provider. */
    fun supports(result: MagnetResult, parsed: ParsedReleaseTitle): Boolean =
        result.enrichStrategy in supportedStrategies &&
            (cacheKey(result, parsed) != null || (supportsHashCache && result.infoHash.trim().length == 40))

    /** Perform the remote lookup for [result]. */
    suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext = MetadataLookupContext(),
    ): MetadataLookupResult
}
