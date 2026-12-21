package com.mgp.app.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.mgp.app.domain.model.guessVideoMimeType

data class InstalledPlayer(
    val packageName: String,
    val label: String,
)

sealed interface PlayerLaunchResult {
    data class Launched(val bannerText: String) : PlayerLaunchResult
    data class NotFound(val bannerText: String = "未找到可用的外置播放器") : PlayerLaunchResult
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

        val installed = queryInstalledPlayers(context)
        if (installed.isEmpty()) {
            return PlayerLaunchResult.NotFound()
        }

        if (preferredPackage.isNotBlank()) {
            val matched = installed.firstOrNull { it.packageName == preferredPackage }
            if (matched != null) {
                viewIntent.setPackage(matched.packageName)
                return runCatching {
                    context.startActivity(viewIntent)
                    PlayerLaunchResult.Launched("正在打开 ${matched.label}")
                }.getOrElse {
                    PlayerLaunchResult.NotFound()
                }
            }
        }

        val chooser = Intent.createChooser(viewIntent, "选择外置播放器").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
            PlayerLaunchResult.Launched("正在打开外置播放器")
        }.getOrElse {
            PlayerLaunchResult.NotFound()
        }
    }
}
