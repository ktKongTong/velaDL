import dayjs, { type Dayjs } from "dayjs";
import utc from "dayjs/plugin/utc.js";

dayjs.extend(utc);

// RSS/Atom dates: timezone-less ISO strings are interpreted in Asia/Shanghai
// (+08:00, no DST), matching the previous Kotlin parser.
const SHANGHAI_OFFSET = "+08:00";
const SHANGHAI_UTC_OFFSET_MINUTES = 480;
const ISO_WITH_ZONE_REGEX = /^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})$/i;
const ISO_LOCAL_DATETIME_REGEX = /^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?$/;
const ISO_LOCAL_DATE_REGEX = /^\d{4}-\d{2}-\d{2}$/;

export function parseRssDate(raw: unknown): number {
  const text = raw === undefined || raw === null ? "" : String(raw).trim();
  if (text === "") return 0;

  let parsed: Dayjs;
  if (ISO_WITH_ZONE_REGEX.test(text)) {
    parsed = dayjs(text);
  } else if (ISO_LOCAL_DATETIME_REGEX.test(text)) {
    parsed = dayjs(text.replace(" ", "T") + SHANGHAI_OFFSET);
  } else if (ISO_LOCAL_DATE_REGEX.test(text)) {
    parsed = dayjs(text + "T00:00:00" + SHANGHAI_OFFSET);
  } else {
    parsed = dayjs(text);
  }
  return parsed.isValid() ? parsed.valueOf() : 0;
}

export function formatRelativeDate(epochMs: unknown): string {
  const value = Number(epochMs);
  if (!Number.isFinite(value) || value <= 0) return "";

  const date = dayjs(value).utcOffset(SHANGHAI_UTC_OFFSET_MINUTES);
  const today = dayjs().utcOffset(SHANGHAI_UTC_OFFSET_MINUTES);
  const diffDays = today.startOf("day").diff(date.startOf("day"), "day");
  if (diffDays === 0) return "今天";
  if (diffDays === 1) return "昨天";
  if (diffDays === 2) return "前天";
  return date.year() === today.year() ? date.format("MM-DD") : date.format("YYYY-MM-DD");
}

const LANGUAGE_LABELS: Record<string, string> = { CHS: "简", CHT: "繁", JPN: "日", ENG: "英" };

export function formatLangLabels(csv: unknown): string {
  const raw = csv === undefined || csv === null ? "" : String(csv);
  const out: string[] = [];
  const tokens = raw.split(",");
  for (let i = 0; i < tokens.length; i++) {
    const code = tokens[i].trim();
    if (code === "") continue;
    out.push(Object.prototype.hasOwnProperty.call(LANGUAGE_LABELS, code) ? LANGUAGE_LABELS[code] : code);
  }
  return out.join(" ");
}
