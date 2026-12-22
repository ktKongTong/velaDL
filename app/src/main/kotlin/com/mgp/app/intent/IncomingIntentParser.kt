package com.mgp.app.intent

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Pure JVM intent extraction result for incoming external links and torrent files.
 */
sealed interface ParsedIntentAction {
    data class Magnet(val uri: String) : ParsedIntentAction
    data class RemoteTorrent(val url: String) : ParsedIntentAction
    data class StreamUri(val uriString: String) : ParsedIntentAction
    data class PrefillText(val text: String) : ParsedIntentAction
}

/**
 * Compose-observable wrapper carrying a unique nonce so repeated launches with identical
 * URIs still trigger side effects cleanly after previous consumption.
 */
sealed interface PendingExternalInput {
    data class Magnet(val uri: String, val nonce: Long = System.nanoTime()) : PendingExternalInput
    data class TorrentContent(val uri: Uri, val nonce: Long = System.nanoTime()) : PendingExternalInput
    data class RemoteTorrent(val url: String, val nonce: Long = System.nanoTime()) : PendingExternalInput
    data class RawLinkInput(val text: String, val nonce: Long = System.nanoTime()) : PendingExternalInput
}

object IncomingIntentParser {
    private val MAGNET_REGEX = Regex(
        pattern = """(?i)magnet:\?[^\s"'<>\u3000-\u303F\uFF00-\uFFEF]+""",
    )
    private val HTTP_TORRENT_REGEX = Regex(
        pattern = """(?i)https?://[^\s"'<>\u3000-\u303F\uFF00-\uFFEF]+""",
    )

    fun parse(
        action: String?,
        dataString: String?,
        mimeType: String?,
        extraText: String?,
        streamUriString: String?,
    ): ParsedIntentAction? = when (action) {
        Intent.ACTION_VIEW -> parseView(
            dataString = dataString,
            mimeType = mimeType,
        )
        Intent.ACTION_SEND -> parseSend(
            mimeType = mimeType,
            extraText = extraText,
            streamUriString = streamUriString,
        )
        else -> null
    }

    fun fromIntent(intent: Intent?): PendingExternalInput? {
        if (intent == null) return null
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            return null
        }
        val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val parsed = parse(
            action = intent.action,
            dataString = intent.dataString,
            mimeType = intent.type,
            extraText = intent.getStringExtra(Intent.EXTRA_TEXT),
            streamUriString = streamUri?.toString(),
        ) ?: return null

        return when (parsed) {
            is ParsedIntentAction.Magnet -> PendingExternalInput.Magnet(parsed.uri)
            is ParsedIntentAction.RemoteTorrent -> PendingExternalInput.RemoteTorrent(parsed.url)
            is ParsedIntentAction.StreamUri -> PendingExternalInput.TorrentContent(
                uri = streamUri ?: Uri.parse(parsed.uriString),
            )
            is ParsedIntentAction.PrefillText -> PendingExternalInput.RawLinkInput(parsed.text)
        }
    }

    private fun parseView(
        dataString: String?,
        mimeType: String?,
    ): ParsedIntentAction? {
        val raw = dataString?.trim().orEmpty()
        if (raw.isEmpty()) return null

        extractMagnet(raw)?.let { return ParsedIntentAction.Magnet(it) }

        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            return if (isTorrentMime(mimeType) || isTorrentUrlPath(raw)) {
                ParsedIntentAction.RemoteTorrent(raw)
            } else {
                ParsedIntentAction.PrefillText(raw)
            }
        }

        if (raw.startsWith("content://", ignoreCase = true) ||
            raw.startsWith("file://", ignoreCase = true)
        ) {
            return ParsedIntentAction.StreamUri(raw)
        }

        return null
    }

    private fun parseSend(
        mimeType: String?,
        extraText: String?,
        streamUriString: String?,
    ): ParsedIntentAction? {
        val stream = streamUriString?.trim().orEmpty()
        if (stream.isNotEmpty() &&
            (isTorrentMime(mimeType) ||
                isTorrentUrlPath(stream) ||
                mimeType.equals("application/octet-stream", ignoreCase = true) ||
                mimeType == "*/*")
        ) {
            return ParsedIntentAction.StreamUri(stream)
        }

        val sharedText = extraText?.trim().orEmpty()
        if (sharedText.isEmpty()) return null

        extractMagnet(sharedText)?.let { return ParsedIntentAction.Magnet(it) }

        val firstUrl = HTTP_TORRENT_REGEX.find(sharedText)
            ?.value
            ?.trimEnd('.', ',', ';')
        if (!firstUrl.isNullOrBlank()) {
            return if (isTorrentUrlPath(firstUrl)) {
                ParsedIntentAction.RemoteTorrent(firstUrl)
            } else {
                ParsedIntentAction.PrefillText(firstUrl)
            }
        }

        return ParsedIntentAction.PrefillText(sharedText)
    }

    internal fun extractMagnet(input: String): String? {
        val match = MAGNET_REGEX.find(input)?.value ?: return null
        val cleaned = match.trimEnd('.', ',', ';')
        return if (cleaned.startsWith("magnet:", ignoreCase = false)) {
            cleaned
        } else {
            "magnet:" + cleaned.substringAfter(':')
        }
    }

    private fun isTorrentMime(mimeType: String?): Boolean =
        mimeType.equals("application/x-bittorrent", ignoreCase = true)

    private fun isTorrentUrlPath(rawUrl: String): Boolean {
        val pathPart = rawUrl.substringBefore('?').substringBefore('#')
        return pathPart.endsWith(".torrent", ignoreCase = true)
    }
}
