function normalizeBaseUrl(raw) {
  let base = (raw || "").trim().replace(/\/+$/, "");
  if (base.toLowerCase().endsWith("/api")) {
    base = base.slice(0, -4).replace(/\/+$/, "");
  }
  return base;
}

function upgradeHttps(raw) {
  if (!raw || typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const lower = trimmed.toLowerCase();
  if (lower.startsWith("https://")) return trimmed;
  if (lower.startsWith("http://")) return "https://" + trimmed.slice(7);
  if (trimmed.startsWith("//")) return "https:" + trimmed;
  return null;
}

function hasTag(tags, zh, en) {
  if (!Array.isArray(tags)) return false;
  return tags.some((t) => {
    const s = String(t || "").trim();
    return s.indexOf(zh) >= 0 || s.toUpperCase() === en;
  });
}

function isHex40(s) {
  return typeof s === "string" && /^[0-9a-f]{40}$/i.test(s.trim());
}

const REQUEST_HEADERS = JSON.stringify({
  Accept: "application/json",
  "User-Agent": "mgp/1.0 (Android)"
});

export async function search(req) {
  const origin = normalizeBaseUrl(req.source.baseUrl);
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = host.url.encode((req.query || "").trim());
  const url = origin + "/api/movies/search?keyword=" + encoded + "&magnet=exist&page=" + page;
  const raw = await host.http.get(url, REQUEST_HEADERS);
  const trimmed = (raw || "").trim();
  if (!trimmed.startsWith("{")) {
    throw new Error("JavBus 节点返回非 JSON 数据");
  }
  const root = JSON.parse(trimmed);
  const movies = Array.isArray(root.movies) ? root.movies : [];

  const items = [];
  for (let i = 0; i < movies.length; i++) {
    const m = movies[i];
    const movieId = String(m.id || "").trim();
    const title = String(m.title || "").trim();
    if (!movieId || !title) continue;

    const coverUrl = upgradeHttps(m.img);
    const date = m.date ? String(m.date).trim() : "";
    const tags = Array.isArray(m.tags) ? m.tags : [];
    const isHd = hasTag(tags, "高清", "HD");
    const hasSubtitle = hasTag(tags, "字幕", "SUB");
    const publishedAt = date ? host.date.parse(date) : null;

    const meta = [];
    if (isHd) meta.push({ icon: "hd", label: "高清" });
    if (hasSubtitle) meta.push({ icon: "subtitle", label: "字幕" });

    const footer = [];
    if (date) footer.push({ icon: "calendar", label: date, tone: "muted" });

    items.push({
      id: req.source.id + ":" + movieId,
      dedupKey: "javbus:" + movieId.toLowerCase(),
      title: title,
      card: {
        layout: "poster_side",
        posterAspect: 0.70,
        posterPolicy: "reserve",
        coverUrl: coverUrl,
        eyebrow: movieId,
        eyebrowStyle: "mono",
        title: title,
        meta: meta,
        footer: footer,
        ctaLabel: "磁力",
        ctaIcon: "link",
        ctaAction: { type: "open_detail" }
      },
      sortMetrics: {
        sizeBytes: 0,
        seeders: 0,
        leechers: 0,
        publishedAtEpochMs: publishedAt > 0 ? publishedAt : null
      },
      filterData: {
        isHd: isHd,
        hasSubtitle: hasSubtitle
      },
      primaryAction: { type: "open_detail" },
      longPressAction: { type: "copy", text: movieId, toast: "已复制番号" },
      payload: {
        movieId: movieId,
        coverUrl: coverUrl || "",
        date: date,
        title: title
      }
    });
  }

  const pagination = root.pagination;
  const hasNext = Boolean(pagination && pagination.hasNextPage) && items.length > 0;
  let nextCursor = null;
  if (hasNext) {
    const np = pagination && typeof pagination.nextPage === "number" ? pagination.nextPage : page + 1;
    nextCursor = String(np > page ? np : page + 1);
  }

  return {
    items: items,
    nextCursor: nextCursor
  };
}

export async function loadDetail(req) {
  const origin = normalizeBaseUrl(req.source.baseUrl);
  const payload = (req.item && req.item.payload) || {};
  const movieId = String(payload.movieId || "").trim();
  if (!movieId) {
    throw new Error("缺少影片番号");
  }
  const encodedId = host.url.encode(movieId);
  const detailRaw = await host.http.get(origin + "/api/movies/" + encodedId, REQUEST_HEADERS);
  const detailTrimmed = (detailRaw || "").trim();
  if (!detailTrimmed.startsWith("{")) {
    throw new Error("未能解析影片详情");
  }
  const obj = JSON.parse(detailTrimmed);
  const rawTitle = String(obj.title || payload.title || movieId).trim();
  const title = rawTitle.startsWith(movieId)
    ? rawTitle.slice(movieId.length).trim() || rawTitle
    : rawTitle;
  const coverUrl = upgradeHttps(obj.img) || upgradeHttps(payload.coverUrl);
  const date = obj.date ? String(obj.date).trim() : (payload.date || "");
  const videoLength = parseInt(obj.videoLength, 10);
  const stars = Array.isArray(obj.stars)
    ? obj.stars.map((s) => s && s.name ? String(s.name).trim() : "").filter(Boolean)
    : [];
  const genres = Array.isArray(obj.genres)
    ? obj.genres.map((g) => g && g.name ? String(g.name).trim() : "").filter(Boolean)
    : [];
  const producer = obj.producer && obj.producer.name ? String(obj.producer.name).trim() : "";
  const series = obj.series && obj.series.name ? String(obj.series.name).trim() : "";

  const gallery = [];
  if (coverUrl) {
    gallery.push({
      id: "cover:" + movieId,
      thumbUrl: coverUrl,
      fullUrl: coverUrl,
      badge: "封面"
    });
  }
  if (Array.isArray(obj.samples)) {
    for (let i = 0; i < obj.samples.length; i++) {
      const s = obj.samples[i];
      if (!s) continue;
      const thumb = upgradeHttps(s.thumbnail);
      const full = upgradeHttps(s.src);
      if (!thumb && !full) continue;
      const displayThumb = thumb || full;
      const displayFull = full || thumb;
      if (displayFull === coverUrl && displayThumb === coverUrl) continue;
      gallery.push({
        id: "sample:" + (s.id || i),
        thumbUrl: displayThumb,
        fullUrl: displayFull,
        badge: null
      });
    }
  }

  let resources = [];
  const gid = obj.gid ? String(obj.gid).trim() : "";
  const uc = obj.uc !== undefined && obj.uc !== null ? String(obj.uc).trim() : "";
  if (gid && uc) {
    const magnetUrl = origin + "/api/magnets/" + encodedId
      + "?gid=" + host.url.encode(gid)
      + "&uc=" + host.url.encode(uc)
      + "&sortBy=date&sortOrder=desc";
    const magnetsRaw = await host.http.get(magnetUrl, REQUEST_HEADERS);
    const magnetsTrimmed = (magnetsRaw || "").trim();
    if (magnetsTrimmed.startsWith("[")) {
      const arr = JSON.parse(magnetsTrimmed);
      for (let i = 0; i < arr.length; i++) {
        const m = arr[i];
        if (!m) continue;
        const rawLink = String(m.link || "").trim();
        const rawId = String(m.id || "").trim();
        const extracted = host.magnet.extractHash(rawLink);
        const hash = (extracted || (isHex40(rawId) ? rawId.toLowerCase() : "")).toLowerCase();
        if (!hash) continue;
        const mTitle = String(m.title || "").trim() || hash;
        const magnetUri = rawLink.toLowerCase().startsWith("magnet:")
          ? rawLink
          : host.magnet.build(hash, mTitle);
        const sizeLabel = String(m.size || "").trim();
        const numberSize = Number(m.numberSize);
        const sizeBytes = Number.isFinite(numberSize) && numberSize > 0
          ? Math.round(numberSize)
          : host.size.parse(sizeLabel);
        const shareDate = m.shareDate ? String(m.shareDate).trim() : "";
        const mMeta = [];
        if (m.isHD) mMeta.push({ icon: "hd", label: "高清" });
        if (m.hasSubtitle) mMeta.push({ icon: "subtitle", label: "字幕" });

        resources.push({
          id: "javbus:" + movieId + ":" + hash,
          title: mTitle,
          infoHash: hash,
          magnetUri: magnetUri,
          sizeBytes: sizeBytes > 0 ? sizeBytes : 0,
          sizeLabel: sizeLabel,
          shareDate: shareDate || null,
          meta: mMeta,
          copyText: magnetUri,
          openAction: { type: "open_magnet_picker", uri: magnetUri },
          downloadAction: {
            type: "enqueue_magnet",
            uri: magnetUri,
            infoHash: hash,
            title: mTitle,
            sizeBytes: sizeBytes > 0 ? sizeBytes : 0
          }
        });
      }
    }
  }

  const meta = [];
  if (date) meta.push({ icon: "calendar", label: date });
  if (videoLength > 0) meta.push({ icon: "schedule", label: videoLength + " 分钟" });
  if (stars.length > 0) meta.push({ icon: "person", label: stars.slice(0, 3).join(" ") });

  const secondaryLines = [];
  const sub = [producer, series].filter(Boolean).join("  ");
  if (sub) secondaryLines.push(sub);

  return {
    backdropUrl: coverUrl,
    eyebrow: movieId,
    title: title,
    meta: meta,
    secondaryLines: secondaryLines,
    tags: genres.slice(0, 8),
    gallery: gallery,
    resourcesTitle: "磁力链接",
    resources: resources
  };
}
