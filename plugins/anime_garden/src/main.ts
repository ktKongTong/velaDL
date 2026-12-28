import { formatRelativeDate, parseRssDate } from "@vela/plugin-shared/format";
import { subtitleText } from "@vela/plugin-shared/item";
import { buildMagnetUri, extractInfoHash } from "@vela/plugin-shared/magnet";
import { parseReleaseTitle } from "@vela/plugin-shared/release-title";
import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { formatBytes } from "@vela/plugin-shared/size";
import type {
  PluginMetaItem,
  PluginSearchItem,
  PluginSearchPage,
  PluginSearchRequest,
} from "@vela/plugin-shared/types";

const PAGE_SIZE = 30;

interface AnimeGardenEntity {
  id?: number | string;
  name?: string;
}

interface AnimeGardenResource {
  id?: number | string;
  provider?: string;
  providerId?: string;
  title?: string;
  href?: string;
  type?: string;
  magnet?: string;
  size?: number | string;
  createdAt?: string;
  fansub?: AnimeGardenEntity | string | null;
  publisher?: AnimeGardenEntity | string | null;
  subjectId?: number | string | null;
}

interface AnimeGardenResponse {
  status?: string;
  resources?: AnimeGardenResource[];
  pagination?: {
    page?: number;
    pageSize?: number;
    complete?: boolean;
  };
}

function entityName(value: AnimeGardenEntity | string | null | undefined): string {
  if (!value) return "";
  if (typeof value === "string") return value.trim();
  return String(value.name || "").trim();
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const endpoint = resolveEndpointUrl(req.source.baseUrl, "https://api.animes.garden", "/resources");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const query = String(req.query || "").trim();
  const params: string[] = ["page=" + page, "pageSize=" + PAGE_SIZE];
  if (query) params.push("include=" + encodeURIComponent(query));

  const rawText = await fetchText(endpoint + "?" + params.join("&"));
  const root = JSON.parse(rawText) as AnimeGardenResponse;
  const list = Array.isArray(root.resources) ? root.resources : [];

  const items: PluginSearchItem[] = [];
  for (let i = 0; i < list.length; i++) {
    const row = list[i];
    if (!row) continue;
    const title = String(row.title || "").trim();
    const rawMagnet = String(row.magnet || "").trim();
    const infoHash = extractInfoHash(rawMagnet) || "";
    if (!title || (!rawMagnet && !infoHash)) continue;
    const magnetUri = rawMagnet.toLowerCase().startsWith("magnet:")
      ? rawMagnet
      : buildMagnetUri(infoHash, title);
    const sizeBytes = Math.max(0, Number(row.size) || 0);
    const publishedAtEpochMs = (() => {
      const ms = parseRssDate(row.createdAt);
      return ms > 0 ? ms : null;
    })();
    const fansubName = entityName(row.fansub);
    const parsed = parseReleaseTitle(title);
    const releaseGroup = fansubName || parsed.releaseGroup || "";
    const isBatch = Boolean(parsed.isBatch) || String(row.type || "").trim() === "合集";
    const langText = subtitleText(parsed);
    const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
    const resourceId = row.id !== undefined ? String(row.id) : (infoHash || String(i));
    const id = req.source.id + ":" + (infoHash || resourceId);

    const meta: PluginMetaItem[] = [];
    if (releaseGroup) meta.push({ icon: "groups", label: releaseGroup });
    if (parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
    if (langText) meta.push({ icon: "subtitle", label: langText });
    if (parsed.codec) meta.push({ icon: "code", label: parsed.codec });
    const pubLabel = formatRelativeDate(publishedAtEpochMs);
    if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

    const footer: PluginMetaItem[] = [];
    const sizeLabel = formatBytes(sizeBytes);
    if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
    if (row.provider) footer.push({ label: String(row.provider).toUpperCase(), tone: "muted" });

    items.push({
      id: id,
      dedupKey: infoHash || id,
      title: title,
      card: {
        layout: "poster_side",
        posterAspect: 0.70,
        posterPolicy: "present_only",
        eyebrow: parsed.cleanTitle || null,
        badge: parsed.episodeLabel || (isBatch ? "合集" : null),
        badgeTone: isBatch ? "tertiary" : "primary",
        title: title,
        meta: meta,
        footer: footer,
        ctaLabel: "下载",
        ctaIcon: "download",
        ctaAction: {
          type: "enqueue_magnet",
          uri: magnetUri,
          infoHash: infoHash,
          title: title,
          sizeBytes: sizeBytes,
        },
      },
      sortMetrics: {
        sizeBytes: sizeBytes,
        publishedAtEpochMs: publishedAtEpochMs,
      },
      filterData: {
        resolution: parsed.resolution || "",
        languages: langs,
        releaseGroup: releaseGroup,
        isBatch: isBatch,
      },
      primaryAction: { type: "open_detail" },
      longPressAction: { type: "copy", text: magnetUri, toast: "已复制磁力链接" },
      payload: {
        infoHash: infoHash,
        magnetUri: magnetUri,
        href: String(row.href || ""),
        subjectId: row.subjectId ? String(row.subjectId) : "",
      },
      magnetUri: magnetUri,
      infoHash: infoHash,
      category: "anime",
      enrichStrategy: "anime",
    });
  }

  const complete = Boolean(root.pagination?.complete);
  const nextCursor = !complete && list.length >= PAGE_SIZE ? String(page + 1) : null;
  return { items: items, nextCursor: nextCursor };
}
