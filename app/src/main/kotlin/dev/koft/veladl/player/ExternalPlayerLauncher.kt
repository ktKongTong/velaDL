package dev.koft.veladl.player

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.koft.veladl.domain.model.guessVideoMimeType
import dev.koft.veladl.domain.model.isVideoFileName
import java.io.File

data class InstalledVideoPlayer(
    val packageName: String,
    val label: String,
)

sealed interface PlayerLaunchResult {
    data object Launched : PlayerLaunchResult
    data class NotFound(val message: String = "未找到可用的外置播放器") : PlayerLaunchResult
}

object ExternalPlayerLauncher {

    fun listInstalledVideoPlayers(context: Context): List<InstalledVideoPlayer> {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("http://127.0.0.1/probe.mp4"), "video/mp4")
        }
        val selfPkg = context.packageName
        return runCatching {
            pm.queryIntentActivities(probe, 0)
                .asSequence()
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    if (pkg == selfPkg) return@mapNotNull null
                    val label = runCatching { info.loadLabel(pm).toString() }
                        .getOrDefault(pkg)
                        .ifBlank { pkg }
                    InstalledVideoPlayer(packageName = pkg, label = label)
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .toList()
        }.getOrDefault(emptyList())
    }

    fun launchStream(
        context: Context,
        streamUrl: String,
        fileName: String,
        preferredPackage: String,
    ): PlayerLaunchResult {
        val mimeType = guessVideoMimeType(fileName)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(streamUrl), mimeType)
            putExtra("title", fileName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return dispatchViewIntent(
            context = context,
            viewIntent = viewIntent,
            preferredPackage = preferredPackage,
            chooserTitle = "选择外置播放器",
            grantContentUri = null,
        )
    }

    /**
     * Opens an already-downloaded local file directly via Android [FileProvider] content URI
     * instead of routing through the local HTTP stream server.
     */
    fun launchFile(
        context: Context,
        file: File,
        fileName: String,
        preferredPackage: String,
    ): PlayerLaunchResult {
        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrElse {
            return PlayerLaunchResult.NotFound("无法访问本地文件")
        }
        val mimeType = resolveLocalOpenMimeType(fileName.ifBlank { file.name })
        val effectivePreferred = if (isVideoFileName(fileName.ifBlank { file.name })) {
            preferredPackage
        } else {
            ""
        }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType)
            putExtra("title", fileName)
            clipData = ClipData.newRawUri(fileName, contentUri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooserTitle = if (isVideoFileName(fileName.ifBlank { file.name })) {
            "选择外置播放器"
        } else {
            "选择打开方式"
        }
        return dispatchViewIntent(
            context = context,
            viewIntent = viewIntent,
            preferredPackage = effectivePreferred,
            chooserTitle = chooserTitle,
            grantContentUri = contentUri,
        )
    }

    private fun dispatchViewIntent(
        context: Context,
        viewIntent: Intent,
        preferredPackage: String,
        chooserTitle: String,
        grantContentUri: Uri?,
    ): PlayerLaunchResult {
        val pm = context.packageManager
        if (preferredPackage.isNotBlank()) {
            val directIntent = Intent(viewIntent).setPackage(preferredPackage)
            if (directIntent.resolveActivity(pm) != null) {
                if (grantContentUri != null) {
                    try {
                        context.grantUriPermission(
                            preferredPackage,
                            grantContentUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    } catch (_: Throwable) {
                        // Ignore package permission grant failures before fallback
                    }
                }
                val launched = runCatching {
                    context.startActivity(directIntent)
                }.isSuccess
                if (launched) return PlayerLaunchResult.Launched
            }
        }

        if (viewIntent.resolveActivity(pm) == null) {
            return PlayerLaunchResult.NotFound()
        }

        val chooser = Intent.createChooser(viewIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (grantContentUri != null) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri(chooserTitle, grantContentUri)
            }
        }
        return runCatching {
            context.startActivity(chooser)
            PlayerLaunchResult.Launched
        }.getOrElse {
            PlayerLaunchResult.NotFound()
        }
    }

    private fun resolveLocalOpenMimeType(fileName: String): String {
        if (isVideoFileName(fileName)) return guessVideoMimeType(fileName)
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav" -> "audio/*"
            "pdf" -> "application/pdf"
            "srt", "ass", "ssa", "vtt", "txt" -> "text/plain"
            else -> "*/*"
        }
    }
}
