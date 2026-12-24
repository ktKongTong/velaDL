package com.mgp.app.data.remote.metadata

import com.mgp.app.data.media.MetadataLookupContext
import com.mgp.app.data.media.MetadataLookupResult
import com.mgp.app.data.media.MetadataProvider
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * TMDB metadata client (v3 REST API).
 *
 * Supports official endpoint `https://api.themoviedb.org/3` with an API key (`api_key`) or
 * v4 read access token (`Authorization: Bearer ...` when the token starts with `eyJ`),
 * plus user-hosted reverse proxy base URLs.
 */
interface TmdbHttpApi {
    @retrofit2.http.Headers("Accept: application/json")
    @retrofit2.http.GET
    suspend fun get(
        @retrofit2.http.Url url: String,
        @retrofit2.http.Header("Authorization") authorization: String? = null,
    ): String
}

class TmdbMetadataClient(
    private val http: TmdbHttpApi,
    private val json: Json,
) {
    suspend fun probe(baseUrl: String, apiKey: String): String {
        val origin = normalizeOrigin(baseUrl)
            ?: throw IllegalArgumentException("无效的 TMDB 接口地址")
        val raw = fetchJson("$origin/configuration", apiKey)
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: throw IllegalStateException("TMDB 返回非 JSON 数据（请检查 API Key 或反代地址）")
        obj["status_code"]?.let {
            throw IllegalStateException(obj["status_message"]?.jsonPrimitive?.content ?: "TMDB 鉴权失败")
        }
        val ok = obj["images"] is JsonObject || obj["change_keys"] is JsonArray
        if (!ok) throw IllegalStateException("TMDB 返回数据不完整")
        return "TMDB 连接成功"
    }

    suspend fun searchVideo(
        keyword: String,
        year: Int? = null,
        season: Int? = null,
        baseUrl: String,
        apiKey: String,
    ): MediaInfo? {
        val clean = keyword.trim()
        if (clean.length < 2) return null
        val origin = normalizeOrigin(baseUrl) ?: return null
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name()).replace("+", "%20")

        val queries = mutableListOf<String>()
        val preferTv = season != null
        if (preferTv) {
            if (year != null) queries.add("$origin/search/tv?query=$encoded&language=zh-CN&first_air_date_year=$year")
            queries.add("$origin/search/tv?query=$encoded&language=zh-CN")
            if (year != null) queries.add("$origin/search/movie?query=$encoded&language=zh-CN&primary_release_year=$year")
            queries.add("$origin/search/movie?query=$encoded&language=zh-CN")
        } else {
            if (year != null) queries.add("$origin/search/movie?query=$encoded&language=zh-CN&primary_release_year=$year")
            queries.add("$origin/search/movie?query=$encoded&language=zh-CN")
            if (year != null) queries.add("$origin/search/tv?query=$encoded&language=zh-CN&first_air_date_year=$year")
            queries.add("$origin/search/tv?query=$encoded&language=zh-CN")
        }

        for (u in queries) {
            val raw = fetchJson(u, apiKey)
            val isTv = u.contains("/search/tv")
            val hit = parseSearchResults(json, raw, clean, year, isTv) ?: continue
            val mediaId = hit["id"]?.jsonPrimitive?.contentOrNullInt() ?: continue
            val kind = if (isTv) "tv" else "movie"
            // Enrich with detail endpoint for episode count and higher quality overview when available.
            val detailMedia = runCatching {
                val detailRaw = fetchJson("$origin/$kind/$mediaId?language=zh-CN", apiKey)
                parseDetail(json, detailRaw, kind)
            }.getOrNull()
            return detailMedia ?: parseSummaryFromSearchObj(hit, isTv)
        }
        return null
    }

    private suspend fun fetchJson(baseWithPath: String, apiKey: String): String {
        val cleanKey = apiKey.trim()
        val isBearerToken = cleanKey.startsWith("eyJ", ignoreCase = true)
        val finalUrl: String
        val authHeader: String?
        if (cleanKey.isEmpty()) {
            finalUrl = baseWithPath
            authHeader = null
        } else if (isBearerToken) {
            finalUrl = appendQuery(baseWithPath, "language", "zh-CN").removeDuplicateLanguage()
            authHeader = "Bearer $cleanKey"
        } else {
            finalUrl = appendQuery(baseWithPath, "api_key", URLEncoder.encode(cleanKey, StandardCharsets.UTF_8.name()))
            authHeader = null
        }
        return metadataCall { http.get(finalUrl, authHeader) }
    }

    private fun appendQuery(url: String, key: String, value: String): String {
        val sep = if (url.contains('?')) '&' else '?'
        return "$url$sep$key=$value"
    }

    private fun String.removeDuplicateLanguage(): String =
        if (count { it == '?' } == 1 && contains("&language=")) replaceFirst("?language=zh-CN&", "?") else this

    internal companion object {
        private const val DEFAULT_ORIGIN = "https://api.themoviedb.org/3"
        private const val IMAGE_BASE = "https://image.tmdb.org/t/p/w500"

        internal fun normalizeOrigin(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return DEFAULT_ORIGIN
            val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val parsed = withScheme.toHttpUrlOrNull() ?: return null
            val port = if ((parsed.scheme == "https" && parsed.port == 443) ||
                (parsed.scheme == "http" && parsed.port == 80)
            ) "" else ":${parsed.port}"
            val path = parsed.encodedPath.trimEnd('/').let { if (it == "") "" else it }
            return "${parsed.scheme}://${parsed.host}$port$path"
        }

        internal fun parseSearchResults(
            json: Json,
            raw: String,
            keyword: String,
            year: Int?,
            isTv: Boolean,
        ): JsonObject? {
            val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            val results = root["results"] as? JsonArray ?: return null
            val normKey = normalizeTitle(keyword)
            val candidates = results.mapNotNull { it as? JsonObject }.filter { obj ->
                val title = (if (isTv) obj.str("name") else obj.str("title"))
                    ?: (if (isTv) obj.str("original_name") else obj.str("original_title")) ?: ""
                title.isNotBlank()
            }
            if (candidates.isEmpty()) return null

            fun score(obj: JsonObject): Int {
                val title = (if (isTv) obj.str("name") else obj.str("title")).orEmpty()
                val orig = (if (isTv) obj.str("original_name") else obj.str("original_title")).orEmpty()
                var s = 0
                if (normalizeTitle(title) == normKey || normalizeTitle(orig) == normKey) s += 100 else s += 30
                val date = (if (isTv) obj.str("first_air_date") else obj.str("release_date")).orEmpty()
                val y = date.take(4).toIntOrNull()
                if (year != null && y != null && kotlin.math.abs(y - year) <= 1) s += 40
                obj["vote_count"]?.jsonPrimitive?.contentOrNullInt()?.let { vc -> s += (vc / 50).coerceAtMost(30) }
                return s
            }
            return candidates.maxByOrNull { score(it) }
        }

        private fun normalizeTitle(s: String): String =
            s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9\\u4e00-\\u9fff]+"), "")

        private fun JsonObject.str(key: String): String? =
            runCatching { this[key]?.jsonPrimitive?.contentOrNull() }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }

        private fun kotlinx.serialization.json.JsonPrimitive.contentOrNull(): String? =
            runCatching { content }.getOrNull()

        private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullInt(): Int? =
            runCatching { jsonPrimitive.intOrNull ?: jsonPrimitive.content.toIntOrNull() }.getOrNull()

        private fun parseSummaryFromSearchObj(obj: JsonObject, isTv: Boolean): MediaInfo {
            val id = obj["id"]?.jsonPrimitive?.let { runCatching { it.intOrNull ?: it.content.toInt() }.getOrDefault(0) } ?: 0
            val title = obj.str(if (isTv) "name" else "title").orEmpty()
            val orig = obj.str(if (isTv) "original_name" else "original_title")
            val date = obj.str(if (isTv) "first_air_date" else "release_date").orEmpty()
            val poster = obj.str("poster_path")?.let { "$IMAGE_BASE$it" }
            val rating = obj["vote_average"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0.0 }
            val overview = obj.str("overview")
            return MediaInfo(
                mediaId = "tmdb:${if (isTv) "tv" else "movie"}:$id",
                title = title,
                originalTitle = orig?.takeIf { it != title },
                coverUrl = poster,
                year = date.take(4).toIntOrNull(),
                rating = rating?.let { kotlin.math.round(it * 10) / 10.0 },
                summary = overview,
                source = MediaSource.TMDB,
                subjectUrl = "https://www.themoviedb.org/${if (isTv) "tv" else "movie"}/$id",
            )
        }

        internal fun parseDetail(json: Json, raw: String, kind: String): MediaInfo? {
            val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            if (obj["status_code"] != null && obj["id"] == null) return null
            val isTv = kind == "tv"
            val base = parseSummaryFromSearchObj(obj, isTv)
            val eps = obj["number_of_episodes"]?.jsonPrimitive?.intOrNull
            val seasons = obj["number_of_seasons"]?.jsonPrimitive?.intOrNull
            val poster = obj.str("poster_path")?.let { "$IMAGE_BASE$it" } ?: base.coverUrl
            return base.copy(
                coverUrl = poster,
                summary = obj.str("overview") ?: base.summary,
                totalEpisodes = eps ?: base.totalEpisodes,
            )
        }
    }
}

class TmdbMetadataProvider(
    private val tmdbClient: TmdbMetadataClient,
) : MetadataProvider {
    override val supportedStrategies: Set<String> = setOf("video")

    override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        if (parsed.resolution == null && parsed.codec == null && parsed.year == null &&
            parsed.season == null && parsed.episode == null
        ) return null
        val key = parsed.mediaKey ?: return null
        return "tmdb:$key:y${parsed.year ?: 0}:s${parsed.season ?: 0}"
    }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext,
    ): MetadataLookupResult {
        val cfg = context.scraperConfig
        // When TMDB API key is not configured, skip with TransientError so chain falls back to IMDb without caching misses.
        if (cfg.tmdbApiKey.isBlank()) return MetadataLookupResult.TransientError
        val title = parsed.cleanTitle ?: return MetadataLookupResult.NotFound
        return try {
            val media = tmdbClient.searchVideo(
                keyword = title,
                year = parsed.year,
                season = parsed.season,
                baseUrl = cfg.tmdbBaseUrl,
                apiKey = cfg.tmdbApiKey,
            )
            if (media != null) MetadataLookupResult.Found(media) else MetadataLookupResult.NotFound
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            MetadataLookupResult.TransientError
        }
    }
}
