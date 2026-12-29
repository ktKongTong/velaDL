package dev.koft.veladl.domain.media

import dev.koft.veladl.domain.model.SubtitleLanguage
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

    @Test
    fun parsesRealNyaaAndAcgripEdgeCases() {
        // Zero-width space inside group tag
        val zwsp = ReleaseTitleParser.parse(
            "[7³ACG\u200B] Sousou no Frieren 葬送のフリーレン 2nd Season [BDRip 1080p x265 OPUS]",
        )
        assertEquals("7³ACG", zwsp.releaseGroup)
        assertEquals(2, zwsp.season)
        assertEquals("1080p", zwsp.resolution)
        assertEquals("HEVC", zwsp.codec)

        // Movie promo marker before bracketed title
        val moviePromo = ReleaseTitleParser.parse(
            "【喵萌奶茶屋】★剧场版★[超时空辉夜姬！ / Chou Kaguya-hime!][1080p][简体][v2]",
        )
        assertEquals("喵萌奶茶屋", moviePromo.releaseGroup)
        assertEquals("超时空辉夜姬！", moviePromo.cleanTitle)
        assertEquals("1080p", moviePromo.resolution)
        assertEquals(setOf(SubtitleLanguage.CHS), moviePromo.subtitleLanguages)

        // Season pack with version suffix (S01v2)
        val s01v2 = ReleaseTitleParser.parse(
            "[AUTISM] Sousou no Frieren - S01v2 (BD Remux 1080p AVC FLAC)",
        )
        assertEquals("Sousou no Frieren", s01v2.cleanTitle)
        assertEquals(1, s01v2.season)
        assertTrue(s01v2.isBatch)

        // Dot-separated language tags
        val dotLangs = ReleaseTitleParser.parse(
            "Frieren - Oltre la Fine del Viaggio (2023) [BluRay.1080p.x265.FLAC.ITA.JPN.Subs.Ita.Eng.Jpn]",
        )
        assertEquals("1080p", dotLangs.resolution)
        assertEquals("HEVC", dotLangs.codec)
        assertTrue(SubtitleLanguage.JPN in dotLangs.subtitleLanguages)
        assertTrue(SubtitleLanguage.ENG in dotLangs.subtitleLanguages)

        // Traditional Chinese + Cantonese/Japanese dual audio tag
        val tradDual = ReleaseTitleParser.parse(
            "[jibaketa合成][代理商粵語]葬送的芙莉蓮 第二季 / Sousou no Frieren 2nd Season - 10 END [粵日雙語+內封繁體中文字幕]",
        )
        assertEquals("葬送的芙莉蓮", tradDual.cleanTitle)
        assertEquals(2, tradDual.season)
        assertEquals("10", tradDual.episode)
        assertEquals(setOf(SubtitleLanguage.CHT, SubtitleLanguage.JPN), tradDual.subtitleLanguages)

        // Bilibili technical cutoff
        val bili = ReleaseTitleParser.parse(
            "[Prejudice-Studio] 超辉夜姬 Bilibili WEB-DL 1080P AVC 8bit AAC MP4 [简日内嵌]",
        )
        assertEquals("超辉夜姬", bili.cleanTitle)
        assertEquals("1080p", bili.resolution)
        assertEquals("AVC", bili.codec)
        assertEquals(setOf(SubtitleLanguage.CHS, SubtitleLanguage.JPN), bili.subtitleLanguages)

        // Non-video ebook title with English word "complete" should not be tagged as batch ("合集")
        val book = ReleaseTitleParser.parse(
            "VanDine K. The Ultimate Ubuntu Handbook. A complete guide to Ubuntu Linux",
        )
        assertFalse(book.isBatch)
    }

    @Test
    fun parse_handlesMultipleYearTokensWithoutIndexOutOfBounds() {
        val parsed = ReleaseTitleParser.parse(
            "Sample 360 Pack With Long Description 2024 Update 2025 Edition",
        )
        assertEquals("Sample 360 Pack With Long Description", parsed.cleanTitle)
        assertEquals(2024, parsed.year)
    }
}
