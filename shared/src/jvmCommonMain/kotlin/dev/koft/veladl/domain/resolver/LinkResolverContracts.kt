package dev.koft.veladl.domain.resolver

import dev.koft.veladl.domain.model.ParsedTorrentMetadata

/**
 * Raw download input submitted to the link-resolver pipeline from any entry point
 * (search results, plugin detail sheets, manual input, or external Android intents).
 */
sealed interface DownloadInput {
    data class Url(
        val raw: String,
        val sourcePluginId: String? = null,
        val titleHint: String? = null,
        val totalBytesHint: Long = 0L,
        val headers: Map<String, String> = emptyMap(),
    ) : DownloadInput

    data class LocalTorrent(
        val uriString: String,
        val bytes: ByteArray,
        val fileNameHint: String? = null,
    ) : DownloadInput
}

/**
 * Normalized output produced by a [LinkResolver] before handing off to download engines.
 */
sealed interface ResolvedDownload {
    data class Magnet(
        val uri: String,
        val title: String? = null,
        val totalBytes: Long = 0L,
    ) : ResolvedDownload

    data class Torrent(
        val bytes: ByteArray? = null,
        val url: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val title: String? = null,
    ) : ResolvedDownload

    data class DirectHttp(
        val url: String,
        val fileName: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val sizeBytes: Long = 0L,
        val streamable: Boolean = false,
    ) : ResolvedDownload

    /**
     * Multi-link result (e.g. future cloud-share folder or multi-quality picker page).
     */
    data class Candidates(
        val title: String,
        val items: List<ResolvedDownload>,
    ) : ResolvedDownload
}

/**
 * Static metadata for a built-in or plugin-provided [LinkResolver].
 */
data class ResolverDescriptor(
    val id: String,
    val displayName: String,
    val priority: Int = 0,
    val urlPatterns: List<String> = emptyList(),
)

/**
 * Runtime context passed to a [LinkResolver].
 */
data class ResolverContext(
    val timeoutMs: Long = 30_000L,
    val maxTorrentBytes: Int = DEFAULT_MAX_TORRENT_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_TORRENT_BYTES: Int = 10 * 1024 * 1024
    }
}

/**
 * Pluggable contract for turning an external link or local torrent blob into a normalized
 * [ResolvedDownload]. Future JS/third-party resolver plugins implement this contract via
 * an adapter and register into `LinkResolverRegistry`.
 */
interface LinkResolver {
    val descriptor: ResolverDescriptor

    fun matches(input: DownloadInput): Boolean

    suspend fun resolve(
        input: DownloadInput,
        context: ResolverContext = ResolverContext(),
    ): Result<ResolvedDownload>
}

/**
 * Thin port used by the resolver pipeline to parse `.torrent` bytes or resolve magnet
 * metadata without coupling the resolver package to concrete download engines.
 */
interface TorrentMetadataPort {
    suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata>

    suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutMs: Long = 40_000L,
    ): Result<ParsedTorrentMetadata>
}

/**
 * Network port used by [RemoteTorrentLinkResolver] so HTTP clients stay replaceable and testable.
 */
interface RemoteTorrentFetcher {
    suspend fun fetchTorrentBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = ResolverContext.DEFAULT_MAX_TORRENT_BYTES,
    ): Result<ByteArray>
}
