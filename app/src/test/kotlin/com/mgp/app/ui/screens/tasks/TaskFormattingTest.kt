package com.mgp.app.ui.screens.tasks

import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.engine.ProtocolFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskFormattingTest {

    private fun sampleTask(
        status: TaskStatus = TaskStatus.DOWNLOADING,
        downloadSpeedBytes: Long = 1024L * 1024L,
        uploadSpeedBytes: Long = 0L,
        protocolFamily: ProtocolFamily = ProtocolFamily.TORRENT,
    ): DownloadTask = DownloadTask(
        infoHash = "0123456789abcdef0123456789abcdef01234567",
        title = "sample.mp4",
        magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
        savePath = "/tmp",
        totalBytes = 100L * 1024L * 1024L,
        downloadedBytes = 10L * 1024L * 1024L,
        downloadSpeedBytes = downloadSpeedBytes,
        uploadSpeedBytes = uploadSpeedBytes,
        peers = 0,
        status = status,
        protocolFamily = protocolFamily,
    )

    @Test
    fun formatTaskGroupSummary_omitsZeroUploadSpeed() {
        val summary = formatTaskGroupSummary(
            runningTasks = listOf(sampleTask(uploadSpeedBytes = 0L)),
            pausedOrErrorCount = 0,
            activeRunningCount = 1,
            queuedCount = 0,
            totalDownloadSpeed = 2L * 1024L * 1024L,
            totalUploadSpeed = 0L,
        )
        assertTrue(summary.contains("下载中 1"))
        assertTrue(summary.contains("↓ 2.0 MB/s"))
        assertFalse(summary.contains("↑"))
    }

    @Test
    fun formatTaskGroupSummary_includesPositiveUploadSpeedAndQueue() {
        val summary = formatTaskGroupSummary(
            runningTasks = listOf(sampleTask(uploadSpeedBytes = 512L * 1024L)),
            pausedOrErrorCount = 0,
            activeRunningCount = 1,
            queuedCount = 2,
            totalDownloadSpeed = 1024L * 1024L,
            totalUploadSpeed = 512L * 1024L,
        )
        assertTrue(summary.contains("排队 2"))
        assertTrue(summary.contains("↑ 512 KB/s"))
    }

    @Test
    fun formatTaskGroupSummary_pausedState() {
        val summary = formatTaskGroupSummary(
            runningTasks = emptyList(),
            pausedOrErrorCount = 3,
            activeRunningCount = 0,
            queuedCount = 0,
            totalDownloadSpeed = 0L,
            totalUploadSpeed = 0L,
        )
        assertEquals("已暂停 3 个任务", summary)
    }
}
