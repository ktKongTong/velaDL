package dev.koft.veladl.data.update

import dev.koft.veladl.domain.model.UpdateChannel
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
data class GithubReleaseAssetDto(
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

private data class ParsedSemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String>,
    val buildNumber: Int = 0,
)

private fun parseSemVer(raw: String): ParsedSemVer? {
    val trimmed = raw.trim().removePrefix("v").removePrefix("V")
    if (trimmed.isEmpty()) return null
    val buildPart = trimmed.substringAfter('+', missingDelimiterValue = "")
    val stripped = trimmed.substringBefore('+')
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
    val buildNum = buildPart.toIntOrNull()?.takeIf { it >= 0 } ?: 0
    return ParsedSemVer(
        major = numbers.getOrElse(0) { 0 },
        minor = numbers.getOrElse(1) { 0 },
        patch = numbers.getOrElse(2) { 0 },
        preRelease = preIdentifiers,
        buildNumber = buildNum,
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
    if (remotePre.isEmpty() && currentPre.isEmpty()) return remote.buildNumber > current.buildNumber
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
    if (remotePre.size != currentPre.size) return remotePre.size > currentPre.size
    return remote.buildNumber > current.buildNumber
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

fun selectPreferredDesktopAsset(
    assets: List<GithubReleaseAssetDto>,
    osName: String = System.getProperty("os.name").orEmpty(),
    arch: String = System.getProperty("os.arch").orEmpty(),
): GithubReleaseAssetDto? {
    val httpsAssets = assets.filter {
        it.browserDownloadUrl.startsWith("https://", ignoreCase = true)
    }
    if (httpsAssets.isEmpty()) return null
    val lowerOs = osName.lowercase()
    val lowerArch = arch.lowercase()
    val isArm64 = lowerArch == "aarch64" || lowerArch == "arm64"
    val extensions = when {
        "mac" in lowerOs || "darwin" in lowerOs -> listOf(".dmg", ".pkg")
        "win" in lowerOs -> listOf(".msi", ".exe")
        "linux" in lowerOs -> listOf(".deb", ".appimage", ".tar.gz")
        else -> return null
    }
    val archHints = if (isArm64) listOf("arm64", "aarch64") else listOf("x64", "x86_64", "amd64")
    val candidates = httpsAssets.filter { asset ->
        val lowerName = asset.name.lowercase()
        extensions.any { ext -> lowerName.endsWith(ext) }
    }
    if (candidates.isEmpty()) return null
    return candidates.firstOrNull { asset ->
        val lowerName = asset.name.lowercase()
        archHints.any { hint -> lowerName.contains(hint) }
    } ?: candidates.first()
}

class AppUpdateChecker(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val repo: String = DEFAULT_GITHUB_UPDATE_REPO,
    private val apiBaseUrl: String = "https://api.github.com",
    private val webBaseUrl: String = "https://github.com",
    private val releaseMirrorBaseUrls: List<String> = listOf(DEFAULT_RELEASE_R2_BASE_URL),
    private val currentVersionName: String = "0.1.0",
    private val currentReleaseTag: String = "",
    private val supportedAbisProvider: () -> List<String> = { emptyList() },
    private val assetSelector: ((List<GithubReleaseAssetDto>) -> GithubReleaseAssetDto?)? = null,
    private val allowReleaseWithoutAsset: Boolean = false,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val autoCheckCooldownMs: Long = DEFAULT_AUTO_CHECK_COOLDOWN_MS,
) {
    private fun selectAsset(assets: List<GithubReleaseAssetDto>): GithubReleaseAssetDto? =
        if (assetSelector != null) {
            assetSelector.invoke(assets)
        } else {
            selectPreferredApkAsset(assets, supportedAbisProvider())
        }
    private val installedBaseline: String
        get() = currentReleaseTag.trim().ifEmpty { currentVersionName }
    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppReleaseInfo?>(null)
    val availableUpdate: StateFlow<AppReleaseInfo?> = _availableUpdate.asStateFlow()

    private val _pendingAutoPrompt = MutableStateFlow<AppReleaseInfo?>(null)
    val pendingAutoPrompt: StateFlow<AppReleaseInfo?> = _pendingAutoPrompt.asStateFlow()

    suspend fun checkManually(): UpdateCheckResult {
        if (!_isChecking.compareAndSet(false, true)) return UpdateCheckResult.UpToDate
        return try {
            val settings = settingsRepository.settings.first()
            fetchLatestRelease(
                channel = settings.updateChannel,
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
        val settings = settingsRepository.settings.first()
        if (!settings.autoCheckUpdate) return null
        val now = clockMs()
        if (settings.lastUpdateCheckAtMs > 0L && (now - settings.lastUpdateCheckAtMs) < autoCheckCooldownMs) {
            return null
        }
        if (!_isChecking.compareAndSet(false, true)) return null
        return try {
            fetchLatestRelease(
                channel = settings.updateChannel,
                savedEtag = settings.lastUpdateEtag,
                savedReleaseJson = settings.cachedLatestReleaseJson,
                ignoredTag = settings.ignoredUpdateTag.takeIf { it.isNotBlank() },
                emitAutoPrompt = true,
            )
        } finally {
            _isChecking.value = false
        }
    }

    fun onChannelChanged() {
        _availableUpdate.value = null
        _pendingAutoPrompt.value = null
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
        channel: UpdateChannel,
        savedEtag: String,
        savedReleaseJson: String,
        ignoredTag: String?,
        emitAutoPrompt: Boolean,
    ): UpdateCheckResult {
        val base = apiBaseUrl.trimEnd('/')
        val slug = repo.trim()
        val requestUrl = when (channel) {
            UpdateChannel.STABLE -> "$base/repos/$slug/releases/latest"
            UpdateChannel.NIGHTLY -> "$base/repos/$slug/releases?per_page=15"
        }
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
                                channel = channel,
                                ignoredTag = ignoredTag,
                                emitAutoPrompt = emitAutoPrompt,
                            )
                        }

                        200 -> {
                            val body = response.body.string()
                            val dto = when (channel) {
                                UpdateChannel.STABLE -> {
                                    val parsed = runCatching {
                                        json.decodeFromString(GithubReleaseDto.serializer(), body)
                                    }.getOrElse {
                                        return@withContext UpdateCheckResult.Failed("发布信息解析失败")
                                    }
                                    parsed.takeUnless { it.draft || it.prerelease || it.tagName.isBlank() }
                                }
                                UpdateChannel.NIGHTLY -> {
                                    val parsedList = runCatching {
                                        json.decodeFromString<List<GithubReleaseDto>>(body)
                                    }.getOrElse {
                                        return@withContext UpdateCheckResult.Failed("发布信息解析失败")
                                    }
                                    selectNightlyCandidate(parsedList)
                                }
                            }

                            val responseEtag = response.header("ETag").orEmpty().ifBlank { savedEtag }
                            if (dto == null || dto.tagName.isBlank()) {
                                settingsRepository.saveUpdateCheckCache(
                                    checkedAtMs = now,
                                    etag = responseEtag,
                                    cachedReleaseJson = "",
                                )
                                _availableUpdate.value = null
                                return@withContext UpdateCheckResult.UpToDate
                            }

                            val asset = selectAsset(dto.assets)
                            if (asset == null && !allowReleaseWithoutAsset) {
                                // Skip bare tags whose installer asset is still being built/uploaded by CI.
                                settingsRepository.saveUpdateCheckCache(
                                    checkedAtMs = now,
                                    etag = responseEtag,
                                    cachedReleaseJson = "",
                                )
                                _availableUpdate.value = null
                                return@withContext UpdateCheckResult.UpToDate
                            }
                            val assetSha256 = asset?.let {
                                extractAssetSha256(it) ?: fetchSha256FromChecksumsAsset(dto.assets, it.name)
                            }
                            val resolvedTag = dto.tagName.trim()
                            val resolvedFileName = asset?.name?.trim()?.takeIf { it.isNotEmpty() }
                            val githubDownloadUrl = asset?.browserDownloadUrl?.trim()?.takeIf { it.isNotEmpty() }
                            val mirrorUrls = if (resolvedFileName != null) {
                                buildReleaseMirrorUrls(
                                    baseUrls = releaseMirrorBaseUrls,
                                    tagName = resolvedTag,
                                    apkFileName = resolvedFileName,
                                )
                            } else {
                                emptyList()
                            }
                            val orderedDownloadUrls = (mirrorUrls + listOfNotNull(githubDownloadUrl)).distinct()
                            val primaryUrl = orderedDownloadUrls.firstOrNull()
                            val fallbackUrls = orderedDownloadUrls.drop(1)
                            val release = AppReleaseInfo(
                                tagName = resolvedTag,
                                versionName = resolvedTag.removePrefix("v").removePrefix("V"),
                                title = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: resolvedTag,
                                releaseNotes = dto.body.orEmpty().trim(),
                                htmlUrl = dto.htmlUrl.trim(),
                                apkDownloadUrl = primaryUrl,
                                apkMirrorUrls = fallbackUrls,
                                apkFileName = resolvedFileName,
                                apkSizeBytes = asset?.size?.takeIf { it > 0L },
                                apkSha256 = assetSha256,
                                publishedAt = dto.publishedAt?.trim()?.takeIf { it.isNotEmpty() },
                                isPrerelease = dto.prerelease,
                            )
                            val encoded = json.encodeToString(AppReleaseInfo.serializer(), release)
                            settingsRepository.saveUpdateCheckCache(
                                checkedAtMs = now,
                                etag = responseEtag,
                                cachedReleaseJson = encoded,
                            )
                            applyReleaseCandidate(
                                candidate = release,
                                channel = channel,
                                ignoredTag = ignoredTag,
                                emitAutoPrompt = emitAutoPrompt,
                            )
                        }

                        404 -> UpdateCheckResult.Failed("暂未找到发布版本")
                        403 -> {
                            val fallback = fetchFallbackRelease(channel, now, ignoredTag, emitAutoPrompt)
                            if (fallback != null) {
                                fallback
                            } else if (response.header("X-RateLimit-Remaining") == "0") {
                                UpdateCheckResult.Failed("GitHub API 请求频率受限，请稍后再试")
                            } else {
                                UpdateCheckResult.Failed("HTTP 403")
                            }
                        }

                        else -> fetchFallbackRelease(channel, now, ignoredTag, emitAutoPrompt)
                            ?: UpdateCheckResult.Failed("HTTP ${response.code}")
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            fetchFallbackRelease(channel, clockMs(), ignoredTag, emitAutoPrompt)
                ?: UpdateCheckResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "网络请求失败")
        } catch (e: Exception) {
            UpdateCheckResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "检查更新失败")
        }
    }

    /**
     * Quota-free web fallbacks modeled after FlClash:
     * - Stable: follow-redirects disabled on `github.com/<repo>/releases/latest` -> parse `Location` header.
     * - Nightly: parse `github.com/<repo>/releases.atom` feed (does not count against API rate limit).
     */
    private suspend fun fetchFallbackRelease(
        channel: UpdateChannel,
        nowMs: Long,
        ignoredTag: String?,
        emitAutoPrompt: Boolean,
    ): UpdateCheckResult? = withContext(Dispatchers.IO) {
        val webBase = webBaseUrl.trimEnd('/')
        val slug = repo.trim()
        runCatching {
            val tag = when (channel) {
                UpdateChannel.STABLE -> {
                    val noRedirectClient = okHttpClient.newBuilder()
                        .followRedirects(false)
                        .followSslRedirects(false)
                        .build()
                    val req = Request.Builder()
                        .url("$webBase/$slug/releases/latest")
                        .header("User-Agent", "velaDL/$currentVersionName")
                        .get()
                        .build()
                    noRedirectClient.newCall(req).execute().use { resp ->
                        if (resp.code !in 300..399) return@runCatching null
                        extractTagFromReleaseUrl(resp.header("Location").orEmpty())
                    }
                }
                UpdateChannel.NIGHTLY -> {
                    val req = Request.Builder()
                        .url("$webBase/$slug/releases.atom")
                        .header("User-Agent", "velaDL/$currentVersionName")
                        .get()
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@runCatching null
                        parseTagsFromReleasesAtom(resp.body.string()).firstOrNull()
                    }
                }
            }?.takeIf { it.isNotBlank() } ?: return@runCatching null

            val release = AppReleaseInfo(
                tagName = tag,
                versionName = tag.removePrefix("v").removePrefix("V"),
                title = tag,
                releaseNotes = "",
                htmlUrl = "$webBase/$slug/releases/tag/$tag",
                isPrerelease = channel == UpdateChannel.NIGHTLY && parseSemVer(tag)?.preRelease?.isNotEmpty() != false,
            )
            val encoded = json.encodeToString(AppReleaseInfo.serializer(), release)
            settingsRepository.saveUpdateCheckCache(
                checkedAtMs = nowMs,
                etag = "",
                cachedReleaseJson = encoded,
            )
            applyReleaseCandidate(
                candidate = release,
                channel = channel,
                ignoredTag = ignoredTag,
                emitAutoPrompt = emitAutoPrompt,
            )
        }.getOrNull()
    }

    private fun selectNightlyCandidate(releases: List<GithubReleaseDto>): GithubReleaseDto? {
        val valid = releases.filter {
            !it.draft && it.tagName.isNotBlank() && (allowReleaseWithoutAsset || selectAsset(it.assets) != null)
        }
        if (valid.isEmpty()) return null
        // Pick the highest SemVer release regardless of publish order (falling back to list order for non-SemVer tags).
        return valid.reduce { best, candidate ->
            when {
                isNewerVersion(candidate.tagName, best.tagName) -> candidate
                else -> best
            }
        }
    }

    private fun applyReleaseCandidate(
        candidate: AppReleaseInfo?,
        channel: UpdateChannel,
        ignoredTag: String?,
        emitAutoPrompt: Boolean,
    ): UpdateCheckResult {
        if (candidate == null) {
            _availableUpdate.value = null
            return UpdateCheckResult.UpToDate
        }
        val baseline = installedBaseline
        val isNewer = when {
            isNewerVersion(candidate.tagName, baseline) -> true
            channel == UpdateChannel.NIGHTLY && candidate.isPrerelease && parseSemVer(candidate.tagName) == null -> {
                val normalizedCurrent = baseline.removePrefix("v").removePrefix("V")
                val normalizedCandidate = candidate.tagName.trim().removePrefix("v").removePrefix("V")
                !normalizedCandidate.equals(normalizedCurrent, ignoreCase = true)
            }
            else -> false
        }
        if (!isNewer) {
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

    private fun extractAssetSha256(asset: GithubReleaseAssetDto): String? {
        val raw = asset.digest?.trim().orEmpty()
        if (!raw.startsWith("sha256:", ignoreCase = true)) return null
        val hex = raw.substringAfter(':').trim().lowercase()
        return hex.takeIf { SHA256_HEX_REGEX.matches(it) }
    }

    private fun fetchSha256FromChecksumsAsset(
        assets: List<GithubReleaseAssetDto>,
        apkName: String,
    ): String? {
        if (apkName.isBlank()) return null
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
        const val DEFAULT_GITHUB_UPDATE_REPO = "ktKongTong/velaDL"
        const val DEFAULT_RELEASE_R2_BASE_URL = "https://veladl.koft.dev/releases"
        const val DEFAULT_AUTO_CHECK_COOLDOWN_MS = 12L * 60L * 60L * 1000L
        private val SHA256_HEX_REGEX = Regex("""^[0-9a-f]{64}$""")
        private val ATOM_TAG_REGEX = Regex("""<id>[^<]*/releases/tag/([^<]+)</id>|/releases/tag/([^"'\s<>]+)""")

        internal fun extractTagFromReleaseUrl(location: String): String? {
            val clean = location.trim().substringBefore('?').substringBefore('#')
            val marker = "/releases/tag/"
            val idx = clean.indexOf(marker)
            if (idx < 0) return null
            return clean.substring(idx + marker.length).trim('/').takeIf { it.isNotEmpty() }
        }

        internal fun parseTagsFromReleasesAtom(xml: String): List<String> =
            ATOM_TAG_REGEX.findAll(xml)
                .mapNotNull { m ->
                    (m.groupValues[1].ifBlank { m.groupValues[2] })
                        .trim()
                        .takeIf { it.isNotEmpty() }
                }
                .distinct()
                .toList()

        internal fun buildReleaseMirrorUrls(
            baseUrls: List<String>,
            tagName: String,
            apkFileName: String,
        ): List<String> {
            val tag = tagName.trim().trim('/')
            val file = apkFileName.trim().trimStart('/')
            if (tag.isEmpty() || file.isEmpty()) return emptyList()
            return baseUrls.mapNotNull { raw ->
                val base = raw.trim().trimEnd('/')
                if (!base.startsWith("https://", ignoreCase = true)) return@mapNotNull null
                "$base/$tag/$file"
            }.distinct()
        }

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
