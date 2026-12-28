package dev.koft.veladl.data.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginIndexClientTest {
    @Test
    fun isNewerPluginVersion_comparesDotSegmentsAndPrereleases() {
        assertTrue(PluginIndexClient.isNewerPluginVersion("1.1.0", "1.0.9"))
        assertTrue(PluginIndexClient.isNewerPluginVersion("v2.0", "1.9.9"))
        assertTrue(PluginIndexClient.isNewerPluginVersion("1.0.0", "1.0.0-beta.1"))
        assertFalse(PluginIndexClient.isNewerPluginVersion("1.0.0-beta.1", "1.0.0"))
        assertFalse(PluginIndexClient.isNewerPluginVersion("1.0.0", "1.0.0"))
        assertFalse(PluginIndexClient.isNewerPluginVersion("0.9.9", "1.0.0"))
        assertTrue(PluginIndexClient.comparePluginVersions("0.9.0", "1.0.0") < 0)
        assertEquals(0, PluginIndexClient.comparePluginVersions("1.0.0+build.1", "1.0.0"))
    }

    @Test
    fun sha256Hex_computesKnownDigest() {
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            PluginIndexClient.sha256Hex("hello".encodeToByteArray()),
        )
    }
}
