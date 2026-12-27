import { parseRssDate } from "@vela/plugin-shared/format";
import { extractInfoHash, buildMagnetUri } from "@vela/plugin-shared/magnet";
import { nodeText, extract40HexHash } from "@vela/plugin-shared/rss";
import type { RssEntry, RssNode } from "@vela/plugin-shared/types";

export function parseMikanItem(itemNode: RssNode, sourceId: string): RssEntry | null {
  const kids = Array.isArray(itemNode.children) ? itemNode.children : [];
  let title = "";
  let link = "";
  let guid = "";
  let infoHash = "";
  let sizeBytes = 0;
  let magnetUrl = "";
  let torrentUrl = "";
  let publishedAtEpochMs: number | null = null;

  for (let i = 0; i < kids.length; i++) {
    const el = kids[i];
    if (!el || typeof el === "string") continue;
    const tag = String(el.tagName || "").toLowerCase();
    const text = nodeText(el);
    const attrs = el.attributes || {};

    if (tag === "title") title = text;
    else if (tag === "link" && !link) link = text;
    else if (tag === "guid") guid = text;
    else if (tag === "pubdate" && publishedAtEpochMs === null) {
      const ms = Number(parseRssDate(text));
      if (ms > 0) publishedAtEpochMs = ms;
    } else if (tag === "torrent") {
      // Mikan-specific <torrent xmlns="https://mikanani.me/0.1/"> element.
      const subKids = Array.isArray(el.children) ? el.children : [];
      for (let j = 0; j < subKids.length; j++) {
        const sub = subKids[j];
        if (!sub || typeof sub === "string") continue;
        const subTag = String(sub.tagName || "").toLowerCase();
        const subText = nodeText(sub);
        if (subTag === "contentlength" || subTag === "torrent:contentlength") {
          const n = parseInt(subText, 10);
          if (!isNaN(n)) sizeBytes = n;
        } else if (subTag === "link" && !link) {
          link = subText;
        } else if (subTag === "infohash" && !infoHash) {
          infoHash = subText.toLowerCase();
        } else if (subTag === "pubdate") {
          const ms = Number(parseRssDate(subText));
          if (ms > 0) publishedAtEpochMs = ms;
        }
      }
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

  let resolvedHash = /^[0-9a-f]{40}$/.test(infoHash) ? infoHash : "";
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
    seeders: 0,
    leechers: 0,
    torrentUrl: torrentUrl || null,
    publishedAtEpochMs: publishedAtEpochMs,
  };
}
