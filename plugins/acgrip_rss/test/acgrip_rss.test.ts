import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { EMPTY_RSS, wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "acgrip_rss";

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

  it("resolves bare origin baseUrl to /.xml endpoint", async () => {
    const bridge = createMockBridge({
      "GET https://acg.rip/.xml?term=frieren": EMPTY_RSS,
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://acg.rip" },
      query: "frieren",
    });
    expect(res.items).toEqual([]);
    expect(res.nextCursor).toBeNull();
  });

  it("parses RSS item entries and surfaces HTTP failures", async () => {
    const xml = wrapRss(`<item>
      <title>[SubsPlease] Frieren - 01 (1080p).mkv</title>
      <enclosure url="https://acg.rip/t/1.torrent" length="1073741824" type="application/x-bittorrent" />
      <pubDate>Mon, 21 Dec 2026 12:55:54 GMT</pubDate>
    </item>`);
    const ok = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({ "GET https://acg.rip/.xml?term=frieren": xml }),
    );
    const res = await ok.search({
      source: { id: ID, baseUrl: "https://acg.rip" },
      query: "frieren",
    });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].torrentUrl).toBe("https://acg.rip/t/1.torrent");
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(1073741824);

    const fail = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        "GET https://acg.rip/.xml?term=frieren": {
          status: 503,
          statusText: "Service Unavailable",
          body: "busy",
        },
      }),
    );
    await expect(
      fail.search({ source: { id: ID, baseUrl: "https://acg.rip" }, query: "frieren" }),
    ).rejects.toThrow(/HTTP 503/);
  });
});
