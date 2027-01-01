package dev.koft.veladl.desktop.engine

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.extractInfoHash
import dev.koft.veladl.domain.model.extractMagnetDisplayName
import dev.koft.veladl.domain.model.isVideoFileName
import dev.koft.veladl.engine.BuiltinEngineDescriptors
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineDiagnostics
import dev.koft.veladl.engine.EngineNetworkConfig
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.TaskPrioritySchedulable
import dev.koft.veladl.engine.TaskStorageLayout
import dev.koft.veladl.engine.TorrentCapability
import dev.koft.veladl.engine.WebSeedHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.ktor.http.encodeURLParameter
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
import org.libtorrent4j.alerts.DhtBootstrapAlert
import org.libtorrent4j.alerts.MetadataFailedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.alert
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet6Address
import java.net.NetworkInterface
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Logger
import kotlin.math.min

/**
 * Pure-JVM Desktop BitTorrent/Magnet engine powered by `libtorrent4j` (`macos-arm64`,
 * `linux-x64`, `windows-x64`). Shares [EngineDescriptor], [EngineNetworkConfig], and
 * [TorrentCapability] contracts from `:engine-api-core`.
 */
class DesktopTorrentEngine(
    private val fastResumeDir: File,
    private val downloadDirProvider: () -> File,
) : DownloadEngine, TorrentCapability, RangeReadable, TaskPrioritySchedulable {
    override val descriptor: EngineDescriptor = BuiltinEngineDescriptors.libtorrent

    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val sessionLock = Any()
    private var sessionManager: SessionManager? = null
    private val torrentBytesCache = ConcurrentHashMap<String, ByteArray>()
    private val selectedIndicesCache = ConcurrentHashMap<String, List<Int>>()
    private val pausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val previewWaiters = ConcurrentHashMap<String, CompletableDeferred<Result<ParsedTorrentMetadata>>>()
    private val lastErrors = ConcurrentHashMap<String, String>()
    private val dhtBootstrapped = MutableStateFlow(false)

    @Volatile
    private var networkConfig = EngineNetworkConfig()

    @Volatile
    private var sequentialGlobal = false

    private val priorityTaskHash = AtomicReference<String?>(null)

    @Volatile
    private var nativeStatus: String = "未加载"

    @Volatile
    private var lastBoundInterfaces: String = "0.0.0.0:0,[::]:0"

    private fun ensureNativeLibraryPath(): Result<Unit> = synchronized(nativeLock) {
        runCatching {
            val existingPath = System.getProperty("libtorrent4j.jni.path")
            if (!existingPath.isNullOrBlank() && File(existingPath).isFile) return@runCatching
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            val arch = System.getProperty("os.arch").orEmpty().lowercase()
            val (resourcePath, fileName) = when {
                ("mac" in osName || "darwin" in osName) && (arch == "aarch64" || arch == "arm64") ->
                    "/lib/arm64/libtorrent4j.dylib" to "libtorrent4j.dylib"
                "linux" in osName && (arch == "amd64" || arch == "x86_64") ->
                    "/lib/x86_64/libtorrent4j.so" to "libtorrent4j.so"
                "win" in osName && (arch == "amd64" || arch == "x86_64") ->
                    "/lib/x86_64/libtorrent4j.dll" to "libtorrent4j.dll"
                else -> throw UnsupportedOperationException("No bundled libtorrent4j binary for $osName/$arch")
            }
            val stream = javaClass.getResourceAsStream(resourcePath)
                ?: throw IllegalStateException("Missing bundled native library resource: $resourcePath")
            val nativesDir = File(fastResumeDir.parentFile ?: fastResumeDir, "natives").apply { mkdirs() }
            val target = File(nativesDir, fileName)
            val bytes = stream.use { it.readBytes() }
            val expectedSha = sha256Hex(bytes)
            val upToDate = target.isFile &&
                target.length() == bytes.size.toLong() &&
                runCatching { sha256Hex(target.readBytes()) == expectedSha }.getOrDefault(false)
            if (!upToDate) {
                val tmp = File(nativesDir, "$fileName.${UUID.randomUUID()}.tmp")
                try {
                    tmp.writeBytes(bytes)
                    try {
                        Files.move(
                            tmp.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            }
            System.setProperty("libtorrent4j.jni.path", target.absolutePath)
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun persistTorrentFile(hash: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        runCatching {
            fastResumeDir.mkdirs()
            val target = File(fastResumeDir, "$hash.torrent")
            val tmp = File(fastResumeDir, "$hash.${UUID.randomUUID()}.torrent.tmp")
            try {
                tmp.writeBytes(bytes)
                try {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    private fun loadTorrentBytes(hash: String): ByteArray? {
        torrentBytesCache[hash]?.let { return it }
        val file = File(fastResumeDir, "$hash.torrent")
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { file.readBytes() }.getOrNull()?.also { torrentBytesCache[hash] = it }
    }

    fun nativeVersion(): Result<String> = runCatching {
        ensureNativeLibraryPath().getOrThrow()
        val ver = libtorrent.version()
        nativeStatus = "libtorrent $ver"
        ver
    }.onFailure { err ->
        nativeStatus = "加载失败: ${err.message ?: err.javaClass.simpleName}"
    }

    fun nativeLoadStatus(): String = nativeStatus

    private fun ensureSession(): SessionManager {
        synchronized(sessionLock) {
            sessionManager?.let {
                if (it.isRunning) return it
            }
            ensureNativeLibraryPath().getOrThrow()
            val sm = SessionManager()
            sm.addListener(alertListener)
            val stateFile = File(fastResumeDir, "session.state")
            val settings = buildNetworkSettingsPack()
            val params = if (stateFile.isFile && stateFile.length() > 0L) {
                runCatching {
                    SessionParams(stateFile.readBytes()).apply { setSettings(settings) }
                }.getOrElse { SessionParams(settings) }
            } else {
                SessionParams(settings)
            }
            // Use POSIX pread/pwrite instead of libtorrent 2.x mmap_disk_io so libtorrent never
            // replaces the JVM's process-wide SIGSEGV/SIGBUS handler (which caused random crashes
            // with no hs_err on macOS/Desktop).
            params.setPosixDiskIO()
            sm.start(params)
            nativeVersion()
            sessionManager = sm
            _isRunning.value = true
            LOGGER.info("DesktopTorrentEngine started ($nativeStatus)")
            return sm
        }
    }

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.METADATA_FAILED.swig(),
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.TORRENT_ERROR.swig(),
            AlertType.TORRENT_FINISHED.swig(),
            AlertType.DHT_BOOTSTRAP.swig(),
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is DhtBootstrapAlert -> dhtBootstrapped.value = true
                is AddTorrentAlert -> {
                    val handle = alert.handle() ?: return
                    val hash = handle.infoHash().toHex().lowercase()
                    if (hash in pausedHashes) {
                        handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                        handle.pause()
                    }
                    if (hash in previewWaiters.keys) {
                        handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    }
                    if (sequentialGlobal && hash !in previewWaiters.keys) {
                        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                    }
                    injectTrackers(handle)
                }
                is MetadataReceivedAlert -> {
                    val handle = alert.handle() ?: return
                    val hash = handle.infoHash().toHex().lowercase()
                    val bytes = extractTorrentBytes(handle)
                    if (bytes != null && bytes.isNotEmpty()) {
                        torrentBytesCache[hash] = bytes
                        persistTorrentFile(hash, bytes)
                        val waiter = previewWaiters.remove(hash)
                        if (waiter != null) {
                            waiter.complete(parseTorrentBytesSync(bytes))
                            runCatching { sessionManager?.remove(handle, SessionHandle.DELETE_PARTFILE) }
                        }
                    }
                }
                is MetadataFailedAlert -> {
                    val hash = alert.handle()?.infoHash()?.toHex()?.lowercase() ?: return
                    val waiter = previewWaiters.remove(hash)
                    val msg = alert.message()?.takeIf { it.isNotBlank() } ?: "获取磁力元数据失败"
                    if (waiter != null) {
                        waiter.complete(Result.failure(IllegalStateException(msg)))
                    } else {
                        lastErrors[hash] = msg
                    }
                }
                is SaveResumeDataAlert -> {
                    val hash = alert.handle()?.infoHash()?.toHex()?.lowercase() ?: return
                    val buf = runCatching {
                        val vec = libtorrent.write_resume_data_buf_ex(alert.params().swig())
                        Vectors.byte_vector2bytes(vec)
                    }.getOrNull()
                    if (buf != null && buf.isNotEmpty()) {
                        runCatching {
                            fastResumeDir.mkdirs()
                            File(fastResumeDir, "$hash.fastresume").writeBytes(buf)
                        }
                    }
                }
                is TorrentErrorAlert -> {
                    val hash = alert.handle()?.infoHash()?.toHex()?.lowercase() ?: return
                    lastErrors[hash] = alert.error()?.message?.takeIf { it.isNotBlank() } ?: "下载错误"
                }
                is TorrentFinishedAlert -> {
                    val handle = alert.handle() ?: return
                    val hash = handle.infoHash().toHex().lowercase()
                    lastErrors.remove(hash)
                    runCatching { handle.saveResumeData() }
                }
            }
        }
    }

    private fun buildNetworkSettingsPack(): SettingsPack =
        SettingsPack.defaultSettings().apply {
            val alertMaskBits = alert.error_notification
                .or_(alert.peer_notification)
                .or_(alert.port_mapping_notification)
                .or_(alert.storage_notification)
                .or_(alert.tracker_notification)
                .or_(alert.connect_notification)
                .or_(alert.status_notification)
                .or_(alert.dht_notification)
            setInteger(settings_pack.int_types.alert_mask.swigValue(), alertMaskBits.to_int())
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), networkConfig.dhtEnabled)
            setBoolean(settings_pack.bool_types.dht_aggressive_lookups.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
            setBoolean(settings_pack.bool_types.validate_https_trackers.swigValue(), false)
            val listen = resolveListenInterfaces()
            lastBoundInterfaces = listen
            setString(settings_pack.string_types.listen_interfaces.swigValue(), listen)
            setBoolean(settings_pack.bool_types.listen_system_port_fallback.swigValue(), true)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
            setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
            setBoolean(settings_pack.bool_types.prefer_udp_trackers.swigValue(), true)
            setInteger(settings_pack.int_types.connections_limit.swigValue(), networkConfig.maxConnections.coerceIn(50, 2000))
            setInteger(settings_pack.int_types.download_rate_limit.swigValue(), networkConfig.downloadLimitKbps.coerceAtLeast(0) * 1024)
            setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), networkConfig.uploadLimitKbps.coerceAtLeast(0) * 1024)
            setBoolean(settings_pack.bool_types.rate_limit_ip_overhead.swigValue(), false)
            setInteger(
                settings_pack.int_types.mixed_mode_algorithm.swigValue(),
                if (networkConfig.preferTcpSpeed) {
                    settings_pack.bandwidth_mixed_algo_t.prefer_tcp.swigValue()
                } else {
                    settings_pack.bandwidth_mixed_algo_t.peer_proportional.swigValue()
                },
            )
            setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), networkConfig.enableUtp)
            setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), networkConfig.enableUtp)
            if (networkConfig.forceEncryption) {
                setInteger(settings_pack.int_types.in_enc_policy.swigValue(), settings_pack.enc_policy.pe_forced.swigValue())
                setInteger(settings_pack.int_types.out_enc_policy.swigValue(), settings_pack.enc_policy.pe_forced.swigValue())
            }
            if (networkConfig.dhtBootstrapNodes.isNotBlank()) {
                setString(settings_pack.string_types.dht_bootstrap_nodes.swigValue(), networkConfig.dhtBootstrapNodes)
            }
        }

    private fun resolveListenInterfaces(): String =
        when (networkConfig.ipv6Mode) {
            Ipv6Mode.IPV4_ONLY -> "0.0.0.0:0"
            Ipv6Mode.IPV6_ONLY -> "[::]:0"
            Ipv6Mode.DUAL_STACK -> "0.0.0.0:0,[::]:0"
            Ipv6Mode.AUTO -> if (detectGlobalIpv6() != null) "0.0.0.0:0,[::]:0" else "0.0.0.0:0"
        }

    private fun findHandle(sm: SessionManager?, infoHashHex: String): TorrentHandle? {
        if (sm == null) return null
        val sha = runCatching { Sha1Hash.parseHex(infoHashHex) }.getOrNull() ?: return null
        return sm.find(sha)
    }

    private fun appendTrackersToMagnet(magnetUri: String, trackers: List<String>): String {
        if (trackers.isEmpty()) return magnetUri
        val existing = magnetUri.lowercase()
        val sb = StringBuilder(magnetUri)
        trackers.distinct().take(25).forEach { tracker ->
            val encoded = tracker.encodeURLParameter(spaceToPlus = false)
            if (!existing.contains(encoded.lowercase()) && !existing.contains(tracker.lowercase())) {
                sb.append("&tr=").append(encoded)
            }
        }
        return sb.toString()
    }

    private fun extractTorrentBytes(handle: TorrentHandle): ByteArray? = runCatching {
        val ti = handle.torrentFile() ?: return@runCatching null
        val params = add_torrent_params().apply { set_ti(ti.swig()) }
        val vec = libtorrent.write_torrent_file_buf_ex(params)
        Vectors.byte_vector2bytes(vec)
    }.getOrNull()

    private fun detectGlobalIpv6(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet6Address>()
            .firstOrNull { addr ->
                !addr.isLoopbackAddress &&
                    !addr.isLinkLocalAddress &&
                    !addr.isSiteLocalAddress &&
                    !addr.isMulticastAddress &&
                    !addr.isAnyLocalAddress &&
                    ((addr.address[0].toInt() and 0xfe) != 0xfc)
            }
            ?.hostAddress
            ?.substringBefore('%')
    }.getOrNull()

    private fun injectTrackers(handle: TorrentHandle) {
        networkConfig.extraTrackers.forEach { tracker ->
            runCatching { handle.addTracker(AnnounceEntry(tracker)) }
        }
    }

    override fun start() {
        runCatching { ensureSession() }
            .onFailure { LOGGER.warning("Failed to start libtorrent session: ${it.message}") }
    }

    override fun stop() {
        synchronized(sessionLock) {
            val sm = sessionManager ?: return
            runCatching {
                val stateBytes = sm.saveState()
                if (stateBytes != null && stateBytes.isNotEmpty()) {
                    fastResumeDir.mkdirs()
                    File(fastResumeDir, "session.state").writeBytes(stateBytes)
                }
            }
            runCatching { sm.stop() }
            sessionManager = null
            _isRunning.value = false
        }
    }

    override fun applyConfig(config: EngineNetworkConfig) {
        networkConfig = config
        val sm = sessionManager ?: return
        if (sm.isRunning) {
            runCatching { sm.applySettings(buildNetworkSettingsPack()) }
        }
    }

    override fun updateStorageMode(mode: DownloadStorageMode) {
        // Desktop downloads go to the user-configured directory.
    }

    override fun availableFreeSpaceBytes(): Long = runCatching {
        downloadDirProvider().apply { mkdirs() }.usableSpace
    }.getOrDefault(0L)

    override fun diagnostics(): EngineDiagnostics {
        val sm = sessionManager
        val ipv6 = detectGlobalIpv6()
        val running = sm?.isRunning == true
        return EngineDiagnostics(
            engineId = descriptor.id.value,
            isRunning = running,
            dhtRunning = running && networkConfig.dhtEnabled && (dhtBootstrapped.value || (sm?.dhtNodes() ?: 0L) > 0L),
            dhtNodes = sm?.dhtNodes() ?: 0L,
            ipv6Mode = networkConfig.ipv6Mode,
            detectedGlobalIpv6 = ipv6,
            ipv6ProbeReason = if (ipv6 != null) "检测到公网 IPv6" else "未检测到公网 IPv6",
            listenInterfaces = lastBoundInterfaces,
            boundEndpoints = if (running) listOf(lastBoundInterfaces) else emptyList(),
        )
    }

    override fun canHandle(uri: String): Boolean {
        val lower = uri.trim().lowercase()
        return lower.startsWith("magnet:") || lower.endsWith(".torrent") || extractInfoHash(uri) != null
    }

    override suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> =
        withContext(Dispatchers.IO) { parseTorrentBytesSync(bytes) }

    private fun parseTorrentBytesSync(bytes: ByteArray): Result<ParsedTorrentMetadata> = runCatching {
        ensureNativeLibraryPath().getOrThrow()
        val ti = TorrentInfo.bdecode(bytes)
        val storage = ti.files()
        val files = buildList {
            for (i in 0 until storage.numFiles()) {
                add(
                    TorrentFileEntry(
                        index = i,
                        path = storage.filePath(i),
                        sizeBytes = storage.fileSize(i),
                    ),
                )
            }
        }
        val hash = ti.infoHash().toHex().lowercase()
        torrentBytesCache[hash] = bytes
        persistTorrentFile(hash, bytes)
        ParsedTorrentMetadata(
            infoHash = hash,
            title = ti.name().ifBlank { hash },
            magnetUri = "magnet:?xt=urn:btih:$hash",
            totalBytes = ti.totalSize(),
            files = files,
            torrentBytes = bytes,
        )
    }

    override suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutMs: Long,
    ): Result<ParsedTorrentMetadata> = withContext(Dispatchers.IO) {
        val hash = extractInfoHash(magnetUri)?.lowercase()
            ?: return@withContext Result.failure(IllegalArgumentException("无效的磁力链接（缺少 infoHash）"))
        torrentBytesCache[hash]?.let { cached ->
            return@withContext parseTorrentBytesSync(cached)
        }
        val sm = runCatching { ensureSession() }.getOrElse { return@withContext Result.failure(it) }
        val waiter = CompletableDeferred<Result<ParsedTorrentMetadata>>()
        previewWaiters[hash] = waiter
        val scratchDir = File(fastResumeDir, "magnet_scratch").apply { mkdirs() }
        val enriched = appendTrackersToMagnet(magnetUri, networkConfig.extraTrackers)
        try {
            sm.download(enriched, scratchDir, TorrentFlags.UPLOAD_MODE)
            val result = withTimeoutOrNull(timeoutMs) { waiter.await() }
            if (result != null) {
                result
            } else {
                previewWaiters.remove(hash)
                runCatching { findHandle(sm, hash)?.let { sm.remove(it, SessionHandle.DELETE_PARTFILE) } }
                Result.failure(IllegalStateException("获取磁力元数据超时（${timeoutMs / 1000}s）"))
            }
        } catch (t: Throwable) {
            previewWaiters.remove(hash)
            Result.failure(t)
        }
    }

    override fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {
        val hash = infoHash.lowercase()
        if (torrentBytes != null && torrentBytes.isNotEmpty()) {
            torrentBytesCache[hash] = torrentBytes
            persistTorrentFile(hash, torrentBytes)
        }
        if (selectedIndices.isNotEmpty()) {
            selectedIndicesCache[hash] = selectedIndices
        }
    }

    override suspend fun startOrResume(
        task: DownloadTask,
        sequential: Boolean,
        requestHeaders: Map<String, String>,
    ): Unit = withContext(Dispatchers.IO) {
        val sm = ensureSession()
        val hash = task.infoHash.lowercase()
        pausedHashes.remove(hash)
        lastErrors.remove(hash)
        val saveDir = File(task.savePath).takeIf { task.savePath.isNotBlank() } ?: downloadDirProvider()
        saveDir.mkdirs()

        val existing = findHandle(sm, hash)
        if (existing != null && existing.isValid) {
            if (sequential) existing.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            else existing.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            existing.setFlags(TorrentFlags.AUTO_MANAGED)
            existing.resume()
            return@withContext
        }

        val flags = if (sequential) TorrentFlags.SEQUENTIAL_DOWNLOAD else org.libtorrent4j.swig.torrent_flags_t()
        val cachedBytes = loadTorrentBytes(hash)
        val resumeFile = File(fastResumeDir, "$hash.fastresume")
        val selected = task.selectedFileIndices.ifEmpty { selectedIndicesCache[hash].orEmpty() }

        if (cachedBytes != null) {
            val ti = TorrentInfo.bdecode(cachedBytes)
            val priorities = buildPriorities(ti.numFiles(), selected)
            sm.download(ti, saveDir, resumeFile.takeIf { it.isFile }, priorities, null, flags)
        } else {
            val enriched = appendTrackersToMagnet(task.magnetUri, networkConfig.extraTrackers)
            sm.download(enriched, saveDir, flags)
        }
    }

    override suspend fun pause(taskId: String): Unit = withContext(Dispatchers.IO) {
        val hash = taskId.lowercase()
        pausedHashes.add(hash)
        val handle = findHandle(sessionManager, hash) ?: return@withContext
        if (handle.isValid) {
            handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
            handle.pause()
            runCatching { handle.saveResumeData() }
        }
    }

    override fun markPaused(taskId: String) {
        pausedHashes.add(taskId.lowercase())
    }

    override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean): Unit = withContext(Dispatchers.IO) {
        val hash = task.infoHash.lowercase()
        pausedHashes.remove(hash)
        torrentBytesCache.remove(hash)
        selectedIndicesCache.remove(hash)
        lastErrors.remove(hash)
        File(fastResumeDir, "$hash.fastresume").delete()
        File(fastResumeDir, "$hash.torrent").delete()

        val sm = sessionManager
        val handle = findHandle(sm, hash)
        if (sm != null && handle != null && handle.isValid) {
            if (deleteLocalFiles) {
                sm.remove(handle, SessionHandle.DELETE_FILES.or_(SessionHandle.DELETE_PARTFILE))
            } else {
                sm.remove(handle, SessionHandle.DELETE_PARTFILE)
            }
        } else if (deleteLocalFiles && task.savePath.isNotBlank()) {
            TaskStorageLayout.deleteTaskFiles(
                downloadRoot = downloadDirProvider(),
                infoHash = hash,
                recordedSavePath = task.savePath,
                files = task.files,
            )
        }
    }

    override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
        withContext(Dispatchers.IO) {
            val hash = task.infoHash.lowercase()
            val handle = findHandle(sessionManager, hash)
            if (handle == null || !handle.isValid) {
                return@withContext if (task.status == TaskStatus.DOWNLOADING || task.status == TaskStatus.WAITING) {
                    task.copy(downloadSpeedBytes = 0L, uploadSpeedBytes = 0L, peers = 0)
                } else {
                    task
                }
            }
            val st = handle.status()
            val hasMeta = st.hasMetadata()
            val ti = if (hasMeta) runCatching { handle.torrentFile() }.getOrNull() else null
            val files = if (ti != null) {
                val storage = ti.files()
                val progress = runCatching { handle.fileProgress() }.getOrNull()
                List(storage.numFiles()) { i ->
                    val size = storage.fileSize(i)
                    val done = progress?.getOrNull(i) ?: 0L
                    TorrentFileEntry(
                        index = i,
                        path = storage.filePath(i),
                        sizeBytes = size,
                        downloadedBytes = done.coerceIn(0L, size),
                    )
                }
            } else {
                task.files
            }
            val wanted = st.totalWanted()
            val totalBytes = if (wanted > 0L) wanted else (ti?.totalSize() ?: task.totalBytes)
            val downloaded = st.totalWantedDone().coerceAtLeast(0L)
            val isPaused = st.flags().and_(TorrentFlags.PAUSED).non_zero() || hash in pausedHashes
            val isFinished = st.isFinished || st.isSeeding || (wanted > 0L && downloaded >= wanted)
            val status = when {
                lastErrors[hash] != null -> TaskStatus.ERROR
                isFinished -> TaskStatus.COMPLETED
                isPaused -> TaskStatus.PAUSED
                !hasMeta -> TaskStatus.PARSING
                streamingFileIndex != null -> TaskStatus.STREAMING
                st.state() == TorrentStatus.State.DOWNLOADING -> TaskStatus.DOWNLOADING
                else -> TaskStatus.WAITING
            }
            val primaryVideo = files.filter { isVideoFileName(it.path) }.maxByOrNull { it.sizeBytes }?.path
                ?: task.primaryMediaFile
            task.copy(
                title = ti?.name()?.takeIf { it.isNotBlank() } ?: task.title.ifBlank { extractMagnetDisplayName(task.magnetUri) ?: hash },
                totalBytes = totalBytes,
                downloadedBytes = downloaded,
                downloadSpeedBytes = if (isPaused || isFinished) 0L else st.downloadPayloadRate().toLong(),
                uploadSpeedBytes = if (isPaused) 0L else st.uploadPayloadRate().toLong(),
                peers = if (isPaused) 0 else st.numPeers(),
                status = status,
                files = files,
                primaryMediaFile = primaryVideo,
                errorMessage = lastErrors[hash],
            )
        }

    override suspend fun updateSelectedFiles(task: DownloadTask, selectedIndices: List<Int>): Unit =
        withContext(Dispatchers.IO) {
            val hash = task.infoHash.lowercase()
            selectedIndicesCache[hash] = selectedIndices
            val handle = findHandle(sessionManager, hash) ?: return@withContext
            val ti = runCatching { handle.torrentFile() }.getOrNull() ?: return@withContext
            handle.prioritizeFiles(buildPriorities(ti.numFiles(), selectedIndices))
        }

    override fun setSequentialActive(sequential: Boolean) {
        sequentialGlobal = sequential
    }

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        val entry = task.files.firstOrNull { it.index == fileIndex } ?: return null
        val root = task.savePath.takeIf { it.isNotBlank() }?.let(::File) ?: downloadDirProvider()
        return TaskStorageLayout.resolveTaskFile(
            downloadRoot = root,
            infoHash = task.infoHash,
            recordedSavePath = task.savePath,
            relativePaths = listOf(entry.path),
        )
    }

    override fun getFileSize(task: DownloadTask, fileIndex: Int): Long =
        task.files.firstOrNull { it.index == fileIndex }?.sizeBytes
            ?: resolveMediaFile(task, fileIndex)?.length()
            ?: 0L

    override fun isRangeLocallyReady(
        task: DownloadTask,
        fileIndex: Int,
        startByte: Long,
        length: Int,
    ): Boolean {
        if (startByte < 0L || length <= 0) return false
        if (task.status == TaskStatus.COMPLETED) {
            val file = resolveMediaFile(task, fileIndex) ?: return false
            return file.isFile && startByte < file.length()
        }
        val handle = findHandle(sessionManager, task.infoHash.lowercase()) ?: return false
        if (!handle.isValid) return false
        val ti = runCatching { handle.torrentFile() }.getOrNull() ?: return false
        val storage = ti.files()
        if (fileIndex !in 0 until storage.numFiles()) return false
        val fileSize = storage.fileSize(fileIndex)
        if (fileSize <= 0L || startByte >= fileSize) return false
        val clampedLen = min(length.toLong(), fileSize - startByte).toInt()
        val startPiece = ti.mapFile(fileIndex, startByte, 1)?.piece() ?: return false
        val endOffset = startByte + clampedLen - 1L
        val endPiece = ti.mapFile(fileIndex, endOffset, 1)?.piece() ?: startPiece
        for (p in startPiece..endPiece) {
            if (!handle.havePiece(p)) return false
        }
        val file = resolveMediaFile(task, fileIndex) ?: return false
        return file.isFile && startByte < file.length()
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
        val clampedLength = if (task.status != TaskStatus.COMPLETED) {
            val handle = findHandle(sessionManager, task.infoHash.lowercase()) ?: return null
            if (!handle.isValid) return null
            val ti = runCatching { handle.torrentFile() }.getOrNull() ?: return null
            val storage = ti.files()
            if (fileIndex !in 0 until storage.numFiles()) return null
            val fileSize = storage.fileSize(fileIndex)
            if (fileSize <= 0L || startByte >= fileSize) return null
            val targetLen = min(length.toLong(), fileSize - startByte).toInt()
            val startPiece = ti.mapFile(fileIndex, startByte, 1)?.piece() ?: return null
            val endPiece = ti.mapFile(fileIndex, startByte + targetLen - 1L, 1)?.piece() ?: startPiece
            val ready = waitForPieces(
                startPiece = startPiece,
                endPiece = endPiece,
                timeoutMs = timeoutMs,
                isCancelled = isCancelled,
                hasPiece = { p -> handle.havePiece(p) },
                requestPiece = { p -> handle.setPieceDeadline(p, 500) },
            )
            // Never read zero-filled/unwritten bytes when required pieces timed out.
            if (!ready) return null
            targetLen
        } else {
            length
        }
        if (isCancelled()) return null
        val file = resolveMediaFile(task, fileIndex) ?: return null
        if (!file.isFile) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                if (startByte >= raf.length()) return@use null
                raf.seek(startByte)
                val toRead = min(clampedLength.toLong(), raf.length() - startByte).toInt()
                if (toRead <= 0) return@use null
                val buf = ByteArray(toRead)
                var offset = 0
                while (offset < toRead) {
                    val read = raf.read(buf, offset, toRead - offset)
                    if (read <= 0) break
                    offset += read
                }
                if (offset == toRead) buf else buf.copyOf(offset)
            }
        }.getOrNull()
    }

    internal fun waitForPieces(
        startPiece: Int,
        endPiece: Int,
        timeoutMs: Long,
        isCancelled: () -> Boolean,
        hasPiece: (Int) -> Boolean,
        requestPiece: (Int) -> Unit,
        sleepMs: Long = 150L,
    ): Boolean {
        var allReady = true
        for (p in startPiece..endPiece) {
            if (!hasPiece(p)) {
                allReady = false
                requestPiece(p)
            }
        }
        if (allReady) return true
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (!isCancelled() && System.currentTimeMillis() < deadline) {
            var ready = true
            for (p in startPiece..endPiece) {
                if (!hasPiece(p)) {
                    ready = false
                    break
                }
            }
            if (ready) return true
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            Thread.sleep(min(sleepMs, remaining))
        }
        for (p in startPiece..endPiece) {
            if (!hasPiece(p)) return false
        }
        return !isCancelled()
    }

    override fun setPriorityTask(taskId: String?, throttleBackground: Boolean) {
        val nextHash = taskId?.lowercase()
        val prevHash = priorityTaskHash.getAndSet(nextHash)
        if (prevHash != null && prevHash != nextHash && !sequentialGlobal) {
            val prevHandle = findHandle(sessionManager, prevHash)
            if (prevHandle != null && prevHandle.isValid) {
                prevHandle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            }
        }
        if (nextHash != null) {
            val handle = findHandle(sessionManager, nextHash) ?: return
            if (handle.isValid) {
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            }
        }
    }

    private fun buildPriorities(numFiles: Int, selectedIndices: List<Int>): Array<Priority> {
        if (selectedIndices.isEmpty()) return Array(numFiles) { Priority.DEFAULT }
        val selected = selectedIndices.toSet()
        return Array(numFiles) { idx -> if (idx in selected) Priority.DEFAULT else Priority.IGNORE }
    }

    companion object {
        private val LOGGER = Logger.getLogger("DesktopTorrentEngine")
        private val nativeLock = Any()
    }
}
