package dev.koft.veladl.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
