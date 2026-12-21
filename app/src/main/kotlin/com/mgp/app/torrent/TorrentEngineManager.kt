package com.mgp.app.torrent

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.mgp.app.data.remote.extractMagnetDisplayName
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.isVideoFileName
import com.mgp.app.download.DownloadProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.min

data class ParsedTorrentMetadata(
    val infoHash: String,
    val title: String,
    val magnetUri: String,
    val totalBytes: Long,
    val files: List<TorrentFileEntry>,
    val torrentBytes: ByteArray?,
)

/**
 * Coordinates `setSequentialRange` and prefetch calls across concurrent player connections
 * (e.g. VLC probing head + tail simultaneously) so sequential piece selection isn't reset
 * on every 64KB stream read or overwritten by short tail probes.
 */
internal class SequentialRangeCoordinator(
    private val seqWindowAdvancePieces: Int = 4,
    private val seqThrottleMs: Long = 350L,
    private val prefetchThrottleMs: Long = 400L,
) {
    private data class ThrottleState(
        var seqStartPiece: Int = -1,
        var lastSeqUpdateMs: Long = 0L,
        var lastPrefetchPiece: Int = -1,
        var lastPrefetchMs: Long = 0L,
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

    fun shouldUpdateSequentialRange(
        key: String,
        firstPiece: Int,
        maxFilePiece: Int,
        tailStartPiece: Int,
        nowMs: Long,
    ): Boolean {
        synchronized(lock) {
            val st = states[key]
            val isTailProbe = maxFilePiece > 8 &&
                firstPiece >= tailStartPiece &&
                st != null &&
                st.seqStartPiece in 0 until tailStartPiece
            if (isTailProbe) {
                return false
            }

            if (st == null || st.seqStartPiece < 0) {
                val target = st ?: ThrottleState().also { states[key] = it }
                target.seqStartPiece = firstPiece
                target.lastSeqUpdateMs = nowMs
                return true
            }

            if (firstPiece in st.seqStartPiece..(st.seqStartPiece + seqWindowAdvancePieces)) {
                return false
            }

            if ((nowMs - st.lastSeqUpdateMs) < seqThrottleMs) {
                return false
            }

            st.seqStartPiece = firstPiece
            st.lastSeqUpdateMs = nowMs
            return true
        }
    }

    fun shouldPrefetch(
        key: String,
        nextPiece: Int,
        tailStartPiece: Int,
        maxFilePiece: Int,
        nowMs: Long,
    ): Boolean {
        synchronized(lock) {
            val st = states.getOrPut(key) { ThrottleState() }
            val isTailProbe = maxFilePiece > 8 &&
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

/**
 * Pure BitTorrent / Magnet [DownloadProvider] backed by libtorrent4j.
 * Does not own business-level task deduplication, scheduling, or persistence.
 */
class TorrentEngineManager(
    private val context: Context,
) : DownloadProvider {

    override val providerType = DownloadProviderType.TORRENT

    private val sessionManager = SessionManager()
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val desiredSelectionMap = ConcurrentHashMap<String, Set<Int>>()
    private val errorMap = ConcurrentHashMap<String, String>()
    private val pausedSet = ConcurrentHashMap.newKeySet<String>()
    private val rangeCoordinator = SequentialRangeCoordinator()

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
            AlertType.PIECE_FINISHED.swig(),
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.TORRENT_ERROR.swig(),
            AlertType.TORRENT_FINISHED.swig(),
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is AddTorrentAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        configureHandlePriorities(handle)
                    }
                }
                is MetadataReceivedAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        persistTorrentMetadata(handle)
                        configureHandlePriorities(handle)
                    }
                }
                is PieceFinishedAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        notifyPieceFinished(handle.infoHash().toHex().lowercase())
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
                        errorMap[hash] = alert.error()?.message ?: "种子任务错误"
                        notifyPieceFinished(hash)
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
        }
    }

    override fun canHandle(uri: String): Boolean =
        uri.trim().startsWith("magnet:", ignoreCase = true)

    fun resolveDownloadDirectory(): File {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val mgpDir = File(downloadsDir, "mgp")
        if (!mgpDir.exists()) mgpDir.mkdirs()
        return if (mgpDir.exists() && mgpDir.canWrite()) {
            mgpDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "mgp").apply { mkdirs() }
        }
    }

    fun availableFreeSpaceBytes(): Long = runCatching {
        StatFs(resolveDownloadDirectory().absolutePath).availableBytes
    }.getOrDefault(0L)

    @Synchronized
    fun start() {
        if (_isRunning.value) return
        sessionManager.addListener(alertListener)
        sessionManager.start()
        _isRunning.value = sessionManager.isRunning
    }

    @Synchronized
    fun stop() {
        if (!_isRunning.value) return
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

    suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> =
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

    suspend fun fetchMagnetMetadata(magnetUri: String, timeoutSeconds: Int = 25): Result<ParsedTorrentMetadata> =
        withContext(Dispatchers.IO) {
            runCatching {
                start()
                val rawBytes = sessionManager.fetchMagnet(magnetUri.trim(), timeoutSeconds, magnetScratchDir)
                    ?: error("解析超时，未收到磁力元数据")
                val ti = TorrentInfo.bdecode(rawBytes)
                require(ti.isValid) { "磁力元数据解析失败" }
                val infoHash = ti.infoHash().toHex().lowercase()
                ParsedTorrentMetadata(
                    infoHash = infoHash,
                    title = ti.name().ifBlank { extractMagnetDisplayName(magnetUri) ?: infoHash },
                    magnetUri = magnetUri.trim(),
                    totalBytes = ti.totalSize(),
                    files = buildDefaultFileEntries(ti),
                    torrentBytes = rawBytes,
                )
            }
        }

    override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) = withContext(Dispatchers.IO) {
        start()
        val hash = task.infoHash.lowercase()
        val wasPaused = pausedSet.remove(hash)
        errorMap.remove(hash)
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
            return@withContext
        }

        val saveDir = File(task.savePath).takeIf { it.exists() || it.mkdirs() } ?: resolveDownloadDirectory()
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
                val selectedSet = incomingSelection
                    ?: desiredSelectionMap[hash]
                    ?: buildDefaultFileEntries(ti).filter { it.selected }.map { it.index }.toSet()
                desiredSelectionMap[hash] = selectedSet
                val priorities = buildPriorityArray(ti, selectedSet)
                val addedWithResume = if (cachedResume != null) {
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
                findHandle(hash)?.let { boostPlayableHeaders(it, ti, selectedSet) }
                return@withContext
            } else {
                // Corrupt cached .torrent; clean up and fall back to magnet URI.
                cachedTorrent.delete()
                cachedResume?.delete()
            }
        }

        val magnet = task.magnetUri.ifBlank { "magnet:?xt=urn:btih:$hash" }
        sessionManager.download(magnet, saveDir, flags)
    }

    override suspend fun pause(taskId: String) = withContext(Dispatchers.IO) {
        val hash = taskId.lowercase()
        pausedSet += hash
        rangeCoordinator.clearForHash(hash)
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
        rangeCoordinator.clearForHash(hash)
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

            val mappedStatus = when {
                errorMap[hash] != null -> TaskStatus.ERROR
                hash in pausedSet -> TaskStatus.PAUSED
                streamingFileIndex != null -> TaskStatus.STREAMING
                !st.hasMetadata() -> TaskStatus.PARSING
                isFinishedOrSeeding || (totalWanted > 0L && totalWantedDone >= totalWanted) -> TaskStatus.COMPLETED
                updatedFiles.any { it.isVideo && it.playable } -> TaskStatus.PLAYABLE
                st.state() == TorrentStatus.State.DOWNLOADING && (st.downloadPayloadRate() > 0 || st.numPeers() > 0) -> TaskStatus.DOWNLOADING
                else -> TaskStatus.WAITING
            }

            task.copy(
                title = ti?.name()?.takeIf { it.isNotBlank() } ?: task.title,
                totalBytes = totalWanted,
                downloadedBytes = totalWantedDone,
                downloadSpeedBytes = if (mappedStatus == TaskStatus.PAUSED) 0L else st.downloadPayloadRate().toLong(),
                uploadSpeedBytes = if (mappedStatus == TaskStatus.PAUSED) 0L else st.uploadPayloadRate().toLong(),
                peers = st.numPeers(),
                status = mappedStatus,
                selectedFileIndices = selectedIndices,
                primaryMediaFile = primaryVideo,
                files = updatedFiles,
                streamingFileIndex = streamingFileIndex,
                errorMessage = errorMap[hash],
            )
        }

    override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? {
        val hash = task.infoHash.lowercase()
        val handle = findHandle(hash)
        if (handle != null && handle.isValid) {
            val ti = handle.torrentFile()
            if (ti != null && fileIndex in 0 until ti.numFiles()) {
                return File(handle.savePath(), ti.files().filePath(fileIndex))
            }
        }
        val torrentFile = File(metadataCacheDir, "$hash.torrent")
        if (torrentFile.exists()) {
            val ti = runCatching { TorrentInfo(torrentFile) }.getOrNull()
            if (ti != null && fileIndex in 0 until ti.numFiles()) {
                return File(task.savePath.ifBlank { resolveDownloadDirectory().absolutePath }, ti.files().filePath(fileIndex))
            }
        }
        return null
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

    override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean {
        val hash = task.infoHash.lowercase()
        val handle = findHandle(hash)
        if (handle == null || !handle.isValid) {
            // Never trust logical file.length() on sparse torrent files unless task is verified COMPLETED.
            if (task.status != TaskStatus.COMPLETED) return false
            val f = resolveMediaFile(task, fileIndex) ?: return false
            val expected = getFileSize(task, fileIndex)
            return f.exists() && expected > 0L && f.length() >= expected
        }
        val ti = handle.torrentFile() ?: return false
        val progress = try {
            handle.fileProgress()
        } catch (_: Throwable) {
            null
        }
        val st = handle.status()
        return isFilePlayableInternal(
            handle = handle,
            ti = ti,
            fileIndex = fileIndex,
            fileProgress = progress,
            isFinishedOrSeeding = st.isFinished || st.isSeeding,
        )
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

    override fun ensureRangeAvailable(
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
        val firstPiece = ti.mapFile(fileIndex, startByte, 1).piece()
        val lastPiece = ti.mapFile(fileIndex, startByte + clampedLen - 1L, 1).piece()
        val maxFilePiece = ti.mapFile(fileIndex, (fileSize - 1L).coerceAtLeast(0L), 1).piece()
        val tailOffset = (fileSize - min(TAIL_PLAYABLE_BYTES, fileSize)).coerceAtLeast(0L)
        val tailStartPiece = ti.mapFile(fileIndex, tailOffset, 1).piece()
        val coordKey = "$hash:$fileIndex"
        val now = System.currentTimeMillis()

        if (handle.filePriority(fileIndex) == Priority.IGNORE) {
            handle.filePriority(fileIndex, Priority.DEFAULT)
        }

        val allHaveInitially = (firstPiece..lastPiece).all { handle.havePiece(it) }
        if (allHaveInitially && file.exists() && file.length() >= startByte + clampedLen) {
            if (rangeCoordinator.shouldPrefetch(coordKey, lastPiece + 1, tailStartPiece, maxFilePiece, now)) {
                prefetchAhead(handle, lastPiece + 1, maxFilePiece)
            }
            return true
        }

        if (rangeCoordinator.shouldUpdateSequentialRange(coordKey, firstPiece, maxFilePiece, tailStartPiece, now)) {
            handle.setSequentialRange(firstPiece, maxFilePiece)
        }

        for (p in firstPiece..lastPiece) {
            if (!handle.havePiece(p) && handle.piecePriority(p) != Priority.TOP_PRIORITY) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 0)
            }
        }
        if (rangeCoordinator.shouldPrefetch(coordKey, lastPiece + 1, tailStartPiece, maxFilePiece, now)) {
            prefetchAhead(handle, lastPiece + 1, maxFilePiece)
        }

        val signal = signalFor(hash)
        val deadline = System.currentTimeMillis() + timeoutMs
        var waited = false
        while (System.currentTimeMillis() < deadline && !isCancelled()) {
            if (!handle.isValid || hash in pausedSet || errorMap[hash] != null) {
                return false
            }
            val ready = (firstPiece..lastPiece).all { handle.havePiece(it) }
            if (ready) {
                if (waited) {
                    try {
                        handle.flushCache()
                    } catch (_: Throwable) {
                        // Best-effort flush before FUSE read
                    }
                }
                if (file.exists() && file.length() >= startByte + clampedLen) {
                    return true
                }
            }
            waited = true
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            signal.lock.withLock {
                signal.available.await(min(remaining, 100L), TimeUnit.MILLISECONDS)
            }
        }
        return false
    }

    override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) {
        val hash = task.infoHash.lowercase()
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
        handle.setSequentialRange(headStart, tailEnd)
        rangeCoordinator.recordBoost("$hash:$fileIndex", headStart, System.currentTimeMillis())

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

    private fun prefetchAhead(handle: TorrentHandle, startPiece: Int, maxFilePiece: Int) {
        val end = min(startPiece + 5, maxFilePiece)
        for ((offset, p) in (startPiece..end).withIndex()) {
            if (!handle.havePiece(p) && handle.piecePriority(p) != Priority.TOP_PRIORITY) {
                handle.piecePriority(p, Priority.SIX)
                handle.setPieceDeadline(p, (offset + 1) * 250)
            }
        }
    }

    private fun configureHandlePriorities(handle: TorrentHandle) {
        val hash = handle.infoHash().toHex().lowercase()
        val ti = handle.torrentFile() ?: return
        val desired = desiredSelectionMap[hash] ?: run {
            val videoIndices = (0 until ti.numFiles())
                .filter { isVideoFileName(ti.files().filePath(it)) }
                .toSet()
                .ifEmpty {
                    listOfNotNull(
                        (0 until ti.numFiles()).maxByOrNull { ti.files().fileSize(it) },
                    ).toSet()
                }
            desiredSelectionMap[hash] = videoIndices
            videoIndices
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
            TorrentFileEntry(
                index = idx,
                path = path,
                sizeBytes = size,
                selected = video,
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

    private fun persistTorrentMetadata(handle: TorrentHandle) {
        val ti = handle.torrentFile() ?: return
        val hash = handle.infoHash().toHex().lowercase()
        val outFile = File(metadataCacheDir, "$hash.torrent")
        if (!outFile.exists() || outFile.length() == 0L) {
            try {
                val params = org.libtorrent4j.swig.add_torrent_params().apply {
                    set_ti(ti.swig())
                }
                val vec = libtorrent.write_torrent_file_buf_ex(params)
                val bytes = Vectors.byte_vector2bytes(vec)
                if (bytes.isNotEmpty()) {
                    writeAtomicBytes(outFile, bytes)
                }
            } catch (_: Throwable) {
                // Ignore transient metadata persistence errors
            }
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
        private const val HEAD_PLAYABLE_BYTES = 8L * 1024L * 1024L
        private const val TAIL_PLAYABLE_BYTES = 2L * 1024L * 1024L
    }
}
