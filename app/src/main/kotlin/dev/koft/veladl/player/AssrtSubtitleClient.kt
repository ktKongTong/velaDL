package dev.koft.veladl.player

import dev.koft.veladl.domain.model.MAX_AUTO_SUBTITLE_BYTES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale

data class AssrtConfig(
    val apiToken: String = "",
) {
    val isConfigured: Boolean get() = apiToken.isNotBlank()
}

@Serializable
private data class AssrtApiResponse(
    val status: Int? = -1,
    val errmsg: String? = null,
    val sub: AssrtSubContainer? = null,
)

@Serializable
private data class AssrtSubContainer(
    val subs: List<AssrtSubItemDto>? = null,
)

@Serializable
private data class AssrtSubItemDto(
    val id: Long? = null,
    @SerialName("native_name") val nativeName: String? = null,
    val videoname: String? = null,
    val subtype: String? = null,
    val lang: AssrtLangDto? = null,
    val url: String? = null,
    val filename: String? = null,
    val filelist: List<AssrtFileEntryDto>? = null,
)

@Serializable
private data class AssrtLangDto(
    val desc: String? = null,
)

@Serializable
private data class AssrtFileEntryDto(
    @SerialName("f") val name: String? = null,
    val url: String? = null,
)

/**
 * Client for ASSRT API v1 (`https://api.assrt.net/v1`), authenticated with a user API token.
 */
class AssrtSubtitleClient(
    private val okHttpClient: OkHttpClient,
    json: Json,
    private val tokenProvider: suspend () -> String,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val baseUrl: String = DEFAULT_BASE_URL,
) : SubtitleProvider {

    override val id: OnlineSubtitleProviderId = OnlineSubtitleProviderId.ASSRT

    private val lenientJson = Json(json) {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    override suspend fun search(request: SubtitleSearchRequest): Result<List<OnlineSubtitleCandidate>> = try {
        val token = tokenProvider().trim()
        if (token.isBlank()) {
            error("请先在设置 → 播放 → 字幕中配置 ASSRT API Token")
        }
        val trimmedQuery = request.query.trim()
        val fallback = request.fallbackQuery?.trim()?.takeIf {
            it.length >= MIN_QUERY_LENGTH && !it.equals(trimmedQuery, ignoreCase = true)
        }
        val primaryQuery = when {
            trimmedQuery.length >= MIN_QUERY_LENGTH -> trimmedQuery
            fallback != null -> fallback
            else -> error("ASSRT 搜索词至少需要 $MIN_QUERY_LENGTH 个字符")
        }

        val primary = fetchCandidates(token, primaryQuery)
        if (primary.isNotEmpty() || fallback == null || fallback.equals(primaryQuery, ignoreCase = true)) {
            Result.success(primary)
        } else {
            Result.success(fetchCandidates(token, fallback))
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    override suspend fun downloadToCache(
        candidate: OnlineSubtitleCandidate,
        cacheDir: File,
    ): Result<PlayerSubtitleItem> = try {
        val token = tokenProvider().trim()
        if (token.isBlank()) {
            error("请先在设置 → 播放 → 字幕中配置 ASSRT API Token")
        }
        val subId = candidate.remoteFileId ?: error("无效的 ASSRT 字幕 ID")
        val detailItem = fetchDetail(token, subId)
            ?: error("未获取到 ASSRT 字幕详情")

        val chosenFile = detailItem.filelist.orEmpty().firstOrNull { entry ->
            val name = entry.name.orEmpty()
            !entry.url.isNullOrBlank() && SubtitleSupport.isSupportedTextSubtitle(name)
        }
        val rawUrl = chosenFile?.url?.trim()?.takeIf(String::isNotBlank)
            ?: detailItem.url?.trim()?.takeIf(String::isNotBlank)
            ?: error("未获取到 ASSRT 下载链接")
        val downloadUrl = rawUrl.toHttpUrlOrNull() ?: error("无效的 ASSRT 下载链接")
        require(downloadUrl.scheme == "http" || downloadUrl.scheme == "https") {
            "不支持的字幕链接协议"
        }

        val hintName = chosenFile?.name?.trim()?.takeIf(String::isNotBlank)
            ?: detailItem.filename?.trim()?.takeIf(String::isNotBlank)
            ?: downloadUrl.pathSegments.lastOrNull().orEmpty().ifBlank { "${candidate.name}.${candidate.ext.ifBlank { "srt" }}" }

        val hintExt = hintName.substringAfterLast('.', "").lowercase(Locale.US)
        if (hintExt in UNSUPPORTED_ARCHIVE_EXTS) {
            error("暂不支持 ${hintExt.uppercase(Locale.US)} 压缩包，请换一条字幕")
        }

        // Do not send API token to the temporary file download host.
        val fileReq = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", userAgent)
            .get()
            .build()

        val rawBytes = okHttpClient.executeCancellable(fileReq) { response ->
            if (!response.isSuccessful) {
                error("下载字幕失败：HTTP ${response.code}")
            }
            readBoundedBytes(response.body.byteStream(), MAX_SUBTITLE_BYTES)
        }
        require(rawBytes.isNotEmpty()) { "下载的字幕文件为空" }

        val item = withContext(Dispatchers.IO) {
            val (resolvedName, contentBytes) = if (looksLikeZip(rawBytes) || hintExt == "zip") {
                extractFirstSubtitleFromZip(rawBytes, MAX_SUBTITLE_BYTES)
                    ?: error("压缩包内未找到支持的文本字幕")
            } else {
                val safeExt = hintExt.takeIf { SubtitleSupport.isSupportedTextSubtitle("a.$it") }
                    ?: candidate.ext.lowercase(Locale.US).takeIf { SubtitleSupport.isSupportedTextSubtitle("a.$it") }
                    ?: "srt"
                val fileName = if (SubtitleSupport.isSupportedTextSubtitle(hintName)) {
                    hintName
                } else {
                    "${hintName.substringBeforeLast('.')}.$safeExt"
                }
                fileName to rawBytes
            }

            val utf8Bytes = SubtitleDecoder.normalizeToUtf8(contentBytes)
            cacheDir.mkdirs()
            val outFile = File(cacheDir, "assrt_${subId}_${SubtitleSupport.sanitizeFileName(resolvedName)}")
            outFile.writeBytes(utf8Bytes)

            val langHint = SubtitleSupport.guessSubtitleLanguage(resolvedName)
                ?: candidate.languages.firstOrNull()?.let(::normalizeLanguageTag)

            PlayerSubtitleItem(
                id = candidate.id,
                label = SubtitleSupport.buildSubtitleLabel(resolvedName),
                uri = outFile.toURI().toString(),
                mimeType = SubtitleSupport.guessSubtitleMimeType(resolvedName),
                language = langHint,
                isLocalFile = true,
            )
        }
        Result.success(item)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    suspend fun verifyToken(token: String): Result<String> = try {
        val trimmed = token.trim()
        if (trimmed.isBlank()) {
            error("请输入 ASSRT API Token")
        }
        val base = baseUrl.trimEnd('/').toHttpUrlOrNull() ?: error("无效的 ASSRT 接口地址")
        val url = base.newBuilder()
            .addPathSegments("sub/search")
            .addQueryParameter("q", "matrix")
            .addQueryParameter("cnt", "1")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $trimmed")
            .header("User-Agent", userAgent)
            .get()
            .build()
        val parsed = executeApiRequest(req)
        if ((parsed.status ?: -1) != 0) {
            error(parsed.errmsg?.takeIf(String::isNotBlank) ?: "Token 无效（status ${parsed.status}）")
        }
        Result.success("ASSRT Token 有效")
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private suspend fun fetchCandidates(token: String, query: String): List<OnlineSubtitleCandidate> {
        val base = baseUrl.trimEnd('/').toHttpUrlOrNull() ?: error("无效的 ASSRT 接口地址")
        val url = base.newBuilder()
            .addPathSegments("sub/search")
            .addQueryParameter("q", query)
            .addQueryParameter("cnt", "15")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", userAgent)
            .get()
            .build()

        val parsed = executeApiRequest(req)
        val status = parsed.status ?: -1
        if (status != 0) {
            error(parsed.errmsg?.takeIf(String::isNotBlank) ?: "ASSRT 搜索失败（status $status）")
        }

        val seenIds = HashSet<Long>()
        return parsed.sub?.subs.orEmpty().asSequence()
            .mapNotNull { dto ->
                val subId = dto.id?.takeIf { it > 0L } ?: return@mapNotNull null
                if (!seenIds.add(subId)) return@mapNotNull null
                val videoName = dto.videoname?.trim().orEmpty()
                val nativeName = dto.nativeName?.trim().orEmpty()
                val displayName = videoName.ifBlank { nativeName.ifBlank { "assrt_$subId" } }
                val ext = resolveSubtypeExt(dto.subtype)
                val langs = parseLanguages(dto.lang?.desc)
                val note = if (nativeName.isNotBlank() && !nativeName.equals(displayName, ignoreCase = true)) {
                    nativeName
                } else {
                    ""
                }
                OnlineSubtitleCandidate(
                    id = "online:assrt:$subId",
                    name = displayName,
                    url = "",
                    ext = ext,
                    languages = langs,
                    extraName = note,
                    providerId = OnlineSubtitleProviderId.ASSRT.wireId,
                    remoteFileId = subId,
                )
            }
            .toList()
    }

    private suspend fun fetchDetail(token: String, subId: Long): AssrtSubItemDto? {
        val base = baseUrl.trimEnd('/').toHttpUrlOrNull() ?: error("无效的 ASSRT 接口地址")
        val url = base.newBuilder()
            .addPathSegments("sub/detail")
            .addQueryParameter("id", subId.toString())
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", userAgent)
            .get()
            .build()
        val parsed = executeApiRequest(req)
        if ((parsed.status ?: -1) != 0) {
            error(parsed.errmsg?.takeIf(String::isNotBlank) ?: "获取 ASSRT 字幕详情失败")
        }
        return parsed.sub?.subs?.firstOrNull()
    }

    private suspend fun executeApiRequest(request: Request): AssrtApiResponse {
        val bodyText = okHttpClient.executeCancellable(request) { response ->
            val raw = String(readBoundedBytes(response.body.byteStream(), MAX_RESPONSE_BYTES), Charsets.UTF_8)
            when (response.code) {
                200 -> raw
                401, 403 -> error("ASSRT Token 无效或被拒绝（HTTP ${response.code}）")
                429 -> error("ASSRT 请求过于频繁，请稍后重试")
                else -> error("ASSRT 请求失败：HTTP ${response.code}")
            }
        }
        return lenientJson.decodeFromString<AssrtApiResponse>(bodyText)
    }

    private fun resolveSubtypeExt(subtype: String?): String {
        val lower = subtype?.trim()?.lowercase(Locale.US).orEmpty()
        return when {
            lower.contains("ass") -> "ass"
            lower.contains("ssa") -> "ssa"
            lower.contains("vtt") -> "vtt"
            lower.contains("srt") || lower.contains("subrip") -> "srt"
            else -> "srt"
        }
    }

    private fun parseLanguages(desc: String?): List<String> {
        val raw = desc?.trim().orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(' ', '/', '、', ',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun normalizeLanguageTag(raw: String): String? = when {
        raw.contains("简") -> "zh-Hans"
        raw.contains("繁") -> "zh-Hant"
        raw.contains("中") -> "zh"
        raw.contains("英") -> "en"
        raw.contains("日") -> "ja"
        raw.contains("韩") -> "ko"
        else -> null
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.assrt.net/v1"
        const val DEFAULT_USER_AGENT = "velaDL/1.0 (Android)"
        private const val MIN_QUERY_LENGTH = 3
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_SUBTITLE_BYTES = MAX_AUTO_SUBTITLE_BYTES.toInt()
        private val UNSUPPORTED_ARCHIVE_EXTS = setOf("rar", "7z", "tar", "gz", "bz2")
    }
}
