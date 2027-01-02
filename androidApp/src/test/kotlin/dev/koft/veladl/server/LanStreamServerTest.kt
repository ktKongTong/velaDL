package dev.koft.veladl.server

import com.sun.net.httpserver.HttpServer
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
import dev.koft.veladl.engine.StreamUrlProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

class LanStreamServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private fun createTaskManager(
        repo: TaskRepository,
        engine: DownloadEngine,
    ): DownloadTaskManager {
        val httpEngine = object : DownloadEngine by engine {
            override val descriptor = engine.descriptor.copy(
                id = EngineId("fake_http"),
                supportedProtocols = setOf(ProtocolFamily.HTTP),
            )
        }
        return DownloadTaskManager(
            taskRepository = repo,
            engineRegistry = EngineRegistry().apply {
                register(engine)
                register(httpEngine)
            },
            downloadDirResolver = { tempFolder.root },
        )
    }

    @Test
    fun lanServer_rejectsLoopbackWhenTestFlagDisabled() {
        val repo = object : TaskRepository {
            override fun observeTasks(): Flow<List<DownloadTask>> = MutableStateFlow(emptyList())
            override suspend fun getTask(infoHash: String): DownloadTask? = null
            override suspend fun getAllTasks(): List<DownloadTask> = emptyList()
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }
        val engine = object : DownloadEngine {
            override val descriptor = EngineDescriptor(
                id = EngineId.LIBTORRENT,
                supportedProtocols = setOf(ProtocolFamily.TORRENT),
                displayName = "Fake",
                shortLabel = "Fake",
                description = "Fake",
                capabilities = emptySet(),
            )
            override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = 0L
        }
        val server = LanStreamServer(
            downloadTaskManager = createTaskManager(repo, engine),
            bindAddressProvider = { InetAddress.getByName("127.0.0.1") },
            allowLoopbackForTest = false,
        )
        assertTrue(server.ensureStarted().isFailure)
    }

    @Test
    fun lanServer_servesRegisteredLocalFileAndSubtitleWithDlnaHeadersAndEnforcesToken() {
        val videoFile = File(tempFolder.root, "movie.mp4")
        val videoBytes = ByteArray(128 * 1024) { (it * 7 % 251).toByte() }
        videoFile.writeBytes(videoBytes)

        val subFile = File(tempFolder.root, "movie.srt")
        val subText = "1\n00:00:01,000 --> 00:00:03,000\n你好世界\n"
        subFile.writeText(subText, Charsets.UTF_8)

        val repo = object : TaskRepository {
            override fun observeTasks(): Flow<List<DownloadTask>> = MutableStateFlow(emptyList())
            override suspend fun getTask(infoHash: String): DownloadTask? = null
            override suspend fun getAllTasks(): List<DownloadTask> = emptyList()
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }
        val engine = object : DownloadEngine {
            override val descriptor = EngineDescriptor(
                id = EngineId.LIBTORRENT,
                supportedProtocols = setOf(ProtocolFamily.TORRENT),
                displayName = "Fake",
                shortLabel = "Fake",
                description = "Fake",
                capabilities = emptySet(),
            )
            override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = 0L
        }

        val server = LanStreamServer(
            downloadTaskManager = createTaskManager(repo, engine),
            bindAddressProvider = { InetAddress.getByName("127.0.0.1") },
            allowLoopbackForTest = true,
        )
        val client = createClient()
        try {
            val videoUrl = server.registerLocalFileUrl(videoFile, "movie.mp4").getOrThrow()
            val subUrl = server.registerSubtitleUrl(subFile, "text/srt", "movie.srt").getOrThrow()

            // Wrong token rejected
            val badUrl = videoUrl.replace(server.status.value.token, "00000000000000000000000000000000")
            client.newCall(Request.Builder().url(badUrl).build()).execute().use { res ->
                assertEquals(403, res.code)
            }

            // HEAD includes DLNA streaming headers
            client.newCall(Request.Builder().url(videoUrl).head().build()).execute().use { res ->
                assertEquals(200, res.code)
                assertEquals(videoBytes.size.toString(), res.header("Content-Length"))
                assertEquals("Streaming", res.header("transferMode.dlna.org"))
                assertEquals(LanStreamServer.DLNA_VIDEO_FEATURES, res.header("contentFeatures.dlna.org"))
            }

            // Partial Range read
            client.newCall(
                Request.Builder().url(videoUrl).header("Range", "bytes=1024-5119").build(),
            ).execute().use { res ->
                assertEquals(206, res.code)
                assertEquals("bytes 1024-5119/${videoBytes.size}", res.header("Content-Range"))
                assertArrayEquals(videoBytes.copyOfRange(1024, 5120), res.body.bytes())
            }

            // Subtitle endpoint
            client.newCall(Request.Builder().url(subUrl).build()).execute().use { res ->
                assertEquals(200, res.code)
                assertEquals("Background", res.header("transferMode.dlna.org"))
                assertEquals(subText, res.body.string())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun lanServer_reverseProxiesEngineStreamUrlProviderWithRanges() = runBlocking {
        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678"
        val upstreamPayload = ByteArray(64 * 1024) { (it * 5 % 251).toByte() }
        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val upstreamPort = upstream.address.port
        upstream.createContext("/engine-stream") { ex ->
            val range = ex.requestHeaders.getFirst("Range").orEmpty()
            val (s, e, partial) = LocalStreamServer.parseRangeHeader(range, upstreamPayload.size.toLong())
            val slice = upstreamPayload.copyOfRange(s.toInt(), e.toInt() + 1)
            ex.responseHeaders.add("Content-Type", "video/mp4")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            if (partial) {
                ex.responseHeaders.add("Content-Range", "bytes $s-$e/${upstreamPayload.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
            } else {
                ex.sendResponseHeaders(200, slice.size.toLong())
            }
            ex.responseBody.use { it.write(slice) }
        }
        upstream.start()

        val task = DownloadTask(
            infoHash = hash,
            title = "stream.mp4",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            savePath = tempFolder.root.absolutePath,
            totalBytes = upstreamPayload.size.toLong(),
            downloadedBytes = 0L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 4,
            status = TaskStatus.DOWNLOADING,
            protocolFamily = ProtocolFamily.TORRENT,
            selectedFileIndices = listOf(0),
            primaryMediaFile = "stream.mp4",
            files = listOf(
                TorrentFileEntry(index = 0, path = "stream.mp4", sizeBytes = upstreamPayload.size.toLong()),
            ),
        )

        val repo = object : TaskRepository {
            private val flow = MutableStateFlow(listOf(task))
            override fun observeTasks(): Flow<List<DownloadTask>> = flow
            override suspend fun getTask(infoHash: String): DownloadTask? = if (infoHash == hash) task else null
            override suspend fun getAllTasks(): List<DownloadTask> = listOf(task)
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }

        val engine = object : DownloadEngine, RangeReadable, StreamUrlProvider {
            override val descriptor = EngineDescriptor(
                id = EngineId.LIBTORRENT,
                supportedProtocols = setOf(ProtocolFamily.TORRENT),
                displayName = "FakeStreamEngine",
                shortLabel = "FakeSE",
                description = "Fake",
                capabilities = emptySet(),
            )
            override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = upstreamPayload.size.toLong()
            override fun readRange(
                task: DownloadTask,
                fileIndex: Int,
                startByte: Long,
                length: Int,
                isCancelled: () -> Boolean,
                timeoutMs: Long,
            ): ByteArray? = null
            override fun localStreamUrl(task: DownloadTask, fileIndex: Int): String =
                "http://127.0.0.1:$upstreamPort/engine-stream"
        }

        val server = LanStreamServer(
            downloadTaskManager = createTaskManager(repo, engine),
            bindAddressProvider = { InetAddress.getByName("127.0.0.1") },
            allowLoopbackForTest = true,
        )
        val client = createClient()
        try {
            val url = server.registerTaskStreamUrl(hash, 0, "stream.mp4").getOrThrow()
            client.newCall(
                Request.Builder().url(url).header("Range", "bytes=4096-12287").build(),
            ).execute().use { res ->
                assertEquals(206, res.code)
                assertEquals("bytes 4096-12287/${upstreamPayload.size}", res.header("Content-Range"))
                assertEquals("Streaming", res.header("transferMode.dlna.org"))
                assertArrayEquals(upstreamPayload.copyOfRange(4096, 12288), res.body.bytes())
            }
        } finally {
            server.stop()
            upstream.stop(0)
        }
    }

    @Test
    fun lanServer_rejectsUnregisteredStreamIdAndInvalidatesAfterClear() {
        val repo = object : TaskRepository {
            override fun observeTasks(): Flow<List<DownloadTask>> = MutableStateFlow(emptyList())
            override suspend fun getTask(infoHash: String): DownloadTask? = null
            override suspend fun getAllTasks(): List<DownloadTask> = emptyList()
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }
        val engine = object : DownloadEngine {
            override val descriptor = EngineDescriptor(
                id = EngineId.LIBTORRENT,
                supportedProtocols = setOf(ProtocolFamily.TORRENT),
                displayName = "Fake",
                shortLabel = "Fake",
                description = "Fake",
                capabilities = emptySet(),
            )
            override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = 0L
        }
        val server = LanStreamServer(
            downloadTaskManager = createTaskManager(repo, engine),
            bindAddressProvider = { InetAddress.getByName("127.0.0.1") },
            allowLoopbackForTest = true,
        )
        val client = createClient()
        try {
            val registeredUrl = server.registerTaskStreamUrl("deadbeefdeadbeefdeadbeefdeadbeefdeadbeef", 0, "ep.mp4").getOrThrow()
            val status = server.status.value
            val fakeUrl = "http://${status.host}:${status.port}/cast/${status.token}/stream/notregistered123/ep.mp4"
            client.newCall(Request.Builder().url(fakeUrl).build()).execute().use { res ->
                assertEquals(404, res.code)
            }
            server.clearRegisteredRoutes()
            client.newCall(Request.Builder().url(registeredUrl).build()).execute().use { res ->
                assertEquals(404, res.code)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun lanServer_proxyLoopbackClosesConnectionWhenUpstreamContentLengthUnknown() = runBlocking {
        val hash = "b1b2c3d4e5f60718293a4b5c6d7e8f9012345678"
        val payload = ByteArray(8 * 1024) { (it % 127).toByte() }
        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val upstreamPort = upstream.address.port
        upstream.createContext("/chunked-stream") { ex ->
            ex.responseHeaders.add("Content-Type", "video/mp4")
            // length = 0 triggers chunked transfer encoding (unknown Content-Length)
            ex.sendResponseHeaders(200, 0L)
            ex.responseBody.use { it.write(payload) }
        }
        upstream.start()

        val task = DownloadTask(
            infoHash = hash,
            title = "chunked.mp4",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            savePath = tempFolder.root.absolutePath,
            totalBytes = 0L,
            downloadedBytes = 0L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 1,
            status = TaskStatus.DOWNLOADING,
            protocolFamily = ProtocolFamily.TORRENT,
            selectedFileIndices = listOf(0),
            primaryMediaFile = "chunked.mp4",
            files = listOf(
                TorrentFileEntry(index = 0, path = "chunked.mp4", sizeBytes = 0L),
            ),
        )
        val repo = object : TaskRepository {
            private val flow = MutableStateFlow(listOf(task))
            override fun observeTasks(): Flow<List<DownloadTask>> = flow
            override suspend fun getTask(infoHash: String): DownloadTask? = if (infoHash == hash) task else null
            override suspend fun getAllTasks(): List<DownloadTask> = listOf(task)
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }
        val engine = object : DownloadEngine, StreamUrlProvider {
            override val descriptor = EngineDescriptor(
                id = EngineId.LIBTORRENT,
                supportedProtocols = setOf(ProtocolFamily.TORRENT),
                displayName = "FakeStreamEngine",
                shortLabel = "FakeSE",
                description = "Fake",
                capabilities = emptySet(),
            )
            override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean, requestHeaders: Map<String, String>) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = 0L
            override fun localStreamUrl(task: DownloadTask, fileIndex: Int): String =
                "http://127.0.0.1:$upstreamPort/chunked-stream"
        }

        val server = LanStreamServer(
            downloadTaskManager = createTaskManager(repo, engine),
            bindAddressProvider = { InetAddress.getByName("127.0.0.1") },
            allowLoopbackForTest = true,
        )
        val client = createClient()
        try {
            val url = server.registerTaskStreamUrl(hash, 0, "chunked.mp4").getOrThrow()
            client.newCall(
                Request.Builder().url(url).header("Connection", "keep-alive").build(),
            ).execute().use { res ->
                assertEquals(200, res.code)
                assertEquals("close", res.header("Connection")?.lowercase())
                assertArrayEquals(payload, res.body.bytes())
            }
        } finally {
            server.stop()
            upstream.stop(0)
        }
    }
}
