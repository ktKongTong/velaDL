package com.mgp.app.data.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceAdaptersTest {

    @Test
    fun parseXmlToJson_returnsGenericTreeForNyaaMikanAndTorznab() {
        assertTrue(parseXmlToJson("   ").isEmpty())

        val htmlThrown = runCatching { parseXmlToJson("<!DOCTYPE html><html><body>blocked</body></html>") }.isFailure
        assertTrue("HTML input should be rejected", htmlThrown)

        val nyaaXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:nyaa="https://nyaa.si/xmlns/nyaa">
              <channel>
                <item>
                  <title><![CDATA[[SubsPlease] Frieren - 01 (1080p) [ABC].mkv]]></title>
                  <link>https://nyaa.si/download/12345.torrent</link>
                  <nyaa:seeders>150</nyaa:seeders>
                  <nyaa:leechers>10</nyaa:leechers>
                  <nyaa:infoHash>AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA</nyaa:infoHash>
                  <nyaa:categoryId>1_2</nyaa:categoryId>
                  <nyaa:category>Anime - English-translated</nyaa:category>
                  <nyaa:size>1.4 GiB</nyaa:size>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val nyaaTree = parseXmlToJson(nyaaXml)
        assertEquals("rss", nyaaTree["tag"]?.jsonPrimitive?.content)
        val nyaaAttrs = nyaaTree["attrs"]?.jsonObject!!
        assertEquals("2.0", nyaaAttrs["version"]?.jsonPrimitive?.content)
        assertEquals("", nyaaTree["text"]?.jsonPrimitive?.content)

        val channel = (nyaaTree["children"] as JsonArray)[0] as JsonObject
        assertEquals("channel", channel["tag"]?.jsonPrimitive?.content)
        val item = (channel["children"] as JsonArray)[0] as JsonObject
        assertEquals("item", item["tag"]?.jsonPrimitive?.content)
        val itemChildren = (item["children"] as JsonArray).map { it as JsonObject }
        val byTag = itemChildren.associateBy { it["tag"]?.jsonPrimitive?.content }
        assertEquals("[SubsPlease] Frieren - 01 (1080p) [ABC].mkv", byTag["title"]?.get("text")?.jsonPrimitive?.content)
        assertEquals("150", byTag["nyaa:seeders"]?.get("text")?.jsonPrimitive?.content)
        assertEquals("1_2", byTag["nyaa:categoryId"]?.get("text")?.jsonPrimitive?.content)

        val mikanXml = """
            <rss version="2.0">
              <channel>
                <item>
                  <title>Mikan Anime Ep 02</title>
                  <torrent xmlns="https://mikanani.me/0.1/">
                    <contentLength>524288000</contentLength>
                    <pubDate>2026-12-21T20:55:54.668</pubDate>
                  </torrent>
                  <enclosure type="application/x-bittorrent" length="0" url="https://mikanani.me/Download/test.torrent" />
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val mikanItem = (((parseXmlToJson(mikanXml)["children"] as JsonArray)[0] as JsonObject)["children"] as JsonArray)[0] as JsonObject
        val mikanChildren = (mikanItem["children"] as JsonArray).map { it as JsonObject }
        val torrentNode = mikanChildren.first { it["tag"]?.jsonPrimitive?.content == "torrent" }
        val torrentKids = (torrentNode["children"] as JsonArray).map { it as JsonObject }
        assertEquals(
            "524288000",
            torrentKids.first { it["tag"]?.jsonPrimitive?.content == "contentLength" }["text"]?.jsonPrimitive?.content,
        )
        val encNode = mikanChildren.first { it["tag"]?.jsonPrimitive?.content == "enclosure" }
        assertEquals(
            "https://mikanani.me/Download/test.torrent",
            encNode["attrs"]?.jsonObject?.get("url")?.jsonPrimitive?.content,
        )

        val torznabXml = """
            <rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed">
              <channel>
                <item>
                  <title>Torznab Release</title>
                  <torznab:attr name="seeders" value="25" />
                  <torznab:attr name="category" value="5070" />
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val torznabItem = (((parseXmlToJson(torznabXml)["children"] as JsonArray)[0] as JsonObject)["children"] as JsonArray)[0] as JsonObject
        val torznabAttrs = (torznabItem["children"] as JsonArray)
            .map { it as JsonObject }
            .filter { it["tag"]?.jsonPrimitive?.content == "torznab:attr" }
            .associate {
                it["attrs"]!!.jsonObject["name"]!!.jsonPrimitive.content to
                    it["attrs"]!!.jsonObject["value"]!!.jsonPrimitive.content
            }
        assertEquals("25", torznabAttrs["seeders"])
        assertEquals("5070", torznabAttrs["category"])
    }

    @Test
    fun dateHashAndHumanSizeHelpers_workAsExpected() {
        assertEquals(
            parseRssPubDateEpochMs("2026-12-21T20:55:54.668"),
            parseRssPubDateEpochMs("2026-12-21T12:55:54.668Z"),
        )
        assertTrue((parseRssPubDateEpochMs("Mon, 21 Dec 2026 12:55:54 GMT") ?: 0L) > 0L)
        assertNull(extractInfoHash("magnet:?xt=urn:btih:short"))
        assertEquals(
            "0000000000000000000000000000000000000000",
            extractInfoHash("magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
        )
        assertTrue(parseHumanSize("2.5 GiB") > 2_500_000_000L)
    }
}
