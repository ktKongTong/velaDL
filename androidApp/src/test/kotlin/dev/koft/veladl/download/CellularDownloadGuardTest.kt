package dev.koft.veladl.download

import dev.koft.veladl.domain.event.AppNotice
import dev.koft.veladl.domain.event.AppNoticeChannel
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineId
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.network.NetworkMonitor
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.network.NetworkType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class CellularDownloadGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val wifi = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false)
    private val cellular = NetworkSnapshot(NetworkType.CELLULAR, isConnected = true, isMetered = true)

    private class FakeNetworkMonitor(initial: NetworkSnapshot) : NetworkMonitor {
        private val flow = MutableStateFlow(initial)
        override val state: StateFlow<NetworkSnapshot> = flow.asStateFlow()

        fun emit(snapshot: NetworkSnapshot) {
            flow.value = snapshot
        }
    }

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

    private class FakeSettingsRepository(initialLimitMb: Int) : SettingsRepository {
        private val state = MutableStateFlow(AppSettings(cellularDownloadLimitMb = initialLimitMb))
        override val settings: Flow<AppSettings> = state.asStateFlow()

        override suspend fun setCellularDownloadLimitMb(limitMb: Int) {
            state.value = state.value.copy(cellularDownloadLimitMb = limitMb.coerceAtLeast(0))
        }

        override suspend fun setDynamicColorEnabled(enabled: Boolean) = Unit
        override suspend fun setStorageMode(mode: DownloadStorageMode) = Unit
        override suspend fun setTorrentEngineId(engineId: String) = Unit
        override suspend fun setSequentialStreaming(enabled: Boolean) = Unit
        override suspend fun setWebSeedEnabled(enabled: Boolean) = Unit
        override suspend fun setCloudSeedBaseUrl(url: String) = Unit
        override suspend fun setMaxConcurrentDownloads(count: Int) = Unit
        override suspend fun setMaxConnections(connections: Int) = Unit
        override suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) = Unit
        override suspend fun setPreferTcpSpeed(enabled: Boolean) = Unit
        override suspend fun setEnableUtp(enabled: Boolean) = Unit
        override suspend fun setForceEncryption(enabled: Boolean) = Unit
        override suspend fun setIpv6Mode(mode: Ipv6Mode) = Unit
        override suspend fun resetDownloadParameters() = Unit
        override suspend fun setPreferredPlayerPackage(packageName: String) = Unit
        override suspend fun addSearchHistory(query: String) = Unit
        override suspend fun removeSearchHistory(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
        override suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) = Unit
        override suspend fun setScraperProviderConfig(provider: ScraperProviderKey, baseUrl: String, token: String) = Unit
        override suspend fun setDhtEnabled(enabled: Boolean) = Unit
        override suspend fun setDhtBootstrapNodes(nodes: String) = Unit
        override suspend fun setSearchProxyUrl(url: String) = Unit
        override suspend fun addTrackerSubscription(url: String, label: String): dev.koft.veladl.domain.model.TrackerSubscription? = null
        override suspend fun removeTrackerSubscription(id: String) = Unit
        override suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) = Unit
        override suspend fun saveCustomTrackers(trackers: List<String>) = Unit
        override suspend fun setAutoCheckUpdate(enabled: Boolean) = Unit
        override suspend fun setUpdateChannel(channel: dev.koft.veladl.domain.model.UpdateChannel) = Unit
        override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) = Unit
        override suspend fun setIgnoredUpdateTag(tag: String) = Unit
    }

    private class FakeEngine(
        private val family: ProtocolFamily,
        id: String,
    ) : DownloadEngine {
        override val descriptor = EngineDescriptor(
            id = EngineId(id),
            supportedProtocols = setOf(family),
            displayName = id,
            shortLabel = id,
            description = id,
            capabilities = emptySet(),
        )
        override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
        val started = ConcurrentHashMap.newKeySet<String>()
        val paused = ConcurrentHashMap.newKeySet<String>()

        override fun canHandle(uri: String): Boolean = true

        override suspend fun startOrResume(
            task: DownloadTask,
            sequential: Boolean,
            requestHeaders: Map<String, String>,
        ) {
            started += task.infoHash
        }

        override suspend fun pause(taskId: String) {
            paused += taskId
        }

        override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) = Unit

        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask = task

        override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null

        override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = task.totalBytes
    }

    private data class Harness(
        val monitor: FakeNetworkMonitor,
        val settings: FakeSettingsRepository,
        val repo: InMemoryTaskRepository,
        val manager: DownloadTaskManager,
        val torrentEngine: FakeEngine,
        val toast: MutableStateFlow<AppNotice.Toast?>,
        val guard: CellularDownloadGuard,
        val scope: CoroutineScope,
    )

    private fun createHarness(
        initialNetwork: NetworkSnapshot,
        initialLimitMb: Int,
        maxConcurrent: Int = 5,
    ): Harness {
        val monitor = FakeNetworkMonitor(initialNetwork)
        val settings = FakeSettingsRepository(initialLimitMb)
        val repo = InMemoryTaskRepository()
        val torrent = FakeEngine(ProtocolFamily.TORRENT, EngineId.LIBTORRENT_VALUE)
        val http = FakeEngine(ProtocolFamily.HTTP, "fake_http")
        val manager = DownloadTaskManager(
            taskRepository = repo,
            engineRegistry = EngineRegistry(
                initialDefaultTorrentEngineId = torrent.descriptor.id.value,
                initialDefaultHttpEngineId = http.descriptor.id.value,
            ).apply {
                register(torrent)
                register(http)
            },
            downloadDirResolver = { tempFolder.root },
            maxConcurrentDownloads = maxConcurrent,
        )
        val noticeChannel = AppNoticeChannel()
        val toast = MutableStateFlow<AppNotice.Toast?>(null)
        val guard = CellularDownloadGuard(monitor, settings, repo, manager, noticeChannel)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        scope.launch {
            noticeChannel.events.collect { event ->
                if (event is AppNotice.Toast) toast.value = event
            }
        }
        guard.start(scope)
        return Harness(monitor, settings, repo, manager, torrent, toast, guard, scope)
    }

    private fun mb(value: Long): Long = value * 1024L * 1024L

    private suspend fun awaitCondition(predicate: suspend () -> Boolean) {
        withTimeout(2_000L) {
            while (!predicate()) {
                kotlinx.coroutines.delay(10L)
            }
        }
    }

    @Test
    fun switchToCellular_pausesOversizedTasks_keepsSmall_promotesSmallQueued_andEmitsToast() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 100, maxConcurrent = 2)
        try {
            val bigActive = "1111111111111111111111111111111111111111"
            val smallActive = "2222222222222222222222222222222222222222"
            val bigQueued = "3333333333333333333333333333333333333333"
            val smallQueued = "4444444444444444444444444444444444444444"

            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$bigActive", totalBytesHint = mb(150)).isSuccess)
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$smallActive", totalBytesHint = mb(50)).isSuccess)
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$bigQueued", totalBytesHint = mb(200)).isSuccess)
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$smallQueued", totalBytesHint = mb(20)).isSuccess)
            h.torrentEngine.started.clear()

            h.monitor.emit(cellular)

            awaitCondition {
                h.repo.getTask(bigActive)?.status == TaskStatus.PAUSED &&
                    h.repo.getTask(bigQueued)?.status == TaskStatus.PAUSED &&
                    smallQueued in h.torrentEngine.started &&
                    h.toast.value?.message == "已切换移动网络，已暂停 2 个超 100 MB 任务"
            }

            assertEquals(TaskStatus.PAUSED, h.repo.getTask(bigActive)?.status)
            assertEquals(TaskStatus.PAUSED, h.repo.getTask(bigQueued)?.status)
            assertEquals(TaskStatus.PARSING, h.repo.getTask(smallActive)?.status)
            assertEquals(setOf(smallQueued), h.torrentEngine.started)
            assertEquals("已切换移动网络，已暂停 2 个超 100 MB 任务", h.toast.value?.message)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun switchBackToWifi_doesNotAutoResumePausedTasks() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 10)
        try {
            val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hash", totalBytesHint = mb(50)).isSuccess)

            h.monitor.emit(cellular)
            awaitCondition { h.repo.getTask(hash)?.status == TaskStatus.PAUSED }
            h.torrentEngine.started.clear()

            h.monitor.emit(wifi)
            kotlinx.coroutines.delay(50L)

            assertEquals(TaskStatus.PAUSED, h.repo.getTask(hash)?.status)
            assertTrue(h.torrentEngine.started.isEmpty())
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun switchToCellular_withUnlimitedLimit_pausesNothing() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 0)
        try {
            val hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hash", totalBytesHint = mb(500)).isSuccess)

            h.monitor.emit(cellular)
            kotlinx.coroutines.delay(50L)

            assertEquals(TaskStatus.PARSING, h.repo.getTask(hash)?.status)
            assertNull(h.toast.value)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun unknownSizeTask_pausesOnceMetadataResolvesOnCellular_andSkipsIfBackOnWifi() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 10)
        try {
            val hashA = "c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1c1"
            val hashB = "c2c2c2c2c2c2c2c2c2c2c2c2c2c2c2c2c2c2c2c2"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hashA", totalBytesHint = 0L).isSuccess)
            h.monitor.emit(cellular)
            kotlinx.coroutines.delay(30L)
            assertEquals(TaskStatus.PARSING, h.repo.getTask(hashA)?.status)

            // Resolve metadata above limit while still on cellular -> auto-paused.
            h.repo.upsertTask(h.repo.getTask(hashA)!!.copy(totalBytes = mb(50), status = TaskStatus.DOWNLOADING))
            awaitCondition {
                h.repo.getTask(hashA)?.status == TaskStatus.PAUSED && h.toast.value != null
            }
            assertNotNull(h.toast.value)

            // Now start another unknown-size task, switch cellular -> wifi before metadata resolves.
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hashB", totalBytesHint = 0L).isSuccess)
            h.monitor.emit(wifi)
            kotlinx.coroutines.delay(30L)
            h.monitor.emit(cellular)
            kotlinx.coroutines.delay(30L)
            h.monitor.emit(wifi)
            kotlinx.coroutines.delay(30L)
            h.repo.upsertTask(h.repo.getTask(hashB)!!.copy(totalBytes = mb(50), status = TaskStatus.DOWNLOADING))
            kotlinx.coroutines.delay(50L)
            assertEquals(TaskStatus.DOWNLOADING, h.repo.getTask(hashB)?.status)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun rapidCellularToWifiFlicker_doesNotPauseTasksAfterReturningToWifi() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 10)
        try {
            val hash = "c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hash", totalBytesHint = 0L).isSuccess)

            h.monitor.emit(cellular)
            h.monitor.emit(wifi)
            h.repo.upsertTask(h.repo.getTask(hash)!!.copy(totalBytes = mb(50), status = TaskStatus.DOWNLOADING))
            kotlinx.coroutines.delay(60L)

            assertEquals(TaskStatus.DOWNLOADING, h.repo.getTask(hash)?.status)
            assertNull(h.toast.value)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun onLimitChanged_pausesImmediatelyOnCellular_andNoOpsOnWifi() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 1024)
        try {
            val hash = "d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1d1"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hash", totalBytesHint = mb(200)).isSuccess)

            h.settings.setCellularDownloadLimitMb(100)
            h.guard.onLimitChanged(100)
            assertEquals(TaskStatus.PARSING, h.repo.getTask(hash)?.status)

            h.monitor.emit(cellular)
            awaitCondition {
                h.repo.getTask(hash)?.status == TaskStatus.PAUSED &&
                    h.toast.value?.message?.contains("100 MB") == true
            }
            assertTrue(h.toast.value?.message?.contains("100 MB") == true)

            // Lowering limit while already on cellular pauses an active task immediately.
            val hash2 = "d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hash2", totalBytesHint = mb(50)).isSuccess)
            h.settings.setCellularDownloadLimitMb(10)
            h.guard.onLimitChanged(10)
            awaitCondition {
                h.repo.getTask(hash2)?.status == TaskStatus.PAUSED &&
                    h.toast.value?.message == "移动网络下已暂停 1 个超 10 MB 任务"
            }
            assertEquals("移动网络下已暂停 1 个超 10 MB 任务", h.toast.value?.message)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun manualResumeOnCellular_isNotRepausedByRepeatedCellularSnapshot() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 10)
        try {
            val hash = "e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$hash", totalBytesHint = mb(50)).isSuccess)

            h.monitor.emit(cellular)
            awaitCondition { h.repo.getTask(hash)?.status == TaskStatus.PAUSED }

            h.manager.resumeTask(hash, sequential = false)
            assertEquals(TaskStatus.WAITING, h.repo.getTask(hash)?.status)

            // Repeated cellular snapshot (e.g. signal change) must not re-pause.
            h.monitor.emit(cellular.copy(isMetered = true))
            kotlinx.coroutines.delay(50L)
            assertEquals(TaskStatus.WAITING, h.repo.getTask(hash)?.status)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun defaultCellularDownloadLimit_is10Mb() {
        assertEquals(10, AppSettings.DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB)
        assertEquals(10, AppSettings().cellularDownloadLimitMb)
    }

    @Test
    fun switchToCellular_checksRemainingBytesNotTotalBytes() = runTest {
        val h = createHarness(initialNetwork = wifi, initialLimitMb = 100)
        try {
            val almostDone = "f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1"
            val stillBig = "f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2f2"
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$almostDone", totalBytesHint = mb(500)).isSuccess)
            assertTrue(h.manager.enqueueMagnet("magnet:?xt=urn:btih:$stillBig", totalBytesHint = mb(500)).isSuccess)

            // Remaining = 100 MB (== limit) -> keep running.
            h.repo.upsertTask(
                h.repo.getTask(almostDone)!!.copy(
                    downloadedBytes = mb(400),
                    status = TaskStatus.DOWNLOADING,
                ),
            )
            // Remaining = 101 MB (> limit) -> pause.
            h.repo.upsertTask(
                h.repo.getTask(stillBig)!!.copy(
                    downloadedBytes = mb(399),
                    status = TaskStatus.DOWNLOADING,
                ),
            )

            h.monitor.emit(cellular)
            awaitCondition { h.repo.getTask(stillBig)?.status == TaskStatus.PAUSED }
            assertEquals(TaskStatus.DOWNLOADING, h.repo.getTask(almostDone)?.status)
        } finally {
            h.scope.cancel()
        }
    }
}
