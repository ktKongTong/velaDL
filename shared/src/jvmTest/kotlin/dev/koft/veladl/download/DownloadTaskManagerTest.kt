package dev.koft.veladl.download

import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.DownloadSpec
import dev.koft.veladl.engine.EngineCapability
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineId
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.StreamUrlProvider
import dev.koft.veladl.engine.TaskPrioritySchedulable
import dev.koft.veladl.engine.TorrentCapability
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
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
        val protocolFamily: ProtocolFamily,
        engineId: String = if (protocolFamily == ProtocolFamily.HTTP) "fake_http" else EngineId.LIBTORRENT_VALUE,
        capabilities: Set<EngineCapability> = setOf(EngineCapability.CLOUD_MIRROR),
    ) : DownloadEngine, RangeReadable, TaskPrioritySchedulable, TorrentCapability {
        override val descriptor = EngineDescriptor(
            id = EngineId(engineId),
            supportedProtocols = setOf(protocolFamily),
            displayName = engineId,
            shortLabel = engineId,
            description = engineId,
            capabilities = capabilities,
        )
        override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
        val started = mutableListOf<Pair<String, Boolean>>()
        val startedHeaders = mutableMapOf<String, Map<String, String>>()
        val cloudMirrors = mutableListOf<Pair<String, String?>>()
        val updatedSelections = mutableListOf<Pair<String, List<Int>>>()
        val paused = mutableListOf<String>()
        val removed = mutableListOf<Pair<String, Boolean>>()
        val markedPaused = mutableListOf<String>()
        val playbackPriorities = mutableListOf<Pair<String?, Boolean>>()
        val boosted = mutableListOf<Pair<String, Int>>()
        var startHook: (suspend (DownloadTask, Boolean, Map<String, String>) -> Unit)? = null
        var refreshTransform: (DownloadTask, Int?) -> DownloadTask = { task, streamingIdx ->
            task.copy(streamingFileIndex = streamingIdx)
        }
        var mediaFileResolver: (DownloadTask, Int) -> File? = { _, _ -> null }

        override fun canHandle(uri: String): Boolean = when (protocolFamily) {
            ProtocolFamily.TORRENT -> uri.trim().startsWith("magnet:", ignoreCase = true)
            ProtocolFamily.HTTP -> uri.trim().startsWith("https://", ignoreCase = true) ||
                uri.trim().startsWith("http://", ignoreCase = true)
            ProtocolFamily.GENERIC -> false
        }

        override suspend fun startOrResume(
            task: DownloadTask,
            sequential: Boolean,
            requestHeaders: Map<String, String>,
        ) {
            started += task.infoHash to sequential
            if (requestHeaders.isNotEmpty()) {
                startedHeaders[task.infoHash] = requestHeaders
            }
            startHook?.invoke(task, sequential, requestHeaders)
        }

        override fun setWebSeedMirror(taskId: String, mirrorUrl: String?) {
            cloudMirrors += taskId to mirrorUrl
        }

        override suspend fun updateSelectedFiles(task: DownloadTask, selectedIndices: List<Int>) {
            updatedSelections += task.infoHash to selectedIndices
        }

        override suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> =
            Result.failure(UnsupportedOperationException("Not used in unit test"))

        override suspend fun fetchMagnetMetadata(
            magnetUri: String,
            timeoutMs: Long,
        ): Result<ParsedTorrentMetadata> =
            Result.failure(UnsupportedOperationException("Not used in unit test"))

        override suspend fun pause(taskId: String) {
            paused += taskId
        }

        override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {
            removed += task.infoHash to deleteLocalFiles
        }

        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
            refreshTransform(task, streamingFileIndex)

        override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? =
            mediaFileResolver(task, fileIndex)

        override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = task.totalBytes

        override fun readRange(
            task: DownloadTask,
            fileIndex: Int,
            startByte: Long,
            length: Int,
            isCancelled: () -> Boolean,
            timeoutMs: Long,
        ): ByteArray? = ByteArray(length.coerceAtLeast(0))

        override fun prepareFile(task: DownloadTask, fileIndex: Int) {
            boosted += task.infoHash to fileIndex
        }

        override fun setPriorityTask(taskId: String?, throttleBackground: Boolean) {
            playbackPriorities += taskId to throttleBackground
        }

        override fun markPaused(taskId: String) {
            markedPaused += taskId
        }

        override fun inferFileName(url: String): String =
            url.substringAfterLast('/').substringBefore('?').ifBlank { "video.mp4" }
    }

    private fun createManager(
        repo: InMemoryTaskRepository = InMemoryTaskRepository(),
        torrent: FakeProvider = FakeProvider(ProtocolFamily.TORRENT),
        http: FakeProvider = FakeProvider(ProtocolFamily.HTTP),
    ): Triple<DownloadTaskManager, InMemoryTaskRepository, Pair<FakeProvider, FakeProvider>> {
        val manager = DownloadTaskManager(
            taskRepository = repo,
            torrentEngine = torrent,
            httpEngine = http,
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
        assertEquals(ProtocolFamily.TORRENT, magnetRes.task.protocolFamily)
        assertEquals(1, torrent.started.size)
        assertEquals(0, http.started.size)

        val httpRes = manager.enqueueUrl("https://cdn.example.com/movie.mkv").getOrThrow()
        assertFalse(httpRes.alreadyExisted)
        assertEquals(ProtocolFamily.HTTP, httpRes.task.protocolFamily)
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
        assertEquals(TaskStatus.WAITING, res.task.status)
        assertTrue(res.task.isPlayable)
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
                status = TaskStatus.WAITING,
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
                protocolFamily = ProtocolFamily.HTTP,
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

    @Test
    fun concurrencyQueue_limitsActiveTasksAndPromotesOnPauseOrCompletion() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers

        val hashes = listOf(
            "1111111111111111111111111111111111111111",
            "2222222222222222222222222222222222222222",
            "3333333333333333333333333333333333333333",
            "4444444444444444444444444444444444444444",
            "5555555555555555555555555555555555555555",
            "6666666666666666666666666666666666666666",
        )
        hashes.forEachIndexed { idx, hash ->
            assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$hash&dn=Task$idx").isSuccess)
        }

        // Default concurrency limit is 5, so the 6th task queues cleanly without starting provider
        assertEquals(5, torrent.started.size)
        assertEquals(setOf(hashes[5]), manager.queuedTaskIds.value)
        assertEquals(TaskStatus.WAITING, repo.getTask(hashes[5])!!.status)

        // Pausing the first task frees a slot and promotes the 6th queued task
        manager.pauseTask(hashes[0])
        assertTrue(manager.queuedTaskIds.value.isEmpty())
        assertEquals(6, torrent.started.size)
        assertEquals(hashes[5], torrent.started.last().first)
        assertEquals(TaskStatus.PAUSED, repo.getTask(hashes[0])!!.status)
    }

    @Test
    fun playbackPriority_keepsOtherActiveTasksRunningAndPromotesQueuedTargetWithoutPausing() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, http) = providers
        manager.updateMaxConcurrentDownloads(2)

        val activeOne = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val activeTwo = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val queuedTarget = "cccccccccccccccccccccccccccccccccccccccc"
        val manualPaused = "dddddddddddddddddddddddddddddddddddddddd"

        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$activeOne&dn=ActiveOne").isSuccess)
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$activeTwo&dn=ActiveTwo").isSuccess)
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$queuedTarget&dn=QueuedTarget").isSuccess)
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$manualPaused&dn=ManualPaused").isSuccess)
        manager.pauseTask(manualPaused)

        // Both activeOne and activeTwo run while queuedTarget and manualPaused wait in queue
        assertEquals(listOf(activeOne to false, activeTwo to false), torrent.started)
        assertTrue(queuedTarget in manager.queuedTaskIds.value)

        torrent.started.clear()
        torrent.paused.clear()
        torrent.playbackPriorities.clear()
        http.playbackPriorities.clear()

        manager.preparePlaybackPriority(queuedTarget, fileIndex = 1, sequential = true)

        // Other active tasks must NOT be paused, and queuedTarget starts immediately with top priority.
        assertTrue(torrent.paused.isEmpty())
        assertTrue(http.paused.isEmpty())
        assertFalse(queuedTarget in manager.queuedTaskIds.value)
        assertEquals(listOf(queuedTarget to true), torrent.started)
        assertEquals(listOf(queuedTarget to 1), torrent.boosted)
        assertEquals(listOf(queuedTarget to true), torrent.playbackPriorities)
        assertEquals(listOf(queuedTarget to true), http.playbackPriorities)
        assertEquals(TaskStatus.PAUSED, repo.getTask(manualPaused)!!.status)

        manager.clearPlaybackPriority()

        assertEquals(listOf(queuedTarget to true, null to false), torrent.playbackPriorities)
        assertEquals(listOf(queuedTarget to true, null to false), http.playbackPriorities)
        assertEquals(TaskStatus.PAUSED, repo.getTask(manualPaused)!!.status)
    }

    @Test
    fun `resolveCompletedLocalFile returns file only when fully downloaded on disk`() = runTest {
        val completeFile = tempFolder.newFile("complete.mkv").apply { writeBytes(ByteArray(1024)) }
        val sparseFile = tempFolder.newFile("partial.mkv").apply { writeBytes(ByteArray(1024)) }
        val hash = "3333333333333333333333333333333333333333"
        val episodeComplete = TorrentFileEntry(
            index = 0,
            path = "ep01.mkv",
            sizeBytes = 1024L,
            downloadedBytes = 1024L,
            selected = true,
            isVideo = true,
            playable = true,
        )
        val episodePartial = TorrentFileEntry(
            index = 1,
            path = "ep02.mkv",
            sizeBytes = 2048L,
            downloadedBytes = 512L,
            selected = true,
            isVideo = true,
            playable = true,
        )
        val task = DownloadTask(
            infoHash = hash,
            title = "Series",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            savePath = tempFolder.root.absolutePath,
            totalBytes = 3072L,
            downloadedBytes = 1536L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 0,
            status = TaskStatus.DOWNLOADING,
            protocolFamily = ProtocolFamily.TORRENT,
            selectedFileIndices = listOf(0, 1),
            files = listOf(episodeComplete, episodePartial),
        )
        val torrent = FakeProvider(ProtocolFamily.TORRENT).apply {
            mediaFileResolver = { _, idx -> if (idx == 0) completeFile else sparseFile }
        }
        val (manager, repo, _) = createManager(torrent = torrent)
        repo.upsertTask(task)

        assertEquals(completeFile, manager.resolveCompletedLocalFile(task, episodeComplete))
        assertNull(manager.resolveCompletedLocalFile(task, episodePartial))
    }

    @Test
    fun updateTaskCloudMirror_normalizesAndPersistsMirrorUrl() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "4444444444444444444444444444444444444444"
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$hash&dn=CloudTest").isSuccess)

        manager.updateTaskCloudMirror(hash, "  https://cdn.example.com/movie.mp4  ")
        assertEquals("https://cdn.example.com/movie.mp4", repo.getTask(hash)!!.cloudMirrorUrl)
        assertEquals(hash to "https://cdn.example.com/movie.mp4", torrent.cloudMirrors.last())

        manager.updateTaskCloudMirror(hash, "ftp://invalid.example.com/a.mp4")
        assertNull(repo.getTask(hash)!!.cloudMirrorUrl)
        assertEquals(hash to null, torrent.cloudMirrors.last())
    }

    @Test
    fun stickyEngineBinding_keepsOldTasksOnOriginalEngineAfterDefaultSwitch() = runTest {
        val repo = InMemoryTaskRepository()
        val libtorrent = FakeProvider(ProtocolFamily.TORRENT, EngineId.LIBTORRENT_VALUE)
        val altEngine = FakeProvider(ProtocolFamily.TORRENT, "alt_torrent")
        val http = FakeProvider(ProtocolFamily.HTTP, "fake_http")
        val registry = EngineRegistry(initialDefaultTorrentEngineId = EngineId.LIBTORRENT_VALUE).apply {
            register(libtorrent)
            register(altEngine)
            register(http)
        }
        val manager = DownloadTaskManager(repo, registry, { tempFolder.root })

        val h1 = "1111111111111111111111111111111111111111"
        val h2 = "2222222222222222222222222222222222222222"

        val t1 = manager.enqueue(DownloadSpec.Magnet("magnet:?xt=urn:btih:$h1")).getOrThrow().task
        assertEquals(EngineId.LIBTORRENT_VALUE, t1.engineId)

        registry.setDefaultEngine(ProtocolFamily.TORRENT, "alt_torrent")
        val t2 = manager.enqueue(DownloadSpec.Magnet("magnet:?xt=urn:btih:$h2")).getOrThrow().task
        assertEquals("alt_torrent", t2.engineId)

        manager.pauseTask(h1)
        manager.pauseTask(h2)
        assertEquals(listOf(h1), libtorrent.paused)
        assertEquals(listOf(h2), altEngine.paused)
    }

    @Test
    fun enqueueHttpSpec_forwardsCustomHeadersToHttpEngine() = runTest {
        val (manager, _, providers) = createManager()
        val (_, http) = providers
        val headers = mapOf("Referer" to "https://example.com/", "Cookie" to "k=v")
        val res = manager.enqueue(
            DownloadSpec.Http(
                url = "https://cdn.example.com/clip.mp4",
                fileName = "clip.mp4",
                headers = headers,
            ),
        ).getOrThrow()

        assertEquals("fake_http", res.task.engineId)
        assertEquals(headers, http.startedHeaders[res.task.infoHash])
    }

    @Test
    fun streamUrlProvider_and_cloudMirrorCapability_areGatedByBoundEngine() = runTest {
        val repo = InMemoryTaskRepository()
        val hash = "5555555555555555555555555555555555555555"
        val streamUrlEngine = object : DownloadEngine, StreamUrlProvider {
            override val descriptor = EngineDescriptor(
                id = EngineId("external_engine"),
                supportedProtocols = setOf(ProtocolFamily.TORRENT, ProtocolFamily.HTTP),
                displayName = "External Engine",
                shortLabel = "External",
                description = "Fake External Engine",
                capabilities = setOf(EngineCapability.CONCURRENT_LIMIT),
            )
            override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
            override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = 100L
            override fun localStreamUrl(task: DownloadTask, fileIndex: Int): String =
                "http://127.0.0.1:19999/tok/${task.infoHash}/$fileIndex"
        }
        val registry = EngineRegistry(initialDefaultTorrentEngineId = "external_engine").apply {
            register(streamUrlEngine)
        }
        val manager = DownloadTaskManager(repo, registry, { tempFolder.root })
        val task = manager.enqueue(DownloadSpec.Magnet("magnet:?xt=urn:btih:$hash")).getOrThrow().task

        assertEquals(
            "http://127.0.0.1:19999/tok/$hash/0",
            manager.resolveDirectStreamUrl(task, 0),
        )
        assertFalse(manager.supportsCloudMirror(task))
    }

    @Test
    fun enqueueMagnet_persistsMediaInfo_andBackfillsExistingTaskWithoutOverwriting() = runTest {
        val (manager, repo, _) = createManager()
        val hashA = "7777777777777777777777777777777777777777"
        val hashB = "8888888888888888888888888888888888888888"
        val mediaFirst = dev.koft.veladl.domain.model.MediaInfo(
            mediaId = "tmdb:movie:1",
            title = "First Title",
            coverUrl = "https://img.example.com/1.jpg",
            year = 2025,
            rating = 8.6,
            source = dev.koft.veladl.domain.model.MediaSource.TMDB,
        )
        val mediaSecond = dev.koft.veladl.domain.model.MediaInfo(
            mediaId = "tmdb:movie:2",
            title = "Second Title",
            coverUrl = "https://img.example.com/2.jpg",
            source = dev.koft.veladl.domain.model.MediaSource.TMDB,
        )

        val createdA = manager.enqueue(
            DownloadSpec.Magnet(
                uri = "magnet:?xt=urn:btih:$hashA&dn=Raw.Release",
                mediaInfo = mediaFirst,
            ),
        ).getOrThrow().task
        assertEquals(mediaFirst, createdA.mediaInfo)
        assertEquals(mediaFirst, repo.getTask(hashA)?.mediaInfo)

        // Re-enqueueing with different mediaInfo keeps the original stored metadata.
        assertTrue(
            manager.enqueue(
                DownloadSpec.Magnet(
                    uri = "magnet:?xt=urn:btih:$hashA&dn=Raw.Release",
                    mediaInfo = mediaSecond,
                ),
            ).isSuccess,
        )
        assertEquals(mediaFirst, repo.getTask(hashA)?.mediaInfo)

        // Existing task without mediaInfo gets backfilled on subsequent enqueue.
        val createdB = manager.enqueue(
            DownloadSpec.Magnet(uri = "magnet:?xt=urn:btih:$hashB&dn=Raw.B"),
        ).getOrThrow().task
        assertNull(createdB.mediaInfo)
        assertTrue(
            manager.enqueue(
                DownloadSpec.Magnet(
                    uri = "magnet:?xt=urn:btih:$hashB&dn=Raw.B",
                    mediaInfo = mediaSecond,
                ),
            ).isSuccess,
        )
        assertEquals(mediaSecond, repo.getTask(hashB)?.mediaInfo)
    }

    @Test
    fun updateTaskMediaInfo_respectsOverwriteFlag() = runTest {
        val (manager, repo, _) = createManager()
        val hash = "9999999999999999999999999999999999999999"
        val mediaInitial = dev.koft.veladl.domain.model.MediaInfo(
            mediaId = "bgm:1",
            title = "Initial",
            source = dev.koft.veladl.domain.model.MediaSource.BANGUMI,
        )
        val mediaUpdated = dev.koft.veladl.domain.model.MediaInfo(
            mediaId = "tmdb:tv:2",
            title = "Updated",
            source = dev.koft.veladl.domain.model.MediaSource.TMDB,
        )

        assertTrue(
            manager.enqueue(DownloadSpec.Magnet("magnet:?xt=urn:btih:$hash&dn=Test.Show")).isSuccess,
        )
        assertNull(repo.getTask(hash)?.mediaInfo)

        val persisted = manager.updateTaskMediaInfo(hash, mediaInitial, overwriteExisting = false)
        assertEquals(mediaInitial, persisted?.mediaInfo)
        assertEquals(mediaInitial, repo.getTask(hash)?.mediaInfo)

        val kept = manager.updateTaskMediaInfo(hash, mediaUpdated, overwriteExisting = false)
        assertEquals(mediaInitial, kept?.mediaInfo)
        assertEquals(mediaInitial, repo.getTask(hash)?.mediaInfo)

        val overwritten = manager.updateTaskMediaInfo(hash, mediaUpdated, overwriteExisting = true)
        assertEquals(mediaUpdated, overwritten?.mediaInfo)
        assertEquals(mediaUpdated, repo.getTask(hash)?.mediaInfo)
    }

    @Test
    fun updateTaskSelectedFiles_updatesActiveTaskSelectionAndNotifiesEngine() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1"
        val files = listOf(
            TorrentFileEntry(0, "ep1.mkv", 1_000L, downloadedBytes = 400L, selected = true, isVideo = true),
            TorrentFileEntry(1, "ep2.mkv", 2_000L, downloadedBytes = 0L, selected = false, isVideo = true),
            TorrentFileEntry(2, "extra.txt", 100L, downloadedBytes = 0L, selected = true, isVideo = false),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = hash,
                title = "Show",
                magnetUri = "magnet:?xt=urn:btih:$hash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 1_100L,
                downloadedBytes = 400L,
                downloadSpeedBytes = 50L,
                uploadSpeedBytes = 10L,
                peers = 3,
                status = TaskStatus.DOWNLOADING,
                selectedFileIndices = listOf(0, 2),
                primaryMediaFile = "ep1.mkv",
                files = files,
            ),
        )

        val updated = manager.updateTaskSelectedFiles(hash, listOf(1, 0, 1), sequential = false).getOrThrow()

        assertEquals(listOf(0, 1), updated.selectedFileIndices)
        assertEquals(3_000L, updated.totalBytes)
        assertEquals(400L, updated.downloadedBytes)
        assertEquals("ep2.mkv", updated.primaryMediaFile)
        assertEquals(TaskStatus.DOWNLOADING, updated.status)
        assertTrue(updated.files[0].selected)
        assertTrue(updated.files[1].selected)
        assertFalse(updated.files[2].selected)
        assertEquals(listOf(hash to listOf(0, 1)), torrent.updatedSelections)
        assertEquals(listOf(0, 1), repo.getTask(hash)!!.selectedFileIndices)
    }

    @Test
    fun updateTaskSelectedFiles_completesTaskWhenOnlyFinishedFilesRemain() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        manager.updateMaxConcurrentDownloads(1)

        val hash = "b1b1b1b1b1b1b1b1b1b1b1b1b1b1b1b1b1b1b1b1"
        val queuedHash = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2"
        val files = listOf(
            TorrentFileEntry(0, "ep1.mkv", 1_000L, downloadedBytes = 1_000L, selected = true, isVideo = true, playable = true),
            TorrentFileEntry(1, "ep2.mkv", 2_000L, downloadedBytes = 200L, selected = true, isVideo = true),
        )
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$hash&dn=Active").isSuccess)
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$queuedHash&dn=Queued").isSuccess)
        assertTrue(queuedHash in manager.queuedTaskIds.value)
        repo.upsertTask(
            repo.getTask(hash)!!.copy(
                totalBytes = 3_000L,
                downloadedBytes = 1_200L,
                status = TaskStatus.DOWNLOADING,
                selectedFileIndices = listOf(0, 1),
                files = files,
            ),
        )
        torrent.started.clear()
        torrent.paused.clear()

        val updated = manager.updateTaskSelectedFiles(hash, listOf(0), sequential = false).getOrThrow()

        assertEquals(TaskStatus.COMPLETED, updated.status)
        assertEquals(1_000L, updated.totalBytes)
        assertEquals(1_000L, updated.downloadedBytes)
        assertEquals(0L, updated.downloadSpeedBytes)
        assertEquals(200L, updated.files[1].downloadedBytes)
        assertEquals(listOf(hash to listOf(0)), torrent.updatedSelections)
        assertEquals(listOf(hash), torrent.paused)
        assertTrue(manager.queuedTaskIds.value.isEmpty())
        assertEquals(queuedHash, torrent.started.single().first)
    }

    @Test
    fun updateTaskSelectedFiles_resumesCompletedTaskWhenNewIncompleteFileAdded() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1"
        val files = listOf(
            TorrentFileEntry(0, "ep1.mkv", 1_000L, downloadedBytes = 1_000L, selected = true, isVideo = true, playable = true),
            TorrentFileEntry(1, "ep2.mkv", 2_000L, downloadedBytes = 0L, selected = false, isVideo = true),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = hash,
                title = "Show",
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

        val updated = manager.updateTaskSelectedFiles(hash, listOf(0, 1), sequential = true).getOrThrow()

        assertEquals(TaskStatus.WAITING, updated.status)
        assertTrue(updated.isPlayable)
        assertEquals(3_000L, updated.totalBytes)
        assertEquals(1_000L, updated.downloadedBytes)
        assertEquals(listOf(hash to listOf(0, 1)), torrent.updatedSelections)
        assertEquals(listOf(hash to true), torrent.started)
    }

    @Test
    fun updateTaskSelectedFiles_keepsPausedStateWithoutResuming() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1"
        val files = listOf(
            TorrentFileEntry(0, "ep1.mkv", 1_000L, downloadedBytes = 500L, selected = true, isVideo = true),
            TorrentFileEntry(1, "ep2.mkv", 2_000L, downloadedBytes = 0L, selected = false, isVideo = true),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = hash,
                title = "PausedShow",
                magnetUri = "magnet:?xt=urn:btih:$hash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 1_000L,
                downloadedBytes = 500L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.PAUSED,
                selectedFileIndices = listOf(0),
                files = files,
            ),
        )

        val updated = manager.updateTaskSelectedFiles(hash, listOf(0, 1), sequential = false).getOrThrow()

        assertEquals(TaskStatus.PAUSED, updated.status)
        assertEquals(listOf(0, 1), updated.selectedFileIndices)
        assertEquals(listOf(hash to listOf(0, 1)), torrent.updatedSelections)
        assertTrue(torrent.started.isEmpty())
    }

    @Test
    fun updateTaskSelectedFiles_rejectsEmptyOrInvalidSelection() = runTest {
        val (manager, repo, providers) = createManager()
        val (torrent, _) = providers
        val hash = "e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1"
        val files = listOf(
            TorrentFileEntry(0, "ep1.mkv", 1_000L, selected = true, isVideo = true),
            TorrentFileEntry(1, "ep2.mkv", 2_000L, selected = false, isVideo = true),
        )
        repo.upsertTask(
            DownloadTask(
                infoHash = hash,
                title = "Show",
                magnetUri = "magnet:?xt=urn:btih:$hash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 1_000L,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.DOWNLOADING,
                selectedFileIndices = listOf(0),
                files = files,
            ),
        )

        assertTrue(manager.updateTaskSelectedFiles(hash, emptyList(), sequential = false).isFailure)
        assertTrue(manager.updateTaskSelectedFiles(hash, listOf(99), sequential = false).isFailure)
        assertEquals(listOf(0), repo.getTask(hash)!!.selectedFileIndices)
        assertTrue(torrent.updatedSelections.isEmpty())
    }

    @Test
    fun syncTasksToDatabase_and_deleteTask_areNotBlockedByStalledStartOrResume() = runBlocking {
        val stalledHash = "f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1"
        val healthyHash = "f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2"
        val stalledEntered = CompletableDeferred<Unit>()
        val stalledCancelled = CompletableDeferred<Unit>()
        val torrent = FakeProvider(ProtocolFamily.TORRENT).apply {
            startHook = { task, _, _ ->
                if (task.infoHash == stalledHash) {
                    stalledEntered.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        stalledCancelled.complete(Unit)
                    }
                }
            }
            refreshTransform = { task, _ ->
                if (task.infoHash == healthyHash) {
                    task.copy(status = TaskStatus.DOWNLOADING, downloadSpeedBytes = 3_400_000L, downloadedBytes = 1024L)
                } else {
                    task.copy(downloadedBytes = 256L)
                }
            }
        }
        val (manager, repo, _) = createManager(torrent = torrent)
        repo.upsertTask(
            DownloadTask(
                infoHash = healthyHash,
                title = "Healthy",
                magnetUri = "magnet:?xt=urn:btih:$healthyHash",
                savePath = tempFolder.root.absolutePath,
                totalBytes = 4096L,
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.WAITING,
            ),
        )

        val enqueueJob = launch(Dispatchers.Default) {
            manager.enqueueMagnet("magnet:?xt=urn:btih:$stalledHash&dn=Stalled")
        }
        withTimeout(2_000L) { stalledEntered.await() }

        // syncTasksToDatabase must update BOTH tasks promptly even while stalledHash is inside startOrResume.
        withTimeout(2_000L) { manager.syncTasksToDatabase() }
        assertEquals(TaskStatus.DOWNLOADING, repo.getTask(healthyHash)?.status)
        assertEquals(3_400_000L, repo.getTask(healthyHash)?.downloadSpeedBytes)
        assertEquals(256L, repo.getTask(stalledHash)?.downloadedBytes)

        // deleteTask must cancel the in-flight startOrResume and remove the task immediately.
        withTimeout(2_000L) { manager.deleteTask(stalledHash, deleteLocalFiles = true) }
        withTimeout(2_000L) { stalledCancelled.await() }
        withTimeout(2_000L) { enqueueJob.join() }
        assertNull(repo.getTask(stalledHash))
        assertEquals(listOf(stalledHash to true), torrent.removed)
    }

    @Test
    fun startOrResumeFailure_marksTaskErrorAndFreesConcurrencySlot() = runTest {
        val failHash = "e2e2e2e2e2e2e2e2e2e2e2e2e2e2e2e2e2e2e2e2"
        val nextHash = "e3e3e3e3e3e3e3e3e3e3e3e3e3e3e3e3e3e3e3e3"
        val torrent = FakeProvider(ProtocolFamily.TORRENT).apply {
            startHook = { task, _, _ ->
                if (task.infoHash == failHash) {
                    error("外部引擎解析磁力元数据超时或失败")
                }
            }
        }
        val (manager, repo, _) = createManager(torrent = torrent)
        manager.updateMaxConcurrentDownloads(1)

        // Must NOT throw or crash the caller.
        val res = manager.enqueueMagnet("magnet:?xt=urn:btih:$failHash&dn=Fail").getOrThrow()
        assertFalse(res.alreadyExisted)
        val failed = repo.getTask(failHash)!!
        assertEquals(TaskStatus.ERROR, failed.status)
        assertEquals("外部引擎解析磁力元数据超时或失败", failed.errorMessage)
        assertEquals(0L, failed.downloadSpeedBytes)

        // Slot must be freed so the next task starts immediately without queueing.
        assertTrue(manager.enqueueMagnet("magnet:?xt=urn:btih:$nextHash&dn=Next").isSuccess)
        assertTrue(manager.queuedTaskIds.value.isEmpty())
        assertTrue(torrent.started.any { it.first == nextHash })
    }
}
