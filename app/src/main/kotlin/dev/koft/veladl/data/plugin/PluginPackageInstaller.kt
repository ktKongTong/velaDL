package dev.koft.veladl.data.plugin

import dev.koft.veladl.domain.plugin.PluginManifest
import kotlinx.io.Buffer
import kotlinx.io.asInputStream
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URI
import java.util.zip.ZipInputStream

data class ParsedPluginPackage(
    val manifest: PluginManifest,
    val scriptSource: String,
    val iconFileName: String? = null,
    val iconBytes: ByteArray? = null,
)

object PluginPackageInstaller {
    const val MAX_PACKAGE_BYTES = 4 * 1024 * 1024
    internal val PLUGIN_ID_REGEX = Regex("""^[a-zA-Z0-9_\-]{1,64}$""")

    fun parse(bytes: ByteArray, json: Json): ParsedPluginPackage {
        require(bytes.isNotEmpty()) { "插件包为空" }
        require(bytes.size <= MAX_PACKAGE_BYTES) { "插件包超过 4MB 大小限制" }

        require(bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            "仅支持 .zip 插件包"
        }
        return parseZip(bytes, json)
    }

    private fun parseZip(bytes: ByteArray, json: Json): ParsedPluginPackage {
        var manifestText: String? = null
        var scriptText: String? = null
        val iconFiles = LinkedHashMap<String, ByteArray>()
        val input = Buffer().apply { write(bytes) }.asInputStream()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val cleanName = entry.name.removePrefix("./").trimStart('/')
                    val baseName = cleanName.substringAfterLast('/')
                    if (!cleanName.contains("__MACOSX")) {
                        if (baseName == "manifest.json" && (cleanName.count { it == '/' } <= 1)) {
                            val read = zis.readBytes()
                            require(read.size <= MAX_PACKAGE_BYTES) { "manifest.json 过大" }
                            manifestText = read.toString(Charsets.UTF_8)
                        } else if (baseName == "main.js" && cleanName == "main.js" ||
                            (baseName == "main.js" && cleanName.count { it == '/' } <= 1 && scriptText == null)
                        ) {
                            val read = zis.readBytes()
                            require(read.size <= MAX_PACKAGE_BYTES) { "main.js 过大" }
                            scriptText = read.toString(Charsets.UTF_8)
                        } else if (cleanName.count { it == '/' } <= 1 && isSafeIconName(baseName)) {
                            val read = zis.readBytes()
                            require(read.size <= MAX_ICON_BYTES) { "图标文件过大" }
                            iconFiles[baseName.lowercase()] = read
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val m = manifestText ?: throw IllegalArgumentException("压缩包内缺少 manifest.json")
        val s = scriptText ?: throw IllegalArgumentException("压缩包内缺少 main.js")
        val iconEntry = pickIconFile(iconFiles, m, json)
        return buildPackage(json.parseToJsonElement(m).jsonObject, s, json, iconEntry?.first, iconEntry?.second)
    }

    const val MAX_ICON_BYTES = 512 * 1024

    internal fun isSafeIconName(name: String): Boolean =
        name.matches(Regex("""^[^/\\]{1,64}\.(png|webp|jpe?g)$""", RegexOption.IGNORE_CASE))

    private fun pickIconFile(iconFiles: Map<String, ByteArray>, manifestText: String, json: Json): Pair<String, ByteArray>? {
        if (iconFiles.isEmpty()) return null
        val declared = runCatching {
            json.parseToJsonElement(manifestText).jsonObject["icon"]?.jsonPrimitive?.contentOrNull?.trim()
        }.getOrNull()
        val candidates = buildList {
            if (!declared.isNullOrBlank() && isSafeIconName(declared)) add(declared.lowercase())
            add("icon.png")
            add("icon.webp")
            add("icon.jpg")
        }
        for (c in candidates) {
            val bytes = iconFiles[c]
            if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_ICON_BYTES) {
                return c to bytes
            }
        }
        return null
    }

    private fun buildPackage(
        manifestObj: JsonObject,
        script: String,
        json: Json,
        iconFileName: String? = null,
        iconBytes: ByteArray? = null,
    ): ParsedPluginPackage {
        require(script.isNotBlank()) { "脚本内容为空" }
        val manifest = json.decodeFromJsonElement(PluginManifest.serializer(), manifestObj)
        require(manifest.id.matches(PLUGIN_ID_REGEX)) {
            "插件 id 只能包含字母、数字、下划线或连字符（最长 64 位）"
        }
        require(manifest.name.isNotBlank()) { "插件 name 不能为空" }
        if (!script.contains("search")) {
            throw IllegalArgumentException("脚本必须导出 search 函数")
        }
        return ParsedPluginPackage(manifest = manifest, scriptSource = script, iconFileName = iconFileName, iconBytes = iconBytes)
    }

    fun installToDir(pkgDir: File, pkg: ParsedPluginPackage, json: Json) {
        val dirPath = Path(pkgDir.path)
        SystemFileSystem.createDirectories(dirPath)
        val cleanManifestText = json.encodeToString(
            PluginManifest.serializer(),
            pkg.manifest.copy(allowedHosts = mergedAllowedHosts(pkg.manifest)),
        )
        SystemFileSystem.sink(Path(dirPath, "manifest.json")).buffered().use { it.writeString(cleanManifestText) }
        SystemFileSystem.sink(Path(dirPath, "main.js")).buffered().use { it.writeString(pkg.scriptSource) }
        val bytes = pkg.iconBytes
        val name = pkg.iconFileName
        if (bytes != null && name != null && isSafeIconName(name) && bytes.isNotEmpty()) {
            listOf("icon.png", "icon.webp", "icon.jpg", "icon.jpeg").forEach { icon ->
                SystemFileSystem.delete(Path(dirPath, icon), mustExist = false)
            }
            SystemFileSystem.sink(Path(dirPath, name)).buffered().use { it.write(bytes) }
        }
    }

    fun resolveIconFile(dir: File, manifest: PluginManifest): File? {
        val candidates = buildList {
            if (isSafeIconName(manifest.icon.trim())) add(manifest.icon.trim())
            add("icon.png")
            add("icon.webp")
            add("icon.jpg")
        }.distinct()
        for (c in candidates) {
            val f = File(dir, c)
            if (f.exists() && f.isFile && f.length() in 1..MAX_ICON_BYTES) return f
        }
        return null
    }

    /**
     * Declared endpoint presets/defaults are allowed automatically so a user-picked mirror
     * from the plugin's own manifest works without manual allowedHosts editing.
     */
    fun mergedAllowedHosts(manifest: PluginManifest): List<String> {
        val hosts = LinkedHashSet<String>()
        manifest.allowedHosts.forEach { h -> h.trim().lowercase().takeIf { it.isNotEmpty() }?.let(hosts::add) }
        manifest.configSchema.forEach { field ->
            val urls = listOf(field.default) + field.presets.map { it.value }
            urls.forEach { u ->
                runCatching { URI(u.trim()).host?.lowercase()?.takeIf { it.isNotBlank() } }.getOrNull()?.let(hosts::add)
            }
        }
        return hosts.toList()
    }
}
