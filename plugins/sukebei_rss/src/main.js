import { fetchText, resolveEndpointUrl } from "../../_shared/http.js";
import { findRssItems } from "../../_shared/rss.js";
import { parseSukebeiItem } from "./parser.js";
import { buildSukebeiItem } from "./item.js";

const PAGE_SIZE = 75;

export async function search(req) {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://sukebei.nyaa.si", "/?page=rss");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const pagePart = page > 1 ? "&p=" + page : "";
  const xml = await fetchText(base + sep + "q=" + encoded + pagePart);
  const entries = findRssItems(xml)
    .map((node) => parseSukebeiItem(node, req.source.id))
    .filter((entry) => entry !== null);

  return {
    items: entries.map(buildSukebeiItem),
    nextCursor: entries.length >= PAGE_SIZE ? String(page + 1) : null
  };
}
