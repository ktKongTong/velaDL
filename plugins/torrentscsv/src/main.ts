import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { buildMagnetUri } from "@vela/plugin-shared/magnet";
import type { PluginSearchItem, PluginSearchPage, PluginSearchRequest } from "@vela/plugin-shared/types";
import { buildTorrentsCsvItem, type TorrentsCsvRowRaw } from "./item.ts";

const PAGE_SIZE = 30;

interface TorrentsCsvResponse {
  torrents?: TorrentsCsvRowRaw[];
  next?: number | string | null;
}

function utf8ByteLength(str: string): number {
  return new TextEncoder().encode(str).length;
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://torrents-csv.com", "/service/search");
  const query = (req.query || "").trim();
  if (utf8ByteLength(query) < 3) {
    throw new Error("关键词过短（至少需要 3 个字符或 1 个汉字）");
  }
  const encoded = encodeURIComponent(query);
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const afterPart = req.cursor ? "&after=" + encodeURIComponent(String(req.cursor)) : "";
  const root = JSON.parse(
    await fetchText(base + sep + "q=" + encoded + "&size=" + PAGE_SIZE + afterPart),
  ) as TorrentsCsvResponse;
  const torrents = Array.isArray(root.torrents) ? root.torrents : [];

  const items: PluginSearchItem[] = [];
  for (let i = 0; i < torrents.length; i++) {
    const obj = torrents[i];
    if (!obj) continue;
    const hash = String(obj.infohash || "").trim().toLowerCase();
    const name = String(obj.name || "").trim();
    if (!/^[0-9a-f]{40}$/.test(hash) || !name) continue;
    const magnetUri = buildMagnetUri(hash, name);
    items.push(buildTorrentsCsvItem(obj, req, hash, magnetUri));
  }

  const nextVal = root.next !== undefined && root.next !== null ? String(root.next).trim() : "";
  const nextCursor = items.length > 0 && nextVal && nextVal !== "0" ? nextVal : null;
  return { items: items, nextCursor: nextCursor };
}
