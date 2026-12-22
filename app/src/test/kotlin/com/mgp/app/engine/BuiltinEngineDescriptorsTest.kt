package com.mgp.app.engine

import com.mgp.app.domain.model.TorrentEngineType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinEngineDescriptorsTest {

    @Test
    fun `libtorrent declares full capability set while anacrolix omits unsupported capabilities`() {
        val libtorrent = BuiltinEngineDescriptors.descriptorFor(TorrentEngineType.LIBTORRENT)
        val anacrolix = BuiltinEngineDescriptors.descriptorFor(TorrentEngineType.ANACROLIX)

        assertEquals(EngineId.LIBTORRENT, libtorrent.id)
        assertEquals(EngineId.ANACROLIX, anacrolix.id)
        assertFalse(libtorrent.isExperimental)
        assertTrue(anacrolix.isExperimental)

        assertEquals(EngineCapability.entries.toSet(), libtorrent.capabilities)

        assertFalse(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.TCP_PRIORITY))
        assertFalse(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.STREAMING_STRATEGY))
        assertFalse(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.IPV6_POLICY))

        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.DHT))
        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.WEB_SEED))
        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.CLOUD_MIRROR))
        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.UTP))
        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.FORCE_ENCRYPTION))
        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.SEQUENTIAL_DOWNLOAD))
        assertTrue(BuiltinEngineDescriptors.isCapabilitySupported(TorrentEngineType.ANACROLIX, EngineCapability.NETWORK_DIAGNOSTICS))
    }

    @Test
    fun `every declared setting item requires only capabilities supported by its descriptor`() {
        for (descriptor in BuiltinEngineDescriptors.allBuiltinDescriptors) {
            val items = descriptor.settingGroups.flatMap { it.items }
            assertTrue("Expected non-empty settings for ${descriptor.id}", items.isNotEmpty())
            for (item in items) {
                val cap = item.requiredCapability ?: continue
                assertTrue(
                    "Setting '${item.key}' on '${descriptor.id}' requires unsupported capability $cap",
                    descriptor.supports(cap),
                )
            }
        }
    }

    @Test
    fun `descriptors are serializable round-trip without losing sealed setting items`() {
        val json = Json { encodeDefaults = true }
        for (descriptor in BuiltinEngineDescriptors.allBuiltinDescriptors) {
            val encoded = json.encodeToString(descriptor)
            val decoded = json.decodeFromString<EngineDescriptor>(encoded)
            assertEquals(descriptor, decoded)
        }
    }
}
