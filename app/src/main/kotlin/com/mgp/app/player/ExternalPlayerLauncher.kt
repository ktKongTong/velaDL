package com.mgp.app.player

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import androidx.core.content.FileProvider
import com.mgp.app.domain.model.guessVideoMimeType
import com.mgp.app.domain.model.isVideoFileName
import java.io.File
import java.util.Locale

data class InstalledPlayer(
    val packageName: String,
    val label: String,
)

sealed interface PlayerLaunchResult {
    data object Launched : PlayerLaunchResult
    data class NotFound(val message: String = "未找到可用的外置播放器") : PlayerLaunchResult
}

object ExternalPlayerLauncher {

    private val KNOWN_PLAYER_PACKAGES = listOf(
        "org.videolan.vlc",
        "is.xyz.mpv",
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.pro",
        "com.brouken.player",
    )

    fun queryInstalledPlayers(context: Context): List<InstalledPlayer> {
        val pm = context.packageManager
        val probeIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("http://127.0.0.1/video.mp4"), "video/*")
        }
        val resolved = pm.queryIntentActivities(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        val selfPkg = context.packageName
        return resolved
            .asSequence()
            .filter { it.activityInfo.packageName != selfPkg }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                InstalledPlayer(
                    packageName = info.activityInfo.packageName,
                    label = info.loadLabel(pm).toString().ifBlank { info.activityInfo.packageName },
                )
            }
            .sortedWith(
                compareBy<InstalledPlayer> { player ->
                    val knownIdx = KNOWN_PLAYER_PACKAGES.indexOf(player.packageName)
                    if (knownIdx >= 0) knownIdx else Int.MAX_VALUE
                }.thenBy { it.label.lowercase() },
            )
            .toList()
    }

    fun isSystemHttpProxyActive(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val defaultProxy = runCatching { cm.defaultProxy }.getOrNull()
        if (defaultProxy != null && !defaultProxy.host.isNullOrBlank() && defaultProxy.port > 0) {
            return true
        }
        // If mgp itself is bypassed by a VPN (e.g. FlClash), defaultProxy is null in mgp's process
        // while external players like VLC still inherit the VPN network's HttpProxy.
        @Suppress("DEPRECATION")
        val networks = runCatching { cm.allNetworks }.getOrNull().orEmpty()
        return networks.any { net ->
            val lp = runCatching { cm.getLinkProperties(net) }.getOrNull()
            val proxy = lp?.httpProxy
            proxy != null && !proxy.host.isNullOrBlank() && proxy.port > 0
        }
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
     * Streams an in-progress media file via [StreamContentProvider] (`content://` seekable proxy FD)
     * so external players like VLC bypass interfering system/VPN HTTP proxies (e.g. 127.0.0.1:7890).
     */
    fun launchStreamContent(
        context: Context,
        contentUri: Uri,
        fileName: String,
        preferredPackage: String,
    ): PlayerLaunchResult {
        val mimeType = guessVideoMimeType(fileName)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType)
            putExtra("title", fileName)
            clipData = ClipData.newRawUri(fileName, contentUri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return dispatchViewIntent(
            context = context,
            viewIntent = viewIntent,
            preferredPackage = preferredPackage,
            chooserTitle = "选择外置播放器",
            grantContentUri = contentUri,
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
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav" -> "audio/*"
            "pdf" -> "application/pdf"
            "srt", "ass", "ssa", "vtt", "txt" -> "text/plain"
            else -> "*/*"
        }
    }
}
