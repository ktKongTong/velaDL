package dev.koft.veladl.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MAX_AUTO_SUBTITLE_BYTES
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.isTextSubtitleFileName
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

object SubtitleDecoder {
    private val GB18030: Charset = runCatching { Charset.forName("GB18030") }
        .getOrDefault(StandardCharsets.UTF_8)

    /**
     * Decodes subtitle bytes into UTF-8 text: respects UTF-8 / UTF-16 BOMs, validates strict
     * UTF-8 next, and falls back to GB18030 for legacy Chinese `.srt`/`.ass` files so Media3
     * renders them without mojibake.
     */
    fun normalizeToUtf8(rawBytes: ByteArray): ByteArray {
        if (rawBytes.isEmpty()) return rawBytes

        val decoded = when {
            hasPrefix(rawBytes, 0xEF, 0xBB, 0xBF) -> {
                String(rawBytes, 3, rawBytes.size - 3, StandardCharsets.UTF_8)
            }
            hasPrefix(rawBytes, 0xFF, 0xFE) -> {
                String(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16LE)
            }
            hasPrefix(rawBytes, 0xFE, 0xFF) -> {
                String(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16BE)
            }
            isValidUtf8(rawBytes) -> {
                String(rawBytes, StandardCharsets.UTF_8)
            }
            else -> {
                String(rawBytes, GB18030)
            }
        }
        return decoded.toByteArray(StandardCharsets.UTF_8)
    }

    private fun hasPrefix(bytes: ByteArray, vararg prefix: Int): Boolean {
        if (bytes.size < prefix.size) return false
        return prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }
    }

    internal fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }
}

object SubtitleSupport {
    private const val MAX_SUBTITLE_BYTES = MAX_AUTO_SUBTITLE_BYTES.toInt()

    fun isSupportedTextSubtitle(pathOrName: String): Boolean =
        isTextSubtitleFileName(pathOrName)

    fun guessSubtitleMimeType(pathOrName: String): String =
        when (pathOrName.trim().substringAfterLast('.', "").lowercase()) {
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt" -> MimeTypes.TEXT_VTT
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            else -> MimeTypes.APPLICATION_SUBRIP
        }

    /**
     * Scans the video file's parent directory for companion `.srt`/`.ass`/`.ssa`/`.vtt` files
     * matching the video's base name (or any subtitle when the directory contains a single video).
     */
    fun discoverCompanionSubtitles(videoFile: File): List<PlayerSubtitleItem> {
        val parent = videoFile.parentFile ?: return emptyList()
        if (!parent.isDirectory) return emptyList()
        val entries = parent.listFiles() ?: return emptyList()
        val videoStem = videoFile.nameWithoutExtension.lowercase()
        val singleVideoDir = entries.count {
            it.isFile && dev.koft.veladl.domain.model.isVideoFileName(it.name)
        } <= 1

        return entries.asSequence()
            .filter { it.isFile && isSupportedTextSubtitle(it.name) && it.length() in 1L..MAX_SUBTITLE_BYTES.toLong() }
            .filter { sub ->
                val subLower = sub.nameWithoutExtension.lowercase()
                singleVideoDir || subLower == videoStem || subLower.startsWith("$videoStem.")
            }
            .sortedBy { it.name.lowercase() }
            .map { sub ->
                PlayerSubtitleItem(
                    id = "companion:${sub.absolutePath}",
                    label = buildSubtitleLabel(sub.name),
                    uri = Uri.fromFile(sub).toString(),
                    mimeType = guessSubtitleMimeType(sub.name),
                    language = guessSubtitleLanguage(sub.name),
                    isLocalFile = true,
                )
            }
            .toList()
    }

    private val COMPANION_SUBDIRS = setOf("subs", "subtitles", "sub", "subtitle", "字幕")

    fun findMatchingTaskCompanionEntries(
        task: DownloadTask,
        targetVideo: TorrentFileEntry,
    ): List<TorrentFileEntry> {
        val videoStem = targetVideo.name.substringBeforeLast('.').lowercase()
        val videoParent = targetVideo.path.replace('\\', '/').substringBeforeLast('/', "")
        val sameDirVideos = task.files.count {
            it.isVideo && it.path.replace('\\', '/').substringBeforeLast('/', "") == videoParent
        }
        val singleVideoDir = sameDirVideos <= 1

        fun isCompanionDir(entryPath: String): Boolean {
            val parent = entryPath.replace('\\', '/').substringBeforeLast('/', "")
            if (parent == videoParent) return true
            val prefix = if (videoParent.isEmpty()) "" else "$videoParent/"
            if (!parent.startsWith(prefix)) return false
            val rel = parent.removePrefix(prefix)
            val firstSegment = rel.substringBefore('/').lowercase()
            return firstSegment in COMPANION_SUBDIRS
        }

        return task.files.asSequence()
            .filter { entry ->
                isTextSubtitleFileName(entry.path) &&
                    entry.sizeBytes in 1L..MAX_AUTO_SUBTITLE_BYTES &&
                    isCompanionDir(entry.path)
            }
            .filter { entry ->
                val subStem = entry.name.substringBeforeLast('.').lowercase()
                singleVideoDir ||
                    subStem == videoStem ||
                    subStem.startsWith("$videoStem.") ||
                    subStem.startsWith("$videoStem ") ||
                    subStem.startsWith("${videoStem}_") ||
                    subStem.startsWith("${videoStem}-")
            }
            .sortedBy { it.name.lowercase() }
            .toList()
    }

    /**
     * Returns all text subtitles inside [task] up to [MAX_AUTO_SUBTITLE_BYTES], putting entries
     * matching [targetVideo] (same directory or standard `Subs/` subfolders) first.
     */
    fun findAllTaskTextSubtitles(
        task: DownloadTask,
        targetVideo: TorrentFileEntry,
    ): List<TorrentFileEntry> {
        val preferred = findMatchingTaskCompanionEntries(task, targetVideo)
        val preferredIds = preferred.mapTo(HashSet()) { it.index }
        val others = task.files.asSequence()
            .filter { entry ->
                entry.index !in preferredIds &&
                    isTextSubtitleFileName(entry.path) &&
                    entry.sizeBytes in 1L..MAX_AUTO_SUBTITLE_BYTES
            }
            .sortedBy { it.path.lowercase() }
            .toList()
        return preferred + others
    }

    suspend fun discoverTaskCompanionSubtitles(
        task: DownloadTask,
        targetVideo: TorrentFileEntry,
        allowStreamFallback: Boolean,
        resolveLocalFile: suspend (TorrentFileEntry) -> File?,
        buildStreamUrl: (TorrentFileEntry) -> String?,
    ): List<PlayerSubtitleItem> {
        val candidates = findMatchingTaskCompanionEntries(task, targetVideo)

        val result = ArrayList<PlayerSubtitleItem>(candidates.size)
        for (entry in candidates) {
            val localFile = resolveLocalFile(entry)
            val isCompletedLocally = localFile != null && localFile.exists() && localFile.isFile && localFile.length() > 0L
            val uri = when {
                isCompletedLocally -> localFile.toURI().toString()
                allowStreamFallback && entry.downloadedBytes >= entry.sizeBytes && entry.sizeBytes > 0L -> {
                    buildStreamUrl(entry)
                }
                else -> null
            } ?: continue

            result += PlayerSubtitleItem(
                id = "task_sub:${task.infoHash}:${entry.index}",
                label = buildSubtitleLabel(entry.name),
                uri = uri,
                mimeType = guessSubtitleMimeType(entry.name),
                language = guessSubtitleLanguage(entry.name),
                isLocalFile = isCompletedLocally,
            )
        }
        return result
    }

    /**
     * Copies a local subtitle file into app-private cache while transcoding GB18030/UTF-16 into
     * UTF-8 so Media3 displays Chinese text cleanly.
     */
    fun normalizeLocalFileToUtf8(context: Context, sourceFile: File, cacheKey: String): File =
        normalizeLocalFileIntoDir(sourceFile, subtitleCacheDir(context, cacheKey))

    internal fun normalizeLocalFileIntoDir(sourceFile: File, targetDir: File): File {
        if (!sourceFile.isFile || sourceFile.length() <= 0L || sourceFile.length() > MAX_SUBTITLE_BYTES) {
            return sourceFile
        }
        val alreadyInCacheDir = runCatching {
            sourceFile.parentFile?.canonicalFile == targetDir.canonicalFile
        }.getOrDefault(false)
        if (alreadyInCacheDir) {
            return sourceFile
        }
        val safeName = sanitizeFileName(sourceFile.name)
        val outFile = File(targetDir, "utf8_$safeName")
        if (outFile.exists() && outFile.lastModified() >= sourceFile.lastModified() && outFile.length() > 0L) {
            return outFile
        }
        return runCatching {
            val normalized = SubtitleDecoder.normalizeToUtf8(sourceFile.readBytes())
            outFile.writeBytes(normalized)
            outFile
        }.getOrDefault(sourceFile)
    }

    fun importLocalSubtitle(context: Context, uri: Uri, cacheKey: String): Result<PlayerSubtitleItem> = runCatching {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "subtitle.srt"

        require(isSupportedTextSubtitle(displayName)) {
            "仅支持 .srt / .ass / .ssa / .vtt 字幕文件"
        }

        val rawBytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                require(total <= MAX_SUBTITLE_BYTES) { "字幕文件过大（上限 10 MB）" }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: error("无法读取所选字幕文件")

        val utf8Bytes = SubtitleDecoder.normalizeToUtf8(rawBytes)
        val dir = subtitleCacheDir(context, cacheKey)
        val outFile = File(dir, "imported_${System.currentTimeMillis()}_${sanitizeFileName(displayName)}")
        outFile.writeBytes(utf8Bytes)

        PlayerSubtitleItem(
            id = "imported:${outFile.name}",
            label = buildSubtitleLabel(displayName),
            uri = Uri.fromFile(outFile).toString(),
            mimeType = guessSubtitleMimeType(displayName),
            language = guessSubtitleLanguage(displayName),
            isLocalFile = true,
        )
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

    fun formatLanguageDisplayName(langCode: String?): String? {
        val code = langCode
            ?.trim()
            ?.replace('_', '-')
            ?.lowercase()
            ?.takeIf { it.isNotBlank() && it != "und" }
            ?: return null
        return when {
            code == "zh-hans" || code == "zh-cn" || code == "chs" || code == "sc" -> "简体中文"
            code == "zh-hant" || code == "zh-tw" || code == "zh-hk" || code == "cht" || code == "tc" -> "繁体中文"
            code.startsWith("zh") || code == "chi" || code == "zho" -> "中文"
            code.startsWith("en") || code == "eng" -> "英语"
            code.startsWith("ja") || code == "jpn" -> "日语"
            code.startsWith("ko") || code == "kor" -> "韩语"
            code.startsWith("fr") || code == "fra" || code == "fre" -> "法语"
            code.startsWith("de") || code == "deu" || code == "ger" -> "德语"
            code.startsWith("es") || code == "spa" -> "西班牙语"
            code.startsWith("ru") || code == "rus" -> "俄语"
            else -> code.uppercase()
        }
    }

    fun formatSubtitleFormatLabel(
        mimeType: String?,
        fileName: String? = null,
        codecs: String? = null,
    ): String? {
        val fromExt = fileName?.substringAfterLast('.', "")?.trim()?.uppercase()
            ?.takeIf { it in setOf("ASS", "SSA", "SRT", "VTT", "SUP", "PGS", "SUB", "IDX") }
        if (fromExt != null) return fromExt

        // Media3 transcodes embedded subtitles during extraction into `application/x-media3-cues`
        // and preserves the original subtitle MIME type in `format.codecs`.
        val effectiveMime = mimeType
            ?.trim()
            ?.lowercase()
            ?.takeUnless { it == MimeTypes.APPLICATION_MEDIA3_CUES }
            ?: codecs?.trim()?.lowercase()
            ?: return null

        return when (effectiveMime) {
            MimeTypes.TEXT_SSA -> "ASS"
            MimeTypes.APPLICATION_SUBRIP -> "SRT"
            MimeTypes.TEXT_VTT -> "VTT"
            MimeTypes.APPLICATION_PGS -> "PGS"
            MimeTypes.APPLICATION_DVBSUBS -> "DVB"
            MimeTypes.APPLICATION_VOBSUB -> "VobSub"
            MimeTypes.APPLICATION_TX3G -> "TX3G"
            MimeTypes.APPLICATION_TTML -> "TTML"
            MimeTypes.APPLICATION_MEDIA3_CUES -> null
            else -> effectiveMime.substringAfter('/').uppercase().takeIf { it.isNotBlank() && it != "X-MEDIA3-CUES" }
        }
    }

    internal fun subtitleDirName(cacheKey: String): String =
        cacheKey.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifBlank { "misc" }

    internal fun subtitleCacheDir(context: Context, cacheKey: String): File =
        File(context.filesDir, "subtitles/${subtitleDirName(cacheKey)}").apply { mkdirs() }

    internal fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fff]"), "_").take(120).ifBlank { "sub.srt" }

    private val subtitleTypeface: Typeface by lazy {
        Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun toCaptionStyleCompat(preset: SubtitleStylePreset): CaptionStyleCompat = when (preset) {
        SubtitleStylePreset.OUTLINE -> CaptionStyleCompat(
            Color.WHITE,
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            Color.BLACK,
            subtitleTypeface,
        )
        SubtitleStylePreset.SHADOW -> CaptionStyleCompat(
            Color.WHITE,
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            0xD9000000.toInt(),
            subtitleTypeface,
        )
        SubtitleStylePreset.TRANSLUCENT_BOX -> CaptionStyleCompat(
            Color.WHITE,
            0x99000000.toInt(),
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_NONE,
            Color.TRANSPARENT,
            subtitleTypeface,
        )
        SubtitleStylePreset.YELLOW_OUTLINE -> CaptionStyleCompat(
            0xFFFFE082.toInt(),
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            Color.BLACK,
            subtitleTypeface,
        )
    }
}

/**
 * Pure subtitle auto-selection policy:
 * 1. Companion local/task subtitle (preferring Chinese when multiple exist)
 * 2. Embedded Chinese subtitle
 * 3. Silent Xunlei online fallback (preferring exact match + Chinese)
 */
object SubtitleAutoSelectPolicy {
    private val CHINESE_TOKEN_REGEX = Regex(
        """(?<![a-z0-9])(chs|cht|sc|tc|jpsc|jptc|zh[-_](?:hans|hant|cn|tw|hk|sg)|chi|zho|cmn)(?![a-z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    fun isChineseSubtitle(language: String?, label: String?): Boolean {
        val normLang = language?.trim()?.replace('_', '-')?.lowercase().orEmpty()
        if (normLang.startsWith("zh") ||
            normLang == "chi" ||
            normLang == "zho" ||
            normLang == "cmn" ||
            normLang == "chs" ||
            normLang == "cht" ||
            normLang == "sc" ||
            normLang == "tc" ||
            normLang.contains("中文") ||
            normLang.contains("简") ||
            normLang.contains("繁")
        ) {
            return true
        }
        val normLabel = label?.trim()?.lowercase().orEmpty()
        if (normLabel.isEmpty()) return false
        if (normLabel.contains("中文") ||
            normLabel.contains("简中") ||
            normLabel.contains("繁中") ||
            normLabel.contains("简体") ||
            normLabel.contains("繁体") ||
            normLabel.contains("双语") ||
            normLabel.contains("中英") ||
            normLabel.contains("中日") ||
            normLabel.contains("汉化")
        ) {
            return true
        }
        return CHINESE_TOKEN_REGEX.containsMatchIn(normLabel)
    }

    fun isChineseCandidate(candidate: OnlineSubtitleCandidate): Boolean {
        if (candidate.languages.any { isChineseSubtitle(it, it) }) return true
        return isChineseSubtitle(null, candidate.name)
    }

    fun pickPreferredLocalCompanion(subtitles: List<PlayerSubtitleItem>): PlayerSubtitleItem? {
        if (subtitles.isEmpty()) return null
        return subtitles.firstOrNull { isChineseSubtitle(it.language, it.label) }
            ?: subtitles.first()
    }

    fun pickAutoOnlineCandidate(candidates: List<OnlineSubtitleCandidate>): OnlineSubtitleCandidate? {
        if (candidates.isEmpty()) return null
        val exactChinese = candidates.firstOrNull { it.isExactMatch && isChineseCandidate(it) }
        if (exactChinese != null) return exactChinese
        val exact = candidates.firstOrNull { it.isExactMatch }
        if (exact != null) return exact
        return candidates.firstOrNull { isChineseCandidate(it) }
    }
}
