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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

sealed interface AppUpdateInstallState {
    data object Idle : AppUpdateInstallState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : AppUpdateInstallState
    data object Verifying : AppUpdateInstallState
    data class NeedsInstallPermission(val apkFile: File) : AppUpdateInstallState
    data class ReadyToInstall(val apkFile: File) : AppUpdateInstallState
    data class Failed(val message: String) : AppUpdateInstallState
}

/**
 * Downloads release APKs into `cacheDir/updates/` using the app's existing [OkHttpClient],
 * verifies SHA-256 when provided, and hands off to Android's package installer via [FileProvider].
 */
class AppUpdateInstaller(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
) {
    private val _state = MutableStateFlow<AppUpdateInstallState>(AppUpdateInstallState.Idle)
    val state: StateFlow<AppUpdateInstallState> = _state.asStateFlow()

    fun reset() {
        _state.value = AppUpdateInstallState.Idle
    }

    suspend fun downloadAndInstall(release: AppReleaseInfo) {
        val url = release.apkDownloadUrl?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
        if (url == null) {
            _state.value = AppUpdateInstallState.Failed("当前版本未提供 APK 下载直链")
            return
        }
        val rawName = release.apkFileName?.trim()?.takeIf { it.isNotEmpty() }
            ?: "velaDL-${release.tagName}.apk"
        val safeName = sanitizeApkFileName(rawName)
        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        val finalFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")

        _state.value = AppUpdateInstallState.Downloading(0L, release.apkSizeBytes ?: 0L)

        try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下载失败（HTTP ${response.code}）")
                    }
                    val body = response.body
                    val total = body.contentLength().takeIf { it > 0L } ?: (release.apkSizeBytes ?: 0L)
                    var downloaded = 0L
                    var lastEmitBytes = 0L
                    val buf = ByteArray(16 * 1024)
                    val digest = MessageDigest.getInstance("SHA-256")

                    val partPath = Path(partFile.path)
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
                                    _state.value = AppUpdateInstallState.Downloading(downloaded, total)
                                }
                            }
                        }
                    }

                    val expectedSha = release.apkSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                    if (expectedSha != null) {
                        _state.value = AppUpdateInstallState.Verifying
                        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                            SystemFileSystem.delete(partPath, mustExist = false)
                            throw SecurityException("APK 校验失败（SHA-256 不匹配）")
                        }
                    }

                    val finalPath = Path(finalFile.path)
                    SystemFileSystem.delete(finalPath, mustExist = false)
                    SystemFileSystem.atomicMove(partPath, finalPath)
                }
            }
            launchInstaller(finalFile)
        } catch (e: CancellationException) {
            SystemFileSystem.delete(Path(partFile.path), mustExist = false)
            _state.value = AppUpdateInstallState.Idle
            throw e
        } catch (e: Exception) {
            SystemFileSystem.delete(Path(partFile.path), mustExist = false)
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

        internal fun sanitizeApkFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("""[^a-zA-Z0-9._\-]"""), "_")
            return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
        }
    }
}
