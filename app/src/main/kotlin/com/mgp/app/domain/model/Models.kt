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
    val sourceType: SearchSourceType? = null,
    val inlineMedia: MediaInfo? = null,
    val publishedAtEpochMs: Long? = null,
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
    val cloudMirrorUrl: String? = null,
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

@Serializable
enum class DownloadStorageMode(val label: String, val description: String) {
    PRIVATE("应用纯私有目录（推荐）", "写入 files/downloads，免 FUSE 转发提速，无需存储权限"),
    PUBLIC_DOWNLOAD("公共 Download/mgp", "写入系统公共 Download/mgp，方便文件管理器查看（需存储权限）"),
}

@Serializable
enum class Ipv6Mode(val label: String, val description: String) {
    AUTO("智能双栈（推荐）", "仅在检测到可用公网 IPv6 与路由时启用，屏蔽 ULA 与纯 IPv4 VPN 假双栈"),
    DUAL_STACK("强制双栈", "同时监听 IPv4 与 IPv6（0.0.0.0 + [::]）"),
    IPV4_ONLY("仅 IPv4", "关闭 IPv6 监听与 DHT，跨境 IPv6 丢包严重时更稳"),
    IPV6_ONLY("仅 IPv6", "仅使用 IPv6 监听与连接"),
}

@Serializable
enum class TorrentEngineType(val label: String, val description: String) {
    LIBTORRENT(
        "libtorrent4j（默认 C++ 引擎）",
        "支持 16 KB 块级直出与 DHT 路由缓存，综合兼容性与稳定性最佳",
    ),
    ANACROLIX(
        "anacrolix/torrent（Go 流式引擎）",
        "原生 Responsive Reader 块级拉取与请求窃取，优先响应播放 Seek 偏移（实验）",
    ),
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

data class AppSettings(
    val downloadSubDir: String = "files/downloads",
    val storageMode: DownloadStorageMode = DownloadStorageMode.PRIVATE,
    val dynamicColorEnabled: Boolean = true,
    val preferredPlayerPackage: String = "",
    val torrentEngine: TorrentEngineType = TorrentEngineType.LIBTORRENT,
    val sequentialStreaming: Boolean = false,
    val streamingStrategy: StreamingStrategy = StreamingStrategy.FAST_SUBPIECE,
    val webSeedEnabled: Boolean = true,
    val cloudSeedBaseUrl: String = "",
    val maxConcurrentDownloads: Int = DEFAULT_MAX_CONCURRENT_DOWNLOADS,
    val maxConnections: Int = DEFAULT_MAX_CONNECTIONS,
    val downloadLimitKbps: Int = 0,
    val uploadLimitKbps: Int = 0,
    val preferTcpSpeed: Boolean = true,
    val enableUtp: Boolean = false,
    val forceEncryption: Boolean = false,
    val ipv6Mode: Ipv6Mode = Ipv6Mode.AUTO,
    val dhtEnabled: Boolean = true,
    val dhtBootstrapNodes: String = DEFAULT_DHT_BOOTSTRAP_NODES,
    val trackerListUrl: String = DEFAULT_TRACKER_LIST_URL,
    val syncedTrackers: List<String> = emptyList(),
    val trackerListUpdatedAtMs: Long = 0L,
    val customTrackers: List<String> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val sources: List<SearchSource> = defaultSources(),
) {
    val effectiveTrackers: List<String>
        get() = (customTrackers + syncedTrackers)
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    companion object {
        const val DEFAULT_MAX_CONCURRENT_DOWNLOADS = 3
        const val MIN_CONCURRENT_DOWNLOADS = 1
        const val MAX_CONCURRENT_DOWNLOADS = 8
        const val DEFAULT_MAX_CONNECTIONS = 500
        const val DEFAULT_IPV6_DHT_BOOTSTRAP_NODE = "router.silotis.us:6881"
        const val DEFAULT_DHT_BOOTSTRAP_NODES =
            "dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,router.silotis.us:6881"
        const val DEFAULT_TRACKER_LIST_URL = "https://cf.trackerslist.com/best.txt"
        val DEFAULT_FALLBACK_TRACKERS: List<String> = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "http://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "http://tracker.openbittorrent.com:80/announce",
            "udp://open.demonii.com:1337/announce",
            "https://tr.nyacat.pw:443/announce",
            "https://1337.abcvg.info:443/announce",
            "https://tracker.bt4g.com:443/announce",
            "http://nyaa.tracker.wf:7777/announce",
        )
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

fun isValidTrackerUrl(raw: String): Boolean {
    val trimmed = raw.trim().lowercase(Locale.US)
    return (trimmed.startsWith("udp://") ||
        trimmed.startsWith("https://") ||
        trimmed.startsWith("http://") ||
        trimmed.startsWith("wss://") ||
        trimmed.startsWith("ws://")) &&
        trimmed.length > 8
}

fun parseTrackerLines(raw: String): List<String> =
    raw.lineSequence()
        .flatMap { it.split(',').asSequence() }
        .map { it.trim() }
        .filter { line ->
            line.isNotEmpty() &&
                !line.startsWith("#") &&
                isValidTrackerUrl(line)
        }
        .distinct()
        .toList()
