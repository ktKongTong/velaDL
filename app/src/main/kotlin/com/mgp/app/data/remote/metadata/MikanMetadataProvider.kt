package com.mgp.app.data.remote.metadata

import com.mgp.app.data.media.MetadataLookupContext
import com.mgp.app.data.media.MetadataLookupResult
import com.mgp.app.data.media.MetadataProvider
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

private const val DEFAULT_MIKAN_ORIGIN = "https://mikanani.me"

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
        return parseBangumiIdFromEpisodeHtml(html)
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
        return parseBangumiPageHtml(html, cleanId, origin)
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
        private val NUMERIC_HEX_ENTITY_REGEX = Regex("""&#x([0-9A-Fa-f]+);""")
        private val NUMERIC_DEC_ENTITY_REGEX = Regex("""&#(\d+);""")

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
                trimmed.startsWith("http://", ignoreCase = true) ->
                    trimmed.replaceFirst("http://", "https://", ignoreCase = true)
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("/") -> "$origin$trimmed"
                else -> "$origin/$trimmed"
            }
        }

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

class MikanMetadataProvider(
    private val mikanClient: MikanMetadataClient,
    private val bangumiClient: BangumiApiClient,
) : MetadataProvider {
    override val supportedStrategies: Set<String> = setOf("mikan")
    override val supportsHashCache: Boolean = true

    private val throttleMutex = Mutex()
    private var lastRequestMs = 0L

    private val bangumiIdCacheMutex = Mutex()
    private val mikanBangumiToMediaCache = LinkedHashMap<String, MediaInfo>(64, 0.75f, true)

    override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? {
        val mediaKey = parsed.mediaKey ?: return null
        return "anime:$mediaKey:s${parsed.season ?: 0}"
    }

    override suspend fun resolve(
        result: MagnetResult,
        parsed: ParsedReleaseTitle,
        context: MetadataLookupContext,
    ): MetadataLookupResult {
        var sawTransientError = false

        // Fast path: Bangumi GET search (~0.7s) avoids slow Mikan HTML fetches (4-6s) and
        // removed/unlinked Mikan bangumi pages (e.g. 404 on /Home/Bangumi/3141).
        if (!parsed.cleanTitle.isNullOrBlank()) {
            val bgm = try {
                val media = bangumiClient.searchAnimeSubject(parsed.cleanTitle, season = parsed.season)
                if (media != null) MetadataLookupResult.Found(media) else MetadataLookupResult.NotFound
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                MetadataLookupResult.TransientError
            }
            when (bgm) {
                is MetadataLookupResult.Found -> return bgm
                MetadataLookupResult.TransientError -> sawTransientError = true
                MetadataLookupResult.NotFound -> Unit
            }
        }

        // Fallback: Mikan Episode -> Mikan Bangumi -> Bangumi subject by exact ID (or Mikan HTML fallback).
        val origin = context.mikanOrigin?.takeIf { it.isNotBlank() }?.let(MikanMetadataClient::normalizeOrigin)
            ?: DEFAULT_MIKAN_ORIGIN
        val hash = result.infoHash.trim().lowercase(Locale.ROOT)
        if (hash.length == 40) {
            val bangumiId = try {
                throttle()
                mikanClient.fetchBangumiIdByEpisodeHash(hash, origin)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                sawTransientError = true
                null
            }
            if (!bangumiId.isNullOrBlank()) {
                bangumiIdCacheMutex.withLock { mikanBangumiToMediaCache[bangumiId] }?.let {
                    return MetadataLookupResult.Found(it)
                }

                val page = try {
                    throttle()
                    mikanClient.fetchBangumiPage(bangumiId, origin)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    sawTransientError = true
                    null
                }
                if (page != null) {
                    val bgmMedia = page.bgmSubjectId?.let { subjectId ->
                        try {
                            bangumiClient.fetchSubjectById(subjectId)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            sawTransientError = true
                            null
                        }
                    }
                    val resolved = bgmMedia ?: page.fallbackMedia
                    if (resolved != null) {
                        bangumiIdCacheMutex.withLock {
                            mikanBangumiToMediaCache[bangumiId] = resolved
                            if (mikanBangumiToMediaCache.size > MAX_BANGUMI_CACHE_SIZE) {
                                val firstKey = mikanBangumiToMediaCache.keys.firstOrNull()
                                if (firstKey != null) mikanBangumiToMediaCache.remove(firstKey)
                            }
                        }
                        return MetadataLookupResult.Found(resolved)
                    }
                }
            }
        }

        return if (sawTransientError) MetadataLookupResult.TransientError else MetadataLookupResult.NotFound
    }

    private suspend fun throttle() {
        val waitMs = throttleMutex.withLock {
            val now = System.currentTimeMillis()
            val elapsed = now - lastRequestMs
            val wait = (MIN_MIKAN_INTERVAL_MS - elapsed).coerceAtLeast(0L)
            lastRequestMs = now + wait
            wait
        }
        if (waitMs > 0L) delay(waitMs)
    }

    private companion object {
        const val MIN_MIKAN_INTERVAL_MS = 350L
        const val MAX_BANGUMI_CACHE_SIZE = 128
    }
}
