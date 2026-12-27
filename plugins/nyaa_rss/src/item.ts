import { formatRelativeDate } from "@vela/plugin-shared/format";
import { subtitleText, buildEnqueueAction, seedersFooterItem } from "@vela/plugin-shared/item";
import { parseReleaseTitle } from "@vela/plugin-shared/release-title";
import { formatBytes } from "@vela/plugin-shared/size";
import type { PluginMetaItem, PluginSearchItem, RssEntry } from "@vela/plugin-shared/types";
import { classifyNyaaCategory } from "./parser.ts";

export function buildNyaaItem(entry: RssEntry): PluginSearchItem {
  const cls = classifyNyaaCategory(entry.category);
  const shouldEnrich = cls.enrichStrategy === "anime" || cls.enrichStrategy === "video";
  const parsed = parseReleaseTitle(entry.title);
  const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
  const langText = subtitleText(parsed);
  const hasMediaHint = shouldEnrich && Boolean(parsed.releaseGroup || parsed.episodeLabel || langText);

  const meta: PluginMetaItem[] = [];
  if (parsed.releaseGroup) meta.push({ icon: "groups", label: parsed.releaseGroup });
  if (parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
  if (langText) meta.push({ icon: "subtitle", label: langText });
  if (parsed.codec) meta.push({ icon: "code", label: parsed.codec });
  const pubLabel = formatRelativeDate(entry.publishedAtEpochMs);
  if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

  const footer: PluginMetaItem[] = [];
  const sizeLabel = formatBytes(entry.sizeBytes);
  if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
  const seeders = Number(entry.seeders || 0);
  footer.push(seedersFooterItem(seeders));

  const downloadAction = buildEnqueueAction(entry);
  const copyText = entry.magnetUri || entry.torrentUrl || "";

  return {
    id: entry.id,
    dedupKey: entry.infoHash ? entry.infoHash.toLowerCase() : entry.id,
    title: entry.title,
    card: {
      layout: shouldEnrich ? "poster_side" : "compact",
      posterAspect: cls.category === "video" ? 0.667 : 0.70,
      posterPolicy: "present_only",
      eyebrow: hasMediaHint ? (parsed.cleanTitle || null) : null,
      badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
      badgeTone: parsed.isBatch ? "tertiary" : "primary",
      title: entry.title,
      meta: meta,
      footer: footer,
      ctaLabel: "下载",
      ctaIcon: "download",
      ctaAction: downloadAction,
    },
    sortMetrics: {
      sizeBytes: entry.sizeBytes || 0,
      seeders: seeders,
      leechers: entry.leechers || 0,
      publishedAtEpochMs: entry.publishedAtEpochMs || null,
    },
    filterData: {
      resolution: parsed.resolution || "",
      languages: langs,
      releaseGroup: parsed.releaseGroup || "",
      isBatch: Boolean(parsed.isBatch),
    },
    primaryAction: { type: "open_detail" },
    longPressAction: copyText
      ? { type: "copy", text: copyText, toast: "已复制磁力链接" }
      : null,
    payload: {
      infoHash: entry.infoHash || "",
      magnetUri: entry.magnetUri || "",
      torrentUrl: entry.torrentUrl || "",
    },
    torrentUrl: entry.torrentUrl || null,
    magnetUri: entry.magnetUri || "",
    infoHash: entry.infoHash || "",
    category: cls.category,
    enrichStrategy: cls.enrichStrategy,
  };
}
