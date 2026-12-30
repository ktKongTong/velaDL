package dev.koft.veladl.player

import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.MAX_AUTO_SUBTITLE_BYTES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

enum class OpenSubtitlesAuthMode(
    val wireValue: String,
    val label: String,
) {
    API_KEY("api_key", "仅 API Key"),
    ACCOUNT("account", "API Key + 账号"),
    ;

    companion object {
        fun resolve(raw: String?, username: String, password: String): OpenSubtitlesAuthMode = when (raw?.trim()?.lowercase()) {
            API_KEY.wireValue -> API_KEY
            ACCOUNT.wireValue -> ACCOUNT
            else -> if (username.isNotBlank() && password.isNotBlank()) ACCOUNT else API_KEY
        }
    }
}

data class OpenSubtitlesConfig(
    val authMode: OpenSubtitlesAuthMode = OpenSubtitlesAuthMode.API_KEY,
    val apiKey: String = "",
    val username: String = "",
    val password: String = "",
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank()
    val hasAccount: Boolean
        get() = authMode == OpenSubtitlesAuthMode.ACCOUNT &&
            username.isNotBlank() &&
            password.isNotBlank()

    internal fun fingerprint(): String = "${authMode.wireValue}\u0000$apiKey\u0000$username\u0000$password"
}

/**
 * Computes the official OpenSubtitles 64-bit `moviehash`:
 * unsigned sum of `fileSize`, first 64 KB (little-endian uint64s), and last 64 KB (little-endian uint64s).
 */
object OpenSubtitlesMovieHasher {
    const val HASH_CHUNK_BYTES = 65_536
    const val MIN_HASH_FILE_BYTES = HASH_CHUNK_BYTES * 2L

    fun computeHash(fileSize: Long, head: ByteArray, tail: ByteArray): String? {
        if (fileSize < MIN_HASH_FILE_BYTES) return null
        if (head.size < HASH_CHUNK_BYTES || tail.size < HASH_CHUNK_BYTES) return null
        var hash = fileSize
        hash += sumLittleEndianLongs(head)
        hash += sumLittleEndianLongs(tail)
        return "%016x".format(Locale.US, hash)
    }

    fun computeHashFromFile(file: File): Pair<String, Long>? {
        if (!file.isFile || !file.canRead()) return null
        val size = file.length()
        if (size < MIN_HASH_FILE_BYTES) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(HASH_CHUNK_BYTES)
                val tail = ByteArray(HASH_CHUNK_BYTES)
                raf.seek(0L)
                raf.readFully(head)
                raf.seek(size - HASH_CHUNK_BYTES)
                raf.readFully(tail)
                val hash = computeHash(size, head, tail) ?: return null
                hash to size
            }
        }.getOrNull()
    }

    private fun sumLittleEndianLongs(bytes: ByteArray): Long {
        val buf = ByteBuffer.wrap(bytes, 0, HASH_CHUNK_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0L
        val count = HASH_CHUNK_BYTES / 8
        repeat(count) {
            sum += buf.long
        }
        return sum
    }
}

@Serializable
private data class OpenSubtitlesLoginRequest(
    val username: String,
    val password: String,
)

@Serializable
private data class OpenSubtitlesLoginResponse(
    val token: String? = null,
    @SerialName("base_url") val baseUrl: String? = null,
    val message: String? = null,
    val user: OpenSubtitlesUserDto? = null,
)

@Serializable
private data class OpenSubtitlesUserDto(
    @SerialName("allowed_downloads") val allowedDownloads: Int? = null,
    val level: String? = null,
    val vip: Boolean? = null,
)

@Serializable
private data class OpenSubtitlesSearchResponse(
    val data: List<OpenSubtitlesSubtitleItemDto>? = null,
    val message: String? = null,
)

@Serializable
private data class OpenSubtitlesSubtitleItemDto(
    val id: String? = null,
    val attributes: OpenSubtitlesSubtitleAttributesDto? = null,
)

@Serializable
private data class OpenSubtitlesSubtitleAttributesDto(
    val language: String? = null,
    @SerialName("download_count") val downloadCount: Int? = null,
    val ratings: Double? = null,
    val votes: Int? = null,
    val release: String? = null,
    @SerialName("hearing_impaired") val hearingImpaired: Boolean? = null,
    @SerialName("machine_translated") val machineTranslated: Boolean? = null,
    @SerialName("ai_translated") val aiTranslated: Boolean? = null,
    @SerialName("moviehash_match") val movieHashMatch: Boolean? = null,
    val uploader: OpenSubtitlesUploaderDto? = null,
    val files: List<OpenSubtitlesFileDto>? = null,
)

@Serializable
private data class OpenSubtitlesUploaderDto(
    val name: String? = null,
)

@Serializable
private data class OpenSubtitlesFileDto(
    @SerialName("file_id") val fileId: Long? = null,
    @SerialName("file_name") val fileName: String? = null,
)

@Serializable
private data class OpenSubtitlesDownloadRequest(
    @SerialName("file_id") val fileId: Long,
)

@Serializable
private data class OpenSubtitlesDownloadResponse(
    val link: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    val remaining: Int? = null,
    @SerialName("reset_time") val resetTime: String? = null,
    val message: String? = null,
)

/**
 * OpenSubtitles REST API v1 client supporting anonymous `Api-Key` access and optional
 * username/password JWT authentication (`/login` + automatic VIP `base_url` routing).
 */
class OpenSubtitlesClient(
    private val okHttpClient: OkHttpClient,
    json: Json,
    private val configProvider: suspend () -> OpenSubtitlesConfig,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val baseUrlOverride: String? = null,
) : SubtitleProvider {

    override val id: OnlineSubtitleProviderId = OnlineSubtitleProviderId.OPENSUBTITLES

    private val lenientJson = Json(json) {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private data class SessionState(
        val configFingerprint: String,
        val token: String,
        val baseUrl: String,
    )

    private val sessionMutex = Mutex()
    private var cachedSession: SessionState? = null

    override suspend fun search(request: SubtitleSearchRequest): Result<List<OnlineSubtitleCandidate>> = try {
        val config = configProvider()
        if (!config.isConfigured) {
            error("请先在设置 → 播放 → 字幕中配置 OpenSubtitles API Key")
        }
        val trimmedQuery = request.query.trim()
        val validHash = request.movieHash?.trim()?.lowercase(Locale.US)
            ?.takeIf { HASH_HEX_REGEX.matches(it) }
        require(trimmedQuery.isNotBlank() || validHash != null) { "请输入字幕搜索关键词" }

        val langs = request.languages.ifEmpty { DEFAULT_LANGUAGES }
        val parsed = ReleaseTitleParser.parse(request.fileName.ifBlank { trimmedQuery })
        val useEpisodeFilters = request.fileName.isNotBlank() &&
            trimmedQuery.equals(
                XunleiSubtitleClient.buildDefaultQuery(request.fileName, ""),
                ignoreCase = true,
            )
        val season = if (useEpisodeFilters) parsed.season else null
        val episode = if (useEpisodeFilters) parsed.episode?.toIntOrNull() else null
        val cleanTitle = parsed.cleanTitle?.trim()?.takeIf(String::isNotBlank)
        val primaryQuery = if (useEpisodeFilters && cleanTitle != null) {
            cleanTitle
        } else {
            trimmedQuery
        }

        val session = ensureSession(config, forceRefresh = false)
        val primary = fetchCandidatesWithAuthRetry(
            config = config,
            initialSession = session,
            query = primaryQuery,
            movieHash = validHash,
            seasonNumber = season,
            episodeNumber = episode,
            languages = langs,
        )
        if (primary.isNotEmpty()) {
            Result.success(primary)
        } else {
            val fallback = request.fallbackQuery?.trim()?.takeIf {
                it.isNotBlank() && !it.equals(primaryQuery, ignoreCase = true)
            }
            if (fallback != null) {
                val refreshed = ensureSession(config, forceRefresh = false)
                Result.success(
                    fetchCandidatesWithAuthRetry(
                        config = config,
                        initialSession = refreshed,
                        query = fallback,
                        movieHash = validHash,
                        seasonNumber = null,
                        episodeNumber = null,
                        languages = langs,
                    ),
                )
            } else {
                Result.success(emptyList())
            }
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
        val config = configProvider()
        if (!config.isConfigured) {
            error("请先在设置 → 播放 → 字幕中配置 OpenSubtitles API Key")
        }
        val fileId = candidate.remoteFileId
            ?: error("无效的 OpenSubtitles 字幕 ID")

        val session = ensureSession(config, forceRefresh = false)
        val downloadResp = requestDownloadLinkWithAuthRetry(config, session, fileId)
        val downloadUrl = downloadResp.link?.trim()?.toHttpUrlOrNull()
            ?: error(downloadResp.message?.takeIf(String::isNotBlank) ?: "未获取到字幕下载链接")
        require(downloadUrl.scheme == "http" || downloadUrl.scheme == "https") {
            "不支持的字幕链接协议"
        }

        // Plain GET to the temporary signed link (do not leak API key/JWT to storage CDN).
        val fileRequest = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", userAgent)
            .get()
            .build()

        val rawBytes = okHttpClient.executeCancellable(fileRequest) { response ->
            if (!response.isSuccessful) {
                error("下载字幕失败：HTTP ${response.code}")
            }
            readBoundedBytes(response.body.byteStream(), MAX_SUBTITLE_BYTES)
        }
        require(rawBytes.isNotEmpty()) { "下载的字幕文件为空" }

        val item = withContext(Dispatchers.IO) {
            val resolvedName = downloadResp.fileName?.trim()?.takeIf(String::isNotBlank)
                ?: candidate.name.ifBlank { "opensubtitles_$fileId.${candidate.ext.ifBlank { "srt" }}" }
            val safeName = if (SubtitleSupport.isSupportedTextSubtitle(resolvedName)) {
                resolvedName
            } else {
                val ext = candidate.ext.trim().trimStart('.').lowercase(Locale.US)
                    .takeIf { SubtitleSupport.isSupportedTextSubtitle("a.$it") }
                    ?: "srt"
                "${resolvedName.substringBeforeLast('.')}.$ext"
            }
            val utf8Bytes = SubtitleDecoder.normalizeToUtf8(rawBytes)
            cacheDir.mkdirs()
            val outFile = File(cacheDir, "os_${fileId}_${SubtitleSupport.sanitizeFileName(safeName)}")
            outFile.writeBytes(utf8Bytes)

            val langHint = SubtitleSupport.guessSubtitleLanguage(safeName)
                ?: candidate.languages.firstOrNull()?.let(::normalizeLanguageTag)

            PlayerSubtitleItem(
                id = candidate.id,
                label = SubtitleSupport.buildSubtitleLabel(safeName),
                uri = outFile.toURI().toString(),
                mimeType = SubtitleSupport.guessSubtitleMimeType(safeName),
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

    suspend fun verifyConfig(config: OpenSubtitlesConfig): Result<String> = try {
        if (!config.isConfigured) {
            error("请输入 OpenSubtitles API Key")
        }
        if (config.authMode == OpenSubtitlesAuthMode.ACCOUNT) {
            if (config.username.isBlank() || config.password.isBlank()) {
                error("请填写 OpenSubtitles 用户名和密码，或切换为「仅 API Key」")
            }
            val resp = performLogin(config)
            val tier = if (resp.user?.vip == true) "VIP" else resp.user?.level?.takeIf(String::isNotBlank) ?: "普通账号"
            val quota = resp.user?.allowedDownloads?.let { " · 今日额度 $it" }.orEmpty()
            Result.success("登录成功（$tier$quota）")
        } else {
            val base = effectiveDefaultBaseUrl().toHttpUrlOrNull()
                ?: error("无效的 OpenSubtitles 接口地址")
            val url = base.newBuilder()
                .addPathSegments("infos/formats")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("Api-Key", config.apiKey.trim())
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .get()
                .build()
            okHttpClient.executeCancellable(req) { response ->
                when (response.code) {
                    200 -> Unit
                    401, 403 -> error("API Key 无效或被拒绝（HTTP ${response.code}）")
                    else -> error("连接失败：HTTP ${response.code}")
                }
            }
            Result.success("API Key 有效（匿名模式）")
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private suspend fun fetchCandidatesWithAuthRetry(
        config: OpenSubtitlesConfig,
        initialSession: SessionState?,
        query: String,
        movieHash: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        languages: List<String>,
    ): List<OnlineSubtitleCandidate> {
        return try {
            fetchCandidates(
                config = config,
                session = initialSession,
                query = query,
                movieHash = movieHash,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                languages = languages,
            )
        } catch (unauth: UnauthorizedException) {
            if (!config.hasAccount) throw unauth
            val refreshed = ensureSession(config, forceRefresh = true)
            fetchCandidates(
                config = config,
                session = refreshed,
                query = query,
                movieHash = movieHash,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                languages = languages,
            )
        }
    }

    private suspend fun fetchCandidates(
        config: OpenSubtitlesConfig,
        session: SessionState?,
        query: String,
        movieHash: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        languages: List<String>,
    ): List<OnlineSubtitleCandidate> {
        val baseRaw = session?.baseUrl ?: effectiveDefaultBaseUrl()
        val base = baseRaw.trimEnd('/').toHttpUrlOrNull()
            ?: error("无效的 OpenSubtitles 服务地址")
        val urlBuilder = base.newBuilder()
            .addPathSegments("subtitles")
        if (movieHash != null) {
            urlBuilder.addQueryParameter("moviehash", movieHash)
        }
        if (query.isNotBlank()) {
            urlBuilder.addQueryParameter("query", query)
        }
        if (seasonNumber != null && seasonNumber > 0) {
            urlBuilder.addQueryParameter("season_number", seasonNumber.toString())
        }
        if (episodeNumber != null && episodeNumber > 0) {
            urlBuilder.addQueryParameter("episode_number", episodeNumber.toString())
        }
        if (languages.isNotEmpty()) {
            urlBuilder.addQueryParameter("languages", languages.joinToString(","))
        }

        val reqBuilder = Request.Builder()
            .url(urlBuilder.build())
            .header("Api-Key", config.apiKey.trim())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
        if (!session?.token.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer ${session.token}")
        }

        val bodyText = okHttpClient.executeCancellable(reqBuilder.build()) { response ->
            val raw = String(readBoundedBytes(response.body.byteStream(), MAX_RESPONSE_BYTES), Charsets.UTF_8)
            when (response.code) {
                200 -> raw
                401 -> throw UnauthorizedException("OpenSubtitles 鉴权失败，请检查 API Key 或账号")
                403 -> error("OpenSubtitles 拒绝访问（HTTP 403）")
                429 -> error("OpenSubtitles 请求过于频繁，请稍后重试")
                else -> error("OpenSubtitles 搜索失败：HTTP ${response.code}")
            }
        }

        val parsed = lenientJson.decodeFromString<OpenSubtitlesSearchResponse>(bodyText)
        val seenFileIds = HashSet<Long>()
        return parsed.data.orEmpty().asSequence()
            .mapNotNull { dto ->
                val attr = dto.attributes ?: return@mapNotNull null
                val primaryFile = attr.files.orEmpty().firstOrNull { (it.fileId ?: 0L) > 0L }
                    ?: return@mapNotNull null
                val fileId = primaryFile.fileId ?: return@mapNotNull null
                if (!seenFileIds.add(fileId)) return@mapNotNull null

                val fileName = primaryFile.fileName?.trim().orEmpty()
                val release = attr.release?.trim().orEmpty()
                val ext = fileName.substringAfterLast('.', "")
                    .trim()
                    .lowercase(Locale.US)
                    .takeIf { it.isNotBlank() && it.length <= 5 }
                    ?: "srt"
                if (ext !in SUPPORTED_EXTS) return@mapNotNull null

                val displayName = release.ifBlank { fileName.ifBlank { "subtitle_$fileId.$ext" } }
                val langCode = attr.language?.trim().orEmpty()
                val langDisplay = formatLanguageDisplay(langCode)

                OnlineSubtitleCandidate(
                    id = "online:os:$fileId",
                    name = displayName,
                    url = "",
                    ext = ext,
                    languages = listOfNotNull(langDisplay.takeIf(String::isNotBlank)),
                    score = attr.ratings?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                    providerId = OnlineSubtitleProviderId.OPENSUBTITLES.wireId,
                    remoteFileId = fileId,
                    downloadCount = attr.downloadCount?.coerceAtLeast(0) ?: 0,
                    uploader = attr.uploader?.name?.trim().orEmpty(),
                    releaseName = release,
                    hearingImpaired = attr.hearingImpaired == true,
                    machineTranslated = attr.machineTranslated == true,
                    aiTranslated = attr.aiTranslated == true,
                    isHashMatched = attr.movieHashMatch == true,
                )
            }
            .sortedWith(
                compareByDescending<OnlineSubtitleCandidate> { it.isHashMatched }
                    .thenByDescending { languagePriority(it.languages) }
                    .thenByDescending { it.downloadCount }
                    .thenByDescending { it.score },
            )
            .toList()
    }

    private suspend fun requestDownloadLinkWithAuthRetry(
        config: OpenSubtitlesConfig,
        initialSession: SessionState?,
        fileId: Long,
    ): OpenSubtitlesDownloadResponse {
        return try {
            requestDownloadLink(config, initialSession, fileId)
        } catch (unauth: UnauthorizedException) {
            if (!config.hasAccount) throw unauth
            val refreshed = ensureSession(config, forceRefresh = true)
            requestDownloadLink(config, refreshed, fileId)
        }
    }

    private suspend fun requestDownloadLink(
        config: OpenSubtitlesConfig,
        session: SessionState?,
        fileId: Long,
    ): OpenSubtitlesDownloadResponse {
        val baseRaw = session?.baseUrl ?: effectiveDefaultBaseUrl()
        val base = baseRaw.trimEnd('/').toHttpUrlOrNull()
            ?: error("无效的 OpenSubtitles 服务地址")
        val url = base.newBuilder()
            .addPathSegments("download")
            .build()
        val payload = lenientJson.encodeToString(
            OpenSubtitlesDownloadRequest.serializer(),
            OpenSubtitlesDownloadRequest(fileId = fileId),
        )
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Api-Key", config.apiKey.trim())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        if (!session?.token.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer ${session.token}")
        }

        val responsePair = okHttpClient.executeCancellable(reqBuilder.build()) { response ->
            val raw = String(readBoundedBytes(response.body.byteStream(), MAX_RESPONSE_BYTES), Charsets.UTF_8)
            response.code to raw
        }
        val (code, bodyText) = responsePair
        val parsed = runCatching {
            lenientJson.decodeFromString<OpenSubtitlesDownloadResponse>(bodyText)
        }.getOrNull()

        return when (code) {
            200 -> parsed ?: error("OpenSubtitles 返回数据异常")
            401 -> throw UnauthorizedException("OpenSubtitles 鉴权失败，请检查 API Key 或账号")
            406 -> {
                val resetSuffix = parsed?.resetTime?.takeIf(String::isNotBlank)?.let { "（重置：$it）" }.orEmpty()
                val hint = if (!config.hasAccount) "，可配置账号提升额度" else ""
                error("OpenSubtitles 今日下载配额已用完$resetSuffix$hint")
            }
            429 -> error("OpenSubtitles 请求过于频繁，请稍后重试")
            else -> error(parsed?.message?.takeIf(String::isNotBlank) ?: "获取下载链接失败：HTTP $code")
        }
    }

    private suspend fun ensureSession(
        config: OpenSubtitlesConfig,
        forceRefresh: Boolean,
    ): SessionState? = sessionMutex.withLock {
        if (!config.hasAccount) {
            cachedSession = null
            return@withLock null
        }
        val fp = config.fingerprint()
        val existing = cachedSession
        if (!forceRefresh && existing != null && existing.configFingerprint == fp) {
            return@withLock existing
        }
        val resp = performLogin(config)
        val token = resp.token?.takeIf(String::isNotBlank)
            ?: error(resp.message?.takeIf(String::isNotBlank) ?: "OpenSubtitles 登录失败")
        val resolvedBase = resolveBaseUrl(resp.baseUrl)
        val next = SessionState(
            configFingerprint = fp,
            token = token,
            baseUrl = resolvedBase,
        )
        cachedSession = next
        next
    }

    private suspend fun performLogin(config: OpenSubtitlesConfig): OpenSubtitlesLoginResponse {
        val base = effectiveDefaultBaseUrl().trimEnd('/').toHttpUrlOrNull()
            ?: error("无效的 OpenSubtitles 服务地址")
        val url = base.newBuilder()
            .addPathSegments("login")
            .build()
        val payload = lenientJson.encodeToString(
            OpenSubtitlesLoginRequest.serializer(),
            OpenSubtitlesLoginRequest(
                username = config.username.trim(),
                password = config.password,
            ),
        )
        val req = Request.Builder()
            .url(url)
            .header("Api-Key", config.apiKey.trim())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (code, bodyText) = okHttpClient.executeCancellable(req) { response ->
            val raw = String(readBoundedBytes(response.body.byteStream(), MAX_RESPONSE_BYTES), Charsets.UTF_8)
            response.code to raw
        }
        val parsed = runCatching {
            lenientJson.decodeFromString<OpenSubtitlesLoginResponse>(bodyText)
        }.getOrNull()
        if (code != 200) {
            val detail = parsed?.message?.takeIf(String::isNotBlank) ?: "HTTP $code"
            error("OpenSubtitles 登录失败：$detail")
        }
        return parsed ?: error("OpenSubtitles 登录响应异常")
    }

    private fun effectiveDefaultBaseUrl(): String =
        baseUrlOverride?.trimEnd('/')?.takeIf(String::isNotBlank) ?: DEFAULT_BASE_URL

    private fun resolveBaseUrl(returnedHostOrUrl: String?): String {
        val override = baseUrlOverride?.trimEnd('/')?.takeIf(String::isNotBlank)
        if (override != null) return override
        val raw = returnedHostOrUrl?.trim()?.trimEnd('/').orEmpty()
        if (raw.isBlank()) return DEFAULT_BASE_URL
        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> {
                if (raw.contains("/api/")) raw else "$raw/api/v1"
            }
            else -> "https://$raw/api/v1"
        }
    }

    private class UnauthorizedException(message: String) : IllegalStateException(message)

    companion object {
        const val DEFAULT_BASE_URL = "https://api.opensubtitles.com/api/v1"
        const val DEFAULT_USER_AGENT = "velaDL v0.1.9"
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_SUBTITLE_BYTES = MAX_AUTO_SUBTITLE_BYTES.toInt()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HASH_HEX_REGEX = Regex("^[0-9a-f]{16}$")
        private val DEFAULT_LANGUAGES = listOf("zh-cn", "zh-tw", "ze", "en")
        private val SUPPORTED_EXTS = setOf("srt", "ass", "ssa", "vtt")

        internal fun formatLanguageDisplay(code: String): String = when (code.trim().lowercase(Locale.US)) {
            "zh-cn", "zh-hans" -> "简体中文"
            "zh-tw", "zh-hant", "zh-hk" -> "繁体中文"
            "zh-ca" -> "粤语"
            "ze" -> "中英双语"
            "zh" -> "中文"
            "en" -> "英语"
            "ja" -> "日语"
            "ko" -> "韩语"
            "fr" -> "法语"
            "de" -> "德语"
            "es" -> "西班牙语"
            "ru" -> "俄语"
            else -> code.trim().uppercase(Locale.US)
        }

        private fun normalizeLanguageTag(display: String): String? = when (display) {
            "简体中文" -> "zh-Hans"
            "繁体中文", "粤语" -> "zh-Hant"
            "中英双语", "中文" -> "zh"
            "英语" -> "en"
            "日语" -> "ja"
            "韩语" -> "ko"
            else -> null
        }

        private fun languagePriority(languages: List<String>): Int = when {
            languages.any { it == "简体中文" || it == "中英双语" } -> 3
            languages.any { it == "繁体中文" || it == "中文" || it == "粤语" } -> 2
            languages.any { it == "英语" } -> 1
            else -> 0
        }
    }
}
