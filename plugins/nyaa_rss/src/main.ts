import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { findRssItems } from "@vela/plugin-shared/rss";
import type { PluginSearchPage, PluginSearchRequest } from "@vela/plugin-shared/types";
import { parseNyaaItem } from "./parser.ts";
import { buildNyaaItem } from "./item.ts";

const PAGE_SIZE = 75;

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://nyaa.si", "/?page=rss");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const pagePart = page > 1 ? "&p=" + page : "";
  const xml = await fetchText(base + sep + "q=" + encoded + pagePart);
  const rawItems = findRssItems(xml)
    .map((node) => parseNyaaItem(node, req.source.id))
    .filter((entry): entry is NonNullable<typeof entry> => entry !== null);

  return {
    items: rawItems.map(buildNyaaItem),
    nextCursor: rawItems.length >= PAGE_SIZE ? String(page + 1) : null,
  };
}
