package dev.koft.veladl.data.media

import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskReleaseTagExtractorTest {

    @Test
    fun extract_fansubSingleEpisode() {
        val tags = TaskReleaseTagExtractor.extract("[ANi] 葬送的芙莉莲 - 01 [1080P][WEB-DL][HEVC][CHT].mp4")
        assertEquals("EP01", tags.episodeTag)
        assertNull(tags.batchTag)
        assertEquals("1080p", tags.resolution)
        assertEquals("ANi", tags.releaseGroup)
        assertEquals("繁", tags.subtitleTag)
        assertEquals("HEVC", tags.codec)
        assertEquals("WEB-DL", tags.sourceMedium)
        assertEquals(
            listOf("EP01", "1080p", "ANi", "繁", "HEVC", "WEB-DL"),
            tags.toOrderedList(),
        )
    }

    @Test
    fun extract_s01ep01_doesNotEmitFalseCollectionTag() {
        val tags = TaskReleaseTagExtractor.extract("Breaking.Bad.S01.EP01.2160p.BluRay.HDR10+.x265-FLUX.mkv")
        assertEquals("S01E01", tags.episodeTag)
        assertNull(tags.batchTag)
        assertEquals("4K", tags.resolution)
        assertEquals("FLUX", tags.releaseGroup)
        assertEquals("HDR10+", tags.hdrTag)
        assertEquals("HEVC", tags.codec)
        assertEquals("BluRay", tags.sourceMedium)
        assertEquals(
            listOf("S01E01", "4K", "FLUX", "HDR10+", "HEVC", "BluRay"),
            tags.toOrderedList(),
        )
        assertFalse("合集" in tags.toOrderedList())

        val seasonEp = TaskReleaseTagExtractor.extract("Some.Show.Season 2 Episode 05.1080p.WEB-DL.mkv")
        assertEquals("S02E05", seasonEp.episodeTag)
        assertNull(seasonEp.batchTag)
    }

    @Test
    fun extract_completeAndAllEpisodes() {
        val cnAll = TaskReleaseTagExtractor.extract("[喵萌奶茶屋][葬送的芙莉莲][全28集][1080p][简日双语].7z")
        assertEquals(
            listOf("全28集", "1080p", "喵萌奶茶屋", "简日"),
            cnAll.toOrderedList(),
        )

        val enComplete = TaskReleaseTagExtractor.extract("Show.S01.Complete.1080p.WEB-DL")
        assertEquals(
            listOf("S01", "全集", "1080p", "WEB-DL"),
            enComplete.toOrderedList(),
        )
    }

    @Test
    fun extract_collectionRangeAndMultiSeason() {
        val rangePack = TaskReleaseTagExtractor.extract("[LoliHouse] 某番剧 [01-12 合集][BDRip][1080p][简繁].zip")
        assertEquals(
            listOf("EP01-12", "合集", "1080p", "LoliHouse", "简繁", "BluRay"),
            rangePack.toOrderedList(),
        )

        val multiSeason = TaskReleaseTagExtractor.extract("Series.S01-S02.1080p.AV1")
        assertEquals(
            listOf("S01-S02", "合集", "1080p", "AV1"),
            multiSeason.toOrderedList(),
        )
    }

    @Test
    fun extractForTask_multiFilePackDoesNotInheritSingleEpisodeTag() {
        val packTask = DownloadTask(
            infoHash = "0123456789abcdef0123456789abcdef01234567",
            title = "葬送的芙莉莲 全28集",
            magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            savePath = "/tmp",
            totalBytes = 10_000L,
            downloadedBytes = 0L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 0,
            status = TaskStatus.DOWNLOADING,
            files = listOf(
                TorrentFileEntry(0, "[喵萌奶茶屋][葬送的芙莉莲][01][1080p][HEVC].mkv", 5_000L, isVideo = true),
                TorrentFileEntry(1, "[喵萌奶茶屋][葬送的芙莉莲][02][1080p][HEVC].mkv", 4_900L, isVideo = true),
            ),
        )
        val tags = TaskReleaseTagExtractor.extractForTask(packTask)
        assertNull(tags.episodeTag)
        assertEquals("全28集", tags.batchTag)
        assertEquals("1080p", tags.resolution)
        assertEquals("喵萌奶茶屋", tags.releaseGroup)
        assertEquals("HEVC", tags.codec)
        assertEquals(listOf("全28集", "1080p", "喵萌奶茶屋", "HEVC"), tags.toOrderedList())
    }

    @Test
    fun extract_nonMediaTitleDoesNotEmitBogusCompleteOrCollection() {
        val tags = TaskReleaseTagExtractor.extract("A Complete Guide to Linux.pdf")
        assertNull(tags.batchTag)
        assertNull(tags.episodeTag)
        assertFalse("全集" in tags.toOrderedList())
        assertFalse("合集" in tags.toOrderedList())
    }

    @Test
    fun isHighlightTag_identifiesEpisodeBatchAndSpecialTags() {
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("S01E01"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("EP01-12"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("S01-S02"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("全28集"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("全集"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("合集"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("剧场版"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("OVA"))
        assertTrue(TaskReleaseTagExtractor.isHighlightTag("OAD"))
        assertFalse(TaskReleaseTagExtractor.isHighlightTag("1080p"))
        assertFalse(TaskReleaseTagExtractor.isHighlightTag("ANi"))
        assertFalse(TaskReleaseTagExtractor.isHighlightTag("HEVC"))
    }
}
