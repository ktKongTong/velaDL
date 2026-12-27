import { describe, expect, it } from "vitest";
import type { PluginDetailModel, PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "yts";

interface Bundle {
  search(req: unknown): Promise<PluginSearchPage<Record<string, unknown>>>;
  loadDetail(req: unknown): Promise<PluginDetailModel>;
}

describe(ID, () => {
  it("exposes search() and loadDetail() without legacy host.* calls", async () => {
    const ns = await loadPluginBundle<Bundle>(ID);
    expect(typeof ns.search).toBe("function");
    expect(typeof ns.loadDetail).toBe("function");
    expect(readPluginBundleSource(ID)).not.toContain("host.");
  });

  it("resolves bare origin baseUrl to /api/v2/list_movies.json", async () => {
    const bridge = createMockBridge({
      "GET https://yts.pw/api/v2/list_movies.json?query_term=dune&limit=20&page=1&sort_by=seeds":
        JSON.stringify({
          status: "ok",
          data: { movies: [], movie_count: 0 },
        }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://yts.pw" },
      query: "dune",
    });
    expect(res.items).toEqual([]);
    expect(res.nextCursor).toBeNull();
  });

  it("parses movies, builds detail model, and surfaces API errors", async () => {
    const hash = "2".repeat(40);
    const url = "https://yts.pw/api/v2/list_movies.json?query_term=dune&limit=20&page=1&sort_by=seeds";
    const ok = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        [`GET ${url}`]: JSON.stringify({
          status: "ok",
          data: {
            movie_count: 1,
            limit: 20,
            page_number: 1,
            movies: [
              {
                id: 101,
                title: "Dune",
                year: 2021,
                rating: 8.0,
                genres: ["Sci-Fi"],
                torrents: [
                  {
                    hash,
                    quality: "1080p",
                    type: "web",
                    size_bytes: 2048,
                    size: "2 KB",
                    seeds: 50,
                    peers: 5,
                  },
                ],
              },
            ],
          },
        }),
      }),
    );
    const res = await ok.search({ source: { id: ID, baseUrl: "https://yts.pw" }, query: "dune" });
    expect(res.items).toHaveLength(1);
    const detail = await ok.loadDetail({
      source: { id: ID, baseUrl: "https://yts.pw" },
      item: res.items[0],
    });
    expect(detail.title).toBe("Dune");
    expect(detail.resources).toHaveLength(1);
    expect(detail.resources?.[0].infoHash).toBe(hash);

    const err = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        [`GET ${url}`]: JSON.stringify({ status: "error", status_message: "bad query" }),
      }),
    );
    await expect(
      err.search({ source: { id: ID, baseUrl: "https://yts.pw" }, query: "dune" }),
    ).rejects.toThrow(/bad query/);
  });
});
