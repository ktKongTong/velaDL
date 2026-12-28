import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "anime_garden";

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

  it("parses Anime Garden JSON response including base32 magnets, fansub, and batch flag", async () => {
    const url = "https://api.animes.garden/resources?page=1&pageSize=30&include=frieren";
    const body = JSON.stringify({
      status: "OK",
      resources: [
        {
          id: 2482941,
          provider: "dmhy",
          title: "[天月搬運組] 魂環 / Spirit Circle - 01~07 (CR 1920x1080 AVC AAC MKV)",
          href: "https://share.dmhy.org/topics/view/733526.html",
          type: "动画",
          magnet: "magnet:?xt=urn:btih:TTVEQO7XJVJN4MS7C4W27RB2JQKUC3ZP",
          size: 6979321856,
          createdAt: "2026-12-27T23:02:00.000Z",
          fansub: { id: 776, name: "天月動漫發佈組" },
        },
        {
          id: 2482940,
          provider: "dmhy",
          title: "[ANi] Yomi no Tsugai - 01-24 [1080P][CHT][MP4]",
          type: "合集",
          magnet: "magnet:?xt=urn:btih:J6CP7FHK3PQLKJZVMRVNCBFVSFLTXZHY",
          size: 12884901888,
          createdAt: "2026-12-27T22:34:00.000Z",
          subjectId: 568572,
        },
      ],
      pagination: { page: 1, pageSize: 30, complete: true },
    });
    const bridge = createMockBridge({ [url]: body });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://api.animes.garden" },
      query: "frieren",
    });

    expect(res.items).toHaveLength(2);
    expect(res.items[0].infoHash).toMatch(/^[0-9a-f]{40}$/);
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(6979321856);
    expect(res.items[0].filterData?.releaseGroup).toBe("天月動漫發佈組");
    expect(res.items[1].filterData?.isBatch).toBe(true);
    expect(res.items[1].payload?.subjectId).toBe("568572");
    expect(res.nextCursor).toBeNull();
  });

  it("omits include param for empty queries and surfaces HTTP failures", async () => {
    const bridge = createMockBridge({
      "GET https://api.animes.garden/resources?page=1&pageSize=30": JSON.stringify({
        status: "OK",
        resources: [],
        pagination: { page: 1, pageSize: 30, complete: true },
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://api.animes.garden/" },
      query: "  ",
    });
    expect(res.items).toEqual([]);
    expect(bridge.calls[0].url).toBe("https://api.animes.garden/resources?page=1&pageSize=30");

    const fail = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        "GET https://api.animes.garden/resources?page=1&pageSize=30&include=test": {
          status: 502,
          statusText: "Bad Gateway",
          body: "err",
        },
      }),
    );
    await expect(
      fail.search({ source: { id: ID, baseUrl: "https://api.animes.garden" }, query: "test" }),
    ).rejects.toThrow(/HTTP 502/);
  });
});
