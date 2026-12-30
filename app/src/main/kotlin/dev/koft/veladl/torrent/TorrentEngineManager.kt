package dev.koft.veladl.torrent

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import android.os.StatFs
import android.util.Log
import dev.koft.veladl.domain.model.extractInfoHash
import dev.koft.veladl.domain.model.extractMagnetDisplayName
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.isAutoSelectableSubtitle
import dev.koft.veladl.domain.model.isVideoFileName
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.engine.BuiltinEngineDescriptors
import dev.koft.veladl.engine.CompanionFileSupport
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.resolveAndroidDownloadDirectory
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineDiagnostics
import dev.koft.veladl.engine.EngineNetworkConfig
import dev.koft.veladl.engine.fromSettings
import dev.koft.veladl.engine.TaskStorageLayout
import dev.koft.veladl.engine.WebSeedHelper
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.TaskPrioritySchedulable
import dev.koft.veladl.engine.TorrentCapability
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.BlockFinishedAlert
import org.libtorrent4j.alerts.DhtBootstrapAlert
import org.libtorrent4j.alerts.HashFailedAlert
import org.libtorrent4j.alerts.ListenFailedAlert
import org.libtorrent4j.alerts.ListenSucceededAlert
import org.libtorrent4j.alerts.MetadataFailedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.alert
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet6Address
import java.net.InetAddress
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.min
import kotlin.random.Random

internal object NetworkListenHelper {
    fun isUsablePublicIpv6(addr: Inet6Address): Boolean {
        if (addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress ||
            addr.isAnyLocalAddress ||
            addr.isIPv4CompatibleAddress
        ) {
            return false
        }
        val b = addr.address
        if (b.size != 16) return false
        // Reject Unique Local Addresses (fc00::/7, e.g. fd37::)
        if ((b[0].toInt() and 0xfe) == 0xfc) return false
        // Reject Teredo (2001:0000::/32) and 6to4 (2002::/16)
        if (b[0] == 0x20.toByte() && b[1] == 0x01.toByte() && b[2] == 0x00.toByte() && b[3] == 0x00.toByte()) {
            return false
        }
        if (b[0] == 0x20.toByte() && b[1] == 0x02.toByte()) return false
        // Accept Global Unicast 2000::/3
        return (b[0].toInt() and 0xe0) == 0x20
    }

    fun selectGlobalIpv6(
        addresses: List<InetAddress>,
        hasIpv6DefaultRoute: Boolean,
        isVpnBlackholed: Boolean,
    ): String? {
        if (!hasIpv6DefaultRoute || isVpnBlackholed) return null
        return addresses
            .asSequence()
            .filterIsInstance<Inet6Address>()
            .filter(::isUsablePublicIpv6)
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .firstOrNull { it.isNotBlank() }
    }

    fun buildListenInterfaces(
        port: Int,
        mode: Ipv6Mode,
        detectedGlobalIpv6: String?,
    ): String = when (mode) {
        Ipv6Mode.AUTO -> if (!detectedGlobalIpv6.isNullOrBlank()) {
            "0.0.0.0:$port,[$detectedGlobalIpv6]:$port"
        } else {
            "0.0.0.0:$port"
        }
        Ipv6Mode.DUAL_STACK -> "0.0.0.0:$port,[::]:$port"
        Ipv6Mode.IPV4_ONLY -> "0.0.0.0:$port"
        Ipv6Mode.IPV6_ONLY -> if (!detectedGlobalIpv6.isNullOrBlank()) {
            "[$detectedGlobalIpv6]:$port"
        } else {
            "[::]:$port"
        }
    }

    fun isIpv6Active(mode: Ipv6Mode, detectedGlobalIpv6: String?): Boolean = when (mode) {
        Ipv6Mode.AUTO -> !detectedGlobalIpv6.isNullOrBlank()
        Ipv6Mode.DUAL_STACK, Ipv6Mode.IPV6_ONLY -> true
        Ipv6Mode.IPV4_ONLY -> false
    }

    fun prioritizeTrackers(
        extraTrackers: List<String>,
    ): List<String> {
        fun protocolRank(url: String): Int = when {
            url.startsWith("udp://", ignoreCase = true) -> 0
            url.startsWith("http://", ignoreCase = true) -> 1
            url.startsWith("https://", ignoreCase = true) -> 2
            else -> 3
        }

        fun isSupportedTracker(url: String): Boolean {
            val lower = url.lowercase()
            return (lower.startsWith("udp://") || lower.startsWith("http://") || lower.startsWith("https://")) &&
                !lower.contains("retracker01-msk-virt.corbina.net")
        }

        val seen = HashSet<String>()
        val result = ArrayList<String>()
        extraTrackers
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && isSupportedTracker(it) }
            .sortedBy(::protocolRank)
            .forEach { clean ->
                if (seen.add(clean.lowercase())) {
                    result += clean
                }
            }
        return result
    }

    fun buildEffectiveDhtBootstrapNodes(configured: String, includeIpv6Router: Boolean): String {
        val nodes = configured
            .split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toMutableList()
        if (includeIpv6Router && nodes.none { it.equals(AppSettings.DEFAULT_IPV6_DHT_BOOTSTRAP_NODE, ignoreCase = true) }) {
            nodes += AppSettings.DEFAULT_IPV6_DHT_BOOTSTRAP_NODE
        }
        return nodes.joinToString(",")
    }
}

/**
 * Coordinates `setSequentialRange` and prefetch calls across concurrent player connections
 * (e.g. VLC probing head + tail simultaneously) so sequential piece selection isn't reset
 * on every read or overwritten by short tail probes, while reacting immediately to real seeks.
 */
internal class SequentialRangeCoordinator(
    private val seqWindowAdvancePieces: Int = 4,
    private val seqThrottleMs: Long = 120L,
    private val prefetchThrottleMs: Long = 150L,
    private val seekJumpThresholdPieces: Int = 8,
) {
    internal data class RangeUpdateDecision(
        val updateSequential: Boolean,
        val isSeekJump: Boolean,
    )

    private data class ThrottleState(
        var seqStartPiece: Int = -1,
        var lastSeqUpdateMs: Long = 0L,
        var lastPrefetchPiece: Int = -1,
        var lastPrefetchMs: Long = 0L,
        var boostedStart: Int = -1,
        var boostedEnd: Int = -1,
        var urgentStart: Int = -1,
        var urgentEnd: Int = -1,
    )

    private val lock = Any()
    private val states = HashMap<String, ThrottleState>()

    fun recordBoost(key: String, headStartPiece: Int, nowMs: Long) {
        synchronized(lock) {
            val st = states.getOrPut(key) { ThrottleState() }
            st.seqStartPiece = headStartPiece
            st.lastSeqUpdateMs = nowMs
        }
    }

    fun getAndUpdateBoostedWindow(key: String, newStart: Int, newEnd: Int): IntRange? {
        synchronized(lock) {
            val st = states.getOrPut(key) { ThrottleState() }
            val previous = if (st.boostedStart >= 0 && st.boostedEnd >= st.boostedStart) {
                st.boostedStart..st.boostedEnd
            } else {
                null
            }
            st.boostedStart = newStart
            st.boostedEnd = newEnd
            return previous
        }
    }

    fun getAndUpdateUrgentWindow(key: String, newStart: Int, newEnd: Int): IntRange? {
        synchronized(lock) {
            val st = states.getOrPut(key) { ThrottleState() }
            val previous = if (st.urgentStart >= 0 && st.urgentEnd >= st.urgentStart) {
                st.urgentStart..st.urgentEnd
            } else {
                null
            }
            st.urgentStart = newStart
            st.urgentEnd = newEnd
            return previous
        }
    }

    fun evaluateRangeUpdate(
        key: String,
        firstPiece: Int,
        maxFilePiece: Int,
        tailStartPiece: Int,
        nowMs: Long,
        allowTailSeek: Boolean = false,
    ): RangeUpdateDecision {
        synchronized(lock) {
            val st = states[key]
            val isTailProbe = !allowTailSeek &&
                maxFilePiece > 8 &&
                firstPiece >= tailStartPiece &&
                st != null &&
                st.seqStartPiece in 0 until tailStartPiece
            if (isTailProbe) {
                return RangeUpdateDecision(updateSequential = false, isSeekJump = false)
            }

            if (st == null || st.seqStartPiece < 0) {
                val target = st ?: ThrottleState().also { states[key] = it }
                target.seqStartPiece = firstPiece
                target.lastSeqUpdateMs = nowMs
                return RangeUpdateDecision(updateSequential = true, isSeekJump = false)
            }

            if (firstPiece in st.seqStartPiece..(st.seqStartPiece + seqWindowAdvancePieces)) {
                return RangeUpdateDecision(updateSequential = false, isSeekJump = false)
            }

            val isJump = firstPiece < st.seqStartPiece ||
                firstPiece > (st.seqStartPiece + maxOf(seqWindowAdvancePieces * 2, seekJumpThresholdPieces))

            // Never drop a genuine seek jump due to cooldown; only throttle tiny incremental bumps.
            if (!isJump && (nowMs - st.lastSeqUpdateMs) < seqThrottleMs) {
                return RangeUpdateDecision(updateSequential = false, isSeekJump = false)
            }

            st.seqStartPiece = firstPiece
            st.lastSeqUpdateMs = nowMs
            if (isJump) {
                // Reset prefetch cursor so the new seek destination triggers immediate prefetching.
                st.lastPrefetchPiece = -1
                st.lastPrefetchMs = 0L
            }
            return RangeUpdateDecision(updateSequential = true, isSeekJump = isJump)
        }
    }

    fun shouldUpdateSequentialRange(
        key: String,
        firstPiece: Int,
        maxFilePiece: Int,
        tailStartPiece: Int,
        nowMs: Long,
    ): Boolean = evaluateRangeUpdate(
        key = key,
        firstPiece = firstPiece,
        maxFilePiece = maxFilePiece,
        tailStartPiece = tailStartPiece,
        nowMs = nowMs,
        allowTailSeek = false,
    ).updateSequential

    fun shouldPrefetch(
        key: String,
        nextPiece: Int,
        tailStartPiece: Int,
        maxFilePiece: Int,
        nowMs: Long,
        allowTailSeek: Boolean = false,
    ): Boolean {
        synchronized(lock) {
            val st = states.getOrPut(key) { ThrottleState() }
            val isTailProbe = !allowTailSeek &&
                maxFilePiece > 8 &&
                nextPiece >= tailStartPiece &&
                st.seqStartPiece in 0 until tailStartPiece
            if (isTailProbe) return false

            if (nextPiece > st.lastPrefetchPiece || (nowMs - st.lastPrefetchMs) >= prefetchThrottleMs) {
                st.lastPrefetchPiece = nextPiece
                st.lastPrefetchMs = nowMs
                return true
            }
            return false
        }
    }

    fun clearForHash(infoHash: String) {
        val prefix = "${infoHash.lowercase()}:"
        synchronized(lock) {
            val it = states.keys.iterator()
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) it.remove()
            }
        }
    }
}

internal data class PieceBlockRange(
    val piece: Int,
    val firstBlock: Int,
    val lastBlock: Int,
)

/**
 * Tracks 16 KB sub-piece block completion per (infoHash, pieceIndex) from [BlockFinishedAlert]
 * so seek reads can proceed without waiting for an entire multi-megabyte piece SHA-1 check.
 */
internal class SubpieceBlockTracker {
    private val finishedByHash = ConcurrentHashMap<String, ConcurrentHashMap<Int, BitSet>>()

    fun markBlockFinished(infoHash: String, pieceIndex: Int, blockIndex: Int) {
        if (pieceIndex < 0 || blockIndex < 0) return
        val pieces = finishedByHash.computeIfAbsent(infoHash.lowercase()) { ConcurrentHashMap() }
        val bitSet = pieces.computeIfAbsent(pieceIndex) { BitSet() }
        synchronized(bitSet) {
            bitSet.set(blockIndex)
        }
    }

    fun clearPiece(infoHash: String, pieceIndex: Int) {
        val pieces = finishedByHash[infoHash.lowercase()] ?: return
        pieces.remove(pieceIndex)
    }

    fun clearHash(infoHash: String) {
        finishedByHash.remove(infoHash.lowercase())
    }

    fun clearAll() {
        finishedByHash.clear()
    }

    fun areBlocksFinished(infoHash: String, pieceIndex: Int, firstBlock: Int, lastBlock: Int): Boolean {
        if (firstBlock < 0 || lastBlock < firstBlock) return false
        val bitSet = finishedByHash[infoHash.lowercase()]?.get(pieceIndex) ?: return false
        synchronized(bitSet) {
            for (b in firstBlock..lastBlock) {
                if (!bitSet.get(b)) return false
            }
            return true
        }
    }

    fun isRangeReady(
        infoHash: String,
        ranges: List<PieceBlockRange>,
        pieceHaveFn: (Int) -> Boolean,
    ): Boolean {
        if (ranges.isEmpty()) return false
        for (r in ranges) {
            if (pieceHaveFn(r.piece)) continue
            if (!areBlocksFinished(infoHash, r.piece, r.firstBlock, r.lastBlock)) return false
        }
        return true
    }

    companion object {
        const val BT_BLOCK_BYTES = 16 * 1024

        fun mapOffsetsToPieceBlocks(
            startPiece: Int,
            startInPiece: Int,
            endPiece: Int,
            endInPieceInclusive: Int,
            pieceSizeFn: (Int) -> Int,
        ): List<PieceBlockRange> {
            if (startPiece < 0 || endPiece < startPiece) return emptyList()
            val out = ArrayList<PieceBlockRange>(endPiece - startPiece + 1)
            for (p in startPiece..endPiece) {
                val pSize = pieceSizeFn(p).coerceAtLeast(1)
                val pStart = if (p == startPiece) startInPiece.coerceIn(0, pSize - 1) else 0
                val pEnd = if (p == endPiece) endInPieceInclusive.coerceIn(pStart, pSize - 1) else (pSize - 1)
                out += PieceBlockRange(
                    piece = p,
                    firstBlock = pStart / BT_BLOCK_BYTES,
                    lastBlock = pEnd / BT_BLOCK_BYTES,
                )
            }
            return out
        }
    }
}

/**
 * Pure BitTorrent / Magnet [DownloadEngine] backed by libtorrent4j.
 * Encapsulates manual piece-deadline scheduling, sub-piece block tracking, and disk reads
 * behind [RangeReadable], [TaskPrioritySchedulable], and [TorrentCapability].
 */
@OptIn(ExperimentalAtomicApi::class)
class TorrentEngineManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository? = null,
) : DownloadEngine, RangeReadable, TaskPrioritySchedulable, CompanionFileSupport, TorrentCapability {

    override val descriptor: EngineDescriptor = BuiltinEngineDescriptors.libtorrent

    // Lazy: loading libtorrent4j native libraries and creating SessionManager is expensive (~0.4s),
    // and must never happen during app startup before the first frame is drawn.
    private val sessionManager: SessionManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SessionManager()
    }
    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val desiredSelectionMap = ConcurrentHashMap<String, Set<Int>>()
    private val errorMap = ConcurrentHashMap<String, String>()
    private val pausedSet = ConcurrentHashMap.newKeySet<String>()
    private val previewingHashes = ConcurrentHashMap.newKeySet<String>()
    private val metadataWaiters = ConcurrentHashMap<String, CompletableDeferred<ByteArray>>()
    private val rangeCoordinator = SequentialRangeCoordinator()
    private val blockTracker = SubpieceBlockTracker()
    private val taskCloudMirrorMap = ConcurrentHashMap<String, String>()
    private val taskMagnetUriMap = ConcurrentHashMap<String, String>()

    @Volatile
    private var dhtEnabledConfig: Boolean = true
    @Volatile
    private var dhtBootstrapConfig: String = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES
    @Volatile
    private var extraTrackersConfig: List<String> = emptyList()
    @Volatile
    private var maxConnectionsConfig: Int = 300
    @Volatile
    private var downloadLimitKbpsConfig: Int = 0
    @Volatile
    private var uploadLimitKbpsConfig: Int = 1024
    @Volatile
    private var preferTcpSpeedConfig: Boolean = true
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
    private var lowLatencyStreamingMode: Boolean = false
    @Volatile
    private var lastStreamReadMs: Long = 0L
    @Volatile
    private var prioritizedPlaybackHash: String? = null
    @Volatile
    private var lastStreamBurstMs: Long = 0L
    @Volatile
    private var lastAppliedPolicySignature: String? = null
    private val activeStreamWaiters = AtomicInt(0)
    private val originalHandleLimits = ConcurrentHashMap<String, Pair<Int, Int>>()
    @Volatile
    private var lastSessionStateSaveMs: Long = 0L
    @Volatile
    private var cachedListenPort: Int = 0
    @Volatile
    private var lastAppliedListenInterfaces: String = ""
    @Volatile
    private var lastIpv6ProbeReason: String = "未探测"
    @Volatile
    private var lastDetectedGlobalIpv6: String? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val networkReopenScheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "vela-net-reopen").apply { isDaemon = true }
        }
    private var pendingSocketReopen: ScheduledFuture<*>? = null

    private class PieceSignal {
        val lock = ReentrantLock()
        val available: Condition = lock.newCondition()
    }

    private val pieceSignals = ConcurrentHashMap<String, PieceSignal>()

    private fun signalFor(hash: String): PieceSignal =
        pieceSignals.computeIfAbsent(hash.lowercase()) { PieceSignal() }

    private fun notifyPieceFinished(hash: String) {
        val signal = pieceSignals[hash.lowercase()] ?: return
        signal.lock.withLock {
            signal.available.signalAll()
        }
    }

    private val metadataCacheDir: File
        get() = File(context.filesDir, "torrents").apply { mkdirs() }

    private val magnetScratchDir: File
        get() = File(context.cacheDir, "magnet_meta").apply { mkdirs() }

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.METADATA_FAILED.swig(),
            AlertType.BLOCK_FINISHED.swig(),
            AlertType.HASH_FAILED.swig(),
            AlertType.PIECE_FINISHED.swig(),
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.TORRENT_ERROR.swig(),
            AlertType.TORRENT_FINISHED.swig(),
            AlertType.DHT_BOOTSTRAP.swig(),
            AlertType.LISTEN_SUCCEEDED.swig(),
            AlertType.LISTEN_FAILED.swig(),
        )

        override fun alert(alert: Alert<*>) {
            try {
                when (alert) {
                    is ListenSucceededAlert -> {
                        Log.i(TAG, "Listen OK: ${alert.socketType()} ${alert.address()}:${alert.port()}")
                    }
                    is ListenFailedAlert -> {
                        Log.w(TAG, "Listen failed: ${alert.listenInterface()} (${alert.socketType()}) ${alert.error()?.message}")
                    }
                    is DhtBootstrapAlert -> {
                        Log.i(TAG, "DHT bootstrap complete (nodes=${runCatching { sessionManager.dhtNodes() }.getOrDefault(0L)})")
                        saveSessionStateSafe()
                    }
                    is MetadataFailedAlert -> {
                        val hash = alert.handle()?.takeIf { it.isValid }?.infoHash()?.toHex()?.take(8)
                        Log.w(TAG, "Metadata failed [$hash]: ${alert.error?.message}")
                    }
                    is AddTorrentAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            applyExtraTrackersToHandle(handle)
                            applyWebSeedsToHandle(handle, hash)
                            if (hash in previewingHashes) {
                                handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                                handle.resume()
                            } else {
                                configureHandlePriorities(handle)
                            }
                        }
                    }
                    is MetadataReceivedAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            val bytes = persistTorrentMetadata(handle)
                            if (bytes != null) {
                                metadataWaiters.remove(hash)?.complete(bytes)
                            }
                            applyWebSeedsToHandle(handle, hash)
                            if (hash !in previewingHashes) {
                                configureHandlePriorities(handle)
                            }
                        }
                    }
                    is BlockFinishedAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            blockTracker.markBlockFinished(hash, alert.pieceIndex(), alert.blockIndex())
                            if (activeStreamWaiters.load() > 0) {
                                notifyPieceFinished(hash)
                            }
                        }
                    }
                    is HashFailedAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            blockTracker.clearPiece(hash, alert.pieceIndex())
                        }
                    }
                    is PieceFinishedAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            blockTracker.clearPiece(hash, alert.pieceIndex())
                            notifyPieceFinished(hash)
                        }
                    }
                    is SaveResumeDataAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            try {
                                val vec = libtorrent.write_resume_data_buf_ex(alert.params().swig())
                                val bytes = Vectors.byte_vector2bytes(vec)
                                if (bytes.isNotEmpty()) {
                                    writeAtomicBytes(File(metadataCacheDir, "$hash.resume"), bytes)
                                }
                            } catch (_: Throwable) {
                                // Ignore transient resume serialization failures
                            }
                        }
                    }
                    is TorrentErrorAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            val errMsg = alert.error()?.message ?: "种子任务错误"
                            metadataWaiters.remove(hash)?.completeExceptionally(IllegalStateException(errMsg))
                            if (hash !in previewingHashes) {
                                errorMap[hash] = errMsg
                                notifyPieceFinished(hash)
                            }
                        }
                    }
                    is TorrentFinishedAlert -> {
                        val handle = alert.handle()
                        if (handle.isValid) {
                            val hash = handle.infoHash().toHex().lowercase()
                            errorMap.remove(hash)
                            notifyPieceFinished(hash)
                            if (handle.needSaveResumeData()) {
                                handle.saveResumeData()
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Alert handler error: ${alert.type()}", t)
            }
        }
    }

    override fun canHandle(uri: String): Boolean =
        uri.trim().startsWith("magnet:", ignoreCase = true)

    override fun updateStorageMode(mode: DownloadStorageMode) {
        storageModeConfig = mode
    }

    fun resolveDownloadDirectory(): File =
        resolveAndroidDownloadDirectory(context, storageModeConfig)

    override fun availableFreeSpaceBytes(): Long = runCatching {
        StatFs(resolveDownloadDirectory().absolutePath).availableBytes
    }.getOrDefault(0L)

    private fun buildNetworkSettingsPack(): SettingsPack =
        SettingsPack.defaultSettings().apply {
            // Keep alert_mask intact across both start() and applySettings() so metadata/tracker/DHT alerts are never dropped
            val alertMaskBits = alert.error_notification
                .or_(alert.peer_notification)
                .or_(alert.port_mapping_notification)
                .or_(alert.storage_notification)
                .or_(alert.tracker_notification)
                .or_(alert.connect_notification)
                .or_(alert.status_notification)
                .or_(alert.dht_notification)
                .or_(alert.piece_progress_notification)
                .or_(alert.file_progress_notification)
                .or_(alert.block_progress_notification)
            setInteger(settings_pack.int_types.alert_mask.swigValue(), alertMaskBits.to_int())
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), dhtEnabledConfig)
            setBoolean(settings_pack.bool_types.dht_aggressive_lookups.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
            // libtorrent4j native OpenSSL lacks Android's system CA path; match aria2's lenient HTTPS tracker behavior
            setBoolean(settings_pack.bool_types.validate_https_trackers.swigValue(), false)
            // Avoid Android Netlink RTM_GETROUTE permission errors on API 30+
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            val listenInterfaces = resolveListenInterfaces()
            lastAppliedListenInterfaces = listenInterfaces
            setString(
                settings_pack.string_types.listen_interfaces.swigValue(),
                listenInterfaces,
            )
            setBoolean(settings_pack.bool_types.listen_system_port_fallback.swigValue(), true)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            // Query all trackers/tiers in parallel; prefer UDP for 1-RTT speed while HTTP/HTTPS run concurrently
            setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
            setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
            setBoolean(settings_pack.bool_types.prefer_udp_trackers.swigValue(), true)
            setInteger(settings_pack.int_types.tracker_completion_timeout.swigValue(), 10)
            setInteger(settings_pack.int_types.tracker_receive_timeout.swigValue(), 6)
            setInteger(settings_pack.int_types.stop_tracker_timeout.swigValue(), 2)
            setInteger(settings_pack.int_types.max_concurrent_http_announces.swigValue(), 20)
            // Use deep request pipelines for full-speed downloading, and balanced (not starved)
            // pipelines during streaming/seek so single-task playback stays fast on high-RTT peers.
            setInteger(
                settings_pack.int_types.peer_connect_timeout.swigValue(),
                if (lowLatencyStreamingMode) 10 else 12,
            )
            setInteger(settings_pack.int_types.connection_speed.swigValue(), 80)
            setInteger(settings_pack.int_types.active_downloads.swigValue(), 20)
            setInteger(settings_pack.int_types.active_limit.swigValue(), 100)
            setInteger(settings_pack.int_types.active_dht_limit.swigValue(), 88)
            setInteger(settings_pack.int_types.active_tracker_limit.swigValue(), 1600)
            setInteger(settings_pack.int_types.connections_limit.swigValue(), maxConnectionsConfig.coerceIn(50, 2000))
            setInteger(settings_pack.int_types.download_rate_limit.swigValue(), (downloadLimitKbpsConfig.coerceAtLeast(0)) * 1024)
            setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), (uploadLimitKbpsConfig.coerceAtLeast(0)) * 1024)
            setBoolean(settings_pack.bool_types.rate_limit_ip_overhead.swigValue(), false)
            setInteger(
                settings_pack.int_types.mixed_mode_algorithm.swigValue(),
                if (preferTcpSpeedConfig) {
                    settings_pack.bandwidth_mixed_algo_t.prefer_tcp.swigValue()
                } else {
                    settings_pack.bandwidth_mixed_algo_t.peer_proportional.swigValue()
                },
            )
            // Keep uTP enabled while resolving magnet metadata so NATed uTP-only peers remain reachable
            val allowUtpNow = enableUtpConfig || previewingHashes.isNotEmpty()
            setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), allowUtpNow)
            setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), allowUtpNow)
            setBoolean(settings_pack.bool_types.enable_outgoing_tcp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_incoming_tcp.swigValue(), true)
            val encPolicy = if (forceEncryptionConfig) {
                settings_pack.enc_policy.pe_forced.swigValue()
            } else {
                settings_pack.enc_policy.pe_enabled.swigValue()
            }
            setInteger(settings_pack.int_types.out_enc_policy.swigValue(), encPolicy)
            setInteger(settings_pack.int_types.in_enc_policy.swigValue(), encPolicy)
            setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), false)
            setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), 16)
            setInteger(settings_pack.int_types.num_optimistic_unchoke_slots.swigValue(), 4)
            // Use deep request pipelines for normal full-speed downloading, and balanced pipelines
            // during playback/seek so a single streaming task doesn't starve on high-latency peers.
            setInteger(
                settings_pack.int_types.max_out_request_queue.swigValue(),
                if (lowLatencyStreamingMode) 512 else 1500,
            )
            setInteger(
                settings_pack.int_types.max_allowed_in_request_queue.swigValue(),
                if (lowLatencyStreamingMode) 1000 else 2000,
            )
            setInteger(
                settings_pack.int_types.request_queue_time.swigValue(),
                if (lowLatencyStreamingMode) 2 else 5,
            )
            setInteger(
                settings_pack.int_types.request_timeout.swigValue(),
                if (lowLatencyStreamingMode) 10 else 30,
            )
            setInteger(
                settings_pack.int_types.whole_pieces_threshold.swigValue(),
                if (lowLatencyStreamingMode) 8 else 20,
            )
            setBoolean(
                settings_pack.bool_types.piece_extent_affinity.swigValue(),
                true,
            )
            setInteger(settings_pack.int_types.torrent_connect_boost.swigValue(), 60)
            setInteger(settings_pack.int_types.aio_threads.swigValue(), 8)
            setInteger(settings_pack.int_types.hashing_threads.swigValue(), 4)
            setInteger(settings_pack.int_types.max_queued_disk_bytes.swigValue(), 32 * 1024 * 1024)
            setInteger(settings_pack.int_types.max_peer_recv_buffer_size.swigValue(), 4 * 1024 * 1024)
            setInteger(settings_pack.int_types.send_buffer_watermark.swigValue(), 4 * 1024 * 1024)
            setInteger(settings_pack.int_types.send_buffer_watermark_factor.swigValue(), 150)
            setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), true)
            val ipv6Active = NetworkListenHelper.isIpv6Active(ipv6ModeConfig, lastDetectedGlobalIpv6)
            val bootstrap = NetworkListenHelper.buildEffectiveDhtBootstrapNodes(
                configured = dhtBootstrapConfig,
                includeIpv6Router = ipv6Active,
            )
            if (bootstrap.isNotEmpty()) {
                setString(settings_pack.string_types.dht_bootstrap_nodes.swigValue(), bootstrap)
            }
        }

    private fun resolvedTrackers(): List<String> =
        NetworkListenHelper.prioritizeTrackers(extraTrackers = extraTrackersConfig)

    private fun enrichMagnetUri(magnetUri: String, trackers: List<String>): String {
        val trimmed = magnetUri.trim()
        if (!trimmed.startsWith("magnet:", ignoreCase = true) || trackers.isEmpty()) return trimmed
        val existing = Regex("(?:^|[?&])tr=([^&]+)", RegexOption.IGNORE_CASE)
            .findAll(trimmed)
            .mapNotNull { match ->
                runCatching { match.groupValues[1].decodeURLQueryComponent(plusIsSpace = true) }.getOrNull()
            }
            .map { it.trim().lowercase() }
            .toMutableSet()

        val additions = mutableListOf<String>()
        for (raw in trackers) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            if (existing.add(clean.lowercase())) {
                additions += "tr=${clean.encodeURLParameter(spaceToPlus = true)}"
            }
            if (additions.size >= MAX_INJECTED_TRACKERS) break
        }
        if (additions.isEmpty()) return trimmed
        val separator = if ('?' in trimmed) "&" else "?"
        return "$trimmed$separator${additions.joinToString("&")}"
    }

    private suspend fun ensureNetworkConfigSynced() {
        val repo = settingsRepository ?: return
        if (configLoadedFromRepo) return
        val current = runCatching { repo.settings.first() }.getOrNull() ?: return
        storageModeConfig = current.storageMode
        applyConfig(EngineNetworkConfig.fromSettings(current))
    }

    private fun applyWebSeedsToHandle(handle: TorrentHandle, infoHash: String) {
        if (!handle.isValid) return
        val hash = infoHash.lowercase()
        val magnet = taskMagnetUriMap[hash].orEmpty()
        val explicitMirror = taskCloudMirrorMap[hash]
        val candidates = WebSeedHelper.buildCandidateWebSeeds(
            magnetUri = magnet,
            taskCloudMirrorUrl = explicitMirror,
            globalCloudBaseUrl = cloudSeedBaseUrlConfig,
            webSeedEnabled = webSeedEnabledConfig,
        )
        if (candidates.isEmpty()) return
        val existing = try {
            handle.urlSeeds().map { it.trim() }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
        for (url in candidates) {
            if (url !in existing) {
                try {
                    handle.addUrlSeed(url)
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun setWebSeedMirror(taskId: String, mirrorUrl: String?) {
        val hash = taskId.lowercase()
        val normalized = WebSeedHelper.normalizeHttpUrl(mirrorUrl)
        if (normalized != null) {
            taskCloudMirrorMap[hash] = normalized
        } else {
            taskCloudMirrorMap.remove(hash)
        }
        val handle = findHandle(hash) ?: return
        if (normalized != null) {
            applyWebSeedsToHandle(handle, hash)
        }
    }

    private fun applyExtraTrackersToHandle(handle: TorrentHandle) {
        val extras = resolvedTrackers()
        if (extras.isEmpty() || !handle.isValid) return
        val existingUrls = try {
            handle.trackers().map { it.url().trim().lowercase() }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
        var added = false
        for (url in extras.take(MAX_INJECTED_TRACKERS)) {
            if (url.lowercase() !in existingUrls) {
                try {
                    handle.addTracker(AnnounceEntry(url))
                    added = true
                } catch (_: Throwable) {
                    // Ignore malformed individual tracker entries
                }
            }
        }
        if (added) {
            try {
                handle.forceReannounce()
                if (dhtEnabledConfig) {
                    handle.forceDHTAnnounce()
                }
            } catch (_: Throwable) {
                // Ignore transient handle state errors
            }
        }
    }

    @Synchronized
    override fun applyConfig(config: EngineNetworkConfig) {
        val dhtEnabled = config.dhtEnabled
        val dhtBootstrapNodes = config.dhtBootstrapNodes
        val extraTrackers = config.extraTrackers
        val maxConnections = config.maxConnections
        val downloadLimitKbps = config.downloadLimitKbps
        val uploadLimitKbps = config.uploadLimitKbps
        val preferTcpSpeed = config.preferTcpSpeed
        val enableUtp = config.enableUtp
        val forceEncryption = config.forceEncryption
        val ipv6Mode = config.ipv6Mode
        val webSeedEnabled = config.webSeedEnabled
        val cloudSeedBaseUrl = config.cloudSeedBaseUrl
        dhtEnabledConfig = dhtEnabled
        dhtBootstrapConfig = dhtBootstrapNodes.trim().ifEmpty { AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES }
        extraTrackersConfig = extraTrackers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        maxConnectionsConfig = maxConnections.coerceIn(50, 2000)
        downloadLimitKbpsConfig = downloadLimitKbps.coerceAtLeast(0)
        uploadLimitKbpsConfig = uploadLimitKbps.coerceAtLeast(0)
        preferTcpSpeedConfig = preferTcpSpeed
        enableUtpConfig = enableUtp
        forceEncryptionConfig = forceEncryption
        ipv6ModeConfig = ipv6Mode
        webSeedEnabledConfig = webSeedEnabled
        cloudSeedBaseUrlConfig = cloudSeedBaseUrl.trim()
        configLoadedFromRepo = true
        if (_isRunning.value) {
            val prevListen = lastAppliedListenInterfaces
            try {
                sessionManager.applySettings(buildNetworkSettingsPack())
            } catch (_: Throwable) {
                // Ignore transient session reconfigure failures
            }
            if (prevListen.isNotEmpty() && prevListen != lastAppliedListenInterfaces) {
                try {
                    sessionManager.reopenNetworkSockets()
                } catch (_: Throwable) {
                }
            }
            val swigSession = sessionManager.swig() ?: return
            val handles = swigSession.get_torrents()
            val count = handles.size
            for (i in 0 until count) {
                val h = TorrentHandle(handles.get(i))
                if (h.isValid) {
                    applyExtraTrackersToHandle(h)
                    runCatching { h.infoHash().toHex().lowercase() }.getOrNull()?.let { hash ->
                        applyWebSeedsToHandle(h, hash)
                    }
                }
            }
        }
    }

    @Synchronized
    override fun setSequentialActive(sequential: Boolean) {
        if (!_isRunning.value) return
        val swigSession = sessionManager.swig() ?: return
        val handles = swigSession.get_torrents()
        val count = handles.size
        for (i in 0 until count) {
            val h = TorrentHandle(handles.get(i))
            if (!h.isValid) continue
            val hash = runCatching { h.infoHash().toHex().lowercase() }.getOrNull() ?: continue
            if (hash in previewingHashes) continue
            try {
                if (sequential) {
                    h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                } else {
                    h.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                }
            } catch (_: Throwable) {
                // Ignore transient handle flag errors
            }
        }
    }

    private fun dhtStatusSummary(): Pair<Boolean, Long> =
        if (_isRunning.value) {
            runCatching { sessionManager.isDhtRunning to sessionManager.dhtNodes() }
                .getOrDefault(false to 0L)
        } else {
            false to 0L
        }

    override fun diagnostics(): EngineDiagnostics {
        val listenInterfaces = resolveListenInterfaces()
        val (dhtRunning, dhtNodes) = dhtStatusSummary()
        val endpoints = if (_isRunning.value) {
            runCatching { sessionManager.listenEndpoints().toList() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return EngineDiagnostics(
            engineId = descriptor.id.value,
            isRunning = _isRunning.value,
            dhtRunning = dhtRunning,
            dhtNodes = dhtNodes,
            ipv6Mode = ipv6ModeConfig,
            detectedGlobalIpv6 = lastDetectedGlobalIpv6,
            ipv6ProbeReason = lastIpv6ProbeReason,
            listenInterfaces = listenInterfaces,
            boundEndpoints = endpoints,
        )
    }

    private fun resolveListenInterfaces(): String {
        val port = resolveOrCreateListenPort()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val lp = activeNetwork?.let { runCatching { cm.getLinkProperties(it) }.getOrNull() }

        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val hasIpv6DefaultRoute = lp?.routes?.any { route ->
            val isDefaultV6 = route.isDefaultRoute && route.destination.address is Inet6Address
            if (!isDefaultV6) {
                false
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                route.type == RouteInfo.RTN_UNICAST
            } else {
                true
            }
        } ?: false

        val addresses = lp?.linkAddresses?.map { it.address }.orEmpty()
        val hasAnyUla = addresses.any { addr ->
            addr is Inet6Address && !addr.isLinkLocalAddress && (addr.address.firstOrNull()?.toInt()?.and(0xfe) == 0xfc)
        }
        val isVpnBlackholed = isVpn && !hasIpv6DefaultRoute
        val globalIpv6 = NetworkListenHelper.selectGlobalIpv6(
            addresses = addresses,
            hasIpv6DefaultRoute = hasIpv6DefaultRoute,
            isVpnBlackholed = isVpnBlackholed,
        )

        lastDetectedGlobalIpv6 = globalIpv6
        lastIpv6ProbeReason = when {
            activeNetwork == null -> "无活跃网络"
            globalIpv6 != null -> "公网 IPv6 可用"
            isVpnBlackholed -> "当前 VPN 仅支持 IPv4（已自动屏蔽假双栈）"
            hasAnyUla -> "仅检测到内网 ULA (fd00::/8)，无公网 IPv6"
            !hasIpv6DefaultRoute -> "当前网络无 IPv6 默认路由"
            else -> "未检测到可用公网 IPv6"
        }
        return NetworkListenHelper.buildListenInterfaces(port, ipv6ModeConfig, globalIpv6)
    }

    private val sessionStateFile: File
        get() = File(metadataCacheDir, "session.state")

    private fun saveSessionStateSafe() {
        if (!_isRunning.value) return
        try {
            val state = sessionManager.saveState()
            if (state != null && state.isNotEmpty()) {
                writeAtomicBytes(sessionStateFile, state)
                lastSessionStateSaveMs = System.currentTimeMillis()
            }
        } catch (_: Throwable) {
            // Ignore transient session state save errors
        }
    }

    @Synchronized
    private fun applySettingsSafe() {
        if (!_isRunning.value) return
        try {
            sessionManager.applySettings(buildNetworkSettingsPack())
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun setLowLatencyStreamingMode(enabled: Boolean) {
        if (lowLatencyStreamingMode == enabled) return
        lowLatencyStreamingMode = enabled
        if (_isRunning.value) {
            try {
                sessionManager.applySettings(buildNetworkSettingsPack())
            } catch (_: Throwable) {
            }
        }
    }

    override fun setPriorityTask(taskId: String?, throttleBackground: Boolean) {
        val normalized = taskId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        prioritizedPlaybackHash = normalized
        if (normalized != null && throttleBackground) {
            lastStreamBurstMs = System.currentTimeMillis()
        } else if (normalized == null) {
            lastStreamBurstMs = 0L
            setLowLatencyStreamingMode(false)
        }
        applyPlaybackPriorityPolicy(force = normalized == null)
    }

    private fun isBurstYieldActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        prioritizedPlaybackHash != null &&
            (activeStreamWaiters.load() > 0 || (nowMs - lastStreamBurstMs) < STREAMING_BURST_GRACE_MS)

    @Synchronized
    private fun applyPlaybackPriorityPolicy(force: Boolean = false) {
        if (!_isRunning.value) return
        val swigSession = sessionManager.swig() ?: return
        val handles = swigSession.get_torrents()
        val count = handles.size
        val activeHash = prioritizedPlaybackHash
        val burstYield = isBurstYieldActive()
        val signature = "${activeHash.orEmpty()}:$burstYield:$count:$maxConnectionsConfig:$downloadLimitKbpsConfig"
        if (!force && signature == lastAppliedPolicySignature) return

        val validHandles = ArrayList<Pair<String, TorrentHandle>>(count)
        for (i in 0 until count) {
            val h = TorrentHandle(handles.get(i))
            if (!h.isValid) continue
            val hash = runCatching { h.infoHash().toHex().lowercase() }.getOrNull() ?: continue
            if (hash in previewingHashes) continue
            validHandles += hash to h
        }

        if (activeHash == null) {
            for ((hash, h) in validHandles) {
                val orig = originalHandleLimits.remove(hash) ?: continue
                try {
                    h.swig().set_max_connections(orig.first)
                    h.setDownloadLimit(orig.second)
                } catch (_: Throwable) {
                }
            }
            lastAppliedPolicySignature = signature
            return
        }

        val backgroundCount = validHandles.count { (hash, _) -> hash != activeHash }
        val bgMaxConn = computeBackgroundConnectionCap(maxConnectionsConfig, backgroundCount)
        val bgBurstDlLimit = computeBackgroundBurstLimitBytes(downloadLimitKbpsConfig)

        for ((hash, h) in validHandles) {
            if (hash == activeHash) {
                val orig = originalHandleLimits.remove(hash)
                try {
                    if (orig != null) {
                        h.swig().set_max_connections(orig.first)
                        h.setDownloadLimit(orig.second)
                    }
                    h.queuePositionTop()
                } catch (_: Throwable) {
                }
            } else {
                val prev = originalHandleLimits.getOrPut(hash) {
                    val mc = runCatching { h.swig().max_connections() }.getOrDefault(-1)
                    val dl = runCatching { h.getDownloadLimit() }.getOrDefault(0)
                    mc to dl
                }
                try {
                    h.queuePositionBottom()
                    h.swig().set_max_connections(bgMaxConn)
                    h.setDownloadLimit(if (burstYield) bgBurstDlLimit else prev.second)
                } catch (_: Throwable) {
                }
            }
        }
        lastAppliedPolicySignature = signature
    }

    private fun resolveOrCreateListenPort(): Int {
        val existing = cachedListenPort
        if (existing in LISTEN_PORT_MIN..LISTEN_PORT_MAX) return existing
        val portFile = File(metadataCacheDir, "listen.port")
        val persisted = runCatching { portFile.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() }
            .getOrNull()
            ?.takeIf { it in LISTEN_PORT_MIN..LISTEN_PORT_MAX }
        val resolved = persisted ?: Random.nextInt(LISTEN_PORT_MIN, LISTEN_PORT_MAX + 1).also { chosen ->
            try {
                writeAtomicBytes(portFile, chosen.toString().toByteArray(Charsets.UTF_8))
            } catch (_: Throwable) {
            }
        }
        cachedListenPort = resolved
        return resolved
    }

    private fun registerNetworkCallback() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        if (networkCallback != null) return
        val seenInitial = AtomicBoolean(false)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!seenInitial.compareAndSet(false, true)) {
                    scheduleSocketReopen()
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (seenInitial.load()) {
                    scheduleSocketReopen()
                }
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        if (registered) {
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallback() {
        pendingSocketReopen?.cancel(false)
        pendingSocketReopen = null
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {
        }
    }

    private fun scheduleSocketReopen() {
        if (!_isRunning.value) return
        pendingSocketReopen?.cancel(false)
        pendingSocketReopen = networkReopenScheduler.schedule(
            {
                if (_isRunning.value) {
                    val refreshed = resolveListenInterfaces()
                    if (refreshed != lastAppliedListenInterfaces) {
                        applySettingsSafe()
                    }
                    try {
                        sessionManager.reopenNetworkSockets()
                    } catch (_: Throwable) {
                    }
                }
            },
            NETWORK_REOPEN_DEBOUNCE_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    @Synchronized
    override fun start() {
        if (_isRunning.value) return
        sessionManager.addListener(alertListener)
        val settings = buildNetworkSettingsPack()
        val params = sessionStateFile
            .takeIf { it.exists() && it.length() > 0L }
            ?.let { file ->
                runCatching {
                    SessionParams(file.readBytes()).apply { setSettings(settings) }
                }.getOrNull()
            }
            ?: SessionParams(settings)
        // Use POSIX pread/pwrite instead of libtorrent 2.x mmap_disk_io to avoid FUSE stalls on Android Download/
        params.setPosixDiskIO()
        sessionManager.start(params)
        _isRunning.value = sessionManager.isRunning
        if (_isRunning.value) {
            registerNetworkCallback()
        }
    }

    @Synchronized
    override fun stop() {
        if (!_isRunning.value) return
        unregisterNetworkCallback()
        lowLatencyStreamingMode = false
        lastStreamReadMs = 0L
        prioritizedPlaybackHash = null
        lastStreamBurstMs = 0L
        lastAppliedPolicySignature = null
        activeStreamWaiters.store(0)
        originalHandleLimits.clear()
        blockTracker.clearAll()
        saveSessionStateSafe()
        sessionManager.removeListener(alertListener)
        sessionManager.stop()
        _isRunning.value = false
        pieceSignals.values.forEach { signal ->
            signal.lock.withLock { signal.available.signalAll() }
        }
    }

    override fun markPaused(taskId: String) {
        pausedSet += taskId.lowercase()
    }

    override fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {
        val hash = infoHash.lowercase()
        if (selectedIndices.isNotEmpty()) {
            desiredSelectionMap[hash] = selectedIndices.toSet()
        }
        if (torrentBytes != null && torrentBytes.isNotEmpty()) {
            writeAtomicBytes(File(metadataCacheDir, "$hash.torrent"), torrentBytes)
        }
    }

    override suspend fun updateSelectedFiles(
        task: DownloadTask,
        selectedIndices: List<Int>,
    ): Unit = withContext(Dispatchers.IO) {
        val hash = task.infoHash.lowercase()
        val chosen = selectedIndices.distinct().sorted().toSet()
        if (chosen.isEmpty()) return@withContext
        desiredSelectionMap[hash] = chosen
        val handle = findHandle(hash) ?: return@withContext
        if (!handle.isValid) return@withContext
        configureHandlePriorities(handle)
        val shouldResume = task.status != TaskStatus.COMPLETED &&
            task.status != TaskStatus.PAUSED &&
            task.status != TaskStatus.ERROR &&
            hash !in pausedSet &&
            handle.status().flags().and_(TorrentFlags.PAUSED).non_zero()
        if (shouldResume) {
            handle.resume()
        }
        if (handle.needSaveResumeData()) {
            handle.saveResumeData()
        }
    }

    override suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> =
        withContext(Dispatchers.IO) {
            runCatching {
                val ti = TorrentInfo.bdecode(bytes)
                require(ti.isValid) { "无效的 .torrent 文件" }
                val files = buildDefaultFileEntries(ti)
                val infoHash = ti.infoHash().toHex().lowercase()
                ParsedTorrentMetadata(
                    infoHash = infoHash,
                    title = ti.name().ifBlank { infoHash },
                    magnetUri = "magnet:?xt=urn:btih:$infoHash",
                    totalBytes = ti.totalSize(),
                    files = files,
                    torrentBytes = bytes,
                )
            }
        }

    override suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutMs: Long,
    ): Result<ParsedTorrentMetadata> =
        withContext(Dispatchers.IO) {
            runCatching {
                val effectiveTimeoutMs = timeoutMs.coerceAtLeast(1_000L)
                ensureNetworkConfigSynced()
                start()
                val trimmed = magnetUri.trim()
                val hash = extractInfoHash(trimmed) ?: error("磁力链接缺少有效的 infoHash")

                // Reuse cached or active torrent metadata immediately without hitting DHT
                val cachedFile = File(metadataCacheDir, "$hash.torrent")
                if (cachedFile.exists() && cachedFile.length() > 0L) {
                    val cachedBytes = runCatching { cachedFile.readBytes() }.getOrNull()
                    if (cachedBytes != null) {
                        val parsed = parseTorrentBytes(cachedBytes).getOrNull()
                        if (parsed != null) return@runCatching parsed
                    }
                }

                findHandle(hash)?.let { active ->
                    val existingBytes = persistTorrentMetadata(active)
                    if (existingBytes != null) {
                        val parsed = parseTorrentBytes(existingBytes).getOrNull()
                        if (parsed != null) return@runCatching parsed
                    }
                }

                val deferred = CompletableDeferred<ByteArray>()
                metadataWaiters[hash] = deferred
                val addedPreview = previewingHashes.add(hash)
                if (addedPreview && !enableUtpConfig) {
                    applySettingsSafe()
                }
                val nudgeJob = launch {
                    var elapsedMs = 0L
                    val nudgeAtMs = setOf(2_800L, 6_000L, 12_000L, 20_000L, 30_000L)
                    while (!deferred.isCompleted && elapsedMs < effectiveTimeoutMs) {
                        delay(400L)
                        elapsedMs += 400L
                        val h = findHandle(hash) ?: continue
                        val hasMeta = runCatching { h.status().hasMetadata() }.getOrDefault(false)
                        if (hasMeta) {
                            persistTorrentMetadata(h)?.let { bytes ->
                                deferred.complete(bytes)
                                break
                            }
                        }
                        if (elapsedMs in nudgeAtMs) {
                            try {
                                h.unsetFlags(TorrentFlags.AUTO_MANAGED)
                                h.resume()
                                applyExtraTrackersToHandle(h)
                                h.forceReannounce()
                                if (dhtEnabledConfig) {
                                    h.forceDHTAnnounce()
                                }
                            } catch (_: Throwable) {
                                // Ignore transient handle errors
                            }
                        }
                    }
                }
                try {
                    val enriched = enrichMagnetUri(trimmed, resolvedTrackers())
                    val existing = findHandle(hash)
                    if (existing != null) {
                        applyExtraTrackersToHandle(existing)
                        try {
                            existing.unsetFlags(TorrentFlags.AUTO_MANAGED)
                            existing.resume()
                            existing.forceReannounce()
                            if (dhtEnabledConfig) existing.forceDHTAnnounce()
                        } catch (_: Throwable) {
                        }
                    } else {
                        sessionManager.download(enriched, magnetScratchDir, TorrentFlags.UPLOAD_MODE)
                    }
                    val rawBytes = withTimeoutOrNull(effectiveTimeoutMs) {
                        deferred.await()
                    } ?: error("解析超时，未收到磁力元数据")
                    val ti = TorrentInfo.bdecode(rawBytes)
                    require(ti.isValid) { "磁力元数据解析失败" }
                    val parsedHash = ti.infoHash().toHex().lowercase()
                    ParsedTorrentMetadata(
                        infoHash = parsedHash,
                        title = ti.name().ifBlank { extractMagnetDisplayName(trimmed) ?: parsedHash },
                        magnetUri = trimmed,
                        totalBytes = ti.totalSize(),
                        files = buildDefaultFileEntries(ti),
                        torrentBytes = rawBytes,
                    )
                } finally {
                    nudgeJob.cancel()
                    metadataWaiters.remove(hash)
                    if (previewingHashes.remove(hash)) {
                        findHandle(hash)?.let { tempHandle ->
                            if (tempHandle.isValid) {
                                sessionManager.remove(tempHandle, SessionHandle.DELETE_PARTFILE)
                            }
                        }
                        if (!enableUtpConfig && previewingHashes.isEmpty()) {
                            applySettingsSafe()
                        }
                    }
                }
            }
        }

    override suspend fun startOrResume(
        task: DownloadTask,
        sequential: Boolean,
        requestHeaders: Map<String, String>,
    ) = withContext(Dispatchers.IO) {
        ensureNetworkConfigSynced()
        start()
        val hash = task.infoHash.lowercase()
        val wasPaused = pausedSet.remove(hash)
        errorMap.remove(hash)
        if (task.magnetUri.isNotBlank()) {
            taskMagnetUriMap[hash] = task.magnetUri
        }
        WebSeedHelper.normalizeHttpUrl(task.cloudMirrorUrl)?.let {
            taskCloudMirrorMap[hash] = it
        }
        if (previewingHashes.remove(hash)) {
            metadataWaiters.remove(hash)?.cancel()
            findHandle(hash)?.let { previewHandle ->
                if (previewHandle.isValid) {
                    sessionManager.remove(previewHandle, SessionHandle.DELETE_PARTFILE)
                }
            }
        }
        val previousSelection = desiredSelectionMap[hash]
        val incomingSelection = task.selectedFileIndices.takeIf { it.isNotEmpty() }?.toSet()
        if (incomingSelection != null) {
            desiredSelectionMap[hash] = incomingSelection
        }

        val existingHandle = findHandle(hash)
        if (existingHandle != null && existingHandle.isValid) {
            val selectionChanged = incomingSelection != null && incomingSelection != previousSelection
            if (wasPaused || selectionChanged || previousSelection == null) {
                configureHandlePriorities(existingHandle)
            }
            if (sequential) {
                existingHandle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                existingHandle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            }
            if (existingHandle.status().flags().and_(TorrentFlags.PAUSED).non_zero() || wasPaused) {
                existingHandle.resume()
            }
            applyWebSeedsToHandle(existingHandle, hash)
            if (prioritizedPlaybackHash != null) {
                applyPlaybackPriorityPolicy(force = true)
            }
            return@withContext
        }

        val downloadRoot = resolveDownloadDirectory()
        val saveDir = TaskStorageLayout.workingDir(downloadRoot, hash).apply { mkdirs() }
        val cachedTorrent = File(metadataCacheDir, "$hash.torrent")
        val cachedResume = File(metadataCacheDir, "$hash.resume").takeIf { it.exists() && it.length() > 0L }
        val flags = buildFlags(sequential = sequential)

        if (cachedTorrent.exists()) {
            val ti = try {
                TorrentInfo(cachedTorrent)
            } catch (_: Throwable) {
                null
            }
            if (ti != null && ti.isValid) {
                val originalRelPaths = (0 until ti.numFiles()).associateWith { idx ->
                    ti.files().filePath(idx)
                }
                val restored = TaskStorageLayout.restoreCompletedFilesToWorkingDir(
                    downloadRoot = downloadRoot,
                    workingDir = saveDir,
                    files = task.files,
                    originalRelPathByIndex = originalRelPaths,
                )
                val selectedSet = incomingSelection
                    ?: desiredSelectionMap[hash]
                    ?: buildDefaultFileEntries(ti).filter { it.selected }.map { it.index }.toSet()
                desiredSelectionMap[hash] = selectedSet
                val priorities = buildPriorityArray(ti, selectedSet)
                val addedWithResume = if (cachedResume != null && !restored) {
                    try {
                        sessionManager.download(ti, saveDir, cachedResume, priorities, null, flags)
                        true
                    } catch (_: Throwable) {
                        cachedResume.delete()
                        false
                    }
                } else {
                    false
                }
                if (!addedWithResume) {
                    sessionManager.download(ti, saveDir, null, priorities, null, flags)
                }
                findHandle(hash)?.let {
                    boostPlayableHeaders(it, ti, selectedSet)
                    applyWebSeedsToHandle(it, hash)
                }
                if (prioritizedPlaybackHash != null) {
                    applyPlaybackPriorityPolicy(force = true)
                }
                return@withContext
            } else {
                // Corrupt cached .torrent; clean up and fall back to magnet URI.
                cachedTorrent.delete()
                cachedResume?.delete()
            }
        }

        val rawMagnet = task.magnetUri.ifBlank { "magnet:?xt=urn:btih:$hash" }
        val enrichedMagnet = enrichMagnetUri(rawMagnet, resolvedTrackers())
        sessionManager.download(enrichedMagnet, saveDir, flags)
        if (prioritizedPlaybackHash != null) {
            applyPlaybackPriorityPolicy(force = true)
        }
    }

    override suspend fun pause(taskId: String) = withContext(Dispatchers.IO) {
        val hash = taskId.lowercase()
        pausedSet += hash
        rangeCoordinator.clearForHash(hash)
        activeCompanionPieces.remove(hash)
        notifyPieceFinished(hash)
        findHandle(hash)?.let { handle ->
            if (handle.isValid) {
                handle.pause()
                if (handle.needSaveResumeData()) {
                    handle.saveResumeData()
                }
            }
        }
        Unit
    }

    override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) = withContext(Dispatchers.IO) {
        val hash = task.infoHash.lowercase()
        pausedSet.remove(hash)
        errorMap.remove(hash)
        desiredSelectionMap.remove(hash)
        originalHandleLimits.remove(hash)
        taskCloudMirrorMap.remove(hash)
        taskMagnetUriMap.remove(hash)
        blockTracker.clearHash(hash)
        if (prioritizedPlaybackHash == hash) {
            prioritizedPlaybackHash = null
            lastStreamBurstMs = 0L
        }
        lastAppliedPolicySignature = null
        rangeCoordinator.clearForHash(hash)
        activeCompanionPieces.remove(hash)
        notifyPieceFinished(hash)
        pieceSignals.remove(hash)

        findHandle(hash)?.let { handle ->
            if (handle.isValid) {
                val flags = if (deleteLocalFiles) {
                    SessionHandle.DELETE_FILES.or_(SessionHandle.DELETE_PARTFILE)
                } else {
                    SessionHandle.DELETE_PARTFILE
                }
                sessionManager.remove(handle, flags)
            }
        }
        File(metadataCacheDir, "$hash.torrent").delete()
        File(metadataCacheDir, "$hash.torrent.tmp").delete()
        File(metadataCacheDir, "$hash.resume").delete()
        File(metadataCacheDir, "$hash.resume.tmp").delete()

        if (deleteLocalFiles) {
            TaskStorageLayout.deleteTaskFiles(
                downloadRoot = resolveDownloadDirectory(),
                infoHash = hash,
                recordedSavePath = task.savePath,
                files = task.files,
            )
        }
    }

    override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
        withContext(Dispatchers.IO) {
            val lastRead = lastStreamReadMs
            val nowMs = System.currentTimeMillis()
            if (lowLatencyStreamingMode &&
                streamingFileIndex == null &&
                lastRead > 0L &&
                (nowMs - lastRead) > STREAMING_PIPELINE_IDLE_MS
            ) {
                setLowLatencyStreamingMode(false)
                if (prioritizedPlaybackHash != null) {
                    prioritizedPlaybackHash = null
                    lastStreamBurstMs = 0L
                }
            }
            if (prioritizedPlaybackHash != null) {
                applyPlaybackPriorityPolicy()
            }
            if (nowMs - lastSessionStateSaveMs >= SESSION_STATE_SAVE_INTERVAL_MS &&
                runCatching { sessionManager.dhtNodes() }.getOrDefault(0L) >= 20L
            ) {
                saveSessionStateSafe()
            }
            val hash = task.infoHash.lowercase()
            val handle = findHandle(hash)
            if (handle == null || !handle.isValid) {
                val err = errorMap[hash]
                return@withContext if (err != null && task.status != TaskStatus.ERROR) {
                    task.copy(status = TaskStatus.ERROR, errorMessage = err)
                } else {
                    task
                }
            }

            if (handle.needSaveResumeData()) {
                handle.saveResumeData()
            }

            val st = handle.status()
            if (hash in pausedSet && !st.flags().and_(TorrentFlags.PAUSED).non_zero()) {
                handle.pause()
            }

            val ti = handle.torrentFile()
            val isFinishedOrSeeding = st.isFinished || st.isSeeding
            val updatedFiles = if (ti != null) {
                val fileProg = try {
                    handle.fileProgress()
                } catch (_: Throwable) {
                    null
                }
                val chosenSet = desiredSelectionMap[hash]
                    ?: task.selectedFileIndices.takeIf { it.isNotEmpty() }?.toSet()
                (0 until ti.numFiles()).map { idx ->
                    val path = ti.files().filePath(idx)
                    val size = ti.files().fileSize(idx)
                    val done = if (fileProg != null && idx < fileProg.size) fileProg[idx] else 0L
                    val isSelected = if (chosenSet != null) {
                        idx in chosenSet
                    } else {
                        handle.filePriority(idx) != Priority.IGNORE
                    }
                    val video = isVideoFileName(path)
                    val playable = video && isFilePlayableInternal(
                        handle = handle,
                        ti = ti,
                        fileIndex = idx,
                        fileProgress = fileProg,
                        isFinishedOrSeeding = isFinishedOrSeeding,
                    )
                    TorrentFileEntry(
                        index = idx,
                        path = path,
                        sizeBytes = size,
                        downloadedBytes = done,
                        selected = isSelected,
                        isVideo = video,
                        playable = playable,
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

            val totalWanted = st.totalWanted().takeIf { it > 0L } ?: task.totalBytes
            val totalWantedDone = st.totalWantedDone().coerceAtLeast(0L)
            val hasIncompleteSelected = updatedFiles.any {
                it.selected && it.sizeBytes > 0L && it.downloadedBytes < it.sizeBytes
            }

            val mappedStatus = when {
                errorMap[hash] != null -> TaskStatus.ERROR
                hash in pausedSet -> TaskStatus.PAUSED
                streamingFileIndex != null -> TaskStatus.STREAMING
                !st.hasMetadata() -> TaskStatus.PARSING
                !hasIncompleteSelected && (isFinishedOrSeeding || (totalWanted > 0L && totalWantedDone >= totalWanted)) -> TaskStatus.COMPLETED
                updatedFiles.any { it.isVideo && it.playable } -> TaskStatus.PLAYABLE
                st.state() == TorrentStatus.State.DOWNLOADING && (st.downloadPayloadRate() > 0 || st.numPeers() > 0) -> TaskStatus.DOWNLOADING
                else -> TaskStatus.WAITING
            }

            val resolvedTitle = ti?.name()?.takeIf { it.isNotBlank() } ?: task.title
            var finalSavePath = handle.savePath().ifBlank { task.savePath }
            var finalFiles = updatedFiles
            if (mappedStatus == TaskStatus.COMPLETED) {
                val downloadRoot = resolveDownloadDirectory()
                val currentSaveDir = File(finalSavePath)
                if (TaskStorageLayout.isWorkingDir(downloadRoot, currentSaveDir)) {
                    sessionManager.remove(handle, SessionHandle.DELETE_PARTFILE)
                    File(metadataCacheDir, "$hash.resume").delete()
                    File(metadataCacheDir, "$hash.resume.tmp").delete()
                    val finalized = TaskStorageLayout.finalizeCompletedTask(
                        downloadRoot = downloadRoot,
                        workingDir = currentSaveDir,
                        taskTitle = resolvedTitle,
                        files = updatedFiles,
                    )
                    finalSavePath = finalized.finalSaveDir.absolutePath
                    finalFiles = finalized.updatedFiles
                }
            }
            val finalPrimaryVideo = finalFiles
                .filter { it.selected && it.isVideo }
                .maxByOrNull { it.sizeBytes }?.path
                ?: finalFiles.filter { it.isVideo }.maxByOrNull { it.sizeBytes }?.path
                ?: primaryVideo

            task.copy(
                title = resolvedTitle,
                savePath = finalSavePath,
                totalBytes = totalWanted,
                downloadedBytes = totalWantedDone,
                downloadSpeedBytes = if (mappedStatus == TaskStatus.PAUSED || mappedStatus == TaskStatus.COMPLETED) 0L else st.downloadPayloadRate().toLong(),
                uploadSpeedBytes = if (mappedStatus == TaskStatus.PAUSED) 0L else st.uploadPayloadRate().toLong(),
                peers = st.numPeers(),
                status = mappedStatus,
                selectedFileIndices = selectedIndices,
                primaryMediaFile = finalPrimaryVideo,
                files = finalFiles,
                streamingFileIndex = streamingFileIndex,
                errorMessage = errorMap[hash],
            )
        }

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        val hash = task.infoHash.lowercase()
        val downloadRoot = resolveDownloadDirectory()
        val handle = findHandle(hash)
        val tiPath = if (handle != null && handle.isValid) {
            handle.torrentFile()?.takeIf { fileIndex in 0 until it.numFiles() }?.files()?.filePath(fileIndex)
        } else {
            val torrentFile = File(metadataCacheDir, "$hash.torrent")
            if (torrentFile.exists()) {
                runCatching { TorrentInfo(torrentFile) }.getOrNull()
                    ?.takeIf { fileIndex in 0 until it.numFiles() }
                    ?.files()
                    ?.filePath(fileIndex)
            } else {
                null
            }
        }
        val taskPath = task.files.firstOrNull { it.index == fileIndex }?.path
        val candidates = listOfNotNull(tiPath, taskPath).distinct()
        return TaskStorageLayout.resolveTaskFile(
            downloadRoot = downloadRoot,
            infoHash = hash,
            recordedSavePath = task.savePath,
            relativePaths = candidates,
        )
    }

    override fun getFileSize(task: DownloadTask, fileIndex: Int): Long {
        val hash = task.infoHash.lowercase()
        findHandle(hash)?.let { handle ->
            val ti = if (handle.isValid) handle.torrentFile() else null
            if (ti != null && fileIndex in 0 until ti.numFiles()) {
                return ti.files().fileSize(fileIndex)
            }
        }
        val cached = File(metadataCacheDir, "$hash.torrent")
        if (cached.exists()) {
            val ti = runCatching { TorrentInfo(cached) }.getOrNull()
            if (ti != null && fileIndex in 0 until ti.numFiles()) {
                return ti.files().fileSize(fileIndex)
            }
        }
        return task.files.firstOrNull { it.index == fileIndex }?.sizeBytes
            ?.takeIf { it > 0L }
            ?: resolveMediaFile(task, fileIndex)?.length()
            ?: 0L
    }

    private fun isFilePlayableInternal(
        handle: TorrentHandle,
        ti: TorrentInfo,
        fileIndex: Int,
        fileProgress: LongArray?,
        isFinishedOrSeeding: Boolean,
    ): Boolean {
        if (fileIndex !in 0 until ti.numFiles()) return false
        val fileSize = ti.files().fileSize(fileIndex)
        if (fileSize <= 0L) return false

        if (fileProgress != null && fileIndex < fileProgress.size && fileProgress[fileIndex] >= fileSize) {
            return true
        }
        if (isFinishedOrSeeding) {
            return true
        }

        val headSpan = min(HEAD_PLAYABLE_BYTES, fileSize).toInt().coerceAtLeast(1)
        val tailSpan = min(TAIL_PLAYABLE_BYTES, fileSize).toInt().coerceAtLeast(1)
        val headStartPiece = ti.mapFile(fileIndex, 0L, 1).piece()
        val headEndPiece = ti.mapFile(fileIndex, (headSpan - 1).toLong(), 1).piece()
        val tailStartPiece = ti.mapFile(fileIndex, (fileSize - tailSpan).coerceAtLeast(0L), 1).piece()
        val tailEndPiece = ti.mapFile(fileIndex, (fileSize - 1L).coerceAtLeast(0L), 1).piece()

        for (p in headStartPiece..headEndPiece) {
            if (!handle.havePiece(p)) return false
        }
        for (p in tailStartPiece..tailEndPiece) {
            if (!handle.havePiece(p)) return false
        }
        return true
    }

    override fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean {
        val hash = task.infoHash.lowercase()
        val file = resolveMediaFile(task, fileIndex) ?: return false
        val handle = findHandle(hash)
        if (handle == null || !handle.isValid) {
            return task.status == TaskStatus.COMPLETED && file.exists() && file.length() > startByte
        }
        val ti = handle.torrentFile() ?: return false
        if (fileIndex !in 0 until ti.numFiles()) return false
        val fileSize = ti.files().fileSize(fileIndex)
        if (fileSize <= 0L || startByte < 0L || startByte >= fileSize) return false
        val clampedLen = min(length.toLong(), fileSize - startByte).toInt().coerceAtLeast(1)
        if (!file.exists() || file.length() < startByte + clampedLen) return false
        val startReq = ti.mapFile(fileIndex, startByte, 1)
        val endReq = ti.mapFile(fileIndex, startByte + clampedLen - 1L, 1)
        val firstPiece = startReq.piece()
        val lastPiece = endReq.piece()
        if ((firstPiece..lastPiece).all { handle.havePiece(it) }) return true
        val pieceBlocks = SubpieceBlockTracker.mapOffsetsToPieceBlocks(
            startPiece = firstPiece,
            startInPiece = startReq.start(),
            endPiece = lastPiece,
            endInPieceInclusive = endReq.start(),
            pieceSizeFn = { p -> ti.pieceSize(p) },
        )
        return blockTracker.isRangeReady(hash, pieceBlocks) { handle.havePiece(it) } &&
            !hasPendingDiskWrites(handle, firstPiece, lastPiece)
    }

    private fun hasPendingDiskWrites(handle: TorrentHandle, firstPiece: Int, lastPiece: Int): Boolean =
        try {
            handle.getDownloadQueue().any { info ->
                info.pieceIndex() in firstPiece..lastPiece && info.writing() > 0
            }
        } catch (_: Throwable) {
            false
        }

    override fun readRange(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): ByteArray? {
        if (startByte < 0L || length <= 0 || isCancelled()) return null
        val file = resolveMediaFile(task, fileIndex) ?: return null
        val fileSize = getFileSize(task, fileIndex)
        val clampedLen = if (fileSize > 0L) {
            if (startByte >= fileSize) return null
            min(length.toLong(), fileSize - startByte).toInt()
        } else {
            length
        }
        if (clampedLen <= 0) return null

        val ready = ensureRangeAvailable(
            task = task,
            fileIndex = fileIndex,
            startByte = startByte,
            length = clampedLen,
            isCancelled = isCancelled,
            timeoutMs = timeoutMs,
        )
        if (!ready || isCancelled() || !file.exists()) return null

        return try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(startByte)
                val buf = ByteArray(clampedLen)
                var totalRead = 0
                while (totalRead < clampedLen && !isCancelled()) {
                    val n = raf.read(buf, totalRead, clampedLen - totalRead)
                    if (n <= 0) break
                    totalRead += n
                }
                when {
                    totalRead <= 0 -> null
                    totalRead == buf.size -> buf
                    else -> buf.copyOf(totalRead)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureRangeAvailable(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
        isCancelled: () -> Boolean,
        timeoutMs: Long,
    ): Boolean {
        val hash = task.infoHash.lowercase()
        val file = resolveMediaFile(task, fileIndex) ?: return false
        val handle = findHandle(hash)
        if (handle == null || !handle.isValid) {
            // Only serve directly from disk when task is verified COMPLETED (sparse files have logical length without data).
            return task.status == TaskStatus.COMPLETED && file.exists() && file.length() > startByte
        }
        val ti = handle.torrentFile() ?: return false
        if (fileIndex !in 0 until ti.numFiles()) return false
        val fileSize = ti.files().fileSize(fileIndex)
        if (fileSize <= 0L || startByte < 0L || startByte >= fileSize) return false

        val clampedLen = min(length.toLong(), fileSize - startByte).toInt().coerceAtLeast(1)
        val startReq = ti.mapFile(fileIndex, startByte, 1)
        val endReq = ti.mapFile(fileIndex, startByte + clampedLen - 1L, 1)
        val firstPiece = startReq.piece()
        val lastPiece = endReq.piece()
        val pieceBlocks = SubpieceBlockTracker.mapOffsetsToPieceBlocks(
            startPiece = firstPiece,
            startInPiece = startReq.start(),
            endPiece = lastPiece,
            endInPieceInclusive = endReq.start(),
            pieceSizeFn = { p -> ti.pieceSize(p) },
        )
        val maxFilePiece = ti.mapFile(fileIndex, (fileSize - 1L).coerceAtLeast(0L), 1).piece()
        val tailOffset = (fileSize - min(TAIL_PLAYABLE_BYTES, fileSize)).coerceAtLeast(0L)
        val tailStartPiece = ti.mapFile(fileIndex, tailOffset, 1).piece()
        val coordKey = "$hash:$fileIndex"
        val now = System.currentTimeMillis()
        val isLargeStreamRead = clampedLen >= 64 * 1024 || lowLatencyStreamingMode
        lastStreamReadMs = now
        if (!lowLatencyStreamingMode) {
            setLowLatencyStreamingMode(true)
        }
        if (isLargeStreamRead && prioritizedPlaybackHash == null) {
            prioritizedPlaybackHash = hash
        }

        if (handle.filePriority(fileIndex) == Priority.IGNORE) {
            handle.filePriority(fileIndex, Priority.DEFAULT)
        }

        val decision = rangeCoordinator.evaluateRangeUpdate(
            key = coordKey,
            firstPiece = firstPiece,
            maxFilePiece = maxFilePiece,
            tailStartPiece = tailStartPiece,
            nowMs = now,
            allowTailSeek = isLargeStreamRead,
        )
        if (decision.updateSequential) {
            if (decision.isSeekJump) {
                try {
                    handle.clearPieceDeadlines()
                } catch (_: Throwable) {
                }
                // Preserve TOP_PRIORITY deadlines on companion subtitle pieces across video seeks.
                reapplyCompanionPieceDeadlines(handle, hash)
                val newWindowEnd = min(lastPiece + computePrefetchPieceCount(ti), maxFilePiece)
                val previousWindow = rangeCoordinator.getAndUpdateBoostedWindow(
                    key = coordKey,
                    newStart = firstPiece,
                    newEnd = newWindowEnd,
                )
                val previousUrgent = rangeCoordinator.getAndUpdateUrgentWindow(
                    key = coordKey,
                    newStart = firstPiece,
                    newEnd = lastPiece,
                )
                val resetToDefault = { range: IntRange? ->
                    if (range != null) {
                        for (oldPiece in range) {
                            if (oldPiece !in firstPiece..newWindowEnd && !handle.havePiece(oldPiece)) {
                                if (handle.piecePriority(oldPiece) != Priority.IGNORE) {
                                    handle.piecePriority(oldPiece, Priority.DEFAULT)
                                }
                            }
                        }
                    }
                }
                resetToDefault(previousWindow)
                resetToDefault(previousUrgent)
            }
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            handle.setSequentialRange(firstPiece, maxFilePiece)
        }

        val allHaveInitially = (firstPiece..lastPiece).all { handle.havePiece(it) } ||
            (blockTracker.isRangeReady(hash, pieceBlocks) { handle.havePiece(it) } &&
                !hasPendingDiskWrites(handle, firstPiece, lastPiece))
        if (allHaveInitially && file.exists() && file.length() >= startByte + clampedLen) {
            if (rangeCoordinator.shouldPrefetch(coordKey, lastPiece + 1, tailStartPiece, maxFilePiece, now, allowTailSeek = isLargeStreamRead)) {
                prefetchAhead(handle, ti, coordKey, lastPiece + 1, maxFilePiece)
            }
            return true
        }

        rangeCoordinator.getAndUpdateUrgentWindow(coordKey, firstPiece, lastPiece)
        for (p in firstPiece..lastPiece) {
            if (!handle.havePiece(p)) {
                if (handle.piecePriority(p) != Priority.TOP_PRIORITY) {
                    handle.piecePriority(p, Priority.TOP_PRIORITY)
                }
                handle.setPieceDeadline(p, 0)
            }
        }
        // Only apply read-ahead priorities (without stealing time-critical deadlines from firstPiece..lastPiece)
        if (rangeCoordinator.shouldPrefetch(coordKey, lastPiece + 1, tailStartPiece, maxFilePiece, now, allowTailSeek = isLargeStreamRead)) {
            prefetchAhead(handle, ti, coordKey, lastPiece + 1, maxFilePiece)
        }

        val signal = signalFor(hash)
        val deadline = System.currentTimeMillis() + timeoutMs
        var flushedOnce = false
        lastStreamBurstMs = System.currentTimeMillis()
        activeStreamWaiters.incrementAndFetch()
        applyPlaybackPriorityPolicy()
        try {
            while (System.currentTimeMillis() < deadline && !isCancelled()) {
                if (!handle.isValid || hash in pausedSet || errorMap[hash] != null) {
                    return false
                }
                val wholePiecesReady = (firstPiece..lastPiece).all { handle.havePiece(it) }
                val blocksReady = !wholePiecesReady &&
                    blockTracker.isRangeReady(hash, pieceBlocks) { handle.havePiece(it) }
                if (wholePiecesReady || blocksReady) {
                    val writingPending = blocksReady && hasPendingDiskWrites(handle, firstPiece, lastPiece)
                    if (!writingPending && file.exists() && file.length() >= startByte + clampedLen) {
                        return true
                    }
                    if (!flushedOnce) {
                        flushedOnce = true
                        try {
                            handle.flushCache()
                        } catch (_: Throwable) {
                            // Best-effort flush only when data arrived but OS file write hasn't settled yet
                        }
                    }
                }
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                signal.lock.withLock {
                    signal.available.await(min(remaining, 40L), TimeUnit.MILLISECONDS)
                }
            }
            return false
        } finally {
            activeStreamWaiters.decrementAndFetch()
            lastStreamBurstMs = System.currentTimeMillis()
            applyPlaybackPriorityPolicy()
        }
    }

    override fun prepareFile(task: DownloadTask, fileIndex: Int) {
        if (!_isRunning.value) {
            start()
        }
        val now = System.currentTimeMillis()
        lastStreamReadMs = now
        lastStreamBurstMs = now
        val hash = task.infoHash.lowercase()
        if (prioritizedPlaybackHash == null) {
            prioritizedPlaybackHash = hash
        }
        applyPlaybackPriorityPolicy(force = true)
        val handle = findHandle(hash) ?: return
        val ti = handle.torrentFile() ?: return
        if (fileIndex !in 0 until ti.numFiles()) return
        val size = ti.files().fileSize(fileIndex)
        if (size <= 0L) return

        val headSpan = min(HEAD_PLAYABLE_BYTES, size).toInt().coerceAtLeast(1)
        val tailSpan = min(TAIL_PLAYABLE_BYTES, size).toInt().coerceAtLeast(1)
        val headStart = ti.mapFile(fileIndex, 0L, 1).piece()
        val headEnd = ti.mapFile(fileIndex, (headSpan - 1).toLong(), 1).piece()
        val tailStart = ti.mapFile(fileIndex, (size - tailSpan).coerceAtLeast(0L), 1).piece()
        val tailEnd = ti.mapFile(fileIndex, (size - 1L).coerceAtLeast(0L), 1).piece()

        if (handle.filePriority(fileIndex) == Priority.IGNORE) {
            handle.filePriority(fileIndex, Priority.DEFAULT)
        }
        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        handle.setSequentialRange(headStart, tailEnd)
        val coordKey = "$hash:$fileIndex"
        rangeCoordinator.recordBoost(coordKey, headStart, System.currentTimeMillis())
        rangeCoordinator.getAndUpdateBoostedWindow(coordKey, headStart, headEnd)

        for (p in headStart..headEnd) {
            if (!handle.havePiece(p)) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 0)
            }
        }
        for (p in tailStart..tailEnd) {
            if (!handle.havePiece(p)) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 50)
            }
        }
    }

    private val activeCompanionPieces = java.util.concurrent.ConcurrentHashMap<String, Set<Int>>()

    override fun prioritizeCompanionFiles(task: DownloadTask, fileIndices: List<Int>) {
        boostCompanionFiles(task.infoHash, fileIndices)
    }

    override suspend fun fetchCompanionFile(
        task: DownloadTask,
        fileIndex: Int,
        activeVideoFileIndex: Int,
        destFile: File,
        maxBytes: Long,
        allowBriefPause: Boolean,
    ): Result<File> = withContext(Dispatchers.IO) {
        boostCompanionFiles(task.infoHash, listOf(fileIndex))
        val entry = task.files.firstOrNull { it.index == fileIndex }
            ?: return@withContext Result.failure(IllegalArgumentException("未找到字幕文件"))
        val localFile = resolveMediaFile(task, fileIndex)
        if (localFile != null && localFile.isFile && entry.sizeBytes > 0L && localFile.length() >= entry.sizeBytes) {
            if (localFile.length() > maxBytes) {
                return@withContext Result.failure(IllegalArgumentException("字幕文件过大"))
            }
            return@withContext runCatching {
                destFile.parentFile?.mkdirs()
                localFile.copyTo(destFile, overwrite = true)
                destFile
            }
        }
        Result.failure(UnsupportedOperationException("已提升优先级，等待下载完成"))
    }

    /**
     * Boosts missing pieces for small companion files (such as same-folder subtitles) without
     * altering the active video's sequential range or range coordinator state.
     * Uses TOP_PRIORITY on both file and piece level so libtorrent's async file-priority update
     * cannot downgrade companion pieces back to DEFAULT, and remembers them across seeks.
     */
    fun boostCompanionFiles(infoHash: String, fileIndices: List<Int>) {
        if (fileIndices.isEmpty()) return
        val hash = infoHash.lowercase()
        val handle = findHandle(hash) ?: return
        val ti = handle.torrentFile() ?: return
        val numFiles = ti.numFiles()
        val piecesToBoost = LinkedHashSet<Int>()
        val selectedToAdd = LinkedHashSet<Int>()
        for (fileIndex in fileIndices.distinct()) {
            if (fileIndex !in 0 until numFiles) continue
            val size = ti.files().fileSize(fileIndex)
            if (size <= 0L) continue
            selectedToAdd += fileIndex
            if (handle.filePriority(fileIndex) != Priority.TOP_PRIORITY) {
                handle.filePriority(fileIndex, Priority.TOP_PRIORITY)
            }
            val startPiece = ti.mapFile(fileIndex, 0L, 1).piece()
            val endPiece = ti.mapFile(fileIndex, (size - 1L).coerceAtLeast(0L), 1).piece()
            for (p in startPiece..endPiece) {
                if (piecesToBoost.size >= MAX_COMPANION_BOOST_PIECES) break
                if (!handle.havePiece(p)) {
                    piecesToBoost += p
                }
            }
        }
        if (selectedToAdd.isNotEmpty()) {
            desiredSelectionMap.compute(hash) { _, existing ->
                if (existing == null || existing.isEmpty()) existing else existing + selectedToAdd
            }
        }
        if (piecesToBoost.isEmpty()) {
            activeCompanionPieces.remove(hash)
            return
        }
        activeCompanionPieces[hash] = piecesToBoost
        reapplyCompanionPieceDeadlines(handle, hash)
    }

    private fun reapplyCompanionPieceDeadlines(handle: TorrentHandle, hash: String) {
        val tracked = activeCompanionPieces[hash] ?: return
        if (tracked.isEmpty()) return
        val stillMissing = LinkedHashSet<Int>()
        for (p in tracked) {
            if (!handle.havePiece(p)) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 0)
                stillMissing += p
            }
        }
        if (stillMissing.isEmpty()) {
            activeCompanionPieces.remove(hash)
        } else if (stillMissing.size != tracked.size) {
            activeCompanionPieces[hash] = stillMissing
        }
    }

    private fun computePrefetchPieceCount(ti: TorrentInfo): Int {
        val pieceLen = ti.pieceLength().coerceAtLeast(64 * 1024)
        return (PREFETCH_TARGET_BYTES / pieceLen).toInt().coerceIn(3, 24)
    }

    private fun prefetchAhead(
        handle: TorrentHandle,
        ti: TorrentInfo,
        coordKey: String,
        startPiece: Int,
        maxFilePiece: Int,
    ) {
        if (startPiece > maxFilePiece) return
        val end = min(startPiece + computePrefetchPieceCount(ti) - 1, maxFilePiece)
        rangeCoordinator.getAndUpdateBoostedWindow(coordKey, startPiece, end)
        for (p in startPiece..end) {
            if (!handle.havePiece(p) && handle.piecePriority(p) != Priority.TOP_PRIORITY) {
                handle.piecePriority(p, Priority.SIX)
            }
        }
    }

    private fun configureHandlePriorities(handle: TorrentHandle) {
        val hash = handle.infoHash().toHex().lowercase()
        val ti = handle.torrentFile() ?: return
        val desired = desiredSelectionMap[hash] ?: run {
            val defaultIndices = (0 until ti.numFiles())
                .filter { idx ->
                    val path = ti.files().filePath(idx)
                    val size = ti.files().fileSize(idx)
                    isVideoFileName(path) || isAutoSelectableSubtitle(path, size)
                }
                .toSet()
                .ifEmpty {
                    listOfNotNull(
                        (0 until ti.numFiles()).maxByOrNull { ti.files().fileSize(it) },
                    ).toSet()
                }
            desiredSelectionMap[hash] = defaultIndices
            defaultIndices
        }

        val priorities = buildPriorityArray(ti, desired)
        handle.prioritizeFiles(priorities)
        boostPlayableHeaders(handle, ti, desired)
    }

    private fun boostPlayableHeaders(handle: TorrentHandle, ti: TorrentInfo, selected: Set<Int>) {
        val targetVideo = selected
            .filter { it in 0 until ti.numFiles() && isVideoFileName(ti.files().filePath(it)) }
            .maxByOrNull { ti.files().fileSize(it) } ?: return
        val size = ti.files().fileSize(targetVideo)
        if (size <= 0L) return

        val headSpan = min(HEAD_PLAYABLE_BYTES, size).toInt().coerceAtLeast(1)
        val tailSpan = min(TAIL_PLAYABLE_BYTES, size).toInt().coerceAtLeast(1)
        val headStart = ti.mapFile(targetVideo, 0L, 1).piece()
        val headEnd = ti.mapFile(targetVideo, (headSpan - 1).toLong(), 1).piece()
        val tailStart = ti.mapFile(targetVideo, (size - tailSpan).coerceAtLeast(0L), 1).piece()
        val tailEnd = ti.mapFile(targetVideo, (size - 1L).coerceAtLeast(0L), 1).piece()

        for (p in headStart..headEnd) {
            if (!handle.havePiece(p)) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 50)
            }
        }
        for (p in tailStart..tailEnd) {
            if (!handle.havePiece(p)) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 100)
            }
        }
    }

    private fun buildPriorityArray(ti: TorrentInfo, selected: Set<Int>): Array<Priority> {
        val n = ti.numFiles()
        return Array(n) { idx ->
            if (selected.isEmpty() || idx in selected) Priority.DEFAULT else Priority.IGNORE
        }
    }

    private fun buildDefaultFileEntries(ti: TorrentInfo): List<TorrentFileEntry> {
        val files = (0 until ti.numFiles()).map { idx ->
            val path = ti.files().filePath(idx)
            val size = ti.files().fileSize(idx)
            val video = isVideoFileName(path)
            val subtitle = isAutoSelectableSubtitle(path, size)
            TorrentFileEntry(
                index = idx,
                path = path,
                sizeBytes = size,
                selected = video || subtitle,
                isVideo = video,
            )
        }
        return if (files.any { it.selected }) {
            files
        } else {
            val largestIdx = files.maxByOrNull { it.sizeBytes }?.index
            files.map { it.copy(selected = it.index == largestIdx) }
        }
    }

    private fun persistTorrentMetadata(handle: TorrentHandle): ByteArray? {
        val ti = handle.torrentFile() ?: return null
        val hash = handle.infoHash().toHex().lowercase()
        val outFile = File(metadataCacheDir, "$hash.torrent")
        if (outFile.exists() && outFile.length() > 0L) {
            return runCatching { outFile.readBytes() }.getOrNull()
        }
        return try {
            val params = org.libtorrent4j.swig.add_torrent_params().apply {
                set_ti(ti.swig())
            }
            val vec = libtorrent.write_torrent_file_buf_ex(params)
            val bytes = Vectors.byte_vector2bytes(vec)
            if (bytes.isNotEmpty()) {
                writeAtomicBytes(outFile, bytes)
                bytes
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeAtomicBytes(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun findHandle(infoHashHex: String): TorrentHandle? {
        if (!_isRunning.value) return null
        val sha = runCatching { Sha1Hash.parseHex(infoHashHex) }.getOrNull() ?: return null
        val handle = sessionManager.find(sha)
        return if (handle != null && handle.isValid) handle else null
    }

    private fun buildFlags(sequential: Boolean): torrent_flags_t {
        var flags = torrent_flags_t()
        if (sequential) flags = flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        return flags
    }

    companion object {
        private const val TAG = "TorrentEngineManager"
        private const val HEAD_PLAYABLE_BYTES = 8L * 1024L * 1024L
        private const val TAIL_PLAYABLE_BYTES = 2L * 1024L * 1024L
        private const val PREFETCH_TARGET_BYTES = 16L * 1024L * 1024L
        private const val MAX_COMPANION_BOOST_PIECES = 64
        private const val MAX_INJECTED_TRACKERS = 48
        private const val LISTEN_PORT_MIN = 20000
        private const val LISTEN_PORT_MAX = 49999
        private const val STREAMING_PIPELINE_IDLE_MS = 15_000L
        private const val STREAMING_BURST_GRACE_MS = 3_000L
        private const val BACKGROUND_BURST_DOWNLOAD_LIMIT_BYTES = 128 * 1024
        private const val NETWORK_REOPEN_DEBOUNCE_MS = 600L
        private const val SESSION_STATE_SAVE_INTERVAL_MS = 60_000L

        internal fun computeBackgroundConnectionCap(
            maxConnections: Int,
            backgroundCount: Int,
        ): Int {
            val safeGlobal = maxConnections.coerceIn(50, 2000)
            val divisor = (backgroundCount + 2).coerceAtLeast(4)
            return (safeGlobal / divisor).coerceIn(12, 48)
        }

        internal fun computeBackgroundBurstLimitBytes(globalDownloadLimitKbps: Int): Int =
            if (globalDownloadLimitKbps > 0) {
                min(
                    BACKGROUND_BURST_DOWNLOAD_LIMIT_BYTES,
                    maxOf(32 * 1024, (globalDownloadLimitKbps * 1024) / 5),
                )
            } else {
                BACKGROUND_BURST_DOWNLOAD_LIMIT_BYTES
            }
    }
}
