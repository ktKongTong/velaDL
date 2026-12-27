import { parseRssDate } from "@vela/plugin-shared/format";
import { extractInfoHash, buildMagnetUri } from "@vela/plugin-shared/magnet";
import { parseHumanSize } from "@vela/plugin-shared/size";
import type {
  PluginGalleryItem,
  PluginMetaItem,
  PluginResourceItem,
  PluginSearchItem,
  PluginSearchRequest,
} from "@vela/plugin-shared/types";

interface JavBusMovieRaw {
  id?: string | number;
  title?: string;
  img?: string;
  date?: string;
  tags?: unknown[];
}

export interface JavBusSearchResponse {
  movies?: JavBusMovieRaw[];
  pagination?: {
    hasNextPage?: boolean;
    nextPage?: number;
  };
}

interface JavBusSampleRaw {
  id?: string | number;
  thumbnail?: string;
  src?: string;
}

interface JavBusNamedRef {
  name?: string;
}

export interface JavBusDetailResponse {
  title?: string;
  img?: string;
  date?: string;
  videoLength?: string | number;
  stars?: JavBusNamedRef[];
  genres?: JavBusNamedRef[];
  producer?: JavBusNamedRef | null;
  series?: JavBusNamedRef | null;
  samples?: JavBusSampleRaw[];
  gid?: string | number;
  uc?: string | number | null;
}

export interface JavBusMagnetRaw {
  id?: string;
  link?: string;
  title?: string;
  size?: string;
  numberSize?: number | string;
  shareDate?: string;
  isHD?: boolean;
  hasSubtitle?: boolean;
}

export interface JavBusPayload {
  movieId: string;
  coverUrl: string;
  date: string;
  title: string;
}

export const REQUEST_HEADERS: Record<string, string> = {
  Accept: "application/json",
  "User-Agent": "velaDL/1.0 (Android)",
};

export function normalizeBaseUrl(raw: string | undefined | null): string {
  let base = (raw || "").trim().replace(/\/+$/, "");
  if (base.toLowerCase().endsWith("/api")) {
    base = base.slice(0, -4).replace(/\/+$/, "");
  }
  return base;
}

export function upgradeHttps(raw: unknown): string | null {
  if (!raw || typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const lower = trimmed.toLowerCase();
  if (lower.startsWith("https://")) return trimmed;
  if (lower.startsWith("http://")) return "https://" + trimmed.slice(7);
  if (trimmed.startsWith("//")) return "https:" + trimmed;
  return null;
}

function hasTag(tags: unknown[], zh: string, en: string): boolean {
  if (!Array.isArray(tags)) return false;
  return tags.some((t) => {
    const s = String(t || "").trim();
    return s.indexOf(zh) >= 0 || s.toUpperCase() === en;
  });
}

function isHex40(s: string): boolean {
  return /^[0-9a-f]{40}$/i.test(s.trim());
}

export function buildJavBusSearchItem(
  req: PluginSearchRequest,
  m: JavBusMovieRaw,
): PluginSearchItem<JavBusPayload> {
  const movieId = String(m.id || "").trim();
  const title = String(m.title || "").trim();
  const coverUrl = upgradeHttps(m.img);
  const date = m.date ? String(m.date).trim() : "";
  const tags = Array.isArray(m.tags) ? m.tags : [];
  const isHd = hasTag(tags, "高清", "HD");
  const hasSubtitle = hasTag(tags, "字幕", "SUB");
  const publishedAt = date ? parseRssDate(date) : 0;

  const meta: PluginMetaItem[] = [];
  if (isHd) meta.push({ icon: "hd", label: "高清" });
  if (hasSubtitle) meta.push({ icon: "subtitle", label: "字幕" });

  const footer: PluginMetaItem[] = [];
  if (date) footer.push({ icon: "calendar", label: date, tone: "muted" });

  return {
    id: req.source.id + ":" + movieId,
    dedupKey: "javbus:" + movieId.toLowerCase(),
    title: title,
    card: {
      layout: "poster_side",
      posterAspect: 0.70,
      posterPolicy: "reserve",
      coverUrl: coverUrl,
      eyebrow: movieId,
      eyebrowStyle: "mono",
      title: title,
      meta: meta,
      footer: footer,
      ctaLabel: "磁力",
      ctaIcon: "link",
      ctaAction: { type: "open_detail" },
    },
    sortMetrics: {
      sizeBytes: 0,
      seeders: 0,
      leechers: 0,
      publishedAtEpochMs: publishedAt > 0 ? publishedAt : null,
    },
    filterData: {
      isHd: isHd,
      hasSubtitle: hasSubtitle,
    },
    primaryAction: { type: "open_detail" },
    longPressAction: { type: "copy", text: movieId, toast: "已复制番号" },
    payload: {
      movieId: movieId,
      coverUrl: coverUrl || "",
      date: date,
      title: title,
    },
  };
}

export function buildJavBusGallery(
  obj: JavBusDetailResponse,
  coverUrl: string | null,
  movieId: string,
): PluginGalleryItem[] {
  const gallery: PluginGalleryItem[] = [];
  if (coverUrl) {
    gallery.push({
      id: "cover:" + movieId,
      thumbUrl: coverUrl,
      fullUrl: coverUrl,
      badge: "封面",
    });
  }
  if (Array.isArray(obj.samples)) {
    for (let i = 0; i < obj.samples.length; i++) {
      const s = obj.samples[i];
      if (!s) continue;
      const thumb = upgradeHttps(s.thumbnail);
      const full = upgradeHttps(s.src);
      if (!thumb && !full) continue;
      const displayThumb = thumb || full;
      const displayFull = full || thumb;
      if (!displayThumb || !displayFull) continue;
      if (displayFull === coverUrl && displayThumb === coverUrl) continue;
      gallery.push({
        id: "sample:" + (s.id || i),
        thumbUrl: displayThumb,
        fullUrl: displayFull,
        badge: null,
      });
    }
  }
  return gallery;
}

export function buildJavBusResource(movieId: string, m: JavBusMagnetRaw): PluginResourceItem | null {
  const rawLink = String(m.link || "").trim();
  const rawId = String(m.id || "").trim();
  const extracted = extractInfoHash(rawLink);
  const hash = (extracted || (isHex40(rawId) ? rawId.toLowerCase() : "")).toLowerCase();
  if (!hash) return null;

  const mTitle = String(m.title || "").trim() || hash;
  const magnetUri = rawLink.toLowerCase().startsWith("magnet:")
    ? rawLink
    : buildMagnetUri(hash, mTitle);
  const sizeLabel = String(m.size || "").trim();
  const numberSize = Number(m.numberSize);
  const sizeBytes = Number.isFinite(numberSize) && numberSize > 0
    ? Math.round(numberSize)
    : parseHumanSize(sizeLabel);
  const shareDate = m.shareDate ? String(m.shareDate).trim() : "";
  const mMeta: PluginMetaItem[] = [];
  if (m.isHD) mMeta.push({ icon: "hd", label: "高清" });
  if (m.hasSubtitle) mMeta.push({ icon: "subtitle", label: "字幕" });

  return {
    id: "javbus:" + movieId + ":" + hash,
    title: mTitle,
    infoHash: hash,
    magnetUri: magnetUri,
    sizeBytes: sizeBytes > 0 ? sizeBytes : 0,
    sizeLabel: sizeLabel,
    shareDate: shareDate || null,
    meta: mMeta,
    copyText: magnetUri,
    openAction: { type: "open_magnet_picker", uri: magnetUri },
    downloadAction: {
      type: "enqueue_magnet",
      uri: magnetUri,
      infoHash: hash,
      title: mTitle,
      sizeBytes: sizeBytes > 0 ? sizeBytes : 0,
    },
  };
}
