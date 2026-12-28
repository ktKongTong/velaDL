import { formatRelativeDate, parseRssDate } from "@vela/plugin-shared/format";
import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { buildEnqueueAction, subtitleText } from "@vela/plugin-shared/item";
import { buildMagnetUri, extractInfoHash } from "@vela/plugin-shared/magnet";
import { parseReleaseTitle } from "@vela/plugin-shared/release-title";
import { extract40HexHash, findRssItems, nodeText } from "@vela/plugin-shared/rss";
import { formatBytes, parseHumanSize } from "@vela/plugin-shared/size";
import type {
  CategoryClassification,
  PluginMetaItem,
  PluginSearchItem,
  PluginSearchPage,
  PluginSearchRequest,
  RssNode,
} from "@vela/plugin-shared/types";

function decodeHtmlAttr(raw: string): string {
  return raw
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, "\"")
    .replace(/&#39;/g, "'")
    .replace(/&#x3D;/gi, "=");
}

function classifyTokyoCategory(rawCat: string): CategoryClassification {
  const c = rawCat.trim().toLowerCase();
  if (c === "hentai" || c.indexOf("hentai") >= 0 || c.indexOf("adult") >= 0 || c.indexOf("jav") >= 0) {
    return { category: "adult", enrichStrategy: "adult" };
  }
  if (c.indexOf("anime") >= 0 || c === "raw" || c.indexOf("non-english") >= 0) {
    return { category: "anime", enrichStrategy: "anime" };
  }
  if (c.indexOf("live") >= 0 || c.indexOf("drama") >= 0) {
    return { category: "video", enrichStrategy: "video" };
  }
  if (c.indexOf("music") >= 0 || c.indexOf("audio") >= 0) {
    return { category: "audio", enrichStrategy: "none" };
  }
  if (c.indexOf("manga") >= 0 || c.indexOf("book") >= 0) {
    return { category: "book", enrichStrategy: "none" };
  }
  return { category: "other", enrichStrategy: "none" };
}

function parseDescription(desc: string): { magnetUri: string; torrentUrl: string; sizeBytes: number } {
  const magnetMatch = /href="(magnet:\?[^"]+)"/i.exec(desc);
  const magnetUri = magnetMatch ? decodeHtmlAttr(magnetMatch[1]) : "";
  const torrentMatch = /href="(https?:\/\/[^"]+\.torrent[^"]*)"/i.exec(desc);
  const torrentUrl = torrentMatch ? decodeHtmlAttr(torrentMatch[1]) : "";
  const sizeMatch = /Size:\s*([0-9.]+\s*[KMGTPE]?i?B)/i.exec(desc);
  const sizeBytes = sizeMatch ? parseHumanSize(sizeMatch[1]) : 0;
  return { magnetUri, torrentUrl, sizeBytes };
}

function parseItem(node: RssNode, sourceId: string): PluginSearchItem | null {
  const kids = Array.isArray(node.children) ? node.children : [];
  let title = "";
  let link = "";
  let guid = "";
  let desc = "";
  let categoryRaw = "";
  let publishedAtEpochMs: number | null = null;

  for (let i = 0; i < kids.length; i++) {
    const el = kids[i];
    if (!el || typeof el === "string") continue;
    const tag = String(el.tagName || "").toLowerCase();
    const text = nodeText(el);
    if (tag === "title") title = text;
    else if (tag === "link" && !link) link = text;
    else if (tag === "guid") guid = text;
    else if (tag === "description") desc = text;
    else if (tag === "category" && !categoryRaw) categoryRaw = text;
    else if (tag === "pubdate" && publishedAtEpochMs === null) {
      const ms = parseRssDate(text);
      if (ms > 0) publishedAtEpochMs = ms;
    }
  }

  const parsedDesc = parseDescription(desc);
  let torrentUrl = parsedDesc.torrentUrl;
  if (!torrentUrl && /\.torrent(?:$|\?)/i.test(link)) torrentUrl = link;

  const rawMagnet = parsedDesc.magnetUri || (link.toLowerCase().startsWith("magnet:") ? link : "");
  const infoHash = extractInfoHash(rawMagnet) || extract40HexHash(torrentUrl) || extract40HexHash(link);
  const magnetUri = rawMagnet || (infoHash ? buildMagnetUri(infoHash, title) : "");
  if (!title || (!magnetUri && !torrentUrl)) return null;

  const sizeBytes = parsedDesc.sizeBytes;
  const cls = classifyTokyoCategory(categoryRaw);
  const shouldEnrich =
    cls.enrichStrategy === "anime" ||
    cls.enrichStrategy === "video" ||
    cls.enrichStrategy === "adult";
  const parsed = parseReleaseTitle(title);
  const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
  const langText = subtitleText(parsed);
  const hasMediaHint = shouldEnrich && Boolean(parsed.releaseGroup || parsed.episodeLabel || langText);

  const meta: PluginMetaItem[] = [];
  if (parsed.releaseGroup) meta.push({ icon: "groups", label: parsed.releaseGroup });
  if (parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
  if (langText) meta.push({ icon: "subtitle", label: langText });
  if (parsed.codec) meta.push({ icon: "code", label: parsed.codec });
  const pubLabel = formatRelativeDate(publishedAtEpochMs);
  if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

  const footer: PluginMetaItem[] = [];
  const sizeLabel = formatBytes(sizeBytes);
  if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
  if (categoryRaw) footer.push({ label: categoryRaw, tone: "muted" });

  const id = infoHash ? sourceId + ":" + infoHash : sourceId + ":" + (guid || torrentUrl || title);
  const downloadAction = buildEnqueueAction({
    title,
    torrentUrl: torrentUrl || null,
    magnetUri,
    infoHash,
    sizeBytes,
  });
  const copyText = magnetUri || torrentUrl || "";

  return {
    id,
    dedupKey: infoHash || id,
    title,
    card: {
      layout: shouldEnrich ? "poster_side" : "compact",
      posterAspect: cls.category === "video" ? 0.667 : 0.70,
      posterPolicy: "present_only",
      eyebrow: hasMediaHint ? (parsed.cleanTitle || null) : null,
      badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
      badgeTone: parsed.isBatch ? "tertiary" : "primary",
      title,
      meta,
      footer,
      ctaLabel: "下载",
      ctaIcon: "download",
      ctaAction: downloadAction,
    },
    sortMetrics: {
      sizeBytes,
      publishedAtEpochMs,
    },
    filterData: {
      resolution: parsed.resolution || "",
      languages: langs,
      releaseGroup: parsed.releaseGroup || "",
      isBatch: Boolean(parsed.isBatch),
    },
    primaryAction: { type: "open_detail" },
    longPressAction: copyText ? { type: "copy", text: copyText, toast: "已复制磁力链接" } : null,
    payload: {
      infoHash,
      magnetUri,
      torrentUrl,
    },
    torrentUrl: torrentUrl || null,
    magnetUri,
    infoHash,
    category: cls.category,
    enrichStrategy: cls.enrichStrategy,
  };
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const endpoint = resolveEndpointUrl(req.source.baseUrl, "https://www.tokyotosho.info", "/rss.php");
  const query = String(req.query || "").trim();
  const url = query ? endpoint + "?terms=" + encodeURIComponent(query) : endpoint;
  const xml = await fetchText(url);
  const items = findRssItems(xml)
    .map((node) => parseItem(node, req.source.id))
    .filter((entry): entry is PluginSearchItem => entry !== null);
  return { items, nextCursor: null };
}
