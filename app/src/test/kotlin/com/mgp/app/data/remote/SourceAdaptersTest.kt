package com.mgp.app.data.remote

import com.mgp.app.data.repository.SearchRepositoryImpl
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.repository.SearchPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceAdaptersTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun knabenAndTorrentsCsvAndApiBayAndYts_handleNormalAndNullEdgeCases() {
        val knabenSource = SearchSource("knaben", "Knaben", SearchSourceType.KNABEN, "https://api.knaben.org/v1")
        val knabenJson = """
            {
              "hits": [
                {
                  "title": "Dune Part Two 2160p",
                  "hash": "0123456789ABCDEF0123456789ABCDEF01234567",
                  "bytes": "123456789",
                  "liveSeeders": 42,
                  "livePeers": "7",
                  "tracker": "1337x",
                  "category": "Movies"
                },
                {
                  "title": "",
                  "hash": "0123456789ABCDEF0123456789ABCDEF01234567"
                }
              ]
            }
        """.trimIndent()
        val knabenResults = KnabenAdapter.parseKnabenResponse(json, knabenJson, knabenSource)
        assertEquals(1, knabenResults.size)
        assertEquals("0123456789abcdef0123456789abcdef01234567", knabenResults[0].infoHash)
        assertEquals(42, knabenResults[0].seeders)
        assertEquals(7, knabenResults[0].leechers)
        assertEquals(123456789L, knabenResults[0].sizeBytes)

        val csvSource = SearchSource("csv", "TorrentsCSV", SearchSourceType.TORRENTS_CSV, "https://torrents-csv.com/service/search")
        assertTrue(TorrentsCsvAdapter.parseTorrentsCsvResponse(json, """{"torrents": null}""", csvSource).isEmpty())

        val apiBaySource = SearchSource("apibay", "APIBay", SearchSourceType.APIBAY, "https://apibay.org")
        val apiBayJson = """[{"id":"0","name":"No results returned","info_hash":"0000000000000000000000000000000000000000"}]"""
        assertTrue(ApiBayAdapter.parseApiBayResponse(json, apiBayJson, apiBaySource).isEmpty())

        val ytsSource = SearchSource("yts", "YTS", SearchSourceType.YTS, "https://movies-api.accel.li/api/v2")
        val ytsJson = """
            {
              "status": "ok",
              "data": {
                "movies": [
                  {
                    "id": 99,
                    "imdb_code": "tt1375666",
                    "title": "Inception",
                    "title_long": "Inception (2010)",
                    "year": 2010,
                    "rating": 8.8,
                    "medium_cover_image": "https://yts.example/inception.jpg",
                    "summary": "A thief steals corporate secrets.",
                    "url": "https://yts.example/movies/inception-2010",
                    "torrents": [
                      {"hash": "ABCDEFABCDEFABCDEFABCDEFABCDEFABCDEFABCD", "quality": "1080p", "type": "bluray", "size_bytes": 2147483648, "seeds": 88, "peers": 12}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val ytsResults = YtsAdapter.parseYtsResponse(json, ytsJson, ytsSource)
        assertEquals(1, ytsResults.size)
        assertEquals("Inception (2010) · 1080p · bluray", ytsResults[0].title)
        assertEquals("1080p", ytsResults[0].qualityTag)
        assertEquals(SearchSourceType.YTS, ytsResults[0].sourceType)
        assertEquals("yts:tt1375666", ytsResults[0].inlineMedia?.mediaId)
        assertEquals("Inception", ytsResults[0].inlineMedia?.title)
        assertEquals(2010, ytsResults[0].inlineMedia?.year)
        assertEquals(8.8, ytsResults[0].inlineMedia?.rating ?: 0.0, 0.001)
        assertEquals("https://yts.example/inception.jpg", ytsResults[0].inlineMedia?.coverUrl)
        assertEquals(MediaSource.YTS, ytsResults[0].inlineMedia?.source)
        assertEquals(SearchSourceType.KNABEN, knabenResults[0].sourceType)
    }

    @Test
    fun parseRssFeed_handlesNyaaMikanAcgRipAndTorznab() {
        val nyaaXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:nyaa="https://nyaa.si/xmlns/nyaa">
              <channel>
                <item>
                  <title>[SubsPlease] Frieren - 01 (1080p) [ABC].mkv</title>
                  <link>https://nyaa.si/download/12345.torrent</link>
                  <nyaa:seeders>150</nyaa:seeders>
                  <nyaa:leechers>10</nyaa:leechers>
                  <nyaa:infoHash>AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA</nyaa:infoHash>
                  <nyaa:size>1.4 GiB</nyaa:size>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val nyaa = parseRssFeed(nyaaXml, "nyaa", "Nyaa")
        assertEquals(1, nyaa.size)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", nyaa[0].infoHash)
        assertEquals(150, nyaa[0].seeders)
        assertEquals("https://nyaa.si/download/12345.torrent", nyaa[0].torrentUrl)
        assertTrue(nyaa[0].sizeBytes > 1_400_000_000L)

        val mikanXml = """
            <rss version="2.0">
              <channel>
                <item>
                  <guid isPermaLink="false">Mikan-1</guid>
                  <link>https://mikanani.me/Home/Episode/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb</link>
                  <title>Mikan Anime Ep 02</title>
                  <torrent xmlns="https://mikanani.me/0.1/">
                    <link>https://mikanani.me/Home/Episode/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb</link>
                    <contentLength>524288000</contentLength>
                    <pubDate>2026-12-21T20:55:54.668</pubDate>
                  </torrent>
                  <enclosure type="application/x-bittorrent" length="0" url="https://mikanani.me/Download/test.torrent" />
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val mikan = parseRssFeed(mikanXml, "mikan", "蜜柑计划", SearchSourceType.MIKAN_RSS)
        assertEquals(1, mikan.size)
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", mikan[0].infoHash)
        assertEquals(524288000L, mikan[0].sizeBytes)
        assertEquals("https://mikanani.me/Download/test.torrent", mikan[0].torrentUrl)
        assertEquals(SearchSourceType.MIKAN_RSS, mikan[0].sourceType)
        assertTrue((mikan[0].publishedAtEpochMs ?: 0L) > 0L)
        assertEquals(
            mikan[0].publishedAtEpochMs,
            parseRssPubDateEpochMs("2026-12-21T12:55:54.668Z"),
        )
        assertTrue((parseRssPubDateEpochMs("Mon, 21 Dec 2026 12:55:54 GMT") ?: 0L) > 0L)

        val torznabXml = """
            <rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed">
              <channel>
                <item>
                  <title>Torznab Release</title>
                  <enclosure url="https://indexer.local/dl/9.torrent" length="10485760" type="application/x-bittorrent" />
                  <torznab:attr name="seeders" value="25" />
                  <torznab:attr name="peers" value="5" />
                  <torznab:attr name="infohash" value="CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC" />
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val torznab = parseRssFeed(torznabXml, "tz", "Torznab")
        assertEquals(1, torznab.size)
        assertEquals("cccccccccccccccccccccccccccccccccccccccc", torznab[0].infoHash)
        assertEquals(25, torznab[0].seeders)
        assertEquals(5, torznab[0].leechers)
        assertEquals(10485760L, torznab[0].sizeBytes)
    }

    @Test
    fun tpbHtmlAndMagnetHashHelpers_workAsExpected() {
        val html = """
            <tr>
              <td><a href="magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678&amp;dn=Test+Movie.mkv">Test Movie</a></td>
              <td align="right">2.5&nbsp;GiB</td>
              <td align="right">101</td>
              <td align="right">19</td>
            </tr>
        """.trimIndent()
        val tpb = TpbHtmlAdapter.parseTpbHtml(html, "tpb10", "TPB10")
        assertEquals(1, tpb.size)
        assertEquals("Test Movie.mkv", tpb[0].title)
        assertEquals(101, tpb[0].seeders)
        assertEquals(19, tpb[0].leechers)

        assertNull(extractInfoHash("magnet:?xt=urn:btih:short"))
        assertEquals(
            "0000000000000000000000000000000000000000",
            extractInfoHash("magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
        )
    }

    @Test
    fun searchRepository_isolatesSlowSourceTimeoutsAndDeduplicatesResults() = runTest {
        val fastAdapter = object : TorrentSourceAdapter {
            override val supportedType = SearchSourceType.KNABEN
            override suspend fun search(query: String, source: SearchSource): List<MagnetResult> = listOf(
                MagnetResult(
                    id = "${source.id}:1",
                    title = "Fast Hit",
                    magnetUri = "magnet:?xt=urn:btih:dddddddddddddddddddddddddddddddddddddddd",
                    infoHash = "dddddddddddddddddddddddddddddddddddddddd",
                    sizeBytes = 1000L,
                    seeders = 15,
                    leechers = 2,
                    sourceName = source.name,
                ),
            )
        }
        val slowAdapter = object : TorrentSourceAdapter {
            override val supportedType = SearchSourceType.YTS
            override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
                delay(5_000L)
                return emptyList()
            }
        }

        val repo = SearchRepositoryImpl(
            adapters = listOf(fastAdapter, slowAdapter),
            perSourceTimeoutMs = 100L,
        )
        val sources = listOf(
            SearchSource("knaben", "Knaben", SearchSourceType.KNABEN, "https://example.com"),
            SearchSource("yts", "YTS", SearchSourceType.YTS, "https://example.com"),
        )
        val outcome = repo.search("dune", sources).getOrThrow()
        assertEquals(1, outcome.results.size)
        assertEquals("Fast Hit", outcome.results[0].title)
        assertEquals(1, outcome.errors.size)
        assertTrue(outcome.errors[0].contains("YTS"))
    }

    @Test
    fun paginationContracts_coverKnabenTorrentsCsvYtsAndRepositoryCursorRouting() = runTest {
        val knabenSource = SearchSource("knaben", "Knaben", SearchSourceType.KNABEN, "https://api.knaben.org/v1")
        val knabenJson = """
            {
              "total": {"relation": "eq", "value": 100},
              "hits": [
                {"title": "Item 1", "hash": "0123456789ABCDEF0123456789ABCDEF01234567", "bytes": 100, "seeders": 5}
              ]
            }
        """.trimIndent()
        val kPage1 = KnabenAdapter.parseKnabenPage(json, knabenJson, knabenSource, from = 0)
        assertEquals("1", kPage1.nextCursor)
        val kLast = KnabenAdapter.parseKnabenPage(json, knabenJson, knabenSource, from = 99)
        assertNull(kLast.nextCursor)

        val csvSource = SearchSource("csv", "TorrentsCSV", SearchSourceType.TORRENTS_CSV, "https://torrents-csv.com/service/search")
        val csvJson = """
            {
              "next": 18624,
              "torrents": [
                {"infohash": "0123456789abcdef0123456789abcdef01234567", "name": "Dune", "size_bytes": 1000, "seeders": 10, "leechers": 2}
              ]
            }
        """.trimIndent()
        assertEquals("18624", TorrentsCsvAdapter.parseTorrentsCsvPage(json, csvJson, csvSource).nextCursor)

        val ytsSource = SearchSource("yts", "YTS", SearchSourceType.YTS, "https://movies-api.accel.li/api/v2")
        val ytsJson = """
            {
              "status": "ok",
              "data": {
                "movie_count": 45,
                "limit": 20,
                "page_number": 1,
                "movies": [
                  {
                    "id": 1,
                    "title": "Movie",
                    "title_long": "Movie (2024)",
                    "torrents": [{"hash": "ABCDEFABCDEFABCDEFABCDEFABCDEFABCDEFABCD", "quality": "1080p", "size_bytes": 100, "seeds": 5, "peers": 1}]
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals("2", YtsAdapter.parseYtsPage(json, ytsJson, ytsSource, page = 1).nextCursor)
        val ytsLastJson = ytsJson.replace("\"page_number\": 1", "\"page_number\": 3")
        assertNull(YtsAdapter.parseYtsPage(json, ytsLastJson, ytsSource, page = 3).nextCursor)

        // Multi-source repository routing: page 2 only queries sources with cursors & supportsPagination.
        val pagedCalls = mutableListOf<String?>()
        var nonPagedCalls = 0
        val pagedAdapter = object : TorrentSourceAdapter {
            override val supportedType = SearchSourceType.KNABEN
            override val supportsPagination = true
            override suspend fun search(query: String, source: SearchSource): List<MagnetResult> = emptyList()
            override suspend fun searchPage(query: String, source: SearchSource, cursor: String?): SearchPage {
                pagedCalls += cursor
                val hash = if (cursor == null) "1".repeat(40) else "2".repeat(40)
                return SearchPage(
                    results = listOf(
                        MagnetResult(
                            id = "${source.id}:$hash",
                            title = "Hit ${cursor ?: "1"}",
                            magnetUri = "magnet:?xt=urn:btih:$hash",
                            infoHash = hash,
                            sizeBytes = 100L,
                            seeders = 1,
                            leechers = 0,
                            sourceName = source.name,
                            sourceType = source.type,
                        ),
                    ),
                    nextCursor = if (cursor == null) "2" else null,
                )
            }
        }
        val nonPagedAdapter = object : TorrentSourceAdapter {
            override val supportedType = SearchSourceType.MIKAN_RSS
            override val supportsPagination = false
            override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
                nonPagedCalls++
                return emptyList()
            }
        }

        val repo = SearchRepositoryImpl(listOf(pagedAdapter, nonPagedAdapter))
        val sources = listOf(
            SearchSource("k", "Knaben", SearchSourceType.KNABEN, "https://example.com"),
            SearchSource("m", "Mikan", SearchSourceType.MIKAN_RSS, "https://example.com"),
        )
        val p1 = repo.searchPage("dune", sources, emptyMap()).getOrThrow()
        assertEquals(listOf(null), pagedCalls)
        assertEquals(1, nonPagedCalls)
        assertEquals(mapOf("k" to "2"), p1.nextCursors)
        assertTrue(p1.hasMore)

        val p2 = repo.searchPage("dune", sources, p1.nextCursors).getOrThrow()
        assertEquals(listOf(null, "2"), pagedCalls)
        assertEquals(1, nonPagedCalls) // Mikan was NOT re-queried on page 2
        assertTrue(p2.nextCursors.isEmpty())
    }
}
