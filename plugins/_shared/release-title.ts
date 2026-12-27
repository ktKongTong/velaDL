// TypeScript port of app/src/main/kotlin/dev/koft/veladl/domain/media/ReleaseTitleParser.kt.
// Keep both implementations in sync; plugins/_shared/test/shared.test.mjs mirrors
// the Kotlin ReleaseTitleParserTest fixtures to detect drift.

import type { ParsedReleaseTitle } from "./types.ts";

const VIDEO_EXT_REGEX = /\.(mkv|mp4|avi|mov|wmv|flv|ts|m2ts|webm|m4v|mpg|mpeg|rmvb|iso|ass|srt)$/i;

const YTS_FORMAT_REGEX = /^(.+?)(?:\s*\((\d{4})\))?(?:\s*·\s*.+)+$/;

const LEADING_BRACKET_REGEX = /^\s*[\[【(（]([^\]】)）]{1,40})[\]】)）]\s*/;

const ZERO_WIDTH_REGEX = /[\u200B-\u200D\uFEFF]/g;

const SEASON_PROMO_REGEX = /^[★☆♪]*\s*(?:\d{1,2}\s*月新番|\d{4}\s*年?\s*\d{1,2}\s*月新番|剧场版|劇場版|特别篇|特別篇|电影|電影|OVA|OAD)\s*[★☆♪]*\s*/i;

const BRACKET_BLOCK_REGEX = /[\[【(（]([^\]】)）]*)[\]】)）]/;

const CRC32_REGEX = /^[0-9A-Fa-f]{8}$/;

const RESOLUTION_REGEX = /\b(4320p|8k|2160p|1080p|720p|576p|480p|360p|4k|uhd)\b/i;

const CODEC_REGEX = /\b(hevc|x265|h\.?265|avc|x264|h\.?264|av1)\b/i;

const YEAR_REGEX = /\b(19[5-9]\d|20[0-3]\d)\b/;

const SXXEXX_REGEX = /\bS(\d{1,2})\s*E(\d{1,3}(?:\s*-\s*E?\d{1,3})?)\b/i;

const MULTI_SEASON_REGEX = /\bS(\d{1,2})\s*(?:[-~～+]|&|and)\s*S(\d{1,2})\b/i;

const SEASON_ONLY_REGEX = /\b(?:S(\d{1,2})(?:v\d+)?|Season\s*(\d{1,2}))\b(?!\s*E\d)/i;

const ORDINAL_SEASON_REGEX = /\b(\d{1,2})(?:st|nd|rd|th)\s+Season\b/i;

const CN_SEASON_REGEX = /第\s*([0-9一二三四五六七八九十]+)\s*[季期]/;

const EPISODE_RANGE_REGEX = /(?:^|[\s\-_\[\(【（])(\d{1,3})\s*[-~～]\s*(\d{1,3})(?:\s*(?:v\d|END|FIN))?(?:$|[\s\-_\]\)】）])/i;

const EPISODE_AFTER_DASH_REGEX = /\s[-–—]\s*(\d{1,3}(?:\.\d+)?)(?:v\d)?(?:\s*END|\s*FIN)?(?:\s|$|[\[【(（])/i;

const EPISODE_CN_REGEX = /第\s*(\d{1,3}(?:\s*[-~～]\s*\d{1,3})?)\s*[话集話]/;

const EPISODE_PREFIX_REGEX = /\b(?:EP?|Episode)\s*(\d{1,3})(?:v\d)?\b/i;

const BATCH_KEYWORD_REGEX = /(?:合集|全集|全\s*\d+\s*[话集話]|完整版|完结|\bcomplete\b|\bbatch\b|\bcollection\b|\bseason\s*pack\b|\bfin\b|\bend\b)/i;

// Kotlin uses `(?<!繁[体體])中文字幕`; the consumed-prefix form below avoids relying
// on lookbehind support while keeping the same contains-match semantics.
const SUB_CHS_REGEX = /(?:简繁|繁简|簡繁|繁簡|简日|簡日|简体|簡體|简中|簡中|中字|(?:^|[^体體])中文字幕|简内|簡內|简外|簡外|简双|簡雙|(?:^|[\s\[\(【（_+\-/&.])(?:CHS|SC|GB)(?:$|[\s\]\)】）_+\-/&.]))/i;
const SUB_CHT_REGEX = /(?:简繁|繁简|簡繁|繁簡|繁日|繁体|繁體|繁中|繁内|繁內|繁外|繁双|繁雙|(?:^|[\s\[\(【（_+\-/&.])(?:CHT|TC|BIG5)(?:$|[\s\]\)】）_+\-/&.]))/i;
const SUB_JPN_REGEX = /(?:简日|簡日|繁日|简繁日|繁简日|簡繁日|繁簡日|粤日|粵日|中日|日中|日英|日语|日本語|(?:^|[\s\[\(【（_+\-/&.])(?:JPN|JP)(?:$|[\s\]\)】）_+\-/&.]))/i;
const SUB_ENG_REGEX = /(?:日英|中英|英字|英语|Multi[\s\-]?Sub|(?:^|[\s\[\(【（_+\-/&.])(?:ENG|EN)(?:$|[\s\]\)】）_+\-/&.]))/i;

const TECHNICAL_CUTOFF_REGEX = /(?:^|[\s._\-\[\(【（])(?:2160p|1080p|720p|576p|480p|4k|uhd|web[\s\-]?dl|web[\s\-]?rip|webrip|webdl|bluray|blu[\s\-]?ray|bdrip|bd[\s\-]?rip|bd|remux|hdtv|dvdrip|hdrip|hevc|x265|h\.?265|avc|x264|h\.?264|av1|10bit|8bit|hi10p|aac|flac|opus|ddp\d(?:\.\d)?|ac3|dts|atmos|hdr10\+?|hdr|dv|dolby[\s._]?vision|truehd|baha|bilibili|bili|cr|crunchyroll|netflix|nf|amzn|dsnp|max|atvp|hmax)(?:$|[\s._\-\]\)】）])/i;

const NOISE_ONLY_WORDS = new Set<string>([
  "complete", "batch", "collection", "movie", "movies", "ova", "oad", "sp",
  "special", "specials", "nced", "ncop", "pv", "cm", "menu", "scan", "scans",
  "cd", "cds", "ost", "soundtrack", "raw", "raws", "sub", "subs", "rip",
  "web", "webdl", "webrip", "bd", "bdrip", "bluray", "remux", "hdtv", "dvd",
  "1080p", "2160p", "720p", "480p", "4k", "uhd", "hevc", "avc", "x264", "x265",
  "h264", "h265", "av1", "aac", "flac", "hdr", "dv", "10bit", "8bit",
  "chs", "cht", "eng", "jpn", "gb", "big5", "multi", "dual", "audio",
  "合集", "全集", "字幕", "内封", "外挂", "内嵌", "简体", "繁体", "搬运",
  "更新", "新番", "完结", "修正", "重制",
]);

const PURE_TECHNICAL_BRACKET_REGEX = /^(?:[0-9A-Fa-f]{8}|(?:\d{3,4}p|4k|uhd|web[\s\-]?dl|web[\s\-]?rip|webrip|bdrip|bd[\s\-]?rip|bluray|hevc|x265|h\.?265|avc|x264|h\.?264|av1|10[\s\-]?bit|8[\s\-]?bit|ma10p|hi10p|aac|flac|opus|ddp[\d.]*|ac3|dts|atmos|hdr10\+?|hdr|dv|chs|cht|gb|big5|jpn|eng|jp|cn|tc|sc|baha|cr|nf|v\d+|end|fin|batch|complete|collection|raws?|mp4|mkv|avi|内封|內封|内嵌|內嵌|外挂|外掛|简繁|簡繁|繁简|繁簡|简日|簡日|繁日|简体|簡體|繁体|繁體|中字|双语|雙語|字幕|合集|全集|搬运|搬運|更新|新番|招募|压制|壓制|校对|校對|整理|修正|无修|無修|未删减|未刪減|国语|國語|粤语|粵語|日语|日語|英语|英語|多音轨|多音軌|国日|國日|日粤|日粵|代理商|[\s&+\-_/×,.:\d]|(?:月新番))*)$/i;

const CJK_REGEX = /[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF]/;

const TRAILING_RELEASE_GROUP_REGEX = /-([A-Za-z][A-Za-z0-9]{1,18})$/;

const NORMALIZE_KEY_STRIP_REGEX = /[\s\-_.:：·・,，!！?？'"“”‘’/\\|()\[\]{}（）【】]+/g;

const PROMO_BRACKET_REGEX = /(?:招募|招新|翻译|校对|时轴|压制|月新番|字幕组|搬运|地址|发布页|备用)/;

const EPISODE_BRACKET_NUMBER_REGEX = /^\d{1,3}(?:v\d)?$/;
const EPISODE_BRACKET_RANGE_REGEX = /^(\d{1,3})\s*[-~～]\s*(\d{1,3})(?:\s*(?:v\d|END|FIN))?$/i;
const EPISODE_INNER_REGEX = /^\d{1,3}(?:\s*[-~～]\s*\d{1,3})?(?:\s*(?:v\d|END|FIN))?$/i;
const SANITIZE_LEADING_REGEX = /^[\s\-–—_.:：·・/\\\[\](){}（）【】]+/;
const SANITIZE_TRAILING_REGEX = /[\s\-–—_.:：·・/\\\[\]{}（）【】]+$/;
const MULTI_SPACE_REGEX = /\s{2,}/g;
const WHITESPACE_SPLIT_REGEX = /\s+/;
const SLASH_SPLIT_REGEX = /\s+\/\s+|｜|\|/;
const BATCH_STRICT_REGEX = /(?:合集|全集|全\s*\d+\s*[话集話]|完整版|完结|\bbatch\b|\bseason\s*pack\b)/i;

const CHINESE_NUMBER_MAP: Record<string, number> = {
  "一": 1,
  "二": 2,
  "两": 2,
  "三": 3,
  "四": 4,
  "五": 5,
  "六": 6,
  "七": 7,
  "八": 8,
  "九": 9,
  "十": 10,
};

const SUBTITLE_LABELS: Record<string, string> = { CHS: "简", CHT: "繁", JPN: "日", ENG: "英" };
const SUBTITLE_ORDER = ["CHS", "CHT", "JPN", "ENG"];

function toIntOrNull(value: unknown): number | null {
  if (value === undefined || value === null) return null;
  const text = String(value).trim();
  if (!/^[+-]?\d+$/.test(text)) return null;
  return parseInt(text, 10);
}

function findAll(re: RegExp, str: string): RegExpExecArray[] {
  const flags = re.flags.indexOf("g") >= 0 ? re.flags : re.flags + "g";
  const g = new RegExp(re.source, flags);
  const out: RegExpExecArray[] = [];
  let m: RegExpExecArray | null;
  while ((m = g.exec(str)) !== null) {
    out.push(m);
    if (m[0].length === 0) g.lastIndex += 1;
  }
  return out;
}

function replaceAllRe(re: RegExp, str: string, repl: string): string;
function replaceAllRe(
  re: RegExp,
  str: string,
  repl: (match: string, ...args: string[]) => string,
): string;
function replaceAllRe(
  re: RegExp,
  str: string,
  repl: string | ((match: string, ...args: string[]) => string),
): string {
  const flags = re.flags.indexOf("g") >= 0 ? re.flags : re.flags + "g";
  const globalRe = new RegExp(re.source, flags);
  return typeof repl === "string" ? str.replace(globalRe, repl) : str.replace(globalRe, repl);
}

function matchEntire(re: RegExp, str: string): RegExpExecArray | null {
  const flags = re.flags.indexOf("g") >= 0 ? re.flags.replace("g", "") : re.flags;
  const m = new RegExp(re.source, flags).exec(str);
  if (m && m.index === 0 && m[0].length === str.length) return m;
  return null;
}

function normalizeResolution(raw: string): string {
  const upper = raw.toUpperCase();
  if (upper === "8K" || upper === "4320P") return "8K";
  if (upper === "4K" || upper === "UHD") return "4K";
  return raw.toLowerCase();
}

function normalizeCodec(raw: string): string {
  const key = raw.toLowerCase().replace(/\./g, "");
  if (key === "hevc" || key === "x265" || key === "h265") return "HEVC";
  if (key === "avc" || key === "x264" || key === "h264") return "AVC";
  if (key === "av1") return "AV1";
  return raw.toUpperCase();
}

function extractSubtitleLanguages(text: string): string[] {
  const langs: string[] = [];
  if (SUB_CHS_REGEX.test(text)) langs.push("CHS");
  if (SUB_CHT_REGEX.test(text)) langs.push("CHT");
  if (SUB_JPN_REGEX.test(text)) langs.push("JPN");
  if (SUB_ENG_REGEX.test(text)) langs.push("ENG");
  return langs;
}

function formatSubtitleTag(languages: string[]): string | null {
  if (languages.length === 0) return null;
  return SUBTITLE_ORDER
    .filter((code) => languages.indexOf(code) >= 0)
    .map((code) => SUBTITLE_LABELS[code])
    .join(" ");
}

function normalizeEpisodeValue(raw: string): string {
  const normalized = raw.replace(/[~～]/g, "-").replace(/\s+/g, "");
  if (normalized.indexOf("-") >= 0) {
    return normalized
      .split("-")
      .map((part) => (part.length === 1 && /^[0-9]$/.test(part) ? "0" + part : part))
      .join("-");
  }
  if (normalized.length === 1 && /^[0-9]$/.test(normalized)) {
    return "0" + normalized;
  }
  return normalized;
}

function parseChineseNumber(raw: string): number | null {
  const direct = toIntOrNull(raw);
  if (direct !== null) return direct;
  const key = raw.trim();
  return Object.prototype.hasOwnProperty.call(CHINESE_NUMBER_MAP, key) ? CHINESE_NUMBER_MAP[key] : null;
}

function isPureTechnicalBracket(text: string): boolean {
  const trimmed = text.trim();
  if (trimmed === "") return true;
  if (CRC32_REGEX.test(trimmed)) return true;
  if (matchEntire(PURE_TECHNICAL_BRACKET_REGEX, trimmed)) return true;
  if (trimmed.length <= 3 && /^[A-Z0-9]+$/.test(trimmed)) return true;
  return false;
}

function hasLetterChar(ch: string): boolean {
  return /[A-Za-z]/.test(ch) || CJK_REGEX.test(ch) || /[\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF]/.test(ch);
}

function sanitizeCleanTitle(raw: string): string | null {
  const cleaned = raw
    .replace(SANITIZE_LEADING_REGEX, "")
    .replace(SANITIZE_TRAILING_REGEX, "")
    .replace(MULTI_SPACE_REGEX, " ")
    .trim();
  if (cleaned.length < 2) return null;

  const lower = cleaned.toLowerCase();
  if (NOISE_ONLY_WORDS.has(lower)) return null;
  if (isPureTechnicalBracket(cleaned)) return null;

  let hasMeaningfulChar = false;
  for (let i = 0; i < cleaned.length; i++) {
    if (hasLetterChar(cleaned.charAt(i))) {
      hasMeaningfulChar = true;
      break;
    }
  }
  if (!hasMeaningfulChar) return null;

  const tokens = lower.split(WHITESPACE_SPLIT_REGEX).filter((t) => t.trim() !== "");
  if (tokens.length > 0 && tokens.every((t) => NOISE_ONLY_WORDS.has(t) || /^[0-9]+$/.test(t))) {
    return null;
  }
  return cleaned;
}

function normalizeMediaKey(cleanTitle: string): string {
  return cleanTitle.toLowerCase().replace(NORMALIZE_KEY_STRIP_REGEX, "").trim();
}

function extractTitleFromBracketedAnime(working: string): string | null {
  const candidates: string[] = [];
  let cursor = 0;
  while (cursor < working.length) {
    const g = new RegExp(BRACKET_BLOCK_REGEX.source, "g");
    g.lastIndex = cursor;
    const match = g.exec(working);
    if (!match) break;
    const gap = working.substring(cursor, match.index);
    if (gap.trim() !== "") break;
    const inner = match[1].trim();
    if (
      inner !== "" &&
      !CRC32_REGEX.test(inner) &&
      !isPureTechnicalBracket(inner) &&
      !PROMO_BRACKET_REGEX.test(inner) &&
      !EPISODE_INNER_REGEX.test(inner) &&
      !matchEntire(YEAR_REGEX, inner)
    ) {
      candidates.push(inner);
    }
    cursor = match.index + match[0].length;
  }
  return candidates.length > 0 ? candidates[0] : null;
}

function pickPreferredSegment(input: string): string {
  const spacedParts = input
    .split(SLASH_SPLIT_REGEX)
    .map((part) => part.trim())
    .filter((part) => part !== "" && !isPureTechnicalBracket(part));
  const base = spacedParts.length > 1
    ? (spacedParts.find((part) => CJK_REGEX.test(part)) || spacedParts[0])
    : input;

  const unspacedSlash = base.indexOf("/");
  if (unspacedSlash > 1 && unspacedSlash < base.length - 1) {
    const left = base.substring(0, unspacedSlash).trim();
    const right = base.substring(unspacedSlash + 1).trim();
    const leftHasCjk = CJK_REGEX.test(left);
    const rightHasCjk = CJK_REGEX.test(right);
    if (leftHasCjk !== rightHasCjk) {
      return leftHasCjk ? left : right;
    }
  }
  return base;
}

function cutAtFirstMatch(input: string, regex: RegExp): string {
  const match = new RegExp(regex.source, regex.flags).exec(input);
  if (!match) return input;
  if (match.index < 2) return input;
  const prefix = input.substring(0, match.index).trim();
  return prefix.length >= 2 ? prefix : input;
}

function extractReleaseYear(text: string): number | null {
  const matches = findAll(YEAR_REGEX, text);
  if (matches.length === 0) return null;
  const preferred = matches.find((m) => m.index > 0);
  return preferred ? toIntOrNull(preferred[1]) : null;
}

function buildEpisodeLabel(parsed: ParsedReleaseTitle): string | null {
  const episode = parsed.episode;
  const season = parsed.season;
  if (episode !== null && String(episode).trim() !== "" && season !== null) {
    return "S" + String(season).padStart(2, "0") + "E" + episode;
  }
  if (episode !== null && String(episode).trim() !== "") {
    return "EP" + episode;
  }
  if (parsed.isBatch && season !== null) {
    return "S" + String(season).padStart(2, "0") + " 合集";
  }
  if (parsed.isBatch) return "合集";
  return null;
}

export function parseReleaseTitle(rawTitle: unknown): ParsedReleaseTitle {
  const input = typeof rawTitle === "string"
    ? rawTitle
    : String(rawTitle === undefined || rawTitle === null ? "" : rawTitle);
  const original = input.replace(ZERO_WIDTH_REGEX, "").trim();
  if (original === "") {
    return {
      rawTitle: input,
      cleanTitle: null,
      mediaKey: null,
      releaseGroup: null,
      season: null,
      episode: null,
      episodeLabel: null,
      isBatch: false,
      year: null,
      resolution: null,
      codec: null,
      subtitleTag: null,
      subtitleLanguages: [],
    };
  }

  // Fast path for YTS normalized titles like "Inception (2010) · 1080p · bluray"
  const ytsMatch = matchEntire(YTS_FORMAT_REGEX, original);
  if (ytsMatch) {
    const ytsTitle = ytsMatch[1].trim();
    const ytsYear = toIntOrNull(ytsMatch[2]);
    const resMatch = RESOLUTION_REGEX.exec(original);
    const ytsRes = resMatch ? normalizeResolution(resMatch[1]) : null;
    const codecMatch = CODEC_REGEX.exec(original);
    const ytsCodec = codecMatch ? normalizeCodec(codecMatch[1]) : null;
    const clean = sanitizeCleanTitle(ytsTitle);
    return {
      rawTitle: original,
      cleanTitle: clean,
      mediaKey: clean ? normalizeMediaKey(clean) : null,
      releaseGroup: null,
      season: null,
      episode: null,
      episodeLabel: null,
      isBatch: false,
      year: ytsYear,
      resolution: ytsRes,
      codec: ytsCodec,
      subtitleTag: null,
      subtitleLanguages: [],
    };
  }

  const withoutExt = original.replace(VIDEO_EXT_REGEX, "").trim();

  const resolutionMatch = RESOLUTION_REGEX.exec(withoutExt);
  const resolution = resolutionMatch ? normalizeResolution(resolutionMatch[1]) : null;
  const codecMatch = CODEC_REGEX.exec(withoutExt);
  const codec = codecMatch ? normalizeCodec(codecMatch[1]) : null;
  const subtitleLanguages = extractSubtitleLanguages(withoutExt);
  const subtitleTag = formatSubtitleTag(subtitleLanguages);

  const isBatchKeyword = BATCH_KEYWORD_REGEX.test(withoutExt);

  let season: number | null = null;
  let episode: string | null = null;
  let isBatch = isBatchKeyword;

  const sxxexxMatch = SXXEXX_REGEX.exec(withoutExt);
  if (sxxexxMatch) {
    season = toIntOrNull(sxxexxMatch[1]);
    const epRaw = sxxexxMatch[2].replace(/ /g, "").toUpperCase().replace(/E/g, "");
    episode = epRaw;
    if (epRaw.indexOf("-") >= 0) isBatch = true;
  }
  if (season === null) {
    if (MULTI_SEASON_REGEX.test(withoutExt)) {
      isBatch = true;
      // Keep season = null for multi-season packs (e.g. "S1-S2", "S01 + S02").
    } else {
      const ordinal = ORDINAL_SEASON_REGEX.exec(withoutExt);
      if (ordinal) {
        season = toIntOrNull(ordinal[1]);
      } else {
        const seasonOnly = SEASON_ONLY_REGEX.exec(withoutExt);
        if (seasonOnly) {
          const rawSeason = seasonOnly[1] !== "" ? seasonOnly[1] : seasonOnly[2];
          season = toIntOrNull(rawSeason);
          if (episode === null) isBatch = true;
        } else {
          const cnSeason = CN_SEASON_REGEX.exec(withoutExt);
          if (cnSeason) season = parseChineseNumber(cnSeason[1]);
        }
      }
    }
  }

  // Extract leading release group if present (e.g. "[ANi]", "【喵萌奶茶屋】").
  let working = withoutExt;
  let releaseGroup: string | null = null;

  const leadingMatch = LEADING_BRACKET_REGEX.exec(working);
  if (leadingMatch) {
    const candidate = leadingMatch[1].trim();
    if (!isPureTechnicalBracket(candidate) && !SEASON_PROMO_REGEX.test(candidate)) {
      if (candidate !== "" && candidate.length <= 32) releaseGroup = candidate;
      working = working.substring(leadingMatch.index + leadingMatch[0].length).trim();
    }
  }

  // Remove leading season promo like "★01月新番★"
  working = replaceAllRe(SEASON_PROMO_REGEX, working, "").trim();

  const bracketedTitleCandidate = working.startsWith("[") || working.startsWith("【")
    ? extractTitleFromBracketedAnime(working)
    : null;

  if (episode === null) {
    const m = EPISODE_CN_REGEX.exec(working);
    if (m) {
      const rawEp = m[1].replace(/\s+/g, "");
      episode = normalizeEpisodeValue(rawEp);
      if (rawEp.indexOf("-") >= 0 || rawEp.indexOf("~") >= 0 || rawEp.indexOf("～") >= 0) isBatch = true;
    }
  }
  if (episode === null) {
    const m = EPISODE_PREFIX_REGEX.exec(working);
    if (m) episode = normalizeEpisodeValue(m[1]);
  }
  if (episode === null) {
    const m = EPISODE_AFTER_DASH_REGEX.exec(working);
    if (m) episode = normalizeEpisodeValue(m[1]);
  }
  if (episode === null) {
    const m = EPISODE_RANGE_REGEX.exec(working);
    if (m) {
      const start = toIntOrNull(m[1]);
      const end = toIntOrNull(m[2]);
      if (
        start !== null && end !== null && start < end && end <= 500 &&
        !(start >= 1950 && start <= 2035) && !(end >= 1950 && end <= 2035) &&
        !(start === 264 || start === 265 || end === 264 || end === 265)
      ) {
        episode = m[1].padStart(2, "0") + "-" + m[2].padStart(2, "0");
        isBatch = true;
      }
    }
  }

  if (episode === null) {
    const blocks = findAll(BRACKET_BLOCK_REGEX, working);
    for (let i = 0; i < blocks.length; i++) {
      const content = blocks[i][1].trim();
      if (EPISODE_BRACKET_NUMBER_REGEX.test(content)) {
        const vIndex = content.indexOf("v") >= 0 ? content.indexOf("v") : content.indexOf("V");
        episode = normalizeEpisodeValue(vIndex >= 0 ? content.substring(0, vIndex) : content);
        break;
      }
      const rangeMatch = matchEntire(EPISODE_BRACKET_RANGE_REGEX, content);
      if (rangeMatch) {
        const s = toIntOrNull(rangeMatch[1]);
        const e = toIntOrNull(rangeMatch[2]);
        if (s !== null && e !== null && s < e && e <= 500) {
          episode = rangeMatch[1].padStart(2, "0") + "-" + rangeMatch[2].padStart(2, "0");
          isBatch = true;
          break;
        }
      }
    }
  }

  if (releaseGroup === null) {
    const m = TRAILING_RELEASE_GROUP_REGEX.exec(working);
    if (m) {
      const group = m[1];
      const lower = group.toLowerCase();
      if (lower !== "bit" && lower !== "dl" && lower !== "rip" && lower !== "ray") {
        releaseGroup = group;
      }
    }
  }

  const year = extractReleaseYear(bracketedTitleCandidate || working);

  let titleCandidate = bracketedTitleCandidate || working;

  titleCandidate = replaceAllRe(BRACKET_BLOCK_REGEX, titleCandidate, (_match, innerRaw) => {
    const inner = innerRaw.trim();
    if (inner === "") return " ";
    if (CRC32_REGEX.test(inner)) return " ";
    if (isPureTechnicalBracket(inner)) return " ";
    if (PROMO_BRACKET_REGEX.test(inner)) return " ";
    if (EPISODE_INNER_REGEX.test(inner)) return " ";
    if (matchEntire(YEAR_REGEX, inner)) return " ";
    return " " + inner + " ";
  });

  if (titleCandidate.indexOf(" ") < 0 && (titleCandidate.indexOf(".") >= 0 || titleCandidate.indexOf("_") >= 0)) {
    titleCandidate = titleCandidate.replace(/\./g, " ").replace(/_/g, " ");
  } else if ((titleCandidate.match(/\./g) || []).length >= 2 && (titleCandidate.match(/ /g) || []).length <= 1) {
    titleCandidate = titleCandidate.replace(/\./g, " ").replace(/_/g, " ");
  } else {
    titleCandidate = titleCandidate.replace(/_/g, " ");
  }

  titleCandidate = cutAtFirstMatch(titleCandidate, SXXEXX_REGEX);
  titleCandidate = cutAtFirstMatch(titleCandidate, TECHNICAL_CUTOFF_REGEX);
  titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_CN_REGEX);
  titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_PREFIX_REGEX);
  titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_AFTER_DASH_REGEX);
  titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_RANGE_REGEX);

  const yearMatches = findAll(YEAR_REGEX, titleCandidate);
  for (let i = 0; i < yearMatches.length; i++) {
    const ym = yearMatches[i];
    if (ym.index >= 2) {
      const before = titleCandidate.substring(0, ym.index).trim();
      if (before.length >= 2) {
        titleCandidate = before;
        break;
      }
    }
  }

  titleCandidate = pickPreferredSegment(titleCandidate);

  titleCandidate = replaceAllRe(MULTI_SEASON_REGEX, titleCandidate, " ");
  titleCandidate = replaceAllRe(ORDINAL_SEASON_REGEX, titleCandidate, " ");
  titleCandidate = replaceAllRe(SEASON_ONLY_REGEX, titleCandidate, " ");
  titleCandidate = replaceAllRe(CN_SEASON_REGEX, titleCandidate, " ");
  titleCandidate = replaceAllRe(BATCH_KEYWORD_REGEX, titleCandidate, " ").trim();

  const cleanTitle = sanitizeCleanTitle(titleCandidate);

  const hasStructuredMediaSignal = season !== null || episode !== null || year !== null ||
    resolution !== null || codec !== null || subtitleLanguages.length > 0;
  const finalIsBatch = isBatch && !hasStructuredMediaSignal && !BATCH_STRICT_REGEX.test(withoutExt)
    ? false
    : isBatch;

  const parsed: ParsedReleaseTitle = {
    rawTitle: original,
    cleanTitle: cleanTitle,
    mediaKey: cleanTitle ? normalizeMediaKey(cleanTitle) : null,
    releaseGroup: releaseGroup,
    season: season,
    episode: episode,
    episodeLabel: null,
    isBatch: finalIsBatch,
    year: year,
    resolution: resolution,
    codec: codec,
    subtitleTag: subtitleTag,
    subtitleLanguages: subtitleLanguages,
  };
  parsed.episodeLabel = buildEpisodeLabel(parsed);
  return parsed;
}
