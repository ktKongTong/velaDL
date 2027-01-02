package dev.koft.veladl.domain.model

import dev.koft.veladl.engine.ProtocolFamily
import kotlinx.serialization.Serializable

private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "m2ts", "flv", "wmv", "mpg", "mpeg", "3gp",
)

fun isVideoFileName(path: String): Boolean {
    val ext = path.substringAfterLast('.', "").lowercase()
    return ext in VIDEO_EXTENSIONS
}

@Serializable
data class TorrentFileEntry(
    val index: Int,
    val path: String,
    val sizeBytes: Long,
    val downloadedBytes: Long = 0L,
    val selected: Boolean = true,
    val isVideo: Boolean = isVideoFileName(path),
    val playable: Boolean = false,
) {
    val name: String
        get() = path.substringAfterLast('/')

    val progress: Float
        get() = if (sizeBytes > 0L) (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

enum class TaskStatus(val label: String) {
    PARSING("解析中"),
    WAITING("等待资源"),
    DOWNLOADING("下载中"),
    PLAYABLE("可播放"),
    STREAMING("流服务运行中"),
    COMPLETED("已完成"),
    PAUSED("已暂停"),
    ERROR("失败"),
}

data class DownloadTask(
    val infoHash: String,
    val title: String,
    val magnetUri: String,
    val savePath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val downloadSpeedBytes: Long,
    val uploadSpeedBytes: Long,
    val peers: Int,
    val status: TaskStatus,
    val protocolFamily: ProtocolFamily = ProtocolFamily.TORRENT,
    val engineId: String = "",
    val selectedFileIndices: List<Int> = emptyList(),
    val primaryMediaFile: String? = null,
    val files: List<TorrentFileEntry> = emptyList(),
    val streamingFileIndex: Int? = null,
    val cloudMirrorUrl: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val mediaInfo: MediaInfo? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val isPlayable: Boolean
        get() = status == TaskStatus.PLAYABLE ||
            status == TaskStatus.STREAMING ||
            status == TaskStatus.COMPLETED ||
            files.any { it.isVideo && it.playable }
}

@Serializable
enum class DownloadStorageMode {
    PRIVATE,
    PUBLIC_DOWNLOAD,
}

@Serializable
enum class Ipv6Mode {
    AUTO,
    DUAL_STACK,
    IPV4_ONLY,
    IPV6_ONLY,
}
