package com.mgp.app.torrent

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.mgp.app.data.remote.buildMagnetUri
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.isVideoFileName
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.download.DownloadProvider
import com.mgp.app.download.DownloadTaskManager
import com.mgp.gotorrent.gotorrent.Gotorrent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.random.Random

@Serializable
private data class GoParsedFileDto(
    val index: Int = 0,
    val path: String = "",
    val sizeBytes: Long = 0L,
    val isVideo: Boolean = false,
)

@Serializable
private data class GoParsedMetadataDto(
    val infoHash: String = "",
    val title: String = "",
    val totalBytes: Long = 0L,
    val torrentBase64: String = "",
    val files: List<GoParsedFileDto> = emptyList(),
)

@Serializable
private data class GoStatusFileDto(
    val index: Int = 0,
    val path: String = "",
    val sizeBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val selected: Boolean = false,
    val isVideo: Boolean = false,
    val playable: Boolean = false,
)

@Serializable
private data class GoTaskStatusDto(
    val hasMetadata: Boolean = false,
    val title: String = "",
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val downloadSpeedBps: Long = 0L,
    val uploadSpeedBps: Long = 0L,
    val peers: Int = 0,
    val isFinished: Boolean = false,
    val isSeeding: Boolean = false,
    val errorMessage: String? = null,
    val files: List<GoStatusFileDto> = emptyList(),
)

/**
 * Go-backed [DownloadProvider] powered by `github.com/anacrolix/torrent` via `gomobile`.
 * Provides responsive sub-piece streaming [readRange] with immediate seek cancellation.
 */
class AnacrolixEngineManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository? = null,
) : DownloadProvider {

    override val providerType = DownloadProviderType.TORRENT

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val pausedSet = ConcurrentHashMap.newKeySet<String>()
    private val errorMap = ConcurrentHashMap<String, String>()
    private val taskCloudMirrorMap = ConcurrentHashMap<String, String>()
    private val taskMagnetUriMap = ConcurrentHashMap<String, String>()

    @Volatile
    private var dhtEnabledConfig: Boolean = true
    @Volatile
    private var dhtBootstrapConfig: String = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES
    @Volatile
    private var extraTrackersConfig: List<String> = emptyList()
    @Volatile
    private var maxConnectionsConfig: Int = AppSettings.DEFAULT_MAX_CONNECTIONS
    @Volatile
    private var downloadLimitKbpsConfig: Int = 0
    @Volatile
    private var uploadLimitKbpsConfig: Int = 0
    @Volatile
    private var enableUtpConfig: Boolean = false
    @Volatile
    private var forceEncryptionConfig: Boolean = false
    @Volatile
    private var ipv6ModeConfig: Ipv6Mode = Ipv6Mode.AUTO
    @Volatile
    private var webSeedEnabledConfig: Boolean = true
    @Volatile
    private var cloudSeedBaseUrlConfig: String = ""
    @Volatile
    private var storageModeConfig: DownloadStorageMode = DownloadStorageMode.PRIVATE
    @Volatile
    private var configLoadedFromRepo: Boolean = false
    @Volatile
    private var cachedListenPort: Int = 0

    private val metadataCacheDir: File
        get() = File(context.filesDir, "torrents").apply { mkdirs() }

    private val anacrolixMetaDir: File
        get() = File(context.filesDir, "anacrolix_meta").apply { mkdirs() }

    override fun canHandle(uri: String): Boolean =
        uri.trim().startsWith("magnet:", ignoreCase = true)

    fun updateStorageMode(mode: DownloadStorageMode) {
        storageModeConfig = mode
    }

    fun resolveDownloadDirectory(): File =
        DownloadTaskManager.resolveAndroidDownloadDirectory(context, storageModeConfig)

    fun availableFreeSpaceBytes(): Long = runCatching {
        StatFs(resolveDownloadDirectory().absolutePath).availableBytes
    }.getOrDefault(0L)

    @Synchronized
    fun start() {
        if (_isRunning.value && runCatching { Gotorrent.isRunning() }.getOrDefault(false)) {
            return
        }
        val port = resolveOrCreateListenPort()
        val disableIpv6 = ipv6ModeConfig == Ipv6Mode.IPV4_ONLY
        val trackersCsv = resolvedTrackers().joinToString(",")
        try {
            Gotorrent.start(
                anacrolixMetaDir.absolutePath,
                resolveDownloadDirectory().absolutePath,
                port.toLong(),
                disableIpv6,
                !enableUtpConfig,
                !dhtEnabledConfig,
                maxConnectionsConfig.toLong(),
                downloadLimitKbpsConfig.toLong(),
                uploadLimitKbpsConfig.toLong(),
                forceEncryptionConfig,
                trackersCsv,
                dhtBootstrapConfig,
            )
            _isRunning.value = runCatching { Gotorrent.isRunning() }.getOrDefault(true)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start anacrolix/torrent engine", t)
            _isRunning.value = false
        }
    }

    @Synchronized
    fun stop() {
        if (!_isRunning.value) return
        try {
            Gotorrent.stop()
        } catch (_: Throwable) {
        }
        _isRunning.value = false
    }

    private suspend fun ensureNetworkConfigSynced() {
        val repo = settingsRepository ?: return
        if (configLoadedFromRepo) return
        val current = runCatching { repo.settings.first() }.getOrNull() ?: return
        storageModeConfig = current.storageMode
        updateNetworkConfig(
            dhtEnabled = current.dhtEnabled,
            dhtBootstrapNodes = current.dhtBootstrapNodes,
            extraTrackers = current.effectiveTrackers,
            maxConnections = current.maxConnections,
            downloadLimitKbps = current.downloadLimitKbps,
            uploadLimitKbps = current.uploadLimitKbps,
            preferTcpSpeed = current.preferTcpSpeed,
            enableUtp = current.enableUtp,
            forceEncryption = current.forceEncryption,
            ipv6Mode = current.ipv6Mode,
            streamingStrategy = current.streamingStrategy,
            webSeedEnabled = current.webSeedEnabled,
            cloudSeedBaseUrl = current.cloudSeedBaseUrl,
        )
    }

    @Synchronized
    fun updateNetworkConfig(
        dhtEnabled: Boolean,
        dhtBootstrapNodes: String,
        extraTrackers: List<String>,
        maxConnections: Int = maxConnectionsConfig,
        downloadLimitKbps: Int = downloadLimitKbpsConfig,
        uploadLimitKbps: Int = uploadLimitKbpsConfig,
        @Suppress("UNUSED_PARAMETER") preferTcpSpeed: Boolean = true,
        enableUtp: Boolean = enableUtpConfig,
        forceEncryption: Boolean = forceEncryptionConfig,
        ipv6Mode: Ipv6Mode = ipv6ModeConfig,
        @Suppress("UNUSED_PARAMETER") streamingStrategy: StreamingStrategy = StreamingStrategy.FAST_SUBPIECE,
        webSeedEnabled: Boolean = webSeedEnabledConfig,
        cloudSeedBaseUrl: String = cloudSeedBaseUrlConfig,
    ) {
        val needRestart = _isRunning.value && (
            dhtEnabledConfig != dhtEnabled ||
                enableUtpConfig != enableUtp ||
                forceEncryptionConfig != forceEncryption ||
                ipv6ModeConfig != ipv6Mode
            )
        dhtEnabledConfig = dhtEnabled
        dhtBootstrapConfig = dhtBootstrapNodes.trim().ifEmpty { AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES }
        extraTrackersConfig = extraTrackers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        maxConnectionsConfig = maxConnections.coerceIn(50, 2000)
        downloadLimitKbpsConfig = downloadLimitKbps.coerceAtLeast(0)
        uploadLimitKbpsConfig = uploadLimitKbps.coerceAtLeast(0)
        enableUtpConfig = enableUtp
        forceEncryptionConfig = forceEncryption
        ipv6ModeConfig = ipv6Mode
        webSeedEnabledConfig = webSeedEnabled
        cloudSeedBaseUrlConfig = cloudSeedBaseUrl.trim()
        configLoadedFromRepo = true

        if (_isRunning.value) {
            if (needRestart) {
                stop()
                start()
            } else {
                try {
                    Gotorrent.updateLimits(
                        maxConnectionsConfig.toLong(),
                        downloadLimitKbpsConfig.toLong(),
                        uploadLimitKbpsConfig.toLong(),
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun updateTaskCloudMirror(taskId: String, mirrorUrl: String?) {
        val hash = taskId.lowercase()
        val normalized = WebSeedHelper.normalizeHttpUrl(mirrorUrl)
        if (normalized != null) {
            taskCloudMirrorMap[hash] = normalized
            try {
                Gotorrent.addWebSeed(hash, normalized)
            } catch (_: Throwable) {
            }
        } else {
            taskCloudMirrorMap.remove(hash)
        }
    }

    fun dhtStatusSummary(): Pair<Boolean, Long> =
        if (_isRunning.value) {
            true to runCatching { Gotorrent.dhtNodeCount() }.getOrDefault(0L)
        } else {
            false to 0L
        }

    fun networkDiagnosticsSummary(): EngineNetworkDiagnostics {
        val (dhtRunning, dhtNodes) = dhtStatusSummary()
        return EngineNetworkDiagnostics(
            dhtRunning = dhtRunning,
            dhtNodes = dhtNodes,
            ipv6Mode = ipv6ModeConfig,
            detectedGlobalIpv6 = null,
            ipv6ProbeReason = "anacrolix/torrent",
            listenInterfaces = "0.0.0.0:${cachedListenPort}",
            boundEndpoints = emptyList(),
        )
    }

    suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutMs: Long = 35_000L,
    ): Result<ParsedTorrentMetadata> = withContext(Dispatchers.IO) {
        runCatching {
            ensureNetworkConfigSynced()
            start()
            val trackersCsv = resolvedTrackers().joinToString(",")
            val rawJson = Gotorrent.fetchMagnetMetadata(magnetUri.trim(), timeoutMs, trackersCsv)
            val dto = json.decodeFromString<GoParsedMetadataDto>(rawJson)
            val torrentBytes = dto.torrentBase64.takeIf { it.isNotEmpty() }?.let {
                Base64.getDecoder().decode(it)
            }
            if (torrentBytes != null && torrentBytes.isNotEmpty() && dto.infoHash.isNotBlank()) {
                writeAtomicBytes(File(metadataCacheDir, "${dto.infoHash.lowercase()}.torrent"), torrentBytes)
            }
            dto.toParsedMetadata(magnetUri.trim(), torrentBytes)
        }
    }

    suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rawJson = Gotorrent.parseTorrentBytes(bytes)
                val dto = json.decodeFromString<GoParsedMetadataDto>(rawJson)
                val hash = dto.infoHash.lowercase()
                if (hash.isNotBlank()) {
                    writeAtomicBytes(File(metadataCacheDir, "$hash.torrent"), bytes)
                }
                val fallbackMagnet = buildMagnetUri(hash, dto.title.ifBlank { hash })
                dto.toParsedMetadata(fallbackMagnet, bytes)
            }
        }

    override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) =
        withContext(Dispatchers.IO) {
            ensureNetworkConfigSynced()
            start()
            val hash = task.infoHash.lowercase()
            pausedSet.remove(hash)
            errorMap.remove(hash)
            if (task.magnetUri.isNotBlank()) {
                taskMagnetUriMap[hash] = task.magnetUri
            }
            WebSeedHelper.normalizeHttpUrl(task.cloudMirrorUrl)?.let {
                taskCloudMirrorMap[hash] = it
            }

            val saveDir = File(task.savePath).takeIf { it.exists() || it.mkdirs() }
                ?: resolveDownloadDirectory()
            val cachedTorrent = File(metadataCacheDir, "$hash.torrent")
            val torrentBytes = if (cachedTorrent.exists() && cachedTorrent.length() > 0L) {
                runCatching { cachedTorrent.readBytes() }.getOrNull()
            } else {
                null
            }
            val selectedCsv = task.selectedFileIndices.joinToString(",")
            val webSeedsCsv = WebSeedHelper.buildCandidateWebSeeds(
                magnetUri = task.magnetUri,
                taskCloudMirrorUrl = task.cloudMirrorUrl ?: taskCloudMirrorMap[hash],
                globalCloudBaseUrl = cloudSeedBaseUrlConfig,
                webSeedEnabled = webSeedEnabledConfig,
            ).joinToString(",")
            val trackersCsv = resolvedTrackers().joinToString(",")

            try {
                Gotorrent.startOrResume(
                    hash,
                    task.magnetUri,
                    torrentBytes,
                    saveDir.absolutePath,
                    selectedCsv,
                    sequential,
                    webSeedsCsv,
                    trackersCsv,
                )
            } catch (t: Throwable) {
                errorMap[hash] = t.message ?: "anacrolix 启动失败"
                throw t
            }
        }

    override suspend fun pause(taskId: String) = withContext(Dispatchers.IO) {
        val hash = taskId.lowercase()
        pausedSet += hash
        try {
            Gotorrent.pause(hash)
        } catch (_: Throwable) {
        }
        Unit
    }

    override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) =
        withContext(Dispatchers.IO) {
            val hash = task.infoHash.lowercase()
            pausedSet.remove(hash)
            errorMap.remove(hash)
            taskCloudMirrorMap.remove(hash)
            taskMagnetUriMap.remove(hash)
            try {
                Gotorrent.remove(hash, deleteLocalFiles)
            } catch (_: Throwable) {
            }
            File(metadataCacheDir, "$hash.torrent").delete()
            File(metadataCacheDir, "$hash.torrent.tmp").delete()
            File(metadataCacheDir, "$hash.resume").delete()
            File(metadataCacheDir, "$hash.resume.tmp").delete()
            if (deleteLocalFiles) {
                val saveDir = File(task.savePath)
                task.files.forEach { entry ->
                    val f = File(saveDir, entry.path)
                    if (f.exists()) f.delete()
                }
                if (task.title.isNotBlank()) {
                    val subDir = File(saveDir, task.title)
                    if (subDir.exists() && subDir.isDirectory) {
                        subDir.deleteRecursively()
                    }
                }
            }
        }

    override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
        withContext(Dispatchers.IO) {
            val hash = task.infoHash.lowercase()
            if (!_isRunning.value) return@withContext task
            val rawJson = runCatching { Gotorrent.getTaskStatus(hash) }.getOrNull()
                ?: return@withContext errorMap[hash]?.let { err ->
                    task.copy(status = TaskStatus.ERROR, errorMessage = err)
                } ?: task

            val dto = runCatching { json.decodeFromString<GoTaskStatusDto>(rawJson) }.getOrNull()
                ?: return@withContext task

            val updatedFiles = if (dto.hasMetadata && dto.files.isNotEmpty()) {
                dto.files.map { f ->
                    TorrentFileEntry(
                        index = f.index,
                        path = f.path,
                        sizeBytes = f.sizeBytes,
                        downloadedBytes = f.downloadedBytes,
                        selected = f.selected,
                        isVideo = f.isVideo,
                        playable = f.playable,
                    )
                }
            } else {
                task.files
            }

            val selectedIndices = updatedFiles.filter { it.selected }.map { it.index }
            val primaryVideo = updatedFiles
                .filter { it.selected && it.isVideo }
                .maxByOrNull { it.sizeBytes }?.path
                ?: updatedFiles.filter { it.isVideo }.maxByOrNull { it.sizeBytes }?.path
                ?: task.primaryMediaFile

            val totalBytes = dto.totalBytes.takeIf { it > 0L } ?: task.totalBytes
            val doneBytes = dto.downloadedBytes.coerceAtLeast(0L)
            val err = dto.errorMessage?.takeIf { it.isNotBlank() } ?: errorMap[hash]

            val mappedStatus = when {
                err != null -> TaskStatus.ERROR
                hash in pausedSet -> TaskStatus.PAUSED
                streamingFileIndex != null -> TaskStatus.STREAMING
                !dto.hasMetadata -> TaskStatus.PARSING
                dto.isFinished || (totalBytes > 0L && doneBytes >= totalBytes) -> TaskStatus.COMPLETED
                updatedFiles.any { it.isVideo && it.playable } -> TaskStatus.PLAYABLE
                dto.downloadSpeedBps > 0L || dto.peers > 0 -> TaskStatus.DOWNLOADING
                else -> TaskStatus.WAITING
            }

            task.copy(
                title = dto.title.takeIf { it.isNotBlank() } ?: task.title,
                totalBytes = totalBytes,
                downloadedBytes = doneBytes,
                downloadSpeedBytes = if (mappedStatus == TaskStatus.PAUSED) 0L else dto.downloadSpeedBps,
                uploadSpeedBytes = if (mappedStatus == TaskStatus.PAUSED) 0L else dto.uploadSpeedBps,
                peers = dto.peers,
                status = mappedStatus,
                selectedFileIndices = selectedIndices.ifEmpty { task.selectedFileIndices },
                primaryMediaFile = primaryVideo,
                files = updatedFiles,
                streamingFileIndex = streamingFileIndex,
                errorMessage = err,
            )
        }

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        val hash = task.infoHash.lowercase()
        val livePath = runCatching { Gotorrent.resolveMediaFilePath(hash, fileIndex.toLong()) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        if (livePath != null) {
            return File(livePath)
        }
        val relPath = task.files.firstOrNull { it.index == fileIndex }?.path
            ?: task.primaryMediaFile
            ?: return null
        val saveDir = task.savePath.ifBlank { resolveDownloadDirectory().absolutePath }
        return File(saveDir, relPath)
    }

    override fun getFileSize(task: DownloadTask, fileIndex: Int): Long {
        val hash = task.infoHash.lowercase()
        val liveSize = runCatching { Gotorrent.getFileSize(hash, fileIndex.toLong()) }.getOrDefault(0L)
        if (liveSize > 0L) return liveSize
        return task.files.firstOrNull { it.index == fileIndex }?.sizeBytes
            ?.takeIf { it > 0L }
            ?: resolveMediaFile(task, fileIndex)?.length()
            ?: 0L
    }

    override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean {
        val hash = task.infoHash.lowercase()
        if (!_isRunning.value) {
            if (task.status != TaskStatus.COMPLETED) return false
            val f = resolveMediaFile(task, fileIndex) ?: return false
            val expected = getFileSize(task, fileIndex)
            return f.exists() && expected > 0L && f.length() >= expected
        }
        return runCatching { Gotorrent.isFilePlayable(hash, fileIndex.toLong()) }.getOrDefault(false)
    }

    override fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean {
        if (!_isRunning.value) return false
        return runCatching {
            Gotorrent.isRangeLocallyReady(
                task.infoHash.lowercase(),
                fileIndex.toLong(),
                startByte,
                length.toLong(),
            )
        }.getOrDefault(false)
    }

    override fun supportsDirectRangeRead(): Boolean = true

    override fun readRange(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): ByteArray? {
        if (!_isRunning.value || isCancelled() || length <= 0) return null
        val hash = task.infoHash.lowercase()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !isCancelled()) {
            if (hash in pausedSet || errorMap[hash] != null) return null
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
            val sliceMs = min(remaining, 1_500L)
            val chunk = try {
                Gotorrent.readRange(hash, fileIndex.toLong(), startByte, length.toLong(), sliceMs)
            } catch (_: Throwable) {
                null
            }
            if (chunk != null && chunk.isNotEmpty()) {
                return chunk
            }
        }
        if (isCancelled()) {
            try {
                Gotorrent.cancelActiveStream(hash, fileIndex.toLong())
            } catch (_: Throwable) {
            }
        }
        return null
    }

    override fun ensureRangeAvailable(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): Boolean = readRange(task, fileIndex, startByte, length, isCancelled, timeoutMs) != null

    override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) {
        if (!_isRunning.value) {
            start()
        }
        try {
            Gotorrent.boostFileForPlayback(task.infoHash.lowercase(), fileIndex.toLong())
        } catch (_: Throwable) {
        }
    }

    override fun setPlaybackPriorityTask(taskId: String?, yieldBackground: Boolean) {
        if (!_isRunning.value) return
        try {
            Gotorrent.setPlaybackPriority(taskId?.trim()?.lowercase().orEmpty(), yieldBackground)
        } catch (_: Throwable) {
        }
    }

    override fun markPaused(taskId: String) {
        pausedSet += taskId.lowercase()
    }

    override fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {
        val hash = infoHash.lowercase()
        if (torrentBytes != null && torrentBytes.isNotEmpty()) {
            writeAtomicBytes(File(metadataCacheDir, "$hash.torrent"), torrentBytes)
        }
    }

    private fun resolvedTrackers(): List<String> =
        NetworkListenHelper.prioritizeTrackers(
            fallbackTrackers = AppSettings.DEFAULT_FALLBACK_TRACKERS,
            extraTrackers = extraTrackersConfig,
        )

    private fun resolveOrCreateListenPort(): Int {
        val existing = cachedListenPort
        if (existing in LISTEN_PORT_MIN..LISTEN_PORT_MAX) return existing
        val portFile = File(anacrolixMetaDir, "listen.port")
        val persisted = runCatching { portFile.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() }
            .getOrNull()
            ?.takeIf { it in LISTEN_PORT_MIN..LISTEN_PORT_MAX }
        val resolved = persisted ?: Random.nextInt(LISTEN_PORT_MIN, LISTEN_PORT_MAX + 1).also { chosen ->
            try {
                writeAtomicBytes(portFile, chosen.toString().toByteArray(StandardCharsets.UTF_8))
            } catch (_: Throwable) {
            }
        }
        cachedListenPort = resolved
        return resolved
    }

    private fun writeAtomicBytes(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun GoParsedMetadataDto.toParsedMetadata(
        magnetUri: String,
        torrentBytes: ByteArray?,
    ): ParsedTorrentMetadata {
        val mapped = files.map { f ->
            TorrentFileEntry(
                index = f.index,
                path = f.path,
                sizeBytes = f.sizeBytes,
                selected = f.isVideo || isVideoFileName(f.path),
                isVideo = f.isVideo || isVideoFileName(f.path),
            )
        }
        val selectedList = if (mapped.any { it.selected }) {
            mapped
        } else {
            val largestIdx = mapped.maxByOrNull { it.sizeBytes }?.index
            mapped.map { it.copy(selected = it.index == largestIdx) }
        }
        return ParsedTorrentMetadata(
            infoHash = infoHash.lowercase(),
            title = title.ifBlank { infoHash },
            magnetUri = magnetUri,
            totalBytes = totalBytes,
            files = selectedList,
            torrentBytes = torrentBytes,
        )
    }

    companion object {
        private const val TAG = "AnacrolixEngineManager"
        private const val LISTEN_PORT_MIN = 20000
        private const val LISTEN_PORT_MAX = 49999
    }
}
