import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { EMPTY_RSS, wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "sukebei_rss";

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

  it("resolves bare origin baseUrl to /?page=rss", async () => {
    const bridge = createMockBridge({
      "GET https://sukebei.nyaa.si/?page=rss&q=abc": EMPTY_RSS,
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://sukebei.nyaa.si" },
      query: "abc",
    });
    expect(res.items).toEqual([]);
  });

  it("parses nyaa:* fields from Sukebei RSS", async () => {
    const hash = "f".repeat(40);
    const xml = wrapRss(
      `<item>
        <title>Sample Release 1080p</title>
        <link>https://sukebei.nyaa.si/download/99.torrent</link>
        <nyaa:seeders>42</nyaa:seeders>
        <nyaa:leechers>7</nyaa:leechers>
        <nyaa:infoHash>${hash.toUpperCase()}</nyaa:infoHash>
        <nyaa:size>2.0 GiB</nyaa:size>
      </item>`,
      `xmlns:nyaa="https://sukebei.nyaa.si/xmlns/nyaa"`,
    );
    const ns = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({ "GET https://sukebei.nyaa.si/?page=rss&q=sample": xml }),
    );
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://sukebei.nyaa.si" },
      query: "sample",
    });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toBe(hash);
    expect(res.items[0].sortMetrics?.seeders).toBe(42);
  });
});
