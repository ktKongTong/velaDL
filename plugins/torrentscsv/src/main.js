const PAGE_SIZE = 30;

const ADULT_KEYWORD_REGEX = /\b(?:xxx|porns?|hentai|nsfw|jav)\b/i;
const CJK_ADULT_REGEX = /無碼|無修正/;

// Explicit file extensions are anchored to the end of the title (optionally before a closing bracket)
// so codec/audio tokens inside video filenames (e.g. BluRay.FLAC.2.0.x264) are never misclassified.
const SOFTWARE_EXT_REGEX = /\.(?:iso|img|xz|gz|tar|exe|msi|apk|dmg|deb|rpm)(?:[\s)\]]|$)/i;
const BOOK_EXT_REGEX = /\.(?:pdf|epub|mobi|azw3|cbr|cbz)(?:[\s)\]]|$)/i;
const AUDIO_EXT_REGEX = /\.(?:mp3|flac|wav|ogg|m4a)(?:[\s)\]]|$)/i;

// Bare keywords are only consulted when the title does NOT carry strong video release signals
// (resolution, codec, season, or episode).
const SOFTWARE_KEYWORD_REGEX = /\b(?:linux|ubuntu|debian|windows|macos|amd64|x86_64|armhf|kernel|firmware|keygen|crack|amd|intel|nvidia|geforce|radeon|ryzen)\b/i;
const BOOK_KEYWORD_REGEX = /\b(?:handbook|textbook|guide|edition|manual)\b/i;
const AUDIO_KEYWORD_REGEX = /\b(?:audiobook|discography|ost|soundtrack|flac|mp3|24bit|48khz)\b/i;
const GAME_KEYWORD_REGEX = /\b(?:fitgirl|dodi|codex|skidrow|plaza|gog|steamrip|xbox|playstation|nintendo)\b/i;

export function classifyTorrentTitle(title, parsed) {
  const hasExplicitAdult = ADULT_KEYWORD_REGEX.test(title) || CJK_ADULT_REGEX.test(title);
  if (hasExplicitAdult) return { category: "adult", enrichStrategy: "adult" };

  // Strong non-video file extensions take priority over ambiguous tokens.
  if (SOFTWARE_EXT_REGEX.test(title)) return { category: "software", enrichStrategy: "none" };
  if (BOOK_EXT_REGEX.test(title)) return { category: "book", enrichStrategy: "none" };
  if (AUDIO_EXT_REGEX.test(title)) return { category: "audio", enrichStrategy: "none" };

  // Single source of truth shared with MetaTubeMetadataProvider via host.media.extractAdultCode.
  const adultCode = host.media.extractAdultCode(title);
  const hasStrongVideoSignal = Boolean(parsed.resolution || parsed.codec || parsed.season || parsed.episode);

  if (hasStrongVideoSignal) {
    if (adultCode) return { category: "adult", enrichStrategy: "adult" };
    return { category: "video", enrichStrategy: "video" };
  }

  if (SOFTWARE_KEYWORD_REGEX.test(title)) return { category: "software", enrichStrategy: "none" };
  if (BOOK_KEYWORD_REGEX.test(title)) return { category: "book", enrichStrategy: "none" };
  if (AUDIO_KEYWORD_REGEX.test(title)) return { category: "audio", enrichStrategy: "none" };
  if (GAME_KEYWORD_REGEX.test(title)) return { category: "game", enrichStrategy: "none" };

  if (adultCode) return { category: "adult", enrichStrategy: "adult" };
  if (parsed.year) return { category: "video", enrichStrategy: "video" };
  return { category: "other", enrichStrategy: "none" };
}

function utf8ByteLength(str) {
  let bytes = 0;
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i);
    if (code < 0x80) bytes += 1;
    else if (code < 0x800) bytes += 2;
    else if (code >= 0xd800 && code <= 0xdbff) { bytes += 4; i += 1; }
    else bytes += 3;
  }
  return bytes;
}

export async function search(req) {
  const base = (req.source.baseUrl || "").trim();
  const query = (req.query || "").trim();
  if (utf8ByteLength(query) < 3) {
    throw new Error("关键词过短（至少需要 3 个字符或 1 个汉字）");
  }
  const encoded = host.url.encode(query);
  const sep = base.indexOf("?") >= 0 ? "&" : "?";
  const afterPart = req.cursor ? "&after=" + host.url.encode(String(req.cursor)) : "";
  const raw = await host.http.get(base + sep + "q=" + encoded + "&size=" + PAGE_SIZE + afterPart, null);
  const root = JSON.parse(raw);
  const torrents = Array.isArray(root.torrents) ? root.torrents : [];

  const items = [];
  for (let i = 0; i < torrents.length; i++) {
    const obj = torrents[i];
    if (!obj) continue;
    const hash = String(obj.infohash || "").trim().toLowerCase();
    const name = String(obj.name || "").trim();
    if (!/^[0-9a-f]{40}$/.test(hash) || !name) continue;
    const sizeBytes = Math.max(0, Number(obj.size_bytes) || 0);
    const seeders = Math.max(0, parseInt(obj.seeders, 10) || 0);
    const leechers = Math.max(0, parseInt(obj.leechers, 10) || 0);
    const magnetUri = host.magnet.build(hash, name);
    const parsed = JSON.parse(host.media.parseTitle(name));
    const cls = classifyTorrentTitle(name, parsed);
    const shouldEnrich = cls.enrichStrategy === "video" || cls.enrichStrategy === "adult";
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
      id: req.source.id + ":" + hash,
      dedupKey: hash,
      title: name,
      card: {
        layout: shouldEnrich ? "poster_side" : "compact",
        posterAspect: cls.category === "adult" ? 0.70 : 0.667,
        posterPolicy: "present_only",
        eyebrow: null,
        badge: shouldEnrich ? (parsed.episodeLabel || null) : null,
        badgeTone: parsed.isBatch ? "tertiary" : "primary",
        title: name,
        meta: meta,
        footer: footer,
        ctaLabel: "下载",
        ctaIcon: "download",
        ctaAction: {
          type: "enqueue_magnet",
          uri: magnetUri,
          infoHash: hash,
          title: name,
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

  const nextVal = root.next !== undefined && root.next !== null ? String(root.next).trim() : "";
  const nextCursor = items.length > 0 && nextVal && nextVal !== "0" ? nextVal : null;
  return { items: items, nextCursor: nextCursor };
}
