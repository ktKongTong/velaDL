package com.mgp.app.data.plugin

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginIconPackageTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val manifestJson = """
        {"id":"demo_icon","name":"Demo Icon","icon":"icon.png","version":"1.0.0"}
    """.trimIndent()
    private val script = "export function search(q) { return []; }"
    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)

    private fun zipOf(entries: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            entries.forEach { (name, data) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun `zip package with icon png extracts icon bytes and installs to disk`() {
        val bytes = zipOf(
            mapOf(
                "manifest.json" to manifestJson.toByteArray(),
                "main.js" to script.toByteArray(),
                "icon.png" to pngBytes,
            ),
        )
        val pkg = PluginPackageInstaller.parse(bytes, json)
        assertEquals("icon.png", pkg.iconFileName)
        assertTrue(pkg.iconBytes!!.contentEquals(pngBytes))

        val tmpDir = java.nio.file.Files.createTempDirectory("plugin_icon_test").toFile()
        try {
            PluginPackageInstaller.installToDir(tmpDir, pkg, json)
            val resolved = PluginPackageInstaller.resolveIconFile(tmpDir, pkg.manifest)
            assertNotNull(resolved)
            assertTrue(resolved!!.readBytes().contentEquals(pngBytes))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `json package with iconBase64 extracts icon`() {
        val b64 = Base64.getEncoder().encodeToString(pngBytes)
        val jsonText = """{"manifest":{"id":"demo_icon","name":"Demo","icon":"icon.png"},"script":"export function search(q) { return []; }","iconBase64":"$b64"}"""
        val pkg = PluginPackageInstaller.parse(jsonText.toByteArray(), json)
        assertEquals("icon.png", pkg.iconFileName)
        assertTrue(pkg.iconBytes!!.contentEquals(pngBytes))
    }

    @Test
    fun `unsafe icon filename in manifest does not cause traversal or match`() {
        assertTrue(!PluginPackageInstaller.isSafeIconName("../icon.png"))
        assertTrue(!PluginPackageInstaller.isSafeIconName("sub/icon.png"))
        assertTrue(PluginPackageInstaller.isSafeIconName("logo.webp"))
    }
}
