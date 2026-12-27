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
enum class DownloadStorageMode(val label: String, val description: String) {
    PRIVATE("应用纯私有目录（推荐）", "写入 files/downloads，免 FUSE 转发提速，无需存储权限"),
    PUBLIC_DOWNLOAD("公共 Download/velaDL", "写入系统公共 Download/velaDL，方便文件管理器查看（需存储权限）"),
}

@Serializable
enum class Ipv6Mode(val label: String, val description: String) {
    AUTO("智能双栈（推荐）", "仅在检测到可用公网 IPv6 与路由时启用，屏蔽 ULA 与纯 IPv4 VPN 假双栈"),
    DUAL_STACK("强制双栈", "同时监听 IPv4 与 IPv6（0.0.0.0 + [::]）"),
    IPV4_ONLY("仅 IPv4", "关闭 IPv6 监听与 DHT，跨境 IPv6 丢包严重时更稳"),
    IPV6_ONLY("仅 IPv6", "仅使用 IPv6 监听与连接"),
}

@Serializable
enum class StreamingStrategy(val label: String, val description: String) {
    FAST_SUBPIECE(
        "极速块级直出（推荐）",
        "Seek 时按 16 KB 连续落盘块即时放行，无需等待整片 SHA-1 校验完成",
    ),
    STRICT_PIECE(
        "严格整片校验",
        "等待完整 BT Piece 通过 SHA-1 校验后再读取，稳定性最高",
    ),
}
