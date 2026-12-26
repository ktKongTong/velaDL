import { fetchText, resolveEndpointUrl } from "../../_shared/http.js";
import { findRssItems } from "../../_shared/rss.js";
import { parseAcgRipItem } from "./parser.js";
import { buildAcgRipItem } from "./item.js";

const PAGE_SIZE = 30;

export async function search(req) {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://acg.rip", "/.xml");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const pagePart = page > 1 ? "&page=" + page : "";
  const xml = await fetchText(base + sep + "term=" + encoded + pagePart);
  const rawItems = findRssItems(xml)
    .map((node) => parseAcgRipItem(node, req.source.id))
    .filter((entry) => entry !== null);

  return {
    items: rawItems.map(buildAcgRipItem),
    nextCursor: rawItems.length >= PAGE_SIZE ? String(page + 1) : null
  };
}
