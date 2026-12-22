package com.mgp.app.data.remote

import com.mgp.app.domain.model.MediaSource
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
}
