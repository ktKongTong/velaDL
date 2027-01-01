package dev.koft.veladl.data.update

import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String? = null,
    val apkMirrorUrls: List<String> = emptyList(),
    val apkFileName: String? = null,
    val apkSizeBytes: Long? = null,
    val apkSha256: String? = null,
    val publishedAt: String? = null,
    val isPrerelease: Boolean = false,
) {
    val apkDownloadUrls: List<String>
        get() = buildList {
            apkDownloadUrl?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }?.let(::add)
            apkMirrorUrls.forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.startsWith("https://", ignoreCase = true) && trimmed !in this) {
                    add(trimmed)
                }
            }
        }

    val preferredDownloadUrl: String
        get() = apkDownloadUrls.firstOrNull() ?: htmlUrl
}

sealed interface UpdateCheckResult {
    data object UpToDate : UpdateCheckResult
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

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
