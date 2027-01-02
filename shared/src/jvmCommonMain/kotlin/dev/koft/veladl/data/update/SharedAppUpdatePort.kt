package dev.koft.veladl.data.update

import dev.koft.veladl.ui.platform.AppUpdatePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Shared [AppUpdatePort] that forwards release checks from [AppUpdateChecker] and performs
 * multi-source installer downloads with single-pass SHA-256 verification and atomic replacement.
 * Platform callers supply only installer launch, permission settings, and file-name rules.
 */
class SharedAppUpdatePort(
    private val checker: AppUpdateChecker,
    private val okHttpClient: OkHttpClient,
    private val updatesDir: File,
    private val userAgent: String? = null,
    private val urlValidator: (String) -> Boolean = { it.startsWith("https://", ignoreCase = true) },
    private val missingDownloadUrlMessage: String = "当前版本未提供安装包下载直链",
    private val fileNameSanitizer: (release: AppReleaseInfo, firstUrl: String) -> String = ::defaultSanitizeInstallerFileName,
    private val onNoDownloadUrls: ((AppReleaseInfo) -> Unit)? = null,
    private val onLaunchInstaller: (file: File, setState: (AppUpdateInstallState) -> Unit) -> Boolean,
    private val onOpenInstallPermissionSettings: () -> Unit = {},
) : AppUpdatePort {

    override val isChecking: StateFlow<Boolean> = checker.isChecking
    override val availableUpdate: StateFlow<AppReleaseInfo?> = checker.availableUpdate
    override val pendingAutoPrompt: StateFlow<AppReleaseInfo?> = checker.pendingAutoPrompt

    private val _installState = MutableStateFlow<AppUpdateInstallState>(AppUpdateInstallState.Idle)
    override val installState: StateFlow<AppUpdateInstallState> = _installState.asStateFlow()

    override fun onChannelChanged() {
        checker.onChannelChanged()
        _installState.value = AppUpdateInstallState.Idle
    }

    override suspend fun checkManually(): UpdateCheckResult = checker.checkManually()

    override fun dismissAutoPrompt() = checker.dismissAutoPrompt()

    override suspend fun ignoreUpdate(tagName: String) = checker.ignoreUpdate(tagName)

    override suspend fun downloadAndInstall(release: AppReleaseInfo) {
        val urls = collectCandidateUrls(release, urlValidator)
        if (urls.isEmpty()) {
            val fallback = onNoDownloadUrls
            if (fallback != null) {
                fallback(release)
                _installState.value = AppUpdateInstallState.Idle
            } else {
                _installState.value = AppUpdateInstallState.Failed(missingDownloadUrlMessage)
            }
            return
        }
        try {
            val finalFile = downloadFromCandidates(
                okHttpClient = okHttpClient,
                release = release,
                updatesDir = updatesDir,
                urlValidator = urlValidator,
                userAgent = userAgent,
                missingDownloadUrlMessage = missingDownloadUrlMessage,
                fileNameSanitizer = fileNameSanitizer,
                onState = { _installState.value = it },
            )
            launchInstaller(finalFile)
        } catch (e: CancellationException) {
            _installState.value = AppUpdateInstallState.Idle
            throw e
        } catch (e: Exception) {
            _installState.value = AppUpdateInstallState.Failed(
                e.message?.takeIf { it.isNotBlank() } ?: "下载更新失败",
            )
        }
    }

    override fun launchInstaller(apkFile: File) {
        if (!apkFile.isFile) {
            _installState.value = AppUpdateInstallState.Failed("安装包不存在，请重新下载")
            return
        }
        onLaunchInstaller(apkFile) { _installState.value = it }
    }

    override fun openInstallPermissionSettings() = onOpenInstallPermissionSettings()

    override fun resetInstallState() {
        _installState.value = AppUpdateInstallState.Idle
    }

    companion object {
        private const val PROGRESS_STEP_BYTES = 128L * 1024L
        private const val BUFFER_SIZE_BYTES = 32 * 1024

        suspend fun downloadFromCandidates(
            okHttpClient: OkHttpClient,
            release: AppReleaseInfo,
            updatesDir: File,
            urlValidator: (String) -> Boolean = { it.startsWith("https://", ignoreCase = true) },
            userAgent: String? = null,
            missingDownloadUrlMessage: String = "当前版本未提供安装包下载直链",
            fileNameSanitizer: (release: AppReleaseInfo, firstUrl: String) -> String = ::defaultSanitizeInstallerFileName,
            onState: (AppUpdateInstallState) -> Unit,
        ): File {
            val urls = collectCandidateUrls(release, urlValidator)
            if (urls.isEmpty()) {
                throw IOException(missingDownloadUrlMessage)
            }
            val safeName = fileNameSanitizer(release, urls.first())
            updatesDir.mkdirs()
            val finalFile = File(updatesDir, safeName)
            val partFile = File(updatesDir, "$safeName.part")
            val partPath = Path(partFile.path)
            val finalPath = Path(finalFile.path)
            val expectedSha = release.apkSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val errors = mutableListOf<String>()

            return withContext(Dispatchers.IO) {
                for ((index, url) in urls.withIndex()) {
                    val host = url.toHttpUrlOrNull()?.host ?: url
                    onState(
                        AppUpdateInstallState.Downloading(
                            downloadedBytes = 0L,
                            totalBytes = release.apkSizeBytes ?: 0L,
                            sourceHost = host,
                            sourceIndex = index + 1,
                            sourceCount = urls.size,
                        ),
                    )
                    try {
                        val request = Request.Builder()
                            .url(url)
                            .apply {
                                if (!userAgent.isNullOrBlank()) {
                                    header("User-Agent", userAgent)
                                }
                            }
                            .get()
                            .build()
                        okHttpClient.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) {
                                throw IOException("HTTP ${response.code}")
                            }
                            val body = response.body
                            val total = body.contentLength().takeIf { it > 0L } ?: (release.apkSizeBytes ?: 0L)
                            var downloaded = 0L
                            var lastEmitBytes = 0L
                            val buf = ByteArray(BUFFER_SIZE_BYTES)
                            val digest = MessageDigest.getInstance("SHA-256")

                            SystemFileSystem.sink(partPath).buffered().use { sink ->
                                body.byteStream().use { input ->
                                    while (true) {
                                        val read = input.read(buf)
                                        if (read == -1) break
                                        sink.write(buf, 0, read)
                                        digest.update(buf, 0, read)
                                        downloaded += read.toLong()
                                        if (downloaded - lastEmitBytes >= PROGRESS_STEP_BYTES || (total > 0L && downloaded >= total)) {
                                            lastEmitBytes = downloaded
                                            onState(
                                                AppUpdateInstallState.Downloading(
                                                    downloadedBytes = downloaded,
                                                    totalBytes = total,
                                                    sourceHost = host,
                                                    sourceIndex = index + 1,
                                                    sourceCount = urls.size,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }

                            if (expectedSha != null) {
                                onState(AppUpdateInstallState.Verifying)
                                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                                    SystemFileSystem.delete(partPath, mustExist = false)
                                    throw SecurityException("SHA-256 不匹配")
                                }
                            }

                            SystemFileSystem.delete(finalPath, mustExist = false)
                            SystemFileSystem.atomicMove(partPath, finalPath)
                        }
                        return@withContext finalFile
                    } catch (e: CancellationException) {
                        SystemFileSystem.delete(partPath, mustExist = false)
                        throw e
                    } catch (e: Exception) {
                        SystemFileSystem.delete(partPath, mustExist = false)
                        val reason = e.message?.takeIf { it.isNotBlank() } ?: "下载失败"
                        errors += if (urls.size > 1) "$host: $reason" else reason
                    }
                }
                val message = if (errors.size == 1) {
                    "下载失败（${errors.single()}）"
                } else {
                    "所有下载源均失败（${errors.joinToString("；")}）"
                }
                throw IOException(message)
            }
        }

        fun collectCandidateUrls(
            release: AppReleaseInfo,
            urlValidator: (String) -> Boolean = { it.startsWith("https://", ignoreCase = true) },
        ): List<String> = buildList {
            release.apkDownloadUrl?.trim()?.takeIf { it.isNotEmpty() && urlValidator(it) }?.let(::add)
            release.apkMirrorUrls.forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty() && urlValidator(trimmed) && trimmed !in this) {
                    add(trimmed)
                }
            }
        }

        fun defaultSanitizeInstallerFileName(release: AppReleaseInfo, firstUrl: String): String {
            val raw = release.apkFileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: firstUrl.substringAfterLast('/').substringBefore('?').ifBlank { "velaDL-${release.tagName}" }
            return raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("""[^a-zA-Z0-9._\-]"""), "_")
        }

        fun sanitizeApkFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("""[^a-zA-Z0-9._\-]"""), "_")
            return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
        }
    }
}
