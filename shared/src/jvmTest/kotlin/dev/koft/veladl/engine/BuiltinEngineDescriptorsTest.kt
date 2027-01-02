package dev.koft.veladl.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BuiltinEngineDescriptorsTest {

    @Test
    fun `libtorrent is default non-experimental built-in engine with full capabilities`() {
        val libtorrent = BuiltinEngineDescriptors.libtorrent

        assertEquals(EngineId.LIBTORRENT, libtorrent.id)
        assertEquals(setOf(ProtocolFamily.TORRENT), libtorrent.supportedProtocols)
        assertEquals("默认", libtorrent.badge)
        assertFalse(libtorrent.isExperimental)
        assertEquals(EngineCapability.entries.toSet(), libtorrent.capabilities)
    }
}
