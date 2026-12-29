package dev.koft.veladl.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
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

sealed interface AppUpdateInstallState {
    data object Idle : AppUpdateInstallState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val sourceHost: String? = null,
        val sourceIndex: Int = 1,
        val sourceCount: Int = 1,
    ) : AppUpdateInstallState
    data object Verifying : AppUpdateInstallState
    data class NeedsInstallPermission(val apkFile: File) : AppUpdateInstallState
    data class ReadyToInstall(val apkFile: File) : AppUpdateInstallState
    data class Failed(val message: String) : AppUpdateInstallState
}

/**
 * Downloads release APKs into `cacheDir/updates/` using the app's existing [OkHttpClient],
 * tries configured mirror URLs in order on failure, verifies SHA-256 when provided, and hands
 * off to Android's package installer via [FileProvider].
 */
class AppUpdateInstaller(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val urlValidator: (String) -> Boolean = { it.startsWith("https://", ignoreCase = true) },
) {
    private val _state = MutableStateFlow<AppUpdateInstallState>(AppUpdateInstallState.Idle)
    val state: StateFlow<AppUpdateInstallState> = _state.asStateFlow()

    fun reset() {
        _state.value = AppUpdateInstallState.Idle
    }

    suspend fun downloadAndInstall(release: AppReleaseInfo) {
        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME)
        try {
            val finalFile = downloadApkFromCandidates(
                okHttpClient = okHttpClient,
                release = release,
                updatesDir = updatesDir,
                urlValidator = urlValidator,
                onState = { _state.value = it },
            )
            launchInstaller(finalFile)
        } catch (e: CancellationException) {
            _state.value = AppUpdateInstallState.Idle
            throw e
        } catch (e: Exception) {
            _state.value = AppUpdateInstallState.Failed(
                e.message?.takeIf { it.isNotBlank() } ?: "下载更新失败",
            )
        }
    }

    fun launchInstaller(apkFile: File): Boolean {
        if (!apkFile.isFile) {
            _state.value = AppUpdateInstallState.Failed("安装包不存在，请重新下载")
            return false
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = AppUpdateInstallState.NeedsInstallPermission(apkFile)
            return false
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            _state.value = AppUpdateInstallState.ReadyToInstall(apkFile)
            true
        }.getOrElse { err ->
            _state.value = AppUpdateInstallState.Failed(
                err.message?.takeIf { it.isNotBlank() } ?: "无法拉起系统安装器",
            )
            false
        }
    }

    fun openInstallPermissionSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val PROGRESS_STEP_BYTES = 128L * 1024L

        internal suspend fun downloadApkFromCandidates(
            okHttpClient: OkHttpClient,
            release: AppReleaseInfo,
            updatesDir: File,
            urlValidator: (String) -> Boolean = { it.startsWith("https://", ignoreCase = true) },
            onState: (AppUpdateInstallState) -> Unit,
        ): File {
            val urls = collectCandidateUrls(release, urlValidator)
            if (urls.isEmpty()) {
                throw IOException("当前版本未提供 APK 下载直链")
            }
            val rawName = release.apkFileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: "velaDL-${release.tagName}.apk"
            val safeName = sanitizeApkFileName(rawName)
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
                            val buf = ByteArray(16 * 1024)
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

        internal fun collectCandidateUrls(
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

        internal fun sanitizeApkFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("""[^a-zA-Z0-9._\-]"""), "_")
            return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
        }
    }
}
