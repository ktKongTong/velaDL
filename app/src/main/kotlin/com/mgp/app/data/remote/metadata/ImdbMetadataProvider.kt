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
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale


/**
 * Key-free movie/TV metadata client combining:
 * 1. IMDb Suggestion API (`v3.sg.media-imdb.com/suggestion/...`) for fast ID/title/year/poster lookup.
 * 2. Stremio Cinemeta (`v3-cinemeta.strem.io/meta/...`) for IMDb rating, summary, and fallback poster.
 */
class ImdbMetadataClient(
    private val suggestionApi: ImdbSuggestionApi,
    private val cinemetaApi: CinemetaApi,
    private val json: Json,
    private val suggestionBaseUrlProvider: suspend () -> String = { "https://v3.sg.media-imdb.com" },
    private val cinemetaBaseUrlProvider: suspend () -> String = { "https://v3-cinemeta.strem.io" },
) {
    suspend fun searchVideo(
        keyword: String,
        year: Int? = null,
        season: Int? = null,
    ): MediaInfo? {
        val cleanKeyword = keyword.trim()
        if (cleanKeyword.length < 2) return null

        val queriesToTry = buildList {
            if (year != null && season == null) {
                add("$cleanKeyword $year")
            }
            add(cleanKeyword)
        }

        var bestCandidate: ImdbCandidate? = null
        for (query in queriesToTry) {
            val raw = fetchSuggestionJson(query)
            bestCandidate = parseSuggestionResponse(json, raw, cleanKeyword, year, season)
            if (bestCandidate != null) break
        }
        val candidate = bestCandidate ?: return null

        val enriched = try {
            fetchCinemetaMeta(candidate.imdbId, candidate.isSeries, candidate)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        return enriched ?: candidate.toMediaInfo()
    }

    suspend fun probe(cinemetaBaseUrl: String): String {
        val origin = normalizeScraperOrigin(cinemetaBaseUrl, "https://v3-cinemeta.strem.io")
        val raw = metadataCall { cinemetaApi.fetchMetaFrom("$origin/meta/movie/tt0111161.json") }
        val media = parseCinemetaMetaResponse(json, raw, fallback = null) ?: error("Cinemeta 返回无效元数据")
        return "连接成功（${media.title}）"
    }

    suspend fun fetchMetaByImdbId(
        imdbId: String,
        isSeries: Boolean = false,
    ): MediaInfo? {
        val cleanId = imdbId.trim().lowercase(Locale.ROOT)
        if (!IMDB_ID_REGEX.matches(cleanId)) return null
        return fetchCinemetaMeta(cleanId, isSeries, fallback = null)
    }

    private suspend fun fetchSuggestionJson(query: String): String {
        val bucket = resolveSuggestionBucket(query)
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val origin = normalizeScraperOrigin(suggestionBaseUrlProvider(), "https://v3.sg.media-imdb.com")
        return metadataCall {
            if (origin == "https://v3.sg.media-imdb.com") {
                suggestionApi.suggest(bucket, encoded)
            } else {
                suggestionApi.suggestFrom("$origin/suggestion/$bucket/$encoded.json")
            }
        }
    }

    private suspend fun fetchCinemetaMeta(
        imdbId: String,
        isSeries: Boolean,
        fallback: ImdbCandidate?,
    ): MediaInfo? {
        val type = if (isSeries) "series" else "movie"
        val origin = normalizeScraperOrigin(cinemetaBaseUrlProvider(), "https://v3-cinemeta.strem.io")
        val raw = metadataCall {
            if (origin == "https://v3-cinemeta.strem.io") {
                cinemetaApi.fetchMeta(type, imdbId)
            } else {
                cinemetaApi.fetchMetaFrom("$origin/meta/$type/$imdbId.json")
            }
        }
        return parseCinemetaMetaResponse(json, raw, fallback)
    }

    internal data class ImdbCandidate(
        val imdbId: String,
        val title: String,
        val coverUrl: String?,
        val year: Int?,
        val qid: String?,
        val rank: Int?,
    ) {
        val isSeries: Boolean
            get() = qid == "tvSeries" || qid == "tvMiniSeries"

        fun toMediaInfo(): MediaInfo = MediaInfo(
            mediaId = "imdb:$imdbId",
            title = title,
            coverUrl = coverUrl,
            year = year,
            source = MediaSource.IMDB,
            subjectUrl = "https://www.imdb.com/title/$imdbId/",
        )
    }

    internal companion object {
        private val IMDB_ID_REGEX = Regex("""^tt\d{5,10}$""")
        private val VALID_QIDS = setOf(
            "movie",
            "tvSeries",
            "tvMiniSeries",
            "tvMovie",
            "tvSpecial",
            "video",
            "short",
        )
        private val KEY_STRIP_REGEX = Regex("""[\s\-_.:：·・,，!！?？'"“”‘’/\\|()\[\]{}（）【】]+""")
        private val AMAZON_FULL_RES_REGEX = Regex("""\._V1_\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)

        internal fun resolveSuggestionBucket(query: String): String {
            val first = query.trim().lowercase(Locale.ROOT).firstOrNull() ?: return "x"
            return if (first in 'a'..'z' || first in '0'..'9') first.toString() else "x"
        }

        internal fun optimizePosterUrl(rawUrl: String?): String? {
            val https = upgradeToHttps(rawUrl) ?: return null
            return AMAZON_FULL_RES_REGEX.replace(https) { m -> "._V1_SX400_.${m.groupValues[1]}" }
        }

        internal fun parseSuggestionResponse(
            json: Json,
            raw: String,
            keyword: String,
            year: Int? = null,
            season: Int? = null,
        ): ImdbCandidate? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            val list = root["d"] as? JsonArray ?: return null
            val candidates = list.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["id"].asJsonStringOrNull()?.trim()?.lowercase(Locale.ROOT) ?: return@mapNotNull null
                if (!IMDB_ID_REGEX.matches(id)) return@mapNotNull null
                val qid = obj["qid"].asJsonStringOrNull()?.trim()
                if (qid == null || qid !in VALID_QIDS) return@mapNotNull null
                val title = obj["l"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val imgObj = obj["i"] as? JsonObject
                val coverUrl = optimizePosterUrl(imgObj?.get("imageUrl").asJsonStringOrNull())
                val itemYear = obj["y"].asJsonIntOrNull()?.takeIf { it in 1900..2100 }
                val rank = obj["rank"].asJsonIntOrNull()
                ImdbCandidate(
                    imdbId = id,
                    title = title,
                    coverUrl = coverUrl,
                    year = itemYear,
                    qid = qid,
                    rank = rank,
                )
            }
            if (candidates.isEmpty()) return null

            val normQuery = normalizeKey(keyword)
            val hasAsciiQuery = normQuery.any { it in 'a'..'z' || it in '0'..'9' }
            val scored = candidates.mapIndexedNotNull { idx, candidate ->
                val score = scoreCandidate(normQuery, hasAsciiQuery, idx, candidate, year, season)
                if (score >= 60) candidate to score else null
            }
            return scored.maxByOrNull { it.second }?.first
        }

        internal fun parseCinemetaMetaResponse(
            json: Json,
            raw: String,
            fallback: ImdbCandidate?,
        ): MediaInfo? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            val meta = root["meta"] as? JsonObject ?: return null
            val id = meta["id"].asJsonStringOrNull()?.trim()?.lowercase(Locale.ROOT)
                ?.takeIf { IMDB_ID_REGEX.matches(it) }
                ?: fallback?.imdbId
                ?: return null
            val title = meta["name"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback?.title
                ?: return null
            val year = meta["year"].asJsonStringOrNull()?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }
                ?: fallback?.year
            val rating = meta["imdbRating"].asJsonDoubleOrNull()?.takeIf { it > 0.0 && it <= 10.0 }
            val summary = meta["description"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
            val coverUrl = fallback?.coverUrl
                ?: optimizePosterUrl(meta["poster"].asJsonStringOrNull())
            return MediaInfo(
                mediaId = "imdb:$id",
                title = title,
                coverUrl = coverUrl,
                year = year,
                rating = rating,
                summary = summary,
                source = MediaSource.IMDB,
                subjectUrl = "https://www.imdb.com/title/$id/",
            )
        }

        private fun scoreCandidate(
            normQuery: String,
            hasAsciiQuery: Boolean,
            index: Int,
            candidate: ImdbCandidate,
            year: Int?,
            season: Int?,
        ): Int {
            val normTitle = normalizeKey(candidate.title)
            val baseScore = when {
                normTitle == normQuery -> 100
                normQuery.length >= 2 && (normTitle.contains(normQuery) || normQuery.contains(normTitle)) -> {
                    val shorter = minOf(normTitle.length, normQuery.length).toDouble()
                    val longer = maxOf(normTitle.length, normQuery.length).toDouble()
                    val ratio = shorter / longer
                    if (ratio >= 0.4) (55 + (ratio * 35).toInt()) else 0
                }
                // IMDb suggestion translates CJK queries (e.g. "沙丘" -> "Dune") server-side.
                // Trust top-ranked results carefully when the query has no ASCII letters.
                !hasAsciiQuery && index == 0 -> 75
                else -> 0
            }
            if (baseScore <= 0) return 0

            val yearAdj = when {
                year == null -> 0
                candidate.year == year -> 25
                candidate.year != null && kotlin.math.abs(candidate.year - year) == 1 -> 10
                else -> -30
            }
            val typeAdj = when {
                season != null -> if (candidate.isSeries) 20 else -15
                year != null -> if (candidate.qid == "movie" || candidate.qid == "tvMovie") 10 else 0
                else -> 0
            }
            val rankAdj = when (candidate.rank) {
                in 1..5_000 -> 10
                in 5_001..50_000 -> 5
                else -> 0
            }
            return baseScore + yearAdj + typeAdj + rankAdj
        }

        private fun normalizeKey(raw: String): String =
            raw.lowercase(Locale.ROOT).replace(KEY_STRIP_REGEX, "")
    }
}

class ImdbMetadataProvider(
    private val imdbClient: ImdbMetadataClient,
) : MetadataProvider {
    override val supportedStrategies: Set<String> = setOf("video")

    override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        if (!hasVideoSignal(parsed)) return null
        val mediaKey = parsed.mediaKey ?: return null
        return "video:$mediaKey:y${parsed.year ?: 0}:s${parsed.season ?: 0}"
    }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext,
    ): MetadataLookupResult {
        val title = parsed.cleanTitle ?: return MetadataLookupResult.NotFound
        return try {
            val media = imdbClient.searchVideo(title, year = parsed.year, season = parsed.season)
            if (media != null) MetadataLookupResult.Found(media) else MetadataLookupResult.NotFound
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            MetadataLookupResult.TransientError
        }
    }

    private fun hasVideoSignal(parsed: ParsedReleaseTitle): Boolean =
        parsed.resolution != null ||
            parsed.codec != null ||
            parsed.season != null ||
            parsed.episode != null ||
            parsed.year != null
}

internal fun normalizeScraperOrigin(raw: String, fallback: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return fallback
    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        trimmed
    } else {
        "https://$trimmed"
    }
    return withScheme.trimEnd('/')
}
