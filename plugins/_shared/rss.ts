import { parse as parseXml, type ParseOptions, type TNode } from "txml/txml";
import type { RssNode } from "./types.ts";

const XML_OPTIONS: ParseOptions = {
  selfClosingTags: [],
  decodeEntities: true,
  skipXmlDeclaration: true,
  maxDepth: 32,
};

export function nodeText(node: RssNode | string | null | undefined): string {
  if (!node || typeof node === "string" || !Array.isArray(node.children)) return "";
  let out = "";
  for (let i = 0; i < node.children.length; i++) {
    const ch = node.children[i];
    if (typeof ch === "string") out += ch;
  }
  return out.trim();
}

export function findRssItems(xml: string | null | undefined): RssNode[] {
  const trimmed = String(xml || "").trim();
  if (!trimmed) return [];
  if (/^<!doctype\s+html/i.test(trimmed) || /^<html[\s>]/i.test(trimmed)) {
    throw new Error("节点返回 HTML 页面而非 RSS（可能被拦截或维护中）");
  }
  const nodes = parseXml(trimmed, XML_OPTIONS);
  for (let i = 0; i < nodes.length; i++) {
    const root = nodes[i];
    if (!root || typeof root === "string" || String(root.tagName || "").toLowerCase() !== "rss") continue;
    const kids = Array.isArray(root.children) ? root.children : [];
    for (let j = 0; j < kids.length; j++) {
      const ch = kids[j];
      if (!ch || typeof ch === "string" || String(ch.tagName || "").toLowerCase() !== "channel") continue;
      return (ch.children || []).filter(
        (n): n is TNode => Boolean(n) && typeof n !== "string" && String(n.tagName || "").toLowerCase() === "item",
      );
    }
  }
  return [];
}

export function extract40HexHash(url: unknown): string {
  const m = /(?:^|[^0-9a-fA-F])([0-9a-fA-F]{40})(?![0-9a-fA-F])/.exec(String(url || ""));
  return m ? m[1].toLowerCase() : "";
}
