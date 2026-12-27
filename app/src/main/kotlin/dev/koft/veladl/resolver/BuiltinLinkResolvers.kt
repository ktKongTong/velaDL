package dev.koft.veladl.resolver

import dev.koft.veladl.domain.model.extractInfoHash
import dev.koft.veladl.domain.resolver.DownloadInput
import dev.koft.veladl.domain.resolver.LinkResolver
import dev.koft.veladl.domain.resolver.RemoteTorrentFetcher
import dev.koft.veladl.domain.resolver.ResolvedDownload
import dev.koft.veladl.domain.resolver.ResolverContext
import dev.koft.veladl.domain.resolver.ResolverDescriptor
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Simple host/path glob matcher prepared for future manifest-declared `resolverPatterns`
 * so the pipeline can filter candidates before launching any plugin runtime.
 */
object UrlPatternMatcher {
    fun matches(url: String, pattern: String): Boolean {
        val rawUrl = url.trim()
        val rawPattern = pattern.trim()
        if (rawUrl.isEmpty() || rawPattern.isEmpty()) return false
        val regex = buildString {
            append("^")
            for (ch in rawPattern) {
                when (ch) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> {
                        append('\\').append(ch)
                    }
                    else -> append(ch)
                }
            }
            append("$")
        }.toRegex(RegexOption.IGNORE_CASE)
        return regex.matches(rawUrl)
    }

    fun isHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return trimmed.toHttpUrlOrNull() != null
    }

    fun isTorrentUrlPath(raw: String): Boolean {
        val pathPart = raw.trim().substringBefore('?').substringBefore('#')
        return pathPart.endsWith(".torrent", ignoreCase = true)
    }
}

/**
 * Built-in resolver for `magnet:` URIs.
 */
class MagnetLinkResolver : LinkResolver {
    override val descriptor = ResolverDescriptor(
        id = ID,
        displayName = "Magnet",
        priority = PRIORITY,
        urlPatterns = listOf("magnet:*"),
    )

    override fun matches(input: DownloadInput): Boolean {
        val url = (input as? DownloadInput.Url)?.raw?.trim() ?: return false
        return url.startsWith("magnet:", ignoreCase = true)
    }

    override suspend fun resolve(
        input: DownloadInput,
        context: ResolverContext,
    ): Result<ResolvedDownload> = runCatching {
        val urlInput = input as? DownloadInput.Url
            ?: error("Unsupported input for MagnetLinkResolver")
        val clean = urlInput.raw.trim()
        require(extractInfoHash(clean) != null) { "磁力链接缺少有效的 btih infoHash" }
        ResolvedDownload.Magnet(
            uri = clean,
            title = urlInput.titleHint?.takeIf { it.isNotBlank() },
            totalBytes = urlInput.totalBytesHint.coerceAtLeast(0L),
        )
    }

    companion object {
        const val ID = "builtin:magnet"
        const val PRIORITY = 100
    }
}

/**
 * Built-in resolver for local `.torrent` byte payloads imported from storage/content URIs.
 */
class LocalTorrentLinkResolver : LinkResolver {
    override val descriptor = ResolverDescriptor(
        id = ID,
        displayName = "Local Torrent",
        priority = PRIORITY,
    )

    override fun matches(input: DownloadInput): Boolean =
        input is DownloadInput.LocalTorrent

    override suspend fun resolve(
        input: DownloadInput,
        context: ResolverContext,
    ): Result<ResolvedDownload> = runCatching {
        val torrentInput = input as? DownloadInput.LocalTorrent
            ?: error("Unsupported input for LocalTorrentLinkResolver")
        require(torrentInput.bytes.isNotEmpty()) { "所选 .torrent 文件为空" }
        require(torrentInput.bytes.size <= context.maxTorrentBytes) {
            "所选文件过大（上限 ${context.maxTorrentBytes / (1024 * 1024)} MB），请选择有效的 .torrent 文件"
        }
        ResolvedDownload.Torrent(
            bytes = torrentInput.bytes,
            title = torrentInput.fileNameHint?.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        const val ID = "builtin:local_torrent"
        const val PRIORITY = 100
    }
}

/**
 * Built-in resolver for remote `.torrent` URLs with bounded download size and header passthrough.
 */
class RemoteTorrentLinkResolver(
    private val fetcher: RemoteTorrentFetcher,
) : LinkResolver {
    override val descriptor = ResolverDescriptor(
        id = ID,
        displayName = "Remote Torrent",
        priority = PRIORITY,
        urlPatterns = listOf("http://*.torrent*", "https://*.torrent*"),
    )

    override fun matches(input: DownloadInput): Boolean {
        val url = (input as? DownloadInput.Url)?.raw?.trim() ?: return false
        return UrlPatternMatcher.isHttpUrl(url) && UrlPatternMatcher.isTorrentUrlPath(url)
    }

    override suspend fun resolve(
        input: DownloadInput,
        context: ResolverContext,
    ): Result<ResolvedDownload> {
        val urlInput = input as? DownloadInput.Url
            ?: return Result.failure(IllegalArgumentException("Unsupported input for RemoteTorrentLinkResolver"))
        val clean = urlInput.raw.trim()
        return fetcher.fetchValidatedTorrentBytes(
            url = clean,
            headers = urlInput.headers,
            maxBytes = context.maxTorrentBytes,
        ).map { bytes ->
            ResolvedDownload.Torrent(
                bytes = bytes,
                url = clean,
                headers = urlInput.headers,
                title = urlInput.titleHint?.takeIf { it.isNotBlank() },
            )
        }
    }

    companion object {
        const val ID = "builtin:remote_torrent"
        const val PRIORITY = 50
    }
}

/**
 * Built-in fallback resolver for direct `http://` / `https://` URLs.
 */
class DirectHttpLinkResolver : LinkResolver {
    override val descriptor = ResolverDescriptor(
        id = ID,
        displayName = "Direct HTTP",
        priority = PRIORITY,
        urlPatterns = listOf("http://*", "https://*"),
    )

    override fun matches(input: DownloadInput): Boolean {
        val url = (input as? DownloadInput.Url)?.raw?.trim() ?: return false
        return UrlPatternMatcher.isHttpUrl(url)
    }

    override suspend fun resolve(
        input: DownloadInput,
        context: ResolverContext,
    ): Result<ResolvedDownload> = runCatching {
        val urlInput = input as? DownloadInput.Url
            ?: error("Unsupported input for DirectHttpLinkResolver")
        val clean = urlInput.raw.trim()
        require(UrlPatternMatcher.isHttpUrl(clean)) { "无效的 HTTP/HTTPS 链接" }
        ResolvedDownload.DirectHttp(
            url = clean,
            fileName = urlInput.titleHint?.takeIf { it.isNotBlank() },
            headers = urlInput.headers,
            sizeBytes = urlInput.totalBytesHint.coerceAtLeast(0L),
        )
    }

    companion object {
        const val ID = "builtin:direct_http"
        const val PRIORITY = -100
    }
}

internal suspend fun RemoteTorrentFetcher.fetchValidatedTorrentBytes(
    url: String,
    headers: Map<String, String>,
    maxBytes: Int,
): Result<ByteArray> = fetchTorrentBytes(
    url = url.trim(),
    headers = headers,
    maxBytes = maxBytes,
).mapCatching { bytes ->
    require(bytes.isNotEmpty()) { "远程 .torrent 文件为空" }
    require(bytes.size <= maxBytes) {
        "远程 .torrent 文件过大（上限 ${maxBytes / (1024 * 1024)} MB）"
    }
    bytes
}
