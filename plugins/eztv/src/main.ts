import { formatRelativeDate } from "@vela/plugin-shared/format";
import { seedersFooterItem, subtitleText } from "@vela/plugin-shared/item";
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
const IMDB_SUGGESTION_BASE = "https://v3.sg.media-imdb.com/suggestion";
const TV_QIDS = new Set(["tvSeries", "tvMiniSeries", "tvSpecial"]);

interface EztvTorrent {
  id?: number | string;
  hash?: string;
  filename?: string;
  title?: string;
  magnet_url?: string;
  torrent_url?: string;
  imdb_id?: string;
  season?: string | number;
  episode?: string | number;
  seeds?: number | string;
  peers?: number | string;
  date_released_unix?: number | string;
  size_bytes?: string | number;
}

interface EztvResponse {
  torrents_count?: number;
  limit?: number;
  page?: number;
  torrents?: EztvTorrent[] | null;
}

interface ImdbSuggestionItem {
  id?: string;
  l?: string;
  qid?: string;
}

interface ImdbSuggestionResponse {
  d?: ImdbSuggestionItem[];
}

function normalizeImdbDigits(input: string): string | null {
  const match = input.trim().match(/^(?:tt)?(\d{5,10})$/i);
  if (!match) return null;
  const digits = match[1];
  return digits.length < 7 ? digits.padStart(7, "0") : digits;
}

function formatSeasonEpisodeBadge(season: unknown, episode: unknown): string | null {
  const s = parseInt(String(season ?? "").trim(), 10);
  const e = parseInt(String(episode ?? "").trim(), 10);
  if (!Number.isFinite(s) || s <= 0) return null;
  const sStr = String(s).padStart(2, "0");
  if (Number.isFinite(e) && e > 0) {
    return "S" + sStr + "E" + String(e).padStart(2, "0");
  }
  return "S" + sStr;
}

async function resolveImdbDigits(query: string): Promise<string | null> {
  const direct = normalizeImdbDigits(query);
  if (direct) return direct;

  const trimmed = query.trim();
  const lower = trimmed.toLowerCase();
  const firstAscii = lower.match(/[a-z0-9]/)?.[0];
  const encoded = encodeURIComponent(lower);
  const bucket = firstAscii || encoded.charAt(0).toLowerCase() || "a";
  const url = IMDB_SUGGESTION_BASE + "/" + bucket + "/" + encoded + ".json";

  const rawText = await fetchText(url);
  const root = JSON.parse(rawText) as ImdbSuggestionResponse;
  const list = Array.isArray(root.d) ? root.d : [];

  let fallback: string | null = null;
  for (let i = 0; i < list.length; i++) {
    const entry = list[i];
    if (!entry || typeof entry.id !== "string") continue;
    if (!/^tt\d{5,10}$/i.test(entry.id)) continue;
    const digits = normalizeImdbDigits(entry.id);
    if (!digits) continue;
    if (entry.qid && TV_QIDS.has(entry.qid)) return digits;
    if (!fallback) fallback = digits;
  }
  return fallback;
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const endpoint = resolveEndpointUrl(req.source.baseUrl, "https://eztv.yt", "/api/get-torrents");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const query = String(req.query || "").trim();

  const params: string[] = ["limit=" + PAGE_SIZE, "page=" + page];
  if (query) {
    const imdbDigits = await resolveImdbDigits(query);
    if (!imdbDigits) return { items: [], nextCursor: null };
    params.push("imdb_id=" + imdbDigits);
  }

  const rawText = await fetchText(endpoint + "?" + params.join("&"));
  const root = JSON.parse(rawText) as EztvResponse;
  const list = Array.isArray(root.torrents) ? root.torrents : [];

  const items: PluginSearchItem[] = [];
  for (let i = 0; i < list.length; i++) {
    const row = list[i];
    if (!row) continue;

    const title = String(row.title || row.filename || "").trim();
    const rawMagnet = String(row.magnet_url || "").trim();
    const rawHash = String(row.hash || "").trim().toLowerCase();
    const infoHash = (/^[0-9a-f]{40}$/.test(rawHash) ? rawHash : "") || extractInfoHash(rawMagnet) || "";
    if (!title || (!rawMagnet && !infoHash)) continue;

    const magnetUri = rawMagnet.toLowerCase().startsWith("magnet:")
      ? rawMagnet
      : buildMagnetUri(infoHash, title);
    const sizeBytes = Math.max(0, Number(row.size_bytes) || 0);
    const seeders = Math.max(0, parseInt(String(row.seeds ?? 0), 10) || 0);
    const leechers = Math.max(0, parseInt(String(row.peers ?? 0), 10) || 0);
    const releasedUnix = Number(row.date_released_unix) || 0;
    const publishedAtEpochMs = releasedUnix > 0 ? Math.floor(releasedUnix * 1000) : null;

    const parsed = parseReleaseTitle(String(row.filename || title));
    const seBadge = formatSeasonEpisodeBadge(row.season, row.episode);
    const badge = seBadge || parsed.episodeLabel || (parsed.isBatch ? "合集" : null);
    const langText = subtitleText(parsed);
    const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
    const resourceId = row.id !== undefined ? String(row.id) : (infoHash || String(i));
    const id = req.source.id + ":" + (infoHash || resourceId);

    const meta: PluginMetaItem[] = [];
    if (parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
    if (langText) meta.push({ icon: "subtitle", label: langText });
    if (parsed.codec) meta.push({ icon: "code", label: parsed.codec });
    const pubLabel = formatRelativeDate(publishedAtEpochMs);
    if (pubLabel) meta.push({ icon: "schedule", label: pubLabel, tone: "muted" });

    const footer: PluginMetaItem[] = [];
    const sizeLabel = formatBytes(sizeBytes);
    if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
    footer.push(seedersFooterItem(seeders));

    const imdbRaw = String(row.imdb_id || "").trim();
    const imdbId = imdbRaw ? (imdbRaw.startsWith("tt") ? imdbRaw : "tt" + imdbRaw) : "";

    items.push({
      id: id,
      dedupKey: infoHash || id,
      title: title,
      card: {
        layout: "poster_side",
        posterAspect: 0.70,
        posterPolicy: "present_only",
        eyebrow: parsed.cleanTitle || null,
        badge: badge,
        badgeTone: parsed.isBatch ? "tertiary" : "primary",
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
        seeders: seeders,
        leechers: leechers,
        sizeBytes: sizeBytes,
        publishedAtEpochMs: publishedAtEpochMs,
      },
      filterData: {
        resolution: parsed.resolution || "",
        languages: langs,
        isBatch: Boolean(parsed.isBatch),
      },
      primaryAction: { type: "open_detail" },
      longPressAction: { type: "copy", text: magnetUri, toast: "已复制磁力链接" },
      payload: {
        infoHash: infoHash,
        magnetUri: magnetUri,
        torrentUrl: String(row.torrent_url || ""),
        imdbId: imdbId,
      },
      magnetUri: magnetUri,
      infoHash: infoHash,
      category: "tv",
      enrichStrategy: "video",
    });
  }

  const totalCount = Math.max(0, Number(root.torrents_count) || 0);
  const currentPage = Math.max(1, Number(root.page) || page);
  const limit = Math.max(1, Number(root.limit) || PAGE_SIZE);
  const hasMore = currentPage * limit < totalCount && list.length >= limit;
  return { items: items, nextCursor: hasMore ? String(currentPage + 1) : null };
}
