package com.mgp.app.ui.screens.tasks

import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.formatSpeed
import com.mgp.app.engine.ProtocolFamily
import java.util.Locale

internal val ACTIVE_TASK_STATUSES: Set<TaskStatus> = setOf(
    TaskStatus.PARSING,
    TaskStatus.WAITING,
    TaskStatus.DOWNLOADING,
    TaskStatus.PLAYABLE,
    TaskStatus.STREAMING,
)

internal enum class TaskVisualState {
    PARSING,
    QUEUED,
    ERROR,
    PAUSED,
    COMPLETED,
    PLAYABLE,
    DOWNLOADING,
}

internal fun resolveTaskVisualState(task: DownloadTask, isQueued: Boolean): TaskVisualState = when {
    task.status == TaskStatus.PARSING -> TaskVisualState.PARSING
    task.status == TaskStatus.ERROR -> TaskVisualState.ERROR
    task.status == TaskStatus.PAUSED -> TaskVisualState.PAUSED
    task.status == TaskStatus.COMPLETED ||
        (task.totalBytes > 0L && task.downloadedBytes >= task.totalBytes) -> TaskVisualState.COMPLETED
    task.status == TaskStatus.WAITING && isQueued -> TaskVisualState.QUEUED
    task.isPlayable -> TaskVisualState.PLAYABLE
    else -> TaskVisualState.DOWNLOADING
}

internal fun formatProgressPercent(progress: Float): String {
    val pct = (progress * 100f).coerceIn(0f, 100f)
    return when {
        pct <= 0f -> "0%"
        pct >= 99.95f -> "100%"
        else -> String.format(Locale.US, "%.1f%%", pct)
    }
}

internal fun formatEta(remainingBytes: Long, speedBytes: Long): String? {
    if (remainingBytes <= 0L || speedBytes <= 0L) return null
    val seconds = (remainingBytes / speedBytes).coerceAtLeast(1L)
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return when {
        hours > 0L -> "${hours}h${minutes}m"
        minutes > 0L -> "${minutes}m${secs}s"
        else -> "${secs}s"
    }
}

internal fun formatTaskGroupSummary(
    runningTasks: List<DownloadTask>,
    pausedOrErrorCount: Int,
    activeRunningCount: Int,
    queuedCount: Int,
    totalDownloadSpeed: Long,
    totalUploadSpeed: Long,
): String {
    if (runningTasks.isEmpty()) {
        return "已暂停 $pausedOrErrorCount 个任务"
    }
    return buildString {
        append("下载中 $activeRunningCount")
        if (queuedCount > 0) {
            append(" · 排队 $queuedCount")
        }
        append(" · ↓ ${formatSpeed(totalDownloadSpeed)}")
        if (totalUploadSpeed > 0L || runningTasks.any { it.protocolFamily == ProtocolFamily.TORRENT }) {
            append(" · ↑ ${formatSpeed(totalUploadSpeed)}")
        }
    }
}
