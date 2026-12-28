import { formatRelativeDate, parseRssDate } from "@vela/plugin-shared/format";
import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { buildEnqueueAction, seedersFooterItem, subtitleText } from "@vela/plugin-shared/item";
import { buildMagnetUri, extractInfoHash } from "@vela/plugin-shared/magnet";
import { parseReleaseTitle } from "@vela/plugin-shared/release-title";
import { extract40HexHash, findRssItems, nodeText } from "@vela/plugin-shared/rss";
import { formatBytes } from "@vela/plugin-shared/size";
import type {
  CategoryClassification,
  PluginMetaItem,
  PluginSearchItem,
  PluginSearchPage,
  PluginSearchRequest,
  RssEntry,
  RssNode,
} from "@vela/plugin-shared/types";

const PAGE_SIZE = 50;
const SFW_CATEGORIES = "2000,3000,4000,5000,7000,8000";
const CATEGORY_TO_TORZNAB: Record<string, string> = {
  movie: "2000",
  tv: "5000",
  anime: "5070",
  audio: "3000",
  software: "4000",
  book: "7000",
  adult: "6000",
};

function classifyTheRarBgCategory(rawCat: unknown): CategoryClassification {
  const parts = String(rawCat || "")
    .split(",")
    .map((s) => parseInt(s.trim(), 10))
    .filter((n) => !isNaN(n));
  if (parts.some((id) => id >= 6000 && id < 7000)) return { category: "adult", enrichStrategy: "adult" };
  if (parts.indexOf(5070) >= 0) return { category: "anime", enrichStrategy: "anime" };
  if (parts.some((id) => id >= 2000 && id < 3000)) return { category: "movie", enrichStrategy: "video" };
  if (parts.some((id) => id >= 5000 && id < 6000)) return { category: "tv", enrichStrategy: "video" };
  if (parts.some((id) => id >= 3000 && id < 4000)) return { category: "audio", enrichStrategy: "none" };
  if (parts.some((id) => id >= 4000 && id < 5000)) return { category: "software", enrichStrategy: "none" };
  if (parts.some((id) => id >= 7000 && id < 8000)) return { category: "book", enrichStrategy: "none" };
  return { category: "other", enrichStrategy: "none" };
}

function parseTorznabEntry(itemNode: RssNode, sourceId: string): RssEntry | null {
  const kids = Array.isArray(itemNode.children) ? itemNode.children : [];
  let title = "";
  let link = "";
  let guid = "";
  let infoHash = "";
  let sizeBytes = 0;
  let seeders = 0;
  let leechers: number | null = null;
  let peers: number | null = null;
  let magnetUrl = "";
  let torrentUrl = "";
  let publishedAtEpochMs: number | null = null;
  const categoryIds: string[] = [];
  let categoryLabel = "";

  for (let i = 0; i < kids.length; i++) {
    const el = kids[i];
    if (!el || typeof el === "string") continue;
    const tag = String(el.tagName || "").toLowerCase();
    const text = nodeText(el);
    const attrs = el.attributes || {};

    if (tag === "title") title = text;
    else if (tag === "link" && !link) link = text;
    else if (tag === "guid") guid = text;
    else if (tag === "size") {
      const n = parseInt(text, 10);
      if (!isNaN(n)) sizeBytes = n;
    } else if (tag === "category") {
      if (text && !categoryLabel) categoryLabel = text;
      if (/^\d+$/.test(text.trim()) && categoryIds.indexOf(text.trim()) < 0) {
        categoryIds.push(text.trim());
      }
    } else if (tag === "pubdate" && publishedAtEpochMs === null) {
      const ms = Number(parseRssDate(text));
      if (ms > 0) publishedAtEpochMs = ms;
    } else if (tag === "enclosure") {
      const encUrl = String(attrs.url || "").trim();
      const encLen = parseInt(String(attrs.length || "0"), 10) || 0;
      const encType = String(attrs.type || "").toLowerCase();
      if (encUrl.toLowerCase().indexOf("magnet:") === 0) magnetUrl = encUrl;
      else if (/\.torrent$/i.test(encUrl) || encType.indexOf("bittorrent") >= 0) torrentUrl = encUrl;
      if (encLen > 0 && sizeBytes <= 0) sizeBytes = encLen;
    } else if (tag === "torznab:attr") {
      const attrName = String(attrs.name || "").trim().toLowerCase();
      const attrVal = String(attrs.value || "").trim();
      if (attrName === "seeders") {
        const n = parseInt(attrVal, 10);
        if (!isNaN(n)) seeders = n;
      } else if (attrName === "leechers") {
        const n = parseInt(attrVal, 10);
        if (!isNaN(n)) leechers = n;
      } else if (attrName === "peers") {
        const n = parseInt(attrVal, 10);
        if (!isNaN(n)) peers = n;
      } else if (attrName === "size") {
        const n = parseInt(attrVal, 10);
        if (!isNaN(n)) sizeBytes = n;
      } else if (attrName === "infohash") {
        infoHash = attrVal.toLowerCase();
      } else if (attrName === "magneturl" && attrVal.toLowerCase().indexOf("magnet:") === 0) {
        magnetUrl = attrVal;
      } else if (attrName === "category" && attrVal && categoryIds.indexOf(attrVal) < 0) {
        categoryIds.push(attrVal);
      }
    }
  }

  let resolvedHash = "";
  if (/^[0-9a-f]{40}$/.test(infoHash)) resolvedHash = infoHash;
  else if (infoHash.length === 32) resolvedHash = extractInfoHash("magnet:?xt=urn:btih:" + infoHash) || "";
  if (!resolvedHash) resolvedHash = extractInfoHash(magnetUrl || link) || "";
  if (!resolvedHash) resolvedHash = extract40HexHash(link) || extract40HexHash(torrentUrl) || extract40HexHash(guid);

  let resolvedMagnet = "";
  if (magnetUrl.toLowerCase().indexOf("magnet:") === 0) resolvedMagnet = magnetUrl;
  else if (link.toLowerCase().indexOf("magnet:") === 0) resolvedMagnet = link;
  else if (resolvedHash.length === 40) resolvedMagnet = buildMagnetUri(resolvedHash, title);

  if (!title || (!resolvedMagnet && !torrentUrl)) return null;

  const resolvedLeechers = leechers !== null
    ? Math.max(0, leechers)
    : peers !== null
      ? Math.max(0, peers - seeders)
      : 0;

  return {
    id: resolvedHash ? sourceId + ":" + resolvedHash : sourceId + ":" + (torrentUrl || link),
    title,
    magnetUri: resolvedMagnet,
    infoHash: resolvedHash,
    sizeBytes: Math.max(0, sizeBytes),
    seeders: Math.max(0, seeders),
    leechers: resolvedLeechers,
    category: categoryIds.length > 0 ? categoryIds.join(",") : categoryLabel,
    torrentUrl: torrentUrl || null,
    publishedAtEpochMs,
  };
}

function parseTotalCount(xml: string): number | null {
  const match = /<torznab:response\b[^>]*\btotal=["'](\d+)["']/i.exec(xml);
  if (!match) return null;
  const parsed = parseInt(match[1], 10);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : null;
}

function buildSearchItem(e: RssEntry): PluginSearchItem {
  const cls = classifyTheRarBgCategory(e.category);
  const shouldEnrich = cls.enrichStrategy === "anime" || cls.enrichStrategy === "video" || cls.enrichStrategy === "adult";
  const parsed = parseReleaseTitle(e.title);
  const langText = subtitleText(parsed);
  const meta: PluginMetaItem[] = [];
  if (shouldEnrich && parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
  if (shouldEnrich && langText) meta.push({ icon: "subtitle", label: langText });
  if (shouldEnrich && parsed.codec) meta.push({ icon: "code", label: parsed.codec });
  const pubLabel = formatRelativeDate(e.publishedAtEpochMs);
  if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

  const footer: PluginMetaItem[] = [];
  const sizeLabel = formatBytes(e.sizeBytes);
  if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
  const seeders = Number(e.seeders || 0);
  if (seeders > 0) footer.push(seedersFooterItem(seeders));

  const copyText = e.magnetUri || e.torrentUrl || "";
  const filterData: Record<string, string | boolean> = {
    category: cls.category,
    isBatch: Boolean(parsed.isBatch),
  };
  if (parsed.resolution) {
    filterData.resolution = parsed.resolution.toLowerCase();
  }

  return {
    id: e.id,
    dedupKey: e.infoHash ? e.infoHash.toLowerCase() : e.id,
    title: e.title,
    card: {
      layout: shouldEnrich ? "poster_side" : "compact",
      posterAspect: cls.category === "anime" || cls.category === "adult" ? 0.70 : 0.667,
      posterPolicy: "present_only",
      badge: shouldEnrich ? parsed.episodeLabel || (parsed.isBatch ? "合集" : null) : null,
      badgeTone: parsed.isBatch ? "tertiary" : "primary",
      title: e.title,
      meta,
      footer,
      ctaLabel: "下载",
      ctaIcon: "download",
      ctaAction: buildEnqueueAction(e),
    },
    sortMetrics: {
      sizeBytes: e.sizeBytes || 0,
      seeders,
      leechers: e.leechers || 0,
      publishedAtEpochMs: e.publishedAtEpochMs || null,
    },
    filterData,
    primaryAction: { type: "open_detail" },
    longPressAction: copyText ? { type: "copy", text: copyText, toast: "已复制磁力链接" } : null,
    torrentUrl: e.torrentUrl || null,
    magnetUri: e.magnetUri || "",
    infoHash: e.infoHash || "",
    category: cls.category,
    enrichStrategy: cls.enrichStrategy,
  };
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const endpoint = resolveEndpointUrl(req.source.baseUrl, "https://therarbg.com", "/api/torznab");
  const offset = Math.max(0, parseInt(req.cursor || "0", 10) || 0);
  const query = String(req.query || "").trim();
  const rawIncludeAdult = req.source.config ? req.source.config.includeAdult : undefined;
  const includeAdult = rawIncludeAdult === undefined || rawIncludeAdult === null || String(rawIncludeAdult).trim() === ""
    ? true
    : String(rawIncludeAdult).trim().toLowerCase() === "true";

  const rawCategory = req.filters && typeof req.filters.category === "string"
    ? req.filters.category.trim().toLowerCase()
    : "";
  const selectedCat = CATEGORY_TO_TORZNAB[rawCategory] || "";

  const params: string[] = ["t=search", "limit=" + PAGE_SIZE];
  if (offset > 0) params.push("offset=" + offset);
  if (selectedCat) params.push("cat=" + selectedCat);
  else if (!includeAdult) params.push("cat=" + SFW_CATEGORIES);
  if (query) params.push("q=" + encodeURIComponent(query));

  const xml = await fetchText(endpoint + "?" + params.join("&"));
  const entries = findRssItems(xml)
    .map((node) => parseTorznabEntry(node, req.source.id))
    .filter((entry): entry is RssEntry => entry !== null);

  const total = parseTotalCount(xml);
  const nextOffset = offset + entries.length;
  const hasMore = entries.length > 0 && (
    total !== null ? nextOffset < total : entries.length >= PAGE_SIZE
  );

  return {
    items: entries.map(buildSearchItem),
    nextCursor: hasMore ? String(nextOffset) : null,
  };
}
