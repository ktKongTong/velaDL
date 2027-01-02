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

    fun isValidUtf8(bytes: ByteArray): Boolean = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        true
    } catch (_: CharacterCodingException) {
        false
    }
}

object SubtitleCore {
    private val textExtensions = setOf("srt", "ass", "ssa", "vtt")

    fun isSupportedTextSubtitle(pathOrName: String): Boolean =
        pathOrName.substringAfterLast('.', "").lowercase(Locale.US) in textExtensions

    fun guessSubtitleMimeType(pathOrName: String): String =
        when (pathOrName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "ass", "ssa" -> "text/x-ssa"
            "vtt" -> "text/vtt"
            else -> "application/x-subrip"
        }

    fun buildSubtitleLabel(fileName: String): String {
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "").uppercase()
        val short = if (stem.length > 36) "…${stem.takeLast(32)}" else stem
        return if (ext.isNotBlank()) "$short ($ext)" else short
    }

    fun guessSubtitleLanguage(fileName: String): String? {
        val lower = fileName.lowercase()
        return when {
            lower.contains("chs") || lower.contains("sc.") || lower.contains(".sc") ||
                lower.contains("jpsc") || lower.contains("zh-cn") || lower.contains("简") -> "zh-Hans"
            lower.contains("cht") || lower.contains("tc.") || lower.contains(".tc") ||
                lower.contains("jptc") || lower.contains("zh-tw") || lower.contains("繁") -> "zh-Hant"
            lower.contains(".zh") || lower.contains("chi") -> "zh"
            lower.contains(".en") || lower.contains("eng") -> "en"
            lower.contains(".ja") || lower.contains("jpn") -> "ja"
            else -> null
        }
    }

    fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fff]"), "_").take(120).ifBlank { "sub.srt" }
}
