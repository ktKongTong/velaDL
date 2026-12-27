import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "torznab_rss";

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

  it("parses raw XML with <torznab:attr>", async () => {
    const xml = wrapRss(
      `<item>
        <title>Torznab Release</title>
        <enclosure url="https://indexer.local/dl/9.torrent" length="10485760" type="application/x-bittorrent" />
        <torznab:attr name="seeders" value="25" />
        <torznab:attr name="peers" value="5" />
        <torznab:attr name="infohash" value="${"C".repeat(40)}" />
        <torznab:attr name="category" value="5070" />
      </item>`,
      `xmlns:torznab="http://torznab.com/schemas/2015/feed"`,
    );
    const url = "https://indexer.local/api?t=search&limit=50&q=test";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://indexer.local/api" },
      query: "test",
    });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toBe("c".repeat(40));
    expect(res.items[0].sortMetrics?.seeders).toBe(25);
    expect(res.items[0].sortMetrics?.leechers).toBe(5);
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(10485760);
    expect(res.items[0].category).toBe("anime");
  });
});
