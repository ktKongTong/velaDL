package com.mgp.app.download

import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.torrent.ParsedTorrentMetadata
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DownloadTaskManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryTaskRepository : TaskRepository {
        private val map = ConcurrentHashMap<String, DownloadTask>()
        private val flow = MutableStateFlow<List<DownloadTask>>(emptyList())

        override fun observeTasks(): Flow<List<DownloadTask>> = flow.asStateFlow()

        override suspend fun getTask(infoHash: String): DownloadTask? = map[infoHash]

        override suspend fun getAllTasks(): List<DownloadTask> =
            map.values.sortedByDescending { it.createdAtEpochMs }

        override suspend fun upsertTask(task: DownloadTask) {
            map[task.infoHash] = task
            flow.value = getAllTasks()
        }

        override suspend fun deleteTask(infoHash: String) {
            map.remove(infoHash)
            flow.value = getAllTasks()
        }
    }

    private class FakeProvider(
        override val providerType: DownloadProviderType,
    ) : DownloadProvider {
        val started = mutableListOf<Pair<String, Boolean>>()
        val paused = mutableListOf<String>()
        val removed = mutableListOf<Pair<String, Boolean>>()
        val markedPaused = mutableListOf<String>()
        var refreshTransform: (DownloadTask, Int?) -> DownloadTask = { task, streamingIdx ->
            task.copy(streamingFileIndex = streamingIdx)
        }

        override fun canHandle(uri: String): Boolean = when (providerType) {
            DownloadProviderType.TORRENT -> uri.trim().startsWith("magnet:", ignoreCase = true)
            DownloadProviderType.HTTP -> uri.trim().startsWith("https://", ignoreCase = true) ||
                uri.trim().startsWith("http://", ignoreCase = true)
        }

        override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) {
            started += task.infoHash to sequential
        }

        override suspend fun pause(taskId: String) {
            paused += taskId
        }

        override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {
            removed += task.infoHash to deleteLocalFiles
        }

        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
            refreshTransform(task, streamingFileIndex)

        override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null

        override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = task.totalBytes

        override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean = task.isPlayable

        override fun ensureRangeAvailable(
            task: DownloadTask,
            fileIndex: Int,
            startByte: Long,
            length: Int,
            isCancelled: () -> Boolean,
            timeoutMs: Long,
        ): Boolean = true

        override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) {}

        override fun markPaused(taskId: String) {
            markedPaused += taskId
        }

        override fun inferFileName(url: String): String =
            url.substringAfterLast('/').substringBefore('?').ifBlank { "video.mp4" }
    }

    private fun createManager(
        repo: InMemoryTaskRepository = InMemoryTaskRepository(),
        torrent: FakeProvider = FakeProvider(DownloadProviderType.TORRENT),
        http: FakeProvider = FakeProvider(DownloadProviderType.HTTP),
    ): Triple<DownloadTaskManager, InMemoryTaskRepository, Pair<FakeProvider, FakeProvider>> {
        val manager = DownloadTaskManager(
            taskRepository = repo,
            torrentProvider = torrent,
            httpProvider = http,
            downloadDirResolver = { tempFolder.root },
        )
        return Triple(manager, repo, torrent to http)
    }

    @Test
    fun enqueueUrl_routesMagnetAndHttpAndRejectsUnsupported() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, http) = providers
        val hash = "0123456789abcdef0123456789abcdef01234567"

        val magnetRes = manager.enqueueUrl("magnet:?xt=urn:btih:$hash&dn=Sample").getOrThrow()
        assertFalse(magnetRes.alreadyExisted)
        assertEquals(DownloadProviderType.TORRENT, magnetRes.task.providerType)
        assertEquals(1, torrent.started.size)
        assertEquals(0, http.started.size)

        val httpRes = manager.enqueueUrl("https://cdn.example.com/movie.mkv").getOrThrow()
        assertFalse(httpRes.alreadyExisted)
        assertEquals(DownloadProviderType.HTTP, httpRes.task.providerType)
        assertEquals("movie.mkv", httpRes.task.title)
        assertEquals(1, http.started.size)
        assertEquals(2, repo.getAllTasks().size)

        val badRes = manager.enqueueUrl("ftp://example.com/file.mp4")
        assertTrue(badRes.isFailure)
    }

    @Test
    fun enqueueMagnet_deduplicatesCaseAndBase32AndSkipsCompletedRestart() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        // 32-char Base32 of 20 zero bytes = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA
        val base32Magnet = "magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&dn=Zero"
        val hexHash = "0000000000000000000000000000000000000000"

        val first = manager.enqueueMagnet(base32Magnet).getOrThrow()
        assertFalse(first.alreadyExisted)
        assertEquals(hexHash, first.task.infoHash)
        assertEquals(1, torrent.started.size)

        val dup = manager.enqueueMagnet("magnet:?xt=urn:btih:${hexHash.uppercase()}").getOrThrow()
        assertTrue(dup.alreadyExisted)
        assertEquals(1, repo.getAllTasks().size)

        // Completed task should not be restarted on duplicate enqueue
        repo.upsertTask(first.task.copy(status = TaskStatus.COMPLETED))
        val countBefore = torrent.started.size
        val afterComplete = manager.enqueueMagnet(base32Magnet).getOrThrow()
        assertTrue(afterComplete.alreadyExisted)
        assertEquals(countBefore, torrent.started.size)
    }

    @Test
    fun enqueueTorrentMetadata_completedTaskRestartsIfNewFilesSelected() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val files = listOf(
            TorrentFileEntry(index = 0, path = "ep1.mkv", sizeBytes = 1_000L, downloadedBytes = 1_000L, selected = true, isVideo = true, playable = true),
            TorrentFileEntry(index = 1, path = "ep2.mkv", sizeBytes = 2_000L, downloadedBytes = 0L, selected = false, isVideo = true, playable = false),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = hash,
                title = "Season 1",
                magnetUri = "magnet:?xt=urn:btih:$hash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 1_000L,
                downloadedBytes = 1_000L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.COMPLETED,
                selectedFileIndices = listOf(0),
                files = files,
            ),
        )

        val meta = ParsedTorrentMetadata(
            infoHash = hash,
            title = "Season 1",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            totalBytes = 3_000L,
            files = files,
            torrentBytes = byteArrayOf(1, 2, 3),
        )
        val res = manager.enqueueTorrentMetadata(meta, listOf(0, 1), sequential = true)
        assertTrue(res.alreadyExisted)
        assertEquals(TaskStatus.PLAYABLE, res.task.status)
        assertEquals(listOf(0, 1), res.task.selectedFileIndices)
        assertEquals(1, torrent.started.size)
    }

    @Test
    fun restoreSavedTasks_handlesPausedCompletedAndStaleStreaming() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, http) = providers
        val pausedHash = "1111111111111111111111111111111111111111"
        val streamingHash = "2222222222222222222222222222222222222222"
        val completedId = "3333333333333333333333333333333333333333"

        repo.upsertTask(
            DownloadTask(
                infoHash = pausedHash,
                title = "Paused",
                magnetUri = "magnet:?xt=urn:btih:$pausedHash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 100L,
                downloadedBytes = 50L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.PAUSED,
            ),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = streamingHash,
                title = "WasStreaming",
                magnetUri = "magnet:?xt=urn:btih:$streamingHash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 100L,
                downloadedBytes = 60L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.STREAMING,
                streamingFileIndex = 0,
            ),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = completedId,
                title = "Done",
                magnetUri = "https://example.com/done.mp4",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 100L,
                downloadedBytes = 100L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.COMPLETED,
                providerType = DownloadProviderType.HTTP,
            ),
        )

        manager.restoreSavedTasks(sequential = true)

        assertEquals(listOf(pausedHash), torrent.markedPaused)
        assertEquals(listOf(streamingHash to true), torrent.started)
        assertTrue(http.started.isEmpty())
        val restoredStreaming = repo.getTask(streamingHash)!!
        assertEquals(TaskStatus.WAITING, restoredStreaming.status)
        assertNull(restoredStreaming.streamingFileIndex)
    }

    @Test
    fun deleteTask_removesFromRepoAndPreventsSyncResurrection() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "abcdefabcdefabcdefabcdefabcdefabcdefabcd"
        val enqueued = manager.enqueueMagnet("magnet:?xt=urn:btih:$hash&dn=Test").getOrThrow()
        assertFalse(enqueued.alreadyExisted)

        manager.deleteTask(hash, deleteLocalFiles = true)
        assertNull(repo.getTask(hash))
        assertEquals(listOf(hash to true), torrent.removed)

        manager.syncTasksToDatabase()
        assertNull(repo.getTask(hash))
    }
}
