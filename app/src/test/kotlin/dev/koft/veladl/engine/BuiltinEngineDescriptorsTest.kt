package dev.koft.veladl.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinEngineDescriptorsTest {

    @Test
    fun `external is default non-experimental engine and libtorrent declares full capabilities`() {
        val external = BuiltinEngineDescriptors.external
        val libtorrent = BuiltinEngineDescriptors.libtorrent
        val anacrolix = BuiltinEngineDescriptors.anacrolix

        assertEquals(EngineId.EXTERNAL, external.id)
        assertEquals("外部引擎", external.displayName)
        assertEquals("默认", external.badge)
        assertFalse(external.isExperimental)

        assertEquals(EngineId.LIBTORRENT, libtorrent.id)
        assertEquals(EngineId.ANACROLIX, anacrolix.id)
        assertEquals(setOf(ProtocolFamily.TORRENT), libtorrent.supportedProtocols)
        assertEquals(setOf(ProtocolFamily.TORRENT), anacrolix.supportedProtocols)
        assertEquals(null, libtorrent.badge)
        assertFalse(libtorrent.isExperimental)
        assertTrue(anacrolix.isExperimental)

        assertEquals(EngineCapability.entries.toSet(), libtorrent.capabilities)

        assertFalse(anacrolix.supports(EngineCapability.TCP_PRIORITY))
        assertFalse(anacrolix.supports(EngineCapability.STREAMING_STRATEGY))
        assertFalse(anacrolix.supports(EngineCapability.IPV6_POLICY))

        assertTrue(anacrolix.supports(EngineCapability.DHT))
        assertTrue(anacrolix.supports(EngineCapability.WEB_SEED))
        assertTrue(anacrolix.supports(EngineCapability.CLOUD_MIRROR))
        assertTrue(anacrolix.supports(EngineCapability.UTP))
        assertTrue(anacrolix.supports(EngineCapability.FORCE_ENCRYPTION))
        assertTrue(anacrolix.supports(EngineCapability.SEQUENTIAL_DOWNLOAD))
        assertTrue(anacrolix.supports(EngineCapability.NETWORK_DIAGNOSTICS))
        assertTrue(anacrolix.supports(EngineCapability.RANGE_STREAMING))
    }
}
