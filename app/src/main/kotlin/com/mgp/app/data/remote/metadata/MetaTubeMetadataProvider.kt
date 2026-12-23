package com.mgp.app.data.remote.metadata

import com.mgp.app.data.media.MetadataLookupContext
import com.mgp.app.data.media.MetadataLookupResult
import com.mgp.app.data.media.MetadataProvider
import com.mgp.app.domain.media.AdultReleaseCodeExtractor
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Self-hosted MetaTube Server (`metatube-server` v1 HTTP API) client for adult movie metadata.
 *
 * Uses `/v1/movies/search?q=<code>&fallback=true` with optional `Authorization: Bearer <token>`,
 * and routes cover images through `/v1/images/primary/:provider/:id` (public endpoint that
 * handles upstream anti-hotlink headers and cropping server-side).
 */
class MetaTubeApiClient(
    private val client: OkHttpClient,
    private val json: Json,
) {
    suspend fun probeProviders(baseUrl: String, token: String): Int {
        val origin = normalizeBaseUrl(baseUrl) ?: error("无效的 MetaTube 服务地址")
        val reqBuilder = Request.Builder()
            .url("$origin/v1/providers")
            .header("User-Agent", METADATA_USER_AGENT)
            .header("Accept", "application/json")
        if (token.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${token.trim()}")
        }
        val raw = client.awaitMetadataText(reqBuilder.build())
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
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val reqBuilder = Request.Builder()
            .url("$origin/v1/movies/search?q=$encoded&fallback=true")
            .header("User-Agent", METADATA_USER_AGENT)
            .header("Accept", "application/json")
        if (token.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${token.trim()}")
        }
        val raw = client.awaitMetadataText(reqBuilder.build())
        return parseSearchResponse(json, raw, cleanQuery, origin)
    }

    internal companion object {
        private val PREFERRED_PROVIDERS = listOf("JavBus", "FANZA", "JAV321", "MGStage", "AVBASE")

        internal fun normalizeBaseUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val candidate = if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val parsed = candidate.toHttpUrlOrNull() ?: return null
            val portPart = if ((parsed.scheme == "https" && parsed.port == 443) ||
                (parsed.scheme == "http" && parsed.port == 80)
            ) {
                ""
            } else {
                ":${parsed.port}"
            }
            val pathPart = parsed.encodedPath.trimEnd('/').takeIf { it.isNotEmpty() && it != "/" }.orEmpty()
            return "${parsed.scheme}://${parsed.host}$portPart$pathPart"
        }

        internal fun extractAdultCode(rawTitle: String): String? =
            AdultReleaseCodeExtractor.extract(rawTitle)

        internal fun parseProvidersCount(json: Json, raw: String): Int {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) error("返回非 JSON 数据")
            val root = json.parseToJsonElement(trimmed) as? JsonObject ?: error("无效响应")
            val data = root["data"] as? JsonObject ?: return 0
            val movieProviders = data["movie_providers"] as? JsonObject ?: return 0
            return movieProviders.size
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
            val normQuery = queryCode.lowercase(Locale.ROOT).replace("-", "").replace("_", "")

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
                val releaseDate = obj["release_date"].asJsonStringOrNull()?.trim().orEmpty()
                val year = releaseDate.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }
                val actors = (obj["actors"] as? JsonArray)
                    ?.mapNotNull { it.asJsonStringOrNull()?.trim()?.takeIf { a -> a.isNotEmpty() } }
                    .orEmpty()
                val rawSummary = obj["summary"].asJsonStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                val summary = rawSummary ?: actors.takeIf { it.isNotEmpty() }?.joinToString("、")?.let { "演员：$it" }
                val homepage = obj["homepage"].asJsonStringOrNull()?.trim()?.takeIf { it.startsWith("http") }

                val normNum = number.lowercase(Locale.ROOT).replace("-", "").replace("_", "")
                val exactMatch = normNum.isNotEmpty() && normNum == normQuery
                val prefRank = PREFERRED_PROVIDERS.indexOfFirst { it.equals(provider, ignoreCase = true) }
                    .let { if (it >= 0) PREFERRED_PROVIDERS.size - it else 0 }
                val score = (if (exactMatch) 100 else 0) +
                    (if (normalizedScore != null) 20 else 0) +
                    (if (actors.isNotEmpty()) 10 else 0) +
                    prefRank

                val encodedProvider = URLEncoder.encode(provider, StandardCharsets.UTF_8.name()).replace("+", "%20")
                val encodedId = URLEncoder.encode(id, StandardCharsets.UTF_8.name()).replace("+", "%20")
                val proxyCoverUrl = "$origin/v1/images/primary/$encodedProvider/$encodedId"

                val displayTitle = if (number.isNotBlank() && !title.contains(number, ignoreCase = true)) {
                    "$number $title"
                } else {
                    title
                }
                MediaInfo(
                    mediaId = "metatube:$provider:$id",
                    title = displayTitle,
                    coverUrl = proxyCoverUrl,
                    year = year,
                    rating = normalizedScore,
                    summary = summary,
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
        return "adult:${code.lowercase(Locale.ROOT)}"
    }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext,
    ): MetadataLookupResult {
        val (baseUrl, token) = configProvider()
        // Treat unconfigured server as TransientError so misses are not cached before user configures MetaTube.
        if (baseUrl.isBlank()) return MetadataLookupResult.TransientError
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
