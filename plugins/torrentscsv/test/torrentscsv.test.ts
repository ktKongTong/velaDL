import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "torrentscsv";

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

  it("rejects queries shorter than 3 UTF-8 bytes", async () => {
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({}));
    await expect(
      ns.search({ source: { id: ID, baseUrl: "https://torrents-csv.com" }, query: "ab" }),
    ).rejects.toThrow(/至少需要 3 个字符/);
  });

  it("resolves bare origin baseUrl and parses JSON rows", async () => {
    const hash = "1".repeat(40);
    const bridge = createMockBridge({
      "GET https://torrents-csv.com/service/search?q=frieren&size=30": JSON.stringify({
        torrents: [
          {
            infohash: hash,
            name: "[SubsPlease] Frieren - 01 (1080p).mkv",
            size_bytes: 1024,
            seeders: 12,
            leechers: 3,
          },
        ],
        next: 12345,
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://torrents-csv.com" },
      query: "frieren",
    });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toBe(hash);
    expect(res.nextCursor).toBe("12345");
  });
});
