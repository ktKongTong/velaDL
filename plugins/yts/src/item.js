import { buildMagnetUri } from "../../_shared/magnet.js";

export const PAGE_SIZE = 20;

export function validHttp(u) {
  if (!u || typeof u !== "string") return null;
  const s = u.trim();
  if (/^https?:\/\//i.test(s)) return s;
  if (s.startsWith("//")) return "https:" + s;
  return null;
}

export function yearToEpochMs(year) {
  if (!year || year < 1900 || year > 2100) return null;
  return Date.UTC(year, 0, 1);
}

export function uniqueStrings(arr) {
  const seen = {};
  const out = [];
  for (let i = 0; i < arr.length; i++) {
    const v = String(arr[i] || "").trim();
    if (!v) continue;
    const key = v.toLowerCase();
    if (seen[key]) continue;
    seen[key] = true;
    out.push(v);
  }
  return out;
}

export function buildYtsTorrents(rawTorrents) {
  const torrents = Array.isArray(rawTorrents) ? rawTorrents : [];
  const validTorrents = [];
  for (let j = 0; j < torrents.length; j++) {
    const t = torrents[j];
    if (!t) continue;
    const hash = String(t.hash || "").trim().toLowerCase();
    if (!/^[0-9a-f]{40}$/.test(hash)) continue;
    validTorrents.push({
      hash: hash,
      url: validHttp(t.url),
      quality: String(t.quality || "").trim(),
      type: String(t.type || "").trim().toLowerCase(),
      videoCodec: String(t.video_codec || "").trim(),
      bitDepth: String(t.bit_depth || "").trim(),
      audioChannels: String(t.audio_channels || "").trim(),
      seeds: Math.max(0, parseInt(t.seeds, 10) || 0),
      peers: Math.max(0, parseInt(t.peers, 10) || 0),
      sizeLabel: String(t.size || "").trim(),
      sizeBytes: Math.max(0, Number(t.size_bytes) || 0),
      dateUploaded: t.date_uploaded ? String(t.date_uploaded).trim().slice(0, 10) : ""
    });
  }
  return validTorrents;
}

export function buildYtsSearchItem(req, movie, validTorrents, index) {
  const movieTitle = String(movie.title || movie.title_english || movie.title_long || "").trim();
  const imdbCode = movie.imdb_code ? String(movie.imdb_code).trim() : "";
  const movieId = movie.id !== undefined && movie.id !== null ? String(movie.id).trim() : "";
  const yearNum = parseInt(movie.year, 10);
  const year = yearNum >= 1900 && yearNum <= 2100 ? yearNum : null;
  const ratingNum = Number(movie.rating);
  const rating = Number.isFinite(ratingNum) && ratingNum > 0 ? ratingNum : null;
  const runtimeNum = parseInt(movie.runtime, 10);
  const runtime = Number.isFinite(runtimeNum) && runtimeNum > 0 ? runtimeNum : null;
  const language = movie.language ? String(movie.language).trim().toUpperCase() : "";
  const genres = Array.isArray(movie.genres) ? movie.genres.map((g) => String(g || "").trim()).filter(Boolean) : [];
  const coverUrl = validHttp(movie.medium_cover_image) || validHttp(movie.large_cover_image) || validHttp(movie.small_cover_image);
  const largeCoverUrl = validHttp(movie.large_cover_image) || coverUrl;
  const bgUrl = validHttp(movie.background_image_original) || validHttp(movie.background_image) || null;
  const summary = String(movie.summary || movie.synopsis || movie.description_full || "").trim() || null;
  const subjectUrl = validHttp(movie.url);
  const mediaId = imdbCode ? "yts:" + imdbCode : (movieId ? "yts:" + movieId : "yts:" + index);

  const qualities = uniqueStrings(validTorrents.map((t) => t.quality));
  const types = uniqueStrings(validTorrents.map((t) => t.type));
  const maxSeeders = validTorrents.reduce((acc, t) => Math.max(acc, t.seeds), 0);
  const maxSizeBytes = validTorrents.reduce((acc, t) => Math.max(acc, t.sizeBytes), 0);

  const meta = [];
  if (qualities.length > 0) meta.push({ icon: "hd", label: qualities.join(" ") });
  if (runtime) meta.push({ icon: "schedule", label: runtime + " 分钟" });
  if (genres.length > 0) meta.push({ label: genres.slice(0, 2).join(" "), tone: "muted" });

  const footer = [];
  if (year) footer.push({ icon: "calendar", label: String(year), tone: "muted" });
  footer.push({ label: validTorrents.length + " 个版本", tone: "muted" });

  const eyebrowParts = [];
  if (imdbCode) eyebrowParts.push(imdbCode);
  else if (year) eyebrowParts.push(String(year));

  return {
    id: req.source.id + ":" + (imdbCode || movieId || validTorrents[0].hash),
    dedupKey: mediaId.toLowerCase(),
    title: movie.title_long ? String(movie.title_long).trim() : movieTitle,
    card: {
      layout: "poster_side",
      posterAspect: 0.667,
      posterPolicy: "reserve",
      coverUrl: coverUrl,
      eyebrow: eyebrowParts.join(" ") || null,
      eyebrowStyle: imdbCode ? "mono" : "text",
      badge: rating ? "★ " + rating.toFixed(1) : null,
      badgeTone: "secondary",
      title: movieTitle,
      meta: meta,
      footer: footer,
      ctaLabel: "磁力",
      ctaIcon: "link",
      ctaAction: { type: "open_detail" }
    },
    sortMetrics: {
      sizeBytes: maxSizeBytes,
      seeders: maxSeeders,
      leechers: validTorrents.reduce((acc, t) => Math.max(acc, t.peers), 0),
      publishedAtEpochMs: yearToEpochMs(year)
    },
    filterData: {
      qualities: qualities,
      releaseType: types.indexOf("bluray") >= 0 ? "bluray" : (types[0] || "")
    },
    mediaSeed: {
      mediaId: mediaId,
      title: movieTitle,
      coverUrl: coverUrl,
      year: year,
      rating: rating,
      summary: summary,
      source: "YTS",
      subjectUrl: subjectUrl
    },
    primaryAction: { type: "open_detail" },
    longPressAction: imdbCode
      ? { type: "copy", text: imdbCode, toast: "已复制 IMDb 编号" }
      : { type: "copy", text: buildMagnetUri(validTorrents[0].hash, movieTitle), toast: "已复制磁力链接" },
    payload: {
      movieTitle: movieTitle,
      titleLong: movie.title_long ? String(movie.title_long).trim() : movieTitle,
      imdbCode: imdbCode,
      year: year,
      rating: rating,
      runtime: runtime,
      language: language,
      genres: genres,
      summary: summary,
      largeCoverUrl: largeCoverUrl,
      bgUrl: bgUrl,
      torrents: validTorrents
    }
  };
}

export function buildYtsDetail(req) {
  const p = (req.item && req.item.payload) || {};
  const title = String(p.movieTitle || (req.item && req.item.title) || "").trim();
  const titleLong = String(p.titleLong || title).trim();
  const imdbCode = p.imdbCode ? String(p.imdbCode).trim() : "";
  const year = p.year || null;
  const rating = typeof p.rating === "number" ? p.rating : null;
  const runtime = p.runtime || null;
  const language = p.language ? String(p.language).trim() : "";
  const genres = Array.isArray(p.genres) ? p.genres : [];
  const summary = p.summary ? String(p.summary).trim() : null;
  const largeCoverUrl = validHttp(p.largeCoverUrl);
  const bgUrl = validHttp(p.bgUrl);
  const torrents = Array.isArray(p.torrents) ? p.torrents : [];

  const meta = [];
  if (year) meta.push({ icon: "calendar", label: String(year) });
  if (rating) meta.push({ icon: "star", label: rating.toFixed(1), tone: "primary" });
  if (runtime) meta.push({ icon: "schedule", label: runtime + " 分钟" });
  if (language) meta.push({ icon: "subtitle", label: language });

  const gallery = [];
  if (largeCoverUrl) {
    gallery.push({
      id: "cover:" + (imdbCode || title),
      thumbUrl: largeCoverUrl,
      fullUrl: largeCoverUrl,
      badge: "海报"
    });
  }
  if (bgUrl && bgUrl !== largeCoverUrl) {
    gallery.push({
      id: "bg:" + (imdbCode || title),
      thumbUrl: bgUrl,
      fullUrl: bgUrl,
      badge: "剧照"
    });
  }

  const resources = torrents.map((t) => {
    const labelParts = [t.quality, t.type ? t.type.toUpperCase() : ""].filter(Boolean);
    const techParts = [t.videoCodec, t.bitDepth ? t.bitDepth + "bit" : "", t.audioChannels].filter(Boolean);
    const rTitle = labelParts.concat(techParts).join("  ") || titleLong;
    const magnetUri = buildMagnetUri(t.hash, titleLong + " " + labelParts.join(" "));
    const rMeta = [];
    if (t.seeds > 0) rMeta.push({ label: t.seeds + " 做种", tone: "primary" });
    if (t.peers > 0) rMeta.push({ label: t.peers + " 下载", tone: "muted" });
    if (t.quality) rMeta.push({ icon: "hd", label: t.quality });
    return {
      id: "yts:" + t.hash,
      title: rTitle,
      infoHash: t.hash,
      magnetUri: magnetUri,
      torrentUrl: t.url || null,
      sizeBytes: t.sizeBytes || 0,
      sizeLabel: t.sizeLabel || "",
      shareDate: t.dateUploaded || null,
      meta: rMeta,
      copyText: magnetUri,
      openAction: { type: "open_magnet_picker", uri: magnetUri },
      downloadAction: {
        type: "enqueue_magnet",
        uri: magnetUri,
        torrentUrl: t.url || null,
        infoHash: t.hash,
        title: titleLong + " " + labelParts.join(" "),
        sizeBytes: t.sizeBytes || 0
      }
    };
  });

  return {
    backdropUrl: bgUrl || largeCoverUrl,
    eyebrow: imdbCode || null,
    title: title,
    summary: summary,
    meta: meta,
    secondaryLines: [],
    tags: genres,
    gallery: gallery,
    resourcesTitle: "可用画质",
    resources: resources
  };
}
