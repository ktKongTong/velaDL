import { fetchText } from "@vela/plugin-shared/http";
import type {
  PluginDetailModel,
  PluginDetailRequest,
  PluginMetaItem,
  PluginResourceItem,
  PluginSearchItem,
  PluginSearchPage,
  PluginSearchRequest,
} from "@vela/plugin-shared/types";
import {
  REQUEST_HEADERS,
  normalizeBaseUrl,
  upgradeHttps,
  buildJavBusSearchItem,
  buildJavBusGallery,
  buildJavBusResource,
  type JavBusDetailResponse,
  type JavBusMagnetRaw,
  type JavBusPayload,
  type JavBusSearchResponse,
} from "./item.ts";

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage<JavBusPayload>> {
  const origin = normalizeBaseUrl(req.source.baseUrl);
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const url = origin + "/api/movies/search?keyword=" + encoded + "&magnet=exist&page=" + page;
  const raw = await fetchText(url, { headers: REQUEST_HEADERS });
  const trimmed = (raw || "").trim();
  if (!trimmed.startsWith("{")) {
    throw new Error("JavBus 节点返回非 JSON 数据");
  }
  const root = JSON.parse(trimmed) as JavBusSearchResponse;
  const movies = Array.isArray(root.movies) ? root.movies : [];

  const items: PluginSearchItem<JavBusPayload>[] = [];
  for (let i = 0; i < movies.length; i++) {
    const m = movies[i];
    if (!m) continue;
    const movieId = String(m.id || "").trim();
    const title = String(m.title || "").trim();
    if (!movieId || !title) continue;
    items.push(buildJavBusSearchItem(req, m));
  }

  const pagination = root.pagination;
  const hasNext = Boolean(pagination && pagination.hasNextPage) && items.length > 0;
  let nextCursor: string | null = null;
  if (hasNext) {
    const np = pagination && typeof pagination.nextPage === "number" ? pagination.nextPage : page + 1;
    nextCursor = String(np > page ? np : page + 1);
  }

  return { items: items, nextCursor: nextCursor };
}

export async function loadDetail(req: PluginDetailRequest<JavBusPayload>): Promise<PluginDetailModel> {
  const origin = normalizeBaseUrl(req.source.baseUrl);
  const payload = (req.item && req.item.payload) || {} as JavBusPayload;
  const movieId = String(payload.movieId || "").trim();
  if (!movieId) {
    throw new Error("缺少影片番号");
  }
  const encodedId = encodeURIComponent(movieId);
  const detailRaw = await fetchText(origin + "/api/movies/" + encodedId, { headers: REQUEST_HEADERS });
  const detailTrimmed = (detailRaw || "").trim();
  if (!detailTrimmed.startsWith("{")) {
    throw new Error("未能解析影片详情");
  }
  const obj = JSON.parse(detailTrimmed) as JavBusDetailResponse;
  const rawTitle = String(obj.title || payload.title || movieId).trim();
  const title = rawTitle.startsWith(movieId)
    ? rawTitle.slice(movieId.length).trim() || rawTitle
    : rawTitle;
  const coverUrl = upgradeHttps(obj.img) || upgradeHttps(payload.coverUrl);
  const date = obj.date ? String(obj.date).trim() : (payload.date || "");
  const videoLength = parseInt(String(obj.videoLength ?? ""), 10);
  const stars = Array.isArray(obj.stars)
    ? obj.stars.map((s) => (s && s.name ? String(s.name).trim() : "")).filter(Boolean)
    : [];
  const genres = Array.isArray(obj.genres)
    ? obj.genres.map((g) => (g && g.name ? String(g.name).trim() : "")).filter(Boolean)
    : [];
  const producer = obj.producer && obj.producer.name ? String(obj.producer.name).trim() : "";
  const series = obj.series && obj.series.name ? String(obj.series.name).trim() : "";

  const gallery = buildJavBusGallery(obj, coverUrl, movieId);

  const resources: PluginResourceItem[] = [];
  const gid = obj.gid ? String(obj.gid).trim() : "";
  const uc = obj.uc !== undefined && obj.uc !== null ? String(obj.uc).trim() : "";
  if (gid && uc) {
    const magnetUrl = origin + "/api/magnets/" + encodedId
      + "?gid=" + encodeURIComponent(gid)
      + "&uc=" + encodeURIComponent(uc)
      + "&sortBy=date&sortOrder=desc";
    const magnetsRaw = await fetchText(magnetUrl, { headers: REQUEST_HEADERS });
    const magnetsTrimmed = (magnetsRaw || "").trim();
    if (magnetsTrimmed.startsWith("[")) {
      const arr = JSON.parse(magnetsTrimmed) as JavBusMagnetRaw[];
      for (let i = 0; i < arr.length; i++) {
        if (!arr[i]) continue;
        const resource = buildJavBusResource(movieId, arr[i]);
        if (resource) resources.push(resource);
      }
    }
  }

  const meta: PluginMetaItem[] = [];
  if (date) meta.push({ icon: "calendar", label: date });
  if (videoLength > 0) meta.push({ icon: "schedule", label: videoLength + " 分钟" });
  if (stars.length > 0) meta.push({ icon: "person", label: stars.slice(0, 3).join(" ") });

  const secondaryLines: string[] = [];
  const sub = [producer, series].filter(Boolean).join("  ");
  if (sub) secondaryLines.push(sub);

  return {
    backdropUrl: coverUrl,
    eyebrow: movieId,
    title: title,
    meta: meta,
    secondaryLines: secondaryLines,
    tags: genres.slice(0, 8),
    gallery: gallery,
    resourcesTitle: "磁力链接",
    resources: resources,
  };
}
