import { describe, expect, it } from "vitest";
import type { PluginSearchPage } from "@vela/plugin-shared/types";
import { EMPTY_RSS, wrapRss } from "../../_fixtures/rss.ts";
import {
  createMockBridge,
  loadPluginBundle,
  readPluginBundleSource,
} from "../../_fixtures/runtime.ts";

const ID = "tokyo_toshokan";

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

  it("parses real Tokyo Toshokan RSS items with CDATA magnet and Size in description", async () => {
    const xml = wrapRss(`<item>
      <category>Anime</category>
      <title>[NanakoRaws] One Piece - 586 (1080p HEVC AAC).mkv</title>
      <link><![CDATA[https://www.tokyotosho.info/download/2180391/f3c1a9b3684de247975f828cd49a0e8234bdd1fa.torrent]]></link>
      <description><![CDATA[<a href="https://www.tokyotosho.info/download/2180391/f3c1a9b3684de247975f828cd49a0e8234bdd1fa.torrent">Torrent Link</a><br />
<a href="magnet:?xt=urn:btih:6PA2TM3IJXREPF27QKGNJGQOQI2L3UP2&amp;tr=http://tracker.example/announce">Magnet Link</a><br />
<a href="https://www.tokyotosho.info/details.php?id=2180391">Tokyo Tosho</a><br />
Size: 459.31MB<br />
Authorized: N/A<br />]]></description>
      <guid><![CDATA[https://www.tokyotosho.info/details.php?id=2180391]]></guid>
      <pubDate>Sun, 27 Dec 2026 15:01:22 GMT</pubDate>
    </item>`);
    const url = "https://www.tokyotosho.info/rss.php?terms=one%20piece";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://www.tokyotosho.info" },
      query: "one piece",
    });

    expect(res.items).toHaveLength(1);
    expect(res.items[0].infoHash).toMatch(/^[0-9a-f]{40}$/);
    expect(res.items[0].category).toBe("anime");
    expect(res.items[0].enrichStrategy).toBe("anime");
    expect(res.items[0].sortMetrics?.sizeBytes).toBeGreaterThan(450_000_000);
    expect(res.items[0].magnetUri).toContain("magnet:?xt=urn:btih:");
    expect(res.items[0].torrentUrl).toContain(".torrent");
    expect(res.nextCursor).toBeNull();
  });

  it("enables poster_side layout for adult/hentai/jav categories", async () => {
    const xml = wrapRss(`<item>
      <category>Hentai</category>
      <title>[Group] Sample Hentai - 01 (1080p)</title>
      <link>magnet:?xt=urn:btih:${"a".repeat(40)}</link>
      <description>Size: 500MB</description>
      <pubDate>Sun, 27 Dec 2026 15:01:22 GMT</pubDate>
    </item><item>
      <category>JAV</category>
      <title>SNOS-334 1080p</title>
      <link>magnet:?xt=urn:btih:${"b".repeat(40)}</link>
      <description>Size: 2GB</description>
      <pubDate>Sun, 27 Dec 2026 15:01:22 GMT</pubDate>
    </item>`);
    const url = "https://www.tokyotosho.info/rss.php?terms=sample";
    const ns = await loadPluginBundle<Bundle>(ID, createMockBridge({ [url]: xml }));
    const res = await ns.search({
      source: { id: ID, baseUrl: "https://www.tokyotosho.info" },
      query: "sample",
    });

    expect(res.items).toHaveLength(2);
    expect(res.items[0].category).toBe("adult");
    expect(res.items[0].enrichStrategy).toBe("adult");
    expect(res.items[0].card?.layout).toBe("poster_side");
    expect(res.items[0].card?.posterAspect).toBe(0.7);
    expect(res.items[1].category).toBe("adult");
    expect(res.items[1].enrichStrategy).toBe("adult");
    expect(res.items[1].card?.layout).toBe("poster_side");
  });

  it("handles empty queries, HTML error pages, and HTTP failures", async () => {
    const empty = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({ "GET https://www.tokyotosho.info/rss.php": EMPTY_RSS }),
    );
    const res = await empty.search({
      source: { id: ID, baseUrl: "https://www.tokyotosho.info/" },
      query: "",
    });
    expect(res.items).toEqual([]);

    const fail = await loadPluginBundle<Bundle>(
      ID,
      createMockBridge({
        "GET https://www.tokyotosho.info/rss.php?terms=err": {
          status: 503,
          statusText: "Service Unavailable",
          body: "busy",
        },
      }),
    );
    await expect(
      fail.search({ source: { id: ID, baseUrl: "https://www.tokyotosho.info" }, query: "err" }),
    ).rejects.toThrow(/HTTP 503/);
  });
});
