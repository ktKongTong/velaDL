import bytes from "bytes";

const IEC_UNIT_REGEX = /\b(KiB|MiB|GiB|TiB)\b/gi;
const IEC_TO_BINARY: Record<string, string> = { KIB: "KB", MIB: "MB", GIB: "GB", TIB: "TB" };

export function parseHumanSize(text: unknown): number {
  const raw = text === undefined || text === null ? "" : String(text).trim();
  if (raw === "") return 0;

  // `bytes` understands binary KB/MB/GB; map IEC names onto them first.
  const normalized = raw.replace(IEC_UNIT_REGEX, (unit) => IEC_TO_BINARY[unit.toUpperCase()] || unit);
  const parsed = bytes(normalized);
  return typeof parsed === "number" && Number.isFinite(parsed) && parsed > 0 ? Math.floor(parsed) : 0;
}

export function formatBytes(value: unknown): string {
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0) return "";
  return bytes(n, { unitSeparator: " " }) || "";
}
