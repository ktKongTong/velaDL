import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import { findRssItems } from "@vela/plugin-shared/rss";
import type { PluginSearchPage, PluginSearchRequest } from "@vela/plugin-shared/types";
import { parseMikanItem } from "./parser.ts";
import { buildMikanItem } from "./item.ts";

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage> {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://mikanani.me", "/RSS/Search");
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const xml = await fetchText(base + sep + "searchstr=" + encoded);
  const rawItems = findRssItems(xml)
    .map((node) => parseMikanItem(node, req.source.id))
    .filter((entry): entry is NonNullable<typeof entry> => entry !== null);

  return { items: rawItems.map(buildMikanItem), nextCursor: null };
}
