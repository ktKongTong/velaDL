package com.mgp.app.data.remote

import android.util.Xml
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

interface TorrentSourceAdapter {
    val supportedType: SearchSourceType
    suspend fun search(query: String, source: SearchSource): List<MagnetResult>
}

private val DEFAULT_TRACKERS = listOf(
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
    "udp://tracker.openbittorrent.com:6969/announce",
)

fun buildMagnetUri(infoHash: String, displayName: String): String {
    val cleanHash = infoHash.trim().lowercase()
    val encodedName = URLEncoder.encode(displayName, StandardCharsets.UTF_8.name())
    val trackers = DEFAULT_TRACKERS.joinToString("&") {
        "tr=${URLEncoder.encode(it, StandardCharsets.UTF_8.name())}"
    }
    return "magnet:?xt=urn:btih:$cleanHash&dn=$encodedName&$trackers"
}

private suspend fun OkHttpClient.executeText(url: String): String = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", "mgp/1.0 (Android)")
        .build()
    newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            error("HTTP ${response.code}")
        }
        response.body.string()
    }
}

private suspend fun OkHttpClient.postJsonText(url: String, jsonBody: String): String = withContext(Dispatchers.IO) {
    val mediaType = "application/json; charset=utf-8".toMediaType()
    val request = Request.Builder()
        .url(url)
        .post(jsonBody.toRequestBody(mediaType))
        .header("User-Agent", "mgp/1.0 (Android)")
        .build()
    newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            error("HTTP ${response.code}")
        }
        response.body.string()
    }
}

suspend fun OkHttpClient.downloadTorrentBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", "mgp/1.0 (Android)")
        .build()
    newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            error("HTTP ${response.code}")
        }
        response.body.bytes()
    }
}

class KnabenAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.KNABEN

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val payload = buildJsonObject {
            put("query", query)
            put("size", 35)
            put("order_by", "seeders")
            put("hide_unsafe", false)
            put("hide_xxx", false)
        }.toString()
        val raw = client.postJsonText(source.baseUrl.trim(), payload)
        val root = json.parseToJsonElement(raw).jsonObject
        val hits = root["hits"]?.jsonArray ?: return emptyList()

        return hits.mapNotNull { elem ->
            val obj = elem.jsonObject
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val hash = obj["hash"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val magnet = obj["magnetUrl"]?.jsonPrimitive?.contentOrNull
                ?: if (hash.length >= 32) buildMagnetUri(hash, title) else ""
            val resolvedHash = hash.ifBlank { extractInfoHash(magnet).orEmpty() }
            if (title.isBlank() || magnet.isBlank() || resolvedHash.isBlank()) return@mapNotNull null

            val bytes = obj["bytes"]?.jsonPrimitive?.longOrNull ?: 0L
            val seeders = obj["liveSeeders"]?.jsonPrimitive?.intOrNull
                ?: obj["seeders"]?.jsonPrimitive?.intOrNull
                ?: 0
            val peers = obj["livePeers"]?.jsonPrimitive?.intOrNull
                ?: obj["peers"]?.jsonPrimitive?.intOrNull
                ?: 0
            val origin = obj["tracker"]?.jsonPrimitive?.contentOrNull
                ?: obj["cachedOrigin"]?.jsonPrimitive?.contentOrNull
                ?: source.name
            val category = obj["category"]?.jsonPrimitive?.contentOrNull.orEmpty()

            MagnetResult(
                id = "${source.id}:$resolvedHash",
                title = title,
                magnetUri = magnet,
                infoHash = resolvedHash,
                sizeBytes = bytes,
                seeders = seeders,
                leechers = peers,
                sourceName = origin,
                category = category,
            )
        }
    }
}

class TorrentsCsvAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TORRENTS_CSV

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val raw = client.executeText("$base?q=$encoded&size=30")
        val root = json.parseToJsonElement(raw).jsonObject
        val torrents = root["torrents"]?.jsonArray ?: return emptyList()

        return torrents.mapNotNull { elem ->
            val obj = elem.jsonObject
            val infoHash = obj["infohash"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (infoHash.length < 32 || name.isBlank()) return@mapNotNull null
            val sizeBytes = obj["size_bytes"]?.jsonPrimitive?.longOrNull ?: 0L
            val seeders = obj["seeders"]?.jsonPrimitive?.intOrNull ?: 0
            val leechers = obj["leechers"]?.jsonPrimitive?.intOrNull ?: 0
            MagnetResult(
                id = "${source.id}:$infoHash",
                title = name,
                magnetUri = buildMagnetUri(infoHash, name),
                infoHash = infoHash,
                sizeBytes = sizeBytes,
                seeders = seeders,
                leechers = leechers,
                sourceName = source.name,
            )
        }
    }
}

class ApiBayAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.APIBAY

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val raw = client.executeText("$base/q.php?q=$encoded").trim()
        if (!raw.startsWith("[")) {
            error("节点拦截或不可用")
        }
        val array = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()

        return array.mapNotNull { elem ->
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val infoHash = obj["info_hash"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            if (id == "0" || name.isBlank() || infoHash.length < 32 || infoHash.all { it == '0' }) {
                return@mapNotNull null
            }
            val size = obj["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            val seeders = obj["seeders"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            val leechers = obj["leechers"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            MagnetResult(
                id = "${source.id}:$infoHash",
                title = name,
                magnetUri = buildMagnetUri(infoHash, name),
                infoHash = infoHash,
                sizeBytes = size,
                seeders = seeders,
                leechers = leechers,
                sourceName = source.name,
            )
        }
    }
}

class YtsAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.YTS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val raw = client.executeText("$base/list_movies.json?query_term=$encoded&limit=20&sort_by=seeds").trim()
        if (!raw.startsWith("{")) {
            error("节点拦截或不可用")
        }
        val root = json.parseToJsonElement(raw).jsonObject
        val data = root["data"] as? JsonObject ?: return emptyList()
        val movies = data["movies"]?.jsonArray ?: return emptyList()

        val results = mutableListOf<MagnetResult>()
        for (movieElem in movies) {
            val movie = movieElem.jsonObject
            val titleLong = movie["title_long"]?.jsonPrimitive?.contentOrNull
                ?: movie["title"]?.jsonPrimitive?.contentOrNull
                ?: continue
            val torrents = movie["torrents"]?.jsonArray ?: continue
            for (torrentElem in torrents) {
                val t = torrentElem.jsonObject
                val hash = t["hash"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                if (hash.length < 32) continue
                val quality = t["quality"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val type = t["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val fullTitle = listOf(titleLong, quality, type)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                val sizeBytes = t["size_bytes"]?.jsonPrimitive?.longOrNull ?: 0L
                val seeds = t["seeds"]?.jsonPrimitive?.intOrNull ?: 0
                val peers = t["peers"]?.jsonPrimitive?.intOrNull ?: 0
                results += MagnetResult(
                    id = "${source.id}:$hash",
                    title = fullTitle,
                    magnetUri = buildMagnetUri(hash, fullTitle),
                    infoHash = hash,
                    sizeBytes = sizeBytes,
                    seeders = seeds,
                    leechers = peers,
                    sourceName = source.name,
                    qualityTag = quality,
                )
            }
        }
        return results
    }
}

class NyaaRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.NYAA_RSS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val xml = client.executeText("$base${separator}q=$encoded")
        return parseRssFeed(xml, source.id, source.name)
    }
}

class MikanRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.MIKAN_RSS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val xml = client.executeText("$base${separator}searchstr=$encoded")
        return parseRssFeed(xml, source.id, source.name)
    }
}

class AcgRipRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.ACGRIP_RSS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val xml = client.executeText("$base${separator}term=$encoded")
        return parseRssFeed(xml, source.id, source.name)
    }
}

class TpbHtmlAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TPB_HTML

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val html = client.executeText("$base/search/$encoded/1/99/0")
        val rowRegex = Regex(
            """<a\s+href="(magnet:\?xt=urn:btih:[^"]+)"[^>]*>.*?</a>.*?<td\s+align="right">([^<]+)</td>\s*<td\s+align="right">(\d+)</td>\s*<td\s+align="right">(\d+)</td>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        return rowRegex.findAll(html).mapNotNull { m ->
            val magnet = m.groupValues[1].replace("&amp;", "&")
            val hash = extractInfoHash(magnet) ?: return@mapNotNull null
            val title = extractMagnetDisplayName(magnet)?.takeIf { it.isNotBlank() } ?: hash
            val sizeText = m.groupValues[2].replace("&nbsp;", " ").trim()
            val seeders = m.groupValues[3].toIntOrNull() ?: 0
            val leechers = m.groupValues[4].toIntOrNull() ?: 0
            MagnetResult(
                id = "${source.id}:$hash",
                title = title,
                magnetUri = magnet,
                infoHash = hash,
                sizeBytes = parseHumanSize(sizeText),
                seeders = seeders,
                leechers = leechers,
                sourceName = source.name,
            )
        }.toList()
    }
}

class TorznabRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TORZNAB_RSS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val keyPart = if (source.apiKey.isNotBlank()) {
            "&apikey=${URLEncoder.encode(source.apiKey.trim(), StandardCharsets.UTF_8.name())}"
        } else {
            ""
        }
        val xml = client.executeText("$base${separator}t=search$keyPart&q=$encoded")
        return parseRssFeed(xml, source.id, source.name)
    }
}

internal fun parseRssFeed(xml: String, sourceId: String, sourceName: String): List<MagnetResult> {
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(StringReader(xml))
    }
    val results = mutableListOf<MagnetResult>()
    var inItem = false
    var title = ""
    var link = ""
    var infoHash = ""
    var sizeText = ""
    var sizeBytes = 0L
    var seeders = 0
    var leechers = 0
    var magnetUrl = ""
    var torrentUrl = ""

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> {
                val tag = parser.name.lowercase()
                if (tag == "item") {
                    inItem = true
                    title = ""
                    link = ""
                    infoHash = ""
                    sizeText = ""
                    sizeBytes = 0L
                    seeders = 0
                    leechers = 0
                    magnetUrl = ""
                    torrentUrl = ""
                } else if (inItem) {
                    when {
                        tag == "title" -> title = parser.nextText().trim()
                        tag == "link" -> link = parser.nextText().trim()
                        tag == "nyaa:infohash" || tag == "infohash" -> infoHash = parser.nextText().trim().lowercase()
                        tag == "nyaa:seeders" || tag == "seeders" -> seeders = parser.nextText().trim().toIntOrNull() ?: 0
                        tag == "nyaa:leechers" || tag == "leechers" -> leechers = parser.nextText().trim().toIntOrNull() ?: 0
                        tag == "nyaa:size" -> sizeText = parser.nextText().trim()
                        tag == "size" || tag == "torrent:contentlength" || tag == "contentlength" -> {
                            sizeBytes = parser.nextText().trim().toLongOrNull() ?: sizeBytes
                        }
                        tag == "enclosure" -> {
                            val encUrl = parser.getAttributeValue(null, "url").orEmpty()
                            val encLen = parser.getAttributeValue(null, "length")?.toLongOrNull() ?: 0L
                            val encType = parser.getAttributeValue(null, "type").orEmpty()
                            when {
                                encUrl.startsWith("magnet:") -> magnetUrl = encUrl
                                encUrl.endsWith(".torrent", ignoreCase = true) || encType.contains("bittorrent") -> {
                                    torrentUrl = encUrl
                                }
                            }
                            if (encLen > 0L) sizeBytes = encLen
                        }
                        tag == "media:content" -> {
                            val mediaUrl = parser.getAttributeValue(null, "url").orEmpty()
                            val mediaLen = parser.getAttributeValue(null, "fileSize")?.toLongOrNull() ?: 0L
                            if (mediaUrl.endsWith(".torrent", ignoreCase = true) && torrentUrl.isBlank()) {
                                torrentUrl = mediaUrl
                            }
                            if (mediaLen > 0L && sizeBytes <= 0L) sizeBytes = mediaLen
                        }
                        tag == "torznab:attr" -> {
                            val attrName = parser.getAttributeValue(null, "name").orEmpty().lowercase()
                            val attrVal = parser.getAttributeValue(null, "value").orEmpty()
                            when (attrName) {
                                "seeders" -> seeders = attrVal.toIntOrNull() ?: seeders
                                "peers" -> leechers = attrVal.toIntOrNull() ?: leechers
                                "size" -> sizeBytes = attrVal.toLongOrNull() ?: sizeBytes
                                "infohash" -> infoHash = attrVal.lowercase()
                                "magneturl" -> if (attrVal.startsWith("magnet:")) magnetUrl = attrVal
                            }
                        }
                    }
                }
            }
            XmlPullParser.END_TAG -> {
                if (parser.name.equals("item", ignoreCase = true) && inItem) {
                    inItem = false
                    val mikanHash = extract40HexHashFromUrl(link)
                    val resolvedHash = infoHash
                        .ifBlank { extractInfoHash(magnetUrl).orEmpty() }
                        .ifBlank { mikanHash.orEmpty() }
                    val resolvedMagnet = when {
                        magnetUrl.startsWith("magnet:") -> magnetUrl
                        link.startsWith("magnet:") -> link
                        resolvedHash.length >= 32 -> buildMagnetUri(resolvedHash, title)
                        else -> ""
                    }
                    val resolvedSize = if (sizeBytes > 0L) sizeBytes else parseHumanSize(sizeText)
                    if (title.isNotBlank() && (resolvedMagnet.isNotBlank() || torrentUrl.isNotBlank())) {
                        val itemId = if (resolvedHash.isNotBlank()) {
                            "$sourceId:$resolvedHash"
                        } else {
                            "$sourceId:${torrentUrl.ifBlank { link }}"
                        }
                        results += MagnetResult(
                            id = itemId,
                            title = title,
                            magnetUri = resolvedMagnet,
                            infoHash = resolvedHash,
                            sizeBytes = resolvedSize,
                            seeders = seeders,
                            leechers = leechers,
                            sourceName = sourceName,
                            torrentUrl = torrentUrl.takeIf { it.isNotBlank() },
                        )
                    }
                }
            }
        }
        event = parser.next()
    }
    return results
}

private fun extract40HexHashFromUrl(url: String): String? {
    val match = Regex("/([a-fA-F0-9]{40})(?:$|\\?|/)").find(url) ?: return null
    return match.groupValues[1].lowercase()
}

fun extractInfoHash(magnetUri: String): String? {
    val match = Regex("xt=urn:btih:([A-Za-z0-9]{32,40})", RegexOption.IGNORE_CASE)
        .find(magnetUri) ?: return null
    val raw = match.groupValues[1]
    return if (raw.length == 40) raw.lowercase() else base32ToHex(raw)
}

fun extractMagnetDisplayName(magnetUri: String): String? {
    val match = Regex("[?&]dn=([^&]+)").find(magnetUri) ?: return null
    return runCatching {
        java.net.URLDecoder.decode(match.groupValues[1], StandardCharsets.UTF_8.name())
    }.getOrNull()
}

private fun base32ToHex(base32: String): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    var buffer = 0
    var bitsLeft = 0
    val out = StringBuilder()
    for (ch in base32.uppercase()) {
        val value = alphabet.indexOf(ch)
        if (value < 0) continue
        buffer = (buffer shl 5) or value
        bitsLeft += 5
        if (bitsLeft >= 8) {
            bitsLeft -= 8
            out.append("%02x".format((buffer shr bitsLeft) and 0xFF))
        }
    }
    return out.toString()
}

private fun parseHumanSize(text: String): Long {
    val m = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B)", RegexOption.IGNORE_CASE)
        .find(text) ?: return 0L
    val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
    return when (m.groupValues[2].uppercase()) {
        "TIB", "TB" -> (num * 1024 * 1024 * 1024 * 1024).toLong()
        "GIB", "GB" -> (num * 1024 * 1024 * 1024).toLong()
        "MIB", "MB" -> (num * 1024 * 1024).toLong()
        "KIB", "KB" -> (num * 1024).toLong()
        else -> num.toLong()
    }
}
