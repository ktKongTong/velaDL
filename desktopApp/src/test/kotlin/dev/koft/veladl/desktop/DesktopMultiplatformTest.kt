package dev.koft.veladl.desktop

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.koft.veladl.data.local.AppDatabase
import dev.koft.veladl.data.local.MIGRATION_7_8
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.plugin.QuickJsPluginRuntime
import dev.koft.veladl.data.repository.TaskRepositoryImpl
import dev.koft.veladl.desktop.data.DesktopBundledPluginSource
import dev.koft.veladl.desktop.data.DesktopSettingsStore
import dev.koft.veladl.desktop.download.DesktopTaskManager
import dev.koft.veladl.desktop.engine.DesktopTorrentEngine
import dev.koft.veladl.desktop.platform.DesktopOs
import dev.koft.veladl.desktop.platform.DesktopPlatformPaths
import dev.koft.veladl.desktop.server.DesktopStreamServer
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineId
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.TaskPrioritySchedulable
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class DesktopMultiplatformTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun resolvesPlatformDataDirsWithoutFilesystemSideEffects() {
        val fakeRoot = Files.createTempDirectory("vela-paths-test-").toFile()
        try {
            val macHome = File(fakeRoot, "mac-home")
            val winAppData = File(fakeRoot, "win-appdata")
            val linuxXdg = File(fakeRoot, "linux-xdg")

            val mac = DesktopPlatformPaths.resolveAppDataDir(DesktopOs.MACOS, userHome = macHome.path, env = emptyMap())
            assertTrue(mac.path.endsWith("Library/Application Support/velaDL"))
            assertFalse("resolveAppDataDir must not mkdirs()", mac.exists())

            val win = DesktopPlatformPaths.resolveAppDataDir(
                DesktopOs.WINDOWS,
                userHome = File(fakeRoot, "win-home").path,
                env = mapOf("APPDATA" to winAppData.path),
            )
            assertEquals(File(winAppData, "velaDL").path, win.path)
            assertFalse("resolveAppDataDir must not mkdirs()", win.exists())

            val linux = DesktopPlatformPaths.resolveAppDataDir(
                DesktopOs.LINUX,
                userHome = File(fakeRoot, "linux-home").path,
                env = mapOf("XDG_DATA_HOME" to linuxXdg.path),
            )
            assertEquals(File(linuxXdg, "velaDL").path, linux.path)
            assertFalse("resolveAppDataDir must not mkdirs()", linux.exists())

            val dl = DesktopPlatformPaths.resolveDefaultDownloadDir(userHome = macHome.path)
            assertFalse("resolveDefaultDownloadDir must not mkdirs()", dl.exists())
        } finally {
            fakeRoot.deleteRecursively()
        }
    }

    @Test
    fun room3WithBundledSqlitePersistsTasks() = runTest {
        val tempDir = Files.createTempDirectory("vela-desktop-db-").toFile()
        try {
            val dbFile = File(tempDir, "vela.db")
            val db = Room.databaseBuilder<AppDatabase>(name = dbFile.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(MIGRATION_7_8)
                .build()
            try {
                val repo = TaskRepositoryImpl(db.downloadTaskDao(), db.playbackHistoryDao())
                val task = DownloadTask(
                    infoHash = "0123456789abcdef0123456789abcdef01234567",
                    title = "Ubuntu ISO",
                    magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                    savePath = tempDir.absolutePath,
                    totalBytes = 1024L,
                    downloadedBytes = 512L,
                    downloadSpeedBytes = 0L,
                    uploadSpeedBytes = 0L,
                    peers = 3,
                    status = TaskStatus.PAUSED,
                    protocolFamily = ProtocolFamily.TORRENT,
                    engineId = "libtorrent",
                    createdAtEpochMs = 1_700_000_000_000L,
                )
                repo.upsertTask(task)
                val loaded = repo.getTask(task.infoHash)
                assertNotNull(loaded)
                assertEquals("Ubuntu ISO", loaded?.title)
                assertEquals(512L, loaded?.downloadedBytes)
            } finally {
                db.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun datastoreAndBundledQuickJsPluginsLoadOnDesktop() = runTest {
        val tempDir = Files.createTempDirectory("vela-desktop-plugins-").toFile()
        val client = HttpClient(OkHttp)
        try {
            val registry = PluginRegistry()
            val runtime = QuickJsPluginRuntime(client, json)
            val manager = PluginManager(registry, runtime, client, json)
            val bundled = DesktopBundledPluginSource()
            assertTrue("Expected built-in plugins in classpath resources", bundled.listPluginIds().isNotEmpty())

            manager.ensureInitialized(storageDir = tempDir, bundled = bundled)
            assertTrue("Expected plugins to be loaded", manager.all().isNotEmpty())

            val store = DesktopSettingsStore(
                storageFile = File(tempDir, "prefs.preferences_pb"),
                defaultDownloadDir = File(tempDir, "downloads"),
                json = json,
                pluginRegistry = registry,
            )
            store.setSearchProxyUrl("http://127.0.0.1:7890")
            assertEquals("http://127.0.0.1:7890", store.settings.first().searchProxyUrl)
        } finally {
            client.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun libtorrent4jParseTorrentBytesInitializesNativeAndGuardsRanges() = runTest {
        val tempDir = Files.createTempDirectory("vela-desktop-lt-").toFile()
        try {
            System.clearProperty("libtorrent4j.jni.path")
            val engine = DesktopTorrentEngine(fastResumeDir = File(tempDir, "fastresume"), downloadDirProvider = { tempDir })

            val pieceHash = ByteArray(20) { 0x11 }
            val infoDict = buildString {
                append("d6:lengthi1024e4:name8:test.bin12:piece lengthi16384e6:pieces20:")
            }.toByteArray(Charsets.ISO_8859_1) + pieceHash + "e".toByteArray(Charsets.ISO_8859_1)
            val torrentBytes = "d4:info".toByteArray(Charsets.ISO_8859_1) + infoDict + "e".toByteArray(Charsets.ISO_8859_1)

            val parsed = engine.parseTorrentBytes(torrentBytes)
            assertTrue("parseTorrentBytes failed: ${parsed.exceptionOrNull()}", parsed.isSuccess)
            assertEquals("test.bin", parsed.getOrThrow().title)
            assertEquals(1024L, parsed.getOrThrow().totalBytes)
            assertTrue(File(tempDir, "fastresume/${parsed.getOrThrow().infoHash}.torrent").isFile)

            // Timeout waiting for missing pieces must return false (never read zero-filled bytes).
            val requested = mutableListOf<Int>()
            val ready = engine.waitForPieces(
                startPiece = 0,
                endPiece = 1,
                timeoutMs = 30L,
                isCancelled = { false },
                hasPiece = { false },
                requestPiece = { requested += it },
                sleepMs = 10L,
            )
            assertFalse(ready)
            assertEquals(listOf(0, 1), requested)

            // Path traversal must be rejected by resolveMediaFile.
            val outsideFile = File(tempDir, "secret.txt").apply { writeText("secret") }
            val downloadRoot = File(tempDir, "downloads").apply { mkdirs() }
            val traversalTask = DownloadTask(
                infoHash = parsed.getOrThrow().infoHash,
                title = "evil",
                magnetUri = "magnet:?xt=urn:btih:${parsed.getOrThrow().infoHash}",
                savePath = downloadRoot.absolutePath,
                totalBytes = outsideFile.length(),
                downloadedBytes = outsideFile.length(),
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 0,
                status = TaskStatus.COMPLETED,
                files = listOf(TorrentFileEntry(0, "../secret.txt", outsideFile.length())),
                createdAtEpochMs = 1L,
            )
            assertNull(engine.resolveMediaFile(traversalTask, 0))
            assertNull(engine.readRange(traversalTask, 0, -1L, 10, { false }, 10L))
            assertNull(engine.readRange(traversalTask, 0, 0L, 0, { false }, 10L))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun taskManagerPreventsDeleteAndPauseRacesAndEnforcesStickyEngine() = runTest {
        val tempDir = Files.createTempDirectory("vela-tm-race-").toFile()
        try {
            val repo = InMemoryTaskRepository()
            val refreshEntered = CompletableDeferred<Unit>()
            val releaseRefresh = CompletableDeferred<Unit>()
            val stickyEngine = FakeEngine(
                id = "sticky",
                onRefresh = { task, _ ->
                    refreshEntered.complete(Unit)
                    releaseRefresh.await()
                    task.copy(status = TaskStatus.DOWNLOADING, downloadSpeedBytes = 1024L, downloadedBytes = 500L)
                },
            )
            val otherDefault = FakeEngine(id = "other-default")
            val registry = EngineRegistry(initialDefaultTorrentEngineId = "other-default").apply {
                register(stickyEngine)
                register(otherDefault)
            }
            val manager = DesktopTaskManager(repo, registry) { tempDir }

            val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            val initial = DownloadTask(
                infoHash = hash,
                title = "Demo",
                magnetUri = "magnet:?xt=urn:btih:$hash",
                savePath = tempDir.absolutePath,
                totalBytes = 1000L,
                downloadedBytes = 300L,
                downloadSpeedBytes = 100L,
                uploadSpeedBytes = 0L,
                peers = 2,
                status = TaskStatus.DOWNLOADING,
                protocolFamily = ProtocolFamily.TORRENT,
                engineId = "sticky",
                createdAtEpochMs = 12345L,
            )
            repo.upsertTask(initial)

            // Pause while refreshAll is in-flight must NOT be overwritten back to DOWNLOADING.
            val refreshJob = async(Dispatchers.IO) { manager.refreshAll() }
            refreshEntered.await()
            manager.pauseTask(hash)
            releaseRefresh.complete(Unit)
            refreshJob.await()
            assertEquals(TaskStatus.PAUSED, repo.getTask(hash)?.status)

            // addMagnet on existing task must keep sticky engine binding (not switch to other-default).
            manager.addMagnet("magnet:?xt=urn:btih:$hash").getOrThrow()
            assertTrue(stickyEngine.startedHashes.contains(hash))
            assertFalse(otherDefault.startedHashes.contains(hash))

            // addTorrentMetadata on existing task must preserve downloadedBytes & createdAtEpochMs.
            val progressBefore = repo.getTask(hash)?.downloadedBytes
            assertEquals(500L, progressBefore)
            val updated = manager.addTorrentMetadata(
                ParsedTorrentMetadata(
                    infoHash = hash,
                    title = "Demo Updated",
                    magnetUri = "magnet:?xt=urn:btih:$hash",
                    totalBytes = 1000L,
                    files = listOf(TorrentFileEntry(0, "movie.mkv", 1000L)),
                    torrentBytes = null,
                ),
            ).getOrThrow()
            assertEquals(500L, updated.downloadedBytes)
            assertEquals(12345L, updated.createdAtEpochMs)

            // Delete while refreshAll is in-flight must NOT resurrect task.
            val refreshEntered2 = CompletableDeferred<Unit>()
            val releaseRefresh2 = CompletableDeferred<Unit>()
            stickyEngine.onRefresh = { task, _ ->
                refreshEntered2.complete(Unit)
                releaseRefresh2.await()
                task.copy(status = TaskStatus.DOWNLOADING, downloadedBytes = 800L)
            }
            val refreshJob2 = async(Dispatchers.IO) { manager.refreshAll() }
            refreshEntered2.await()
            manager.deleteTask(hash, deleteLocalFiles = false)
            releaseRefresh2.complete(Unit)
            refreshJob2.await()
            assertNull("Deleted task must not be resurrected by refreshAll", repo.getTask(hash))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun streamServerReturns403ForBadToken503OnTimeoutAnd206OnReady() = runTest {
        val tempDir = Files.createTempDirectory("vela-stream-").toFile()
        val payload = "0123456789abcdef".repeat(1024).toByteArray(Charsets.US_ASCII)
        var returnData = false
        val engine = FakeEngine(
            id = "libtorrent",
            fileSize = payload.size.toLong(),
            onReadRange = { _, _, start, length, _, _ ->
                if (!returnData) null else payload.copyOfRange(start.toInt(), (start + length).toInt().coerceAtMost(payload.size))
            },
        )
        val repo = InMemoryTaskRepository()
        val hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        repo.upsertTask(
            DownloadTask(
                infoHash = hash,
                title = "Stream",
                magnetUri = "magnet:?xt=urn:btih:$hash",
                savePath = tempDir.absolutePath,
                totalBytes = payload.size.toLong(),
                downloadedBytes = 0L,
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 1,
                status = TaskStatus.DOWNLOADING,
                engineId = "libtorrent",
                files = listOf(TorrentFileEntry(0, "video.mp4", payload.size.toLong())),
                createdAtEpochMs = 1L,
            ),
        )
        val registry = EngineRegistry(initialDefaultTorrentEngineId = "libtorrent").apply { register(engine) }
        val manager = DesktopTaskManager(repo, registry) { tempDir }
        val server = DesktopStreamServer(manager, initialProbeTimeoutMs = 50L)
        try {
            val port = server.ensureStarted()
            val badConn = URI("http://127.0.0.1:$port/stream/wrong-token/$hash/0/video.mp4").toURL().openConnection() as HttpURLConnection
            assertEquals(403, badConn.responseCode)
            badConn.disconnect()

            val streamUrl = server.buildStreamUrl(hash, 0, "video.mp4")
            val timeoutConn = URI(streamUrl).toURL().openConnection() as HttpURLConnection
            assertEquals(503, timeoutConn.responseCode)
            assertEquals("2", timeoutConn.getHeaderField("Retry-After"))
            timeoutConn.disconnect()

            returnData = true
            val okConn = (URI(streamUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=10-19")
            }
            assertEquals(206, okConn.responseCode)
            assertEquals("0123456789abcdef".substring(10, 16) + "0123", okConn.inputStream.readBytes().decodeToString())
            okConn.disconnect()
            assertTrue("Expected streaming priority to be set", engine.priorityCalls.contains(hash))
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun preparePlaybackPriorityResumesPausedTask() = runTest {
        val tempDir = Files.createTempDirectory("vela-tm-play-").toFile()
        try {
            val repo = InMemoryTaskRepository()
            val engine = FakeEngine(id = "libtorrent")
            val registry = EngineRegistry(initialDefaultTorrentEngineId = "libtorrent").apply { register(engine) }
            val manager = DesktopTaskManager(repo, registry) { tempDir }
            val hash = "cccccccccccccccccccccccccccccccccccccccc"
            repo.upsertTask(
                DownloadTask(
                    infoHash = hash,
                    title = "Paused Video",
                    magnetUri = "magnet:?xt=urn:btih:$hash",
                    savePath = tempDir.absolutePath,
                    totalBytes = 1000L,
                    downloadedBytes = 0L,
                    downloadSpeedBytes = 0L,
                    uploadSpeedBytes = 0L,
                    peers = 0,
                    status = TaskStatus.PAUSED,
                    protocolFamily = ProtocolFamily.TORRENT,
                    engineId = "libtorrent",
                    createdAtEpochMs = 1L,
                ),
            )
            manager.preparePlaybackPriority(hash, fileIndex = 0, sequential = true)
            assertTrue("Expected preparePlaybackPriority to resume paused task", engine.startedHashes.contains(hash))
            assertTrue("Expected streaming priority to be applied", engine.priorityCalls.contains(hash))
            assertEquals(TaskStatus.WAITING, repo.getTask(hash)?.status)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun streamServerParsesRangeHeaders() {
        assertEquals(Triple(0L, 999L, false), DesktopStreamServer.parseRangeHeader(null, 1000L))
        assertEquals(Triple(100L, 199L, true), DesktopStreamServer.parseRangeHeader("bytes=100-199", 1000L))
        assertEquals(Triple(900L, 999L, true), DesktopStreamServer.parseRangeHeader("bytes=-100", 1000L))
        assertEquals(Triple(-1L, -1L, true), DesktopStreamServer.parseRangeHeader("bytes=500-100", 1000L))
    }

    private class InMemoryTaskRepository : TaskRepository {
        private val state = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())

        override fun observeTasks(): Flow<List<DownloadTask>> = state.map { it.values.toList() }

        override suspend fun getTask(infoHash: String): DownloadTask? = state.value[infoHash.lowercase()]

        override suspend fun getAllTasks(): List<DownloadTask> = state.value.values.toList()

        override suspend fun upsertTask(task: DownloadTask) {
            state.value = state.value + (task.infoHash.lowercase() to task)
        }

        override suspend fun deleteTask(infoHash: String) {
            state.value = state.value - infoHash.lowercase()
        }
    }

    private class FakeEngine(
        id: String,
        private val fileSize: Long = 0L,
        var onRefresh: suspend (DownloadTask, Int?) -> DownloadTask = { task, _ -> task },
        private val onReadRange: (DownloadTask, Int, Long, Int, () -> Boolean, Long) -> ByteArray? = { _, _, _, _, _, _ -> null },
    ) : DownloadEngine, RangeReadable, TaskPrioritySchedulable {
        override val descriptor = EngineDescriptor(
            id = EngineId(id),
            supportedProtocols = setOf(ProtocolFamily.TORRENT),
            displayName = id,
            shortLabel = id,
            description = id,
            capabilities = emptySet(),
        )
        override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
        val startedHashes = CopyOnWriteArrayList<String>()
        val priorityCalls = CopyOnWriteArrayList<String>()

        override fun canHandle(uri: String): Boolean = true

        override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {
            startedHashes += task.infoHash.lowercase()
        }

        override suspend fun pause(taskId: String) {}

        override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}

        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask =
            onRefresh(task, streamingFileIndex)

        override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null

        override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = fileSize

        override fun readRange(
            task: DownloadTask,
            fileIndex: Int,
            startByte: Long,
            length: Int,
            isCancelled: () -> Boolean,
            timeoutMs: Long,
        ): ByteArray? = onReadRange(task, fileIndex, startByte, length, isCancelled, timeoutMs)

        override fun setPriorityTask(taskId: String?, throttleBackground: Boolean) {
            if (taskId != null) priorityCalls += taskId.lowercase()
        }
    }
}
