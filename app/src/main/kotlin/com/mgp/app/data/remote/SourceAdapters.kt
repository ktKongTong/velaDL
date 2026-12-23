package com.mgp.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

private const val MAX_XML_DEPTH = 32

fun buildMagnetUri(infoHash: String, displayName: String): String {
    val cleanHash = infoHash.trim().lowercase(Locale.ROOT)
    val encodedName = URLEncoder.encode(displayName.trim(), StandardCharsets.UTF_8.name())
    return "magnet:?xt=urn:btih:$cleanHash&dn=$encodedName"
}

suspend fun OkHttpClient.downloadTorrentBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", "mgp/0.1 (Android)")
        .build()
    newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            error("下载种子失败：HTTP ${response.code}")
        }
        val bytes = response.body.bytes()
        if (bytes.isEmpty()) error("种子文件为空")
        bytes
    }
}

/**
 * Generic, schema-agnostic XML-to-JSON tree parser for the plugin host bridge.
 *
 * Each element node has the shape:
 * `{ "tag": String, "attrs": Map<String, String>, "text": String, "children": List<Node> }`
 *
 * Source-specific schemas (e.g. `nyaa:*`, `torznab:attr`, Mikan `<torrent>`) belong
 * strictly in the plugins themselves, not in the host.
 */
internal fun parseXmlToJson(xml: String): JsonObject {
    val trimmed = xml.trim()
    if (trimmed.isEmpty()) return buildJsonObject {}
    if (trimmed.startsWith("<!doctype html", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true)
    ) {
        error("节点返回 HTML 页面而非 XML（可能被拦截或维护中）")
    }

    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        try {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        } catch (_: Throwable) {
        }
        try {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        } catch (_: Throwable) {
        }
    }
    val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
    val root = doc.documentElement ?: return buildJsonObject {}
    return elementToJson(root, depth = 0)
}

private fun elementToJson(el: Element, depth: Int): JsonObject {
    if (depth > MAX_XML_DEPTH) {
        error("XML 嵌套层级超过上限 ($MAX_XML_DEPTH)")
    }
    val attrs = buildJsonObject {
        val map = el.attributes
        for (i in 0 until map.length) {
            val attr = map.item(i) ?: continue
            put(attr.nodeName, attr.nodeValue.orEmpty())
        }
    }
    val textBuilder = StringBuilder()
    val children = ArrayList<JsonObject>()
    val childNodes = el.childNodes
    for (i in 0 until childNodes.length) {
        val node = childNodes.item(i) ?: continue
        when (node.nodeType) {
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> textBuilder.append(node.nodeValue.orEmpty())
            Node.ELEMENT_NODE -> children.add(elementToJson(node as Element, depth + 1))
        }
    }
    return buildJsonObject {
        put("tag", el.tagName)
        put("attrs", attrs)
        put("text", textBuilder.toString().trim())
        put("children", JsonArray(children))
    }
}

private val BTIH_REGEX = Regex("""[?&:]btih:([0-9a-zA-Z]{32,40})""", RegexOption.IGNORE_CASE)
private val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private val SIZE_REGEX = Regex("""([0-9]+(?:\.[0-9]+)?)\s*(B|KiB|KB|MiB|MB|GiB|GB|TiB|TB)""", RegexOption.IGNORE_CASE)
private val SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai")

fun extractInfoHash(magnetUri: String): String? {
    val raw = BTIH_REGEX.find(magnetUri)?.groupValues?.get(1) ?: return null
    return when (raw.length) {
        40 -> raw.lowercase(Locale.ROOT).takeIf { it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        32 -> base32ToHex(raw)
        else -> null
    }
}

internal fun extractMagnetDisplayName(magnetUri: String): String? {
    val idx = magnetUri.indexOf("dn=", ignoreCase = true)
    if (idx < 0) return null
    val raw = magnetUri.substring(idx + 3).substringBefore('&')
    return runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
}

private fun base32ToHex(input: String): String? {
    val clean = input.uppercase(Locale.ROOT).trimEnd('=')
    var bits = 0
    var value = 0
    val out = ArrayList<Byte>(20)
    for (ch in clean) {
        val index = BASE32_ALPHABET.indexOf(ch)
        if (index < 0) return null
        value = (value shl 5) or index
        bits += 5
        if (bits >= 8) {
            bits -= 8
            out += ((value shr bits) and 0xFF).toByte()
        }
    }
    if (out.size != 20) return null
    return out.joinToString("") { "%02x".format(it) }
}

internal fun parseRssPubDateEpochMs(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    return runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME).atZone(SHANGHAI_ZONE).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(text).atStartOfDay(SHANGHAI_ZONE).toInstant().toEpochMilli() }.getOrNull()
}

internal fun parseHumanSize(text: String): Long {
    val m = SIZE_REGEX.find(text) ?: return 0L
    val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
    val unit = m.groupValues[2].uppercase(Locale.ROOT)
    val multiplier = when (unit) {
        "B" -> 1.0
        "KB", "KIB" -> 1024.0
        "MB", "MIB" -> 1024.0 * 1024.0
        "GB", "GIB" -> 1024.0 * 1024.0 * 1024.0
        "TB", "TIB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
        else -> 1.0
    }
    return (num * multiplier).toLong().coerceAtLeast(0L)
}
