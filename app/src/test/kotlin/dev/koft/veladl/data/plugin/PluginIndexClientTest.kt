package dev.koft.veladl.data.plugin

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginIndexClientTest {
    private val json = Json { ignoreUnknownKeys = true }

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

    @Test
    fun effectiveVersions_fallsBackToLegacyTopLevelFields() {
        val doc = json.decodeFromString(
            PluginIndexDocument.serializer(),
            """
            {
              "schemaVersion": 1,
              "plugins": [
                {
                  "id": "thunder",
                  "name": "迅雷",
                  "version": "1.0.0",
                  "apiVersion": 1,
                  "downloadUrl": "https://example.com/thunder-1.0.0.zip",
                  "sha256": "abc",
                  "size": 123
                }
              ]
            }
            """.trimIndent(),
        )
        val entry = doc.plugins.single()
        val versions = entry.effectiveVersions()
        assertEquals(1, versions.size)
        assertEquals("1.0.0", versions[0].version)
        assertEquals("abc", versions[0].sha256)
        assertEquals(123L, versions[0].size)
        assertEquals("1.0.0", entry.recommendedVersion(hostApiVersion = 1, hostVersionCode = 1099999)?.version)
    }

    @Test
    fun recommendedVersion_sortsDedupsAndFiltersByCompatibility() {
        val doc = json.decodeFromString(
            PluginIndexDocument.serializer(),
            """
            {
              "schemaVersion": 1,
              "plugins": [
                {
                  "id": "thunder",
                  "name": "迅雷",
                  "version": "1.0.0",
                  "apiVersion": 1,
                  "minAppVersionCode": 1109999,
                  "downloadUrl": "https://example.com/thunder-1.0.0.zip",
                  "versions": [
                    {
                      "version": "1.0.0",
                      "downloadUrl": "https://example.com/thunder-1.0.0.zip",
                      "minAppVersionCode": 0
                    },
                    {
                      "version": "2.0.0",
                      "downloadUrl": "https://example.com/thunder-2.0.0.zip",
                      "apiVersion": 2,
                      "minAppVersionCode": 0
                    },
                    {
                      "version": "1.0.1",
                      "downloadUrl": "https://example.com/thunder-1.0.1.zip",
                      "minAppVersionCode": 1109999,
                      "changelog": "fix concurrency"
                    },
                    {
                      "version": "1.0.1",
                      "downloadUrl": "https://example.com/thunder-1.0.1-dup.zip"
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val entry = doc.plugins.single()
        assertEquals(listOf("2.0.0", "1.0.1", "1.0.0"), entry.effectiveVersions().map { it.version })
        assertEquals(
            "1.0.0",
            entry.recommendedVersion(hostApiVersion = 1, hostVersionCode = 1099999)?.version,
        )
        assertEquals(
            "1.0.1",
            entry.recommendedVersion(hostApiVersion = 1, hostVersionCode = 1109999)?.version,
        )
        assertNull(entry.recommendedVersion(hostApiVersion = 9, hostVersionCode = 1109999))
    }

    @Test
    fun isVersionCompatible_checksApiAndMinAppVersionCode() {
        assertTrue(PluginIndexClient.isVersionCompatible(null, null, hostApiVersion = 1, hostVersionCode = 100))
        assertTrue(PluginIndexClient.isVersionCompatible(1, 1109999, hostApiVersion = 1, hostVersionCode = 1109999))
        assertFalse(PluginIndexClient.isVersionCompatible(1, 1109999, hostApiVersion = 1, hostVersionCode = 1109998))
        assertFalse(PluginIndexClient.isVersionCompatible(2, 100, hostApiVersion = 1, hostVersionCode = 9999999))
    }
}
