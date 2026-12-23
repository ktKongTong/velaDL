import { fetchText } from "../../_shared/http.js";
import { findRssItems } from "../../_shared/rss.js";
import { parseTorznabItem } from "./parser.js";
import { buildTorznabItem } from "./item.js";

const PAGE_SIZE = 50;

export async function search(req) {
  const base = (req.source.baseUrl || "").trim();
  if (!base) {
    throw new Error("请先配置 Torznab 接口地址");
  }
  const offset = Math.max(0, parseInt(req.cursor || "0", 10) || 0);
  const encoded = encodeURIComponent((req.query || "").trim());
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const apiKey = (req.source.config && req.source.config.apiKey || req.source.apiKey || "").trim();
  const keyPart = apiKey ? "&apikey=" + encodeURIComponent(apiKey) : "";
  const offsetPart = offset > 0 ? "&offset=" + offset : "";
  const xml = await fetchText(base + sep + "t=search" + keyPart + "&limit=" + PAGE_SIZE + offsetPart + "&q=" + encoded);
  const entries = findRssItems(xml)
    .map((node) => parseTorznabItem(node, req.source.id))
    .filter((entry) => entry !== null);

  return {
    items: entries.map(buildTorznabItem),
    nextCursor: entries.length >= PAGE_SIZE ? String(offset + PAGE_SIZE) : null
  };
}
