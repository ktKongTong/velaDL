// TypeScript port of app/src/main/kotlin/dev/koft/veladl/domain/media/AdultReleaseCodeExtractor.kt.
// Keep both implementations in sync; plugins/_shared/test/shared.test.mjs mirrors
// the Kotlin extractAdultCode fixtures to detect drift.

const FC2_REGEX = /(?:^|[^A-Za-z0-9])FC2[\s\-_]?PPV[\s\-_]?(\d{4,8})(?![0-9])/i;
const UNCENSORED_DATE_CODE_REGEX = /(?:^|[^0-9])((?:0[1-9]|1[0-2])(?:0[1-9]|[12][0-9]|3[01])\d{2})[-_](\d{2,3})(?![0-9])/;
const STD_CODE_REGEX = /(?:^|[^A-Za-z])([A-Za-z]{2,6})-(\d{3,5})(?![0-9]|[pi](?![a-z]))/i;
const SHORT_CODE_REGEX = /(?:^|[^A-Za-z0-9])([A-Z]{3,6})-(\d{2})(?![0-9A-Za-z]|\.\d+(?![Kk](?![A-Za-z0-9])))/;
const MIXED_CODE_REGEX = /(?:^|[^A-Za-z0-9])([A-Za-z]\d{2})-(\d{3,5})(?![0-9]|[pi](?![a-z]))/i;
const TV_SEASON_OR_EP_PREFIX_REGEX = /^[se]\d{2}$/i;
const MAINSTREAM_BROADCAST_REGEX = /\b(?:hdtv|web-?dl|webrip|bluray|blu-ray|bdrip|remux|nf|amzn|hmax|dsnp|atvp|hulu|s\d{1,2}e\d{1,2})\b/i;
const EXPLICIT_ADULT_MARKER_REGEX = /\b(?:xxx|porns?|hentai|nsfw|jav|uncensored|leaked)\b|無碼|無修正/i;

const FALSE_CODE_PREFIXES = new Set<string>([
  // Media/container/codec/release terms
  "mp", "ep", "eps", "ch", "chp", "pt", "cd", "av", "ac", "he", "bd", "hd", "sd",
  "bit", "fps", "kbps", "vol", "ver", "part", "disc", "disk", "season", "episode",
  "rar", "zip", "hevc", "avc", "av1", "h26", "x26", "h264", "h265", "x264", "x265",
  "aac", "ddp", "dts", "flac", "mp3", "mp4", "mkv", "avi", "mov", "wav", "ogg", "opus",
  "web", "webrip", "webdl", "bluray", "bdrip", "hdrip", "dvdrip", "hdtv", "remux",
  "uhd", "fhd", "hdr", "xvid", "divx", "dual", "sub", "subs",
  // Language codes
  "eng", "chi", "jpn", "kor", "fra", "fre", "spa", "ger", "ita", "rus", "por",
  // Hardware/OS/software/network/standards
  "utf", "sha", "md", "win", "http", "https", "ftp", "ssh", "api", "sdk", "jdk", "jre",
  "net", "php", "sql", "xml", "html", "css", "json", "yaml", "usb", "tcp", "udp", "ssl",
  "tls", "aes", "rfc", "iso", "ieee", "cve", "astm", "ansi", "din", "jis", "bios", "uefi",
  "sata", "nvme", "ddr", "pcie", "hdmi", "vga", "dvi", "amd", "intel", "nvidia", "geforce",
  "radeon", "ryzen", "xbox", "gdkx", "playstation", "switch", "steam", "gog", "epic",
  "linux", "ubuntu", "debian", "kali", "wiiu", "dev", "kms", "beta", "alpha", "rc",
  // Common generic English labels that appear with years/numbers
  "euro", "fifa", "uefa", "live", "full", "free", "main", "spec", "test", "demo", "build",
  "track", "book", "page", "fig", "sec", "req", "bug", "issue", "task", "plan", "step",
  "mode", "type", "code", "item", "unit",
]);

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

function isYearLike(digits: string): boolean {
  if (digits.length !== 4) return false;
  const n = parseInt(digits, 10);
  return n >= 1900 && n <= 2099;
}

function isAllUppercase(label: string): boolean {
  return /[A-Z]/.test(label) && !/[a-z]/.test(label);
}

export function extractAdultCode(rawTitle: unknown): string | null {
  const title = rawTitle === undefined || rawTitle === null ? "" : String(rawTitle);
  if (title.trim() === "") return null;

  const fc2 = FC2_REGEX.exec(title);
  if (fc2) return "FC2-PPV-" + fc2[1];

  const dateCode = UNCENSORED_DATE_CODE_REGEX.exec(title);
  if (dateCode) return dateCode[1] + "-" + dateCode[2];

  const allowUppercaseYearBypass =
    !MAINSTREAM_BROADCAST_REGEX.test(title) || EXPLICIT_ADULT_MARKER_REGEX.test(title);

  for (const m of findAll(STD_CODE_REGEX, title)) {
    const label = m[1];
    const digits = m[2];
    if (FALSE_CODE_PREFIXES.has(label.toLowerCase())) continue;
    if (isYearLike(digits) && !(allowUppercaseYearBypass && label.length >= 4 && isAllUppercase(label))) {
      continue;
    }
    return label.toUpperCase() + "-" + digits;
  }
  for (const m of findAll(SHORT_CODE_REGEX, title)) {
    const label = m[1];
    if (FALSE_CODE_PREFIXES.has(label.toLowerCase())) continue;
    return label + "-" + m[2];
  }
  for (const m of findAll(MIXED_CODE_REGEX, title)) {
    const label = m[1];
    const digits = m[2];
    if (TV_SEASON_OR_EP_PREFIX_REGEX.test(label)) continue;
    if (FALSE_CODE_PREFIXES.has(label.toLowerCase())) continue;
    if (isYearLike(digits)) continue;
    return label.toUpperCase() + "-" + digits;
  }
  return null;
}
