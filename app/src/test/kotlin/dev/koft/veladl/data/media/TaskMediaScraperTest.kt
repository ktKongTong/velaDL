package dev.koft.veladl.data.media

import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMediaScraperTest {

    private class RecordingResolver(
        private val handler: (MagnetResult, ParsedReleaseTitle) -> MetadataLookupResult,
    ) : MediaMetadataResolver {
        val calls = mutableListOf<Pair<String, String?>>()

        override fun supports(result: MagnetResult, parsed: ParsedReleaseTitle): Boolean =
            result.enrichStrategy in setOf("adult", "mikan", "anime", "video", "video_relaxed") &&
                parsed.cleanTitle != null

        override suspend fun resolve(
            result: MagnetResult,
            parsed: ParsedReleaseTitle,
            sourceOrigin: String?,
        ): MetadataLookupResult {
            calls.add(result.title to result.enrichStrategy)
            return handler(result, parsed)
        }
    }

    private fun task(
        infoHash: String = "0123456789abcdef0123456789abcdef01234567",
        title: String,
        files: List<TorrentFileEntry> = emptyList(),
        mediaInfo: MediaInfo? = null,
    ): DownloadTask = DownloadTask(
        infoHash = infoHash,
        title = title,
        magnetUri = "magnet:?xt=urn:btih:$infoHash",
        savePath = "/tmp",
        totalBytes = 1024L,
        downloadedBytes = 0L,
        downloadSpeedBytes = 0L,
        uploadSpeedBytes = 0L,
        peers = 0,
        status = TaskStatus.DOWNLOADING,
        files = files,
        mediaInfo = mediaInfo,
    )

    @Test
    fun stripArchiveExtensions_handlesSingleCompoundAndMultipartArchives() {
        val resolver = RecordingResolver { _, _ -> MetadataLookupResult.NotFound }
        val scraper = TaskMediaScraper(resolver)

        assertEquals("Movie.2024", scraper.stripArchiveExtensions("Movie.2024.zip"))
        assertEquals("Movie.2024", scraper.stripArchiveExtensions("Movie.2024.rar"))
        assertEquals("Movie.2024", scraper.stripArchiveExtensions("Movie.2024.7z"))
        assertEquals("Movie.2024", scraper.stripArchiveExtensions("Movie.2024.tar.gz"))
        assertEquals("SNOS-535-LTX", scraper.stripArchiveExtensions("SNOS-535-LTX.part1.rar"))
        assertEquals("Dune.Part.Two.2024.1080p.mp4", scraper.stripArchiveExtensions("Dune.Part.Two.2024.1080p.mp4.zip"))
        assertEquals("Archive.Show.S01", scraper.stripArchiveExtensions("Archive.Show.S01.001"))
        assertEquals("Movie.2024", scraper.stripArchiveExtensions("Movie.2024"))
    }

    @Test
    fun strategiesFor_routesAdultVideoAndAnimeArchivesCorrectly() {
        val resolver = RecordingResolver { _, _ -> MetadataLookupResult.NotFound }
        val scraper = TaskMediaScraper(resolver)

        val adultPlain = "SNOS-535-LTX"
        assertEquals(
            listOf("adult"),
            scraper.strategiesFor(adultPlain, ReleaseTitleParser.parse(adultPlain), has40HexHash = true),
        )
        val adultArchived = scraper.stripArchiveExtensions("SNOS-535-LTX.part1.rar")
        assertEquals(
            listOf("adult"),
            scraper.strategiesFor(adultArchived, ReleaseTitleParser.parse(adultArchived), has40HexHash = true),
        )

        val videoArchive = scraper.stripArchiveExtensions("Dune.Part.Two.2024.1080p.zip")
        assertEquals(
            listOf("video"),
            scraper.strategiesFor(videoArchive, ReleaseTitleParser.parse(videoArchive), has40HexHash = true),
        )

        val relaxedArchive = scraper.stripArchiveExtensions("Interstellar.rar")
        assertEquals(
            listOf("video_relaxed"),
            scraper.strategiesFor(relaxedArchive, ReleaseTitleParser.parse(relaxedArchive), has40HexHash = true),
        )

        val animeArchive = scraper.stripArchiveExtensions("[喵萌奶茶屋][葬送的芙莉莲][01-28].7z")
        assertEquals(
            listOf("mikan", "video"),
            scraper.strategiesFor(animeArchive, ReleaseTitleParser.parse(animeArchive), has40HexHash = true),
        )
        assertEquals(
            listOf("anime", "video"),
            scraper.strategiesFor(animeArchive, ReleaseTitleParser.parse(animeArchive), has40HexHash = false),
        )
    }

    @Test
    fun scrape_skipsNonMediaForAuto_butAllowsForce() = runTest {
        val resolver = RecordingResolver { _, _ -> MetadataLookupResult.NotFound }
        val scraper = TaskMediaScraper(resolver)

        val apkTask = task(
            title = "app.apk",
            files = listOf(TorrentFileEntry(index = 0, path = "app.apk", sizeBytes = 1024L, isVideo = false)),
        )
        val pdfTask = task(
            infoHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = "manual.pdf",
            files = listOf(TorrentFileEntry(index = 0, path = "manual.pdf", sizeBytes = 2048L, isVideo = false)),
        )

        assertFalse(scraper.shouldAutoScrape(apkTask))
        assertFalse(scraper.shouldAutoScrape(pdfTask))
        assertEquals(TaskScrapeOutcome.Skipped, scraper.scrape(apkTask, force = false))
        assertEquals(TaskScrapeOutcome.Skipped, scraper.scrape(pdfTask, force = false))
        assertTrue(resolver.calls.isEmpty())

        assertEquals(TaskScrapeOutcome.NotFound, scraper.scrape(pdfTask, force = true))
        assertEquals(listOf("manual.pdf" to "video_relaxed"), resolver.calls)
    }

    @Test
    fun scrape_skipsRawHexHash_thenScrapesWhenRealTitleArrives() = runTest {
        val expected = MediaInfo(
            mediaId = "tmdb:movie:693134",
            title = "沙丘2",
            source = MediaSource.TMDB,
        )
        val resolver = RecordingResolver { result, _ ->
            if (result.title.contains("Dune", ignoreCase = true) && result.enrichStrategy == "video") {
                MetadataLookupResult.Found(expected)
            } else {
                MetadataLookupResult.NotFound
            }
        }
        val scraper = TaskMediaScraper(resolver)
        val hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

        val beforeMeta = task(infoHash = hash, title = hash)
        assertFalse(scraper.shouldAutoScrape(beforeMeta))
        assertEquals(TaskScrapeOutcome.Skipped, scraper.scrape(beforeMeta, force = false))
        assertTrue(resolver.calls.isEmpty())

        val afterMeta = task(
            infoHash = hash,
            title = "Dune.Part.Two.2024.1080p.mp4.zip",
            files = listOf(
                TorrentFileEntry(
                    index = 0,
                    path = "Dune.Part.Two.2024.1080p.mp4.zip",
                    sizeBytes = 5_000_000L,
                    isVideo = false,
                ),
            ),
        )
        assertTrue(scraper.shouldAutoScrape(afterMeta))
        assertEquals(
            TaskScrapeOutcome.Found(expected.copy(tags = listOf("1080p"))),
            scraper.scrape(afterMeta, force = false),
        )
        assertEquals(listOf("Dune.Part.Two.2024.1080p.mp4" to "video"), resolver.calls)
    }

    @Test
    fun scrape_dedupesSameSignature_forceBypasses_andTransientCoolsDownTemporarily() = runTest {
        var clock = 1_000L
        var mode = "transient"
        val resolver = RecordingResolver { _, _ ->
            when (mode) {
                "transient" -> MetadataLookupResult.TransientError
                "found" -> MetadataLookupResult.Found(
                    MediaInfo(mediaId = "imdb:tt0816692", title = "Interstellar", source = MediaSource.IMDB),
                )
                else -> MetadataLookupResult.NotFound
            }
        }
        val scraper = TaskMediaScraper(resolver, nowMs = { clock })
        val t = task(
            infoHash = "cccccccccccccccccccccccccccccccccccccccc",
            title = "Interstellar.rar",
            files = listOf(TorrentFileEntry(index = 0, path = "Interstellar.rar", sizeBytes = 4096L, isVideo = false)),
        )

        // First call hits TransientError -> enters cooldown.
        assertEquals(TaskScrapeOutcome.TransientError, scraper.scrape(t, force = false))
        assertEquals(1, resolver.calls.size)

        // Within cooldown, auto scrape skips.
        clock += 10_000L
        assertEquals(TaskScrapeOutcome.Skipped, scraper.scrape(t, force = false))
        assertEquals(1, resolver.calls.size)

        // After cooldown expires, auto scrape retries.
        clock += 60_000L
        mode = "not_found"
        assertEquals(TaskScrapeOutcome.NotFound, scraper.scrape(t, force = false))
        assertEquals(2, resolver.calls.size)

        // Completed NotFound signature is not re-scraped automatically.
        assertEquals(TaskScrapeOutcome.Skipped, scraper.scrape(t, force = false))
        assertEquals(2, resolver.calls.size)

        // Manual force bypasses signature cache.
        mode = "found"
        val forced = scraper.scrape(t, force = true)
        assertTrue(forced is TaskScrapeOutcome.Found)
        assertEquals("Interstellar", (forced as TaskScrapeOutcome.Found).mediaInfo.title)
        assertEquals(3, resolver.calls.size)
    }

    @Test
    fun scrape_upgradesSparsePluginSeed_butSkipsRichPluginDetail() = runTest {
        val richResolved = MediaInfo(
            mediaId = "metatube:JavBus:SNOS-535",
            title = "SNOS-535 Upgraded",
            coverUrl = "https://mt.example.com/v1/images/primary/JavBus/SNOS-535",
            code = "SNOS-535",
            actors = listOf("演员A"),
            studio = "S1",
            genres = listOf("高清"),
            source = MediaSource.METATUBE,
        )
        val resolver = RecordingResolver { _, _ -> MetadataLookupResult.Found(richResolved) }
        val scraper = TaskMediaScraper(resolver)

        val sparseSeed = MediaInfo(
            mediaId = "plugin:javbus:1",
            title = "SNOS-535",
            coverUrl = "https://img.example.com/fallback.jpg",
            tags = listOf("1080p"),
            source = MediaSource.PLUGIN,
        )
        val sparseTask = task(
            infoHash = "dddddddddddddddddddddddddddddddddddddddd",
            title = "SNOS-535-LTX.mp4",
            mediaInfo = sparseSeed,
        )
        assertTrue(sparseSeed.isSparsePluginSeed)
        assertTrue(scraper.shouldAutoScrape(sparseTask))
        val upgraded = scraper.scrape(sparseTask, force = false) as TaskScrapeOutcome.Found
        assertEquals("https://img.example.com/fallback.jpg", upgraded.mediaInfo.coverUrl)
        assertEquals("S1", upgraded.mediaInfo.studio)
        assertEquals(listOf("1080p", "LTX"), upgraded.mediaInfo.tags)
        assertEquals(1, resolver.calls.size)

        val richPlugin = sparseSeed.copy(
            actors = listOf("演员B"),
            studio = "MOODYZ",
            releaseDate = "2024-05-01",
            genres = listOf("单体作品"),
        )
        val richTask = sparseTask.copy(
            infoHash = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
            mediaInfo = richPlugin,
        )
        assertFalse(richPlugin.isSparsePluginSeed)
        assertFalse(scraper.shouldAutoScrape(richTask))
        assertEquals(TaskScrapeOutcome.Skipped, scraper.scrape(richTask, force = false))
        assertEquals(1, resolver.calls.size)
    }
}
