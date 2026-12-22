package com.mgp.app.torrent

import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.download.DownloadProvider
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Runtime router between [TorrentEngineManager] (`libtorrent4j`) and [AnacrolixEngineManager]
 * (`anacrolix/torrent`), allowing users to switch engines cleanly in Settings without restarting.
 */
class TorrentEngineRouter(
    val libtorrent: TorrentEngineManager,
    val anacrolix: AnacrolixEngineManager,
) : DownloadProvider {

    override val providerType = DownloadProviderType.TORRENT

    @Volatile
    var activeEngineType: TorrentEngineType = TorrentEngineType.LIBTORRENT
        private set

    val isRunning: StateFlow<Boolean>
        get() = if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.isRunning
        } else {
            libtorrent.isRunning
        }

    @Synchronized
    fun switchEngine(target: TorrentEngineType): Boolean {
        if (activeEngineType == target) return false
        val prevWasRunning = isRunning.value
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.stop()
        } else {
            libtorrent.stop()
        }
        activeEngineType = target
        if (prevWasRunning) {
            start()
        }
        return true
    }

    fun start() {
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.start()
        } else {
            libtorrent.start()
        }
    }

    fun stop() {
        libtorrent.stop()
        anacrolix.stop()
    }

    fun updateStorageMode(mode: DownloadStorageMode) {
        libtorrent.updateStorageMode(mode)
        anacrolix.updateStorageMode(mode)
    }

    fun availableFreeSpaceBytes(): Long =
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.availableFreeSpaceBytes()
        } else {
            libtorrent.availableFreeSpaceBytes()
        }

    fun updateNetworkConfig(
        dhtEnabled: Boolean,
        dhtBootstrapNodes: String,
        extraTrackers: List<String>,
        maxConnections: Int,
        downloadLimitKbps: Int,
        uploadLimitKbps: Int,
        preferTcpSpeed: Boolean,
        enableUtp: Boolean,
        forceEncryption: Boolean,
        ipv6Mode: Ipv6Mode,
        streamingStrategy: StreamingStrategy,
        webSeedEnabled: Boolean,
        cloudSeedBaseUrl: String,
    ) {
        libtorrent.updateNetworkConfig(
            dhtEnabled = dhtEnabled,
            dhtBootstrapNodes = dhtBootstrapNodes,
            extraTrackers = extraTrackers,
            maxConnections = maxConnections,
            downloadLimitKbps = downloadLimitKbps,
            uploadLimitKbps = uploadLimitKbps,
            preferTcpSpeed = preferTcpSpeed,
            enableUtp = enableUtp,
            forceEncryption = forceEncryption,
            ipv6Mode = ipv6Mode,
            streamingStrategy = streamingStrategy,
            webSeedEnabled = webSeedEnabled,
            cloudSeedBaseUrl = cloudSeedBaseUrl,
        )
        anacrolix.updateNetworkConfig(
            dhtEnabled = dhtEnabled,
            dhtBootstrapNodes = dhtBootstrapNodes,
            extraTrackers = extraTrackers,
            maxConnections = maxConnections,
            downloadLimitKbps = downloadLimitKbps,
            uploadLimitKbps = uploadLimitKbps,
            preferTcpSpeed = preferTcpSpeed,
            enableUtp = enableUtp,
            forceEncryption = forceEncryption,
            ipv6Mode = ipv6Mode,
            streamingStrategy = streamingStrategy,
            webSeedEnabled = webSeedEnabled,
            cloudSeedBaseUrl = cloudSeedBaseUrl,
        )
    }

    fun setSequentialForActiveDownloads(sequential: Boolean) {
        if (activeEngineType == TorrentEngineType.LIBTORRENT) {
            libtorrent.setSequentialForActiveDownloads(sequential)
        }
    }

    fun updateTaskCloudMirror(taskId: String, mirrorUrl: String?) {
        libtorrent.updateTaskCloudMirror(taskId, mirrorUrl)
        anacrolix.updateTaskCloudMirror(taskId, mirrorUrl)
    }

    fun dhtStatusSummary(): Pair<Boolean, Long> =
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.dhtStatusSummary()
        } else {
            libtorrent.dhtStatusSummary()
        }

    fun networkDiagnosticsSummary(): EngineNetworkDiagnostics =
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.networkDiagnosticsSummary()
        } else {
            libtorrent.networkDiagnosticsSummary()
        }

    suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutSeconds: Int = 40,
    ): Result<ParsedTorrentMetadata> =
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.fetchMagnetMetadata(magnetUri, timeoutSeconds.coerceAtLeast(1) * 1000L)
        } else {
            libtorrent.fetchMagnetMetadata(magnetUri, timeoutSeconds)
        }

    suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> =
        if (activeEngineType == TorrentEngineType.ANACROLIX) {
            anacrolix.parseTorrentBytes(bytes)
        } else {
            libtorrent.parseTorrentBytes(bytes)
        }

    private fun currentProvider(): DownloadProvider =
        if (activeEngineType == TorrentEngineType.ANACROLIX) anacrolix else libtorrent

    override fun canHandle(uri: String): Boolean = currentProvider().canHandle(uri)

    override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) =
        currentProvider().startOrResume(task, sequential)

    override suspend fun pause(taskId: String) =
        currentProvider().pause(taskId)

    override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) =
        currentProvider().remove(task, deleteLocalFiles)

    override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
        currentProvider().refreshTask(task, streamingFileIndex)

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? =
        currentProvider().resolveMediaFile(task, fileIndex)

    override fun getFileSize(task: DownloadTask, fileIndex: Int): Long =
        currentProvider().getFileSize(task, fileIndex)

    override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean =
        currentProvider().isFilePlayable(task, fileIndex)

    override fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean = currentProvider().isRangeLocallyReady(task, fileIndex, startByte, length)

    override fun supportsDirectRangeRead(): Boolean =
        currentProvider().supportsDirectRangeRead()

    override fun readRange(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): ByteArray? = currentProvider().readRange(task, fileIndex, startByte, length, isCancelled, timeoutMs)

    override fun ensureRangeAvailable(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): Boolean = currentProvider().ensureRangeAvailable(task, fileIndex, startByte, length, isCancelled, timeoutMs)

    override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) =
        currentProvider().boostFileForPlayback(task, fileIndex)

    override fun setPlaybackPriorityTask(taskId: String?, yieldBackground: Boolean) =
        currentProvider().setPlaybackPriorityTask(taskId, yieldBackground)

    override fun markPaused(taskId: String) {
        libtorrent.markPaused(taskId)
        anacrolix.markPaused(taskId)
    }

    override fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {
        libtorrent.cacheMetadata(infoHash, torrentBytes, selectedIndices)
        anacrolix.cacheMetadata(infoHash, torrentBytes, selectedIndices)
    }
}
