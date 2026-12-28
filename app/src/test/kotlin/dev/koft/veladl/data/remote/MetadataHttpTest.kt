package dev.koft.veladl.data.remote

import dev.koft.veladl.data.remote.metadata.BangumiApi
import dev.koft.veladl.data.remote.metadata.BangumiApiClient
import dev.koft.veladl.data.remote.metadata.CinemetaApi
import dev.koft.veladl.data.remote.metadata.ImdbMetadataClient
import dev.koft.veladl.data.remote.metadata.ImdbSuggestionApi
import dev.koft.veladl.data.remote.metadata.METADATA_USER_AGENT
import dev.koft.veladl.data.remote.metadata.MetaTubeApi
import dev.koft.veladl.data.remote.metadata.MetaTubeApiClient
import dev.koft.veladl.data.remote.metadata.MetadataRequestCoordinator
import dev.koft.veladl.data.remote.metadata.MikanApi
import dev.koft.veladl.data.remote.metadata.MikanMetadataClient
import dev.koft.veladl.data.remote.metadata.metadataOkHttpClient
import dev.koft.veladl.data.remote.metadata.metadataRetrofit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MetadataHttpTest {

    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val baseClient = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder()
            .code(code)
            .setHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private fun retrofit() =
        metadataRetrofit(metadataOkHttpClient(baseClient), server.url("/").toString())

    @Test
    fun bangumiApis_useRetrofitPathsHeadersAndPostBody() = runBlocking {
        val api = retrofit().create(BangumiApi::class.java)
        val client = BangumiApiClient(api, json, coordinator = MetadataRequestCoordinator())
        server.enqueue(jsonResponse("""{"id":400602,"name":"葬送のフリーレン","name_cn":"葬送的芙莉莲"}"""))
        val subject = client.fetchSubjectById(400602)
        assertNotNull(subject)
        assertEquals("bgm:400602", subject?.mediaId)
        val subjectReq = server.takeRequest()
        assertEquals("/v0/subjects/400602", subjectReq.target)
        assertEquals("GET", subjectReq.method)
        assertEquals(METADATA_USER_AGENT, subjectReq.headers["User-Agent"])
        assertEquals("application/json", subjectReq.headers["Accept"])

        server.enqueue(jsonResponse("""{"list":[]}"""))
        val legacyRaw = api.searchLegacy("%E8%91%AC%E9%80%81%E7%9A%84%E8%8A%99%E8%8E%89%E8%8E%B2")
        assertEquals("""{"list":[]}""", legacyRaw)
        val legacyReq = server.takeRequest()
        assertEquals(
            "/search/subject/%E8%91%AC%E9%80%81%E7%9A%84%E8%8A%99%E8%8E%89%E8%8E%B2" +
                "?type=2&responseGroup=medium&max_results=5",
            legacyReq.target,
        )
        assertEquals(METADATA_USER_AGENT, legacyReq.headers["User-Agent"])
        assertEquals("application/json", legacyReq.headers["Accept"])

        server.enqueue(jsonResponse("""{"data":[]}"""))
        val raw = api.searchSubjects(limit = 5, payload = """{"keyword":"Dune"}""")
        assertEquals("""{"data":[]}""", raw)
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/v0/search/subjects?limit=5", postReq.target)
        assertEquals("application/json; charset=utf-8", postReq.headers["Content-Type"])
        assertEquals("""{"keyword":"Dune"}""", postReq.body?.utf8())
        assertEquals(METADATA_USER_AGENT, postReq.headers["User-Agent"])
    }

    @Test
    fun bangumiHttpFailure_isMappedToLegacyHttpMessage() = runBlocking {
        val client = BangumiApiClient(retrofit().create(BangumiApi::class.java), json, coordinator = MetadataRequestCoordinator())
        server.enqueue(jsonResponse("""{"title":"not found"}""", code = 404))
        val error = runCatching { client.fetchSubjectById(400602) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals("HTTP 404", error?.message)
    }

    @Test
    fun mikanFetch_usesRetrofitUrlAndExtractsBangumiId() = runBlocking {
        val origin = server.url("/").toString().trimEnd('/')
        val client = MikanMetadataClient(retrofit().create(MikanApi::class.java))

        server.enqueue(MockResponse.Builder().body("""<a href="/Home/Bangumi/3141">show</a>""").build())
        val id = client.fetchBangumiIdByEpisodeHash("A".repeat(40), origin)
        assertEquals("3141", id)
        val req = server.takeRequest()
        assertEquals("/Home/Episode/${"a".repeat(40)}", req.target)
        assertEquals(METADATA_USER_AGENT, req.headers["User-Agent"])

        server.enqueue(MockResponse.Builder().body("<p class=\"bangumi-title\">Show</p>").build())
        val page = client.fetchBangumiPage("3141", origin)
        assertEquals("3141", page?.mikanBangumiId)
        assertEquals("/Home/Bangumi/3141", server.takeRequest().target)
    }

    @Test
    fun imdbFetch_usesSuggestionAndCinemetaRetrofitPaths() = runBlocking {
        val client = ImdbMetadataClient(
            suggestionApi = retrofit().create(ImdbSuggestionApi::class.java),
            cinemetaApi = retrofit().create(CinemetaApi::class.java),
            json = json,
        )

        server.enqueue(
            jsonResponse("""{"d":[{"id":"tt1160419","l":"Dune","qid":"movie","y":2021,"rank":4}]}"""),
        )
        server.enqueue(
            jsonResponse("""{"meta":{"id":"tt1160419","name":"Dune","year":"2021","imdbRating":"8.0"}}"""),
        )
        val media = client.searchVideo("Dune", year = 2021)
        assertEquals("imdb:tt1160419", media?.mediaId)
        val suggestionReq = server.takeRequest()
        assertEquals("/suggestion/d/Dune%202021.json", suggestionReq.target)
        assertEquals(METADATA_USER_AGENT, suggestionReq.headers["User-Agent"])
        val cinemetaReq = server.takeRequest()
        assertEquals("/meta/movie/tt1160419.json", cinemetaReq.target)
        assertEquals("application/json", cinemetaReq.headers["Accept"])
    }

    @Test
    fun metaTubeFetch_sendsBearerAndQueryAndMapsHttpError() = runBlocking {
        val client = MetaTubeApiClient(retrofit().create(MetaTubeApi::class.java), json)
        val origin = server.url("/").toString().trimEnd('/')

        server.enqueue(jsonResponse("""{"data":{"movie_providers":{"JavBus":"https://www.javbus.com"}}}"""))
        assertEquals(1, client.probeProviders(origin, "secret-token"))
        val providersReq = server.takeRequest()
        assertEquals("/v1/providers", providersReq.target)
        assertEquals("Bearer secret-token", providersReq.headers["Authorization"])
        assertEquals(METADATA_USER_AGENT, providersReq.headers["User-Agent"])

        server.enqueue(jsonResponse("""{"data":[]}"""))
        client.searchMovie("SSIS 001", origin, "")
        val searchReq = server.takeRequest()
        assertEquals("/v1/movies/search", searchReq.url.encodedPath)
        assertEquals("SSIS 001", searchReq.url.queryParameter("q"))
        assertEquals("true", searchReq.url.queryParameter("fallback"))
        assertEquals(null, searchReq.headers["Authorization"])

        server.enqueue(jsonResponse("""{"error":"not found"}""", code = 404))
        val error = runCatching { client.probeProviders(origin, "") }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals("HTTP 404", error?.message)
    }

    @Test
    fun metaTubeSearchMovie_chainsDetailEndpoint_andFallsBackOn404() = runBlocking {
        val client = MetaTubeApiClient(retrofit().create(MetaTubeApi::class.java), json)
        val origin = server.url("/").toString().trimEnd('/')

        val searchBody = """
            {
              "data": [
                {
                  "id": "SSIS-001",
                  "number": "SSIS-001",
                  "title": "Search Title",
                  "provider": "JavBus",
                  "release_date": "2021-02-18T00:00:00Z"
                }
              ]
            }
        """.trimIndent()
        val detailBody = """
            {
              "data": {
                "id": "SSIS-001",
                "number": "SSIS-001",
                "title": "Detail Title",
                "provider": "JavBus",
                "maker": "S1",
                "runtime": 150,
                "actors": ["葵つかさ"],
                "genres": ["单体作品"],
                "preview_images": ["https://pics.example.com/a.jpg"]
              }
            }
        """.trimIndent()

        server.enqueue(jsonResponse(searchBody))
        server.enqueue(jsonResponse(detailBody))
        val rich = client.searchMovie("SSIS-001", origin, "tok")
        val req1 = server.takeRequest()
        val req2 = server.takeRequest()
        assertEquals("/v1/movies/search", req1.url.encodedPath)
        assertEquals("/v1/movies/JavBus/SSIS-001", req2.url.encodedPath)
        assertEquals("true", req2.url.queryParameter("lazy"))
        assertEquals("Bearer tok", req2.headers["Authorization"])
        assertEquals("SSIS-001 Detail Title", rich?.title)
        assertEquals("S1", rich?.studio)
        assertEquals(150, rich?.runtimeMinutes)
        assertEquals(listOf("葵つかさ"), rich?.actors)
        assertEquals(listOf("单体作品"), rich?.genres)
        assertEquals(1, rich?.previewImages?.size)

        // Detail endpoint returning 404 gracefully falls back to search hit.
        server.enqueue(jsonResponse(searchBody))
        server.enqueue(jsonResponse("""{"error":"not found"}""", code = 404))
        val fallback = client.searchMovie("SSIS-001", origin, "")
        server.takeRequest()
        server.takeRequest()
        assertNotNull(fallback)
        assertEquals("SSIS-001 Search Title", fallback?.title)
        assertEquals("2021-02-18", fallback?.releaseDate)
    }
}
