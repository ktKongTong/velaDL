package com.mgp.app.data.plugin

import com.mgp.app.domain.plugin.PluginManifest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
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

    fun parse(bytes: ByteArray, json: Json): ParsedPluginPackage {
        require(bytes.isNotEmpty()) { "插件包为空" }
        require(bytes.size <= MAX_PACKAGE_BYTES) { "插件包超过 4MB 大小限制" }

        // 1. ZIP (.zip / .mgnplugin)
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            return parseZip(bytes, json)
        }

        // 2. JSON package: either { "manifest": {...}, "script": "..." } or manifest with "script" field
        val text = bytes.toString(Charsets.UTF_8)
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IllegalArgumentException("无法识别的插件包格式（支持 .zip/.mgnplugin 或 .json 插件描述文件）")

        fun decodeIcon(rootObj: JsonObject): Pair<String, ByteArray>? {
            val b64 = rootObj["iconBase64"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            if (b64 != null) {
                val bytes = runCatching { java.util.Base64.getDecoder().decode(b64) }.getOrNull()
                if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_ICON_BYTES) {
                    return "icon.png" to bytes
                }
            }
            return null
        }
        if (root["manifest"] is JsonObject) {
            val manifestObj = root["manifest"]!!.jsonObject
            val script = root["script"]?.jsonPrimitive?.contentOrNull
                ?: throw IllegalArgumentException("插件包缺少 script 字段")
            val icon = decodeIcon(root)
            return buildPackage(manifestObj, script, json, icon?.first, icon?.second)
        }
        val script = root["script"]?.jsonPrimitive?.contentOrNull
        if (script != null && root["id"] != null) {
            val icon = decodeIcon(root)
            return buildPackage(root, script, json, icon?.first, icon?.second)
        }
        throw IllegalArgumentException("JSON 插件包需包含 manifest 与 script 字段")
    }

    private fun parseZip(bytes: ByteArray, json: Json): ParsedPluginPackage {
        var manifestText: String? = null
        var scriptText: String? = null
        val iconFiles = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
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
        val cleanMap = manifestObj.toMutableMap().apply { remove("script") }
        val manifest = json.decodeFromJsonElement(PluginManifest.serializer(), JsonObject(cleanMap))
        require(manifest.id.matches(Regex("""^[a-zA-Z0-9_\-]{1,64}$"""))) {
            "插件 id 只能包含字母、数字、下划线或连字符（最长 64 位）"
        }
        require(manifest.name.isNotBlank()) { "插件 name 不能为空" }
        if (!script.contains("search")) {
            throw IllegalArgumentException("脚本必须导出 search 函数")
        }
        return ParsedPluginPackage(manifest = manifest, scriptSource = script, iconFileName = iconFileName, iconBytes = iconBytes)
    }

    fun installToDir(pkgDir: File, pkg: ParsedPluginPackage, json: Json) {
        pkgDir.mkdirs()
        val cleanManifestText = json.encodeToString(
            PluginManifest.serializer(),
            pkg.manifest.copy(allowedHosts = mergedAllowedHosts(pkg.manifest)),
        )
        File(pkgDir, "manifest.json").writeText(cleanManifestText, Charsets.UTF_8)
        File(pkgDir, "main.js").writeText(pkg.scriptSource, Charsets.UTF_8)
        val bytes = pkg.iconBytes
        val name = pkg.iconFileName
        if (bytes != null && name != null && isSafeIconName(name) && bytes.isNotEmpty()) {
            File(pkgDir, "icon.png").delete()
            File(pkgDir, "icon.webp").delete()
            File(pkgDir, name).writeBytes(bytes)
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
