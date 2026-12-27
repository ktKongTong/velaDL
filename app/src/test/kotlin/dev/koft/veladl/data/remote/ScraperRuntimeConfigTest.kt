package dev.koft.veladl.data.remote

import dev.koft.veladl.data.media.DefaultMediaMetadataResolver
import dev.koft.veladl.data.media.MetadataLookupContext
import dev.koft.veladl.data.media.MetadataLookupResult
import dev.koft.veladl.data.media.MetadataProvider
import dev.koft.veladl.data.media.ScraperRuntimeConfig
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.data.prefs.normalizeScraperBaseUrl
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ScraperRuntimeConfigTest {
    private val result = MagnetResult(
        id = "r1",
        title = "ABP-123",
        magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
        infoHash = "0123456789abcdef0123456789abcdef01234567",
        sizeBytes = 1024L,
        seeders = 1,
        leechers = 0,
        sourceId = "src",
        sourceName = "Src",
        enrichStrategy = "adult",
    )
    private val parsed = ParsedReleaseTitle(rawTitle = result.title, cleanTitle = "ABP-123", mediaKey = "abp123")
    private val media = MediaInfo(mediaId = "mt:ABP-123", title = "ABP-123", source = MediaSource.METATUBE)

    private class FakeProvider(private val resolvedMedia: MediaInfo) : MetadataProvider {
        override val supportedStrategies: Set<String> = setOf("adult")
        override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? = "adult:abp-123"

        var lastContext: MetadataLookupContext? = null

        override suspend fun resolve(
            result: MagnetResult,
            parsed: ParsedReleaseTitle,
            context: MetadataLookupContext,
        ): MetadataLookupResult {
            lastContext = context
            return MetadataLookupResult.Found(resolvedMedia)
        }
    }

    @Test
    fun `resolver dispatches to providers without enabled gating and passes runtime config`() = runBlocking {
        val provider = FakeProvider(media)
        val cfg = ScraperRuntimeConfig(
            metaTubeBaseUrl = "https://mt.internal:8080",
            bangumiBaseUrl = "https://bgm.custom",
        )
        val resolver = DefaultMediaMetadataResolver(listOf(provider)) { cfg }
        val enricher = dev.koft.veladl.data.media.SearchMediaEnricher(resolver)

        val resolved = enricher.enrich(result, parsed)
        assertEquals(media, resolved)
        assertEquals("https://mt.internal:8080", provider.lastContext!!.scraperConfig.metaTubeBaseUrl)
        assertEquals("https://bgm.custom", provider.lastContext!!.scraperConfig.bangumiBaseUrl)
    }

    @Test
    fun `caller source origin is preserved as search source config`() = runBlocking {
        val provider = FakeProvider(media)
        val resolver = DefaultMediaMetadataResolver(listOf(provider)) { ScraperRuntimeConfig() }

        resolver.resolve(result, parsed, sourceOrigin = "https://mikan.override")
        assertEquals("https://mikan.override", provider.lastContext!!.sourceOrigin)
    }

    @Test
    fun `normalizeScraperBaseUrl handles schemes and trailing slashes`() {
        assertEquals("https://api.bgm.tv", normalizeScraperBaseUrl("api.bgm.tv/"))
        assertEquals("https://example.com/mt", normalizeScraperBaseUrl("  https://example.com/mt/  "))
        assertEquals("http://192.168.1.5:8080", normalizeScraperBaseUrl("http://192.168.1.5:8080/"))
        assertEquals("", normalizeScraperBaseUrl("   "))
        assertEquals(listOf("METATUBE", "BANGUMI", "IMDB", "TMDB"), ScraperProviderKey.entries.map { it.name })
    }
}
