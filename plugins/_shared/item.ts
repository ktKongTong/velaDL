import { formatLangLabels } from "./format.ts";
import type { ParsedReleaseTitle, PluginMetaItem, PluginUiAction } from "./types.ts";

interface EnqueueEntry {
  title: string;
  torrentUrl?: string | null;
  magnetUri?: string;
  infoHash?: string;
  sizeBytes?: number;
}

export function subtitleText(parsed: Pick<ParsedReleaseTitle, "subtitleLanguages" | "subtitleTag">): string {
  const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
  return langs.length > 0 ? formatLangLabels(langs.join(",")) : (parsed.subtitleTag || "");
}

export function buildEnqueueAction(entry: EnqueueEntry): PluginUiAction {
  if (entry.torrentUrl) {
    return {
      type: "enqueue_torrent",
      torrentUrl: entry.torrentUrl,
      uri: entry.magnetUri || "",
      infoHash: entry.infoHash || "",
      title: entry.title,
      sizeBytes: entry.sizeBytes || 0,
    };
  }
  return {
    type: "enqueue_magnet",
    uri: entry.magnetUri || "",
    infoHash: entry.infoHash || "",
    title: entry.title,
    sizeBytes: entry.sizeBytes || 0,
  };
}

export function seedersFooterItem(seeders: number | string | null | undefined): PluginMetaItem {
  const count = Number(seeders || 0);
  return {
    icon: "arrow_upward",
    label: String(count),
    tone: count >= 20 ? "primary" : "muted",
  };
}
