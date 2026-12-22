package com.mgp.app.domain.media

import com.mgp.app.domain.model.SubtitleLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTitleParserTest {

    @Test
    fun parsesFansubAnimeTitlesAndCoalescesMediaKey() {
        val ani = ReleaseTitleParser.parse(
            "[ANi] 葬送的芙莉莲 / Sousou no Frieren - 01 [1080P][Baha][WEB-DL][AAC AVC][CHT].mp4",
        )
        assertEquals("ANi", ani.releaseGroup)
        assertEquals("葬送的芙莉莲", ani.cleanTitle)
        assertEquals("01", ani.episode)
        assertEquals("1080p", ani.resolution)
        assertEquals("AVC", ani.codec)
        assertEquals(setOf(SubtitleLanguage.CHT), ani.subtitleLanguages)
        assertEquals("繁", ani.subtitleTag)
        assertFalse(ani.isBatch)

        val loli = ReleaseTitleParser.parse(
            "[LoliHouse] 葬送的芙莉莲 - 01-28 [WebRip 1080p HEVC-10bit AAC][简繁内封字幕]",
        )
        assertEquals("LoliHouse", loli.releaseGroup)
        assertEquals("葬送的芙莉莲", loli.cleanTitle)
        assertEquals("01-28", loli.episode)
        assertTrue(loli.isBatch)
        assertEquals("1080p", loli.resolution)
        assertEquals("HEVC", loli.codec)
        assertEquals(setOf(SubtitleLanguage.CHS, SubtitleLanguage.CHT), loli.subtitleLanguages)
        assertEquals("简 繁", loli.subtitleTag)
        assertEquals(ani.mediaKey, loli.mediaKey)

        val nyao = ReleaseTitleParser.parse(
            "【喵萌奶茶屋】★01月新番★[葬送的芙莉莲][02][1080p][简日双语][招募翻译]",
        )
        assertEquals("喵萌奶茶屋", nyao.releaseGroup)
        assertEquals("葬送的芙莉莲", nyao.cleanTitle)
        assertEquals("02", nyao.episode)
        assertEquals("1080p", nyao.resolution)
        assertEquals(setOf(SubtitleLanguage.CHS, SubtitleLanguage.JPN), nyao.subtitleLanguages)
        assertEquals("简 日", nyao.subtitleTag)
        assertEquals(ani.mediaKey, nyao.mediaKey)
    }

    @Test
    fun parsesEnglishAnimeAndMovieAndTvSceneTitles() {
        val nyaa = ReleaseTitleParser.parse("[SubsPlease] Frieren - 05 (1080p) [A1B2C3D4].mkv")
        assertEquals("SubsPlease", nyaa.releaseGroup)
        assertEquals("Frieren", nyaa.cleanTitle)
        assertEquals("05", nyaa.episode)
        assertEquals("1080p", nyaa.resolution)
        assertEquals("frieren", nyaa.mediaKey)

        val movie = ReleaseTitleParser.parse(
            "Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR.H.265-FLUX.mkv",
        )
        assertEquals("Dune Part Two", movie.cleanTitle)
        assertEquals(2024, movie.year)
        assertEquals("2160p", movie.resolution)
        assertEquals("HEVC", movie.codec)
        assertEquals("FLUX", movie.releaseGroup)
        assertEquals("duneparttwo", movie.mediaKey)

        val tv = ReleaseTitleParser.parse("Breaking.Bad.S01E03.1080p.BluRay.x264-DEMAND")
        assertEquals("Breaking Bad", tv.cleanTitle)
        assertEquals(1, tv.season)
        assertEquals("03", tv.episode)
        assertEquals("S01E03", tv.episodeLabel)
        assertEquals("1080p", tv.resolution)
        assertEquals("AVC", tv.codec)
        assertFalse(tv.isBatch)

        val seasonPack = ReleaseTitleParser.parse("Better.Call.Saul.S06.Complete.2160p.WEB-DL.HEVC")
        assertEquals("Better Call Saul", seasonPack.cleanTitle)
        assertEquals(6, seasonPack.season)
        assertTrue(seasonPack.isBatch)
        assertEquals("S06 合集", seasonPack.episodeLabel)

        val yts = ReleaseTitleParser.parse("Inception (2010) · 1080p · bluray")
        assertEquals("Inception", yts.cleanTitle)
        assertEquals(2010, yts.year)
        assertEquals("1080p", yts.resolution)
        assertEquals("inception", yts.mediaKey)
    }

    @Test
    fun rejectsPureNoiseStringsWithNullCleanTitle() {
        val noiseSamples = listOf(
            "",
            "   ",
            "[1080p]",
            "[Complete][Batch]",
            "1080p HEVC AAC",
            "12345678",
            "[A1B2C3D4].mkv",
            "OVA SP NCED",
            "合集 全集",
            "a",
        )
        for (sample in noiseSamples) {
            val parsed = ReleaseTitleParser.parse(sample)
            assertNull("Expected null cleanTitle for '$sample', got '${parsed.cleanTitle}'", parsed.cleanTitle)
            assertNull("Expected null mediaKey for '$sample', got '${parsed.mediaKey}'", parsed.mediaKey)
        }
    }

    @Test
    fun handlesNumericTitleLike2001AndJapaneseTitle() {
        val spaceOdyssey = ReleaseTitleParser.parse("2001.A.Space.Odyssey.1968.2160p.UHD.BluRay.x265")
        assertNotNull(spaceOdyssey.cleanTitle)
        assertEquals("2001 A Space Odyssey", spaceOdyssey.cleanTitle)
        assertEquals(1968, spaceOdyssey.year)
        assertEquals("2160p", spaceOdyssey.resolution)
        assertEquals("HEVC", spaceOdyssey.codec)

        val jpAnime = ReleaseTitleParser.parse("[VCB-Studio] 葬送のフリーレン / Sousou no Frieren 第01話 [1080p]")
        assertEquals("VCB-Studio", jpAnime.releaseGroup)
        assertEquals("葬送のフリーレン", jpAnime.cleanTitle)
        assertEquals("01", jpAnime.episode)
    }

    @Test
    fun parsesRealMikanFxSenshiReleases() {
        val uha = ReleaseTitleParser.parse(
            "【悠哈璃羽字幕社】[FX战士久留美 / FX Senshi Kurumi-chan][11][1080p HEVC][CHT_JP][繁日内嵌]",
        )
        assertEquals("悠哈璃羽字幕社", uha.releaseGroup)
        assertEquals("FX战士久留美", uha.cleanTitle)
        assertEquals("11", uha.episode)
        assertEquals("1080p", uha.resolution)
        assertEquals("HEVC", uha.codec)
        assertEquals(setOf(SubtitleLanguage.CHT, SubtitleLanguage.JPN), uha.subtitleLanguages)
        assertEquals("繁 日", uha.subtitleTag)

        val yiciyan = ReleaseTitleParser.parse(
            "[亿次研同好会&云光字幕组] FX战士久留美 FX Senshi Kurumi-chan [09][1080P][HEVC-10bit][简繁日内封]",
        )
        assertEquals("亿次研同好会&云光字幕组", yiciyan.releaseGroup)
        assertEquals("09", yiciyan.episode)
        assertEquals("1080p", yiciyan.resolution)
        assertEquals("HEVC", yiciyan.codec)
        assertEquals(setOf(SubtitleLanguage.CHS, SubtitleLanguage.CHT, SubtitleLanguage.JPN), yiciyan.subtitleLanguages)
        assertEquals("简 繁 日", yiciyan.subtitleTag)

        val sakura = ReleaseTitleParser.parse(
            "[樱桃花字幕组]FX战士久留美 FX Senshi Kurumi-chan - 12 [1080p][简日内嵌]",
        )
        assertEquals("樱桃花字幕组", sakura.releaseGroup)
        assertEquals("12", sakura.episode)
        assertEquals("1080p", sakura.resolution)
        assertEquals(setOf(SubtitleLanguage.CHS, SubtitleLanguage.JPN), sakura.subtitleLanguages)
        assertEquals("简 日", sakura.subtitleTag)
    }

    @Test
    fun splitsUnspacedBilingualSlashWhileKeepingLatinSlashTitlesIntact() {
        val acg7 = ReleaseTitleParser.parse(
            "[7³ACG] 葬送的芙莉莲/Sousou no Frieren S01 | 01-28+SPx11 [简繁字幕] BDrip 1080p x265 OPUS 2.0",
        )
        assertEquals("葬送的芙莉莲", acg7.cleanTitle)
        assertEquals("葬送的芙莉莲", acg7.mediaKey)
        assertEquals(1, acg7.season)

        val shiniori = ReleaseTitleParser.parse(
            "[Shiniori-Raws]葬送的芙莉莲 第二季/Sousou no Frieren S2 4k 2160p x265 10bit",
        )
        assertEquals("葬送的芙莉莲", shiniori.cleanTitle)
        assertEquals("葬送的芙莉莲", shiniori.mediaKey)
        assertEquals(2, shiniori.season)
        assertEquals("4K", shiniori.resolution)

        val zzz = ReleaseTitleParser.parse(
            "[Zzz睡不醒][葬送的芙莉莲 第二季][Sousou no Frieren 2nd Season][01-10][BDRip][1080P][HEVC-10bit]",
        )
        assertEquals("葬送的芙莉莲", zzz.cleanTitle)
        assertEquals(2, zzz.season)

        val multiSeason = ReleaseTitleParser.parse(
            "[ReinForce] 葬送的芙莉莲 S1-S2 / 葬送のフリーレン /Sousou no Frieren (BDRip 1920x1080 x264 FLAC)",
        )
        assertEquals("葬送的芙莉莲", multiSeason.cleanTitle)
        assertNull(multiSeason.season)
        assertTrue(multiSeason.isBatch)

        val fate = ReleaseTitleParser.parse("[SubsPlease] Fate/stay night - 01 (1080p).mkv")
        assertEquals("Fate/stay night", fate.cleanTitle)
    }
}
