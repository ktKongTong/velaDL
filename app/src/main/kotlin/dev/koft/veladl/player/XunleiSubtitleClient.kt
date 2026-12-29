package dev.koft.veladl.player

import androidx.compose.runtime.Immutable
import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.MAX_AUTO_SUBTITLE_BYTES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

@Immutable
data class OnlineSubtitleCandidate(
    val id: String,
    val name: String,
    val url: String,
    val ext: String,
    val languages: List<String> = emptyList(),
    val extraName: String = "",
    val score: Int = 0,
    val fingerprintScore: Int = 0,
    val durationMs: Long = 0L,
) {
    val isExactMatch: Boolean get() = fingerprintScore > 0

    fun displayDetail(): String = buildList {
        if (isExactMatch) add("精确匹配")
        val langs = languages.map { it.trim() }.filter { it.isNotBlank() && it != "默认" }
        if (langs.isNotEmpty()) {
            add(langs.joinToString("/"))
        } else if (languages.any { it.trim() == "默认" }) {
            add("默认")
        }
        val normalizedExt = ext.trim().uppercase(Locale.US)
        if (normalizedExt.isNotBlank()) add(normalizedExt)
        val note = extraName.trim().trim('（', '）', '(', ')')
        if (note.isNotBlank()) add(note)
    }.joinToString(" · ")
}

@Serializable
private data class XunleiSubtitleResponse(
    val code: Int = -1,
    val data: List<XunleiSubtitleDto> = emptyList(),
)

@Serializable
private data class XunleiSubtitleDto(
    val cid: String = "",
    val gcid: String = "",
    val url: String = "",
    val ext: String = "",
    val name: String = "",
    val duration: Long = 0L,
    val languages: List<String> = emptyList(),
    val source: Int = 0,
    val score: Int = 0,
    @SerialName("fingerprintf_score") val fingerprintScore: Int = 0,
    @SerialName("extra_name") val extraName: String = "",
)

/**
 * Computes Xunlei Content ID (CID): SHA-1 of `head 20KB + mid(size/3) 20KB + tail 20KB`
 * for files >= 60 KB, or SHA-1 of the whole file when smaller.
 */
object XunleiCidHasher {
    const val CID_WINDOW_BYTES = 0x5000 // 20 KB
    const val CID_MIN_THREE_WINDOW_BYTES = 0xF000L // 60 KB

    fun computeCidFromWindows(head: ByteArray, mid: ByteArray, tail: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(head)
        digest.update(mid)
        digest.update(tail)
        return digest.digest().toHexUpper()
    }

    fun computeCidFromFile(file: File): String? {
        if (!file.isFile || !file.canRead()) return null
        val size = file.length()
        if (size <= 0L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                if (size < CID_MIN_THREE_WINDOW_BYTES) {
                    val buf = ByteArray(size.toInt())
                    raf.readFully(buf)
                    MessageDigest.getInstance("SHA-1").digest(buf).toHexUpper()
                } else {
                    val head = ByteArray(CID_WINDOW_BYTES)
                    val mid = ByteArray(CID_WINDOW_BYTES)
                    val tail = ByteArray(CID_WINDOW_BYTES)
                    raf.seek(0L)
                    raf.readFully(head)
                    raf.seek(size / 3L)
                    raf.readFully(mid)
                    raf.seek(size - CID_WINDOW_BYTES)
                    raf.readFully(tail)
                    computeCidFromWindows(head, mid, tail)
                }
            }
        }.getOrNull()
    }

    internal fun ByteArray.toHexUpper(): String {
        val hexChars = "0123456789ABCDEF"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}

/**
 * Lightweight client for the public Xunlei subtitle search endpoint (`oracle/subtitle`).
 *
 * Reuses the app's shared [OkHttpClient] (proxy-aware via `DynamicAppProxySelector`) and
 * normalizes downloaded subtitles (including single-entry `.zip` archives) to UTF-8 inside
 * app-private cache storage.
 */
class XunleiSubtitleClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    suspend fun search(
        query: String,
        cid: String? = null,
        fallbackQuery: String? = null,
    ): Result<List<OnlineSubtitleCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedQuery = query.trim()
            val normalizedCid = cid?.trim()?.takeIf { it.length == 40 }
            require(trimmedQuery.isNotBlank() || normalizedCid != null) { "请输入字幕搜索关键词" }

            val primary = fetchCandidates(name = trimmedQuery, cid = normalizedCid)
            if (primary.isNotEmpty()) return@runCatching primary

            val fallback = fallbackQuery?.trim()?.takeIf {
                it.isNotBlank() && !it.equals(trimmedQuery, ignoreCase = true)
            }
            if (fallback != null) {
                return@runCatching fetchCandidates(name = fallback, cid = null)
            }
            emptyList()
        }
    }

    private fun fetchCandidates(name: String, cid: String?): List<OnlineSubtitleCandidate> {
        val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
            ?: error("无效的字幕服务地址")
        val url = base.newBuilder()
            .addPathSegments("oracle/subtitle")
            .addQueryParameter("name", name)
            .addQueryParameter("cid", cid.orEmpty())
            .addQueryParameter("gcid", "")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        val bodyText = okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("字幕搜索失败：HTTP ${response.code}")
            }
            val bytes = readBounded(response.body.byteStream(), MAX_RESPONSE_BYTES)
            String(bytes, Charsets.UTF_8)
        }

        val parsed = json.decodeFromString<XunleiSubtitleResponse>(bodyText)
        if (parsed.code != 0 && parsed.data.isEmpty()) {
            error("字幕接口返回错误 (${parsed.code})")
        }

        val seenUrls = HashSet<String>()
        return parsed.data.asSequence()
            .filter { dto ->
                val rawUrl = dto.url.trim()
                val httpUrl = rawUrl.toHttpUrlOrNull() ?: return@filter false
                val schemeOk = httpUrl.scheme == "http" || httpUrl.scheme == "https"
                val ext = resolveExtension(dto.ext, dto.name, rawUrl)
                val supported = ext in SUPPORTED_DOWNLOAD_EXTS
                schemeOk && supported && seenUrls.add(rawUrl)
            }
            .map { dto ->
                val rawUrl = dto.url.trim()
                val ext = resolveExtension(dto.ext, dto.name, rawUrl)
                val displayName = dto.name.trim().ifBlank {
                    rawUrl.substringAfterLast('/').substringBefore('?').ifBlank { "subtitle.$ext" }
                }
                val idSeed = dto.cid.trim().ifBlank { rawUrl }
                OnlineSubtitleCandidate(
                    id = "online:${shortHash(idSeed)}",
                    name = displayName,
                    url = rawUrl,
                    ext = ext,
                    languages = dto.languages.filter { it.isNotBlank() },
                    extraName = dto.extraName.trim(),
                    score = dto.score,
                    fingerprintScore = dto.fingerprintScore,
                    durationMs = dto.duration.coerceAtLeast(0L),
                )
            }
            .sortedWith(
                compareByDescending<OnlineSubtitleCandidate> { it.isExactMatch }
                    .thenByDescending { it.fingerprintScore }
                    .thenByDescending { it.score }
                    .thenByDescending { candidate ->
                        candidate.languages.any { it.contains("简") || it.contains("中") || it.contains("chs", ignoreCase = true) }
                    },
            )
            .toList()
    }

    suspend fun downloadToCache(
        candidate: OnlineSubtitleCandidate,
        cacheDir: File,
    ): Result<PlayerSubtitleItem> = withContext(Dispatchers.IO) {
        runCatching {
            val httpUrl = candidate.url.toHttpUrlOrNull()
                ?: error("无效的字幕下载链接")
            require(httpUrl.scheme == "http" || httpUrl.scheme == "https") {
                "不支持的字幕链接协议"
            }

            val request = Request.Builder()
                .url(httpUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            val rawBytes = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("下载字幕失败：HTTP ${response.code}")
                }
                readBounded(response.body.byteStream(), MAX_SUBTITLE_BYTES)
            }
            require(rawBytes.isNotEmpty()) { "下载的字幕文件为空" }

            val (resolvedName, contentBytes) = if (looksLikeZip(rawBytes) || candidate.ext.equals("zip", ignoreCase = true)) {
                extractFirstSubtitleFromZip(rawBytes)
                    ?: error("压缩包内未找到支持的文本字幕")
            } else {
                val ext = resolveExtension(candidate.ext, candidate.name, candidate.url)
                    .takeIf { SubtitleSupport.isSupportedTextSubtitle("a.$it") }
                    ?: "srt"
                val fileName = if (SubtitleSupport.isSupportedTextSubtitle(candidate.name)) {
                    candidate.name
                } else {
                    "${candidate.name.substringBeforeLast('.')}.$ext"
                }
                fileName to rawBytes
            }

            val utf8Bytes = SubtitleDecoder.normalizeToUtf8(contentBytes)
            cacheDir.mkdirs()
            val outName = "online_${shortHash(candidate.url)}_${SubtitleSupport.sanitizeFileName(resolvedName)}"
            val outFile = File(cacheDir, outName)
            outFile.writeBytes(utf8Bytes)

            val langHint = SubtitleSupport.guessSubtitleLanguage(resolvedName)
                ?: candidate.languages.firstNotNullOfOrNull(::mapXunleiLanguageTag)

            PlayerSubtitleItem(
                id = candidate.id,
                label = SubtitleSupport.buildSubtitleLabel(resolvedName),
                uri = outFile.toURI().toString(),
                mimeType = SubtitleSupport.guessSubtitleMimeType(resolvedName),
                language = langHint,
                isLocalFile = true,
            )
        }
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) { "字幕文件过大（上限 ${maxBytes / (1024 * 1024)} MB）" }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun looksLikeZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()

    private fun extractFirstSubtitleFromZip(zipBytes: ByteArray): Pair<String, ByteArray>? {
        var fallback: Pair<String, ByteArray>? = null
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val baseName = entry.name.replace('\\', '/').substringAfterLast('/')
                if (baseName.isBlank() || baseName.contains("..") || !SubtitleSupport.isSupportedTextSubtitle(baseName)) {
                    continue
                }
                val bytes = readBounded(zis, MAX_SUBTITLE_BYTES)
                if (bytes.isEmpty()) continue
                val lang = SubtitleSupport.guessSubtitleLanguage(baseName)
                if (lang == "zh-Hans" || lang == "zh") {
                    return baseName to bytes
                }
                if (fallback == null) {
                    fallback = baseName to bytes
                }
            }
        }
        return fallback
    }

    private fun resolveExtension(ext: String, name: String, url: String): String {
        val cleanExt = ext.trim().trimStart('.').lowercase(Locale.US)
        if (cleanExt.isNotBlank()) return cleanExt
        val fromName = name.substringAfterLast('.', "").trim().lowercase(Locale.US)
        if (fromName.isNotBlank() && fromName.length <= 5) return fromName
        return url.substringBefore('?').substringAfterLast('.', "").trim().lowercase(Locale.US)
    }

    private fun mapXunleiLanguageTag(raw: String): String? {
        val lower = raw.trim().lowercase(Locale.US)
        return when {
            lower.contains("简") || lower.contains("chs") || lower.contains("sc") -> "zh-Hans"
            lower.contains("繁") || lower.contains("cht") || lower.contains("tc") -> "zh-Hant"
            lower.contains("中") || lower.contains("zh") || lower.contains("chi") -> "zh"
            lower.contains("英") || lower.contains("en") -> "en"
            lower.contains("日") || lower.contains("ja") || lower.contains("jp") -> "ja"
            lower.contains("韩") || lower.contains("ko") -> "ko"
            else -> null
        }
    }

    private fun shortHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return with(XunleiCidHasher) { digest.toHexUpper().take(12) }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api-shoulei-ssl.xunlei.com"
        private const val USER_AGENT = "velaDL/1.0 (Android)"
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_SUBTITLE_BYTES = MAX_AUTO_SUBTITLE_BYTES.toInt()
        private val SUPPORTED_DOWNLOAD_EXTS = setOf("srt", "ass", "ssa", "vtt", "zip")

        fun buildDefaultQuery(fileName: String, title: String): String {
            val base = fileName.trim().ifBlank { title.trim() }
            if (base.isBlank()) return ""
            return base.substringBeforeLast('.').ifBlank { base }
        }

        fun buildFallbackQuery(fileName: String, title: String): String? {
            val raw = fileName.ifBlank { title }
            if (raw.isBlank()) return null
            val parsed = ReleaseTitleParser.parse(raw)
            val clean = parsed.cleanTitle?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val season = parsed.season
            val ep = parsed.episode
            return when {
                season != null && ep != null -> "%s S%02dE%02d".format(Locale.US, clean, season, ep)
                else -> clean
            }
        }
    }
}
