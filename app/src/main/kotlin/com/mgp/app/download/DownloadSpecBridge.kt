package com.mgp.app.download

import com.mgp.app.domain.resolver.DownloadInput
import com.mgp.app.domain.resolver.ResolvedDownload
import com.mgp.app.domain.resolver.ResolverContext
import com.mgp.app.engine.DownloadSpec
import com.mgp.app.resolver.DownloadLinkResolverPipeline

/**
 * Bridges protocol-agnostic [ResolvedDownload] outputs from the resolver layer into
 * engine-layer [DownloadSpec] instances so `resolver/` does not need to depend on `engine/`.
 */
suspend fun ResolvedDownload.toDownloadSpec(
    pipeline: DownloadLinkResolverPipeline,
    sequential: Boolean = false,
    selectedIndices: List<Int> = emptyList(),
    context: ResolverContext = ResolverContext(),
): Result<DownloadSpec> = when (this) {
    is ResolvedDownload.Magnet -> Result.success(
        DownloadSpec.Magnet(
            uri = uri,
            titleHint = title,
            totalBytesHint = totalBytes,
            sequential = sequential,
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
        ),
    )

    is ResolvedDownload.Torrent -> {
        pipeline.toTorrentMetadata(this, context).map { meta ->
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
 * Resolves [input] through this pipeline and maps the result straight into a [DownloadSpec].
 */
// Shadowed temporarily during Wave 1 while DownloadLinkResolverPipeline keeps its member wrapper.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
suspend fun DownloadLinkResolverPipeline.resolveToSpec(
    input: DownloadInput,
    sequential: Boolean = false,
    selectedIndices: List<Int> = emptyList(),
    context: ResolverContext = ResolverContext(),
): Result<DownloadSpec> {
    val resolved = resolve(input, context).getOrElse { return Result.failure(it) }
    return resolved.toDownloadSpec(
        pipeline = this,
        sequential = sequential,
        selectedIndices = selectedIndices,
        context = context,
    )
}
