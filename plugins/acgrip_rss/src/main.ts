import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { findRssItems } from "@vela/plugin-shared/rss";
import type { PluginSearchPage, PluginSearchRequest } from "@vela/plugin-shared/types";
import { parseAcgRipItem } from "./parser.ts";
import { buildAcgRipItem } from "./item.ts";

const PAGE_SIZE = 30;

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://acg.rip", "/.xml");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const pagePart = page > 1 ? "&page=" + page : "";
  const xml = await fetchText(base + sep + "term=" + encoded + pagePart);
  const rawItems = findRssItems(xml)
    .map((node) => parseAcgRipItem(node, req.source.id))
    .filter((entry): entry is NonNullable<typeof entry> => entry !== null);

  return {
    items: rawItems.map(buildAcgRipItem),
    nextCursor: rawItems.length >= PAGE_SIZE ? String(page + 1) : null,
  };
}
