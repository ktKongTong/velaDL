package dev.koft.veladl.data.remote.metadata

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

internal const val METADATA_USER_AGENT = "velaDL/0.1 (Android)"

internal fun metadataOkHttpClient(base: OkHttpClient): OkHttpClient =
    base.newBuilder()
        .connectTimeout(6.seconds.toJavaDuration())
        .readTimeout(8.seconds.toJavaDuration())
        .writeTimeout(8.seconds.toJavaDuration())
        .callTimeout(10.seconds.toJavaDuration())
        .addInterceptor { chain ->
            val request = chain.request()
            val withUserAgent = if (request.header("User-Agent") == null) {
                request.newBuilder().header("User-Agent", METADATA_USER_AGENT).build()
            } else {
                request
            }
            chain.proceed(withUserAgent)
        }
        .build()

internal fun metadataRetrofit(httpClient: OkHttpClient, baseUrl: String): Retrofit =
    Retrofit.Builder()
        .baseUrl(baseUrl)
        .callFactory(httpClient)
        .addConverterFactory(ScalarsConverterFactory.create())
        .build()

internal suspend fun <T> metadataCall(block: suspend () -> T): T =
    try {
        block()
    } catch (e: HttpException) {
        throw IllegalStateException("HTTP ${e.code()}", e)
    }

internal suspend fun coordinatedMetadataCall(
    url: String,
    method: String = "GET",
    authHeader: String? = null,
    body: String? = null,
    cacheable: Boolean = true,
    coordinator: MetadataRequestCoordinator = MetadataRequestCoordinator.shared,
    block: suspend () -> String,
): String {
    val key = MetadataRequestCoordinator.buildRequestKey(
        method = method,
        url = url,
        authHeader = authHeader,
        body = body,
    )
    val host = MetadataRequestCoordinator.extractHost(url)
    return coordinator.execute(key = key, host = host, cacheable = cacheable, block = block)
}

class MetadataHttpClients(baseClient: OkHttpClient) {
    private val httpClient = metadataOkHttpClient(baseClient)

    val tmdb: TmdbHttpApi = metadataRetrofit(httpClient, "https://api.themoviedb.org/3/").create(TmdbHttpApi::class.java)

    val mikan: MikanApi = metadataRetrofit(httpClient, "https://mikanani.me/").create(MikanApi::class.java)
    val bangumi: BangumiApi = metadataRetrofit(httpClient, "https://api.bgm.tv/").create(BangumiApi::class.java)
    val imdbSuggestion: ImdbSuggestionApi =
        metadataRetrofit(httpClient, "https://v3.sg.media-imdb.com/").create(ImdbSuggestionApi::class.java)
    val cinemeta: CinemetaApi =
        metadataRetrofit(httpClient, "https://v3-cinemeta.strem.io/").create(CinemetaApi::class.java)
    val metaTube: MetaTubeApi =
        metadataRetrofit(httpClient, "https://placeholder.invalid/").create(MetaTubeApi::class.java)
}

internal fun normalizeHttpOrigin(
    raw: String,
    includePath: Boolean = true,
    addDefaultScheme: Boolean = true,
): String? {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return null
    val candidate = if (!addDefaultScheme ||
        trimmed.startsWith("http://", ignoreCase = true) ||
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
    val pathPart = if (includePath) {
        parsed.encodedPath.trimEnd('/').takeIf { it.isNotEmpty() && it != "/" }.orEmpty()
    } else {
        ""
    }
    return "${parsed.scheme}://${parsed.host}$portPart$pathPart"
}

internal fun normalizeScraperOrigin(raw: String, fallback: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return fallback
    return normalizeHttpOrigin(trimmed, includePath = true, addDefaultScheme = true)
        ?: if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
}

internal fun upgradeToHttps(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) ->
            trimmed.replaceFirst("http://", "https://", ignoreCase = true)
        trimmed.startsWith("//") -> "https:$trimmed"
        else -> null
    }
}

internal fun JsonElement?.asJsonStringOrNull(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.contentOrNull
}

internal fun JsonElement?.asJsonLongOrNull(): Long? =
    asJsonStringOrNull()?.trim()?.toLongOrNull()

internal fun JsonElement?.asJsonIntOrNull(): Int? =
    asJsonStringOrNull()?.trim()?.toIntOrNull()

internal fun JsonElement?.asJsonDoubleOrNull(): Double? =
    asJsonStringOrNull()?.trim()?.toDoubleOrNull()
