package com.mgp.app.data.remote

import android.util.Log
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val METADATA_LOG_TAG = "MediaScrape"
private const val METADATA_USER_AGENT = "mgp/0.1 (Android; https://github.com/mgp-app/mgp)"
private const val DEFAULT_MIKAN_ORIGIN = "https://mikanani.me"
private const val BANGUMI_API_BASE = "https://api.bgm.tv/v0"
private const val BANGUMI_LEGACY_API_BASE = "https://api.bgm.tv"

private fun OkHttpClient.metadataClient(): OkHttpClient =
    newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

private suspend fun OkHttpClient.awaitMetadataText(request: Request): String =
    suspendCancellableCoroutine { cont ->
        val call = metadataClient().newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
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
                        val body = res.body.string()
                        if (cont.isActive) cont.resume(body)
                    } catch (io: IOException) {
                        if (cont.isActive) cont.resumeWithException(io)
                    }
                }
            }
        })
    }

/**
 * Resolves metadata from Mikan's HTML pages.
 *
 * Important: Mikan's `bangumiId` (`/Home/Bangumi/{id}`) is NOT the same primary key as
 * Bangumi's `subjectId` (`bgm.tv/subject/{id}`). Always extract the explicit `bgm.tv/subject/`
 * link from the Mikan Bangumi page instead of passing Mikan's ID to the Bangumi API.
 */
data class MikanBangumiPage(
    val mikanBangumiId: String,
    val bgmSubjectId: Long?,
    val fallbackMedia: MediaInfo?,
)

class MikanMetadataClient(
    private val client: OkHttpClient,
) {
    suspend fun fetchBangumiIdByEpisodeHash(
        infoHash: String,
        mikanOrigin: String = DEFAULT_MIKAN_ORIGIN,
    ): String? {
        val cleanHash = infoHash.trim().lowercase(Locale.ROOT)
        if (!HEX_40_REGEX.matches(cleanHash)) return null
        val origin = normalizeOrigin(mikanOrigin)
        val request = Request.Builder()
            .url("$origin/Home/Episode/$cleanHash")
            .header("User-Agent", METADATA_USER_AGENT)
            .build()
        val html = client.awaitMetadataText(request)
        val bangumiId = parseBangumiIdFromEpisodeHtml(html)
        Log.d(METADATA_LOG_TAG, "mikan episode $cleanHash -> bangumiId=$bangumiId")
        return bangumiId
    }

    suspend fun fetchBangumiPage(
        mikanBangumiId: String,
        mikanOrigin: String = DEFAULT_MIKAN_ORIGIN,
    ): MikanBangumiPage? {
        val cleanId = mikanBangumiId.trim()
        if (cleanId.isEmpty() || !cleanId.all(Char::isDigit)) return null
        val origin = normalizeOrigin(mikanOrigin)
        val request = Request.Builder()
            .url("$origin/Home/Bangumi/$cleanId")
            .header("User-Agent", METADATA_USER_AGENT)
            .build()
        val html = client.awaitMetadataText(request)
        val page = parseBangumiPageHtml(html, cleanId, origin)
        Log.d(METADATA_LOG_TAG, "mikan bangumi $cleanId -> bgmId=${page.bgmSubjectId}, fallback=${page.fallbackMedia?.title}, cover=${page.fallbackMedia?.coverUrl}")
        return page
    }

    companion object {
        private val HEX_40_REGEX = Regex("""^[0-9a-f]{40}$""")
        private val BANGUMI_HREF_REGEX = Regex(
            """href=["'](?:https?://[^"']*)?/Home/Bangumi/(\d+)(?:[?#][^"']*)?["']""",
            RegexOption.IGNORE_CASE,
        )
        private val BGM_SUBJECT_REGEX = Regex(
            """(?:bgm\.tv|bangumi\.tv|chii\.in)/subject/(\d+)""",
            RegexOption.IGNORE_CASE,
        )
        private val BANGUMI_TITLE_REGEX = Regex(
            """<p[^>]*class=["'][^"']*bangumi-title[^"']*["'][^>]*>(.*?)</p>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val BANGUMI_POSTER_BG_REGEX = Regex(
            """class=["'][^"']*bangumi-poster[^"']*["'][^>]*style=["'][^"']*url\(['"]?([^'")]+)['"]?\)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val BANGUMI_POSTER_IMG_REGEX = Regex(
            """class=["'][^"']*bangumi-poster[^"']*["'][^>]*>\s*<img[^>]*src=["']([^"']+)["']""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

        fun normalizeOrigin(urlOrOrigin: String): String {
            val parsed = urlOrOrigin.trim().toHttpUrlOrNull() ?: return DEFAULT_MIKAN_ORIGIN
            return "${parsed.scheme}://${parsed.host}" +
                if ((parsed.scheme == "https" && parsed.port != 443) || (parsed.scheme == "http" && parsed.port != 80)) {
                    ":${parsed.port}"
                } else {
                    ""
                }
        }

        internal fun parseBangumiIdFromEpisodeHtml(html: String): String? =
            BANGUMI_HREF_REGEX.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

        internal fun parseBangumiPageHtml(
            html: String,
            mikanBangumiId: String,
            origin: String = DEFAULT_MIKAN_ORIGIN,
        ): MikanBangumiPage {
            val bgmSubjectId = BGM_SUBJECT_REGEX.find(html)?.groupValues?.get(1)?.toLongOrNull()
            val rawTitle = BANGUMI_TITLE_REGEX.find(html)?.groupValues?.get(1)
                ?.replace(HTML_TAG_REGEX, "")
                ?.let(::decodeHtmlEntities)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val rawCover = BANGUMI_POSTER_BG_REGEX.find(html)?.groupValues?.get(1)
                ?: BANGUMI_POSTER_IMG_REGEX.find(html)?.groupValues?.get(1)
            val coverUrl = resolveMikanUrl(rawCover, origin)
            val fallbackMedia = rawTitle?.let { title ->
                MediaInfo(
                    mediaId = "mikan:$mikanBangumiId",
                    title = title,
                    coverUrl = coverUrl,
                    source = MediaSource.MIKAN,
                    subjectUrl = "$origin/Home/Bangumi/$mikanBangumiId",
                )
            }
            return MikanBangumiPage(
                mikanBangumiId = mikanBangumiId,
                bgmSubjectId = bgmSubjectId,
                fallbackMedia = fallbackMedia,
            )
        }

        private fun resolveMikanUrl(raw: String?, origin: String): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed.replaceFirst("http://", "https://", ignoreCase = true)
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("/") -> "$origin$trimmed"
                else -> "$origin/$trimmed"
            }
        }

        private val NUMERIC_HEX_ENTITY_REGEX = Regex("""&#x([0-9A-Fa-f]+);""")
        private val NUMERIC_DEC_ENTITY_REGEX = Regex("""&#(\d+);""")

        private fun decodeHtmlEntities(text: String): String {
            var out = text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
            out = NUMERIC_HEX_ENTITY_REGEX.replace(out) { m ->
                m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            }
            out = NUMERIC_DEC_ENTITY_REGEX.replace(out) { m ->
                m.groupValues[1].toIntOrNull(10)?.let { String(Character.toChars(it)) } ?: m.value
            }
            return out
        }
    }
}

class BangumiApiClient(
    private val client: OkHttpClient,
    private val json: Json,
) {
    suspend fun fetchSubjectById(subjectId: Long): MediaInfo? {
        if (subjectId <= 0L) return null
        val request = Request.Builder()
            .url("$BANGUMI_API_BASE/subjects/$subjectId")
            .header("User-Agent", METADATA_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val raw = client.awaitMetadataText(request)
        return parseSubjectJson(json, raw)
    }

    suspend fun searchAnimeSubject(keyword: String, season: Int? = null): MediaInfo? {
        val cleanKeyword = keyword.trim()
        if (cleanKeyword.length < 2) return null

        val queriesToTry = buildList {
            if (season != null && season >= 2) {
                add("$cleanKeyword 第${toChineseSeasonNumber(season)}季")
            }
            add(cleanKeyword)
        }

        for (queryKeyword in queriesToTry) {
            // Primary: legacy GET search endpoint is consistently fast (<1s) and rarely times out,
            // unlike POST /v0/search/subjects which can stall >15s on popular titles.
            val legacyMatch = try {
                searchAnimeLegacy(queryKeyword, cleanKeyword, season)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(METADATA_LOG_TAG, "bgm legacy GET failed for '$queryKeyword' (season=$season): ${t::class.simpleName}: ${t.message}")
                null
            }
            Log.d(METADATA_LOG_TAG, "bgm legacy GET '$queryKeyword' (base='$cleanKeyword', season=$season) -> id=${legacyMatch?.mediaId}, title=${legacyMatch?.title}, cover=${legacyMatch?.coverUrl}")
            if (legacyMatch != null) {
                val numericId = legacyMatch.mediaId.removePrefix("bgm:").toLongOrNull()
                if (numericId != null && (legacyMatch.rating == null || legacyMatch.year == null)) {
                    val enriched = try {
                        fetchSubjectById(numericId)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.w(METADATA_LOG_TAG, "bgm v0 subject/$numericId failed: ${t::class.simpleName}: ${t.message}")
                        null
                    }
                    if (enriched != null) {
                        Log.d(METADATA_LOG_TAG, "bgm v0 subject/$numericId -> year=${enriched.year}, rating=${enriched.rating}, cover=${enriched.coverUrl}")
                        return enriched
                    }
                }
                return legacyMatch
            }
        }

        // Fallback: v0 POST search endpoint.
        val fallbackQuery = queriesToTry.first()
        val payload = buildJsonObject {
            put("keyword", fallbackQuery)
            put("sort", "match")
            putJsonObject("filter") {
                putJsonArray("type") {
                    add(JsonPrimitive(2)) // Anime
                }
            }
        }.toString()
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val request = Request.Builder()
            .url("$BANGUMI_API_BASE/search/subjects?limit=5")
            .post(payload.toRequestBody(mediaType))
            .header("User-Agent", METADATA_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val raw = client.awaitMetadataText(request)
        return parseSearchResponse(json, raw, cleanKeyword, season)
    }

    private suspend fun searchAnimeLegacy(
        queryKeyword: String,
        baseKeyword: String,
        season: Int?,
    ): MediaInfo? {
        val encoded = URLEncoder.encode(queryKeyword, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val request = Request.Builder()
            .url("$BANGUMI_LEGACY_API_BASE/search/subject/$encoded?type=2&responseGroup=medium&max_results=5")
            .header("User-Agent", METADATA_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val raw = client.awaitMetadataText(request)
        return parseLegacySearchResponse(json, raw, baseKeyword, season)
    }

    internal companion object {
        private val KEY_STRIP_REGEX = Regex("""[\s\-_.:：·・,，!！?？'"“”‘’/\\|()\[\]{}（）【】]+""")
        private val CANDIDATE_CN_SEASON_REGEX = Regex("""第\s*([0-9一二三四五六七八九十]+)\s*[季期]""")
        private val CANDIDATE_EN_SEASON_REGEX = Regex("""\b(\d{1,2})(?:st|nd|rd|th)\s+Season\b|\bS(\d{1,2})\b|\bSeason\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
        private val CANDIDATE_SPINOFF_REGEX = Regex("""[～~]|剧场版|总集篇|OVA|OAD|SP|特别篇|魔法""")

        private fun toChineseSeasonNumber(n: Int): String = when (n) {
            1 -> "一"
            2 -> "二"
            3 -> "三"
            4 -> "四"
            5 -> "五"
            6 -> "六"
            7 -> "七"
            8 -> "八"
            9 -> "九"
            10 -> "十"
            else -> n.toString()
        }

        private fun parseChineseSeason(raw: String): Int? =
            raw.toIntOrNull() ?: when (raw.trim()) {
                "一" -> 1
                "二", "两" -> 2
                "三" -> 3
                "四" -> 4
                "五" -> 5
                "六" -> 6
                "七" -> 7
                "八" -> 8
                "九" -> 9
                "十" -> 10
                else -> null
            }

        private fun detectCandidateSeason(candidate: MediaInfo): Int {
            val combined = listOfNotNull(candidate.title, candidate.originalTitle).joinToString(" ")
            CANDIDATE_CN_SEASON_REGEX.find(combined)?.groupValues?.get(1)?.let { raw ->
                parseChineseSeason(raw)?.let { return it }
            }
            CANDIDATE_EN_SEASON_REGEX.find(combined)?.let { m ->
                val num = m.groupValues[1].ifBlank { m.groupValues[2] }.ifBlank { m.groupValues[3] }
                num.toIntOrNull()?.let { return it }
            }
            return 1
        }

        fun parseSubjectJson(json: Json, raw: String): MediaInfo? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val obj = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            return obj.toMediaInfo()
        }

        fun parseSearchResponse(
            json: Json,
            raw: String,
            keyword: String,
            season: Int? = null,
        ): MediaInfo? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            val data = root["data"] as? JsonArray ?: return null
            val candidates = data.mapNotNull { (it as? JsonObject)?.toMediaInfo() }
            return pickBestMatch(candidates, keyword, season)
        }

        fun parseLegacySearchResponse(
            json: Json,
            raw: String,
            keyword: String,
            season: Int? = null,
        ): MediaInfo? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            val list = root["list"] as? JsonArray ?: return null
            val candidates = list.mapNotNull { (it as? JsonObject)?.toLegacyMediaInfo() }
            return pickBestMatch(candidates, keyword, season)
        }

        private fun pickBestMatch(
            candidates: List<MediaInfo>,
            keyword: String,
            season: Int?,
        ): MediaInfo? {
            if (candidates.isEmpty()) return null
            val normQuery = normalizeForMatch(keyword)
            if (normQuery.isEmpty()) return null

            val scored = candidates.mapNotNull { candidate ->
                val score = computeMatchScore(normQuery, candidate, season)
                if (score > 0) candidate to score else null
            }
            return scored.maxByOrNull { it.second }?.first
        }

        private fun computeMatchScore(
            normQuery: String,
            candidate: MediaInfo,
            season: Int?,
        ): Int {
            val titles = listOfNotNull(candidate.title, candidate.originalTitle)
                .map(::normalizeForMatch)
                .filter { it.isNotEmpty() }
            if (titles.isEmpty()) return 0

            val baseScore = when {
                titles.any { it == normQuery } -> 100
                else -> {
                    val bestContains = titles.maxOfOrNull { t ->
                        when {
                            normQuery.length >= 2 && (t.contains(normQuery) || normQuery.contains(t)) -> {
                                val shorter = minOf(t.length, normQuery.length).toDouble()
                                val longer = maxOf(t.length, normQuery.length).toDouble()
                                val ratio = shorter / longer
                                if (ratio >= 0.35) (50 + (ratio * 40).toInt()) else 0
                            }
                            else -> 0
                        }
                    } ?: 0
                    if (bestContains > 0) {
                        bestContains
                    } else {
                        val queryChars = normQuery.toSet()
                        val maxOverlap = titles.maxOfOrNull { t ->
                            val tChars = t.toSet()
                            val inter = queryChars.intersect(tChars).size.toDouble()
                            val union = queryChars.union(tChars).size.toDouble()
                            if (union == 0.0) 0.0 else inter / union
                        } ?: 0.0
                        if (maxOverlap >= 0.65) (maxOverlap * 40).toInt() else 0
                    }
                }
            }
            if (baseScore <= 0) return 0

            val candidateSeason = detectCandidateSeason(candidate)
            val isSpinoff = CANDIDATE_SPINOFF_REGEX.containsMatchIn(candidate.title) ||
                candidate.originalTitle?.let { CANDIDATE_SPINOFF_REGEX.containsMatchIn(it) } == true

            val seasonAdjustment = when {
                season != null && season >= 2 -> {
                    when {
                        candidateSeason == season -> 30
                        else -> -60
                    }
                }
                // Season 1 or unspecified: strongly prefer main Season 1 entry over sequels/spinoffs.
                else -> {
                    when {
                        candidateSeason >= 2 -> -50
                        isSpinoff -> -20
                        else -> 15
                    }
                }
            }
            return baseScore + seasonAdjustment
        }

        private fun normalizeForMatch(raw: String): String =
            raw.lowercase(Locale.ROOT).replace(KEY_STRIP_REGEX, "")

        private fun JsonObject.toMediaInfo(): MediaInfo? {
            val id = this["id"].asLongOrNull() ?: return null
            val name = this["name"].asStringOrNull()?.trim().orEmpty()
            val nameCn = this["name_cn"].asStringOrNull()?.trim().orEmpty()
            val displayTitle = nameCn.ifBlank { name }
            if (displayTitle.isBlank()) return null

            val originalTitle = name.takeIf { it.isNotBlank() && it != displayTitle }
            val images = this["images"] as? JsonObject
            val coverUrl = upgradeToHttps(
                images?.get("common").asStringOrNull()
                    ?: images?.get("large").asStringOrNull()
                    ?: images?.get("medium").asStringOrNull(),
            )
            val dateStr = this["date"].asStringOrNull()?.trim().orEmpty()
            val year = dateStr.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }
            val ratingObj = this["rating"] as? JsonObject
            val score = ratingObj?.get("score").asDoubleOrNull()?.takeIf { it > 0.0 }
            val summary = this["summary"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
            val totalEps = this["total_episodes"].asIntOrNull()?.takeIf { it > 0 }
                ?: this["eps"].asIntOrNull()?.takeIf { it > 0 }

            return MediaInfo(
                mediaId = "bgm:$id",
                title = displayTitle,
                originalTitle = originalTitle,
                coverUrl = coverUrl,
                year = year,
                rating = score,
                summary = summary,
                source = MediaSource.BANGUMI,
                subjectUrl = "https://bgm.tv/subject/$id",
                totalEpisodes = totalEps,
            )
        }

        private fun JsonObject.toLegacyMediaInfo(): MediaInfo? {
            val id = this["id"].asLongOrNull() ?: return null
            val name = this["name"].asStringOrNull()?.trim().orEmpty()
            val nameCn = this["name_cn"].asStringOrNull()?.trim().orEmpty()
            val displayTitle = nameCn.ifBlank { name }
            if (displayTitle.isBlank()) return null

            val originalTitle = name.takeIf { it.isNotBlank() && it != displayTitle }
            val images = this["images"] as? JsonObject
            // Legacy endpoint returns http://lain.bgm.tv/...; upgrade to https:// for Android network policy.
            // Prefer `common` (~10-40 KB) over `large` (~800 KB) for fast, reliable thumbnail loading.
            val coverUrl = upgradeToHttps(
                images?.get("common").asStringOrNull()
                    ?: images?.get("medium").asStringOrNull()
                    ?: images?.get("large").asStringOrNull(),
            )
            val airDate = this["air_date"].asStringOrNull()?.trim().orEmpty()
            val year = airDate.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }
            val summary = this["summary"].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
            val totalEps = this["eps_count"].asIntOrNull()?.takeIf { it > 0 }
                ?: this["eps"].asIntOrNull()?.takeIf { it > 0 }

            return MediaInfo(
                mediaId = "bgm:$id",
                title = displayTitle,
                originalTitle = originalTitle,
                coverUrl = coverUrl,
                year = year,
                summary = summary,
                source = MediaSource.BANGUMI,
                subjectUrl = "https://bgm.tv/subject/$id",
                totalEpisodes = totalEps,
            )
        }

        private fun upgradeToHttps(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed.replaceFirst("http://", "https://", ignoreCase = true)
                trimmed.startsWith("//") -> "https:$trimmed"
                else -> null
            }
        }

        private fun kotlinx.serialization.json.JsonElement?.asStringOrNull(): String? {
            val p = this as? JsonPrimitive ?: return null
            if (p is JsonNull) return null
            return p.contentOrNull
        }

        private fun kotlinx.serialization.json.JsonElement?.asLongOrNull(): Long? =
            asStringOrNull()?.trim()?.toLongOrNull()

        private fun kotlinx.serialization.json.JsonElement?.asIntOrNull(): Int? =
            asStringOrNull()?.trim()?.toIntOrNull()

        private fun kotlinx.serialization.json.JsonElement?.asDoubleOrNull(): Double? =
            asStringOrNull()?.trim()?.toDoubleOrNull()
    }
}
