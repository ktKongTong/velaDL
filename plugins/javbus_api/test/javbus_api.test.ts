import { describe, expect, it } from "vitest";
import type { PluginDetailModel, PluginSearchPage } from "@vela/plugin-shared/types";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "javbus_api";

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

  it("parses search results, pagination, and rejects non-JSON responses", async () => {
    const baseUrl = "https://javbus.example/api";
    const searchUrl = "https://javbus.example/api/movies/search?keyword=SSIS-001&magnet=exist&page=1";
    const bridge = createMockBridge({
      [`GET ${searchUrl}`]: JSON.stringify({
        movies: [
          {
            id: "SSIS-001",
            title: "SSIS-001 Sample",
            img: "http://www.javbus.com/pics/thumb/test.jpg",
            date: "2024-03-08",
            tags: ["高清", "字幕"],
          },
        ],
        pagination: { hasNextPage: true, nextPage: 2 },
      }),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const res = await ns.search({ source: { id: ID, baseUrl }, query: "SSIS-001" });
    expect(res.items).toHaveLength(1);
    expect(res.items[0].id).toBe("javbus_api:SSIS-001");
    expect(res.nextCursor).toBe("2");
    expect(res.items[0].card?.coverUrl).toBe("https://www.javbus.com/pics/thumb/test.jpg");

    const bad = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({ [`GET ${searchUrl}`]: "<html>error</html>" }),
    );
    await expect(
      bad.search({ source: { id: ID, baseUrl }, query: "SSIS-001" }),
    ).rejects.toThrow(/非 JSON/);
  });

  it("loads detail metadata and magnets", async () => {
    const baseUrl = "https://javbus.example";
    const hash = "e".repeat(40);
    const bridge = createMockBridge({
      "GET https://javbus.example/api/movies/SSIS-001": JSON.stringify({
        title: "SSIS-001 Sample Title",
        img: "https://www.javbus.com/pics/cover/test.jpg",
        date: "2024-03-08",
        videoLength: 120,
        gid: "123",
        uc: 0,
        stars: [{ name: "Actor A" }],
        genres: [{ name: "Tag A" }],
        samples: [],
      }),
      "GET https://javbus.example/api/magnets/SSIS-001?gid=123&uc=0&sortBy=date&sortOrder=desc":
        JSON.stringify([
          {
            id: hash,
            title: "SSIS-001.mp4",
            size: "1.5 GiB",
            isHD: true,
            hasSubtitle: true,
          },
        ]),
    });
    const ns = await loadPluginBundle<Bundle>(ID, bridge);
    const detail = await ns.loadDetail({
      source: { id: ID, baseUrl },
      item: { payload: { movieId: "SSIS-001", title: "SSIS-001 Sample" } },
    });
    expect(detail.eyebrow).toBe("SSIS-001");
    expect(detail.title).toBe("Sample Title");
    expect(detail.resources).toHaveLength(1);
    expect(detail.resources?.[0].infoHash).toBe(hash);
  });
});
