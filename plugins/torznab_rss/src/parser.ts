import { parseRssDate } from "@vela/plugin-shared/format";
import { extractInfoHash, buildMagnetUri } from "@vela/plugin-shared/magnet";
import { nodeText, extract40HexHash } from "@vela/plugin-shared/rss";
import type { CategoryClassification, RssEntry, RssNode } from "@vela/plugin-shared/types";

export function parseTorznabItem(itemNode: RssNode, sourceId: string): RssEntry | null {
  const kids = Array.isArray(itemNode.children) ? itemNode.children : [];
  let title = "";
  let link = "";
  let guid = "";
  let infoHash = "";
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
    else if (tag === "size") {
      const n = parseInt(text, 10);
      if (!isNaN(n)) sizeBytes = n;
    } else if (tag === "category") {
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
    } else if (tag === "media:content") {
      const mediaUrl = String(attrs.url || "").trim();
      const mediaLen = parseInt(String(attrs.fileSize || "0"), 10) || 0;
      if (/\.torrent$/i.test(mediaUrl) && !torrentUrl) torrentUrl = mediaUrl;
      if (mediaLen > 0 && sizeBytes <= 0) sizeBytes = mediaLen;
    } else if (tag === "torznab:attr") {
      const attrName = String(attrs.name || "").trim().toLowerCase();
      const attrVal = String(attrs.value || "").trim();
      if (attrName === "seeders") {
        const n = parseInt(attrVal, 10);
        if (!isNaN(n)) seeders = n;
      } else if (attrName === "peers" || attrName === "leechers") {
        const n = parseInt(attrVal, 10);
        if (!isNaN(n)) leechers = n;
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

  if (!title || (!resolvedMagnet && !torrentUrl)) return null;

  return {
    id: resolvedHash ? (sourceId + ":" + resolvedHash) : (sourceId + ":" + (torrentUrl || link)),
    title: title,
    magnetUri: resolvedMagnet,
    infoHash: resolvedHash,
    sizeBytes: Math.max(0, sizeBytes),
    seeders: Math.max(0, seeders),
    leechers: Math.max(0, leechers),
    category: categoryIds.length > 0 ? categoryIds.join(",") : categoryLabel,
    torrentUrl: torrentUrl || null,
    publishedAtEpochMs: publishedAtEpochMs,
  };
}

export function classifyTorznabCategory(rawCat: unknown): CategoryClassification {
  const parts = String(rawCat || "").split(",").map((s) => parseInt(s.trim(), 10)).filter((n) => !isNaN(n));
  if (parts.some((id) => id >= 6000 && id < 7000)) return { category: "adult", enrichStrategy: "adult" };
  if (parts.indexOf(5070) >= 0) return { category: "anime", enrichStrategy: "anime" };
  if (parts.some((id) => id >= 2000 && id < 3000)) return { category: "movie", enrichStrategy: "video" };
  if (parts.some((id) => id >= 5000 && id < 6000)) return { category: "tv", enrichStrategy: "video" };
  if (parts.some((id) => id >= 3000 && id < 4000)) return { category: "audio", enrichStrategy: "none" };
  if (parts.some((id) => id >= 4000 && id < 5000)) return { category: "software", enrichStrategy: "none" };
  if (parts.some((id) => id >= 7000 && id < 8000)) return { category: "book", enrichStrategy: "none" };
  return { category: "other", enrichStrategy: "none" };
}
