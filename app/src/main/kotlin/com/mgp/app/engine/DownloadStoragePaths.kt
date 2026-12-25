package com.mgp.app.engine

import android.content.Context
import android.os.Environment
import com.mgp.app.domain.model.DownloadStorageMode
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
        val mgpDir = File(downloadsDir, "mgp")
        if (!mgpDir.exists()) mgpDir.mkdirs()
        if (mgpDir.exists() && mgpDir.canWrite()) {
            mgpDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "mgp").apply { mkdirs() }
        }
    }
}
