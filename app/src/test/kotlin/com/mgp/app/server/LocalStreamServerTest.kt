package com.mgp.app.server

import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadProvider
import com.mgp.app.download.DownloadTaskManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
            providerType = DownloadProviderType.TORRENT,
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

        val provider = object : DownloadProvider {
            override val providerType = DownloadProviderType.TORRENT
            override fun canHandle(uri: String) = true
            override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) {}
            override suspend fun pause(taskId: String) {}
            override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) {}
            override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?) = task
            override fun resolveMediaFile(task: DownloadTask, fileIndex: Int) = mediaFile
            override fun getFileSize(task: DownloadTask, fileIndex: Int) = content.size.toLong()
            override fun isFilePlayable(task: DownloadTask, fileIndex: Int) = true
            override fun ensureRangeAvailable(
                task: DownloadTask,
                fileIndex: Int,
                startByte: Long,
                length: Int,
                isCancelled: () -> Boolean,
                timeoutMs: Long,
            ) = true
            override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) {}
        }

        val taskManager = DownloadTaskManager(
            taskRepository = repo,
            torrentProvider = provider,
            httpProvider = object : DownloadProvider by provider {
                override val providerType = DownloadProviderType.HTTP
            },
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
}
