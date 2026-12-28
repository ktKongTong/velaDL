import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "bitsearch";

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

  it("parses official /api/v1/search JSON response with exact integer size, category IDs, and pagination", async () => {
    const url = "https://bitsearch.eu/api/v1/search?q=Modern%20Family%20S01-S08&sort=relevance&order=desc&page=1&limit=20";
    const body = JSON.stringify({
      success: true,
      query: "Modern Family S01-S08",
      results: [
        {
          id: "5bcb9305886e2a0a6dd23f67",
          infohash: "8780A8CC7DCAD5D72F01ACA2067DEBD0A7BA7070",
          title: "Modern Family S01-S08 (2009-)",
          size: 14389903426,
          category: 3,
          subCategory: 2,
          seeders: 94,
          leechers: 70,
          downloads: 0,
          verified: false,
          createdAt: null,
          updatedAt: "2026-11-07T19:45:53.183Z",
        },
        {
          id: "5df1097dc6180748bf2b570f",
          infohash: "E2CBAAB7438819E3B2327DA80431728C275FF739",
          title: "Modern.Family.S01-S08.720p.HDTV.x264.RoSubbed-FZHD",
          size: 142802757121,
          category: 1,
          subCategory: 2,
          seeders: 0,
          leechers: 0,
          createdAt: "2020-01-01T00:00:00.000Z",
          updatedAt: "2026-11-09T00:30:42.908Z",
        },
        {
          id: "anime1",
          infohash: "2E5D3184BCAB91FEED65ADCC97C7C19B8C46DF51",
          title: "[SubGroup] Sample Anime 01 [1080p]",
          size: 524288000,
          category: 4,
          subCategory: 2,
          seeders: 12,
          leechers: 3,
          createdAt: "2026-12-01T00:00:00.000Z",
        },
      ],
      pagination: {
        page: 1,
        perPage: 20,
        total: 42,
        totalPages: 3,
        hasNext: true,
        hasPrev: false,
      },
      took: 4,
    });
    const bridge = createMockBridge({ [url]: body });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://bitsearch.eu/" },
      query: "Modern Family S01-S08",
    });

    expect(bridge.calls[0].url).toBe(url);
    expect(res.items).toHaveLength(3);
    expect(res.items[0].infoHash).toBe("8780a8cc7dcad5d72f01aca2067debd0a7ba7070");
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(14389903426);
    expect(res.items[0].sortMetrics?.seeders).toBe(94);
    expect(res.items[0].sortMetrics?.leechers).toBe(70);
    expect(res.items[0].sortMetrics?.publishedAtEpochMs).toBeGreaterThan(0);
    expect(res.items[0].category).toBe("video");
    expect(res.items[0].enrichStrategy).toBe("video");
    expect(res.items[1].category).toBe("video");
    expect(res.items[2].category).toBe("anime");
    expect(res.items[2].enrichStrategy).toBe("anime");
    expect(res.items[0].magnetUri).toContain("magnet:?xt=urn:btih:8780a8cc7dcad5d72f01aca2067debd0a7ba7070");
    expect(res.nextCursor).toBe("2");
  });

  it("maps remote sort option and forwards optional x-api-key header", async () => {
    const url = "https://bitsearch.eu/api/v1/search?q=ubuntu&sort=seeders&order=desc&page=2&limit=20";
    const bridge = createMockBridge({
      [url]: JSON.stringify({
        success: true,
        results: [
          {
            id: "68131baea48761f7a5a37bd9",
            infohash: "611F70899D4E1D6A9C39CFC925F103DFEF630328",
            title: "ubuntu-24.04.2-desktop-amd64.iso",
            size: 6343219200,
            category: 5,
            subCategory: 4,
            seeders: 165,
            leechers: 311,
            updatedAt: "2026-11-12T09:04:09.453Z",
          },
        ],
        pagination: { page: 2, perPage: 20, total: 21, totalPages: 2, hasNext: false, hasPrev: true },
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://bitsearch.eu", apiKey: "test-key-123" },
      query: "ubuntu",
      sortId: "seeders",
      cursor: "2",
    });

    expect(bridge.calls[0].url).toBe(url);
    expect(bridge.calls[0].headers?.["x-api-key"]).toBe("test-key-123");
    expect(res.items[0].category).toBe("software");
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(6343219200);
    expect(res.nextCursor).toBeNull();
  });

  it("enables poster_side layout for adult category and adult release codes", async () => {
    const url = "https://bitsearch.eu/api/v1/search?q=SNOS-334&sort=relevance&order=desc&page=1&limit=20";
    const bridge = createMockBridge({
      [url]: JSON.stringify({
        success: true,
        results: [
          {
            id: "a1",
            infohash: "A".repeat(40),
            title: "SNOS-334 1080p",
            size: 1000000,
            category: 10,
            seeders: 5,
            leechers: 1,
          },
          {
            id: "a2",
            infohash: "B".repeat(40),
            title: "FC2-PPV-1234567 1080p",
            size: 2000000,
            category: 1,
            subCategory: 2,
            seeders: 3,
            leechers: 1,
          },
        ],
        pagination: { page: 1, perPage: 20, total: 2, totalPages: 1, hasNext: false, hasPrev: false },
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://bitsearch.eu" },
      query: "SNOS-334",
    });

    expect(res.items[0].category).toBe("adult");
    expect(res.items[0].enrichStrategy).toBe("adult");
    expect(res.items[0].card?.layout).toBe("poster_side");
    expect(res.items[0].card?.posterAspect).toBe(0.7);
    expect(res.items[1].category).toBe("adult");
    expect(res.items[1].enrichStrategy).toBe("adult");
    expect(res.items[1].card?.layout).toBe("poster_side");
  });

  it("returns empty for blank queries and surfaces HTTP / API errors", async () => {
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({}));
    const empty = await ns.search({ source: { id: ID }, query: "  " });
    expect(empty.items).toEqual([]);

    const fail = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        "GET https://bitsearch.eu/api/v1/search?q=fail&sort=relevance&order=desc&page=1&limit=20": {
          status: 429,
          statusText: "Too Many Requests",
          body: "rate limited",
        },
      }),
    );
    await expect(
      fail.search({ source: { id: ID, baseUrl: "https://bitsearch.eu" }, query: "fail" }),
    ).rejects.toThrow(/HTTP 429/);
  });
});
