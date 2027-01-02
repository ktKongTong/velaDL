package dev.koft.veladl.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Android-only installer handoff for [SharedAppUpdatePort]: verifies unknown-source permission,
 * exposes the downloaded APK via [FileProvider], and launches the system package installer.
 */
class AppUpdateInstaller(
    private val context: Context,
) {
    fun launchInstaller(apkFile: File, setState: (AppUpdateInstallState) -> Unit): Boolean {
        if (!apkFile.isFile) {
            setState(AppUpdateInstallState.Failed("安装包不存在，请重新下载"))
            return false
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            setState(AppUpdateInstallState.NeedsInstallPermission(apkFile))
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
            setState(AppUpdateInstallState.ReadyToInstall(apkFile))
            true
        }.getOrElse { err ->
            setState(
                AppUpdateInstallState.Failed(
                    err.message?.takeIf { it.isNotBlank() } ?: "无法拉起系统安装器",
                ),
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
        const val UPDATES_DIR_NAME = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        fun apkFileName(release: AppReleaseInfo, firstUrl: String): String {
            val raw = release.apkFileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: "velaDL-${release.tagName}.apk"
            return SharedAppUpdatePort.sanitizeApkFileName(raw)
        }
    }
}
