import { parse as parseXml } from "txml/txml";

const PAGE_SIZE = 75;
const XML_OPTIONS = {
  selfClosingTags: [],
  decodeEntities: true,
  skipXmlDeclaration: true,
  maxDepth: 32
};

function nodeText(node) {
  if (!node || !Array.isArray(node.children)) return "";
  let out = "";
  for (let i = 0; i < node.children.length; i++) {
    const ch = node.children[i];
    if (typeof ch === "string") out += ch;
  }
  return out.trim();
}

function findRssItems(xml) {
  const trimmed = String(xml || "").trim();
  if (!trimmed) return [];
  if (/^<!doctype\s+html/i.test(trimmed) || /^<html[\s>]/i.test(trimmed)) {
    throw new Error("节点返回 HTML 页面而非 RSS（可能被拦截或维护中）");
  }
  const nodes = parseXml(trimmed, XML_OPTIONS);
  for (let i = 0; i < nodes.length; i++) {
    const root = nodes[i];
    if (!root || typeof root === "string" || String(root.tagName || "").toLowerCase() !== "rss") continue;
    const kids = Array.isArray(root.children) ? root.children : [];
    for (let j = 0; j < kids.length; j++) {
      const ch = kids[j];
      if (!ch || typeof ch === "string" || String(ch.tagName || "").toLowerCase() !== "channel") continue;
      return (ch.children || []).filter(
        (n) => n && typeof n !== "string" && String(n.tagName || "").toLowerCase() === "item"
      );
    }
  }
  return [];
}

function extract40HexHash(url) {
  const m = /(?:^|[^0-9a-fA-F])([0-9a-fA-F]{40})(?![0-9a-fA-F])/.exec(String(url || ""));
  return m ? m[1].toLowerCase() : "";
}

function parseSukebeiItem(itemNode, sourceId) {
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
  let publishedAtEpochMs = null;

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
    else if (tag === "pubdate" && publishedAtEpochMs === null) {
      const ms = Number(host.date.parse(text));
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
  else if (infoHash.length === 32) resolvedHash = host.magnet.extractHash("magnet:?xt=urn:btih:" + infoHash) || "";
  if (!resolvedHash) resolvedHash = host.magnet.extractHash(magnetUrl || link) || "";
  if (!resolvedHash) resolvedHash = extract40HexHash(link) || extract40HexHash(torrentUrl) || extract40HexHash(guid);

  let resolvedMagnet = "";
  if (magnetUrl.toLowerCase().indexOf("magnet:") === 0) resolvedMagnet = magnetUrl;
  else if (link.toLowerCase().indexOf("magnet:") === 0) resolvedMagnet = link;
  else if (resolvedHash.length === 40) resolvedMagnet = host.magnet.build(resolvedHash, title);

  const resolvedSize = sizeBytes > 0 ? sizeBytes : Math.max(0, Number(host.size.parse(sizeText)) || 0);
  if (!title || (!resolvedMagnet && !torrentUrl)) return null;

  return {
    id: resolvedHash ? (sourceId + ":" + resolvedHash) : (sourceId + ":" + (torrentUrl || link)),
    title: title,
    magnetUri: resolvedMagnet,
    infoHash: resolvedHash,
    sizeBytes: resolvedSize,
    seeders: Math.max(0, seeders),
    leechers: Math.max(0, leechers),
    torrentUrl: torrentUrl || null,
    publishedAtEpochMs: publishedAtEpochMs
  };
}

export async function search(req) {
  const base = (req.source.baseUrl || "https://sukebei.nyaa.si/?page=rss").trim();
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = host.url.encode((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const pagePart = page > 1 ? "&p=" + page : "";
  const xml = await host.http.get(base + sep + "q=" + encoded + pagePart, null);
  const entries = findRssItems(xml)
    .map((node) => parseSukebeiItem(node, req.source.id))
    .filter((entry) => entry !== null);

  const items = entries.map((e) => {
    const parsed = JSON.parse(host.media.parseTitle(e.title));
    const meta = [];
    if (parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
    if (parsed.codec) meta.push({ icon: "code", label: parsed.codec });
    const pubLabel = host.format.relativeDate(e.publishedAtEpochMs);
    if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

    const footer = [];
    const sizeLabel = host.format.bytes(e.sizeBytes);
    if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
    const seeders = Number(e.seeders || 0);
    footer.push({
      icon: "arrow_upward",
      label: String(seeders),
      tone: seeders >= 20 ? "primary" : "muted"
    });

    const copyText = e.magnetUri || e.torrentUrl || "";
    const downloadAction = e.torrentUrl
      ? { type: "enqueue_torrent", torrentUrl: e.torrentUrl, uri: e.magnetUri || "", infoHash: e.infoHash || "", title: e.title, sizeBytes: e.sizeBytes || 0 }
      : { type: "enqueue_magnet", uri: e.magnetUri || "", infoHash: e.infoHash || "", title: e.title, sizeBytes: e.sizeBytes || 0 };

    return {
      id: e.id,
      dedupKey: e.infoHash ? e.infoHash.toLowerCase() : e.id,
      title: e.title,
      card: {
        layout: "poster_side",
        posterAspect: 0.70,
        posterPolicy: "present_only",
        badge: parsed.episodeLabel || null,
        badgeTone: parsed.isBatch ? "tertiary" : "primary",
        title: e.title,
        meta: meta,
        footer: footer,
        ctaLabel: "下载",
        ctaIcon: "download",
        ctaAction: downloadAction
      },
      sortMetrics: {
        sizeBytes: e.sizeBytes || 0,
        seeders: seeders,
        leechers: e.leechers || 0,
        publishedAtEpochMs: e.publishedAtEpochMs || null
      },
      primaryAction: { type: "open_detail" },
      longPressAction: copyText ? { type: "copy", text: copyText, toast: "已复制磁力链接" } : null,
      torrentUrl: e.torrentUrl || null,
      magnetUri: e.magnetUri || "",
      infoHash: e.infoHash || "",
      category: "adult",
      enrichStrategy: "adult"
    };
  });

  return {
    items: items,
    nextCursor: entries.length >= PAGE_SIZE ? String(page + 1) : null
  };
}
