package com.mgp.app.ui.screens.search

import com.mgp.app.domain.media.ReleaseTitleParser
import com.mgp.app.domain.model.SubtitleLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SearchSourceModelsTest {

    @Test
    fun mikanFacets_aggregatesReleaseGroupsAndBatchCounts() {
        val parsed = listOf(
            ReleaseTitleParser.parse("【悠哈璃羽字幕社】[FX战士久留美][11][1080p HEVC][繁日内嵌]"),
            ReleaseTitleParser.parse("【悠哈璃羽字幕社】[FX战士久留美][11][1080p HEVC][简日内嵌]"),
            ReleaseTitleParser.parse("[Shiniori-Raws]葬送的芙莉莲 第二季/Sousou no Frieren S2 4k 2160p x265 10bit"),
            ReleaseTitleParser.parse("[LoliHouse] 葬送的芙莉莲 - 01-28 [WebRip 1080p HEVC-10bit AAC][简繁内封字幕]"),
        )

        val facets = buildMikanFacets(parsed)
        assertEquals("悠哈璃羽字幕社", facets.releaseGroups.first().value)
        assertEquals(2, facets.releaseGroups.first().count)
        assertEquals(2, facets.batchCount)
    }

    @Test
    fun mikanFilterState_supportsFixedQualityIndependentLanguagesAndCount() {
        val aniSingle = ReleaseTitleParser.parse("[ANi] 葬送的芙莉莲 - 01 [1080P][CHT]")
        val loliBatch = ReleaseTitleParser.parse("[LoliHouse] 葬送的芙莉莲 - 01-28 [1080p HEVC][简繁内封字幕]")
        val jpBi = ReleaseTitleParser.parse("【悠哈璃羽字幕社】[FX战士久留美][11][2160p HEVC][CHS_JP][简日内嵌]")

        assertEquals(0, MikanFilterState().activeFilterCount)
        assertTrue(MikanFilterState().matches(aniSingle))

        val groupFilter = MikanFilterState(releaseGroup = "ANi")
        assertEquals(1, groupFilter.activeFilterCount)
        assertTrue(groupFilter.matches(aniSingle))
        assertFalse(groupFilter.matches(loliBatch))

        val quality4k = MikanFilterState(quality = MikanQuality.K4)
        assertFalse(quality4k.matches(aniSingle))
        assertTrue(quality4k.matches(jpBi))

        val quality8k = MikanFilterState(quality = MikanQuality.K8)
        assertFalse(quality8k.matches(jpBi))
        assertTrue(MikanQuality.K8.matches("8K"))
        assertTrue(MikanQuality.K8.matches("4320p"))

        val chsAndJpn = MikanFilterState(
            subtitleLanguages = setOf(SubtitleLanguage.CHS, SubtitleLanguage.JPN),
        )
        assertEquals(1, chsAndJpn.activeFilterCount)
        assertFalse(chsAndJpn.matches(aniSingle))
        assertFalse(chsAndJpn.matches(loliBatch))
        assertTrue(chsAndJpn.matches(jpBi))

        val combined = MikanFilterState(
            releaseGroup = "LoliHouse",
            quality = MikanQuality.P1080,
            subtitleLanguages = setOf(SubtitleLanguage.CHT),
            batchOnly = true,
        )
        assertEquals(4, combined.activeFilterCount)
        assertTrue(combined.matches(loliBatch))
        assertFalse(combined.matches(aniSingle))
    }

    @Test
    fun formatPublishedLabel_handlesTodayYesterdayAndDates() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 22, 21, 0, 0, 0, zone).toInstant().toEpochMilli()
        val today = ZonedDateTime.of(2026, 12, 22, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val yesterday = ZonedDateTime.of(2026, 12, 21, 20, 55, 0, 0, zone).toInstant().toEpochMilli()
        val earlierThisYear = ZonedDateTime.of(2026, 10, 5, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val lastYear = ZonedDateTime.of(2025, 12, 30, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals("今天", formatPublishedLabel(today, now, zone))
        assertEquals("昨天", formatPublishedLabel(yesterday, now, zone))
        assertEquals("10-05", formatPublishedLabel(earlierThisYear, now, zone))
        assertEquals("2025-12-30", formatPublishedLabel(lastYear, now, zone))
    }
}
