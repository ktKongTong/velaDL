package dev.koft.veladl.intent

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IncomingIntentParserTest {

    @Test
    fun `parses standard magnet view intent`() {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Sample"
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_VIEW,
            dataString = "  $magnet  ",
            mimeType = null,
            extraText = null,
            streamUriString = null,
        )
        assertEquals(ParsedIntentAction.Magnet(magnet), result)
    }

    @Test
    fun `normalizes uppercase MAGNET scheme in view intent`() {
        val raw = "MAGNET:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_VIEW,
            dataString = raw,
            mimeType = "*/*",
            extraText = null,
            streamUriString = null,
        )
        assertEquals(
            ParsedIntentAction.Magnet("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"),
            result,
        )
    }

    @Test
    fun `parses content and file torrent view intents`() {
        val contentUri = "content://com.android.providers.downloads.documents/document/42"
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_VIEW,
            dataString = contentUri,
            mimeType = "application/x-bittorrent",
            extraText = null,
            streamUriString = null,
        )
        assertEquals(ParsedIntentAction.StreamUri(contentUri), result)
    }

    @Test
    fun `parses remote http torrent url in view intent`() {
        val url = "https://nyaa.si/download/123456.torrent?token=abc"
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_VIEW,
            dataString = url,
            mimeType = null,
            extraText = null,
            streamUriString = null,
        )
        assertEquals(ParsedIntentAction.RemoteTorrent(url), result)
    }

    @Test
    fun `extracts magnet link embedded in shared text`() {
        val shared = "分享给你：magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01&dn=Demo，快下载吧"
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_SEND,
            dataString = null,
            mimeType = "text/plain",
            extraText = shared,
            streamUriString = null,
        )
        assertEquals(
            ParsedIntentAction.Magnet("magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01&dn=Demo"),
            result,
        )
    }

    @Test
    fun `parses shared torrent stream uri`() {
        val streamUri = "content://org.telegram.messenger.provider/media/movie.torrent"
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_SEND,
            dataString = null,
            mimeType = "application/x-bittorrent",
            extraText = null,
            streamUriString = streamUri,
        )
        assertEquals(ParsedIntentAction.StreamUri(streamUri), result)
    }

    @Test
    fun `ignores launcher main intent`() {
        val result = IncomingIntentParser.parse(
            action = Intent.ACTION_MAIN,
            dataString = null,
            mimeType = null,
            extraText = null,
            streamUriString = null,
        )
        assertNull(result)
    }
}
