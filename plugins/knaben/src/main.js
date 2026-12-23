const PAGE_SIZE = 35;

function classifyKnabenCategory(rawCategory, rawCategoryIds) {
  const ids = Array.isArray(rawCategoryIds)
    ? rawCategoryIds.map((v) => parseInt(v, 10)).filter((v) => !isNaN(v))
    : [];
  const label = String(rawCategory || "").trim().toLowerCase();

  // Check XXX / adult first so mixed hits (e.g. "MollyRedWolf Frieren") never go to Bangumi/IMDb.
  if (ids.some((id) => id >= 5000000 && id < 6000000) ||
      label.indexOf("xxx") >= 0 || label.indexOf("adult") >= 0 || label.indexOf("porn") >= 0) {
    return { category: "adult", enrichStrategy: "adult" };
  }
  if (ids.some((id) => id >= 6000000 && id < 7000000) || label.indexOf("anime") >= 0) {
    return { category: "anime", enrichStrategy: "anime" };
  }
  if (ids.some((id) => id >= 3000000 && id < 4000000) || label.indexOf("movie") >= 0) {
    return { category: "movie", enrichStrategy: "video" };
  }
  if (ids.some((id) => id >= 2000000 && id < 3000000) || label.indexOf("tv") >= 0) {
    return { category: "tv", enrichStrategy: "video" };
  }
  if (ids.some((id) => id >= 1000000 && id < 2000000) || label.indexOf("audio") >= 0) {
    return { category: "audio", enrichStrategy: "none" };
  }
  if (ids.some((id) => id >= 4000000 && id < 5000000) || label.indexOf("pc") >= 0 || label.indexOf("software") >= 0) {
    return { category: "software", enrichStrategy: "none" };
  }
  if (ids.some((id) => id >= 7000000 && id < 8000000) || label.indexOf("game") >= 0) {
    return { category: "game", enrichStrategy: "none" };
  }
  if (ids.some((id) => id >= 9000000 && id < 10000000) || label.indexOf("book") >= 0) {
    return { category: "book", enrichStrategy: "none" };
  }
  return { category: "other", enrichStrategy: "none" };
}

export async function search(req) {
  const baseUrl = (req.source.baseUrl || "").trim();
  const from = Math.max(0, parseInt(req.cursor || "0", 10) || 0);
  const payload = JSON.stringify({
    query: (req.query || "").trim(),
    size: PAGE_SIZE,
    from: from,
    order_by: "seeders",
    hide_unsafe: false,
    hide_xxx: false
  });
  const raw = await host.http.post(
    baseUrl,
    payload,
    JSON.stringify({ "Content-Type": "application/json; charset=utf-8" })
  );
  const root = JSON.parse(raw);
  const hits = Array.isArray(root.hits) ? root.hits : [];
  const totalObj = root.total && typeof root.total === "object" ? root.total : null;
  const totalValue = totalObj && typeof totalObj.value === "number"
    ? totalObj.value
    : (typeof root.total === "number" ? root.total : null);

  const items = [];
  for (let i = 0; i < hits.length; i++) {
    const obj = hits[i];
    if (!obj) continue;
    const title = String(obj.title || "").trim();
    const rawMagnet = String(obj.magnetUrl || "").trim();
    const rawHash = String(obj.hash || "").trim();
    const hash = (host.magnet.extractHash(rawMagnet) || (/^[0-9a-f]{40}$/i.test(rawHash) ? rawHash.toLowerCase() : "")).toLowerCase();
    if (!title || (!hash && !rawMagnet)) continue;
    const magnetUri = rawMagnet.toLowerCase().startsWith("magnet:")
      ? rawMagnet
      : host.magnet.build(hash, title);
    const sizeBytes = Math.max(0, Number(obj.bytes) || 0);
    const seeders = Math.max(0, parseInt(obj.seeders, 10) || 0);
    const leechers = Math.max(0, parseInt(obj.peers, 10) || 0);
    const id = req.source.id + ":" + (hash || title + ":" + i);

    const cls = classifyKnabenCategory(obj.category, obj.categoryId);
    const shouldEnrich = cls.enrichStrategy === "anime" || cls.enrichStrategy === "video" || cls.enrichStrategy === "adult";
    const parsed = JSON.parse(host.media.parseTitle(title));
    const langs = Array.isArray(parsed.subtitleLanguages) ? parsed.subtitleLanguages : [];
    const langText = langs.length > 0 ? host.format.langLabels(langs.join(",")) : (parsed.subtitleTag || "");

    const meta = [];
    if (shouldEnrich && parsed.resolution) meta.push({ icon: "hd", label: parsed.resolution });
    if (shouldEnrich && parsed.codec) meta.push({ icon: "code", label: parsed.codec });
    if (langText) meta.push({ icon: "subtitle", label: langText });
    if (shouldEnrich && parsed.releaseGroup) meta.push({ icon: "groups", label: parsed.releaseGroup });

    const footer = [];
    const sizeLabel = host.format.bytes(sizeBytes);
    if (sizeLabel) footer.push({ label: sizeLabel, tone: "muted" });
    footer.push({
      icon: "arrow_upward",
      label: String(seeders),
      tone: seeders >= 20 ? "primary" : "muted"
    });

    items.push({
      id: id,
      dedupKey: hash || id,
      title: title,
      card: {
        layout: shouldEnrich ? "poster_side" : "compact",
        posterAspect: (cls.category === "anime" || cls.category === "adult") ? 0.70 : 0.667,
        posterPolicy: "present_only",
        eyebrow: null,
        badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
        badgeTone: parsed.isBatch ? "tertiary" : "primary",
        title: title,
        meta: meta,
        footer: footer,
        ctaLabel: "下载",
        ctaIcon: "download",
        ctaAction: {
          type: "enqueue_magnet",
          uri: magnetUri,
          infoHash: hash,
          title: title,
          sizeBytes: sizeBytes
        }
      },
      sortMetrics: { sizeBytes: sizeBytes, seeders: seeders, leechers: leechers },
      primaryAction: { type: "open_detail" },
      longPressAction: { type: "copy", text: magnetUri, toast: "已复制磁力链接" },
      magnetUri: magnetUri,
      infoHash: hash,
      category: cls.category,
      enrichStrategy: cls.enrichStrategy
    });
  }

  const nextOffset = from + hits.length;
  let nextCursor = null;
  if (hits.length > 0) {
    if (totalValue !== null && nextOffset < totalValue) {
      nextCursor = String(nextOffset);
    } else if (totalValue === null && hits.length >= PAGE_SIZE) {
      nextCursor = String(nextOffset);
    }
  }
  return { items: items, nextCursor: nextCursor };
}
