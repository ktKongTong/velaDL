package dev.koft.veladl.data.plugin

import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.io.files.Path
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginConfigStoreTest {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `config json round trips inside plugin directory`() {
        val dir = Files.createTempDirectory("plugin_config_test").toFile()
        try {
            val file = File(dir, PluginConfigStore.CONFIG_FILE_NAME)
            val override = PluginSourceOverride(
                enabled = true,
                config = mapOf("baseUrl" to "https://mirror.example.com"),
            )
            PluginConfigStore.write(Path(file.path), override, json)
            assertTrue(file.isFile)
            assertEquals(override, PluginConfigStore.read(Path(file.path), json))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `missing or malformed config returns null`() {
        val dir = Files.createTempDirectory("plugin_config_test").toFile()
        try {
            assertNull(PluginConfigStore.read(Path(File(dir, "missing.json").path), json))
            val bad = File(dir, PluginConfigStore.CONFIG_FILE_NAME).apply { writeText("{not json") }
            assertNull(PluginConfigStore.read(Path(bad.path), json))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `installing plugin package keeps existing config json`() {
        val dir = Files.createTempDirectory("plugin_install_test").toFile()
        try {
            val configFile = File(dir, PluginConfigStore.CONFIG_FILE_NAME)
            val override = PluginSourceOverride(
                enabled = false,
                config = mapOf("baseUrl" to "https://demo.example.com"),
            )
            PluginConfigStore.write(Path(configFile.path), override, json)
            val manifest = """{"id":"demo_source","name":"Demo Source","version":"1.0.0"}"""
            val pkg = PluginPackageInstaller.parse(
                zipOf(
                    mapOf(
                        "manifest.json" to manifest,
                        "main.js" to "export function search() { return { items: [] }; }",
                    ),
                ),
                json,
            )
            PluginPackageInstaller.installToDir(dir, pkg, json)
            assertTrue(File(dir, "main.js").isFile)
            assertEquals(override, PluginConfigStore.read(Path(configFile.path), json))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun zipOf(files: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            files.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}
