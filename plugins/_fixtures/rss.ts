export const EMPTY_RSS = `<rss version="2.0"><channel></channel></rss>`;

export function wrapRss(itemsXml: string, namespaces = ""): string {
  const nsAttr = namespaces ? ` ${namespaces}` : "";
  return `<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"${nsAttr}><channel>${itemsXml}</channel></rss>`;
}
