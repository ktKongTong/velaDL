package com.mgp.app.data.plugin

import com.mgp.app.domain.plugin.PluginManifest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginPackageInstallerTest {
    private val json = Json { ignoreUnknownKeys = true }

    private val manifestJson = """
        {
          "id": "demo_source",
          "name": "Demo Source",
          "version": "1.0.0",
          "configSchema": [
            {
              "key": "baseUrl",
              "label": "接口地址",
              "type": "url",
              "default": "https://demo.example.com/api",
              "presets": [ { "label": "镜像", "value": "https://mirror.demo.net/rss" } ]
            }
          ],
          "allowedHosts": ["demo.example.com"]
        }
    """.trimIndent()

    private val scriptSource = "async function search(query) { return []; }\nexport { search };\n"

    @Test
    fun parseZipPackageExtractsManifestAndMainJs() {
        val bytes = zipOf(mapOf("manifest.json" to manifestJson, "main.js" to scriptSource))
        val pkg = PluginPackageInstaller.parse(bytes, json)
        assertEquals("demo_source", pkg.manifest.id)
        assertEquals("Demo Source", pkg.manifest.name)
        assertTrue(pkg.scriptSource.contains("function search"))
    }

    @Test
    fun parseZipPackageSupportsNestedRootFolder() {
        val bytes = zipOf(mapOf("demo/manifest.json" to manifestJson, "demo/main.js" to scriptSource))
        val pkg = PluginPackageInstaller.parse(bytes, json)
        assertEquals("demo_source", pkg.manifest.id)
    }

    @Test
    fun parseJsonDescriptorWithManifestAndScriptFields() {
        val jsonPackage = """{ "manifest": $manifestJson, "script": ${json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(scriptSource))} }"""
        val pkg = PluginPackageInstaller.parse(jsonPackage.toByteArray(), json)
        assertEquals("demo_source", pkg.manifest.id)
    }

    @Test
    fun rejectsInvalidIdAndMissingScript() {
        val badId = manifestJson.replace("demo_source", "../evil")
        val bytesBadId = zipOf(mapOf("manifest.json" to badId, "main.js" to scriptSource))
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageInstaller.parse(bytesBadId, json)
        }

        val missingMain = zipOf(mapOf("manifest.json" to manifestJson))
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageInstaller.parse(missingMain, json)
        }
    }

    @Test
    fun mergedAllowedHostsIncludesPresetsAndDefaults() {
        val pkg = PluginPackageInstaller.parse(
            zipOf(mapOf("manifest.json" to manifestJson, "main.js" to scriptSource)),
            json,
        )
        val hosts = PluginPackageInstaller.mergedAllowedHosts(pkg.manifest)
        assertTrue(hosts.contains("demo.example.com"))
        assertTrue(hosts.contains("mirror.demo.net"))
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
