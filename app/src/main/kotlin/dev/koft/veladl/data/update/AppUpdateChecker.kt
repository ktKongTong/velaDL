package dev.koft.veladl.data.update

import android.os.Build
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long? = null,
    val apkSha256: String? = null,
    val publishedAt: String? = null,
) {
    val preferredDownloadUrl: String
        get() = apkDownloadUrl?.takeIf { it.startsWith("https://", ignoreCase = true) } ?: htmlUrl
}

sealed interface UpdateCheckResult {
    data object RepoNotConfigured : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

@Serializable
internal data class GithubReleaseAssetDto(
    val name: String = "",
    @SerialName("browser_download_url")
    val browserDownloadUrl: String = "",
    val size: Long = 0L,
    val digest: String? = null,
)

@Serializable
internal data class GithubReleaseDto(
    @SerialName("tag_name")
    val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url")
    val htmlUrl: String = "",
    @SerialName("published_at")
    val publishedAt: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GithubReleaseAssetDto> = emptyList(),
)

private val REPO_SLUG_REGEX = Regex("""^[^/\s]+/[^/\s]+$""")
private val PLACEHOLDER_OWNERS = setOf(
    "owner",
    "your-org",
    "your-username",
    "example",
    "todo",
    "placeholder",
)

internal fun isConfiguredGithubRepo(repo: String): Boolean {
    val trimmed = repo.trim()
    if (!REPO_SLUG_REGEX.matches(trimmed)) return false
    val owner = trimmed.substringBefore('/').lowercase()
    return owner !in PLACEHOLDER_OWNERS
}

private data class ParsedSemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String>,
)

private fun parseSemVer(raw: String): ParsedSemVer? {
    val stripped = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('+')
    if (stripped.isEmpty()) return null
    val core = stripped.substringBefore('-')
    val prePart = stripped.substringAfter('-', missingDelimiterValue = "")
    val coreSegments = core.split('.')
    if (coreSegments.isEmpty() || coreSegments.size > 3) return null
    val numbers = coreSegments.map { segment ->
        segment.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    }
    val preIdentifiers = if (prePart.isEmpty()) {
        emptyList()
    } else {
        prePart.split('.').also { list ->
            if (list.any { it.isEmpty() }) return null
        }
    }
    return ParsedSemVer(
        major = numbers.getOrElse(0) { 0 },
        minor = numbers.getOrElse(1) { 0 },
        patch = numbers.getOrElse(2) { 0 },
        preRelease = preIdentifiers,
    )
}

internal fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
    val remote = parseSemVer(remoteTag) ?: return false
    val current = parseSemVer(currentVersion) ?: return false
    if (remote.major != current.major) return remote.major > current.major
    if (remote.minor != current.minor) return remote.minor > current.minor
    if (remote.patch != current.patch) return remote.patch > current.patch

    val remotePre = remote.preRelease
    val currentPre = current.preRelease
    if (remotePre.isEmpty() && currentPre.isEmpty()) return false
    if (remotePre.isEmpty()) return true
    if (currentPre.isEmpty()) return false

    val minSize = minOf(remotePre.size, currentPre.size)
    for (i in 0 until minSize) {
        val r = remotePre[i]
        val c = currentPre[i]
        if (r == c) continue
        val rNum = r.toLongOrNull()
        val cNum = c.toLongOrNull()
        return when {
            rNum != null && cNum != null -> rNum > cNum
            rNum != null -> false
            cNum != null -> true
            else -> r > c
        }
    }
    return remotePre.size > currentPre.size
}

internal fun selectPreferredApkAsset(
    assets: List<GithubReleaseAssetDto>,
    supportedAbis: List<String>,
): GithubReleaseAssetDto? {
    val apkAssets = assets.filter { asset ->
        asset.name.endsWith(".apk", ignoreCase = true) &&
            asset.browserDownloadUrl.startsWith("https://", ignoreCase = true)
    }
    if (apkAssets.isEmpty()) return null
    for (abi in supportedAbis) {
        val normalized = abi.lowercase()
        val shortHint = when (normalized) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a" -> "arm-v7a"
            else -> normalized
        }
        val matched = apkAssets.firstOrNull { asset ->
            val lowerName = asset.name.lowercase()
            lowerName.contains(normalized) || lowerName.contains(shortHint)
        }
        if (matched != null) return matched
    }
    return apkAssets.first()
}

class AppUpdateChecker(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val repo: String = BuildConfig.GITHUB_UPDATE_REPO,
    private val apiBaseUrl: String = "https://api.github.com",
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val supportedAbisProvider: () -> List<String> = { Build.SUPPORTED_ABIS.toList() },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val autoCheckCooldownMs: Long = DEFAULT_AUTO_CHECK_COOLDOWN_MS,
) {
    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppReleaseInfo?>(null)
    val availableUpdate: StateFlow<AppReleaseInfo?> = _availableUpdate.asStateFlow()

    private val _pendingAutoPrompt = MutableStateFlow<AppReleaseInfo?>(null)
    val pendingAutoPrompt: StateFlow<AppReleaseInfo?> = _pendingAutoPrompt.asStateFlow()

    suspend fun checkManually(): UpdateCheckResult {
        if (!isConfiguredGithubRepo(repo)) return UpdateCheckResult.RepoNotConfigured
        if (!_isChecking.compareAndSet(false, true)) return UpdateCheckResult.UpToDate
        return try {
            val settings = settingsRepository.settings.first()
            fetchLatestRelease(
                savedEtag = settings.lastUpdateEtag,
                savedReleaseJson = settings.cachedLatestReleaseJson,
                ignoredTag = null,
                emitAutoPrompt = false,
            )
        } finally {
            _isChecking.value = false
        }
    }

    suspend fun checkAutomaticallyIfDue(): UpdateCheckResult? {
        if (!isConfiguredGithubRepo(repo)) return null
        val settings = settingsRepository.settings.first()
        if (!settings.autoCheckUpdate) return null
        val now = clockMs()
        if (settings.lastUpdateCheckAtMs > 0L && (now - settings.lastUpdateCheckAtMs) < autoCheckCooldownMs) {
            return null
        }
        if (!_isChecking.compareAndSet(false, true)) return null
        return try {
            fetchLatestRelease(
                savedEtag = settings.lastUpdateEtag,
                savedReleaseJson = settings.cachedLatestReleaseJson,
                ignoredTag = settings.ignoredUpdateTag.takeIf { it.isNotBlank() },
                emitAutoPrompt = true,
            )
        } finally {
            _isChecking.value = false
        }
    }

    fun dismissAutoPrompt() {
        _pendingAutoPrompt.value = null
    }

    suspend fun ignoreUpdate(tagName: String) {
        val normalized = tagName.trim()
        settingsRepository.setIgnoredUpdateTag(normalized)
        if (_pendingAutoPrompt.value?.tagName == normalized) {
            _pendingAutoPrompt.value = null
        }
        if (_availableUpdate.value?.tagName == normalized) {
            _availableUpdate.value = null
        }
    }

    private suspend fun fetchLatestRelease(
        savedEtag: String,
        savedReleaseJson: String,
        ignoredTag: String?,
        emitAutoPrompt: Boolean,
    ): UpdateCheckResult {
        val requestUrl = "${apiBaseUrl.trimEnd('/')}/repos/${repo.trim()}/releases/latest"
        val request = Request.Builder()
            .url(requestUrl)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "velaDL/$currentVersionName")
            .apply {
                if (savedEtag.isNotBlank()) {
                    header("If-None-Match", savedEtag)
                }
            }
            .get()
            .build()

        return try {
            withContext(Dispatchers.IO) {
                okHttpClient.newCall(request).execute().use { response ->
                    val now = clockMs()
                    when (response.code) {
                        304 -> {
                            settingsRepository.saveUpdateCheckCache(
                                checkedAtMs = now,
                                etag = savedEtag,
                                cachedReleaseJson = savedReleaseJson,
                            )
                            val cached = savedReleaseJson.takeIf { it.isNotBlank() }?.let { raw ->
                                runCatching {
                                    json.decodeFromString(AppReleaseInfo.serializer(), raw)
                                }.getOrNull()
                            }
                            applyReleaseCandidate(
                                candidate = cached,
                                ignoredTag = ignoredTag,
                                emitAutoPrompt = emitAutoPrompt,
                            )
                        }

                        200 -> {
                            val body = response.body.string()
                            val dto = runCatching {
                                json.decodeFromString(GithubReleaseDto.serializer(), body)
                            }.getOrNull() ?: return@withContext UpdateCheckResult.Failed("发布信息解析失败")

                            val responseEtag = response.header("ETag").orEmpty().ifBlank { savedEtag }
                            if (dto.draft || dto.prerelease || dto.tagName.isBlank()) {
                                settingsRepository.saveUpdateCheckCache(
                                    checkedAtMs = now,
                                    etag = responseEtag,
                                    cachedReleaseJson = "",
                                )
                                _availableUpdate.value = null
                                return@withContext UpdateCheckResult.UpToDate
                            }

                            val asset = selectPreferredApkAsset(dto.assets, supportedAbisProvider())
                            val assetSha256 = extractAssetSha256(asset)
                                ?: fetchSha256FromChecksumsAsset(dto.assets, asset?.name)
                            val release = AppReleaseInfo(
                                tagName = dto.tagName.trim(),
                                versionName = dto.tagName.trim().removePrefix("v").removePrefix("V"),
                                title = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: dto.tagName.trim(),
                                releaseNotes = dto.body.orEmpty().trim(),
                                htmlUrl = dto.htmlUrl.trim(),
                                apkDownloadUrl = asset?.browserDownloadUrl?.trim()?.takeIf { it.isNotEmpty() },
                                apkFileName = asset?.name?.trim()?.takeIf { it.isNotEmpty() },
                                apkSizeBytes = asset?.size?.takeIf { it > 0L },
                                apkSha256 = assetSha256,
                                publishedAt = dto.publishedAt?.trim()?.takeIf { it.isNotEmpty() },
                            )
                            val encoded = json.encodeToString(AppReleaseInfo.serializer(), release)
                            settingsRepository.saveUpdateCheckCache(
                                checkedAtMs = now,
                                etag = responseEtag,
                                cachedReleaseJson = encoded,
                            )
                            applyReleaseCandidate(
                                candidate = release,
                                ignoredTag = ignoredTag,
                                emitAutoPrompt = emitAutoPrompt,
                            )
                        }

                        404 -> UpdateCheckResult.Failed("暂未找到发布版本")
                        403 -> if (response.header("X-RateLimit-Remaining") == "0") {
                            UpdateCheckResult.Failed("GitHub API 请求频率受限，请稍后再试")
                        } else {
                            UpdateCheckResult.Failed("HTTP 403")
                        }

                        else -> UpdateCheckResult.Failed("HTTP ${response.code}")
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            UpdateCheckResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "网络请求失败")
        } catch (e: Exception) {
            UpdateCheckResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "检查更新失败")
        }
    }

    private fun applyReleaseCandidate(
        candidate: AppReleaseInfo?,
        ignoredTag: String?,
        emitAutoPrompt: Boolean,
    ): UpdateCheckResult {
        if (candidate == null || !isNewerVersion(candidate.tagName, currentVersionName)) {
            _availableUpdate.value = null
            return UpdateCheckResult.UpToDate
        }
        if (ignoredTag != null && candidate.tagName == ignoredTag) {
            _availableUpdate.value = null
            return UpdateCheckResult.UpToDate
        }
        _availableUpdate.value = candidate
        if (emitAutoPrompt) {
            _pendingAutoPrompt.value = candidate
        }
        return UpdateCheckResult.UpdateAvailable(candidate)
    }

    private fun extractAssetSha256(asset: GithubReleaseAssetDto?): String? {
        val raw = asset?.digest?.trim().orEmpty()
        if (!raw.startsWith("sha256:", ignoreCase = true)) return null
        val hex = raw.substringAfter(':').trim().lowercase()
        return hex.takeIf { SHA256_HEX_REGEX.matches(it) }
    }

    private fun fetchSha256FromChecksumsAsset(
        assets: List<GithubReleaseAssetDto>,
        apkName: String?,
    ): String? {
        if (apkName.isNullOrBlank()) return null
        val checksumsAsset = assets.firstOrNull {
            val n = it.name.trim().lowercase()
            n == "sha256sums.txt" || n == "sha256sums"
        } ?: return null
        val url = checksumsAsset.browserDownloadUrl.trim()
        if (!url.startsWith("https://", ignoreCase = true)) return null
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "velaDL/$currentVersionName")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                parseSha256Sums(resp.body.string(), apkName)
            }
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_AUTO_CHECK_COOLDOWN_MS = 12L * 60L * 60L * 1000L
        private val SHA256_HEX_REGEX = Regex("""^[0-9a-f]{64}$""")

        internal fun parseSha256Sums(content: String, targetFileName: String): String? {
            val wanted = targetFileName.trim()
            if (wanted.isEmpty()) return null
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(Regex("""\s+"""), limit = 2)
                if (parts.size != 2) continue
                val hash = parts[0].lowercase()
                val fileName = parts[1].trimStart('*').substringAfterLast('/')
                if (fileName == wanted && SHA256_HEX_REGEX.matches(hash)) {
                    return hash
                }
            }
            return null
        }
    }
}
