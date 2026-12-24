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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

private const val DEFAULT_BANGUMI_ORIGIN = "https://api.bgm.tv"


class BangumiApiClient(
    private val api: BangumiApi,
    private val json: Json,
    private val baseUrlProvider: suspend () -> String = { "https://api.bgm.tv" },
    private val tokenProvider: suspend () -> String = { "" },
) {
    private suspend fun currentBaseUrl(): String {
        val raw = baseUrlProvider().trim().trimEnd('/')
        val withScheme = if (raw.isBlank()) {
            "https://api.bgm.tv"
        } else if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            raw
        } else {
            "https://$raw"
        }
        return withScheme.trimEnd('/')
    }

    private suspend fun authHeader(): String? =
        tokenProvider().trim().takeIf { it.isNotBlank() }?.let { t ->
            if (t.startsWith("Bearer ", ignoreCase = true)) t else "Bearer $t"
        }

    suspend fun probe(baseUrl: String, token: String): String {
        val origin = normalizeScraperOrigin(baseUrl, DEFAULT_BANGUMI_ORIGIN)
        val cleanToken = token.trim()
        if (cleanToken.isNotEmpty()) {
            val bearer = if (cleanToken.startsWith("Bearer ", ignoreCase = true)) cleanToken else "Bearer $cleanToken"
            val raw = metadataCall { api.fetchMeFrom("$origin/v0/me", bearer) }
            val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: throw IllegalStateException("返回非 JSON 数据")
            obj["error"]?.let { throw IllegalStateException("Token 无效或无权限: $it") }
            val username = obj["username"]?.toString()?.trim('"').orEmpty()
            return username.ifBlank { "已认证" }
        }
        val raw = if (origin == DEFAULT_BANGUMI_ORIGIN) {
            metadataCall { api.fetchSubject(2) }
        } else {
            metadataCall { api.fetchSubjectFrom("$origin/v0/subjects/2", null) }
        }
        if (raw.isBlank() || !raw.trimStart().startsWith("{")) throw IllegalStateException("服务返回异常")
        return "Bangumi 服务可达"
    }

    suspend fun fetchSubjectById(subjectId: Long): MediaInfo? {
        if (subjectId <= 0L) return null
        val origin = currentBaseUrl()
        val auth = authHeader()
        val raw = if (origin == DEFAULT_BANGUMI_ORIGIN && auth == null) {
            metadataCall { api.fetchSubject(subjectId) }
        } else {
            metadataCall { api.fetchSubjectFrom("$origin/v0/subjects/$subjectId", auth) }
        }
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
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (legacyMatch != null) {
                val numericId = legacyMatch.mediaId.removePrefix("bgm:").toLongOrNull()
                if (numericId != null && (legacyMatch.rating == null || legacyMatch.year == null)) {
                    val enriched = try {
                        fetchSubjectById(numericId)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                    if (enriched != null) return enriched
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
        val origin = currentBaseUrl()
        val auth = authHeader()
        val raw = if (origin == DEFAULT_BANGUMI_ORIGIN && auth == null) {
            metadataCall { api.searchSubjects(limit = 5, payload = payload) }
        } else {
            metadataCall { api.searchSubjectsFrom("$origin/v0/search/subjects?limit=5", auth, payload) }
        }
        return parseSearchResponse(json, raw, cleanKeyword, season)
    }

    private suspend fun searchAnimeLegacy(
        queryKeyword: String,
        baseKeyword: String,
        season: Int?,
    ): MediaInfo? {
        val encoded = URLEncoder.encode(queryKeyword, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val origin = currentBaseUrl()
        val auth = authHeader()
        val raw = if (origin == DEFAULT_BANGUMI_ORIGIN && auth == null) {
            metadataCall { api.searchLegacy(encoded) }
        } else {
            metadataCall { api.searchLegacyFrom("$origin/search/subject/$encoded?type=2&responseGroup=medium&max_results=5", auth) }
        }
        return parseLegacySearchResponse(json, raw, baseKeyword, season)
    }

    internal companion object {
        private val KEY_STRIP_REGEX = Regex("""[\s\-_.:：·・,，!！?？'"“”‘’/\\|()\[\]{}（）【】]+""")
        private val CANDIDATE_CN_SEASON_REGEX = Regex("""第\s*([0-9一二三四五六七八九十]+)\s*[季期]""")
        private val CANDIDATE_EN_SEASON_REGEX = Regex(
            """\b(\d{1,2})(?:st|nd|rd|th)\s+Season\b|\bS(\d{1,2})\b|\bSeason\s*(\d{1,2})\b""",
            RegexOption.IGNORE_CASE,
        )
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
                season != null && season >= 2 -> if (candidateSeason == season) 30 else -60
                // Season 1 or unspecified: strongly prefer main Season 1 entry over sequels/spinoffs.
                else -> when {
                    candidateSeason >= 2 -> -50
                    isSpinoff -> -20
                    else -> 15
                }
            }
            return baseScore + seasonAdjustment
        }

        private fun normalizeForMatch(raw: String): String =
            raw.lowercase(Locale.ROOT).replace(KEY_STRIP_REGEX, "")

        private fun JsonObject.toMediaInfo(): MediaInfo? {
            val id = this["id"].asJsonLongOrNull() ?: return null
            val name = this["name"].asJsonStringOrNull()?.trim().orEmpty()
            val nameCn = this["name_cn"].asJsonStringOrNull()?.trim().orEmpty()
            val displayTitle = nameCn.ifBlank { name }
            if (displayTitle.isBlank()) return null

            val originalTitle = name.takeIf { it.isNotBlank() && it != displayTitle }
            val images = this["images"] as? JsonObject
            val coverUrl = upgradeToHttps(
                images?.get("common").asJsonStringOrNull()
                    ?: images?.get("large").asJsonStringOrNull()
                    ?: images?.get("medium").asJsonStringOrNull(),
            )
            val dateStr = this["date"].asJsonStringOrNull()?.trim().orEmpty()
            val year = dateStr.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }
            val ratingObj = this["rating"] as? JsonObject
            val score = ratingObj?.get("score").asJsonDoubleOrNull()?.takeIf { it > 0.0 }
            val summary = this["summary"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
            val totalEps = this["total_episodes"].asJsonIntOrNull()?.takeIf { it > 0 }
                ?: this["eps"].asJsonIntOrNull()?.takeIf { it > 0 }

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
            val id = this["id"].asJsonLongOrNull() ?: return null
            val name = this["name"].asJsonStringOrNull()?.trim().orEmpty()
            val nameCn = this["name_cn"].asJsonStringOrNull()?.trim().orEmpty()
            val displayTitle = nameCn.ifBlank { name }
            if (displayTitle.isBlank()) return null

            val originalTitle = name.takeIf { it.isNotBlank() && it != displayTitle }
            val images = this["images"] as? JsonObject
            // Legacy endpoint returns http://lain.bgm.tv/...; upgrade to https:// for Android network policy.
            // Prefer `common` (~10-40 KB) over `large` (~800 KB) for fast, reliable thumbnail loading.
            val coverUrl = upgradeToHttps(
                images?.get("common").asJsonStringOrNull()
                    ?: images?.get("medium").asJsonStringOrNull()
                    ?: images?.get("large").asJsonStringOrNull(),
            )
            val airDate = this["air_date"].asJsonStringOrNull()?.trim().orEmpty()
            val year = airDate.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }
            val summary = this["summary"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
            val totalEps = this["eps_count"].asJsonIntOrNull()?.takeIf { it > 0 }
                ?: this["eps"].asJsonIntOrNull()?.takeIf { it > 0 }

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
    }
}

class BangumiMetadataProvider(
    private val bangumiClient: BangumiApiClient,
) : MetadataProvider {
    override val supportedStrategies: Set<String> = setOf("anime")

    override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        val mediaKey = parsed.mediaKey ?: return null
        return "anime:$mediaKey:s${parsed.season ?: 0}"
    }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext,
    ): MetadataLookupResult {
        val title = parsed.cleanTitle ?: return MetadataLookupResult.NotFound
        return try {
            val media = bangumiClient.searchAnimeSubject(title, season = parsed.season)
            if (media != null) MetadataLookupResult.Found(media) else MetadataLookupResult.NotFound
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            MetadataLookupResult.TransientError
        }
    }
}
