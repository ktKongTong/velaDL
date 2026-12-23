import { fetchText } from "../../_shared/http.js";
import { findRssItems } from "../../_shared/rss.js";
import { parseMikanItem } from "./parser.js";
import { buildMikanItem } from "./item.js";

export async function search(req) {
  const base = (req.source.baseUrl || "https://mikanani.me/RSS/Search").trim();
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const xml = await fetchText(base + sep + "searchstr=" + encoded);
  const rawItems = findRssItems(xml)
    .map((node) => parseMikanItem(node, req.source.id))
    .filter((entry) => entry !== null);

  return { items: rawItems.map(buildMikanItem), nextCursor: null };
}
