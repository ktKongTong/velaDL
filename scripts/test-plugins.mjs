import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const pluginsRoot = path.join(repoRoot, "plugins");
const pluginsOutDir = process.env.MGP_PLUGINS_DIR
  ? path.resolve(process.env.MGP_PLUGINS_DIR)
  : null;

function pluginBundleDir(id) {
  return pluginsOutDir ? path.join(pluginsOutDir, id) : path.join(pluginsRoot, id, "dist");
}
const shimPath = path.join(repoRoot, "app", "src", "main", "resources", "plugin_runtime", "shim.js");
const shimSource = fs.readFileSync(shimPath, "utf8");
const SHIM_MODULE = "__mgp_runtime__/shim.js";

function createMockBridge(responses = {}) {
  const calls = [];
  return {
    calls,
    __resolve() {},
    __reject() {},
    log() {},
    async http(requestJson) {
      const request = JSON.parse(requestJson);
      calls.push(request);
      const key = `${request.method} ${request.url}`;
      const response = responses[key] ?? responses[request.url];
      if (response === undefined) {
        throw new Error(`Unexpected ${request.method}: ${request.url}`);
      }
      if (response instanceof Error) throw response;
      if (typeof response === "object" && response !== null) {
        return JSON.stringify({
          status: response.status ?? 200,
          statusText: response.statusText ?? "OK",
          headers: response.headers ?? {},
          body: response.body ?? ""
        });
      }
      return JSON.stringify({
        status: 200,
        statusText: "OK",
        headers: {},
        body: String(response)
      });
    }
  };
}

function createPluginContext(mockBridge) {
  return vm.createContext({ __mgp: mockBridge });
}

async function loadBundledPlugin(id, mockBridge) {
  const ctx = createPluginContext(mockBridge);
  const modules = new Map();

  const loadModule = async (name, code) => {
    if (modules.has(name)) return modules.get(name);
    const mod = new vm.SourceTextModule(code, { context: ctx, identifier: name });
    modules.set(name, mod);
    await mod.link((specifier) => {
      if (specifier !== SHIM_MODULE) {
        throw new Error(`Unexpected import '${specifier}' in plugin '${id}'`);
      }
      return loadModule(SHIM_MODULE, shimSource);
    });
    return mod;
  };

  const shimModule = await loadModule(SHIM_MODULE, shimSource);
  await shimModule.evaluate();

  const code = fs.readFileSync(path.join(pluginBundleDir(id), "main.js"), "utf8");
  const entry = await loadModule(`${id}/main.js`, code);
  await entry.evaluate();
  return entry.namespace;
}

function pluginSource(id) {
  return fs.readFileSync(path.join(pluginBundleDir(id), "main.js"), "utf8");
}

test("all 9 plugin bundles expose expected exports in isolated VM", async () => {
  const ids = fs
    .readdirSync(pluginsRoot, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && !entry.name.startsWith("_"))
    .map((entry) => entry.name)
    .sort();
  assert.equal(ids.length, 9);
  for (const id of ids) {
    const ns = await loadBundledPlugin(id, createMockBridge({}));
    assert.equal(typeof ns.search, "function", `${id} missing search()`);
    if (id === "javbus_api" || id === "yts") {
      assert.equal(typeof ns.loadDetail, "function", `${id} missing loadDetail()`);
    } else {
      assert.equal(typeof ns.loadDetail, "undefined", `${id} unexpected loadDetail()`);
    }
    const source = pluginSource(id);
    assert.equal(source.includes("host."), false, `${id} still calls host.*`);
  }
});

test("runtime shim exposes web-standard APIs", async () => {
  const bridge = createMockBridge({
    "GET https://example.test/echo?q=a%20b": {
      status: 200,
      statusText: "OK",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ ok: true })
    },
    "POST https://example.test/post": {
      status: 201,
      statusText: "Created",
      headers: { "content-type": "text/plain" },
      body: "created"
    },
    "GET https://example.test/missing": {
      status: 404,
      statusText: "Not Found",
      body: "nope"
    }
  });
  const ctx = createPluginContext(bridge);
  vm.runInContext(shimSource, ctx, { filename: "plugin_runtime/shim.js" });
  const result = await vm.runInContext(
    `(async () => {
      const getRes = await fetch("https://example.test/echo?q=" + encodeURIComponent("a b"));
      const getJson = await getRes.json();
      const postRes = await fetch("https://example.test/post", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ hello: "世界" })
      });
      const missing = await fetch("https://example.test/missing");
      const encoder = new TextEncoder();
      const decoder = new TextDecoder();
      const bytes = encoder.encode("你好, mgp");
      const roundTrip = decoder.decode(bytes);
      const params = new URLSearchParams("a=1&b=hello+world&a=2");
      const b64 = btoa("hello");
      const raw = atob(b64);
      return {
        getStatus: getRes.status,
        getOk: getRes.ok,
        getJson,
        postStatus: postRes.status,
        postText: await postRes.text(),
        missingOk: missing.ok,
        missingStatus: missing.status,
        byteLength: bytes.length,
        roundTrip,
        paramsA: params.getAll("a"),
        paramsB: params.get("b"),
        paramsString: params.toString(),
        b64,
        raw
      };
    })()`,
    ctx
  );

  assert.equal(result.getStatus, 200);
  assert.equal(result.getOk, true);
  assert.equal(result.getJson.ok, true);
  assert.equal(result.postStatus, 201);
  assert.equal(result.postText, "created");
  assert.equal(result.missingOk, false);
  assert.equal(result.missingStatus, 404);
  assert.equal(result.byteLength, Buffer.byteLength("你好, mgp"));
  assert.equal(result.roundTrip, "你好, mgp");
  assert.equal(JSON.stringify(result.paramsA), JSON.stringify(["1", "2"]));
  assert.equal(result.paramsB, "hello world");
  assert.equal(result.paramsString, "a=1&b=hello+world&a=2");
  assert.equal(result.b64, "aGVsbG8=");
  assert.equal(result.raw, "hello");

  assert.equal(bridge.calls[0].method, "GET");
  assert.equal(bridge.calls[0].url, "https://example.test/echo?q=a%20b");
  assert.equal(bridge.calls[1].method, "POST");
  assert.equal(bridge.calls[1].headers["content-type"], "application/json");
  assert.equal(bridge.calls[1].body, JSON.stringify({ hello: "世界" }));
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
  const ns = await loadBundledPlugin("nyaa_rss", createMockBridge({ [url]: xml }));
  const res = await ns.search({ source: { id: "nyaa_rss", baseUrl: "https://nyaa.si" }, query: "frieren" });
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
  const ns = await loadBundledPlugin("mikan_rss", createMockBridge({ [url]: xml }));
  const res = await ns.search({ source: { id: "mikan_rss", baseUrl: "https://mikanani.me" }, query: "tom" });
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0].title, "Tom & Jerry 'EP02'");
  assert.equal(res.items[0].infoHash, hash);
  assert.equal(res.items[0].sortMetrics.sizeBytes, 524288000);
  assert.equal(res.items[0].torrentUrl, "https://mikanani.me/Download/test.torrent");
  assert.equal(res.items[0].sortMetrics.publishedAtEpochMs, 1797857754668);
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
  const ns = await loadBundledPlugin("torznab_rss", createMockBridge({ [url]: xml }));
  const res = await ns.search({ source: { id: "torznab_rss", baseUrl: "https://indexer.local/api" }, query: "test" });
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0].infoHash, "c".repeat(40));
  assert.equal(res.items[0].sortMetrics.seeders, 25);
  assert.equal(res.items[0].sortMetrics.leechers, 5);
  assert.equal(res.items[0].sortMetrics.sizeBytes, 10485760);
  assert.equal(res.items[0].category, "anime");
});

test("knaben uses fetch POST with JSON body", async () => {
  const baseUrl = "https://knaben.example";
  const url = `${baseUrl}/v1`;
  const body = JSON.stringify({
    hits: [
      {
        title: "[SubsPlease] Frieren - 01 (1080p)",
        magnetUrl: "magnet:?xt=urn:btih:" + "D".repeat(40) + "&dn=Frieren",
        bytes: 1024,
        seeders: 30,
        peers: 4,
        category: "anime",
        categoryId: [6000000]
      }
    ],
    total: { value: 1 }
  });
  const bridge = createMockBridge({ [`POST ${url}`]: body });
  const ns = await loadBundledPlugin("knaben", bridge);
  const res = await ns.search({ source: { id: "knaben", baseUrl }, query: "frieren" });
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0].infoHash, "d".repeat(40));
  assert.equal(bridge.calls[0].method, "POST");
  assert.equal(bridge.calls[0].url, url);
  assert.equal(bridge.calls[0].headers["content-type"], "application/json; charset=utf-8");
  assert.deepEqual(JSON.parse(bridge.calls[0].body).query, "frieren");
});

test("plugin fetch surfaces HTTP failures as errors", async () => {
  const url = "https://nyaa.si/?page=rss&q=frieren";
  const ns = await loadBundledPlugin(
    "nyaa_rss",
    createMockBridge({ [url]: { status: 503, statusText: "Service Unavailable", body: "busy" } })
  );
  await assert.rejects(
    () => ns.search({ source: { id: "nyaa_rss", baseUrl: "https://nyaa.si" }, query: "frieren" }),
    /HTTP 503/
  );
});

test("bare origin baseUrls resolve to default plugin endpoints", async () => {
  const emptyRss = `<rss version="2.0"><channel></channel></rss>`;

  const nyaa = await loadBundledPlugin(
    "nyaa_rss",
    createMockBridge({ "GET https://nyaa.land/?page=rss&q=frieren": emptyRss })
  );
  const nyaaRes = await nyaa.search({ source: { id: "nyaa_rss", baseUrl: "https://nyaa.land/" }, query: "frieren" });
  assert.equal(nyaaRes.items.length, 0);

  const sukebei = await loadBundledPlugin(
    "sukebei_rss",
    createMockBridge({ "GET https://sukebei.nyaa.si/?page=rss&q=abc": emptyRss })
  );
  assert.equal((await sukebei.search({ source: { id: "sukebei_rss", baseUrl: "https://sukebei.nyaa.si" }, query: "abc" })).items.length, 0);

  const acgrip = await loadBundledPlugin(
    "acgrip_rss",
    createMockBridge({ "GET https://acg.rip/.xml?term=frieren": emptyRss })
  );
  assert.equal((await acgrip.search({ source: { id: "acgrip_rss", baseUrl: "https://acg.rip" }, query: "frieren" })).items.length, 0);

  const mikan = await loadBundledPlugin(
    "mikan_rss",
    createMockBridge({ "GET https://mikanani.me/RSS/Search?searchstr=frieren": emptyRss })
  );
  assert.equal((await mikan.search({ source: { id: "mikan_rss", baseUrl: "https://mikanani.me" }, query: "frieren" })).items.length, 0);

  const knabenBridge = createMockBridge({
    "POST https://api.knaben.org/v1": JSON.stringify({ hits: [], total: { value: 0 } })
  });
  const knaben = await loadBundledPlugin("knaben", knabenBridge);
  assert.equal((await knaben.search({ source: { id: "knaben", baseUrl: "https://api.knaben.org" }, query: "frieren" })).items.length, 0);
  assert.equal(knabenBridge.calls[0].url, "https://api.knaben.org/v1");

  const tcsv = await loadBundledPlugin(
    "torrentscsv",
    createMockBridge({ "GET https://torrents-csv.com/service/search?q=frieren&size=30": JSON.stringify({ torrents: [] }) })
  );
  assert.equal((await tcsv.search({ source: { id: "torrentscsv", baseUrl: "https://torrents-csv.com" }, query: "frieren" })).items.length, 0);

  const yts = await loadBundledPlugin(
    "yts",
    createMockBridge({
      "GET https://yts.pw/api/v2/list_movies.json?query_term=dune&limit=20&page=1&sort_by=seeds": JSON.stringify({
        status: "ok",
        data: { movies: [], movie_count: 0 }
      })
    })
  );
  assert.equal((await yts.search({ source: { id: "yts", baseUrl: "https://yts.pw" }, query: "dune" })).items.length, 0);
});
