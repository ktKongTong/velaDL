import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { EMPTY_RSS, wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "mikan_rss";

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

  it("parses raw XML with nested <torrent> element and entity decoding", async () => {
    const hash = "b".repeat(40);
    const xml = wrapRss(`<item>
      <title>Tom &amp; Jerry &#39;EP02&#39;</title>
      <link>https://mikanani.me/Home/Episode/${hash}</link>
      <torrent xmlns="https://mikanani.me/0.1/">
        <contentLength>524288000</contentLength>
        <pubDate>2026-12-21T20:55:54.668</pubDate>
      </torrent>
      <enclosure type="application/x-bittorrent" length="0" url="https://mikanani.me/Download/test.torrent" />
    </item>`);
    const url = "https://mikanani.me/RSS/Search?searchstr=tom";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://mikanani.me" },
      query: "tom",
    });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].title).toBe("Tom & Jerry 'EP02'");
    expect(res.items[0].infoHash).toBe(hash);
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(524288000);
    expect(res.items[0].torrentUrl).toBe("https://mikanani.me/Download/test.torrent");
    expect(res.items[0].sortMetrics?.publishedAtEpochMs).toBe(1797857754668);
  });

  it("resolves bare origin baseUrl to /RSS/Search", async () => {
    const bridge = createMockBridge({
      "GET https://mikanani.me/RSS/Search?searchstr=frieren": EMPTY_RSS,
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://mikanani.me" },
      query: "frieren",
    });
    expect(res.items).toEqual([]);
  });
});
