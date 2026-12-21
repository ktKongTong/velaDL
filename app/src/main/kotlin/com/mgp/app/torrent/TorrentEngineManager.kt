package com.mgp.app.torrent

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.libtorrent4j.SessionManager
import java.io.File

class TorrentEngineManager(
    private val context: Context,
) {
    private val sessionManager = SessionManager()
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    fun resolveDownloadDirectory(): File {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val mgpDir = File(downloadsDir, "mgp")
        if (!mgpDir.exists()) {
            mgpDir.mkdirs()
        }
        return if (mgpDir.exists() && mgpDir.canWrite()) {
            mgpDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "mgp").apply { mkdirs() }
        }
    }

    fun start() {
        if (_isRunning.value) return
        sessionManager.start()
        _isRunning.value = sessionManager.isRunning
    }

    fun stop() {
        if (!_isRunning.value) return
        sessionManager.stop()
        _isRunning.value = false
    }
}
