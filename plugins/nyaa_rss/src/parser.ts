import { parseRssDate } from "@vela/plugin-shared/format";
import { extractInfoHash, buildMagnetUri } from "@vela/plugin-shared/magnet";
import { nodeText, extract40HexHash } from "@vela/plugin-shared/rss";
import { parseHumanSize } from "@vela/plugin-shared/size";
import type { CategoryClassification, RssEntry, RssNode } from "@vela/plugin-shared/types";

export function parseNyaaItem(itemNode: RssNode, sourceId: string): RssEntry | null {
  const kids = Array.isArray(itemNode.children) ? itemNode.children : [];
  let title = "";
  let link = "";
  let guid = "";
  let infoHash = "";
  let sizeText = "";
  let sizeBytes = 0;
  let seeders = 0;
  let leechers = 0;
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
    else if (tag === "nyaa:infohash" || tag === "infohash") infoHash = text.toLowerCase();
    else if (tag === "nyaa:seeders" || tag === "seeders") {
      const n = parseInt(text, 10);
      if (!isNaN(n)) seeders = n;
    } else if (tag === "nyaa:leechers" || tag === "leechers") {
      const n = parseInt(text, 10);
      if (!isNaN(n)) leechers = n;
    } else if (tag === "nyaa:size") sizeText = text;
    else if (tag === "nyaa:categoryid") {
      if (text && categoryIds.indexOf(text) < 0) categoryIds.push(text);
    } else if (tag === "nyaa:category" || tag === "category") {
      if (text && !categoryLabel) categoryLabel = text;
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
    }
  }

  if (!torrentUrl && (/\.torrent$/i.test(link) || link.toLowerCase().indexOf("/download/") >= 0)) {
    torrentUrl = link;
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

  const resolvedSize = sizeBytes > 0 ? sizeBytes : Math.max(0, Number(parseHumanSize(sizeText)) || 0);
  if (!title || (!resolvedMagnet && !torrentUrl)) return null;

  return {
    id: resolvedHash ? (sourceId + ":" + resolvedHash) : (sourceId + ":" + (torrentUrl || link)),
    title: title,
    magnetUri: resolvedMagnet,
    infoHash: resolvedHash,
    sizeBytes: resolvedSize,
    seeders: Math.max(0, seeders),
    leechers: Math.max(0, leechers),
    category: categoryIds.length > 0 ? categoryIds.join(",") : categoryLabel,
    torrentUrl: torrentUrl || null,
    publishedAtEpochMs: publishedAtEpochMs,
  };
}

export function classifyNyaaCategory(rawCat: unknown): CategoryClassification {
  const c = String(rawCat || "").trim().toLowerCase();
  if (c.indexOf("1_") === 0 || c.indexOf("anime") >= 0) {
    return { category: "anime", enrichStrategy: "anime" };
  }
  if (c.indexOf("4_") === 0 || c.indexOf("live action") >= 0) {
    return { category: "video", enrichStrategy: "video" };
  }
  if (c.indexOf("2_") === 0 || c.indexOf("audio") >= 0) {
    return { category: "audio", enrichStrategy: "none" };
  }
  if (c.indexOf("3_") === 0 || c.indexOf("literature") >= 0) {
    return { category: "book", enrichStrategy: "none" };
  }
  if (c.indexOf("6_") === 0 || c.indexOf("software") >= 0) {
    return { category: "software", enrichStrategy: "none" };
  }
  return { category: "other", enrichStrategy: "none" };
}
