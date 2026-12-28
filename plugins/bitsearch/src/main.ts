import { extractAdultCode } from "@vela/plugin-shared/adult-code";
import { formatRelativeDate, parseRssDate } from "@vela/plugin-shared/format";
import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { seedersFooterItem, subtitleText } from "@vela/plugin-shared/item";
import { buildMagnetUri } from "@vela/plugin-shared/magnet";
import { parseReleaseTitle } from "@vela/plugin-shared/release-title";
import { formatBytes } from "@vela/plugin-shared/size";
import type {
  CategoryClassification,
  PluginMetaItem,
  PluginSearchItem,
  PluginSearchPage,
  PluginSearchRequest,
} from "@vela/plugin-shared/types";

const PAGE_SIZE = 20;

interface BitsearchResult {
  id?: string;
  infohash?: string;
  title?: string;
  size?: number | string;
  category?: number | string | null;
  subCategory?: number | string | null;
  seeders?: number | string;
  leechers?: number | string;
  downloads?: number | string;
  verified?: boolean;
  createdAt?: string | null;
  updatedAt?: string | null;
}

interface BitsearchPagination {
  page?: number;
  perPage?: number;
  total?: number;
  totalPages?: number;
  hasNext?: boolean;
  hasPrev?: boolean;
}

interface BitsearchSearchResponse {
  success?: boolean;
  query?: string;
  results?: BitsearchResult[];
  pagination?: BitsearchPagination;
  error?: { message?: string; status?: number };
}

function classifyBitsearchCategory(
  category: number | string | null | undefined,
  subCategory: number | string | null | undefined,
): CategoryClassification {
  if (typeof category === "number" || (typeof category === "string" && /^\d+$/.test(category.trim()))) {
    const catId = Number(category);
    const subId = subCategory !== null && subCategory !== undefined ? Number(subCategory) : NaN;
    if (catId === 10) return { category: "adult", enrichStrategy: "adult" };
    if (catId === 4) return { category: "anime", enrichStrategy: "anime" };
    if (catId === 2 || catId === 3) return { category: "video", enrichStrategy: "video" };
    if (catId === 5) return { category: "software", enrichStrategy: "none" };
    if (catId === 6) return { category: "game", enrichStrategy: "none" };
    if (catId === 7 || catId === 8) return { category: "audio", enrichStrategy: "none" };
    if (catId === 9) return { category: "book", enrichStrategy: "none" };
    if (catId === 1) {
      if (subId === 1) return { category: "audio", enrichStrategy: "none" };
      if (subId === 2) return { category: "video", enrichStrategy: "video" };
      if (subId === 4 || subId === 5 || subId === 7) return { category: "software", enrichStrategy: "none" };
    }
    return { category: "other", enrichStrategy: "none" };
  }

  const c = String(category || "").trim().toLowerCase();
  if (c.indexOf("xxx") >= 0 || c.indexOf("adult") >= 0 || c.indexOf("porn") >= 0) {
    return { category: "adult", enrichStrategy: "adult" };
  }
  if (c.indexOf("anime") >= 0) return { category: "anime", enrichStrategy: "anime" };
  if (c.indexOf("movie") >= 0 || c.indexOf("tv") >= 0 || c.indexOf("video") >= 0) {
    return { category: "video", enrichStrategy: "video" };
  }
  if (c.indexOf("audio") >= 0 || c.indexOf("music") >= 0) return { category: "audio", enrichStrategy: "none" };
  if (c.indexOf("game") >= 0) return { category: "game", enrichStrategy: "none" };
  if (c.indexOf("soft") >= 0 || c.indexOf("app") >= 0 || c.indexOf("iso") >= 0) {
    return { category: "software", enrichStrategy: "none" };
  }
  if (c.indexOf("book") >= 0 || c.indexOf("ebook") >= 0 || c.indexOf("course") >= 0) {
    return { category: "book", enrichStrategy: "none" };
  }
  return { category: "other", enrichStrategy: "none" };
}

function resolveSortParam(sortId: string | undefined): string {
  switch (sortId) {
    case "seeders":
      return "seeders";
    case "published_desc":
      return "date";
    case "size":
      return "size";
    default:
      return "relevance";
  }
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const endpoint = resolveEndpointUrl(req.source.baseUrl, "https://bitsearch.eu", "/api/v1/search");
  const query = String(req.query || "").trim();
  if (!query) return { items: [], nextCursor: null };

  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const sort = resolveSortParam(req.sortId);
  const params = [
    "q=" + encodeURIComponent(query),
    "sort=" + encodeURIComponent(sort),
    "order=desc",
    "page=" + page,
    "limit=" + PAGE_SIZE,
  ];
  const url = endpoint + "?" + params.join("&");

  const apiKey = String(req.source.apiKey || req.source.config?.apiKey || "").trim();
  const options = apiKey ? { headers: { "x-api-key": apiKey } } : undefined;
  const rawText = await fetchText(url, options);
  const root = JSON.parse(rawText) as BitsearchSearchResponse;
  if (root.success === false) {
    throw new Error(root.error?.message || "Bitsearch API error");
  }

  const list = Array.isArray(root.results) ? root.results : [];
  const items: PluginSearchItem[] = [];
  const seen = new Set<string>();

  for (let i = 0; i < list.length; i++) {
    const row = list[i];
    if (!row) continue;

    const title = String(row.title || "").trim();
    const rawHash = String(row.infohash || "").trim().toLowerCase();
    if (!title || !/^[0-9a-f]{40}$/.test(rawHash)) continue;
    if (seen.has(rawHash)) continue;
    seen.add(rawHash);

    const magnetUri = buildMagnetUri(rawHash, title);
    const sizeBytes = Math.max(0, Number(row.size) || 0);
    const seeders = Math.max(0, parseInt(String(row.seeders ?? 0), 10) || 0);
    const leechers = Math.max(0, parseInt(String(row.leechers ?? 0), 10) || 0);
    const rawDate = row.createdAt || row.updatedAt || null;
    const publishedAtEpochMs = (() => {
      if (!rawDate) return null;
      const ms = parseRssDate(rawDate);
      return ms > 0 ? ms : null;
    })();

    const rawCls = classifyBitsearchCategory(row.category, row.subCategory);
    const cls = (rawCls.category === "video" || rawCls.category === "other") && extractAdultCode(title)
      ? { category: "adult", enrichStrategy: "adult" }
      : rawCls;
    const shouldEnrich =
      cls.enrichStrategy === "anime" ||
      cls.enrichStrategy === "video" ||
      cls.enrichStrategy === "adult";
    const parsed = parseReleaseTitle(title);
    const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
    const langText = subtitleText(parsed);

    const meta: PluginMetaItem[] = [];
    if (shouldEnrich && parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
    if (shouldEnrich && parsed.codec) meta.push({ icon: "code", label: parsed.codec });
    if (langText) meta.push({ icon: "subtitle", label: langText });
    const pubLabel = formatRelativeDate(publishedAtEpochMs);
    if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

    const footer: PluginMetaItem[] = [];
    const sizeLabel = formatBytes(sizeBytes);
    if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
    footer.push(seedersFooterItem(seeders));

    const id = req.source.id + ":" + rawHash;
    items.push({
      id,
      dedupKey: rawHash,
      title,
      card: {
        layout: shouldEnrich ? "poster_side" : "compact",
        posterAspect: cls.category === "anime" || cls.category === "adult" ? 0.70 : 0.667,
        posterPolicy: "present_only",
        eyebrow: null,
        badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
        badgeTone: parsed.isBatch ? "tertiary" : "primary",
        title,
        meta,
        footer,
        ctaLabel: "下载",
        ctaIcon: "download",
        ctaAction: {
          type: "enqueue_magnet",
          uri: magnetUri,
          infoHash: rawHash,
          title,
          sizeBytes,
        },
      },
      sortMetrics: {
        sizeBytes,
        seeders,
        leechers,
        publishedAtEpochMs,
      },
      filterData: {
        resolution: parsed.resolution || "",
        languages: langs,
        isBatch: Boolean(parsed.isBatch),
      },
      primaryAction: { type: "open_detail" },
      longPressAction: { type: "copy", text: magnetUri, toast: "已复制磁力链接" },
      payload: {
        id: row.id ? String(row.id) : "",
        infoHash: rawHash,
        magnetUri,
      },
      magnetUri,
      infoHash: rawHash,
      category: cls.category,
      enrichStrategy: cls.enrichStrategy,
    });
  }

  const pagination = root.pagination;
  const hasNext = pagination
    ? Boolean(pagination.hasNext)
    : list.length >= PAGE_SIZE;

  return {
    items,
    nextCursor: items.length > 0 && hasNext ? String(page + 1) : null,
  };
}
