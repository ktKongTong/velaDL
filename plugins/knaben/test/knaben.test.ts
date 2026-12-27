import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "knaben";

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

  it("uses fetch POST with JSON body", async () => {
    const baseUrl = "https://knaben.example";
    const url = `${baseUrl}/v1`;
    const body = JSON.stringify({
      hits: [
        {
          title: "[SubsPlease] Frieren - 01 (1080p)",
          magnetUrl: `magnet:?xt=urn:btih:${"D".repeat(40)}&dn=Frieren`,
          bytes: 1024,
          seeders: 30,
          peers: 4,
          category: "anime",
          categoryId: [6000000],
        },
      ],
      total: { value: 1 },
    });
    const bridge = createMockBridge({ [`POST ${url}`]: body });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({ source: { id: ID, baseUrl }, query: "frieren" });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toBe("d".repeat(40));
    expect(bridge.calls[0].method).toBe("POST");
    expect(bridge.calls[0].url).toBe(url);
    expect(bridge.calls[0].headers["content-type"]).toBe("application/json; charset=utf-8");
    expect(JSON.parse(bridge.calls[0].body ?? "{}").query).toBe("frieren");
  });

  it("resolves bare origin baseUrl to /v1", async () => {
    const bridge = createMockBridge({
      "POST https://api.knaben.org/v1": JSON.stringify({ hits: [], total: { value: 0 } }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://api.knaben.org" },
      query: "frieren",
    });
    expect(res.items).toEqual([]);
    expect(bridge.calls[0].url).toBe("https://api.knaben.org/v1");
  });
});
