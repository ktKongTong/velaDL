import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "eztv";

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

  it("fetches latest torrents for empty query and parses string size_bytes, seeds, and season/episode badge", async () => {
    const url = "https://eztv.yt/api/get-torrents?limit=30&page=1";
    const body = JSON.stringify({
      torrents_count: 1115283,
      limit: 30,
      page: 1,
      torrents: [
        {
          id: 3209464,
          hash: "75e3cddc37ce2838c9240969a264ec7930618600",
          filename: "A.Tale.Of.Two.Cities.2026.S01E02.1080p.HDTV.H264-ORGANiC[EZTVx.to].mkv",
          magnet_url:
            "magnet:?xt=urn:btih:75e3cddc37ce2838c9240969a264ec7930618600&dn=A.Tale.Of.Two.Cities.2026.S01E02.1080p.HDTV.H264-ORGANiC",
          title: "A Tale Of Two Cities 2026 S01E02 1080p HDTV H264-ORGANiC EZTV",
          imdb_id: "38128417",
          season: "1",
          episode: "2",
          seeds: 3,
          peers: 133,
          date_released_unix: 1798413383,
          size_bytes: "2418616402",
        },
      ],
    });
    const bridge = createMockBridge({ [url]: body });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://eztv.yt/" },
      query: "  ",
    });

    expect(bridge.calls[0].url).toBe(url);
    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toBe("75e3cddc37ce2838c9240969a264ec7930618600");
    expect(res.items[0].sortMetrics?.sizeBytes).toBe(2418616402);
    expect(res.items[0].sortMetrics?.seeders).toBe(3);
    expect(res.items[0].sortMetrics?.leechers).toBe(133);
    expect(res.items[0].sortMetrics?.publishedAtEpochMs).toBe(1798413383000);
    expect(res.items[0].card.badge).toBe("S01E02");
    expect(res.items[0].filterData?.resolution).toBe("1080p");
    expect(res.items[0].payload?.imdbId).toBe("tt38128417");
    expect(res.nextCursor).toBeNull();
  });

  it("supports direct IMDb tt ID queries while preserving leading zeros", async () => {
    const url = "https://eztv.yt/api/get-torrents?limit=30&page=1&imdb_id=0903747";
    const bridge = createMockBridge({
      [url]: JSON.stringify({
        imdb_id: "0903747",
        torrents_count: 77,
        limit: 30,
        page: 1,
        torrents: Array.from({ length: 30 }, (_, idx) => ({
          id: 1000 + idx,
          hash: (idx + 1).toString(16).padStart(40, "0"),
          title: `Breaking Bad S01E${String(idx + 1).padStart(2, "0")} 1080p x264`,
          season: "1",
          episode: String(idx + 1),
          seeds: 10 + idx,
          peers: 2,
          date_released_unix: 1700000000,
          size_bytes: "1073741824",
        })),
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://eztv.yt" },
      query: "tt0903747",
    });

    expect(bridge.calls).toHaveLength(1);
    expect(bridge.calls[0].url).toBe(url);
    expect(res.items).toHaveLength(30);
    expect(res.nextCursor).toBe("2");
  });

  it("resolves free-text show queries via IMDb suggestion API preferring tvSeries", async () => {
    const suggestUrl = "https://v3.sg.media-imdb.com/suggestion/b/breaking%20bad.json";
    const apiUrl = "https://eztv.yt/api/get-torrents?limit=30&page=1&imdb_id=0903747";
    const bridge = createMockBridge({
      [suggestUrl]: JSON.stringify({
        d: [
          { id: "in0000274", l: "Breaking Bad" },
          { id: "tt9243946", l: "El Camino", qid: "movie" },
          { id: "tt0903747", l: "Breaking Bad", qid: "tvSeries" },
        ],
      }),
      [apiUrl]: JSON.stringify({
        imdb_id: "0903747",
        torrents_count: 1,
        limit: 30,
        page: 1,
        torrents: [
          {
            id: 2001,
            hash: "aac9bc9692fec494e47e48e8f0d985f4e9fa7e4c",
            title: "Breaking Bad S01E01 1080p BluRay x264",
            torrent_url: "https://eztv.yt/torrents/bb-s01e01.torrent",
            imdb_id: "0903747",
            season: "1",
            episode: "1",
            seeds: 42,
            peers: 5,
            date_released_unix: 1700000000,
            size_bytes: "2147483648",
          },
        ],
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://eztv.yt" },
      query: "Breaking Bad",
    });

    expect(bridge.calls.map((c) => c.url)).toEqual([suggestUrl, apiUrl]);
    expect(res.items).toHaveLength(1);
    expect(res.items[0].payload?.torrentUrl).toBe("https://eztv.yt/torrents/bb-s01e01.torrent");
    expect(res.nextCursor).toBeNull();
  });

  it("returns empty results when IMDb suggestion has no match and surfaces HTTP 503", async () => {
    const emptyBridge = createMockBridge({
      "https://v3.sg.media-imdb.com/suggestion/z/zzzznotashow.json": JSON.stringify({ d: [] }),
    });
    const emptyNs = await loadPluginBundle<Bundle>(ID, emptyBridge);
    const emptyRes = await emptyNs.search({
      source: { id: ID, baseUrl: "https://eztv.yt" },
      query: "zzzznotashow",
    });
    expect(emptyRes).toEqual({ items: [], nextCursor: null });
    expect(emptyBridge.calls).toHaveLength(1);

    const failNs = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        "GET https://eztv.yt/api/get-torrents?limit=30&page=1": {
          status: 503,
          statusText: "Service Unavailable",
          body: "down",
        },
      }),
    );
    await expect(
      failNs.search({ source: { id: ID, baseUrl: "https://eztv.yt" }, query: "" }),
    ).rejects.toThrow(/HTTP 503/);
  });
});
