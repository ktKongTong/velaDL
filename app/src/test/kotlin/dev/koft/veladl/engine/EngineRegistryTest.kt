package dev.koft.veladl.engine

import dev.koft.veladl.domain.model.DownloadTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineRegistryTest {

    private class FakeDownloadEngine(
        id: String,
        supportedProtocols: Set<ProtocolFamily> = setOf(ProtocolFamily.TORRENT),
        running: Boolean = false,
        override val descriptor: EngineDescriptor = EngineDescriptor(
            id = EngineId(id),
            supportedProtocols = supportedProtocols,
            displayName = "Fake $id",
            shortLabel = id,
            description = "Fake engine for $id",
            capabilities = setOf(EngineCapability.CONCURRENT_LIMIT),
        ),
    ) : DownloadEngine {
        val runningFlow = MutableStateFlow(running)
        override val isRunning: StateFlow<Boolean> = runningFlow

        override fun start() {
            runningFlow.value = true
        }

        override fun stop() {
            runningFlow.value = false
        }

        override fun canHandle(uri: String): Boolean =
            (descriptor.supportsProtocol(ProtocolFamily.TORRENT) && uri.startsWith("magnet:", ignoreCase = true)) ||
                (descriptor.supportsProtocol(ProtocolFamily.HTTP) &&
                    (uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)))

        override suspend fun startOrResume(
            task: DownloadTask,
            sequential: Boolean,
            requestHeaders: Map<String, String>,
        ) = Unit

        override suspend fun pause(taskId: String) = Unit
        override suspend fun remove(task: DownloadTask, deleteLocalFiles: Boolean) = Unit
        override suspend fun refreshTask(task: DownloadTask, streamingFileIndex: Int?): DownloadTask = task
        override fun resolveMediaFile(task: DownloadTask, fileIndex: Int): File? = null
        override fun getFileSize(task: DownloadTask, fileIndex: Int): Long = 0L
    }

    @Test
    fun `sticky binding resolves assigned engine even after default changes`() {
        val registry = EngineRegistry(initialDefaultTorrentEngineId = EngineId.LIBTORRENT_VALUE)
        val libtorrent = FakeDownloadEngine(EngineId.LIBTORRENT_VALUE)
        val anacrolix = FakeDownloadEngine(EngineId.ANACROLIX_VALUE)
        registry.register(libtorrent)
        registry.register(anacrolix)

        assertTrue(registry.setDefaultEngine(ProtocolFamily.TORRENT, EngineId.ANACROLIX_VALUE))
        assertEquals(EngineId.ANACROLIX_VALUE, registry.defaultTorrentEngineId)

        assertSame(libtorrent, registry.resolveForTask("  LibTorrent ", ProtocolFamily.TORRENT))
        assertSame(anacrolix, registry.resolveForTask("", ProtocolFamily.TORRENT))
        assertSame(anacrolix, registry.resolveForTask(null, ProtocolFamily.TORRENT))
    }

    @Test
    fun `missing explicitly bound engine returns null instead of silently swapping`() {
        val registry = EngineRegistry(initialDefaultTorrentEngineId = EngineId.LIBTORRENT_VALUE)
        val libtorrent = FakeDownloadEngine(EngineId.LIBTORRENT_VALUE)
        registry.register(libtorrent)

        assertNull(registry.resolveForTask("aria2", ProtocolFamily.TORRENT))
        assertSame(libtorrent, registry.resolveForTask(null, ProtocolFamily.TORRENT))
    }

    @Test
    fun `setDefaultEngine reports false when unchanged and supports multi-protocol engines`() {
        val registry = EngineRegistry()
        val libtorrent = FakeDownloadEngine(EngineId.LIBTORRENT_VALUE, setOf(ProtocolFamily.TORRENT))
        val external = FakeDownloadEngine("external", setOf(ProtocolFamily.TORRENT, ProtocolFamily.HTTP))
        registry.register(libtorrent)
        registry.register(external)

        assertFalse(registry.setDefaultEngine(ProtocolFamily.TORRENT, "LIBTORRENT"))
        assertTrue(registry.setDefaultEngine(ProtocolFamily.TORRENT, "EXTERNAL"))
        assertSame(external, registry.defaultEngineFor(ProtocolFamily.HTTP))
        assertSame(external, registry.resolveByUri("https://example.com/file.mp4"))
        assertSame(external, registry.resolveByUri("magnet:?xt=urn:btih:0123"))

        assertTrue(registry.setDefaultEngine(ProtocolFamily.TORRENT, "libtorrent"))
        assertSame(libtorrent, registry.resolveByUri("magnet:?xt=urn:btih:0123"))
        assertEquals(listOf(libtorrent, external), registry.enginesForFamily(ProtocolFamily.TORRENT))
        assertEquals(listOf(external), registry.enginesForFamily(ProtocolFamily.HTTP))
    }

    @Test
    fun `idleEngineIds never kills active, streaming, or default engines`() {
        val registry = EngineRegistry(initialDefaultTorrentEngineId = "libtorrent")
        registry.register(FakeDownloadEngine("libtorrent", running = true))
        registry.register(FakeDownloadEngine("anacrolix", running = true))
        registry.register(FakeDownloadEngine("aria2", running = true))
        registry.register(FakeDownloadEngine("external", running = false))
        registry.register(FakeDownloadEngine("pan_engine", setOf(ProtocolFamily.HTTP), running = true))

        val idleAll = registry.idleEngineIds(
            activeTaskEngineIds = setOf("Aria2"),
            streamingEngineIds = setOf("anacrolix"),
        )
        assertEquals(listOf("external", "pan_engine"), idleAll)

        val idleRunning = registry.idleEngineIds(
            activeTaskEngineIds = setOf("aria2"),
            streamingEngineIds = emptySet(),
            onlyRunning = true,
        )
        assertEquals(listOf("anacrolix", "pan_engine"), idleRunning)
    }

    @Test
    fun `allEngines and allDescriptors preserve registration order and support custom engines`() {
        val registry = EngineRegistry()
        val libtorrent = FakeDownloadEngine(EngineId.LIBTORRENT_VALUE)
        val custom = FakeDownloadEngine("aria2")
        registry.register(libtorrent)
        registry.register(custom)

        assertEquals(listOf(libtorrent, custom), registry.allEngines())
        assertEquals(
            listOf(EngineId.LIBTORRENT, EngineId("aria2")),
            registry.allDescriptors().map { it.id },
        )
        assertSame(custom, registry.require("ARIA2"))
    }
}
