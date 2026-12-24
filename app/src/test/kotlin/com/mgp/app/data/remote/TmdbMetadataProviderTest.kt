package com.mgp.app.data.remote

import com.mgp.app.data.media.DefaultMediaMetadataResolver
import com.mgp.app.data.media.MetadataLookupContext
import com.mgp.app.data.media.MetadataLookupResult
import com.mgp.app.data.media.MetadataProvider
import com.mgp.app.data.media.ScraperRuntimeConfig
import com.mgp.app.data.remote.metadata.TmdbMetadataClient
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbMetadataProviderTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `normalizeOrigin strips trailing slash and adds https`() {
        assertEquals("https://api.themoviedb.org/3", TmdbMetadataClient.normalizeOrigin("api.themoviedb.org/3/"))
        assertEquals("https://proxy.example.com/tmdb", TmdbMetadataClient.normalizeOrigin("https://proxy.example.com/tmdb/"))
    }

    @Test
    fun `parseDetail extracts chinese title poster rating and episodes`() {
        val raw = """
            {
              "id": 1396,
              "name": "绝命毒师",
              "original_name": "Breaking Bad",
              "overview": "一位高中化学老师...",
              "poster_path": "/ggFHVNu6YYI5L9pCfOacjKxobon.jpg",
              "first_air_date": "2008-01-20",
              "vote_average": 8.9,
              "number_of_episodes": 62
            }
        """.trimIndent()
        val media = TmdbMetadataClient.parseDetail(json, raw, "tv")
        assertNotNull(media)
        assertEquals("绝命毒师", media!!.title)
        assertEquals("Breaking Bad", media.originalTitle)
        assertEquals(2008, media.year)
        assertEquals(62, media.totalEpisodes)
        assertEquals(MediaSource.TMDB, media.source)
        assertEquals("https://image.tmdb.org/t/p/w500/ggFHVNu6YYI5L9pCfOacjKxobon.jpg", media.coverUrl)
        assertEquals("https://www.themoviedb.org/tv/1396", media.subjectUrl)
    }

    private class StubProvider(
        override val supportedStrategies: Set<String>,
        private val result: MetadataLookupResult,
    ) : MetadataProvider {
        var called = 0
        override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? = "k"
        override suspend fun resolve(
            result: MagnetResult,
            parsed: ParsedReleaseTitle,
            context: MetadataLookupContext,
        ): MetadataLookupResult {
            called++
            return this.result
        }
    }

    @Test
    fun `chain prefers first provider and falls back on NotFound or TransientError`() = runBlocking {
        val videoResult = MagnetResult(
            id = "v1",
            title = "Breaking.Bad.S01E01.1080p.mkv",
            magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            infoHash = "0123456789abcdef0123456789abcdef01234567",
            sizeBytes = 1024,
            seeders = 1,
            leechers = 0,
            sourceId = "knaben",
            sourceName = "Knaben",
            enrichStrategy = "video",
        )
        val parsed = ParsedReleaseTitle(
            rawTitle = videoResult.title,
            cleanTitle = "Breaking Bad",
            mediaKey = "breakingbad",
            year = 2008,
            season = 1,
            episode = "01",
            resolution = "1080p",
        )
        val tmdbMedia = MediaInfo(mediaId = "tmdb:tv:1396", title = "绝命毒师", source = MediaSource.TMDB)
        val imdbMedia = MediaInfo(mediaId = "imdb:tt0903747", title = "Breaking Bad", source = MediaSource.IMDB)

        // Case 1: TMDB unconfigured (TransientError) -> IMDb fallback hit
        val tmdbUnconfigured = StubProvider(setOf("video"), MetadataLookupResult.TransientError)
        val imdbHit = StubProvider(setOf("video"), MetadataLookupResult.Found(imdbMedia))
        val r1 = DefaultMediaMetadataResolver(listOf(tmdbUnconfigured, imdbHit)).resolve(videoResult, parsed)
        assertEquals(MetadataLookupResult.Found(imdbMedia), r1)
        assertEquals(1, tmdbUnconfigured.called)
        assertEquals(1, imdbHit.called)

        // Case 2: TMDB configured and hits -> IMDb never called
        val tmdbHit = StubProvider(setOf("video"), MetadataLookupResult.Found(tmdbMedia))
        val imdbHit2 = StubProvider(setOf("video"), MetadataLookupResult.Found(imdbMedia))
        val r2 = DefaultMediaMetadataResolver(listOf(tmdbHit, imdbHit2)).resolve(videoResult, parsed)
        assertEquals(MetadataLookupResult.Found(tmdbMedia), r2)
        assertEquals(1, tmdbHit.called)
        assertEquals(0, imdbHit2.called)

        // Case 3: TMDB returns NotFound -> IMDb fallback hit
        val tmdbMiss = StubProvider(setOf("video"), MetadataLookupResult.NotFound)
        val imdbHit3 = StubProvider(setOf("video"), MetadataLookupResult.Found(imdbMedia))
        val r3 = DefaultMediaMetadataResolver(listOf(tmdbMiss, imdbHit3)).resolve(videoResult, parsed)
        assertEquals(MetadataLookupResult.Found(imdbMedia), r3)
        assertEquals(1, imdbHit3.called)
    }
}
