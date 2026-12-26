package com.mgp.app.data.plugin

import com.mgp.app.domain.plugin.PluginSourceOverride
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PluginRegistryStorageTest {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private class FakeBundledPluginSource(
        private val plugins: Map<String, Map<String, ByteArray>>,
    ) : BundledPluginSource {
        override fun listPluginIds(): List<String> = plugins.keys.sorted()
        override fun listFiles(pluginId: String): List<String> = plugins[pluginId]?.keys?.sorted().orEmpty()
        override fun readBytes(pluginId: String, fileName: String): ByteArray? = plugins[pluginId]?.get(fileName)
    }

    private fun bundledEntry(id: String, name: String, script: String, iconBytes: ByteArray = byteArrayOf(1, 2, 3)) =
        mapOf(
            "manifest.json" to """{"id":"$id","name":"$name","version":"1.0.0","icon":"icon.png"}""".toByteArray(Charsets.UTF_8),
            "main.js" to script.toByteArray(Charsets.UTF_8),
            "icon.png" to iconBytes,
        )

    @Test
    fun `fresh launch seeds built-in plugins into unified directory and keeps pre-existing user plugin label`() {
        val root = Files.createTempDirectory("plugin_seed_test").toFile()
        try {
            val pluginsDir = File(root, "installed_plugins")
            val stateFile = File(root, "plugin_state.json")
            // Simulate an already-installed third-party plugin before scheme A.
            File(pluginsDir, "javbus_api").apply {
                mkdirs()
                File(this, "manifest.json").writeText("""{"id":"javbus_api","name":"JavBus","version":"1.0.0"}""")
                File(this, "main.js").writeText("export function search() { return { items: [] }; }")
            }

            val bundled = FakeBundledPluginSource(mapOf("nyaa_rss" to bundledEntry("nyaa_rss", "Nyaa", "export function search(){/*v1*/}")))
            val state = PluginRegistry.seedBundledPlugins(pluginsDir, stateFile, bundled, json)
            val (loaded, _) = PluginRegistry.loadPluginsFromDir(pluginsDir, json)

            assertEquals(listOf("javbus_api", "nyaa_rss"), loaded.map { it.id })
            assertEquals(setOf("javbus_api"), state.userPluginIds)
            assertTrue(File(pluginsDir, "nyaa_rss/main.js").isFile)
            assertTrue(File(pluginsDir, "nyaa_rss/icon.png").isFile)
            assertEquals("icon.png", loaded.first { it.id == "nyaa_rss" }.iconFile?.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `removing built-in plugin deletes entire directory and stays deleted across launches`() {
        val root = Files.createTempDirectory("plugin_remove_test").toFile()
        try {
            val pluginsDir = File(root, "installed_plugins")
            val stateFile = File(root, "plugin_state.json")
            val v1 = FakeBundledPluginSource(mapOf("nyaa_rss" to bundledEntry("nyaa_rss", "Nyaa", "export function search(){/*v1*/}")))

            PluginRegistry.seedBundledPlugins(pluginsDir, stateFile, v1, json)
            val pluginDir = File(pluginsDir, "nyaa_rss")
            PluginConfigStore.write(File(pluginDir, PluginConfigStore.CONFIG_FILE_NAME), PluginSourceOverride(enabled = false), json)
            assertTrue(pluginDir.isDirectory)

            PluginRegistry.removePluginFromDir(pluginsDir, stateFile, "nyaa_rss", json)
            assertFalse(pluginDir.exists())

            // Even after an APK upgrade with updated script, deleted built-in stays deleted.
            val v2 = FakeBundledPluginSource(mapOf("nyaa_rss" to bundledEntry("nyaa_rss", "Nyaa", "export function search(){/*v2*/}")))
            PluginRegistry.seedBundledPlugins(pluginsDir, stateFile, v2, json)
            assertFalse(pluginDir.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `upgrading built-in refreshes files while preserving config and skipping user overrides`() {
        val root = Files.createTempDirectory("plugin_upgrade_test").toFile()
        try {
            val pluginsDir = File(root, "installed_plugins")
            val stateFile = File(root, "plugin_state.json")
            val override = PluginSourceOverride(enabled = true, config = mapOf("baseUrl" to "https://nyaa.land"))

            val v1 = FakeBundledPluginSource(
                mapOf(
                    "nyaa_rss" to bundledEntry("nyaa_rss", "Nyaa", "export function search(){/*v1*/}"),
                    "mikan_rss" to bundledEntry("mikan_rss", "Mikan", "export function search(){/*m1*/}"),
                ),
            )
            PluginRegistry.seedBundledPlugins(pluginsDir, stateFile, v1, json)
            PluginConfigStore.write(File(pluginsDir, "nyaa_rss/config.json"), override, json)

            // User installed a custom package over mikan_rss.
            File(pluginsDir, "mikan_rss/main.js").writeText("export function search(){/*user*/}")
            PluginRegistry.markUserPluginInstalled(stateFile, "mikan_rss", json)

            val v2 = FakeBundledPluginSource(
                mapOf(
                    "nyaa_rss" to bundledEntry("nyaa_rss", "Nyaa v2", "export function search(){/*v2*/}"),
                    "mikan_rss" to bundledEntry("mikan_rss", "Mikan v2", "export function search(){/*m2*/}"),
                ),
            )
            PluginRegistry.seedBundledPlugins(pluginsDir, stateFile, v2, json)

            assertTrue(File(pluginsDir, "nyaa_rss/main.js").readText().contains("v2"))
            assertEquals(override, PluginConfigStore.read(File(pluginsDir, "nyaa_rss/config.json"), json))
            assertTrue(File(pluginsDir, "mikan_rss/main.js").readText().contains("user"))
        } finally {
            root.deleteRecursively()
        }
    }
}
