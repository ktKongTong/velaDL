package com.mgp.app.resolver

import com.mgp.app.domain.resolver.DownloadInput
import com.mgp.app.domain.resolver.RemoteTorrentFetcher
import com.mgp.app.domain.resolver.ResolvedDownload
import com.mgp.app.domain.resolver.ResolverContext
import com.mgp.app.domain.resolver.TorrentMetadataPort
import com.mgp.app.engine.DownloadSpec
import com.mgp.app.domain.model.ParsedTorrentMetadata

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

    /**
     * Converts a single [ResolvedDownload] (after optional `.torrent` fetching) into a
     * normalized [DownloadSpec] ready for `DownloadTaskManager.enqueue(spec)`.
     */
    suspend fun toDownloadSpec(
        resolved: ResolvedDownload,
        sequential: Boolean = false,
        selectedIndices: List<Int> = emptyList(),
        context: ResolverContext = ResolverContext(),
    ): Result<DownloadSpec> = when (resolved) {
        is ResolvedDownload.Magnet -> Result.success(
            DownloadSpec.Magnet(
                uri = resolved.uri,
                titleHint = resolved.title,
                totalBytesHint = resolved.totalBytes,
                sequential = sequential,
            ),
        )

        is ResolvedDownload.DirectHttp -> Result.success(
            DownloadSpec.Http(
                url = resolved.url,
                fileName = resolved.fileName,
                headers = resolved.headers,
                titleHint = resolved.fileName,
                totalBytesHint = resolved.sizeBytes,
                sequential = sequential || resolved.streamable,
            ),
        )

        is ResolvedDownload.Torrent -> {
            toTorrentMetadata(resolved, context).map { meta ->
                DownloadSpec.Torrent(
                    metadata = meta,
                    selectedIndices = selectedIndices,
                    sequential = sequential,
                )
            }
        }

        is ResolvedDownload.Candidates -> Result.failure(
            IllegalStateException("链接解析返回了多个候选资源，需要用户先选择目标"),
        )
    }

    /**
     * Convenience helper resolving [input] straight into a [DownloadSpec].
     */
    suspend fun resolveToSpec(
        input: DownloadInput,
        sequential: Boolean = false,
        selectedIndices: List<Int> = emptyList(),
        context: ResolverContext = ResolverContext(),
    ): Result<DownloadSpec> {
        val resolved = resolve(input, context).getOrElse { return Result.failure(it) }
        return toDownloadSpec(resolved, sequential, selectedIndices, context)
    }

    private suspend fun followUpIfNeeded(
        resolved: ResolvedDownload,
        context: ResolverContext,
    ): Result<ResolvedDownload> {
        if (resolved is ResolvedDownload.Torrent && resolved.bytes == null && !resolved.url.isNullOrBlank()) {
            return remoteTorrentFetcher.fetchTorrentBytes(
                url = resolved.url.trim(),
                headers = resolved.headers,
                maxBytes = context.maxTorrentBytes,
            ).mapCatching { bytes ->
                require(bytes.isNotEmpty()) { "远程 .torrent 文件为空" }
                require(bytes.size <= context.maxTorrentBytes) {
                    "远程 .torrent 文件过大（上限 ${context.maxTorrentBytes / (1024 * 1024)} MB）"
                }
                resolved.copy(bytes = bytes)
            }
        }
        return Result.success(resolved)
    }

    private suspend fun toTorrentMetadata(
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
                    remoteTorrentFetcher.fetchTorrentBytes(
                        url = resolved.url.trim(),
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
