package dev.koft.veladl.resolver

import dev.koft.veladl.download.resolveToSpec
import dev.koft.veladl.download.toDownloadSpec
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.resolver.DownloadInput
import dev.koft.veladl.domain.resolver.LinkResolver
import dev.koft.veladl.domain.resolver.RemoteTorrentFetcher
import dev.koft.veladl.domain.resolver.ResolvedDownload
import dev.koft.veladl.domain.resolver.ResolverContext
import dev.koft.veladl.domain.resolver.ResolverDescriptor
import dev.koft.veladl.domain.resolver.TorrentMetadataPort
import dev.koft.veladl.engine.DownloadSpec
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadLinkResolverPipelineTest {

    private val sampleHash = "0123456789abcdef0123456789abcdef01234567"

    private fun sampleMeta(hash: String = sampleHash, bytes: ByteArray = byteArrayOf(1, 2, 3)) =
        ParsedTorrentMetadata(
            infoHash = hash,
            title = "Sample",
            magnetUri = "magnet:?xt=urn:btih:$hash",
            totalBytes = 1024L,
            files = listOf(TorrentFileEntry(0, "video.mp4", 1024L, selected = true, isVideo = true)),
            torrentBytes = bytes,
        )

    private class FakeFetcher(
        private val handler: (String, Map<String, String>, Int) -> Result<ByteArray>,
    ) : RemoteTorrentFetcher {
        val calls = mutableListOf<Triple<String, Map<String, String>, Int>>()

        override suspend fun fetchTorrentBytes(
            url: String,
            headers: Map<String, String>,
            maxBytes: Int,
        ): Result<ByteArray> {
            calls += Triple(url, headers, maxBytes)
            return handler(url, headers, maxBytes)
        }
    }

    private inner class FakeMetadataPort : TorrentMetadataPort {
        val parsedBytes = mutableListOf<ByteArray>()
        val fetchedMagnets = mutableListOf<String>()

        override suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> {
            parsedBytes += bytes
            return Result.success(sampleMeta(bytes = bytes))
        }

        override suspend fun fetchMagnetMetadata(
            magnetUri: String,
            timeoutMs: Long,
        ): Result<ParsedTorrentMetadata> {
            fetchedMagnets += magnetUri
            return Result.success(sampleMeta())
        }
    }

    private fun createPipeline(
        fetcher: RemoteTorrentFetcher = FakeFetcher { _, _, _ -> Result.success(byteArrayOf(7, 8, 9)) },
        metadataPort: TorrentMetadataPort = FakeMetadataPort(),
        extraResolvers: List<LinkResolver> = emptyList(),
    ): DownloadLinkResolverPipeline {
        val registry = LinkResolverRegistry(
            buildList {
                add(MagnetLinkResolver())
                add(LocalTorrentLinkResolver())
                add(RemoteTorrentLinkResolver(fetcher))
                add(DirectHttpLinkResolver())
                addAll(extraResolvers)
            },
        )
        return DownloadLinkResolverPipeline(registry, metadataPort, fetcher)
    }

    @Test
    fun `url pattern matcher supports host and path wildcards`() {
        assertTrue(UrlPatternMatcher.matches("https://pan.example.com/s/abc123", "https://*.example.com/s/*"))
        assertFalse(UrlPatternMatcher.matches("https://other.org/s/abc123", "https://*.example.com/s/*"))
        assertTrue(UrlPatternMatcher.isTorrentUrlPath("https://cdn.example.com/file.torrent?token=1"))
        assertFalse(UrlPatternMatcher.isTorrentUrlPath("https://cdn.example.com/file.mp4"))
    }

    @Test
    fun `builtin resolvers handle magnet, remote torrent, direct http, and reject unsupported schemes`() = runTest {
        val fetcher = FakeFetcher { _, _, _ -> Result.success(byteArrayOf(1, 2, 3, 4)) }
        val pipeline = createPipeline(fetcher = fetcher)

        val magnetSpec = pipeline.resolveToSpec(
            DownloadInput.Url("magnet:?xt=urn:btih:$sampleHash&dn=Show", titleHint = "Show"),
            sequential = true,
        ).getOrThrow()
        assertTrue(magnetSpec is DownloadSpec.Magnet)
        assertEquals("Show", magnetSpec.titleHint)
        assertTrue(magnetSpec.sequential)

        val torrentSpec = pipeline.resolveToSpec(
            DownloadInput.Url(
                raw = "https://tracker.example.com/a.torrent",
                headers = mapOf("Referer" to "https://tracker.example.com/"),
            ),
        ).getOrThrow()
        assertTrue(torrentSpec is DownloadSpec.Torrent)
        assertEquals("https://tracker.example.com/", fetcher.calls.single().second["Referer"])

        val httpSpec = pipeline.resolveToSpec(
            DownloadInput.Url(
                raw = "https://cdn.example.com/video.mp4",
                titleHint = "video.mp4",
                headers = mapOf("Cookie" to "sid=abc"),
            ),
        ).getOrThrow()
        assertTrue(httpSpec is DownloadSpec.Http)
        assertEquals("sid=abc", (httpSpec as DownloadSpec.Http).headers["Cookie"])

        assertTrue(pipeline.resolveToSpec(DownloadInput.Url("ftp://example.com/a.mp4")).isFailure)
    }

    @Test
    fun `plugin resolver with higher priority intercepts custom urls and triggers single follow-up fetch`() = runTest {
        val fetcher = FakeFetcher { _, _, _ -> Result.success(byteArrayOf(9, 8, 7)) }
        val metadataPort = FakeMetadataPort()
        val pluginResolver = object : LinkResolver {
            override val descriptor = ResolverDescriptor(
                id = "plugin:share",
                displayName = "Share Link",
                priority = 200,
                urlPatterns = listOf("https://share.example.com/*"),
            )

            override fun matches(input: DownloadInput): Boolean {
                val raw = (input as? DownloadInput.Url)?.raw ?: return false
                return descriptor.urlPatterns.any { UrlPatternMatcher.matches(raw, it) }
            }

            override suspend fun resolve(
                input: DownloadInput,
                context: ResolverContext,
            ): Result<ResolvedDownload> = Result.success(
                ResolvedDownload.Torrent(
                    bytes = null,
                    url = "https://origin.example.com/hidden",
                    headers = mapOf("Referer" to "https://share.example.com/"),
                    title = "Unwrapped",
                ),
            )
        }

        val pipeline = createPipeline(
            fetcher = fetcher,
            metadataPort = metadataPort,
            extraResolvers = listOf(pluginResolver),
        )

        val spec = pipeline.resolveToSpec(
            DownloadInput.Url("https://share.example.com/item/42"),
        ).getOrThrow()

        assertTrue(spec is DownloadSpec.Torrent)
        assertEquals(1, fetcher.calls.size)
        assertEquals("https://origin.example.com/hidden", fetcher.calls.single().first)
        assertEquals("https://share.example.com/", fetcher.calls.single().second["Referer"])
        assertArrayEquals(byteArrayOf(9, 8, 7), metadataPort.parsedBytes.single())
    }

    @Test
    fun `explicit sourcePluginId runs first even with lower priority`() = runTest {
        val preferred = object : LinkResolver {
            override val descriptor = ResolverDescriptor(id = "source:custom", displayName = "Custom", priority = -500)
            override fun matches(input: DownloadInput): Boolean = true
            override suspend fun resolve(input: DownloadInput, context: ResolverContext): Result<ResolvedDownload> =
                Result.success(ResolvedDownload.DirectHttp("https://direct.example.com/ok.mp4", headers = mapOf("X-Token" to "1")))
        }
        val pipeline = createPipeline(extraResolvers = listOf(preferred))

        val spec = pipeline.resolveToSpec(
            DownloadInput.Url("https://example.com/page", sourcePluginId = "source:custom"),
        ).getOrThrow()

        assertTrue(spec is DownloadSpec.Http)
        assertEquals("https://direct.example.com/ok.mp4", (spec as DownloadSpec.Http).url)
        assertEquals("1", spec.headers["X-Token"])
    }

    @Test
    fun `local torrent resolver enforces size limit`() = runTest {
        val pipeline = createPipeline()
        val res = pipeline.resolveTorrentMetadata(
            input = DownloadInput.LocalTorrent("content://a.torrent", ByteArray(2048) { 1 }),
            context = ResolverContext(maxTorrentBytes = 1024),
        )
        assertTrue(res.isFailure)
    }

    @Test
    fun `download spec bridge converts resolved downloads to engine specs`() = runTest {
        val metadataPort = FakeMetadataPort()
        val pipeline = createPipeline(metadataPort = metadataPort)

        val magnetSpec = ResolvedDownload.Magnet(
            uri = "magnet:?xt=urn:btih:$sampleHash",
            title = "Show",
            totalBytes = 2048L,
        ).toDownloadSpec(pipeline, sequential = true).getOrThrow()
        assertEquals(
            DownloadSpec.Magnet(
                uri = "magnet:?xt=urn:btih:$sampleHash",
                titleHint = "Show",
                totalBytesHint = 2048L,
                sequential = true,
            ),
            magnetSpec,
        )

        val httpSpec = ResolvedDownload.DirectHttp(
            url = "https://cdn.example.com/movie.mp4",
            fileName = "movie.mp4",
            headers = mapOf("Referer" to "https://cdn.example.com/"),
            sizeBytes = 4096L,
            streamable = true,
        ).toDownloadSpec(pipeline).getOrThrow()
        assertEquals(
            DownloadSpec.Http(
                url = "https://cdn.example.com/movie.mp4",
                fileName = "movie.mp4",
                headers = mapOf("Referer" to "https://cdn.example.com/"),
                titleHint = "movie.mp4",
                totalBytesHint = 4096L,
                sequential = true,
            ),
            httpSpec,
        )

        val torrentSpec = ResolvedDownload.Torrent(
            bytes = byteArrayOf(5, 6, 7),
            title = "Sample",
        ).toDownloadSpec(pipeline, selectedIndices = listOf(0), sequential = true).getOrThrow()
        assertTrue(torrentSpec is DownloadSpec.Torrent)
        assertEquals(listOf(0), (torrentSpec as DownloadSpec.Torrent).selectedIndices)
        assertTrue(torrentSpec.sequential)
        assertArrayEquals(byteArrayOf(5, 6, 7), metadataPort.parsedBytes.single())

        val candidatesRes = ResolvedDownload.Candidates(
            title = "Choices",
            items = listOf(ResolvedDownload.DirectHttp("https://example.com/1.mp4")),
        ).toDownloadSpec(pipeline)
        assertTrue(candidatesRes.isFailure)
    }
}
