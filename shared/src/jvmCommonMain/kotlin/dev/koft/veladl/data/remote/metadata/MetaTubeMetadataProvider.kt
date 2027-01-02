package dev.koft.veladl.data.remote.metadata

import dev.koft.veladl.data.media.MetadataLookupContext
import dev.koft.veladl.data.media.MetadataLookupResult
import dev.koft.veladl.data.media.MetadataProvider
import dev.koft.veladl.domain.media.AdultReleaseCodeExtractor
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Self-hosted MetaTube Server (`metatube-server` v1 HTTP API) client for adult movie metadata.
 *
 * Uses `/v1/movies/search?q=<code>&fallback=true` with optional `Authorization: Bearer <token>`,
 * and routes cover images through `/v1/images/primary/:provider/:id` (public endpoint that
 * handles upstream anti-hotlink headers and cropping server-side).
 */
class MetaTubeApiClient(
    private val api: MetaTubeApi,
    private val json: Json,
) {
    suspend fun probeProviders(baseUrl: String, token: String): Int {
        val origin = normalizeBaseUrl(baseUrl) ?: error("无效的 MetaTube 服务地址")
        val url = "$origin/v1/providers"
        val auth = bearerToken(token)
        val raw = coordinatedMetadataCall(url = url, authHeader = auth, cacheable = false) {
            api.fetchProviders(url, auth)
        }
        return parseProvidersCount(json, raw)
    }

    suspend fun searchMovie(
        codeOrQuery: String,
        baseUrl: String,
        token: String,
    ): MediaInfo? {
        val origin = normalizeBaseUrl(baseUrl) ?: return null
        val cleanQuery = codeOrQuery.trim()
        if (cleanQuery.length < 3) return null
        val auth = bearerToken(token)
        val searchUrl = "$origin/v1/movies/search?q=${cleanQuery.encodeURLParameter(spaceToPlus = false)}&fallback=true"
        val raw = coordinatedMetadataCall(url = searchUrl, authHeader = auth) {
            api.searchMovies(
                url = "$origin/v1/movies/search",
                query = cleanQuery,
                fallback = true,
                authorization = auth,
            )
        }
        val match = parseSearchResponse(json, raw, cleanQuery, origin) ?: return null
        val rest = match.mediaId.removePrefix("metatube:")
        val provider = rest.substringBefore(':', missingDelimiterValue = "")
        val id = rest.substringAfter(':', missingDelimiterValue = "")
        if (provider.isBlank() || id.isBlank()) return match

        val encodedProvider = provider.encodeURLParameter(spaceToPlus = false)
        val encodedId = id.encodeURLParameter(spaceToPlus = false)
        val detailUrl = "$origin/v1/movies/$encodedProvider/$encodedId?lazy=true"
        val detailRaw = try {
            coordinatedMetadataCall(url = detailUrl, authHeader = auth) {
                api.fetchMovieDetail(
                    url = "$origin/v1/movies/$encodedProvider/$encodedId",
                    lazy = true,
                    authorization = auth,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return match
        }
        return parseDetailResponse(json, detailRaw, origin, match) ?: match
    }

    private fun bearerToken(token: String): String? =
        token.trim().takeIf { it.isNotBlank() }?.let { "Bearer $it" }

    internal companion object {
        private val PREFERRED_PROVIDERS = listOf("JavBus", "FANZA", "JAV321", "MGStage", "AVBASE")
        private val DATE_PREFIX_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

        internal fun normalizeBaseUrl(raw: String): String? =
            normalizeHttpOrigin(raw, includePath = true, addDefaultScheme = true)

        private fun stringList(element: kotlinx.serialization.json.JsonElement?): List<String> =
            (element as? JsonArray)
                ?.mapNotNull { it.asJsonStringOrNull()?.trim()?.takeIf(String::isNotEmpty) }
                ?.distinct()
                .orEmpty()

        private fun normalizeDatePrefix(raw: String?): String? =
            raw?.trim()?.take(10)?.takeIf { DATE_PREFIX_REGEX.matches(it) }

        private fun pickHttpUrl(obj: JsonObject, vararg keys: String): String? {
            for (key in keys) {
                val value = obj[key].asJsonStringOrNull()?.trim().orEmpty()
                if (value.startsWith("http://", ignoreCase = true) ||
                    value.startsWith("https://", ignoreCase = true)
                ) {
                    return value
                }
            }
            return null
        }

        internal fun buildImageUrl(
            origin: String,
            kind: String,
            encodedProvider: String,
            encodedId: String,
            rawSourceUrl: String? = null,
            disableAutoCrop: Boolean = false,
            quality: Int = 85,
        ): String {
            val base = "$origin/v1/images/$kind/$encodedProvider/$encodedId"
            val params = ArrayList<String>(5)
            val cleanSource = rawSourceUrl?.trim()?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
            if (cleanSource != null) {
                params += "url=${cleanSource.encodeURLParameter(spaceToPlus = true)}"
            }
            if (disableAutoCrop) {
                params += "ratio=-1"
                params += "pos=-1"
                params += "auto=false"
            }
            if (quality in 1..100) {
                params += "quality=$quality"
            }
            return if (params.isEmpty()) base else "$base?${params.joinToString("&")}"
        }

        internal fun parseProvidersCount(json: Json, raw: String): Int {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) error("返回非 JSON 数据")
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: error("无效响应")
            val data = root["data"] as? JsonObject ?: return 0
            val movieProviders = data["movie_providers"] as? JsonObject ?: return 0
            return movieProviders.size
        }

        internal fun parseDetailResponse(
            json: Json,
            raw: String,
            origin: String,
            fallback: MediaInfo,
        ): MediaInfo? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return null
            val obj = root["data"] as? JsonObject ?: return null

            val rest = fallback.mediaId.removePrefix("metatube:")
            val fallbackProvider = rest.substringBefore(':', missingDelimiterValue = "")
            val fallbackId = rest.substringAfter(':', missingDelimiterValue = "")

            val provider = obj["provider"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallbackProvider
            val id = obj["id"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallbackId
            if (provider.isBlank() || id.isBlank()) return null

            val number = obj["number"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback.code
            val rawTitle = obj["title"].asJsonStringOrNull()?.trim().orEmpty()
            val displayTitle = when {
                rawTitle.isBlank() -> fallback.title
                !number.isNullOrBlank() && !rawTitle.contains(number, ignoreCase = true) -> "$number $rawTitle"
                else -> rawTitle
            }

            val encodedProvider = provider.encodeURLParameter(spaceToPlus = false)
            val encodedId = id.encodeURLParameter(spaceToPlus = false)
            val primaryThumb = pickHttpUrl(obj, "thumb_url", "big_thumb_url")
            val primarySource = primaryThumb ?: pickHttpUrl(obj, "cover_url", "big_cover_url")
            val backdropSource = pickHttpUrl(obj, "big_cover_url", "cover_url", "big_thumb_url", "thumb_url")
            val coverUrl = buildImageUrl(
                origin = origin,
                kind = "primary",
                encodedProvider = encodedProvider,
                encodedId = encodedId,
                rawSourceUrl = primarySource,
                disableAutoCrop = primaryThumb != null,
                quality = 85,
            )
            val backdropUrl = buildImageUrl(
                origin = origin,
                kind = "backdrop",
                encodedProvider = encodedProvider,
                encodedId = encodedId,
                rawSourceUrl = backdropSource,
                disableAutoCrop = false,
                quality = 85,
            )

            val releaseDate = normalizeDatePrefix(obj["release_date"].asJsonStringOrNull())
                ?: fallback.releaseDate
            val year = releaseDate?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }
                ?: fallback.year
            val runtimeMinutes = obj["runtime"].asJsonIntOrNull()?.takeIf { it > 0 }
                ?: fallback.runtimeMinutes

            val rawScore = obj["score"].asJsonDoubleOrNull() ?: 0.0
            val rating = when {
                rawScore <= 0.0 -> fallback.rating
                rawScore <= 5.0 -> (rawScore * 2.0).coerceAtMost(10.0)
                rawScore <= 10.0 -> rawScore
                else -> fallback.rating
            }

            val actors = stringList(obj["actors"]).ifEmpty { fallback.actors }
            val director = obj["director"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback.director
            val studio = obj["maker"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback.studio
            val label = obj["label"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback.label
            val series = obj["series"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback.series
            val genres = stringList(obj["genres"]).ifEmpty { fallback.genres }
            val summary = obj["summary"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
                ?: fallback.summary?.takeUnless { actors.isNotEmpty() && it.startsWith("演员：") }
            val previewImages = stringList(obj["preview_images"])
                .filter { url ->
                    url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
                }
                .take(12)
                .map { imgUrl ->
                    val encodedImg = imgUrl.encodeURLParameter(spaceToPlus = true)
                    "$origin/v1/images/backdrop/$encodedProvider/$encodedId?url=$encodedImg"
                }
            val subjectUrl = obj["homepage"].asJsonStringOrNull()?.trim()?.takeIf { it.startsWith("http") }
                ?: fallback.subjectUrl

            return fallback.copy(
                mediaId = "metatube:$provider:$id",
                title = displayTitle,
                coverUrl = coverUrl,
                backdropUrl = backdropUrl,
                code = number,
                releaseDate = releaseDate,
                year = year,
                runtimeMinutes = runtimeMinutes,
                rating = rating,
                summary = summary,
                actors = actors,
                director = director,
                studio = studio,
                label = label,
                series = series,
                genres = genres,
                previewImages = previewImages,
                subjectUrl = subjectUrl,
            )
        }

        internal fun parseSearchResponse(
            json: Json,
            raw: String,
            queryCode: String,
            origin: String,
        ): MediaInfo? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            val data = root["data"] as? JsonArray ?: return null
            val normQuery = queryCode.lowercase().replace("-", "").replace("_", "")

            val candidates = data.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val provider = obj["provider"].asJsonStringOrNull()?.trim().orEmpty()
                val id = obj["id"].asJsonStringOrNull()?.trim().orEmpty()
                val title = obj["title"].asJsonStringOrNull()?.trim().orEmpty()
                if (provider.isEmpty() || id.isEmpty() || title.isEmpty()) return@mapNotNull null
                val number = obj["number"].asJsonStringOrNull()?.trim().orEmpty()
                val rawScore = obj["score"].asJsonDoubleOrNull() ?: 0.0
                val normalizedScore = when {
                    rawScore <= 0.0 -> null
                    rawScore <= 5.0 -> (rawScore * 2.0).coerceAtMost(10.0)
                    rawScore <= 10.0 -> rawScore
                    else -> null
                }
                val releaseDateRaw = obj["release_date"].asJsonStringOrNull()?.trim().orEmpty()
                val normalizedDate = normalizeDatePrefix(releaseDateRaw)
                val year = releaseDateRaw.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }
                val actors = stringList(obj["actors"])
                val rawSummary = obj["summary"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                val summary = rawSummary ?: actors.takeIf { it.isNotEmpty() }?.joinToString("、")?.let { "演员：$it" }
                val homepage = obj["homepage"].asJsonStringOrNull()?.trim()?.takeIf { it.startsWith("http") }

                val normNum = number.lowercase().replace("-", "").replace("_", "")
                val exactMatch = normNum.isNotEmpty() && normNum == normQuery
                val prefRank = PREFERRED_PROVIDERS.indexOfFirst { it.equals(provider, ignoreCase = true) }
                    .let { if (it >= 0) PREFERRED_PROVIDERS.size - it else 0 }
                val score = (if (exactMatch) 100 else 0) +
                    (if (normalizedScore != null) 20 else 0) +
                    (if (actors.isNotEmpty()) 10 else 0) +
                    prefRank

                val encodedProvider = provider.encodeURLParameter(spaceToPlus = false)
                val encodedId = id.encodeURLParameter(spaceToPlus = false)
                val primaryThumb = pickHttpUrl(obj, "thumb_url", "big_thumb_url")
                val primarySource = primaryThumb ?: pickHttpUrl(obj, "cover_url", "big_cover_url")
                val backdropSource = pickHttpUrl(obj, "big_cover_url", "cover_url", "big_thumb_url", "thumb_url")
                val proxyCoverUrl = buildImageUrl(
                    origin = origin,
                    kind = "primary",
                    encodedProvider = encodedProvider,
                    encodedId = encodedId,
                    rawSourceUrl = primarySource,
                    disableAutoCrop = primaryThumb != null,
                    quality = 85,
                )
                val proxyBackdropUrl = buildImageUrl(
                    origin = origin,
                    kind = "backdrop",
                    encodedProvider = encodedProvider,
                    encodedId = encodedId,
                    rawSourceUrl = backdropSource,
                    disableAutoCrop = false,
                    quality = 85,
                )

                val displayTitle = if (number.isNotBlank() && !title.contains(number, ignoreCase = true)) {
                    "$number $title"
                } else {
                    title
                }
                MediaInfo(
                    mediaId = "metatube:$provider:$id",
                    title = displayTitle,
                    coverUrl = proxyCoverUrl,
                    backdropUrl = proxyBackdropUrl,
                    code = number.takeIf { it.isNotBlank() },
                    releaseDate = normalizedDate,
                    year = year,
                    rating = normalizedScore,
                    summary = summary,
                    actors = actors,
                    source = MediaSource.METATUBE,
                    subjectUrl = homepage,
                ) to score
            }

            return candidates.maxByOrNull { it.second }?.first
        }
    }
}

class MetaTubeMetadataProvider(
    private val metaTubeClient: MetaTubeApiClient,
    private val configProvider: suspend () -> Pair<String, String> = { "" to "" },
) : MetadataProvider {
    override val supportedStrategies: Set<String> = setOf("adult")

    override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        val code = AdultReleaseCodeExtractor.extract(result.title) ?: return null
        return "adult:${code.lowercase()}"
    }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext,
    ): MetadataLookupResult {
        val (cfgBaseUrl, cfgToken) = configProvider()
        val baseUrl = context.scraperConfig.metaTubeBaseUrl.ifBlank { cfgBaseUrl }
        val token = context.scraperConfig.metaTubeToken.ifBlank { cfgToken }
        // Treat unconfigured server as Skipped so misses are not cached before user configures MetaTube
        // while avoiding polluting fallback chains with TransientError.
        if (baseUrl.isBlank()) return MetadataLookupResult.Skipped
        val code = AdultReleaseCodeExtractor.extract(result.title) ?: return MetadataLookupResult.NotFound
        return try {
            val media = metaTubeClient.searchMovie(code, baseUrl, token)
            if (media != null) MetadataLookupResult.Found(media) else MetadataLookupResult.NotFound
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            MetadataLookupResult.TransientError
        }
    }
}
