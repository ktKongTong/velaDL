package dev.koft.veladl.data.remote

import dev.koft.veladl.data.media.DefaultMediaMetadataResolver
import dev.koft.veladl.data.media.MetadataLookupContext
import dev.koft.veladl.data.media.MetadataLookupResult
import dev.koft.veladl.data.media.MetadataProvider
import dev.koft.veladl.data.remote.metadata.BangumiApiClient
import dev.koft.veladl.data.remote.metadata.ImdbMetadataClient
import dev.koft.veladl.data.remote.metadata.MetaTubeApiClient
import dev.koft.veladl.data.remote.metadata.MikanMetadataClient
import dev.koft.veladl.domain.media.AdultReleaseCodeExtractor
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.MediaSource
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MediaMetadataProvidersTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun mikanEpisodeAndBangumiHtml_extractDistinctBgmSubjectIdAndFallback() {
        val episodeHtml = """
            <html>
              <body>
                <p class="bangumi-title">
                  <a href="/Home/Bangumi/3141" class="w-other-c">葬送的芙莉莲</a>
                </p>
              </body>
            </html>
        """.trimIndent()
        assertEquals("3141", MikanMetadataClient.parseBangumiIdFromEpisodeHtml(episodeHtml))

        val episodeWithSubgroupFragmentHtml = """
            <p class="bangumi-title">
              <a target="_blank" class="w-other-c" style="color:#555" href="/Home/Bangumi/4059#12">FX&#x6218;&#x58EB;&#x4E45;&#x7559;&#x7F8E;</a>
            </p>
        """.trimIndent()
        assertEquals("4059", MikanMetadataClient.parseBangumiIdFromEpisodeHtml(episodeWithSubgroupFragmentHtml))

        val fxBangumiHtml = """
            <div class="bangumi-poster" style="background-image: url('/images/Bangumi/202610/fd74ed32.jpg?width=400&height=560&format=webp');"></div>
            <p class="bangumi-title">FX&#x6218;&#x58EB;&#x4E45;&#x7559;&#x7F8E; <a href="/RSS/Bangumi?bangumiId=4059" class="mikan-rss"></a></p>
            <p class="bangumi-info">Bangumi番组计划链接：<br /><a class="w-other-c" target="_blank" href="https://bgm.tv/subject/622288">https://bgm.tv/subject/622288</a></p>
        """.trimIndent()
        val fxPage = MikanMetadataClient.parseBangumiPageHtml(fxBangumiHtml, "4059", "https://mikanani.me")
        assertEquals(622288L, fxPage.bgmSubjectId)
        assertEquals("FX战士久留美", fxPage.fallbackMedia?.title)
        assertEquals(
            "https://mikanani.me/images/Bangumi/202610/fd74ed32.jpg?width=400&height=560&format=webp",
            fxPage.fallbackMedia?.coverUrl,
        )

        val bangumiHtml = """
            <html>
              <body>
                <div class="bangumi-poster" style="background-image: url('/images/Bangumi/202310/frieren.jpg');"></div>
                <p class="bangumi-title">葬送的芙莉莲</p>
                <p class="bangumi-info">
                  Bangumi番组计划链接：<a href="https://bgm.tv/subject/400602" target="_blank">https://bgm.tv/subject/400602</a>
                </p>
              </body>
            </html>
        """.trimIndent()
        val page = MikanMetadataClient.parseBangumiPageHtml(
            html = bangumiHtml,
            mikanBangumiId = "3141",
            origin = "https://mikanani.me",
        )
        // Crucial invariant: mikanBangumiId (3141) != bgmSubjectId (400602)
        assertEquals("3141", page.mikanBangumiId)
        assertEquals(400602L, page.bgmSubjectId)
        assertNotNull(page.fallbackMedia)
        assertEquals("mikan:3141", page.fallbackMedia?.mediaId)
        assertEquals("葬送的芙莉莲", page.fallbackMedia?.title)
        assertEquals("https://mikanani.me/images/Bangumi/202310/frieren.jpg", page.fallbackMedia?.coverUrl)
        assertEquals(MediaSource.MIKAN, page.fallbackMedia?.source)
    }

    @Test
    fun bangumiSubjectAndSearchParsing_preferChineseNameAndRejectNoiseMatches() {
        val subjectJson = """
            {
              "id": 400602,
              "name": "葬送のフリーレン",
              "name_cn": "葬送的芙莉莲",
              "date": "2023-09-29",
              "summary": "打倒魔王之后的勇者一行人……",
              "total_episodes": 28,
              "images": {
                "common": "https://lain.bgm.tv/r/400/pic/cover/l/13/c5/400602_ZI8Y9.jpg",
                "large": "https://lain.bgm.tv/pic/cover/l/13/c5/400602_ZI8Y9.jpg"
              },
              "rating": {
                "score": 8.5
              }
            }
        """.trimIndent()
        val subject = BangumiApiClient.parseSubjectJson(json, subjectJson)
        assertNotNull(subject)
        assertEquals("bgm:400602", subject?.mediaId)
        assertEquals("葬送的芙莉莲", subject?.title)
        assertEquals("葬送のフリーレン", subject?.originalTitle)
        assertEquals(2023, subject?.year)
        assertEquals(8.5, subject?.rating ?: 0.0, 0.001)
        assertEquals(28, subject?.totalEpisodes)
        assertEquals("https://bgm.tv/subject/400602", subject?.subjectUrl)

        val searchJson = """
            {
              "total": 2,
              "data": [
                {
                  "id": 111,
                  "name": "Something Totally Unrelated",
                  "name_cn": "完全无关的作品",
                  "date": "2020-01-01"
                },
                {
                  "id": 400602,
                  "name": "葬送のフリーレン",
                  "name_cn": "葬送的芙莉莲",
                  "date": "2023-09-29"
                }
              ]
            }
        """.trimIndent()
        val matched = BangumiApiClient.parseSearchResponse(json, searchJson, "葬送的芙莉莲")
        assertEquals("bgm:400602", matched?.mediaId)

        val noMatch = BangumiApiClient.parseSearchResponse(json, searchJson, "Interstellar")
        assertNull(noMatch)
    }

    @Test
    fun bangumiV0SearchParsing_matchesEnglishAndRomajiInfoboxAliases() {
        val searchJson = """
            {
              "data": [
                {
                  "id": 622288,
                  "name": "FX戦士くるみちゃん",
                  "name_cn": "FX战士久留美",
                  "date": "2026-10-01",
                  "rating": { "score": 7.8 },
                  "images": { "common": "https://lain.bgm.tv/r/400/pic/cover/l/d3/99/622288_nmbC3.jpg" },
                  "infobox": [
                    {
                      "key": "别名",
                      "value": [
                        { "v": "FX Fighter Kurumi-chan" },
                        { "v": "FX Senshi Kurumi-chan" }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val matched = BangumiApiClient.parseSearchResponse(json, searchJson, "FX Fighter Kurumi chan", season = 1)
        assertEquals("bgm:622288", matched?.mediaId)
        assertEquals("FX战士久留美", matched?.title)
        assertEquals(2026, matched?.year)
        assertEquals(7.8, matched?.rating ?: 0.0, 0.01)

        val matchedRomaji = BangumiApiClient.parseSearchResponse(json, searchJson, "FX Senshi Kurumi-chan", season = 1)
        assertEquals("bgm:622288", matchedRomaji?.mediaId)
    }

    @Test
    fun mikanOriginNormalization_keepsCustomMirrorHostAndScheme() {
        assertEquals(
            "https://mikanime.tv",
            MikanMetadataClient.normalizeOrigin("https://mikanime.tv/RSS/Search"),
        )
        assertEquals(
            "https://mikanani.me",
            MikanMetadataClient.normalizeOrigin("not-a-url"),
        )
    }

    @Test
    fun bangumiLegacySearchParsing_upgradesHttpCoverToHttpsAndMatchesSeason() {
        val legacyJson = """
            {
              "results": 2,
              "list": [
                {
                  "id": 400602,
                  "name": "葬送のフリーレン",
                  "name_cn": "葬送的芙莉莲",
                  "summary": "魔法使芙莉莲",
                  "eps_count": 28,
                  "air_date": "",
                  "images": {
                    "large": "http://lain.bgm.tv/pic/cover/l/13/c5/400602_ZI8Y9.jpg",
                    "common": "http://lain.bgm.tv/pic/cover/c/13/c5/400602_ZI8Y9.jpg"
                  }
                },
                {
                  "id": 515759,
                  "name": "葬送のフリーレン 第2期",
                  "name_cn": "葬送的芙莉莲 第二季",
                  "summary": "第二季简介",
                  "eps_count": 10,
                  "air_date": "",
                  "images": {
                    "large": "http://lain.bgm.tv/pic/cover/l/0b/24/515759_qA1Zc.jpg"
                  }
                }
              ]
            }
        """.trimIndent()

        val s1 = BangumiApiClient.parseLegacySearchResponse(json, legacyJson, "葬送的芙莉莲", season = 1)
        assertEquals("bgm:400602", s1?.mediaId)
        assertEquals("https://lain.bgm.tv/pic/cover/c/13/c5/400602_ZI8Y9.jpg", s1?.coverUrl)
        assertEquals(28, s1?.totalEpisodes)

        val s2 = BangumiApiClient.parseLegacySearchResponse(json, legacyJson, "葬送的芙莉莲", season = 2)
        assertEquals("bgm:515759", s2?.mediaId)
        assertEquals("https://lain.bgm.tv/pic/cover/l/0b/24/515759_qA1Zc.jpg", s2?.coverUrl)
        assertEquals(10, s2?.totalEpisodes)

        val unspecified = BangumiApiClient.parseLegacySearchResponse(json, legacyJson, "葬送的芙莉莲", season = null)
        assertEquals("bgm:400602", unspecified?.mediaId)
    }

    @Test
    fun imdbSuggestionAndCinemetaParsing_handlesMoviesSeriesPostersAndSkipsNonVideo() {
        assertEquals("d", ImdbMetadataClient.resolveSuggestionBucket("Dune 2021"))
        assertEquals("x", ImdbMetadataClient.resolveSuggestionBucket("沙丘"))
        assertEquals(
            "https://m.media-amazon.com/images/M/abc._V1_SX400_.jpg",
            ImdbMetadataClient.optimizePosterUrl("https://m.media-amazon.com/images/M/abc._V1_.jpg"),
        )

        val duneJson = """
            {
              "d": [
                {
                  "id": "in0000274",
                  "l": "Dune",
                  "s": "Franchise"
                },
                {
                  "id": "tt0087182",
                  "l": "Dune",
                  "qid": "movie",
                  "y": 1984,
                  "rank": 1200,
                  "i": { "imageUrl": "https://m.media-amazon.com/images/M/dune1984._V1_.jpg" }
                },
                {
                  "id": "tt1160419",
                  "l": "Dune",
                  "qid": "movie",
                  "y": 2021,
                  "rank": 4,
                  "i": { "imageUrl": "https://m.media-amazon.com/images/M/dune2021._V1_.jpg" }
                }
              ]
            }
        """.trimIndent()
        val matched2021 = ImdbMetadataClient.parseSuggestionResponse(json, duneJson, "Dune", year = 2021, season = null)
        assertEquals("tt1160419", matched2021?.imdbId)
        assertEquals(2021, matched2021?.year)
        assertEquals("https://m.media-amazon.com/images/M/dune2021._V1_SX400_.jpg", matched2021?.coverUrl)

        val cinemetaJson = """
            {
              "meta": {
                "id": "tt1160419",
                "type": "movie",
                "name": "Dune",
                "year": "2021",
                "imdbRating": "8.0",
                "description": "A noble family becomes embroiled in a war for control.",
                "poster": "https://images.metahub.space/poster/small/tt1160419/img"
              }
            }
        """.trimIndent()
        val enriched = ImdbMetadataClient.parseCinemetaMetaResponse(json, cinemetaJson, matched2021)
        assertNotNull(enriched)
        assertEquals("imdb:tt1160419", enriched?.mediaId)
        assertEquals(MediaSource.IMDB, enriched?.source)
        assertEquals(8.0, enriched?.rating ?: 0.0, 0.001)
        assertEquals("https://www.imdb.com/title/tt1160419/", enriched?.subjectUrl)
        assertEquals(matched2021?.coverUrl, enriched?.coverUrl)
        assertEquals("A noble family becomes embroiled in a war for control.", enriched?.summary)

        val tvJson = """
            {
              "d": [
                { "id": "in0000274", "l": "Breaking Bad", "s": "Franchise" },
                { "id": "tt0903747", "l": "Breaking Bad", "qid": "tvSeries", "y": 2008, "rank": 74 }
              ]
            }
        """.trimIndent()
        val tvMatch = ImdbMetadataClient.parseSuggestionResponse(json, tvJson, "Breaking Bad", season = 1)
        assertEquals("tt0903747", tvMatch?.imdbId)
        assertEquals(true, tvMatch?.isSeries)

        val unrelated = ImdbMetadataClient.parseSuggestionResponse(json, tvJson, "Interstellar", year = 2014)
        assertNull(unrelated)
    }

    @Test
    fun metaTubeApiClient_extractsCodesAndParsesSearchAndProviders() {
        assertEquals("SSIS-001", AdultReleaseCodeExtractor.extract("[FHD] SSIS-001 1080p.mp4"))
        assertEquals("FC2-PPV-1234567", AdultReleaseCodeExtractor.extract("FC2 PPV 1234567 uncensored"))
        assertEquals("010123-001", AdultReleaseCodeExtractor.extract("1Pondo 010123_001 1080p"))
        assertEquals("IPX-416", AdultReleaseCodeExtractor.extract("IPX-416-U"))
        assertEquals("ABP-893", AdultReleaseCodeExtractor.extract("hhd800.com@ABP-893_UNCENSORED_LEAKED.mp4"))
        assertEquals("SSNI-643", AdultReleaseCodeExtractor.extract("xxfhd.com_原版首发_SSNI-643.mp4"))
        assertEquals("SMBD-44", AdultReleaseCodeExtractor.extract("SMBD-44 無碼 S Model 44"))
        assertEquals("DSVR-2028", AdultReleaseCodeExtractor.extract("DSVR-2028.8K"))
        assertEquals("T28-464", AdultReleaseCodeExtractor.extract("T28-464 Uncensored Leaked"))
        assertEquals("010123-612", AdultReleaseCodeExtractor.extract("98491_3xplanet_1pondo_010123_612.mp4"))
        assertEquals("SMBD-44", AdultReleaseCodeExtractor.extract("SMBD-44.mp4"))
        assertEquals("SMBD-44", AdultReleaseCodeExtractor.extract("SMBD-44.8K.mkv"))
        assertEquals("FC2-PPV-1234567", AdultReleaseCodeExtractor.extract("FC2-PPV-1234567_UNCENSORED"))
        assertEquals("FC2-PPV-1234567", AdultReleaseCodeExtractor.extract("hhd800.com_FC2-PPV-1234567"))
        assertEquals("FC2-PPV-1234", AdultReleaseCodeExtractor.extract("FC2-PPV-1234.mp4"))
        assertNull(AdultReleaseCodeExtractor.extract("SMBD-44.1"))
        assertNull(AdultReleaseCodeExtractor.extract("S01-001.1080p.mkv"))
        assertNull(AdultReleaseCodeExtractor.extract("EURO-2024.1080p.HDTV.x264"))
        assertNull(AdultReleaseCodeExtractor.extract("LIVE-2025.1080p.WEB-DL.mkv"))
        assertNull(AdultReleaseCodeExtractor.extract("FIFA-2024.mp4"))
        assertNull(AdultReleaseCodeExtractor.extract("NEWS-2024.1080p.HDTV.x264"))
        assertNull(AdultReleaseCodeExtractor.extract("RFC-2616 HTTP Specification"))
        assertNull(AdultReleaseCodeExtractor.extract("ISO-27001 Documentation"))
        assertNull(AdultReleaseCodeExtractor.extract("Ubuntu 24.04.1 LTS Desktop amd64.iso"))
        assertNull(AdultReleaseCodeExtractor.extract("KMS-2038 & Digital & Online Activation Suite"))
        assertNull(AdultReleaseCodeExtractor.extract("Xbox-DEV-2026-10-Microsoft-GDKX-10.0.26100.9661"))
        assertNull(AdultReleaseCodeExtractor.extract("Red Dead Redemption - [XBOX-360] [RF]"))
        assertNull(AdultReleaseCodeExtractor.extract("Captain Marleau - S02E01 - HDTV-720p.mkv"))
        assertEquals(
            "https://example.com",
            MetaTubeApiClient.normalizeBaseUrl("example.com/"),
        )
        assertEquals(
            "http://192.168.1.50:8080",
            MetaTubeApiClient.normalizeBaseUrl("http://192.168.1.50:8080/"),
        )

        val providersJson = """
            {"data":{"movie_providers":{"JavBus":"https://www.javbus.com","JAV321":"https://www.jav321.com"}}}
        """.trimIndent()
        assertEquals(2, MetaTubeApiClient.parseProvidersCount(json, providersJson))

        val searchJson = """
            {
              "data": [
                {
                  "id": "SSIS-001",
                  "number": "SSIS-001",
                  "title": "Sample Title A",
                  "provider": "JavBus",
                  "homepage": "https://www.javbus.com/ja/SSIS-001",
                  "score": 0,
                  "release_date": "2021-02-18T00:00:00Z"
                },
                {
                  "id": "ssis00001",
                  "number": "SSIS-001",
                  "title": "Sample Title B",
                  "provider": "JAV321",
                  "homepage": "https://www.jav321.com/video/ssis00001",
                  "score": 4.5,
                  "actors": ["葵つかさ"],
                  "release_date": "2021-02-18T00:00:00Z"
                }
              ]
            }
        """.trimIndent()
        val match = MetaTubeApiClient.parseSearchResponse(
            json = json,
            raw = searchJson,
            queryCode = "SSIS-001",
            origin = "https://mt.example.com",
        )
        assertNotNull(match)
        assertEquals("metatube:JAV321:ssis00001", match?.mediaId)
        assertEquals(MediaSource.METATUBE, match?.source)
        assertEquals(9.0, match?.rating ?: 0.0, 0.001)
        assertEquals(2021, match?.year)
        assertEquals("https://mt.example.com/v1/images/primary/JAV321/ssis00001?ratio=-1&pos=-1&auto=false&quality=85", match?.coverUrl)
        assertEquals("演员：葵つかさ", match?.summary)
    }

    @Test
    fun metaTubeParseDetailResponse_extractsFullMetadataAndProxiedPreviews() {
        val fallback = MediaInfo(
            mediaId = "metatube:JavBus:SNOS-535",
            title = "SNOS-535 Fallback Title",
            coverUrl = "https://mt.example.com/v1/images/primary/JavBus/SNOS-535",
            summary = "演员：旧演员",
            source = MediaSource.METATUBE,
        )
        val detailJson = """
            {
              "data": {
                "provider": "JavBus",
                "id": "SNOS-535",
                "number": "SNOS-535",
                "title": "Sample Full Movie",
                "summary": "Full synopsis text",
                "director": "山田太郎",
                "actors": ["演员A", "演员B"],
                "maker": "S1 NO.1 STYLE",
                "label": "S1",
                "series": "测试系列",
                "genres": ["单体作品", "高清"],
                "runtime": 120,
                "score": 4.2,
                "release_date": "2024-03-19T00:00:00Z",
                "homepage": "https://www.javbus.com/SNOS-535",
                "preview_images": [
                  "https://pics.example.com/01.jpg",
                  "http://pics.example.com/02.jpg",
                  "not-a-url"
                ]
              }
            }
        """.trimIndent()

        val parsed = MetaTubeApiClient.parseDetailResponse(
            json = json,
            raw = detailJson,
            origin = "https://mt.example.com",
            fallback = fallback,
        )
        assertNotNull(parsed)
        assertEquals("SNOS-535", parsed?.code)
        assertEquals("SNOS-535 Sample Full Movie", parsed?.title)
        assertEquals("https://mt.example.com/v1/images/primary/JavBus/SNOS-535?ratio=-1&pos=-1&auto=false&quality=85", parsed?.coverUrl)
        assertEquals("https://mt.example.com/v1/images/backdrop/JavBus/SNOS-535?quality=85", parsed?.backdropUrl)
        assertEquals("2024-03-19", parsed?.releaseDate)
        assertEquals(2024, parsed?.year)
        assertEquals(120, parsed?.runtimeMinutes)
        assertEquals(8.4, parsed?.rating ?: 0.0, 0.001)
        assertEquals("Full synopsis text", parsed?.summary)
        assertEquals(listOf("演员A", "演员B"), parsed?.actors)
        assertEquals("山田太郎", parsed?.director)
        assertEquals("S1 NO.1 STYLE", parsed?.studio)
        assertEquals("S1", parsed?.label)
        assertEquals("测试系列", parsed?.series)
        assertEquals(listOf("单体作品", "高清"), parsed?.genres)
        assertEquals(
            listOf(
                "https://mt.example.com/v1/images/backdrop/JavBus/SNOS-535?url=https%3A%2F%2Fpics.example.com%2F01.jpg",
                "https://mt.example.com/v1/images/backdrop/JavBus/SNOS-535?url=http%3A%2F%2Fpics.example.com%2F02.jpg",
            ),
            parsed?.previewImages,
        )
    }

    @Test
    fun defaultMediaMetadataResolver_dispatchesRegisteredProvidersByStrategy() = runBlocking {
        val fakeBookMedia = MediaInfo(
            mediaId = "book:9780134685991",
            title = "Effective Java",
            source = MediaSource.IMDB,
        )
        val bookProvider = object : MetadataProvider {
            override val supportedStrategies: Set<String> = setOf("book")
            override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle): String? =
                "book:${result.infoHash}"
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                context: MetadataLookupContext,
            ): MetadataLookupResult = MetadataLookupResult.Found(fakeBookMedia)
        }
        val resolver = DefaultMediaMetadataResolver(listOf(bookProvider))
        val bookResult = MagnetResult(
            id = "b1",
            title = "Effective Java 3rd Edition.pdf",
            magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            infoHash = "0123456789abcdef0123456789abcdef01234567",
            sizeBytes = 1024L,
            seeders = 1,
            leechers = 0,
            sourceId = "knaben",
            sourceName = "Knaben",
            enrichStrategy = "book",
        )
        val otherResult = bookResult.copy(id = "o1", enrichStrategy = "other")
        val parsed = ParsedReleaseTitle(rawTitle = bookResult.title, cleanTitle = null, mediaKey = null)

        assertEquals(true, resolver.supports(bookResult, parsed))
        assertEquals("book:${bookResult.infoHash}", resolver.cacheKey(bookResult, parsed))
        assertEquals(MetadataLookupResult.Found(fakeBookMedia), resolver.resolve(bookResult, parsed))
        assertEquals(false, resolver.supports(otherResult, parsed))
        assertEquals(MetadataLookupResult.NotFound, resolver.resolve(otherResult, parsed))
    }
}
