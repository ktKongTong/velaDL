import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { EMPTY_RSS, wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "nyaa_rss";

interface Bundle {
  search(req: unknown): Promise<PluginSearchPage>;
  loadDetail?: unknown;
}

describe(ID, () => {
  it("exposes search() without loadDetail() and drops legacy host.* calls", async () => {
    const ns = await loadPluginBundle<Bundle>(ID);
    expect(typeof ns.search).toBe("function");
    expect(ns.loadDetail).toBeUndefined();
    expect(readPluginBundleSource(ID)).not.toContain("host.");
  });

  it("parses raw XML with txml including CDATA, entities, and nyaa:* fields", async () => {
    const xml = wrapRss(
      `<item>
        <title><![CDATA[[SubsPlease] Frieren & Friends '01' (1080p).mkv]]></title>
        <link>https://nyaa.si/download/12345.torrent</link>
        <nyaa:seeders>150</nyaa:seeders>
        <nyaa:leechers>10</nyaa:leechers>
        <nyaa:infoHash>${"A".repeat(40)}</nyaa:infoHash>
        <nyaa:categoryId>1_2</nyaa:categoryId>
        <nyaa:size>1.4 GiB</nyaa:size>
        <pubDate>Mon, 21 Dec 2026 12:55:54 GMT</pubDate>
      </item>`,
      `xmlns:nyaa="https://nyaa.si/xmlns/nyaa"`,
    );
    const url = "https://nyaa.si/?page=rss&q=frieren";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://nyaa.si" },
      query: "frieren",
    });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toBe("a".repeat(40));
    expect(res.items[0].title).toBe("[SubsPlease] Frieren & Friends '01' (1080p).mkv");
    expect(res.items[0].torrentUrl).toBe("https://nyaa.si/download/12345.torrent");
    expect(res.items[0].sortMetrics?.seeders).toBe(150);
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(1503238553);
    expect(res.items[0].category).toBe("anime");
    expect(res.items[0].enrichStrategy).toBe("anime");
  });

  it("resolves bare mirror origin and surfaces HTTP failures", async () => {
    const mirror = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({ "GET https://nyaa.land/?page=rss&q=frieren": EMPTY_RSS }),
    );
    const emptyRes = await mirror.search({
      source: { id: ID, baseUrl: "https://nyaa.land/" },
      query: "frieren",
    });
    expect(emptyRes.items).toEqual([]);

    const fail = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        "GET https://nyaa.si/?page=rss&q=frieren": {
          status: 503,
          statusText: "Service Unavailable",
          body: "busy",
        },
      }),
    );
    await expect(
      fail.search({ source: { id: ID, baseUrl: "https://nyaa.si" }, query: "frieren" }),
    ).rejects.toThrow(/HTTP 503/);
  });
});
