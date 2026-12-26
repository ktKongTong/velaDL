import { subtitleText } from "@mgp/plugin-shared/item";
import { buildMagnetUri } from "@mgp/plugin-shared/magnet";
import { parseReleaseTitle } from "@mgp/plugin-shared/release-title";
import { formatBytes } from "@mgp/plugin-shared/size";
import type {
  CategoryClassification,
  PluginMetaItem,
  PluginSearchItem,
  PluginSearchRequest,
} from "@mgp/plugin-shared/types";

export interface KnabenHitRaw {
  title?: string;
  magnetUrl?: string;
  hash?: string;
  bytes?: number | string;
  seeders?: number | string;
  peers?: number | string;
  category?: string;
  categoryId?: Array<number | string>;
}

function classifyKnabenCategory(
  rawCategory: unknown,
  rawCategoryIds: unknown,
): CategoryClassification {
  const ids = Array.isArray(rawCategoryIds)
    ? rawCategoryIds.map((v) => parseInt(String(v), 10)).filter((v) => !isNaN(v))
    : [];
  const label = String(rawCategory || "").trim().toLowerCase();

  // Check XXX / adult first so mixed hits (e.g. "MollyRedWolf Frieren") never go to Bangumi/IMDb.
  if (ids.some((id) => id >= 5000000 && id < 6000000) ||
      label.indexOf("xxx") >= 0 || label.indexOf("adult") >= 0 || label.indexOf("porn") >= 0) {
    return { category: "adult", enrichStrategy: "adult" };
  }
  if (ids.some((id) => id >= 6000000 && id < 7000000) || label.indexOf("anime") >= 0) {
    return { category: "anime", enrichStrategy: "anime" };
  }
  if (ids.some((id) => id >= 3000000 && id < 4000000) || label.indexOf("movie") >= 0) {
    return { category: "movie", enrichStrategy: "video" };
  }
  if (ids.some((id) => id >= 2000000 && id < 3000000) || label.indexOf("tv") >= 0) {
    return { category: "tv", enrichStrategy: "video" };
  }
  if (ids.some((id) => id >= 1000000 && id < 2000000) || label.indexOf("audio") >= 0) {
    return { category: "audio", enrichStrategy: "none" };
  }
  if (ids.some((id) => id >= 4000000 && id < 5000000) || label.indexOf("pc") >= 0 || label.indexOf("software") >= 0) {
    return { category: "software", enrichStrategy: "none" };
  }
  if (ids.some((id) => id >= 7000000 && id < 8000000) || label.indexOf("game") >= 0) {
    return { category: "game", enrichStrategy: "none" };
  }
  if (ids.some((id) => id >= 9000000 && id < 10000000) || label.indexOf("book") >= 0) {
    return { category: "book", enrichStrategy: "none" };
  }
  return { category: "other", enrichStrategy: "none" };
}

export function buildKnabenItem(
  obj: KnabenHitRaw,
  req: PluginSearchRequest,
  index: number,
  hash: string,
): PluginSearchItem {
  const title = String(obj.title || "").trim();
  const rawMagnet = String(obj.magnetUrl || "").trim();
  const magnetUri = rawMagnet.toLowerCase().startsWith("magnet:")
    ? rawMagnet
    : buildMagnetUri(hash, title);
  const sizeBytes = Math.max(0, Number(obj.bytes) || 0);
  const seeders = Math.max(0, parseInt(String(obj.seeders ?? ""), 10) || 0);
  const leechers = Math.max(0, parseInt(String(obj.peers ?? ""), 10) || 0);
  const id = req.source.id + ":" + (hash || title + ":" + index);

  const cls = classifyKnabenCategory(obj.category, obj.categoryId);
  const shouldEnrich = cls.enrichStrategy === "anime" || cls.enrichStrategy === "video" || cls.enrichStrategy === "adult";
  const parsed = parseReleaseTitle(title);
  const langText = subtitleText(parsed);

  const meta: PluginMetaItem[] = [];
  if (shouldEnrich && parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
  if (shouldEnrich && parsed.codec) meta.push({ icon: "code", label: parsed.codec });
  if (langText) meta.push({ icon: "subtitle", label: langText });
  if (shouldEnrich && parsed.releaseGroup) meta.push({ icon: "groups", label: parsed.releaseGroup });

  const footer: PluginMetaItem[] = [];
  const sizeLabel = formatBytes(sizeBytes);
  if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
  footer.push({
    icon: "arrow_upward",
    label: String(seeders),
    tone: seeders >= 20 ? "primary" : "muted",
  });

  return {
    id: id,
    dedupKey: hash || id,
    title: title,
    card: {
      layout: shouldEnrich ? "poster_side" : "compact",
      posterAspect: (cls.category === "anime" || cls.category === "adult") ? 0.70 : 0.667,
      posterPolicy: "present_only",
      eyebrow: null,
      badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
      badgeTone: parsed.isBatch ? "tertiary" : "primary",
      title: title,
      meta: meta,
      footer: footer,
      ctaLabel: "下载",
      ctaIcon: "download",
      ctaAction: {
        type: "enqueue_magnet",
        uri: magnetUri,
        infoHash: hash,
        title: title,
        sizeBytes: sizeBytes,
      },
    },
    sortMetrics: { sizeBytes: sizeBytes, seeders: seeders, leechers: leechers },
    primaryAction: { type: "open_detail" },
    longPressAction: { type: "copy", text: magnetUri, toast: "已复制磁力链接" },
    magnetUri: magnetUri,
    infoHash: hash,
    category: cls.category,
    enrichStrategy: cls.enrichStrategy,
  };
}
