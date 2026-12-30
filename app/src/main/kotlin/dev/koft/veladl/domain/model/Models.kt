package dev.koft.veladl.domain.model

import dev.koft.veladl.domain.plugin.PluginSearchItem
import dev.koft.veladl.engine.EngineId
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import kotlin.math.roundToLong

/**
 * Effective 1:1 search source resolved from a plugin's `manifest.json` defaults
 * overlaid with the user's persisted [dev.koft.veladl.domain.plugin.PluginSourceOverride].
 * [id] is always identical to the owning plugin's `manifest.id`.
 */
enum class UpdateChannel(val label: String) {
    STABLE("稳定版"),
    NIGHTLY("Nightly"),
}

@Serializable
data class SearchSource(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val config: Map<String, String> = emptyMap(),
) {
    val baseUrl: String
        get() = config["baseUrl"].orEmpty()

    val apiKey: String
        get() = config["apiKey"].orEmpty()
}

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
    val sourceId: String = "",
    val category: String = "",
    val qualityTag: String = "",
    val torrentUrl: String? = null,
    val inlineMedia: MediaInfo? = null,
    val publishedAtEpochMs: Long? = null,
    val enrichStrategy: String? = null,
    val pluginItem: PluginSearchItem? = null,
)

data class AppSettings(
    val storageMode: DownloadStorageMode = DownloadStorageMode.PRIVATE,
    val dynamicColorEnabled: Boolean = true,
    val useBuiltinPlayer: Boolean = true,
    val preferredPlayerPackage: String = "",
    val torrentEngineId: String = EngineId.LIBTORRENT_VALUE,
    val sequentialStreaming: Boolean = false,
    val webSeedEnabled: Boolean = true,
    val cloudSeedBaseUrl: String = "",
    val maxConcurrentDownloads: Int = DEFAULT_MAX_CONCURRENT_DOWNLOADS,
    val maxConnections: Int = DEFAULT_MAX_CONNECTIONS,
    val downloadLimitKbps: Int = 0,
    val uploadLimitKbps: Int = DEFAULT_UPLOAD_LIMIT_KBPS,
    val cellularDownloadLimitMb: Int = DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB,
    val preferTcpSpeed: Boolean = true,
    val enableUtp: Boolean = false,
    val forceEncryption: Boolean = false,
    val ipv6Mode: Ipv6Mode = Ipv6Mode.AUTO,
    val dhtEnabled: Boolean = true,
    val dhtBootstrapNodes: String = DEFAULT_DHT_BOOTSTRAP_NODES,
    val trackerSubscriptions: List<TrackerSubscription> = TrackerSubscription.defaultList(),
    val trackerAutoSyncEnabled: Boolean = true,
    val trackerAutoSyncIntervalHours: Int = DEFAULT_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
    val customTrackers: List<String> = emptyList(),
    val searchProxyUrl: String = "",
    val searchHistory: List<String> = emptyList(),
    val searchSourceOrder: List<String> = emptyList(),
    val selectedSearchSourceId: String = "",
    val sources: List<SearchSource> = emptyList(),
    val metaTubeBaseUrl: String = "",
    val metaTubeToken: String = "",
    val bangumiBaseUrl: String = "https://api.bgm.tv",
    val bangumiToken: String = "",
    val imdbCinemetaBaseUrl: String = "https://v3-cinemeta.strem.io",
    val tmdbBaseUrl: String = "https://api.themoviedb.org/3",
    val tmdbApiKey: String = "",
    val openSubtitlesAuthMode: String = "",
    val openSubtitlesApiKey: String = "",
    val openSubtitlesUsername: String = "",
    val openSubtitlesPassword: String = "",
    val assrtApiToken: String = "",
    val autoCheckUpdate: Boolean = true,
    val updateChannel: UpdateChannel = UpdateChannel.STABLE,
    val lastUpdateCheckAtMs: Long = 0L,
    val lastUpdateEtag: String = "",
    val cachedLatestReleaseJson: String = "",
    val ignoredUpdateTag: String = "",
) {
    val effectiveTrackers: List<String>
        get() = (customTrackers + trackerSubscriptions.flatMap { it.trackers })
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    companion object {
        const val DEFAULT_MAX_CONCURRENT_DOWNLOADS = 5
        const val MIN_CONCURRENT_DOWNLOADS = 1
        const val MAX_CONCURRENT_DOWNLOADS_LIMIT = 20
        const val DEFAULT_MAX_CONNECTIONS = 300
        const val DEFAULT_UPLOAD_LIMIT_KBPS = 1024
        const val DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB = 10
        const val DEFAULT_IPV6_DHT_BOOTSTRAP_NODE = "router.silotis.us:6881"
        const val DEFAULT_DHT_BOOTSTRAP_NODES =
            "dht.transmissionbt.com:6881,router.bt.ouinet.work:6881,router.nuh.dev:6881,router.silotis.us:6881,dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881"
        const val DEFAULT_TRACKER_LIST_URL = "https://cf.trackerslist.com/best.txt"
        const val DEFAULT_TRACKER_AUTO_SYNC_INTERVAL_HOURS = 24
        const val MIN_TRACKER_AUTO_SYNC_INTERVAL_HOURS = 1
        const val MAX_TRACKER_AUTO_SYNC_INTERVAL_HOURS = 720
    }
}

private val ARCHIVE_EXTENSIONS = setOf(
    "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "cbz", "cbr",
)

private val MULTI_PART_ARCHIVE_REGEX = Regex(
    """\.(?:part\d+\.(?:rar|zip|7z)|r\d{2}|z\d{2}|\d{3})$""",
    RegexOption.IGNORE_CASE,
)

private val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "idx")
private val TEXT_SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt")
const val MAX_AUTO_SUBTITLE_BYTES: Long = 10L * 1024L * 1024L

fun isSubtitleFileName(path: String): Boolean {
    val ext = path.trim().substringAfterLast('.', "").lowercase()
    return ext in SUBTITLE_EXTENSIONS
}

fun isTextSubtitleFileName(path: String): Boolean {
    val ext = path.trim().substringAfterLast('.', "").lowercase()
    return ext in TEXT_SUBTITLE_EXTENSIONS
}

fun isAutoSelectableSubtitle(path: String, sizeBytes: Long): Boolean =
    isTextSubtitleFileName(path) && sizeBytes in 1L..MAX_AUTO_SUBTITLE_BYTES

fun isArchiveFileName(path: String): Boolean {
    val trimmed = path.trim()
    val ext = trimmed.substringAfterLast('.', "").lowercase()
    return ext in ARCHIVE_EXTENSIONS || MULTI_PART_ARCHIVE_REGEX.containsMatchIn(trimmed)
}

fun fileKindLabel(path: String): String {
    val ext = path.substringAfterLast('.', "").lowercase()
    return when {
        isVideoFileName(path) -> "视频"
        isArchiveFileName(path) -> "压缩包"
        ext in SUBTITLE_EXTENSIONS -> "字幕"
        else -> "其他"
    }
}

fun guessVideoMimeType(path: String): String {
    return when (path.substringAfterLast('.', "").lowercase()) {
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

fun formatOneDecimal(value: Double): String {
    val scaled = (value * 10.0).roundToLong()
    val sign = if (scaled < 0L) "-" else ""
    val abs = if (scaled < 0L) -scaled else scaled
    return "$sign${abs / 10L}.${abs % 10L}"
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> "${formatOneDecimal(bytes / gb)} GB"
        bytes >= mb -> "${formatOneDecimal(bytes / mb)} MB"
        bytes >= kb -> "${(bytes / kb).roundToLong()} KB"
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
    val trimmed = raw.trim().lowercase()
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
