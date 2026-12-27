package dev.koft.veladl.download

import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.resolver.DownloadInput
import dev.koft.veladl.domain.resolver.ResolvedDownload
import dev.koft.veladl.domain.resolver.ResolverContext
import dev.koft.veladl.engine.DownloadSpec
import dev.koft.veladl.resolver.DownloadLinkResolverPipeline

/**
 * Bridges protocol-agnostic [ResolvedDownload] outputs from the resolver layer into
 * engine-layer [DownloadSpec] instances so `resolver/` does not need to depend on `engine/`.
 */
suspend fun ResolvedDownload.toDownloadSpec(
    pipeline: DownloadLinkResolverPipeline,
    sequential: Boolean = false,
    selectedIndices: List<Int> = emptyList(),
    context: ResolverContext = ResolverContext(),
    mediaInfo: MediaInfo? = null,
): Result<DownloadSpec> = when (this) {
    is ResolvedDownload.Magnet -> Result.success(
        DownloadSpec.Magnet(
            uri = uri,
            titleHint = title,
            totalBytesHint = totalBytes,
            sequential = sequential,
            mediaInfo = mediaInfo,
        ),
    )

    is ResolvedDownload.DirectHttp -> Result.success(
        DownloadSpec.Http(
            url = url,
            fileName = fileName,
            headers = headers,
            titleHint = fileName,
            totalBytesHint = sizeBytes,
            sequential = sequential || streamable,
            mediaInfo = mediaInfo,
        ),
    )

    is ResolvedDownload.Torrent -> {
        pipeline.toTorrentMetadata(this, context).map { meta ->
            DownloadSpec.Torrent(
                metadata = meta,
                selectedIndices = selectedIndices,
                sequential = sequential,
                mediaInfo = mediaInfo,
            )
        }
    }

    is ResolvedDownload.Candidates -> Result.failure(
        IllegalStateException("链接解析返回了多个候选资源，需要用户先选择目标"),
    )
}

/**
 * Resolves [input] through this pipeline and maps the result straight into a [DownloadSpec].
 */
suspend fun DownloadLinkResolverPipeline.resolveToSpec(
    input: DownloadInput,
    sequential: Boolean = false,
    selectedIndices: List<Int> = emptyList(),
    context: ResolverContext = ResolverContext(),
    mediaInfo: MediaInfo? = null,
): Result<DownloadSpec> {
    val resolved = resolve(input, context).getOrElse { return Result.failure(it) }
    return resolved.toDownloadSpec(
        pipeline = this,
        sequential = sequential,
        selectedIndices = selectedIndices,
        context = context,
        mediaInfo = mediaInfo,
    )
}
