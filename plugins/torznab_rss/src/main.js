import { parse as parseXml } from "txml/txml";

const PAGE_SIZE = 50;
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

function parseTorznabItem(itemNode, sourceId) {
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
  let publishedAtEpochMs = null;
  const categoryIds = [];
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
      const ms = Number(host.date.parse(text));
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
  else if (infoHash.length === 32) resolvedHash = host.magnet.extractHash("magnet:?xt=urn:btih:" + infoHash) || "";
  if (!resolvedHash) resolvedHash = host.magnet.extractHash(magnetUrl || link) || "";
  if (!resolvedHash) resolvedHash = extract40HexHash(link) || extract40HexHash(torrentUrl) || extract40HexHash(guid);

  let resolvedMagnet = "";
  if (magnetUrl.toLowerCase().indexOf("magnet:") === 0) resolvedMagnet = magnetUrl;
  else if (link.toLowerCase().indexOf("magnet:") === 0) resolvedMagnet = link;
  else if (resolvedHash.length === 40) resolvedMagnet = host.magnet.build(resolvedHash, title);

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
    publishedAtEpochMs: publishedAtEpochMs
  };
}

function classifyTorznabCategory(rawCat) {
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

export async function search(req) {
  const base = (req.source.baseUrl || "").trim();
  if (!base) {
    throw new Error("请先配置 Torznab 接口地址");
  }
  const offset = Math.max(0, parseInt(req.cursor || "0", 10) || 0);
  const encoded = host.url.encode((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const apiKey = (req.source.config && req.source.config.apiKey || req.source.apiKey || "").trim();
  const keyPart = apiKey ? "&apikey=" + host.url.encode(apiKey) : "";
  const offsetPart = offset > 0 ? "&offset=" + offset : "";
  const xml = await host.http.get(
    base + sep + "t=search" + keyPart + "&limit=" + PAGE_SIZE + offsetPart + "&q=" + encoded,
    null
  );
  const entries = findRssItems(xml)
    .map((node) => parseTorznabItem(node, req.source.id))
    .filter((entry) => entry !== null);

  const items = entries.map((e) => {
    const cls = classifyTorznabCategory(e.category);
    const shouldEnrich = cls.enrichStrategy === "anime" || cls.enrichStrategy === "video" || cls.enrichStrategy === "adult";
    const parsed = JSON.parse(host.media.parseTitle(e.title));
    const meta = [];
    if (shouldEnrich && parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
    if (shouldEnrich && parsed.codec) meta.push({ icon: "code", label: parsed.codec });
    const pubLabel = host.format.relativeDate(e.publishedAtEpochMs);
    if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

    const footer = [];
    const sizeLabel = host.format.bytes(e.sizeBytes);
    if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
    const seeders = Number(e.seeders || 0);
    if (seeders > 0) {
      footer.push({
        icon: "arrow_upward",
        label: String(seeders),
        tone: seeders >= 20 ? "primary" : "muted"
      });
    }

    const copyText = e.magnetUri || e.torrentUrl || "";
    const downloadAction = e.torrentUrl
      ? { type: "enqueue_torrent", torrentUrl: e.torrentUrl, uri: e.magnetUri || "", infoHash: e.infoHash || "", title: e.title, sizeBytes: e.sizeBytes || 0 }
      : { type: "enqueue_magnet", uri: e.magnetUri || "", infoHash: e.infoHash || "", title: e.title, sizeBytes: e.sizeBytes || 0 };

    return {
      id: e.id,
      dedupKey: e.infoHash ? e.infoHash.toLowerCase() : e.id,
      title: e.title,
      card: {
        layout: shouldEnrich ? "poster_side" : "compact",
        posterAspect: (cls.category === "anime" || cls.category === "adult") ? 0.70 : 0.667,
        posterPolicy: "present_only",
        badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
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
      category: cls.category,
      enrichStrategy: cls.enrichStrategy
    };
  });

  return {
    items: items,
    nextCursor: entries.length >= PAGE_SIZE ? String(offset + PAGE_SIZE) : null
  };
}
