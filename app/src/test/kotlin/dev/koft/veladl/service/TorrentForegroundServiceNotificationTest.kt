package dev.koft.veladl.service

import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TorrentForegroundServiceNotificationTest {

    private fun task(
        hash: String,
        status: TaskStatus,
        down: Long = 0L,
        up: Long = 0L,
    ) = DownloadTask(
        infoHash = hash,
        title = "task-$hash",
        magnetUri = "magnet:?xt=urn:btih:$hash",
        savePath = "/tmp",
        totalBytes = 0L,
        downloadedBytes = 0L,
        downloadSpeedBytes = down,
        uploadSpeedBytes = up,
        peers = 0,
        status = status,
    )

    @Test
    fun idleAndStreaming_hideLocalServerPortText() {
        val idle = TorrentForegroundService.formatNotificationText(emptyList(), isStreaming = false)
        assertEquals("下载服务运行中", idle)
        assertFalse(idle.contains("端口"))
        assertFalse(idle.contains("127.0.0.1"))

        val streaming = TorrentForegroundService.formatNotificationText(emptyList(), isStreaming = true)
        assertEquals("正在播放", streaming)
        assertFalse(streaming.contains("127.0.0.1"))

        val casting = TorrentForegroundService.formatNotificationText(emptyList(), isStreaming = false, isCasting = true)
        assertEquals("正在投屏", casting)
        assertFalse(casting.contains("127.0.0.1"))
    }

    @Test
    fun downloadingAndUploading_showCountAndSpeeds() {
        val tasks = listOf(
            task("a", TaskStatus.DOWNLOADING, down = 2L * 1024 * 1024, up = 512L * 1024),
            task("b", TaskStatus.WAITING, down = 0L, up = 0L),
            task("c", TaskStatus.PAUSED, down = 10L * 1024 * 1024, up = 10L * 1024 * 1024),
        )
        assertEquals(
            "2 个任务下载中 · ↓ 2.0 MB/s · ↑ 512 KB/s",
            TorrentForegroundService.formatNotificationText(tasks, isStreaming = false),
        )
    }

    @Test
    fun downloadingOnlyAndSeedingOnly_formatExpectedParts() {
        val downOnly = listOf(task("a", TaskStatus.DOWNLOADING, down = 1024L * 1024, up = 0L))
        assertEquals(
            "1 个任务下载中 · ↓ 1.0 MB/s",
            TorrentForegroundService.formatNotificationText(downOnly, isStreaming = false),
        )

        val seedingOnly = listOf(task("b", TaskStatus.COMPLETED, down = 0L, up = 256L * 1024))
        assertEquals(
            "↑ 256 KB/s",
            TorrentForegroundService.formatNotificationText(seedingOnly, isStreaming = false),
        )
    }
}
