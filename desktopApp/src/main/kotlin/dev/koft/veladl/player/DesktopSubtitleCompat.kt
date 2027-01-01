package dev.koft.veladl.player

import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

@Serializable
data class PlayerSubtitleItem(
    val id: String,
    val label: String,
    val uri: String,
    val mimeType: String,
    val language: String? = null,
    val isLocalFile: Boolean = false,
)

object SubtitleDecoder {
    private val GB18030: Charset = runCatching { Charset.forName("GB18030") }
        .getOrDefault(StandardCharsets.UTF_8)

    fun normalizeToUtf8(rawBytes: ByteArray): ByteArray {
        if (rawBytes.isEmpty()) return rawBytes
        val decoded = when {
            hasPrefix(rawBytes, 0xEF, 0xBB, 0xBF) -> String(rawBytes, 3, rawBytes.size - 3, StandardCharsets.UTF_8)
            hasPrefix(rawBytes, 0xFF, 0xFE) -> String(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16LE)
            hasPrefix(rawBytes, 0xFE, 0xFF) -> String(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16BE)
            isValidUtf8(rawBytes) -> String(rawBytes, StandardCharsets.UTF_8)
            else -> String(rawBytes, GB18030)
        }
        return decoded.toByteArray(StandardCharsets.UTF_8)
    }

    private fun hasPrefix(bytes: ByteArray, vararg prefix: Int): Boolean =
        bytes.size >= prefix.size && prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }

    private fun isValidUtf8(bytes: ByteArray): Boolean = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        true
    } catch (_: CharacterCodingException) {
        false
    }
}

object SubtitleSupport {
    private val textExtensions = setOf("srt", "ass", "ssa", "vtt")

    fun isSupportedTextSubtitle(pathOrName: String): Boolean =
        pathOrName.substringAfterLast('.', "").lowercase(Locale.US) in textExtensions

    fun guessSubtitleMimeType(pathOrName: String): String =
        when (pathOrName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "ass", "ssa" -> "text/x-ssa"
            "vtt" -> "text/vtt"
            else -> "application/x-subrip"
        }

    fun buildSubtitleLabel(fileName: String): String =
        fileName.substringBeforeLast('.').ifBlank { fileName }

    fun guessSubtitleLanguage(fileName: String): String? {
        val lower = fileName.lowercase(Locale.US)
        return when {
            "chs" in lower || "zh-cn" in lower || "zh_cn" in lower || "sc" in lower || "简" in fileName -> "zh-CN"
            "cht" in lower || "zh-tw" in lower || "zh_tw" in lower || "tc" in lower || "繁" in fileName -> "zh-TW"
            "eng" in lower || ".en." in lower -> "en"
            "jpn" in lower || ".ja." in lower -> "ja"
            else -> null
        }
    }

    internal fun sanitizeFileName(name: String): String =
        name.replace(Regex("""[^a-zA-Z0-9._\-\u4e00-\u9fa5]"""), "_").take(96).ifBlank { "subtitle.srt" }
}
