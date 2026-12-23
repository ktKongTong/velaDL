import { formatRelativeDate } from "../../_shared/format.js";
import { buildEnqueueAction, seedersFooterItem } from "../../_shared/item.js";
import { parseReleaseTitle } from "../../_shared/release-title.js";
import { formatBytes } from "../../_shared/size.js";

export function buildSukebeiItem(e) {
  const parsed = parseReleaseTitle(e.title);
  const meta = [];
  if (parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
  if (parsed.codec) meta.push({ icon: "code", label: parsed.codec });
  const pubLabel = formatRelativeDate(e.publishedAtEpochMs);
  if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

  const footer = [];
  const sizeLabel = formatBytes(e.sizeBytes);
  if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
  const seeders = Number(e.seeders || 0);
  footer.push(seedersFooterItem(seeders));

  const copyText = e.magnetUri || e.torrentUrl || "";
  const downloadAction = buildEnqueueAction(e);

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
}
