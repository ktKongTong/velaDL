package com.mgp.app.domain.model

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.Locale

@Serializable
enum class SearchSourceType {
    KNABEN,
    TORRENTS_CSV,
    YTS,
    NYAA_RSS,
    MIKAN_RSS,
    ACGRIP_RSS,
    APIBAY,
    TPB_HTML,
    TORZNAB_RSS,
}

@Serializable
data class SearchSource(
    val id: String,
    val name: String,
    val type: SearchSourceType,
    val baseUrl: String,
    val apiKey: String = "",
    val enabled: Boolean = true,
)

@Serializable
data class MagnetResult(
    val id: String,
    val title: String,
    val magnetUri: String,
    val infoHash: String,
    val sizeBytes: Long,
    val seeders: Int,
    val leechers: Int,
    val sourceName: String,
    val category: String = "",
    val qualityTag: String = "",
    val torrentUrl: String? = null,
)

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

enum class DownloadProviderType {
    TORRENT,
    HTTP,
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
    val providerType: DownloadProviderType = DownloadProviderType.TORRENT,
    val selectedFileIndices: List<Int> = emptyList(),
    val primaryMediaFile: String? = null,
    val files: List<TorrentFileEntry> = emptyList(),
    val streamingFileIndex: Int? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val isPlayable: Boolean
        get() = status == TaskStatus.PLAYABLE ||
            status == TaskStatus.STREAMING ||
            status == TaskStatus.COMPLETED ||
            files.any { it.isVideo && it.playable }
}

data class AppSettings(
    val downloadSubDir: String = "Download/mgp",
    val dynamicColorEnabled: Boolean = true,
    val preferredPlayerPackage: String = "",
    val sequentialStreaming: Boolean = true,
    val searchHistory: List<String> = emptyList(),
    val sources: List<SearchSource> = defaultSources(),
) {
    companion object {
        fun defaultSources(): List<SearchSource> = listOf(
            SearchSource(
                id = "knaben",
                name = "Knaben 聚合",
                type = SearchSourceType.KNABEN,
                baseUrl = "https://api.knaben.org/v1",
            ),
            SearchSource(
                id = "torrentscsv",
                name = "TorrentsCSV",
                type = SearchSourceType.TORRENTS_CSV,
                baseUrl = "https://torrents-csv.com/service/search",
            ),
            SearchSource(
                id = "yts",
                name = "YTS",
                type = SearchSourceType.YTS,
                baseUrl = "https://movies-api.accel.li/api/v2",
            ),
            SearchSource(
                id = "nyaa",
                name = "Nyaa",
                type = SearchSourceType.NYAA_RSS,
                baseUrl = "https://nyaa.si/?page=rss",
            ),
            SearchSource(
                id = "sukebei",
                name = "Sukebei",
                type = SearchSourceType.NYAA_RSS,
                baseUrl = "https://sukebei.nyaa.si/?page=rss",
            ),
            SearchSource(
                id = "tpb10",
                name = "TPB10",
                type = SearchSourceType.TPB_HTML,
                baseUrl = "https://thepiratebay10.org",
            ),
            SearchSource(
                id = "mikan",
                name = "蜜柑计划",
                type = SearchSourceType.MIKAN_RSS,
                baseUrl = "https://mikanani.me/RSS/Search",
            ),
            SearchSource(
                id = "acgrip",
                name = "ACG.RIP",
                type = SearchSourceType.ACGRIP_RSS,
                baseUrl = "https://acg.rip/.xml",
            ),
            SearchSource(
                id = "apibay",
                name = "APIBay",
                type = SearchSourceType.APIBAY,
                baseUrl = "https://apibay.org",
            ),
        )
    }
}

private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "m2ts", "flv", "wmv", "mpg", "mpeg", "3gp",
)

private val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "idx")

fun isVideoFileName(path: String): Boolean {
    val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return ext in VIDEO_EXTENSIONS
}

fun fileKindLabel(path: String): String {
    val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        ext in VIDEO_EXTENSIONS -> "视频"
        ext in SUBTITLE_EXTENSIONS -> "字幕"
        else -> "其他"
    }
}

fun guessVideoMimeType(path: String): String {
    return when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts" -> "video/mp2t"
        "flv" -> "video/x-flv"
        "wmv" -> "video/x-ms-wmv"
        else -> "video/*"
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    return "${formatBytes(bytesPerSec)}/s"
}

fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }.take(40)
}
