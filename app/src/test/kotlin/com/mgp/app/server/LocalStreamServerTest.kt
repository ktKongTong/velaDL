package com.mgp.app.server

import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.engine.DownloadEngine
import com.mgp.app.engine.EngineDescriptor
import com.mgp.app.engine.EngineId
import com.mgp.app.engine.ProtocolFamily
import com.mgp.app.engine.RangeReadable
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

class LocalStreamServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseRangeHeader_handlesValidSuffixCaseInsensitiveAndMalformedRanges() {
        assertEquals(Triple(0L, 999L, false), LocalStreamServer.parseRangeHeader(null, 1000L))
        assertEquals(Triple(0L, 99L, true), LocalStreamServer.parseRangeHeader("bytes=0-99", 1000L))
        assertEquals(Triple(10L, 20L, true), LocalStreamServer.parseRangeHeader("Bytes=10-20", 1000L))
        assertEquals(Triple(500L, 999L, true), LocalStreamServer.parseRangeHeader("bytes=500-", 1000L))
        assertEquals(Triple(800L, 999L, true), LocalStreamServer.parseRangeHeader("bytes=-200", 1000L))
        assertEquals(Triple(0L, 999L, true), LocalStreamServer.parseRangeHeader("bytes=0-99999", 1000L))

        // Invalid / unsatisfiable ranges must yield start == -1L (416)
        assertEquals(-1L, LocalStreamServer.parseRangeHeader("bytes=0-abc", 1000L).first)
        assertEquals(-1L, LocalStreamServer.parseRangeHeader("bytes=abc-10", 1000L).first)
        assertEquals(-1L, LocalStreamServer.parseRangeHeader("bytes=-0", 1000L).first)
        assertEquals(-1L, LocalStreamServer.parseRangeHeader("bytes=-", 1000L).first)
        assertEquals(-1L, LocalStreamServer.parseRangeHeader("bytes=50-10", 1000L).first)
        assertEquals(-1L, LocalStreamServer.parseRangeHeader("bytes=0-10", 0L).first)
    }

    @Test
    fun streamServer_servesKeepAliveHeadAndConcurrentHeadTailRanges() = runBlocking {
        val hash = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef"
        val mediaFile = File(tempFolder.root, "video.mp4")
        val content = ByteArray(256 * 1024) { (it % 251).toByte() }
        mediaFile.writeBytes(content)

        val task = DownloadTask(
            infoHash = hash,
            title = "video.mp4",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            savePath = tempFolder.root.absolutePath,
            totalBytes = content.size.toLong(),
            downloadedBytes = content.size.toLong(),
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 1,
            status = TaskStatus.COMPLETED,
            protocolFamily = ProtocolFamily.TORRENT,
            selectedFileIndices = listOf(0),
            primaryMediaFile = "video.mp4",
        )

        val repo = object : TaskRepository {
            private val flow = MutableStateFlow(listOf(task))
            override fun observeTasks(): Flow<List<DownloadTask>> = flow
            override suspend fun getTask(infoHash: String): DownloadTask? = if (infoHash == hash) task else null
            override suspend fun getAllTasks(): List<DownloadTask> = listOf(task)
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }

        val engine = object : DownloadEngine, RangeReadable {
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
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int) = mediaFile
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = content.size.toLong()
            override fun readRange(
                task: DownloadTask,
                fileIndex: Int,
                startByte: Long,
                length: Int,
                isCancelled: () -> Boolean,
                timeoutMs: Long,
            ): ByteArray? {
                val s = startByte.toInt()
                if (s >= content.size) return null
                val e = minOf(content.size, s + length)
                return content.copyOfRange(s, e)
            }
        }

        val httpEngine = object : DownloadEngine by engine {
            override val descriptor = engine.descriptor.copy(
                id = EngineId("fake_http"),
                supportedProtocols = setOf(ProtocolFamily.HTTP),
            )
        }

        val taskManager = DownloadTaskManager(
            taskRepository = repo,
            torrentEngine = engine,
            httpEngine = httpEngine,
            downloadDirResolver = { tempFolder.root },
        )

        val server = LocalStreamServer(taskManager)
        try {
            val status = server.ensureStarted()
            assertTrue(status.running && status.port > 0)
            val streamUrl = server.buildStreamUrl(hash, 0, "video.mp4")

            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            // Wrong token rejected with 403
            val badUrl = "http://127.0.0.1:${status.port}/stream/badtoken/$hash/0/video.mp4"
            client.newCall(Request.Builder().url(badUrl).build()).execute().use { res ->
                assertEquals(403, res.code)
            }

            // HEAD probe
            client.newCall(Request.Builder().head().url(streamUrl).build()).execute().use { res ->
                assertEquals(200, res.code)
                assertEquals("bytes", res.header("Accept-Ranges"))
                assertEquals(content.size.toString(), res.header("Content-Length"))
            }

            // Malformed Range -> 416
            client.newCall(
                Request.Builder().url(streamUrl).header("Range", "bytes=0-bad").build(),
            ).execute().use { res ->
                assertEquals(416, res.code)
            }

            // Concurrent VLC-style head + tail Range probes
            val tailStart = content.size - 1024
            val (headBytes, tailBytes) = listOf(
                async {
                    client.newCall(
                        Request.Builder().url(streamUrl).header("Range", "bytes=0-4095").build(),
                    ).execute().use { res ->
                        assertEquals(206, res.code)
                        assertEquals("bytes 0-4095/${content.size}", res.header("Content-Range"))
                        res.body.bytes()
                    }
                },
                async {
                    client.newCall(
                        Request.Builder().url(streamUrl).header("Range", "bytes=$tailStart-").build(),
                    ).execute().use { res ->
                        assertEquals(206, res.code)
                        assertEquals("bytes $tailStart-${content.size - 1}/${content.size}", res.header("Content-Range"))
                        res.body.bytes()
                    }
                },
            ).awaitAll()

            assertArrayEquals(content.copyOfRange(0, 4096), headBytes)
            assertArrayEquals(content.copyOfRange(tailStart, content.size), tailBytes)
        } finally {
            server.stop()
        }
    }

    @Test
    fun streamContentProvider_parsesValidAndRejectsMalformedSegments() {
        val parsed = StreamContentProvider.parseStreamSegments(
            listOf("stream", "tok123", "DEADBEEF", "1", "4k688.com%40SNOS-535.mp4"),
        )
        assertEquals(
            StreamContentProvider.ParsedStreamUri(
                token = "tok123",
                infoHash = "deadbeef",
                fileIndex = 1,
                fileName = "4k688.com@SNOS-535.mp4",
            ),
            parsed,
        )

        assertNull(StreamContentProvider.parseStreamSegments(listOf("other", "tok", "abc", "0")))
        assertNull(StreamContentProvider.parseStreamSegments(listOf("stream", "", "abc", "0")))
        assertNull(StreamContentProvider.parseStreamSegments(listOf("stream", "tok", "abc", "notAnInt")))
        assertNull(StreamContentProvider.parseStreamSegments(listOf("stream", "tok", "abc")))
    }

    @Test
    fun streamServer_usesRemoteCloudMirrorRangeWhenLocalRangeNotReady() = runBlocking {
        val hash = "cafebabecafebabecafebabecafebabecafebabe"
        val remotePayload = ByteArray(128 * 1024) { (it * 7 % 251).toByte() }
        val mockMirror = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockMirror.createContext("/movie.mp4") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            val parsed = LocalStreamServer.parseRangeHeader(range, remotePayload.size.toLong())
            val start = parsed.first.toInt()
            val end = parsed.second.toInt()
            val slice = remotePayload.copyOfRange(start, end + 1)
            ex.responseHeaders.add("Content-Type", "video/mp4")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            ex.responseHeaders.add("Content-Range", "bytes $start-$end/${remotePayload.size}")
            ex.sendResponseHeaders(206, slice.size.toLong())
            ex.responseBody.use { it.write(slice) }
        }
        mockMirror.start()

        val mirrorUrl = "http://127.0.0.1:${mockMirror.address.port}/movie.mp4"
        val emptyLocalFile = File(tempFolder.root, "sparse.mp4")
        val task = DownloadTask(
            infoHash = hash,
            title = "movie.mp4",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            savePath = tempFolder.root.absolutePath,
            totalBytes = remotePayload.size.toLong(),
            downloadedBytes = 0L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 1,
            status = TaskStatus.DOWNLOADING,
            protocolFamily = ProtocolFamily.TORRENT,
            selectedFileIndices = listOf(0),
            primaryMediaFile = "movie.mp4",
            cloudMirrorUrl = mirrorUrl,
        )

        val repo = object : TaskRepository {
            private val flow = MutableStateFlow(listOf(task))
            override fun observeTasks(): Flow<List<DownloadTask>> = flow
            override suspend fun getTask(infoHash: String): DownloadTask? = if (infoHash == hash) task else null
            override suspend fun getAllTasks(): List<DownloadTask> = listOf(task)
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }

        val engine = object : DownloadEngine, RangeReadable {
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
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int) = emptyLocalFile
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = remotePayload.size.toLong()
            override fun isRangeLocallyReady(task: DownloadTask, fileIndex: Int, startByte: Long, length: Int) = false
            override fun readRange(
                task: DownloadTask,
                fileIndex: Int,
                startByte: Long,
                length: Int,
                isCancelled: () -> Boolean,
                timeoutMs: Long,
            ): ByteArray? = null
        }

        val httpEngine = object : DownloadEngine by engine {
            override val descriptor = engine.descriptor.copy(
                id = EngineId("fake_http"),
                supportedProtocols = setOf(ProtocolFamily.HTTP),
            )
        }

        val taskManager = DownloadTaskManager(
            taskRepository = repo,
            torrentEngine = engine,
            httpEngine = httpEngine,
            downloadDirResolver = { tempFolder.root },
        )

        val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        val server = LocalStreamServer(taskManager, client)
        try {
            server.ensureStarted()
            val streamUrl = server.buildStreamUrl(hash, 0, "movie.mp4")
            val seekOffset = 64 * 1024
            val seekEnd = seekOffset + 8192 - 1
            client.newCall(
                Request.Builder().url(streamUrl).header("Range", "bytes=$seekOffset-$seekEnd").build(),
            ).execute().use { res ->
                assertEquals(206, res.code)
                assertEquals("bytes $seekOffset-$seekEnd/${remotePayload.size}", res.header("Content-Range"))
                assertArrayEquals(remotePayload.copyOfRange(seekOffset, seekEnd + 1), res.body.bytes())
            }
        } finally {
            server.stop()
            mockMirror.stop(0)
        }
    }

    @Test
    fun streamServer_usesDirectRangeReadWhenProviderSupportsResponsiveReader() = runBlocking {
        val hash = "0102030405060708090a0b0c0d0e0f1011121314"
        val fullData = ByteArray(96 * 1024) { (it * 3 % 251).toByte() }
        val dummyFile = File(tempFolder.root, "not_on_disk.mp4")

        val task = DownloadTask(
            infoHash = hash,
            title = "not_on_disk.mp4",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            savePath = tempFolder.root.absolutePath,
            totalBytes = fullData.size.toLong(),
            downloadedBytes = 0L,
            downloadSpeedBytes = 0L,
            uploadSpeedBytes = 0L,
            peers = 2,
            status = TaskStatus.DOWNLOADING,
            protocolFamily = ProtocolFamily.TORRENT,
            selectedFileIndices = listOf(0),
            primaryMediaFile = "not_on_disk.mp4",
        )

        val repo = object : TaskRepository {
            private val flow = MutableStateFlow(listOf(task))
            override fun observeTasks(): Flow<List<DownloadTask>> = flow
            override suspend fun getTask(infoHash: String): DownloadTask? = if (infoHash == hash) task else null
            override suspend fun getAllTasks(): List<DownloadTask> = listOf(task)
            override suspend fun upsertTask(task: DownloadTask) {}
            override suspend fun deleteTask(infoHash: String) {}
        }

        val engine = object : DownloadEngine, RangeReadable {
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
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int) = dummyFile
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = fullData.size.toLong()
            override fun readRange(
                task: DownloadTask,
                fileIndex: Int,
                startByte: Long,
                length: Int,
                isCancelled: () -> Boolean,
                timeoutMs: Long,
            ): ByteArray {
                // Return smaller 16 KB sub-piece slice on each call to verify streaming loop
                val s = startByte.toInt()
                val e = minOf(fullData.size, s + minOf(length, 16 * 1024))
                return fullData.copyOfRange(s, e)
            }
        }

        val httpEngine = object : DownloadEngine by engine {
            override val descriptor = engine.descriptor.copy(
                id = EngineId("fake_http"),
                supportedProtocols = setOf(ProtocolFamily.HTTP),
            )
        }

        val taskManager = DownloadTaskManager(
            taskRepository = repo,
            torrentEngine = engine,
            httpEngine = httpEngine,
            downloadDirResolver = { tempFolder.root },
        )

        val server = LocalStreamServer(taskManager)
        try {
            server.ensureStarted()
            val streamUrl = server.buildStreamUrl(hash, 0, "not_on_disk.mp4")
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val seekStart = 32 * 1024
            val seekEnd = seekStart + 40 * 1024 - 1
            client.newCall(
                Request.Builder().url(streamUrl).header("Range", "bytes=$seekStart-$seekEnd").build(),
            ).execute().use { res ->
                assertEquals(206, res.code)
                assertEquals("bytes $seekStart-$seekEnd/${fullData.size}", res.header("Content-Range"))
                assertArrayEquals(fullData.copyOfRange(seekStart, seekEnd + 1), res.body.bytes())
            }
        } finally {
            server.stop()
        }
    }
}
