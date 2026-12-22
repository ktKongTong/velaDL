package com.mgp.app.data.remote

import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.repository.SearchPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface TorrentSourceAdapter {
    val supportedType: SearchSourceType
    val supportsPagination: Boolean get() = false
    suspend fun search(query: String, source: SearchSource): List<MagnetResult>
    suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage = SearchPage(results = search(query, source), nextCursor = null)
}

private val DEFAULT_TRACKERS = listOf(
    "udp://tracker.opentrackr.org:1337/announce",
    "http://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
    "udp://tracker.openbittorrent.com:6969/announce",
    "udp://open.demonii.com:1337/announce",
    "https://tr.nyacat.pw:443/announce",
)

fun buildMagnetUri(infoHash: String, displayName: String): String {
    val cleanHash = infoHash.trim().lowercase()
    val encodedName = URLEncoder.encode(displayName, StandardCharsets.UTF_8.name())
    val trackers = DEFAULT_TRACKERS.joinToString("&") {
        "tr=${URLEncoder.encode(it, StandardCharsets.UTF_8.name())}"
    }
    return "magnet:?xt=urn:btih:$cleanHash&dn=$encodedName&$trackers"
}

private fun OkHttpClient.searchClient(): OkHttpClient =
    newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

private suspend fun OkHttpClient.awaitCallText(request: Request): String =
    suspendCancellableCoroutine { cont ->
        val call = searchClient().newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        if (cont.isActive) {
                            cont.resumeWithException(IllegalStateException("HTTP ${res.code}"))
                        }
                        return
                    }
                    try {
                        val text = res.body.string()
                        if (cont.isActive) cont.resume(text)
                    } catch (io: IOException) {
                        if (cont.isActive) cont.resumeWithException(io)
                    }
                }
            }
        })
    }

private suspend fun OkHttpClient.executeText(url: String): String {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", "mgp/1.0 (Android)")
        .build()
    return awaitCallText(request)
}

private suspend fun OkHttpClient.postJsonText(url: String, jsonBody: String): String {
    val mediaType = "application/json; charset=utf-8".toMediaType()
    val request = Request.Builder()
        .url(url)
        .post(jsonBody.toRequestBody(mediaType))
        .header("User-Agent", "mgp/1.0 (Android)")
        .build()
    return awaitCallText(request)
}

suspend fun OkHttpClient.downloadTorrentBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", "mgp/1.0 (Android)")
        .build()
    searchClient().newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            error("HTTP ${response.code}")
        }
        response.body.bytes()
    }
}

private fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonElement?.asArrayOrNull(): JsonArray? = this as? JsonArray

private fun JsonElement?.asStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.contentOrNull
}

private fun JsonElement?.asLongOrNull(): Long? =
    asStringOrNull()?.trim()?.toLongOrNull()

private fun JsonElement?.asIntOrNull(): Int? =
    asStringOrNull()?.trim()?.toIntOrNull()

private fun JsonElement?.asDoubleOrNull(): Double? =
    asStringOrNull()?.trim()?.toDoubleOrNull()

private fun Json.parseObjectOrError(raw: String): JsonObject {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{")) {
        error("节点返回非 JSON 数据（可能拦截或不可用）")
    }
    return parseToJsonElement(trimmed).asObjectOrNull()
        ?: error("节点 JSON 格式异常")
}

private fun Json.parseArrayOrError(raw: String): JsonArray {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("[")) {
        error("节点返回非 JSON 数组（可能拦截或不可用）")
    }
    return parseToJsonElement(trimmed).asArrayOrNull()
        ?: error("节点 JSON 格式异常")
}

class KnabenAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.KNABEN
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val from = (cursor?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val payload = buildJsonObject {
            put("query", query)
            put("size", PAGE_SIZE)
            put("from", from)
            put("order_by", "seeders")
            put("hide_unsafe", false)
            put("hide_xxx", false)
        }.toString()
        val raw = client.postJsonText(source.baseUrl.trim(), payload)
        return parseKnabenPage(json, raw, source, from)
    }

    internal companion object {
        const val PAGE_SIZE = 35

        fun parseKnabenResponse(json: Json, raw: String, source: SearchSource): List<MagnetResult> =
            parseKnabenPage(json, raw, source, from = 0).results

        fun parseKnabenPage(
            json: Json,
            raw: String,
            source: SearchSource,
            from: Int,
        ): SearchPage {
            val root = json.parseObjectOrError(raw)
            val hits = root["hits"].asArrayOrNull() ?: return SearchPage(emptyList(), null)
            val totalObj = root["total"].asObjectOrNull()
            val totalValue = totalObj?.get("value").asIntOrNull() ?: root["total"].asIntOrNull()

            val results = hits.mapNotNull { elem ->
                val obj = elem.asObjectOrNull() ?: return@mapNotNull null
                val title = obj["title"].asStringOrNull()?.trim().orEmpty()
                val rawHash = obj["hash"].asStringOrNull()?.trim().orEmpty()
                val rawMagnet = obj["magnetUrl"].asStringOrNull()?.trim().orEmpty()
                val normalizedHash = normalizeHashOrExtract(rawHash, rawMagnet).orEmpty()
                val magnet = when {
                    rawMagnet.startsWith("magnet:", ignoreCase = true) -> rawMagnet
                    normalizedHash.length == 40 && title.isNotBlank() -> buildMagnetUri(normalizedHash, title)
                    else -> ""
                }
                if (title.isBlank() || magnet.isBlank() || normalizedHash.isBlank()) return@mapNotNull null

                val bytes = obj["bytes"].asLongOrNull() ?: 0L
                val seeders = obj["liveSeeders"].asIntOrNull()
                    ?: obj["seeders"].asIntOrNull()
                    ?: 0
                val peers = obj["livePeers"].asIntOrNull()
                    ?: obj["peers"].asIntOrNull()
                    ?: 0
                val origin = obj["tracker"].asStringOrNull()
                    ?: obj["cachedOrigin"].asStringOrNull()
                    ?: source.name
                val category = obj["category"].asStringOrNull().orEmpty()

                MagnetResult(
                    id = "${source.id}:$normalizedHash",
                    title = title,
                    magnetUri = magnet,
                    infoHash = normalizedHash,
                    sizeBytes = bytes.coerceAtLeast(0L),
                    seeders = seeders.coerceAtLeast(0),
                    leechers = peers.coerceAtLeast(0),
                    sourceName = origin,
                    category = category,
                    sourceType = source.type,
                )
            }
            val nextOffset = from + hits.size
            val nextCursor = when {
                hits.isEmpty() -> null
                totalValue != null && nextOffset < totalValue -> nextOffset.toString()
                totalValue == null && hits.size >= PAGE_SIZE -> nextOffset.toString()
                else -> null
            }
            return SearchPage(results = results, nextCursor = nextCursor)
        }
    }
}

class TorrentsCsvAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TORRENTS_CSV
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val afterPart = cursor?.takeIf { it.isNotBlank() }?.let {
            "&after=${URLEncoder.encode(it.trim(), StandardCharsets.UTF_8.name())}"
        }.orEmpty()
        val raw = client.executeText("$base?q=$encoded&size=30$afterPart")
        return parseTorrentsCsvPage(json, raw, source)
    }

    internal companion object {
        fun parseTorrentsCsvResponse(json: Json, raw: String, source: SearchSource): List<MagnetResult> =
            parseTorrentsCsvPage(json, raw, source).results

        fun parseTorrentsCsvPage(json: Json, raw: String, source: SearchSource): SearchPage {
            val root = json.parseObjectOrError(raw)
            val torrents = root["torrents"].asArrayOrNull() ?: return SearchPage(emptyList(), null)

            val results = torrents.mapNotNull { elem ->
                val obj = elem.asObjectOrNull() ?: return@mapNotNull null
                val rawHash = obj["infohash"].asStringOrNull()?.trim().orEmpty()
                val infoHash = normalizeHashOrExtract(rawHash, "").orEmpty()
                val name = obj["name"].asStringOrNull()?.trim().orEmpty()
                if (infoHash.isBlank() || name.isBlank()) return@mapNotNull null
                val sizeBytes = obj["size_bytes"].asLongOrNull() ?: 0L
                val seeders = obj["seeders"].asIntOrNull() ?: 0
                val leechers = obj["leechers"].asIntOrNull() ?: 0
                MagnetResult(
                    id = "${source.id}:$infoHash",
                    title = name,
                    magnetUri = buildMagnetUri(infoHash, name),
                    infoHash = infoHash,
                    sizeBytes = sizeBytes.coerceAtLeast(0L),
                    seeders = seeders.coerceAtLeast(0),
                    leechers = leechers.coerceAtLeast(0),
                    sourceName = source.name,
                    sourceType = source.type,
                )
            }
            val nextCursor = if (results.isEmpty()) {
                null
            } else {
                root["next"].asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
            }
            return SearchPage(results = results, nextCursor = nextCursor)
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
        val raw = client.executeText("$base/q.php?q=$encoded")
        return parseApiBayResponse(json, raw, source)
    }

    internal companion object {
        fun parseApiBayResponse(json: Json, raw: String, source: SearchSource): List<MagnetResult> {
            val array = json.parseArrayOrError(raw)
            return array.mapNotNull { elem ->
                val obj = elem.asObjectOrNull() ?: return@mapNotNull null
                val id = obj["id"].asStringOrNull().orEmpty()
                val name = obj["name"].asStringOrNull()?.trim().orEmpty()
                val infoHash = normalizeHashOrExtract(obj["info_hash"].asStringOrNull().orEmpty(), "").orEmpty()
                if (id == "0" || name.isBlank() || infoHash.isBlank() || infoHash.all { it == '0' }) {
                    return@mapNotNull null
                }
                val size = obj["size"].asLongOrNull() ?: 0L
                val seeders = obj["seeders"].asIntOrNull() ?: 0
                val leechers = obj["leechers"].asIntOrNull() ?: 0
                MagnetResult(
                    id = "${source.id}:$infoHash",
                    title = name,
                    magnetUri = buildMagnetUri(infoHash, name),
                    infoHash = infoHash,
                    sizeBytes = size.coerceAtLeast(0L),
                    seeders = seeders.coerceAtLeast(0),
                    leechers = leechers.coerceAtLeast(0),
                    sourceName = source.name,
                    sourceType = source.type,
                )
            }
        }
    }
}

class YtsAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.YTS
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val page = (cursor?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val raw = client.executeText("$base/list_movies.json?query_term=$encoded&limit=$PAGE_SIZE&page=$page&sort_by=seeds")
        return parseYtsPage(json, raw, source, page)
    }

    internal companion object {
        const val PAGE_SIZE = 20

        fun parseYtsResponse(json: Json, raw: String, source: SearchSource): List<MagnetResult> =
            parseYtsPage(json, raw, source, page = 1).results

        fun parseYtsPage(json: Json, raw: String, source: SearchSource, page: Int): SearchPage {
            val root = json.parseObjectOrError(raw)
            val status = root["status"].asStringOrNull()
            if (status.equals("error", ignoreCase = true)) {
                val msg = root["status_message"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: "YTS 查询错误"
                error(msg)
            }
            val data = root["data"].asObjectOrNull() ?: return SearchPage(emptyList(), null)
            val movies = data["movies"].asArrayOrNull() ?: return SearchPage(emptyList(), null)
            val movieCount = data["movie_count"].asIntOrNull()
            val limit = data["limit"].asIntOrNull() ?: PAGE_SIZE
            val pageNumber = data["page_number"].asIntOrNull() ?: page

            val results = mutableListOf<MagnetResult>()
            for (movieElem in movies) {
                val movie = movieElem.asObjectOrNull() ?: continue
                val titleLong = movie["title_long"].asStringOrNull()
                    ?: movie["title"].asStringOrNull()
                    ?: continue
                val movieTitle = movie["title"].asStringOrNull()?.trim()
                    ?: movie["title_english"].asStringOrNull()?.trim()
                    ?: titleLong
                val imdbCode = movie["imdb_code"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                val movieId = movie["id"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                val year = movie["year"].asIntOrNull()?.takeIf { it in 1900..2100 }
                val rating = movie["rating"].asDoubleOrNull()?.takeIf { it > 0.0 }
                val coverUrl = movie["medium_cover_image"].asStringOrNull()?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                    ?: movie["large_cover_image"].asStringOrNull()?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                    ?: movie["small_cover_image"].asStringOrNull()?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                val summary = movie["summary"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                    ?: movie["synopsis"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                    ?: movie["description_full"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                val subjectUrl = movie["url"].asStringOrNull()?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                val mediaId = when {
                    imdbCode != null -> "yts:$imdbCode"
                    movieId != null -> "yts:$movieId"
                    else -> null
                }
                val inlineMedia = mediaId?.let {
                    MediaInfo(
                        mediaId = it,
                        title = movieTitle,
                        coverUrl = coverUrl,
                        year = year,
                        rating = rating,
                        summary = summary,
                        source = MediaSource.YTS,
                        subjectUrl = subjectUrl,
                    )
                }
                val torrents = movie["torrents"].asArrayOrNull() ?: continue
                for (torrentElem in torrents) {
                    val t = torrentElem.asObjectOrNull() ?: continue
                    val hash = normalizeHashOrExtract(t["hash"].asStringOrNull().orEmpty(), "").orEmpty()
                    if (hash.isBlank()) continue
                    val quality = t["quality"].asStringOrNull().orEmpty()
                    val type = t["type"].asStringOrNull().orEmpty()
                    val fullTitle = listOf(titleLong, quality, type)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    val sizeBytes = t["size_bytes"].asLongOrNull() ?: 0L
                    val seeds = t["seeds"].asIntOrNull() ?: 0
                    val peers = t["peers"].asIntOrNull() ?: 0
                    results += MagnetResult(
                        id = "${source.id}:$hash",
                        title = fullTitle,
                        magnetUri = buildMagnetUri(hash, fullTitle),
                        infoHash = hash,
                        sizeBytes = sizeBytes.coerceAtLeast(0L),
                        seeders = seeds.coerceAtLeast(0),
                        leechers = peers.coerceAtLeast(0),
                        sourceName = source.name,
                        qualityTag = quality,
                        sourceType = source.type,
                        inlineMedia = inlineMedia,
                    )
                }
            }
            val nextCursor = when {
                movies.isEmpty() -> null
                movieCount != null && pageNumber * limit < movieCount -> (pageNumber + 1).toString()
                movieCount == null && movies.size >= limit -> (pageNumber + 1).toString()
                else -> null
            }
            return SearchPage(results = results, nextCursor = nextCursor)
        }
    }
}

class NyaaRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.NYAA_RSS
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val page = (cursor?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val pagePart = if (page > 1) "&p=$page" else ""
        val xml = client.executeText("$base${separator}q=$encoded$pagePart")
        val results = parseRssFeed(xml, source.id, source.name, source.type)
        val nextCursor = if (results.size >= PAGE_SIZE) (page + 1).toString() else null
        return SearchPage(results = results, nextCursor = nextCursor)
    }

    private companion object {
        const val PAGE_SIZE = 75
    }
}

class MikanRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.MIKAN_RSS
    override val supportsPagination = false

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val xml = client.executeText("$base${separator}searchstr=$encoded")
        return parseRssFeed(xml, source.id, source.name, source.type)
    }
}

class AcgRipRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.ACGRIP_RSS
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val page = (cursor?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val pagePart = if (page > 1) "&page=$page" else ""
        val xml = client.executeText("$base${separator}term=$encoded$pagePart")
        val results = parseRssFeed(xml, source.id, source.name, source.type)
        val nextCursor = if (results.size >= PAGE_SIZE) (page + 1).toString() else null
        return SearchPage(results = results, nextCursor = nextCursor)
    }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

class TpbHtmlAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TPB_HTML
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val page = (cursor?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val base = source.baseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val html = client.executeText("$base/search/$encoded/$page/99/0")
        val results = parseTpbHtml(html, source.id, source.name, source.type)
        val nextCursor = if (results.size >= PAGE_SIZE) (page + 1).toString() else null
        return SearchPage(results = results, nextCursor = nextCursor)
    }

    internal companion object {
        const val PAGE_SIZE = 25
        private val ROW_REGEX = Regex(
            """<a\s+href="(magnet:\?xt=urn:btih:[^"]+)"[^>]*>.*?</a>.*?<td\s+align="right">([^<]+)</td>\s*<td\s+align="right">(\d+)</td>\s*<td\s+align="right">(\d+)</td>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )

        fun parseTpbHtml(
            html: String,
            sourceId: String,
            sourceName: String,
            sourceType: SearchSourceType? = null,
        ): List<MagnetResult> {
            val trimmed = html.trim()
            if (trimmed.isEmpty()) return emptyList()
            val hasMagnets = trimmed.contains("magnet:?xt=urn:btih:", ignoreCase = true)
            if (!hasMagnets && (
                    trimmed.contains("cf-browser-verification", ignoreCase = true) ||
                        trimmed.contains("Just a moment", ignoreCase = true)
                    )
            ) {
                error("节点被人机验证拦截")
            }

            return ROW_REGEX.findAll(trimmed).mapNotNull { m ->
                val magnet = m.groupValues[1].replace("&amp;", "&")
                val hash = extractInfoHash(magnet) ?: return@mapNotNull null
                val title = extractMagnetDisplayName(magnet)?.takeIf { it.isNotBlank() } ?: hash
                val sizeText = m.groupValues[2].replace("&nbsp;", " ").trim()
                val seeders = m.groupValues[3].toIntOrNull() ?: 0
                val leechers = m.groupValues[4].toIntOrNull() ?: 0
                MagnetResult(
                    id = "$sourceId:$hash",
                    title = title,
                    magnetUri = magnet,
                    infoHash = hash,
                    sizeBytes = parseHumanSize(sizeText),
                    seeders = seeders,
                    leechers = leechers,
                    sourceName = sourceName,
                    sourceType = sourceType,
                )
            }.toList()
        }
    }
}

class TorznabRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TORZNAB_RSS
    override val supportsPagination = true

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> =
        searchPage(query, source, cursor = null).results

    override suspend fun searchPage(
        query: String,
        source: SearchSource,
        cursor: String?,
    ): SearchPage {
        val offset = (cursor?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val base = source.baseUrl.trim()
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val separator = if ('?' in base) "&" else "?"
        val keyPart = if (source.apiKey.isNotBlank()) {
            "&apikey=${URLEncoder.encode(source.apiKey.trim(), StandardCharsets.UTF_8.name())}"
        } else {
            ""
        }
        val offsetPart = if (offset > 0) "&offset=$offset" else ""
        val xml = client.executeText("$base${separator}t=search$keyPart&limit=$PAGE_SIZE$offsetPart&q=$encoded")
        val results = parseRssFeed(xml, source.id, source.name, source.type)
        val nextCursor = if (results.size >= PAGE_SIZE) (offset + PAGE_SIZE).toString() else null
        return SearchPage(results = results, nextCursor = nextCursor)
    }

    private companion object {
        const val PAGE_SIZE = 50
    }
}

internal fun parseRssFeed(
    xml: String,
    sourceId: String,
    sourceName: String,
    sourceType: SearchSourceType? = null,
): List<MagnetResult> {
    val trimmed = xml.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed.startsWith("<!doctype html", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true)
    ) {
        error("节点返回 HTML 页面而非 RSS（可能被拦截或维护中）")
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
    val itemNodes = doc.getElementsByTagName("item")
    val results = mutableListOf<MagnetResult>()

    for (i in 0 until itemNodes.length) {
        val itemEl = itemNodes.item(i) as? Element ?: continue
        var title = ""
        var link = ""
        var guid = ""
        var infoHash = ""
        var sizeText = ""
        var sizeBytes = 0L
        var seeders = 0
        var leechers = 0
        var magnetUrl = ""
        var torrentUrl = ""
        var publishedAtEpochMs: Long? = null

        val children = itemEl.childNodes
        for (j in 0 until children.length) {
            val node = children.item(j)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            when (el.tagName.lowercase()) {
                "title" -> title = el.textContent.orEmpty().trim()
                "link" -> if (link.isBlank()) link = el.textContent.orEmpty().trim()
                "guid" -> guid = el.textContent.orEmpty().trim()
                "nyaa:infohash", "infohash", "torrent:infohash", "btih" -> {
                    infoHash = el.textContent.orEmpty().trim().lowercase()
                }
                "nyaa:seeders", "seeders" -> {
                    seeders = el.textContent.orEmpty().trim().toIntOrNull() ?: seeders
                }
                "nyaa:leechers", "leechers" -> {
                    leechers = el.textContent.orEmpty().trim().toIntOrNull() ?: leechers
                }
                "nyaa:size" -> sizeText = el.textContent.orEmpty().trim()
                "pubdate" -> {
                    if (publishedAtEpochMs == null) {
                        publishedAtEpochMs = parseRssPubDateEpochMs(el.textContent.orEmpty())
                    }
                }
                "size", "torrent:contentlength", "contentlength" -> {
                    sizeBytes = el.textContent.orEmpty().trim().toLongOrNull() ?: sizeBytes
                }
                "torrent" -> {
                    // Mikan RSS wraps <contentLength> and <link> inside <torrent>
                    val sub = el.childNodes
                    for (k in 0 until sub.length) {
                        val subNode = sub.item(k)
                        if (subNode.nodeType != Node.ELEMENT_NODE) continue
                        val subEl = subNode as Element
                        when (subEl.tagName.lowercase()) {
                            "contentlength", "torrent:contentlength" -> {
                                sizeBytes = subEl.textContent.orEmpty().trim().toLongOrNull() ?: sizeBytes
                            }
                            "link" -> {
                                val subLink = subEl.textContent.orEmpty().trim()
                                if (link.isBlank()) link = subLink
                            }
                            "infohash" -> {
                                if (infoHash.isBlank()) infoHash = subEl.textContent.orEmpty().trim().lowercase()
                            }
                            "pubdate" -> {
                                parseRssPubDateEpochMs(subEl.textContent.orEmpty())?.let {
                                    publishedAtEpochMs = it
                                }
                            }
                        }
                    }
                }
                "enclosure" -> {
                    val encUrl = el.getAttribute("url").orEmpty().trim()
                    val encLen = el.getAttribute("length").trim().toLongOrNull() ?: 0L
                    val encType = el.getAttribute("type").orEmpty().lowercase()
                    when {
                        encUrl.startsWith("magnet:", ignoreCase = true) -> magnetUrl = encUrl
                        encUrl.endsWith(".torrent", ignoreCase = true) || encType.contains("bittorrent") -> {
                            torrentUrl = encUrl
                        }
                    }
                    if (encLen > 0L && sizeBytes <= 0L) sizeBytes = encLen
                }
                "media:content" -> {
                    val mediaUrl = el.getAttribute("url").orEmpty().trim()
                    val mediaLen = el.getAttribute("fileSize").trim().toLongOrNull() ?: 0L
                    if (mediaUrl.endsWith(".torrent", ignoreCase = true) && torrentUrl.isBlank()) {
                        torrentUrl = mediaUrl
                    }
                    if (mediaLen > 0L && sizeBytes <= 0L) sizeBytes = mediaLen
                }
                "torznab:attr" -> {
                    val attrName = el.getAttribute("name").orEmpty().trim().lowercase()
                    val attrVal = el.getAttribute("value").orEmpty().trim()
                    when (attrName) {
                        "seeders" -> seeders = attrVal.toIntOrNull() ?: seeders
                        "peers", "leechers" -> leechers = attrVal.toIntOrNull() ?: leechers
                        "size" -> sizeBytes = attrVal.toLongOrNull() ?: sizeBytes
                        "infohash" -> infoHash = attrVal.lowercase()
                        "magneturl" -> if (attrVal.startsWith("magnet:", ignoreCase = true)) magnetUrl = attrVal
                    }
                }
            }
        }

        if (torrentUrl.isBlank() && (link.endsWith(".torrent", ignoreCase = true) || "/download/" in link.lowercase())) {
            torrentUrl = link
        }

        val resolvedHash = normalizeHashOrExtract(infoHash, magnetUrl)
            ?: extractInfoHash(link)
            ?: extract40HexHashFromUrl(link)
            ?: extract40HexHashFromUrl(torrentUrl)
            ?: extract40HexHashFromUrl(guid)
            ?: ""

        val resolvedMagnet = when {
            magnetUrl.startsWith("magnet:", ignoreCase = true) -> magnetUrl
            link.startsWith("magnet:", ignoreCase = true) -> link
            resolvedHash.length == 40 -> buildMagnetUri(resolvedHash, title)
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
                sizeBytes = resolvedSize.coerceAtLeast(0L),
                seeders = seeders.coerceAtLeast(0),
                leechers = leechers.coerceAtLeast(0),
                sourceName = sourceName,
                torrentUrl = torrentUrl.takeIf { it.isNotBlank() },
                sourceType = sourceType,
                publishedAtEpochMs = publishedAtEpochMs,
            )
        }
    }

    return results
}

private fun normalizeHashOrExtract(rawHash: String, magnetUri: String): String? {
    val candidate = rawHash.trim()
    when (candidate.length) {
        40 -> if (candidate.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return candidate.lowercase()
        }
        32 -> return base32ToHex(candidate)
    }
    return extractInfoHash(magnetUri)
}

private fun extract40HexHashFromUrl(url: String): String? {
    val match = Regex("/([a-fA-F0-9]{40})(?:$|\\?|/|\\.)").find(url) ?: return null
    return match.groupValues[1].lowercase()
}

fun extractInfoHash(magnetUri: String): String? {
    val match = Regex("xt=urn:btih:([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)
        .find(magnetUri) ?: return null
    val raw = match.groupValues[1]
    return when (raw.length) {
        40 -> if (raw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) raw.lowercase() else null
        32 -> base32ToHex(raw)
        else -> null
    }
}

fun extractMagnetDisplayName(magnetUri: String): String? {
    val match = Regex("[?&]dn=([^&]+)").find(magnetUri) ?: return null
    return runCatching {
        URLDecoder.decode(match.groupValues[1], StandardCharsets.UTF_8.name())
    }.getOrNull()
}

private fun base32ToHex(base32: String): String? {
    if (base32.length != 32) return null
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    var buffer = 0
    var bitsLeft = 0
    val out = StringBuilder(40)
    for (ch in base32.uppercase()) {
        val value = alphabet.indexOf(ch)
        if (value < 0) return null
        buffer = (buffer shl 5) or value
        bitsLeft += 5
        if (bitsLeft >= 8) {
            bitsLeft -= 8
            out.append("%02x".format((buffer shr bitsLeft) and 0xFF))
        }
    }
    return if (out.length == 40) out.toString() else null
}

private val MIKAN_ZONE_ID = ZoneId.of("Asia/Shanghai")

internal fun parseRssPubDateEpochMs(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return runCatching {
        OffsetDateTime.parse(trimmed, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
    }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .atZone(MIKAN_ZONE_ID)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
        ?: runCatching {
            ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull()
}

internal fun parseHumanSize(text: String): Long {
    val normalized = text.replace(",", "")
    val m = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B)", RegexOption.IGNORE_CASE)
        .find(normalized) ?: return 0L
    val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
    return when (m.groupValues[2].uppercase()) {
        "TIB", "TB" -> (num * 1024 * 1024 * 1024 * 1024).toLong()
        "GIB", "GB" -> (num * 1024 * 1024 * 1024).toLong()
        "MIB", "MB" -> (num * 1024 * 1024).toLong()
        "KIB", "KB" -> (num * 1024).toLong()
        else -> num.toLong()
    }
}
