/// <reference path="./runtime.d.ts" />
/// <reference path="./vendor.d.ts" />

// Shared TypeScript contract mirroring Kotlin plugin models in
// app/src/main/kotlin/dev/koft/veladl/domain/plugin/PluginModels.kt
// and QuickJsPluginRuntime.kt.

type PluginMetaTone = "default" | "primary" | "muted";
type PluginBadgeTone = "primary" | "secondary" | "tertiary" | "default";

interface PluginSourceContext {
  id: string;
  name?: string;
  baseUrl?: string;
  apiKey?: string;
  config?: Record<string, string>;
}

export interface PluginSearchRequest {
  query?: string;
  cursor?: string | null;
  sortId?: string;
  filters?: Record<string, unknown>;
  source: PluginSourceContext;
}

export interface PluginDetailRequest<TPayload = Record<string, unknown>> {
  source: PluginSourceContext;
  item: {
    id?: string;
    title?: string;
    payload?: TPayload;
  };
}

export interface PluginMetaItem {
  icon?: string;
  label: string;
  tone?: PluginMetaTone;
}

export interface PluginUiAction {
  type:
    | "open_detail"
    | "enqueue_magnet"
    | "enqueue_torrent"
    | "open_magnet_picker"
    | "copy"
    | "navigate_tasks"
    | "none";
  uri?: string | null;
  torrentUrl?: string | null;
  infoHash?: string | null;
  title?: string | null;
  sizeBytes?: number;
  text?: string | null;
  toast?: string | null;
  headers?: Record<string, string>;
}

interface PluginCardModel {
  layout: "poster_side" | "compact";
  coverUrl?: string | null;
  posterAspect?: number;
  posterPolicy?: "present_only" | "reserve";
  eyebrow?: string | null;
  eyebrowStyle?: "text" | "mono";
  badge?: string | null;
  badgeTone?: PluginBadgeTone;
  title: string;
  meta?: PluginMetaItem[];
  footer?: PluginMetaItem[];
  ctaLabel?: string | null;
  ctaIcon?: string | null;
  ctaAction?: PluginUiAction | null;
}

interface PluginSortMetrics {
  sizeBytes?: number;
  seeders?: number;
  leechers?: number;
  publishedAtEpochMs?: number | null;
}

interface PluginMediaSeed {
  mediaId: string;
  title: string;
  originalTitle?: string | null;
  coverUrl?: string | null;
  year?: number | null;
  rating?: number | null;
  summary?: string | null;
  source?: string;
  subjectUrl?: string | null;
  totalEpisodes?: number | null;
}

export interface PluginSearchItem<TPayload = Record<string, unknown>> {
  id: string;
  dedupKey?: string;
  title: string;
  card: PluginCardModel;
  sortMetrics?: PluginSortMetrics;
  filterData?: Record<string, unknown>;
  mediaSeed?: PluginMediaSeed | null;
  primaryAction?: PluginUiAction;
  longPressAction?: PluginUiAction | null;
  payload?: TPayload;
  torrentUrl?: string | null;
  magnetUri?: string;
  infoHash?: string;
  category?: string;
  qualityTag?: string;
  enrichStrategy?: string | null;
}

export interface PluginSearchPage<TPayload = Record<string, unknown>> {
  items: PluginSearchItem<TPayload>[];
  nextCursor?: string | null;
  error?: string | null;
}

export interface PluginGalleryItem {
  id: string;
  thumbUrl: string;
  fullUrl?: string;
  badge?: string | null;
}

export interface PluginResourceItem {
  id: string;
  title: string;
  infoHash?: string;
  magnetUri?: string;
  torrentUrl?: string | null;
  sizeBytes?: number;
  sizeLabel?: string;
  shareDate?: string | null;
  meta?: PluginMetaItem[];
  copyText?: string | null;
  openAction?: PluginUiAction | null;
  downloadAction?: PluginUiAction | null;
}

export interface PluginDetailModel {
  backdropUrl?: string | null;
  eyebrow?: string | null;
  title: string;
  originalTitle?: string | null;
  summary?: string | null;
  meta?: PluginMetaItem[];
  secondaryLines?: string[];
  tags?: string[];
  gallery?: PluginGalleryItem[];
  resourcesTitle?: string;
  resources?: PluginResourceItem[];
  primaryAction?: PluginUiAction | null;
}

export interface CategoryClassification {
  category: string;
  enrichStrategy: string;
}

export interface ParsedReleaseTitle {
  rawTitle: string;
  cleanTitle: string | null;
  mediaKey: string | null;
  releaseGroup: string | null;
  season: number | null;
  episode: string | null;
  episodeLabel: string | null;
  isBatch: boolean;
  year: number | null;
  resolution: string | null;
  codec: string | null;
  subtitleTag: string | null;
  subtitleLanguages: string[];
}

export interface RssEntry {
  id: string;
  title: string;
  magnetUri: string;
  infoHash: string;
  sizeBytes: number;
  seeders: number;
  leechers: number;
  category?: string;
  torrentUrl: string | null;
  publishedAtEpochMs: number | null;
}

export interface RssNode {
  tagName: string;
  attributes: Record<string, string | null>;
  children: Array<RssNode | string>;
  selfClosed?: boolean;
}
