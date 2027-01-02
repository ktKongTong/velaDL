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
import dev.koft.veladl.data.repository.SettingsRepositoryImpl
import dev.koft.veladl.desktop.data.createDesktopSettingsDataStore
import dev.koft.veladl.desktop.engine.DesktopTorrentPlatformEnv
import dev.koft.veladl.desktop.platform.DesktopOs
import dev.koft.veladl.desktop.platform.DesktopPlatformPaths
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineId
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.engine.RangeReadable
import dev.koft.veladl.engine.TaskPrioritySchedulable
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.torrent.TorrentEngineManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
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

            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = registry,
                ),
            )
            store.setSearchProxyUrl("http://127.0.0.1:7890")
            assertEquals("http://127.0.0.1:7890", store.settings.first().searchProxyUrl)
        } finally {
            client.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sharedTorrentEngineManagerLoadsNativeLibAndMigratesLegacyFastResume() = runTest {
        val tempDir = Files.createTempDirectory("vela-desktop-lt-").toFile()
        try {
            val legacyDir = File(tempDir, "fastresume").apply { mkdirs() }
            File(legacyDir, "deadbeef.torrent").writeText("t")
            File(legacyDir, "deadbeef.fastresume").writeText("r")

            System.clearProperty("libtorrent4j.jni.path")
            val env = DesktopTorrentPlatformEnv(
                appDataDir = tempDir,
                cacheDir = File(tempDir, "cache"),
                downloadDirProvider = { tempDir },
            )
            assertTrue(File(tempDir, "torrents/deadbeef.torrent").isFile)
            assertTrue(File(tempDir, "torrents/deadbeef.resume").isFile)

            val engine = TorrentEngineManager(env = env, settingsRepository = null)
            val pieceHash = ByteArray(20) { 0x11 }
            val infoDict = "d6:lengthi1024e4:name8:test.bin12:piece lengthi16384e6:pieces20:"
                .toByteArray(Charsets.ISO_8859_1) + pieceHash + "e".toByteArray(Charsets.ISO_8859_1)
            val torrentBytes = "d4:info".toByteArray(Charsets.ISO_8859_1) + infoDict + "e".toByteArray(Charsets.ISO_8859_1)

            val parsed = engine.parseTorrentBytes(torrentBytes)
            assertTrue("parseTorrentBytes failed: ${parsed.exceptionOrNull()}", parsed.isSuccess)
            assertEquals("test.bin", parsed.getOrThrow().title)
            assertEquals(1024L, parsed.getOrThrow().totalBytes)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sharedDownloadTaskManagerAndLocalStreamServerWorkOnDesktop() = runTest {
        val tempDir = Files.createTempDirectory("vela-shared-stream-").toFile()
        val payload = "0123456789abcdef".repeat(1024).toByteArray(Charsets.US_ASCII)
        val engine = FakeEngine(
            id = "libtorrent",
            fileSize = payload.size.toLong(),
            onReadRange = { _, _, start, length, _, _ ->
                payload.copyOfRange(start.toInt(), (start + length).toInt().coerceAtMost(payload.size))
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
                downloadedBytes = payload.size.toLong(),
                downloadSpeedBytes = 0L,
                uploadSpeedBytes = 0L,
                peers = 1,
                status = TaskStatus.PAUSED,
                engineId = "libtorrent",
                files = listOf(TorrentFileEntry(0, "video.mp4", payload.size.toLong())),
                createdAtEpochMs = 1L,
            ),
        )
        val registry = EngineRegistry(initialDefaultTorrentEngineId = "libtorrent").apply { register(engine) }
        val manager = DownloadTaskManager(
            taskRepository = repo,
            engineRegistry = registry,
            downloadDirResolver = { tempDir },
            subtitleCacheDirProvider = { File(tempDir, "subtitles") },
        )
        val server = LocalStreamServer(manager)
        try {
            manager.preparePlaybackPriority(hash, 0, sequential = true)
            assertTrue("Expected shared DownloadTaskManager to resume/start engine on playback", engine.startedHashes.contains(hash))

            val status = server.ensureStarted()
            val badConn = URI("http://127.0.0.1:${status.port}/stream/wrong-token/$hash/0/video.mp4").toURL().openConnection() as HttpURLConnection
            assertEquals(403, badConn.responseCode)
            badConn.disconnect()

            val streamUrl = server.buildStreamUrl(hash, 0, "video.mp4")
            val okConn = (URI(streamUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=10-19")
            }
            assertEquals(206, okConn.responseCode)
            assertEquals("abcdef0123", okConn.inputStream.readBytes().decodeToString())
            okConn.disconnect()
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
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

        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask = task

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
