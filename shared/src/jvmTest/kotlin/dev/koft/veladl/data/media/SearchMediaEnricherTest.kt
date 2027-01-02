package dev.koft.veladl.data.media

import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SearchMediaEnricherTest {

    private val frierenMedia = MediaInfo(
        mediaId = "bgm:400602",
        title = "葬送的芙莉莲",
        source = MediaSource.BANGUMI,
    )

    @Test
    fun singleflightCoalescesConcurrentRequestsForSameMediaKey() = runTest {
        val calls = AtomicInteger(0)
        val resolver = object : MediaMetadataResolver {
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                sourceOrigin: String?,
            ): MetadataLookupResult {
                calls.incrementAndGet()
                delay(50L)
                return MetadataLookupResult.Found(frierenMedia)
            }
        }
        val enricher = SearchMediaEnricher(resolver = resolver, maxConcurrency = 2)

        val items = (1..15).map { ep ->
            val title = "[ANi] 葬送的芙莉莲 - ${ep.toString().padStart(2, '0')} [1080P].mp4"
            MagnetResult(
                id = "mikan:$ep",
                title = title,
                magnetUri = "magnet:?xt=urn:btih:${ep.toString().padStart(40, '0')}",
                infoHash = ep.toString().padStart(40, '0'),
                sizeBytes = 500_000_000L,
                seeders = 100,
                leechers = 10,
                sourceName = "蜜柑计划",
                enrichStrategy = "mikan",
            )
        }

        val resolved = items.map { item ->
            async { enricher.enrich(item, ReleaseTitleParser.parse(item.title)) }
        }.awaitAll()

        assertEquals(1, calls.get())
        assertEquals(15, resolved.count { it == frierenMedia })

        // Subsequent lookup (simulating pagination / second search) hits LRU cache with 0 extra calls.
        val page2Item = MagnetResult(
            id = "nyaa:16",
            title = "[LoliHouse] 葬送的芙莉莲 - 16 [1080p HEVC].mkv",
            magnetUri = "magnet:?xt=urn:btih:${"f".repeat(40)}",
            infoHash = "f".repeat(40),
            sizeBytes = 600_000_000L,
            seeders = 50,
            leechers = 2,
            sourceName = "Nyaa",
            enrichStrategy = "anime",
        )
        assertEquals(frierenMedia, enricher.enrich(page2Item, ReleaseTitleParser.parse(page2Item.title)))
        assertEquals(1, calls.get())
    }

    @Test
    fun cachesMissesAndSkipsNonAnimeSourcesAndReturnsInlineMediaDirectly() = runTest {
        val calls = AtomicInteger(0)
        val resolver = object : MediaMetadataResolver {
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                sourceOrigin: String?,
            ): MetadataLookupResult {
                calls.incrementAndGet()
                return MetadataLookupResult.NotFound
            }
        }
        val enricher = SearchMediaEnricher(resolver = resolver)

        val unknownAnime = MagnetResult(
            id = "nyaa:unknown",
            title = "[Group] Unknown Show XYZ - 01 [1080p].mkv",
            magnetUri = "",
            infoHash = "a".repeat(40),
            sizeBytes = 100L,
            seeders = 1,
            leechers = 0,
            sourceName = "Nyaa",
            enrichStrategy = "anime",
        )
        val parsedUnknown = ReleaseTitleParser.parse(unknownAnime.title)
        assertNull(enricher.enrich(unknownAnime, parsedUnknown))
        assertNull(enricher.enrich(unknownAnime, parsedUnknown))
        assertEquals(1, calls.get())

        val knabenItem = unknownAnime.copy(
            id = "knaben:1",
            enrichStrategy = null,
        )
        assertNull(enricher.enrich(knabenItem, parsedUnknown))
        assertEquals(1, calls.get())

        // Video strategy skips items without video signals (e.g. OS ISOs / software).
        val osItem = MagnetResult(
            id = "knaben:ubuntu",
            title = "Ubuntu 24.04.1 LTS Desktop amd64.iso",
            magnetUri = "",
            infoHash = "c".repeat(40),
            sizeBytes = 5_000_000_000L,
            seeders = 100,
            leechers = 5,
            sourceName = "Knaben 聚合",
            enrichStrategy = "video",
        )
        assertNull(enricher.enrich(osItem, ReleaseTitleParser.parse(osItem.title)))
        assertEquals(1, calls.get())

        val movieItem = MagnetResult(
            id = "knaben:dune",
            title = "Dune.2021.1080p.WEB-DL.x265",
            magnetUri = "",
            infoHash = "d".repeat(40),
            sizeBytes = 2_000_000_000L,
            seeders = 200,
            leechers = 20,
            sourceName = "Knaben 聚合",
            enrichStrategy = "video",
        )
        assertNull(enricher.enrich(movieItem, ReleaseTitleParser.parse(movieItem.title)))
        assertEquals(2, calls.get())

        val ytsMedia = MediaInfo(
            mediaId = "yts:tt1375666",
            title = "Inception",
            year = 2010,
            rating = 8.8,
            source = MediaSource.YTS,
        )
        val ytsItem = unknownAnime.copy(
            id = "yts:1",
            enrichStrategy = null,
            inlineMedia = ytsMedia,
        )
        assertEquals(ytsMedia, enricher.enrich(ytsItem, parsedUnknown))
        assertEquals(2, calls.get())
    }

    @Test
    fun fallsBackToInfoHashWhenMikanTitleIsUnparseable() = runTest {
        val calls = AtomicInteger(0)
        val resolver = object : MediaMetadataResolver {
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                sourceOrigin: String?,
            ): MetadataLookupResult {
                calls.incrementAndGet()
                return MetadataLookupResult.Found(frierenMedia)
            }
        }
        val enricher = SearchMediaEnricher(resolver = resolver)

        val noisyMikan = MagnetResult(
            id = "mikan:noisy",
            title = "[1080p][HEVC]",
            magnetUri = "",
            infoHash = "b".repeat(40),
            sizeBytes = 100L,
            seeders = 5,
            leechers = 1,
            sourceName = "蜜柑计划",
            enrichStrategy = "mikan",
        )
        val parsedNoisy = ReleaseTitleParser.parse(noisyMikan.title)
        assertNull(parsedNoisy.mediaKey)
        assertEquals(frierenMedia, enricher.enrich(noisyMikan, parsedNoisy))
        assertEquals(frierenMedia, enricher.enrich(noisyMikan, parsedNoisy))
        assertEquals(1, calls.get())
    }

    @Test
    fun respectsMaxConcurrencyLimit() = runTest {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val resolver = object : MediaMetadataResolver {
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                sourceOrigin: String?,
            ): MetadataLookupResult {
                val now = active.incrementAndGet()
                maxActive.updateAndGet { prev -> maxOf(prev, now) }
                delay(30L)
                active.decrementAndGet()
                return MetadataLookupResult.NotFound
            }
        }
        val enricher = SearchMediaEnricher(resolver = resolver, maxConcurrency = 2)

        (1..6).map { i ->
            val item = MagnetResult(
                id = "nyaa:$i",
                title = "[Group] Distinct Anime Number $i - 01 [1080p].mkv",
                magnetUri = "",
                infoHash = i.toString().padStart(40, '0'),
                sizeBytes = 100L,
                seeders = 1,
                leechers = 0,
                sourceName = "Nyaa",
                enrichStrategy = "anime",
            )
            async { enricher.enrich(item, ReleaseTitleParser.parse(item.title)) }
        }.awaitAll()

        assertEquals(2, maxActive.get())
    }

    @Test
    fun doesNotCacheTransientErrorsSoLaterLookupsCanRetry() = runTest {
        val calls = AtomicInteger(0)
        val resolver = object : MediaMetadataResolver {
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                sourceOrigin: String?,
            ): MetadataLookupResult {
                return if (calls.incrementAndGet() == 1) {
                    MetadataLookupResult.TransientError
                } else {
                    MetadataLookupResult.Found(frierenMedia)
                }
            }
        }
        val enricher = SearchMediaEnricher(resolver = resolver)
        val item = MagnetResult(
            id = "mikan:flaky",
            title = "【喵萌奶茶屋】★01月新番★[葬送的芙莉莲 / Sousou no Frieren][29-38][BDRip][1080p][繁日双语]",
            magnetUri = "",
            infoHash = "e".repeat(40),
            sizeBytes = 100L,
            seeders = 0,
            leechers = 0,
            sourceName = "蜜柑计划",
            enrichStrategy = "mikan",
        )
        val parsed = ReleaseTitleParser.parse(item.title)

        assertNull(enricher.enrich(item, parsed))
        assertEquals(frierenMedia, enricher.enrich(item, parsed))
        assertEquals(2, calls.get())
    }

    @Test
    fun isolatesSeason1AndSeason2CacheEntriesWithSameBaseMediaKey() = runTest {
        val frierenS2 = MediaInfo(
            mediaId = "bgm:515759",
            title = "葬送的芙莉莲 第二季",
            source = MediaSource.BANGUMI,
        )
        val calls = AtomicInteger(0)
        val resolver = object : MediaMetadataResolver {
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                sourceOrigin: String?,
            ): MetadataLookupResult {
                calls.incrementAndGet()
                return if (parsed.season == 2) {
                    MetadataLookupResult.Found(frierenS2)
                } else {
                    MetadataLookupResult.Found(frierenMedia)
                }
            }
        }
        val enricher = SearchMediaEnricher(resolver = resolver)

        val s2Item = MagnetResult(
            id = "mikan:s2",
            title = "[Shiniori-Raws]葬送的芙莉莲 第二季/Sousou no Frieren S2 4k 2160p x265 10bit",
            magnetUri = "",
            infoHash = "1".repeat(40),
            sizeBytes = 100L,
            seeders = 0,
            leechers = 0,
            sourceName = "蜜柑计划",
            enrichStrategy = "mikan",
        )
        val s1Item = MagnetResult(
            id = "mikan:s1",
            title = "[7³ACG] 葬送的芙莉莲/Sousou no Frieren S01 | 01-28+SPx11 BDrip 1080p x265",
            magnetUri = "",
            infoHash = "2".repeat(40),
            sizeBytes = 100L,
            seeders = 0,
            leechers = 0,
            sourceName = "蜜柑计划",
            enrichStrategy = "mikan",
        )

        val parsedS2 = ReleaseTitleParser.parse(s2Item.title)
        val parsedS1 = ReleaseTitleParser.parse(s1Item.title)
        assertEquals(parsedS2.mediaKey, parsedS1.mediaKey)
        assertEquals(frierenS2, enricher.enrich(s2Item, parsedS2))
        assertEquals(frierenMedia, enricher.enrich(s1Item, parsedS1))
        assertEquals(2, calls.get())
    }
}
