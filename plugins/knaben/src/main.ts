import { resolveEndpointUrl } from "@mgp/plugin-shared/http";
import { extractInfoHash } from "@mgp/plugin-shared/magnet";
import type { PluginSearchItem, PluginSearchPage, PluginSearchRequest } from "@mgp/plugin-shared/types";
import { buildKnabenItem, type KnabenHitRaw } from "./item.ts";

const PAGE_SIZE = 35;

interface KnabenSearchResponse {
  hits?: KnabenHitRaw[];
  total?: number | { value?: number };
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const baseUrl = resolveEndpointUrl(req.source.baseUrl, "https://api.knaben.org", "/v1");
  const from = Math.max(0, parseInt(req.cursor || "0", 10) || 0);
  const payload = JSON.stringify({
    query: (req.query || "").trim(),
    size: PAGE_SIZE,
    from: from,
    order_by: "seeders",
    hide_unsafe: false,
    hide_xxx: false,
  });
  const res = await fetch(baseUrl, {
    method: "POST",
    headers: { "Content-Type": "application/json; charset=utf-8" },
    body: payload,
  });
  if (!res.ok) throw new Error("HTTP " + res.status);
  const root = JSON.parse(await res.text()) as KnabenSearchResponse;
  const hits = Array.isArray(root.hits) ? root.hits : [];
  const totalObj = root.total && typeof root.total === "object" ? root.total : null;
  const totalValue = totalObj && typeof totalObj.value === "number"
    ? totalObj.value
    : (typeof root.total === "number" ? root.total : null);

  const items: PluginSearchItem[] = [];
  for (let i = 0; i < hits.length; i++) {
    const obj = hits[i];
    if (!obj) continue;
    const title = String(obj.title || "").trim();
    const rawMagnet = String(obj.magnetUrl || "").trim();
    const rawHash = String(obj.hash || "").trim();
    const hash = (extractInfoHash(rawMagnet) || (/^[0-9a-f]{40}$/i.test(rawHash) ? rawHash.toLowerCase() : "")).toLowerCase();
    if (!title || (!hash && !rawMagnet)) continue;
    items.push(buildKnabenItem(obj, req, i, hash));
  }

  const nextOffset = from + hits.length;
  let nextCursor: string | null = null;
  if (hits.length > 0) {
    if (totalValue !== null && nextOffset < totalValue) {
      nextCursor = String(nextOffset);
    } else if (totalValue === null && hits.length >= PAGE_SIZE) {
      nextCursor = String(nextOffset);
    }
  }
  return { items: items, nextCursor: nextCursor };
}
