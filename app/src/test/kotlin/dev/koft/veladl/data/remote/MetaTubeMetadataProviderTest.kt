package dev.koft.veladl.data.remote

import dev.koft.veladl.data.remote.metadata.MetaTubeApiClient
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaTubeMetadataProviderTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun parseSearchResponse_forwardsSourceUrlAndDisablesAutoCropOnPrimary() {
        val raw = """
            {
              "data": [
                {
                  "provider": "JavBus",
                  "id": "SNOS-334",
                  "number": "SNOS-334",
                  "title": "Sample Title",
                  "thumb_url": "https://cdn.example.com/small.jpg",
                  "cover_url": "https://cdn.example.com/cover.jpg",
                  "score": 4.5,
                  "release_date": "2026-10-01"
                }
              ]
            }
        """.trimIndent()

        val media = MetaTubeApiClient.parseSearchResponse(
            json = json,
            raw = raw,
            queryCode = "SNOS-334",
            origin = "https://mt.example.com",
        )
        assertNotNull(media)
        val cover = media!!.coverUrl!!
        val backdrop = media.backdropUrl!!

        assertTrue(cover.startsWith("https://mt.example.com/v1/images/primary/JavBus/SNOS-334?"))
        assertTrue(cover.contains("url=https%3A%2F%2Fcdn.example.com%2Fsmall.jpg"))
        assertTrue(cover.contains("ratio=-1"))
        assertTrue(cover.contains("pos=-1"))
        assertTrue(cover.contains("auto=false"))
        assertTrue(cover.contains("quality=85"))

        assertTrue(backdrop.startsWith("https://mt.example.com/v1/images/backdrop/JavBus/SNOS-334?"))
        assertTrue(backdrop.contains("url=https%3A%2F%2Fcdn.example.com%2Fcover.jpg"))
        assertTrue(backdrop.contains("quality=85"))
        assertFalse(backdrop.contains("auto=false"))
    }

    @Test
    fun parseDetailResponse_fallsBackGracefullyWhenSourceImageUrlsMissing() {
        val fallback = MetaTubeApiClient.parseSearchResponse(
            json = json,
            raw = """
                {
                  "data": [
                    {
                      "provider": "FANZA",
                      "id": "abc00123",
                      "number": "ABC-123",
                      "title": "No Url Title"
                    }
                  ]
                }
            """.trimIndent(),
            queryCode = "ABC-123",
            origin = "https://mt.example.com",
        )!!

        val detail = MetaTubeApiClient.parseDetailResponse(
            json = json,
            raw = """
                {
                  "data": {
                    "provider": "FANZA",
                    "id": "abc00123",
                    "number": "ABC-123",
                    "title": "Detail Title",
                    "big_cover_url": "https://cdn.example.com/big.jpg"
                  }
                }
            """.trimIndent(),
            origin = "https://mt.example.com",
            fallback = fallback,
        )!!

        assertEquals(
            "https://mt.example.com/v1/images/primary/FANZA/abc00123?url=https%3A%2F%2Fcdn.example.com%2Fbig.jpg&quality=85",
            detail.coverUrl,
        )
        assertFalse(fallback.coverUrl!!.contains("url="))
        assertFalse(fallback.coverUrl!!.contains("auto=false"))
        assertTrue(fallback.coverUrl!!.contains("quality=85"))
    }
}
