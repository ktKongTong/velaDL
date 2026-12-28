import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "therarbg";

interface Bundle {
  search(req: unknown): Promise<PluginSearchPage>;
  loadDetail?: unknown;
}

describe(ID, () => {
  it("exposes search() without loadDetail() or legacy host.* calls", async () => {
    const ns = await loadPluginBundle<Bundle>(ID);
    expect(typeof ns.search).toBe("function");
    expect(ns.loadDetail).toBeUndefined();
    expect(readPluginBundleSource(ID)).not.toContain("host.");
  });

  it("parses movies, anime, software, prefers explicit leechers, and excludes XXX when includeAdult is false", async () => {
    const hashMovie = "a".repeat(40);
    const hashAnime = "b".repeat(40);
    const hashGame = "c".repeat(40);
    const xml = wrapRss(
      `<torznab:response offset="0" total="125"/>
      <item>
        <title>Dune Part Two (2024) [2160p] [BluRay]</title>
        <pubDate>Fri, 24 Apr 2026 15:18:54 +0000</pubDate>
        <size>3282284885</size>
        <torznab:attr name="category" value="2000" />
        <torznab:attr name="category" value="2045" />
        <torznab:attr name="seeders" value="7932" />
        <torznab:attr name="peers" value="11498" />
        <torznab:attr name="leechers" value="3566" />
        <torznab:attr name="infohash" value="${hashMovie}" />
        <torznab:attr name="magneturl" value="magnet:?xt=urn:btih:${hashMovie}&amp;dn=Dune" />
      </item>
      <item>
        <title>[SubsPlease] Frieren - 01 (1080p)</title>
        <size>1400000000</size>
        <torznab:attr name="category" value="5000" />
        <torznab:attr name="category" value="5070" />
        <torznab:attr name="seeders" value="120" />
        <torznab:attr name="peers" value="150" />
        <torznab:attr name="infohash" value="${hashAnime}" />
      </item>
      <item>
        <title>Elden Ring Deluxe Edition</title>
        <size>50000000000</size>
        <torznab:attr name="category" value="4000" />
        <torznab:attr name="category" value="4050" />
        <torznab:attr name="seeders" value="88" />
        <torznab:attr name="infohash" value="${hashGame}" />
      </item>`,
      `xmlns:torznab="http://torznab.com/schemas/2015/feed"`,
    );
    const url = "https://therarbg.com/api/torznab?t=search&limit=50&cat=2000,3000,4000,5000,7000,8000&q=dune";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://therarbg.com", config: { includeAdult: "false" } },
      query: "dune",
    });

    expect(res.items).toHaveLength(3);
    expect(res.nextCursor).toBe("3");

    const movie = res.items[0];
    expect(movie.infoHash).toBe(hashMovie);
    expect(movie.category).toBe("movie");
    expect(movie.enrichStrategy).toBe("video");
    expect(movie.sortMetrics?.seeders).toBe(7932);
    expect(movie.sortMetrics?.leechers).toBe(3566);
    expect(movie.sortMetrics?.sizeBytes).toBe(3282284885);
    expect(movie.filterData?.resolution).toBe("2160p");
    expect(movie.filterData?.category).toBe("movie");

    const anime = res.items[1];
    expect(anime.category).toBe("anime");
    expect(anime.enrichStrategy).toBe("anime");
    expect(anime.sortMetrics?.leechers).toBe(30);

    const game = res.items[2];
    expect(game.category).toBe("software");
    expect(game.enrichStrategy).toBe("none");
    expect(game.card.layout).toBe("compact");
  });

  it("omits cat filter by default (includeAdult omitted or true) and handles offset pagination", async () => {
    const hash = "d".repeat(40);
    const xml = wrapRss(
      `<torznab:response offset="50" total="51"/>
      <item>
        <title>Sample Release</title>
        <size>1024</size>
        <torznab:attr name="category" value="6000" />
        <torznab:attr name="seeders" value="10" />
        <torznab:attr name="infohash" value="${hash}" />
      </item>`,
      `xmlns:torznab="http://torznab.com/schemas/2015/feed"`,
    );
    const url = "https://therarbg.com/api/torznab?t=search&limit=50&offset=50&q=test";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));

    const defaultRes = await ns.search({
      source: { id: ID, baseUrl: "https://therarbg.com" },
      query: "test",
      cursor: "50",
    });
    expect(defaultRes.items).toHaveLength(1);
    expect(defaultRes.items[0].category).toBe("adult");
    expect(defaultRes.nextCursor).toBeNull();

    const explicitRes = await ns.search({
      source: { id: ID, baseUrl: "https://therarbg.com", config: { includeAdult: "true" } },
      query: "test",
      cursor: "50",
    });
    expect(explicitRes.items).toHaveLength(1);
    expect(explicitRes.items[0].category).toBe("adult");
    expect(explicitRes.nextCursor).toBeNull();
  });

  it("maps remote category filter (including adult) directly to Torznab cat param", async () => {
    const hash = "e".repeat(40);
    const xml = wrapRss(
      `<torznab:response offset="0" total="1"/>
      <item>
        <title>Adult Sample</title>
        <size>2048</size>
        <torznab:attr name="category" value="6000" />
        <torznab:attr name="seeders" value="4" />
        <torznab:attr name="infohash" value="${hash}" />
      </item>`,
      `xmlns:torznab="http://torznab.com/schemas/2015/feed"`,
    );
    const adultUrl = "https://therarbg.com/api/torznab?t=search&limit=50&cat=6000&q=sample";
    const animeUrl = "https://therarbg.com/api/torznab?t=search&limit=50&cat=5070&q=frieren";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [adultUrl]: xml, [animeUrl]: xml }));

    const adultRes = await ns.search({
      source: { id: ID, baseUrl: "https://therarbg.com", config: { includeAdult: "false" } },
      query: "sample",
      filters: { category: "adult" },
    });
    expect(adultRes.items).toHaveLength(1);
    expect(adultRes.items[0].category).toBe("adult");

    const animeRes = await ns.search({
      source: { id: ID, baseUrl: "https://therarbg.com", config: { includeAdult: "false" } },
      query: "frieren",
      filters: { category: "anime" },
    });
    expect(animeRes.items).toHaveLength(1);
  });
});
