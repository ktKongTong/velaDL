package dev.koft.veladl.player

import androidx.media3.common.MimeTypes
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MAX_AUTO_SUBTITLE_BYTES
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.isAutoSelectableSubtitle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class SubtitleSupportTest {

    @Test
    fun `normalizeToUtf8 handles utf8, boms, and gb18030 chinese subtitles`() {
        val sample = "1\n00:00:01,000 --> 00:00:03,000\n葬送的芙莉莲\n"

        // Empty
        assertEquals(0, SubtitleDecoder.normalizeToUtf8(ByteArray(0)).size)

        // Plain UTF-8
        val utf8Bytes = sample.toByteArray(StandardCharsets.UTF_8)
        assertEquals(sample, String(SubtitleDecoder.normalizeToUtf8(utf8Bytes), StandardCharsets.UTF_8))

        // UTF-8 with BOM stripped
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + utf8Bytes
        assertEquals(sample, String(SubtitleDecoder.normalizeToUtf8(utf8Bom), StandardCharsets.UTF_8))

        // UTF-16 LE with BOM
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + sample.toByteArray(StandardCharsets.UTF_16LE)
        assertEquals(sample, String(SubtitleDecoder.normalizeToUtf8(utf16LeBom), StandardCharsets.UTF_8))

        // UTF-16 BE with BOM
        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + sample.toByteArray(StandardCharsets.UTF_16BE)
        assertEquals(sample, String(SubtitleDecoder.normalizeToUtf8(utf16BeBom), StandardCharsets.UTF_8))

        // GB18030 legacy Chinese subtitle
        val gbBytes = sample.toByteArray(Charset.forName("GB18030"))
        assertFalse(SubtitleDecoder.isValidUtf8(gbBytes))
        assertEquals(sample, String(SubtitleDecoder.normalizeToUtf8(gbBytes), StandardCharsets.UTF_8))
    }

    @Test
    fun `subtitle mime types and language hints match expected values`() {
        assertTrue(SubtitleSupport.isSupportedTextSubtitle("movie.srt"))
        assertTrue(SubtitleSupport.isSupportedTextSubtitle("anime.ASS"))
        assertTrue(SubtitleSupport.isSupportedTextSubtitle("anime.ssa"))
        assertTrue(SubtitleSupport.isSupportedTextSubtitle("web.vtt"))
        assertFalse(SubtitleSupport.isSupportedTextSubtitle("movie.mkv"))

        assertEquals(MimeTypes.APPLICATION_SUBRIP, SubtitleSupport.guessSubtitleMimeType("a.srt"))
        assertEquals(MimeTypes.TEXT_SSA, SubtitleSupport.guessSubtitleMimeType("a.ass"))
        assertEquals(MimeTypes.TEXT_VTT, SubtitleSupport.guessSubtitleMimeType("a.vtt"))

        assertEquals("zh-Hans", SubtitleSupport.guessSubtitleLanguage("Show.01.JPSC.ass"))
        assertEquals("zh-Hant", SubtitleSupport.guessSubtitleLanguage("Show.01.CHT.srt"))
        assertEquals("en", SubtitleSupport.guessSubtitleLanguage("Show.01.eng.srt"))

        assertEquals("简体中文", SubtitleSupport.formatLanguageDisplayName("zh-Hans"))
        assertEquals("简体中文", SubtitleSupport.formatLanguageDisplayName("zh_CN"))
        assertEquals("简体中文", SubtitleSupport.formatLanguageDisplayName("zh_Hans"))
        assertEquals("繁体中文", SubtitleSupport.formatLanguageDisplayName("zh-Hant"))
        assertEquals("英语", SubtitleSupport.formatLanguageDisplayName("eng"))
        assertEquals("日语", SubtitleSupport.formatLanguageDisplayName("ja"))
        assertNull(SubtitleSupport.formatLanguageDisplayName("und"))

        assertEquals("ASS", SubtitleSupport.formatSubtitleFormatLabel(MimeTypes.TEXT_SSA, "ep01 (ASS)"))
        assertEquals("SRT", SubtitleSupport.formatSubtitleFormatLabel(null, "ep01.srt"))
        assertEquals("PGS", SubtitleSupport.formatSubtitleFormatLabel(MimeTypes.APPLICATION_PGS))
        assertEquals(
            "ASS",
            SubtitleSupport.formatSubtitleFormatLabel(
                mimeType = MimeTypes.APPLICATION_MEDIA3_CUES,
                fileName = "Dialogue",
                codecs = MimeTypes.TEXT_SSA,
            ),
        )
        assertEquals(
            "SRT",
            SubtitleSupport.formatSubtitleFormatLabel(
                mimeType = MimeTypes.APPLICATION_MEDIA3_CUES,
                fileName = "Sub",
                codecs = MimeTypes.APPLICATION_SUBRIP,
            ),
        )
        assertNull(
            SubtitleSupport.formatSubtitleFormatLabel(
                mimeType = MimeTypes.APPLICATION_MEDIA3_CUES,
                fileName = "Unknown",
                codecs = null,
            ),
        )
    }

    @Test
    fun `ActivePlaybackState tracks and clears exact task key`() {
        ActivePlaybackState.clear()
        assertFalse(ActivePlaybackState.isInAppPlaybackActive())

        ActivePlaybackState.markActive("ABC123", 2)
        assertTrue(ActivePlaybackState.isInAppPlaybackActive())
        assertEquals(ActivePlaybackState.Key("abc123", 2), ActivePlaybackState.current())

        // Wrong file index does not clear
        ActivePlaybackState.clear("abc123", 5)
        assertTrue(ActivePlaybackState.isInAppPlaybackActive())

        // Matching key clears cleanly
        ActivePlaybackState.clear("ABC123", 2)
        assertFalse(ActivePlaybackState.isInAppPlaybackActive())
    }

    @Test
    fun `isAutoSelectableSubtitle restricts to text subtitles within size cap`() {
        assertTrue(isAutoSelectableSubtitle("ep01.srt", 45_000L))
        assertTrue(isAutoSelectableSubtitle("ep01.ASS", MAX_AUTO_SUBTITLE_BYTES))
        assertTrue(isAutoSelectableSubtitle("ep01.ssa", 120_000L))
        assertTrue(isAutoSelectableSubtitle("ep01.vtt", 80_000L))

        assertFalse(isAutoSelectableSubtitle("ep01.srt", 0L))
        assertFalse(isAutoSelectableSubtitle("ep01.ass", MAX_AUTO_SUBTITLE_BYTES + 1L))
        assertFalse(isAutoSelectableSubtitle("ep01.sub", 1024L))
        assertFalse(isAutoSelectableSubtitle("ep01.idx", 1024L))
        assertFalse(isAutoSelectableSubtitle("ep01.mkv", 1024L))
    }

    @Test
    fun `BufferingRetryPolicy parses Retry-After case insensitively and clamps range`() {
        assertEquals(3_000L, BufferingRetryPolicy.parseRetryAfterMs(mapOf("retry-after" to listOf("3"))))
        assertEquals(5_000L, BufferingRetryPolicy.parseRetryAfterMs(mapOf("RETRY-AFTER" to listOf(" 5 "))))
        assertEquals(1_000L, BufferingRetryPolicy.parseRetryAfterMs(mapOf("Retry-After" to listOf("0"))))
        assertEquals(10_000L, BufferingRetryPolicy.parseRetryAfterMs(mapOf("Retry-After" to listOf("99"))))
        assertNull(BufferingRetryPolicy.parseRetryAfterMs(mapOf("Retry-After" to listOf("not-a-number"))))
        assertNull(BufferingRetryPolicy.parseRetryAfterMs(emptyMap()))
    }

    @Test
    fun `discoverTaskCompanionSubtitles skips incomplete stream subs and uses local files first`() = runTest {
        val tempSub = File.createTempFile("vela_sub_test", ".srt").apply {
            writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
            deleteOnExit()
        }
        val video = TorrentFileEntry(index = 0, path = "show/ep01.mkv", sizeBytes = 500_000_000L, selected = true, isVideo = true)
        val localSub = TorrentFileEntry(index = 1, path = "show/ep01.chs.srt", sizeBytes = 100L, downloadedBytes = 100L, selected = true, isVideo = false)
        val zeroByteSub = TorrentFileEntry(index = 2, path = "show/ep01.eng.srt", sizeBytes = 200L, downloadedBytes = 0L, selected = true, isVideo = false)
        val task = DownloadTask(
            infoHash = "deadbeef",
            title = "show",
            magnetUri = "magnet:?xt=urn:btih:deadbeef",
            savePath = tempSub.parent ?: ".",
            totalBytes = 500_000_300L,
            downloadedBytes = 100L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 1,
            status = TaskStatus.DOWNLOADING,
            files = listOf(video, localSub, zeroByteSub),
        )

        val subsWithLocal = SubtitleSupport.discoverTaskCompanionSubtitles(
            task = task,
            targetVideo = video,
            allowStreamFallback = true,
            resolveLocalFile = { entry -> if (entry.index == 1) tempSub else null },
            buildStreamUrl = { entry -> "http://127.0.0.1:18080/stream/${entry.index}" },
        )
        assertEquals(1, subsWithLocal.size)
        assertTrue(subsWithLocal.first().isLocalFile)
        assertEquals("task_sub:deadbeef:1", subsWithLocal.first().id)

        // When allowStreamFallback=false (direct StreamUrlProvider), completed non-local sub is skipped.
        val subsNoFallback = SubtitleSupport.discoverTaskCompanionSubtitles(
            task = task,
            targetVideo = video,
            allowStreamFallback = false,
            resolveLocalFile = { null },
            buildStreamUrl = { entry -> "http://127.0.0.1:18080/stream/${entry.index}" },
        )
        assertTrue(subsNoFallback.isEmpty())
    }

    @Test
    fun `normalizeLocalFileIntoDir skips files already inside target cache dir`() {
        val externalDir = File.createTempFile("vela_ext_sub", "").apply {
            delete()
            mkdirs()
        }
        val cacheDir = File.createTempFile("vela_cache_sub", "").apply {
            delete()
            mkdirs()
        }
        try {
            val sample = "1\n00:00:01,000 --> 00:00:02,000\n你好\n"
            val externalFile = File(externalDir, "episode.srt").apply {
                writeBytes(sample.toByteArray(Charset.forName("GB18030")))
            }

            // First call normalizes an external file into cacheDir with utf8_ prefix.
            val normalized = SubtitleSupport.normalizeLocalFileIntoDir(externalFile, cacheDir)
            assertEquals(cacheDir.canonicalFile, normalized.parentFile?.canonicalFile)
            assertEquals("utf8_episode.srt", normalized.name)
            assertEquals(sample, normalized.readText(StandardCharsets.UTF_8))

            // Second call on the cached file must return it unchanged without utf8_utf8_ stacking.
            val secondPass = SubtitleSupport.normalizeLocalFileIntoDir(normalized, cacheDir)
            assertEquals(normalized.canonicalFile, secondPass.canonicalFile)
            assertEquals(listOf("utf8_episode.srt"), cacheDir.list()?.toList())
        } finally {
            externalDir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `SubtitleStyleConfig defaults, sanitization, sizing, and padding behave consistently`() {
        val defaultStyle = SubtitleStyleConfig()
        assertEquals(SubtitleStylePreset.OUTLINE, defaultStyle.preset)
        assertEquals(19f, defaultStyle.fontSizeSp, 0.001f)
        assertEquals(0.08f, defaultStyle.bottomMarginPercent, 0.001f)
        assertTrue(defaultStyle.applyEmbeddedStyles)

        // Preset name fallback
        assertEquals(SubtitleStylePreset.SHADOW, SubtitleStylePreset.fromName("SHADOW"))
        assertEquals(SubtitleStylePreset.TRANSLUCENT_BOX, SubtitleStylePreset.fromName("TRANSLUCENT_BOX"))
        assertEquals(SubtitleStylePreset.YELLOW_OUTLINE, SubtitleStylePreset.fromName("YELLOW_OUTLINE"))
        assertEquals(SubtitleStylePreset.OUTLINE, SubtitleStylePreset.fromName("UNKNOWN"))
        assertEquals(SubtitleStylePreset.OUTLINE, SubtitleStylePreset.fromName(null))

        // Out-of-range and non-finite sanitization
        val clampedHigh = SubtitleStyleConfig(fontSizeSp = 99f, bottomMarginPercent = 0.9f).sanitized()
        assertEquals(SubtitleStyleConfig.MAX_FONT_SIZE_SP, clampedHigh.fontSizeSp, 0.001f)
        assertEquals(SubtitleStyleConfig.MAX_BOTTOM_MARGIN_PERCENT, clampedHigh.bottomMarginPercent, 0.001f)

        val clampedNan = SubtitleStyleConfig(fontSizeSp = Float.NaN, bottomMarginPercent = Float.POSITIVE_INFINITY).sanitized()
        assertEquals(SubtitleStyleConfig.DEFAULT_FONT_SIZE_SP, clampedNan.fontSizeSp, 0.001f)
        assertEquals(SubtitleStyleConfig.DEFAULT_BOTTOM_MARGIN_PERCENT, clampedNan.bottomMarginPercent, 0.001f)

        // Landscape keeps exact sp, portrait scales down cleanly and clamps at MIN_FONT_SIZE_SP
        assertEquals(20f, SubtitleStyleConfig(fontSizeSp = 20f).effectiveTextSizeSp(isLandscape = true), 0.001f)
        assertEquals(16.8f, SubtitleStyleConfig(fontSizeSp = 20f).effectiveTextSizeSp(isLandscape = false), 0.001f)
        assertEquals(
            SubtitleStyleConfig.MIN_FONT_SIZE_SP,
            SubtitleStyleConfig(fontSizeSp = 12f).effectiveTextSizeSp(isLandscape = false),
            0.001f,
        )

        // Bottom padding clears controls while honoring higher user margins and PiP override
        assertEquals(
            0.06f,
            defaultStyle.effectiveBottomPaddingFraction(
                isInPipMode = true,
                controlsVisible = true,
                isLocked = false,
                panelOpen = false,
                isLandscape = true,
            ),
            0.001f,
        )
        assertEquals(
            0.24f,
            defaultStyle.effectiveBottomPaddingFraction(
                isInPipMode = false,
                controlsVisible = true,
                isLocked = false,
                panelOpen = false,
                isLandscape = true,
            ),
            0.001f,
        )
        assertEquals(
            0.18f,
            defaultStyle.effectiveBottomPaddingFraction(
                isInPipMode = false,
                controlsVisible = true,
                isLocked = false,
                panelOpen = false,
                isLandscape = false,
            ),
            0.001f,
        )
        // While style/subtitle drawer is open, preview uses the user's configured margin directly
        assertEquals(
            0.08f,
            defaultStyle.effectiveBottomPaddingFraction(
                isInPipMode = false,
                controlsVisible = true,
                isLocked = false,
                panelOpen = true,
                isLandscape = true,
            ),
            0.001f,
        )
        // User margin above controls floor wins even when controls are visible
        val highMargin = SubtitleStyleConfig(bottomMarginPercent = 0.27f)
        assertEquals(
            0.27f,
            highMargin.effectiveBottomPaddingFraction(
                isInPipMode = false,
                controlsVisible = true,
                isLocked = false,
                panelOpen = false,
                isLandscape = true,
            ),
            0.001f,
        )

        // PiP fractional text sizing scales proportionally and clamps within [0.04f, 0.08f]
        assertEquals(
            SubtitleStyleConfig.DEFAULT_PIP_TEXT_SIZE_FRACTION,
            defaultStyle.effectivePipTextSizeFraction(),
            0.0001f,
        )
        assertEquals(
            SubtitleStyleConfig.MIN_PIP_TEXT_SIZE_FRACTION,
            SubtitleStyleConfig(fontSizeSp = 12f).effectivePipTextSizeFraction(),
            0.0001f,
        )
        assertEquals(
            SubtitleStyleConfig.MAX_PIP_TEXT_SIZE_FRACTION,
            SubtitleStyleConfig(fontSizeSp = 30f).effectivePipTextSizeFraction(),
            0.0001f,
        )

        // Bottom padding pixel calculation handles 0/negative heights, clamping, and rounding
        assertEquals(0, SubtitleStyleConfig.effectiveBottomPaddingPx(0, 0.15f))
        assertEquals(0, SubtitleStyleConfig.effectiveBottomPaddingPx(-100, 0.15f))
        assertEquals(0, SubtitleStyleConfig.effectiveBottomPaddingPx(1280, Float.NaN))
        assertEquals(0, SubtitleStyleConfig.effectiveBottomPaddingPx(1280, -0.1f))
        assertEquals(102, SubtitleStyleConfig.effectiveBottomPaddingPx(1280, 0.08f))
        assertEquals(307, SubtitleStyleConfig.effectiveBottomPaddingPx(1280, 0.24f))
        assertEquals(576, SubtitleStyleConfig.effectiveBottomPaddingPx(1280, 0.9f))

        // Selecting YELLOW_OUTLINE disables embedded ASS/SSA foreground color overrides by default
        val yellow = defaultStyle.withPreset(SubtitleStylePreset.YELLOW_OUTLINE)
        assertEquals(SubtitleStylePreset.YELLOW_OUTLINE, yellow.preset)
        assertFalse(yellow.applyEmbeddedStyles)

        // Switching to other presets preserves current applyEmbeddedStyles choice
        val shadowFromDefault = defaultStyle.withPreset(SubtitleStylePreset.SHADOW)
        assertEquals(SubtitleStylePreset.SHADOW, shadowFromDefault.preset)
        assertTrue(shadowFromDefault.applyEmbeddedStyles)

        val shadowFromYellow = yellow.withPreset(SubtitleStylePreset.SHADOW)
        assertEquals(SubtitleStylePreset.SHADOW, shadowFromYellow.preset)
        assertFalse(shadowFromYellow.applyEmbeddedStyles)
    }

    @Test
    fun `SubtitleAutoSelectPolicy detects chinese subtitles without false positives`() {
        assertTrue(SubtitleAutoSelectPolicy.isChineseSubtitle("zh-Hans", null))
        assertTrue(SubtitleAutoSelectPolicy.isChineseSubtitle("chi", null))
        assertTrue(SubtitleAutoSelectPolicy.isChineseSubtitle("und", "Movie.CHS.ASS"))
        assertTrue(SubtitleAutoSelectPolicy.isChineseSubtitle(null, "简体中文"))
        assertTrue(SubtitleAutoSelectPolicy.isChineseSubtitle(null, "双语字幕.srt"))
        assertTrue(SubtitleAutoSelectPolicy.isChineseSubtitle(null, "Show.E01.sc.srt"))

        assertFalse(SubtitleAutoSelectPolicy.isChineseSubtitle("en", "English"))
        assertFalse(SubtitleAutoSelectPolicy.isChineseSubtitle("ja", "Japanese"))
        // Word boundaries prevent matching "sc"/"tc" inside normal English words.
        assertFalse(SubtitleAutoSelectPolicy.isChineseSubtitle(null, "Screen.Patch.eng.srt"))
    }

    @Test
    fun `SubtitleAutoSelectPolicy picks local companion and online fallback in priority order`() {
        val enSub = PlayerSubtitleItem("companion:en", "Movie.eng (SRT)", "file:///en.srt", MimeTypes.APPLICATION_SUBRIP, "en", true)
        val zhSub = PlayerSubtitleItem("companion:zh", "Movie.chs (ASS)", "file:///zh.ass", MimeTypes.TEXT_SSA, "zh-Hans", true)
        assertNull(SubtitleAutoSelectPolicy.pickPreferredLocalCompanion(emptyList()))
        assertEquals(zhSub, SubtitleAutoSelectPolicy.pickPreferredLocalCompanion(listOf(enSub, zhSub)))
        assertEquals(enSub, SubtitleAutoSelectPolicy.pickPreferredLocalCompanion(listOf(enSub)))

        val nonExactEn = OnlineSubtitleCandidate("online:1", "Movie.eng.srt", "https://e/1.srt", "srt", listOf("英语"), score = 9.0)
        val nonExactZh = OnlineSubtitleCandidate("online:2", "Movie.chs.srt", "https://e/2.srt", "srt", listOf("简体中文"), score = 5.0)
        val exactEn = OnlineSubtitleCandidate("online:3", "Movie.eng.ass", "https://e/3.ass", "ass", listOf("英语"), fingerprintScore = 20.0)
        val exactZh = OnlineSubtitleCandidate("online:4", "Movie.chs.ass", "https://e/4.ass", "ass", listOf("简体中文"), fingerprintScore = 15.0)

        assertNull(SubtitleAutoSelectPolicy.pickAutoOnlineCandidate(emptyList()))
        assertNull(SubtitleAutoSelectPolicy.pickAutoOnlineCandidate(listOf(nonExactEn)))
        assertEquals(nonExactZh, SubtitleAutoSelectPolicy.pickAutoOnlineCandidate(listOf(nonExactEn, nonExactZh)))
        assertEquals(exactEn, SubtitleAutoSelectPolicy.pickAutoOnlineCandidate(listOf(exactEn, nonExactZh)))
        assertEquals(exactZh, SubtitleAutoSelectPolicy.pickAutoOnlineCandidate(listOf(exactEn, exactZh)))
    }

    @Test
    fun `findMatchingTaskCompanionEntries includes incomplete same-folder subtitles and excludes other dirs`() {
        val video1 = TorrentFileEntry(index = 0, path = "Show/Ep01.mkv", sizeBytes = 500_000_000L, downloadedBytes = 10_000_000L, selected = true, isVideo = true)
        val video2 = TorrentFileEntry(index = 1, path = "Show/Ep02.mkv", sizeBytes = 500_000_000L, downloadedBytes = 0L, selected = true, isVideo = true)
        val matchIncomplete = TorrentFileEntry(index = 2, path = "Show/Ep01.chs.ass", sizeBytes = 50_000L, downloadedBytes = 10_000L, selected = true, isVideo = false)
        val otherEp = TorrentFileEntry(index = 3, path = "Show/Ep02.chs.ass", sizeBytes = 50_000L, downloadedBytes = 50_000L, selected = true, isVideo = false)
        val otherDir = TorrentFileEntry(index = 4, path = "Other/Ep01.eng.srt", sizeBytes = 50_000L, downloadedBytes = 50_000L, selected = true, isVideo = false)
        val oversized = TorrentFileEntry(index = 5, path = "Show/Ep01.huge.srt", sizeBytes = MAX_AUTO_SUBTITLE_BYTES + 1L, downloadedBytes = 0L, selected = true, isVideo = false)
        val task = DownloadTask(
            infoHash = "abcdef",
            title = "Show",
            magnetUri = "magnet:?xt=urn:btih:abcdef",
            savePath = "/tmp",
            totalBytes = 1_000_000_000L,
            downloadedBytes = 10_010_000L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 1,
            status = TaskStatus.DOWNLOADING,
            files = listOf(video1, video2, matchIncomplete, otherEp, otherDir, oversized),
        )

        val matched = SubtitleSupport.findMatchingTaskCompanionEntries(task, video1)
        assertEquals(listOf(matchIncomplete), matched)

        // Subtitles inside standard Subs/Subtitles subdirectories are also matched.
        val subFolderEntry = TorrentFileEntry(index = 6, path = "Show/Subs/Ep01 chs.srt", sizeBytes = 40_000L, downloadedBytes = 0L, selected = false, isVideo = false)
        val taskWithSubdir = task.copy(files = task.files + subFolderEntry)
        val matchedWithSubdir = SubtitleSupport.findMatchingTaskCompanionEntries(taskWithSubdir, video1)
        assertEquals(listOf(subFolderEntry, matchIncomplete).sortedBy { it.name.lowercase() }, matchedWithSubdir)

        // findAllTaskTextSubtitles puts matching entries first and appends remaining task subtitles.
        val allSubs = SubtitleSupport.findAllTaskTextSubtitles(taskWithSubdir, video1)
        assertEquals(
            listOf(subFolderEntry, matchIncomplete, otherDir, otherEp).map { it.index },
            allSubs.map { it.index },
        )
    }
}
