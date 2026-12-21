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
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.concurrent.ConcurrentHashMap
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

    private val metadataCacheDir: File
        get() = File(context.filesDir, "torrents").apply { mkdirs() }

    private val magnetScratchDir: File
        get() = File(context.cacheDir, "magnet_meta").apply { mkdirs() }

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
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
                is SaveResumeDataAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        val hash = handle.infoHash().toHex().lowercase()
                        runCatching {
                            val vec = libtorrent.write_resume_data_buf_ex(alert.params().swig())
                            val bytes = Vectors.byte_vector2bytes(vec)
                            if (bytes.isNotEmpty()) {
                                File(metadataCacheDir, "$hash.resume").writeBytes(bytes)
                            }
                        }
                    }
                }
                is TorrentErrorAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        val hash = handle.infoHash().toHex().lowercase()
                        errorMap[hash] = alert.error()?.message ?: "种子任务错误"
                    }
                }
                is TorrentFinishedAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        val hash = handle.infoHash().toHex().lowercase()
                        errorMap.remove(hash)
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
    }

    fun markPaused(infoHash: String) {
        pausedSet += infoHash.lowercase()
    }

    fun cacheMetadata(infoHash: String, torrentBytes: ByteArray?, selectedIndices: List<Int>) {
        val hash = infoHash.lowercase()
        if (selectedIndices.isNotEmpty()) {
            desiredSelectionMap[hash] = selectedIndices.toSet()
        }
        if (torrentBytes != null) {
            File(metadataCacheDir, "$hash.torrent").writeBytes(torrentBytes)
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
        pausedSet.remove(hash)
        errorMap.remove(hash)
        if (task.selectedFileIndices.isNotEmpty()) {
            desiredSelectionMap[hash] = task.selectedFileIndices.toSet()
        }

        val existingHandle = findHandle(hash)
        if (existingHandle != null && existingHandle.isValid) {
            configureHandlePriorities(existingHandle)
            if (sequential) existingHandle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            existingHandle.resume()
            return@withContext
        }

        val saveDir = File(task.savePath).takeIf { it.exists() || it.mkdirs() } ?: resolveDownloadDirectory()
        val cachedTorrent = File(metadataCacheDir, "$hash.torrent")
        val cachedResume = File(metadataCacheDir, "$hash.resume").takeIf { it.exists() }
        val flags = buildFlags(sequential = sequential, paused = false)

        if (cachedTorrent.exists()) {
            val ti = runCatching { TorrentInfo(cachedTorrent) }.getOrNull()
            if (ti != null && ti.isValid) {
                val priorities = buildPriorityArray(ti, task.selectedFileIndices.toSet())
                sessionManager.download(ti, saveDir, cachedResume, priorities, null, flags)
                findHandle(hash)?.let { boostPlayableHeaders(it, ti, task.selectedFileIndices.toSet()) }
                return@withContext
            }
        }

        sessionManager.download(task.magnetUri, saveDir, flags)
    }

    override suspend fun pause(taskId: String) = withContext(Dispatchers.IO) {
        val hash = taskId.lowercase()
        pausedSet += hash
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
        File(metadataCacheDir, "$hash.resume").delete()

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
            val ti = handle.torrentFile()
            val updatedFiles = if (ti != null) {
                val fileProg = runCatching { handle.fileProgress() }.getOrNull()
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
                    val playable = video && isFilePlayable(task, idx)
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
                st.isFinished || st.isSeeding || (totalWanted > 0L && totalWantedDone >= totalWanted) -> TaskStatus.COMPLETED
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
        return resolveMediaFile(task, fileIndex)?.length() ?: 0L
    }

    override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean {
        val hash = task.infoHash.lowercase()
        val handle = findHandle(hash)
        if (handle == null || !handle.isValid) {
            val f = resolveMediaFile(task, fileIndex)
            val expected = getFileSize(task, fileIndex)
            return f != null && f.exists() && expected > 0L && f.length() >= expected
        }
        val ti = handle.torrentFile() ?: return false
        if (fileIndex !in 0 until ti.numFiles()) return false
        val fileSize = ti.files().fileSize(fileIndex)
        if (fileSize <= 0L) return false

        val progress = runCatching { handle.fileProgress() }.getOrNull()
        if (progress != null && fileIndex < progress.size && progress[fileIndex] >= fileSize) {
            return true
        }
        if (handle.status().isFinished || handle.status().isSeeding) {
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
            return file.exists() && file.length() > startByte
        }
        val ti = handle.torrentFile() ?: return false
        if (fileIndex !in 0 until ti.numFiles()) return false
        val fileSize = ti.files().fileSize(fileIndex)
        if (startByte >= fileSize) return false

        val clampedLen = min(length.toLong(), fileSize - startByte).toInt().coerceAtLeast(1)
        val firstPiece = ti.mapFile(fileIndex, startByte, 1).piece()
        val lastPiece = ti.mapFile(fileIndex, startByte + clampedLen - 1L, 1).piece()
        val maxFilePiece = ti.mapFile(fileIndex, (fileSize - 1L).coerceAtLeast(0L), 1).piece()

        if (handle.filePriority(fileIndex) == Priority.IGNORE) {
            handle.filePriority(fileIndex, Priority.DEFAULT)
        }

        val allHave = (firstPiece..lastPiece).all { handle.havePiece(it) }
        if (allHave && file.exists() && file.length() >= startByte + clampedLen) {
            return true
        }

        handle.setSequentialRange(firstPiece, maxFilePiece)
        for (p in firstPiece..lastPiece) {
            if (!handle.havePiece(p)) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 0)
            }
        }
        prefetchAhead(handle, lastPiece + 1, maxFilePiece)

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !isCancelled()) {
            val ready = (firstPiece..lastPiece).all { handle.havePiece(it) }
            if (ready && file.exists() && file.length() >= startByte + clampedLen) {
                return true
            }
            Thread.sleep(50L)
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

        handle.setSequentialRange(headStart, tailEnd)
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
            if (!handle.havePiece(p)) {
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
        if (!outFile.exists()) {
            runCatching {
                val params = org.libtorrent4j.swig.add_torrent_params().apply {
                    set_ti(ti.swig())
                }
                val vec = libtorrent.write_torrent_file_buf_ex(params)
                val bytes = Vectors.byte_vector2bytes(vec)
                if (bytes.isNotEmpty()) {
                    outFile.writeBytes(bytes)
                }
            }
        }
    }

    private fun findHandle(infoHashHex: String): TorrentHandle? {
        if (!_isRunning.value) return null
        val sha = runCatching { Sha1Hash.parseHex(infoHashHex) }.getOrNull() ?: return null
        val handle = sessionManager.find(sha)
        return if (handle != null && handle.isValid) handle else null
    }

    private fun buildFlags(sequential: Boolean, paused: Boolean): torrent_flags_t {
        var flags = torrent_flags_t()
        if (sequential) flags = flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (paused) flags = flags.or_(TorrentFlags.PAUSED)
        return flags
    }

    companion object {
        private const val HEAD_PLAYABLE_BYTES = 8L * 1024L * 1024L
        private const val TAIL_PLAYABLE_BYTES = 2L * 1024L * 1024L
    }
}
