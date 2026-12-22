package com.mgp.app.engine

import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.download.DownloadProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineRegistryTest {

    private class FakeDownloadProvider : DownloadProvider {
        override val providerType: DownloadProviderType = DownloadProviderType.TORRENT
        override fun canHandle(uri: String): Boolean = uri.startsWith("magnet:")
        override suspend fun startOrResume(task: DownloadTask, sequential: Boolean) = Unit
        override suspend fun pause(taskId: String) = Unit
        override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) = Unit
        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask = task
        override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
        override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = 0L
        override fun isFilePlayable(task: DownloadTask, fileIndex: Int): Boolean = false
        override fun ensureRangeAvailable(
            task: DownloadTask,
            fileIndex: Int,
            startByte: Long,
            length: Int,
            isCancelled: () -> Boolean,
            timeoutMs: Long,
        ): Boolean = false
        override fun boostFileForPlayback(task: DownloadTask, fileIndex: Int) = Unit
    }

    private class FakeEnginePlugin(
        id: String,
        running: Boolean = false,
        override val descriptor: EngineDescriptor = EngineDescriptor(
            id = EngineId(id),
            displayName = "Fake $id",
            shortLabel = id,
            description = "Fake engine plugin for $id",
            capabilities = setOf(EngineCapability.CONCURRENT_LIMIT),
            settingGroups = emptyList(),
        ),
    ) : TorrentEnginePlugin {
        val runningFlow = MutableStateFlow(running)
        override val isRunning: StateFlow<Boolean> = runningFlow
        override val provider: DownloadProvider = FakeDownloadProvider()

        override fun start() {
            runningFlow.value = true
        }

        override fun stop() {
            runningFlow.value = false
        }

        override fun applyConfig(config: Map<String, String>) = Unit

        override fun diagnostics(): EngineDiagnosticsSnapshot =
            EngineDiagnosticsSnapshot(engineId = descriptor.id.value, isRunning = runningFlow.value)
    }

    @Test
    fun `sticky binding resolves assigned engine even after default changes`() {
        val registry = EngineRegistry(initialDefaultEngineId = EngineId.LIBTORRENT_VALUE)
        val libtorrent = FakeEnginePlugin(EngineId.LIBTORRENT_VALUE)
        val anacrolix = FakeEnginePlugin(EngineId.ANACROLIX_VALUE)
        registry.register(libtorrent)
        registry.register(anacrolix)

        assertTrue(registry.setDefaultEngineId(EngineId.ANACROLIX))
        assertEquals(EngineId.ANACROLIX_VALUE, registry.defaultEngineId)

        val resolution = registry.resolveTaskBinding(
            assignedEngineId = "  LibTorrent ",
            fallbackDefaultId = registry.defaultEngineId,
        )
        assertTrue(resolution is TaskEngineResolution.Bound)
        assertSame(libtorrent, (resolution as TaskEngineResolution.Bound).plugin)
        assertSame(libtorrent, registry.resolveForTask(EngineId.LIBTORRENT_VALUE))
    }

    @Test
    fun `unassigned task falls back to current default`() {
        val registry = EngineRegistry(initialDefaultEngineId = EngineId.LIBTORRENT_VALUE)
        val libtorrent = FakeEnginePlugin(EngineId.LIBTORRENT_VALUE)
        val anacrolix = FakeEnginePlugin(EngineId.ANACROLIX_VALUE)
        registry.register(libtorrent)
        registry.register(anacrolix)
        registry.setDefaultEngineId(EngineId.ANACROLIX_VALUE)

        val resolution = registry.resolveTaskBinding(assignedEngineId = null)
        assertTrue(resolution is TaskEngineResolution.FallbackToDefault)
        val fallback = resolution as TaskEngineResolution.FallbackToDefault
        assertSame(anacrolix, fallback.plugin)
        assertNull(fallback.requestedEngineId)
        assertEquals(FallbackReason.UNASSIGNED, fallback.reason)
    }

    @Test
    fun `missing assigned plugin falls back to default with explicit reason`() {
        val registry = EngineRegistry(initialDefaultEngineId = EngineId.LIBTORRENT_VALUE)
        val libtorrent = FakeEnginePlugin(EngineId.LIBTORRENT_VALUE)
        registry.register(libtorrent)

        val resolution = registry.resolveTaskBinding(assignedEngineId = "external")
        assertTrue(resolution is TaskEngineResolution.FallbackToDefault)
        val fallback = resolution as TaskEngineResolution.FallbackToDefault
        assertSame(libtorrent, fallback.plugin)
        assertEquals("external", fallback.requestedEngineId)
        assertEquals(FallbackReason.REQUESTED_ENGINE_NOT_REGISTERED, fallback.reason)
        assertSame(libtorrent, registry.resolveForTask("external"))
    }

    @Test
    fun `unavailable resolution reported when neither assigned nor default registered`() {
        val registry = EngineRegistry(initialDefaultEngineId = EngineId.ANACROLIX_VALUE)
        val resolution = registry.resolveTaskBinding(assignedEngineId = "missing")
        assertEquals(
            TaskEngineResolution.Unavailable(
                requestedEngineId = "missing",
                fallbackDefaultId = EngineId.ANACROLIX_VALUE,
            ),
            resolution,
        )
    }

    @Test(expected = IllegalStateException::class)
    fun `resolveForTask throws when no plugin available`() {
        val registry = EngineRegistry(initialDefaultEngineId = "missing_default")
        registry.resolveForTask(assignedEngineId = "missing_task")
    }

    @Test
    fun `idleEngineIds never kills active, streaming, or default engine`() {
        val registry = EngineRegistry(initialDefaultEngineId = "libtorrent")
        registry.register(FakeEnginePlugin("libtorrent", running = true))
        registry.register(FakeEnginePlugin("anacrolix", running = true))
        registry.register(FakeEnginePlugin("external", running = true))
        registry.register(FakeEnginePlugin("aria2", running = false))

        val idleAll = registry.idleEngineIds(
            activeTaskEngineIds = setOf("External"),
            streamingEngineIds = setOf("anacrolix"),
            defaultEngineId = "libtorrent",
        )
        assertEquals(listOf("aria2"), idleAll)

        val idleWhenOnlyExternalBusy = registry.idleEngineIds(
            activeTaskEngineIds = setOf("external"),
            streamingEngineIds = emptySet(),
            defaultEngineId = "libtorrent",
            onlyRunning = true,
        )
        assertEquals(listOf("anacrolix"), idleWhenOnlyExternalBusy)
    }

    @Test
    fun `allPlugins and allDescriptors preserve registration order and support custom engines`() {
        val registry = EngineRegistry()
        val libtorrent = FakeEnginePlugin(EngineId.LIBTORRENT_VALUE)
        val custom = FakeEnginePlugin("external")
        registry.register(libtorrent)
        registry.register(custom)

        assertEquals(listOf(libtorrent, custom), registry.allPlugins())
        assertEquals(
            listOf(EngineId.LIBTORRENT, EngineId("external")),
            registry.allDescriptors().map { it.id },
        )
        assertSame(custom, registry.require("EXTERNAL"))
    }
}
