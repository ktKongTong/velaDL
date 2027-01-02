package dev.koft.veladl.cast

import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineId
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.server.LanStreamServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

class CastSessionManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createLanServer(): LanStreamServer {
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
        val httpEngine = object : DownloadEngine by engine {
            override val descriptor = engine.descriptor.copy(
                id = EngineId("fake_http"),
                supportedProtocols = setOf(ProtocolFamily.HTTP),
            )
        }
        val taskManager = DownloadTaskManager(
            taskRepository = repo,
            engineRegistry = EngineRegistry().apply {
                register(engine)
                register(httpEngine)
            },
            downloadDirResolver = { tempFolder.root },
        )
        return LanStreamServer(
            downloadTaskManager = taskManager,
            bindAddressProvider = { InetAddress.getByName("127.0.0.1") },
            allowLoopbackForTest = true,
        )
    }

    private fun fakeDevice(id: String, name: String) = CastDevice(
        id = id,
        friendlyName = name,
        host = "127.0.0.1",
        location = "http://127.0.0.1:1234/desc.xml",
        avTransportControlUrl = "http://127.0.0.1:1234/av",
    )

    private class FakeCastController(
        private val onCast: suspend (CastDevice, CastMediaItem) -> Result<Unit>,
    ) : CastController {
        override suspend fun cast(device: CastDevice, media: CastMediaItem): Result<Unit> = onCast(device, media)
        override suspend fun play(device: CastDevice) = Result.success(Unit)
        override suspend fun pause(device: CastDevice) = Result.success(Unit)
        override suspend fun stop(device: CastDevice) = Result.success(Unit)
        override suspend fun seekTo(device: CastDevice, positionMs: Long) = Result.success(Unit)
        override suspend fun getTransportState(device: CastDevice) = Result.success(CastTransportState.PLAYING)
        override suspend fun getPositionInfo(device: CastDevice) = Result.success(CastPositionInfo(0L, 60_000L))
        override suspend fun getVolume(device: CastDevice) = Result.success(50)
        override suspend fun setVolume(device: CastDevice, volumePercent: Int) = Result.success(Unit)
    }

    @Test
    fun startDiscovery_handlesConcurrentCallbacksAndCancellationReentry() = runBlocking {
        val lanServer = createLanServer()
        val scanCallCount = AtomicInteger(0)
        val firstScanGate = CompletableDeferred<Unit>()
        val secondScanGate = CompletableDeferred<Unit>()

        val manager = CastSessionManager(
            lanStreamServer = lanServer,
            ssdpDiscovery = SsdpDiscovery(),
            deviceDiscoverer = { onFound ->
                val n = scanCallCount.incrementAndGet()
                if (n == 1) {
                    // Wait until cancelled by the second scan.
                    firstScanGate.await()
                    emptyList()
                } else {
                    coroutineScope {
                        (1..20).map { idx ->
                            async {
                                onFound(fakeDevice("id-$idx", "TV-$idx"))
                            }
                        }.awaitAll()
                    }
                    secondScanGate.await()
                    (1..20).map { fakeDevice("id-$it", "TV-$it") }
                }
            },
        )
        try {
            manager.startDiscovery()
            delay(50L)
            assertTrue(manager.isScanning.value)

            // Re-enter discovery: cancels scan #1; scan #1 must NOT set scanError or clear isScanning.
            manager.startDiscovery()
            delay(100L)
            assertTrue("New scan must stay active after cancelling old scan", manager.isScanning.value)
            assertNull("CancellationException must not pollute scanError", manager.scanError.value)
            assertEquals(20, manager.devices.value.size)

            secondScanGate.complete(Unit)
            withTimeout(2_000L) {
                while (manager.isScanning.value) delay(20L)
            }
            assertNull(manager.scanError.value)
            assertEquals(20, manager.devices.value.size)
        } finally {
            manager.stopAll()
        }
    }

    @Test
    fun castToDevice_failureCleansUpLanServerAndShareState() = runBlocking {
        val lanServer = createLanServer()
        val mediaFile = File(tempFolder.root, "fail.mp4").apply { writeBytes(ByteArray(1024)) }
        val controller = FakeCastController { _, _ ->
            Result.failure(IllegalStateException("设备拒绝连接"))
        }
        val manager = CastSessionManager(
            lanStreamServer = lanServer,
            ssdpDiscovery = SsdpDiscovery(),
            castController = controller,
        )
        try {
            manager.castToDevice(
                device = fakeDevice("tv-fail", "Fail TV"),
                taskId = "hash-1",
                fileIndex = 0,
                title = "Fail",
                fileName = "fail.mp4",
                completedLocalFile = mediaFile,
                sizeBytes = 1024L,
                initialPositionMs = 0L,
            )
            withTimeout(2_000L) {
                while (manager.state.value.isConnecting) delay(20L)
            }
            assertFalse(manager.state.value.isConnected)
            assertFalse(lanServer.status.value.running)
            assertNull(manager.state.value.lanShareUrl)
            assertNull(manager.state.value.lanShareTaskId)
            assertEquals("设备拒绝连接", manager.state.value.errorMessage)
        } finally {
            manager.stopAll()
        }
    }

    @Test
    fun castToDevice_stopDuringConnectPreventsStaleConnectedState() = runBlocking {
        val lanServer = createLanServer()
        val mediaFile = File(tempFolder.root, "race.mp4").apply { writeBytes(ByteArray(1024)) }
        val castEntered = CompletableDeferred<Unit>()
        val castRelease = CompletableDeferred<Unit>()
        val controller = FakeCastController { _, _ ->
            castEntered.complete(Unit)
            castRelease.await()
            Result.success(Unit)
        }
        val manager = CastSessionManager(
            lanStreamServer = lanServer,
            ssdpDiscovery = SsdpDiscovery(),
            castController = controller,
        )
        try {
            manager.castToDevice(
                device = fakeDevice("tv-slow", "Slow TV"),
                taskId = "hash-2",
                fileIndex = 0,
                title = "Race",
                fileName = "race.mp4",
                completedLocalFile = mediaFile,
                sizeBytes = 1024L,
                initialPositionMs = 0L,
            )
            withTimeout(2_000L) { castEntered.await() }
            manager.stopCast(closeLanServer = true)
            castRelease.complete(Unit)
            delay(100L)
            assertFalse("Stale castJob must not flip isConnected back to true", manager.state.value.isConnected)
            assertFalse(lanServer.status.value.running)
        } finally {
            manager.stopAll()
        }
    }
}
