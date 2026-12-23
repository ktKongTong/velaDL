import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const pluginsOutDir = process.env.MGP_PLUGINS_DIR
  ? path.resolve(process.env.MGP_PLUGINS_DIR)
  : path.join(repoRoot, "dist", "plugins");

function loadBundledPlugin(id, mockHost) {
  const code = fs.readFileSync(path.join(pluginsOutDir, id, "main.js"), "utf8");
  const ctx = vm.createContext({ host: mockHost });
  vm.runInContext(code, ctx, { filename: `${id}.js` });
  return ctx;
}

function createMockHost(xmlByUrl) {
  return {
    log() {},
    http: {
      async get(url) {
        if (url in xmlByUrl) return xmlByUrl[url];
        throw new Error(`Unexpected GET: ${url}`);
      },
      async post() {
        throw new Error("Unexpected POST");
      },
    },
    xml: {
      parse() {
        throw new Error("Built-in RSS plugins must parse XML themselves without host.xml.parse");
      },
    },
    media: {
      parseTitle(title) {
        return JSON.stringify({ cleanTitle: title, subtitleLanguages: [] });
      },
      extractAdultCode() {
        return "";
      },
    },
    url: { encode: (s) => encodeURIComponent(s) },
    size: { parse: (s) => (/1\.4\s*GiB/i.test(s) ? 1503238553 : 0) },
    date: { parse: (s) => (s ? 1766321754668 : 0) },
    magnet: {
      extractHash: (s) => (/btih:([0-9a-zA-Z]{32,40})/i.exec(s) || [])[1]?.toLowerCase() || "",
      build: (h, t) => `magnet:?xt=urn:btih:${h}&dn=${encodeURIComponent(t)}`,
    },
    format: {
      bytes: (n) => (n > 0 ? `${n} B` : ""),
      relativeDate: () => "今天",
      langLabels: (csv) => csv,
    },
  };
}

test("all 9 built-in plugin bundles expose expected exports in isolated VM", () => {
  const ids = fs.readdirSync(pluginsOutDir).sort();
  assert.equal(ids.length, 9);
  for (const id of ids) {
    const ctx = loadBundledPlugin(id, createMockHost({}));
    assert.equal(vm.runInContext("typeof search", ctx), "function", `${id} missing search()`);
    const detailType = vm.runInContext("typeof loadDetail", ctx);
    if (id === "javbus_api" || id === "yts") {
      assert.equal(detailType, "function", `${id} missing loadDetail()`);
    } else {
      assert.equal(detailType, "undefined", `${id} unexpected loadDetail()`);
    }
  }
});

test("nyaa_rss parses raw XML with txml including CDATA, entities, and nyaa:* fields", async () => {
  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:nyaa="https://nyaa.si/xmlns/nyaa">
  <channel>
    <item>
      <title><![CDATA[[SubsPlease] Frieren & Friends '01' (1080p).mkv]]></title>
      <link>https://nyaa.si/download/12345.torrent</link>
      <nyaa:seeders>150</nyaa:seeders>
      <nyaa:leechers>10</nyaa:leechers>
      <nyaa:infoHash>${"A".repeat(40)}</nyaa:infoHash>
      <nyaa:categoryId>1_2</nyaa:categoryId>
      <nyaa:size>1.4 GiB</nyaa:size>
      <pubDate>Mon, 21 Dec 2026 12:55:54 GMT</pubDate>
    </item>
  </channel>
</rss>`;
  const url = "https://nyaa.si/?page=rss&q=frieren";
  const ctx = loadBundledPlugin("nyaa_rss", createMockHost({ [url]: xml }));
  const res = await ctx.search({ source: { id: "nyaa_rss", baseUrl: "https://nyaa.si/?page=rss" }, query: "frieren" });
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0].infoHash, "a".repeat(40));
  assert.equal(res.items[0].title, "[SubsPlease] Frieren & Friends '01' (1080p).mkv");
  assert.equal(res.items[0].torrentUrl, "https://nyaa.si/download/12345.torrent");
  assert.equal(res.items[0].sortMetrics.seeders, 150);
  assert.equal(res.items[0].sortMetrics.sizeBytes, 1503238553);
  assert.equal(res.items[0].category, "anime");
  assert.equal(res.items[0].enrichStrategy, "anime");
});

test("mikan_rss parses raw XML with nested <torrent> element and entity decoding", async () => {
  const hash = "b".repeat(40);
  const xml = `<rss version="2.0"><channel><item>
  <title>Tom &amp; Jerry &#39;EP02&#39;</title>
  <link>https://mikanani.me/Home/Episode/${hash}</link>
  <torrent xmlns="https://mikanani.me/0.1/">
    <contentLength>524288000</contentLength>
    <pubDate>2026-12-21T20:55:54.668</pubDate>
  </torrent>
  <enclosure type="application/x-bittorrent" length="0" url="https://mikanani.me/Download/test.torrent" />
</item></channel></rss>`;
  const url = "https://mikanani.me/RSS/Search?searchstr=tom";
  const ctx = loadBundledPlugin("mikan_rss", createMockHost({ [url]: xml }));
  const res = await ctx.search({ source: { id: "mikan_rss", baseUrl: "https://mikanani.me/RSS/Search" }, query: "tom" });
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0].title, "Tom & Jerry 'EP02'");
  assert.equal(res.items[0].infoHash, hash);
  assert.equal(res.items[0].sortMetrics.sizeBytes, 524288000);
  assert.equal(res.items[0].torrentUrl, "https://mikanani.me/Download/test.torrent");
  assert.equal(res.items[0].sortMetrics.publishedAtEpochMs, 1766321754668);
});

test("torznab_rss parses raw XML with <torznab:attr>", async () => {
  const xml = `<rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel><item>
  <title>Torznab Release</title>
  <enclosure url="https://indexer.local/dl/9.torrent" length="10485760" type="application/x-bittorrent" />
  <torznab:attr name="seeders" value="25" />
  <torznab:attr name="peers" value="5" />
  <torznab:attr name="infohash" value="${"C".repeat(40)}" />
  <torznab:attr name="category" value="5070" />
</item></channel></rss>`;
  const url = "https://indexer.local/api?t=search&limit=50&q=test";
  const ctx = loadBundledPlugin("torznab_rss", createMockHost({ [url]: xml }));
  const res = await ctx.search({ source: { id: "torznab_rss", baseUrl: "https://indexer.local/api" }, query: "test" });
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0].infoHash, "c".repeat(40));
  assert.equal(res.items[0].sortMetrics.seeders, 25);
  assert.equal(res.items[0].sortMetrics.leechers, 5);
  assert.equal(res.items[0].sortMetrics.sizeBytes, 10485760);
  assert.equal(res.items[0].category, "anime");
});
