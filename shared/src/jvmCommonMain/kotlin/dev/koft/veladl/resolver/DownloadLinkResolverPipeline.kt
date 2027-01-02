package dev.koft.veladl.resolver

import dev.koft.veladl.domain.resolver.DownloadInput
import dev.koft.veladl.domain.resolver.RemoteTorrentFetcher
import dev.koft.veladl.domain.resolver.ResolvedDownload
import dev.koft.veladl.domain.resolver.ResolverContext
import dev.koft.veladl.domain.resolver.TorrentMetadataPort
import dev.koft.veladl.domain.model.ParsedTorrentMetadata

/**
 * Standalone download-link resolution orchestrator.
 *
 * Isolates all link unwrapping and pre-enqueue fetching away from `DownloadTaskManager` and
 * UI screens so future JS/third-party resolver plugins only need to register into [registry].
 */
class DownloadLinkResolverPipeline(
    val registry: LinkResolverRegistry,
    private val metadataPort: TorrentMetadataPort,
    private val remoteTorrentFetcher: RemoteTorrentFetcher,
) {
    /**
     * Resolves [input] using matching resolvers in priority order.
     * Supports at most one follow-up hop (e.g. a resolver returning a `Torrent(url, headers)`
     * pointer is fetched into raw `.torrent` bytes via [remoteTorrentFetcher]).
     */
    suspend fun resolve(
        input: DownloadInput,
        context: ResolverContext = ResolverContext(),
    ): Result<ResolvedDownload> {
        val candidates = registry.matchingResolvers(input)
        if (candidates.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("不支持的链接协议（支持 magnet: 与 http/https）"),
            )
        }

        val first = candidates.first().resolve(input, context)
            .getOrElse { return Result.failure(it) }

        return followUpIfNeeded(first, context)
    }

    /**
     * Resolves [input] directly into a [ParsedTorrentMetadata] when it represents a magnet URI
     * or `.torrent` file (local or remote).
     */
    suspend fun resolveTorrentMetadata(
        input: DownloadInput,
        context: ResolverContext = ResolverContext(),
    ): Result<ParsedTorrentMetadata> {
        val resolved = resolve(input, context).getOrElse { return Result.failure(it) }
        return toTorrentMetadata(resolved, context)
    }

    private suspend fun followUpIfNeeded(
        resolved: ResolvedDownload,
        context: ResolverContext,
    ): Result<ResolvedDownload> {
        if (resolved is ResolvedDownload.Torrent && resolved.bytes == null && !resolved.url.isNullOrBlank()) {
            return remoteTorrentFetcher.fetchValidatedTorrentBytes(
                url = resolved.url,
                headers = resolved.headers,
                maxBytes = context.maxTorrentBytes,
            ).map { bytes ->
                resolved.copy(bytes = bytes)
            }
        }
        return Result.success(resolved)
    }

    internal suspend fun toTorrentMetadata(
        resolved: ResolvedDownload,
        context: ResolverContext,
    ): Result<ParsedTorrentMetadata> = when (resolved) {
        is ResolvedDownload.Magnet -> metadataPort.fetchMagnetMetadata(
            magnetUri = resolved.uri,
            timeoutMs = context.timeoutMs.coerceAtLeast(1_000L),
        )

        is ResolvedDownload.Torrent -> {
            val bytes = resolved.bytes
                ?: if (!resolved.url.isNullOrBlank()) {
                    remoteTorrentFetcher.fetchValidatedTorrentBytes(
                        url = resolved.url,
                        headers = resolved.headers,
                        maxBytes = context.maxTorrentBytes,
                    ).getOrElse { return Result.failure(it) }
                } else {
                    return Result.failure(IllegalArgumentException("种子解析结果缺少数据与链接"))
                }
            if (bytes.isEmpty()) {
                Result.failure(IllegalArgumentException("种子文件为空"))
            } else if (bytes.size > context.maxTorrentBytes) {
                Result.failure(
                    IllegalArgumentException("远程 .torrent 文件过大（上限 ${context.maxTorrentBytes / (1024 * 1024)} MB）"),
                )
            } else {
                metadataPort.parseTorrentBytes(bytes)
            }
        }

        is ResolvedDownload.DirectHttp -> Result.failure(
            IllegalArgumentException("HTTP 直链不是种子文件"),
        )

        is ResolvedDownload.Candidates -> Result.failure(
            IllegalStateException("链接解析返回了多个候选资源，需要用户先选择目标"),
        )
    }
}
