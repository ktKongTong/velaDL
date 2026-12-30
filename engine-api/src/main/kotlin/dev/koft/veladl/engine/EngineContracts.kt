package dev.koft.veladl.engine

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.model.StreamingStrategy
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Open, extensible identifier for a download engine backend.
 *
 * Uses a value class instead of a closed enum so future engines (e.g. aria2, external
 * plugins, or multi-module backends) can register without modifying core contracts.
 */
@JvmInline
value class EngineId(val value: String) {
    init {
        require(value.isNotBlank()) { "EngineId must not be blank" }
    }

    override fun toString(): String = value

    companion object {
        const val LIBTORRENT_VALUE: String = "libtorrent"

        val LIBTORRENT: EngineId = EngineId(LIBTORRENT_VALUE)

        fun normalizeRaw(raw: String): String = raw.trim().lowercase()
    }
}

/**
 * High-level protocol family used for default-engine selection when a new task is created.
 */
enum class ProtocolFamily {
    TORRENT,
    HTTP,
    GENERIC,
}

/**
 * Capabilities a download engine may declare so UI and schedulers can gate features honestly
 * instead of exposing no-op controls.
 */
enum class EngineCapability {
    CONCURRENT_LIMIT,
    SPEED_LIMIT,
    MAX_CONNECTIONS,
    RANGE_STREAMING,
    SEQUENTIAL_DOWNLOAD,
    STREAMING_STRATEGY,
    WEB_SEED,
    CLOUD_MIRROR,
    CUSTOM_TRACKERS,
    TRACKER_SUBSCRIPTION,
    DHT,
    DHT_BOOTSTRAP,
    TCP_PRIORITY,
    UTP,
    FORCE_ENCRYPTION,
    IPV6_POLICY,
    NETWORK_DIAGNOSTICS,
    METADATA_PREVIEW,
    TORRENT_FILE_PARSE,
}

/**
 * Static metadata describing a download engine's identity, supported protocol families, and capabilities.
 * A single engine (e.g. `aria2` or a dynamic plugin) may declare multiple [ProtocolFamily] entries.
 */
data class EngineDescriptor(
    val id: EngineId,
    val supportedProtocols: Set<ProtocolFamily>,
    val displayName: String,
    val shortLabel: String,
    val description: String,
    val badge: String? = null,
    val isExperimental: Boolean = false,
    val capabilities: Set<EngineCapability>,
) {
    fun supports(capability: EngineCapability): Boolean = capability in capabilities

    fun supportsProtocol(protocol: ProtocolFamily): Boolean = protocol in supportedProtocols
}

/**
 * Typed network and transfer configuration pushed from settings to registered engines.
 */
data class EngineNetworkConfig(
    val dhtEnabled: Boolean = true,
    val dhtBootstrapNodes: String = DEFAULT_DHT_BOOTSTRAP_NODES,
    val extraTrackers: List<String> = emptyList(),
    val maxConnections: Int = 300,
    val downloadLimitKbps: Int = 0,
    val uploadLimitKbps: Int = 1024,
    val preferTcpSpeed: Boolean = true,
    val enableUtp: Boolean = false,
    val forceEncryption: Boolean = false,
    val ipv6Mode: Ipv6Mode = Ipv6Mode.AUTO,
    val streamingStrategy: StreamingStrategy = StreamingStrategy.FAST_SUBPIECE,
    val webSeedEnabled: Boolean = true,
    val cloudSeedBaseUrl: String = "",
) {
    companion object {
        const val DEFAULT_DHT_BOOTSTRAP_NODES =
            "dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,router.silotis.us:6881"
    }
}

/**
 * Unified runtime network diagnostics snapshot exposed by [DownloadEngine].
 */
data class EngineDiagnostics(
    val engineId: String = "",
    val isRunning: Boolean = false,
    val dhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val ipv6Mode: Ipv6Mode = Ipv6Mode.AUTO,
    val detectedGlobalIpv6: String? = null,
    val ipv6ProbeReason: String = "未探测",
    val listenInterfaces: String = "",
    val boundEndpoints: List<String> = emptyList(),
)

/**
 * Normalized download specification consumed by `DownloadTaskManager.enqueue(spec)`.
 * Produced by the standalone link-resolver pipeline so engines remain decoupled from
 * external URL schemes, web pages, or future resolver plugins.
 */
sealed interface DownloadSpec {
    val protocolFamily: ProtocolFamily
    val titleHint: String?
    val totalBytesHint: Long
    val sequential: Boolean
    val mediaInfo: MediaInfo?

    data class Magnet(
        val uri: String,
        override val titleHint: String? = null,
        override val totalBytesHint: Long = 0L,
        override val sequential: Boolean = false,
        override val mediaInfo: MediaInfo? = null,
    ) : DownloadSpec {
        override val protocolFamily: ProtocolFamily = ProtocolFamily.TORRENT
    }

    data class Torrent(
        val metadata: ParsedTorrentMetadata,
        val selectedIndices: List<Int> = emptyList(),
        override val titleHint: String? = metadata.title,
        override val totalBytesHint: Long = metadata.totalBytes,
        override val sequential: Boolean = false,
        override val mediaInfo: MediaInfo? = null,
    ) : DownloadSpec {
        override val protocolFamily: ProtocolFamily = ProtocolFamily.TORRENT
    }

    data class Http(
        val url: String,
        val fileName: String? = null,
        val headers: Map<String, String> = emptyMap(),
        override val titleHint: String? = fileName,
        override val totalBytesHint: Long = 0L,
        override val sequential: Boolean = false,
        override val mediaInfo: MediaInfo? = null,
    ) : DownloadSpec {
        override val protocolFamily: ProtocolFamily = ProtocolFamily.HTTP
    }
}

/**
 * Minimal, protocol-agnostic contract implemented by every download engine backend
 * (`libtorrent4j`, `OkHttp`, or future engines like `aria2`).
 *
 * Optional intrinsic engine capabilities are expressed via separate interfaces:
 * - [RangeReadable]: random-access byte-range reading while downloading (streaming/seek)
 * - [StreamUrlProvider]: engine-hosted local playback URL
 * - [TaskPrioritySchedulable]: dynamic bandwidth/connection prioritization across active tasks
 * - [TorrentCapability]: BitTorrent metadata parsing, sequential flag, and web-seed mirrors
 */
interface DownloadEngine {
    val descriptor: EngineDescriptor
    val isRunning: StateFlow<Boolean>

    fun start() {}
    fun stop() {}

    fun applyConfig(config: EngineNetworkConfig) {}
    fun updateStorageMode(mode: DownloadStorageMode) {}
    fun availableFreeSpaceBytes(): Long = 0L
    fun diagnostics(): EngineDiagnostics? = null

    fun canHandle(uri: String): Boolean

    suspend fun startOrResume(
        task: DownloadTask,
        sequential: Boolean,
        requestHeaders: Map<String, String> = emptyMap(),
    )

    suspend fun pause(taskId: String)

    suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean)

    suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask

    fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File?

    fun getFileSize(task: DownloadTask, fileIndex: Int): Long

    fun markPaused(taskId: String) {}

    fun inferFileName(url: String): String = url
}

/**
 * Capability for engines that can serve arbitrary byte ranges while a task is still downloading.
 *
 * All engine-specific mechanics (manual piece-deadline scheduling + disk flush + file read in
 * `libtorrent4j`, HTTP `Range` fetch in `OkHttp`, etc.)
 * stay strictly encapsulated inside each engine implementation.
 */
interface RangeReadable {
    fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean = false

    fun readRange(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long = 30_000L,
    ): ByteArray?

    /**
     * Optional hint to pre-warm a file before sequential or random-access reads begin
     * (e.g. boosting container header/footer pieces or opening a low-latency mode).
     */
    fun prepareFile(task: DownloadTask, fileIndex: Int) {}
}

/**
 * Optional capability for engines that expose a local playback URL directly so external players
 * can connect without an extra localhost proxy hop through `LocalStreamServer`.
 */
interface StreamUrlProvider {
    fun localStreamUrl(task: DownloadTask, fileIndex: Int): String?
}

/**
 * Capability for engines that can dynamically prioritize one active task over others
 * without pausing background downloads.
 */
interface TaskPrioritySchedulable {
    fun setPriorityTask(taskId: String?, throttleBackground: Boolean = false)
}

/**
 * Optional capability for engines that can prioritize or fetch small companion files (such as
 * subtitles inside a multi-file BitTorrent task) while another file is streaming.
 *
 * Backward-compatible with `ENGINE_PLUGIN_API_VERSION = 1`: engines that do not implement this
 * interface are skipped gracefully.
 */
interface CompanionFileSupport {
    /**
     * Best-effort priority boost for companion [fileIndices] without disrupting the active video.
     */
    fun prioritizeCompanionFiles(task: DownloadTask, fileIndices: List<Int>) {}

    /**
     * Fetches a small companion file (up to [maxBytes]) into [destFile].
     *
     * Engines with exclusive per-task playback scheduling (e.g. a single prior subtask) may raise
     * subtask concurrency or, when [allowBriefPause] is true, briefly switch prior to [fileIndex],
     * and MUST restore [activeVideoFileIndex]'s scheduling state in a `finally` block.
     */
    suspend fun fetchCompanionFile(
        task: DownloadTask,
        fileIndex: Int,
        activeVideoFileIndex: Int,
        destFile: File,
        maxBytes: Long,
        allowBriefPause: Boolean = false,
    ): Result<File> = Result.failure(UnsupportedOperationException("Not supported"))
}

/**
 * Capability for BitTorrent / Magnet engines.
 */
interface TorrentCapability {
    suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata>

    suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutMs: Long = 40_000L,
    ): Result<ParsedTorrentMetadata>

    fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {}

    suspend fun updateSelectedFiles(task: DownloadTask, selectedIndices: List<Int>) {}

    fun setSequentialActive(sequential: Boolean) {}

    fun setWebSeedMirror(taskId: String, mirrorUrl: String?) {}
}
