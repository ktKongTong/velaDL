package dev.koft.veladl.engine

import android.content.Context
import android.os.Environment
import dev.koft.veladl.domain.model.DownloadStorageMode
import java.io.File

/**
 * Shared storage path resolution for download engines and task scheduling without creating
 * a reverse dependency from engine implementations back to `DownloadTaskManager`.
 */
fun resolveAndroidDownloadDirectory(
    context: Context,
    mode: DownloadStorageMode = DownloadStorageMode.PRIVATE,
): File = when (mode) {
    DownloadStorageMode.PRIVATE ->
        File(context.filesDir, "downloads").apply { mkdirs() }
    DownloadStorageMode.PUBLIC_DOWNLOAD -> {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val velaDir = File(downloadsDir, "velaDL")
        if (!velaDir.exists()) velaDir.mkdirs()
        if (velaDir.exists() && velaDir.canWrite()) {
            velaDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "velaDL").apply { mkdirs() }
        }
    }
}
