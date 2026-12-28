const BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
const HEX_DIGITS = "0123456789abcdef";

function base32ToHex(input: string): string | null {
  const clean = input.toUpperCase().replace(/=+$/, "");
  if (clean.length !== 32) return null;

  let bits = 0;
  let value = 0;
  let hex = "";
  for (let i = 0; i < clean.length; i++) {
    const idx = BASE32_ALPHABET.indexOf(clean[i]);
    if (idx < 0) return null;
    value = (value << 5) | idx;
    bits += 5;
    if (bits >= 8) {
      bits -= 8;
      const byte = (value >>> bits) & 0xff;
      hex += HEX_DIGITS[byte >>> 4] + HEX_DIGITS[byte & 0x0f];
    }
  }
  return hex.length === 40 ? hex : null;
}

function encodeMagnetParam(value: string): string {
  return encodeURIComponent(value)
    .replace(/[!'()*]/g, (ch) => "%" + ch.charCodeAt(0).toString(16).toUpperCase())
    .replace(/%20/g, "+");
}

export function extractInfoHash(magnetUri: unknown): string | null {
  const raw = magnetUri === undefined || magnetUri === null ? "" : String(magnetUri);
  const qIndex = raw.indexOf("?");
  if (raw.toLowerCase().indexOf("magnet:") < 0 || qIndex < 0) return null;

  const parts = raw.slice(qIndex + 1).split("&");
  for (let i = 0; i < parts.length; i++) {
    const part = parts[i];
    const eqIndex = part.indexOf("=");
    if (eqIndex < 0) continue;
    const key = part.slice(0, eqIndex).toLowerCase();
    if (key !== "xt") continue;

    let value = part.slice(eqIndex + 1);
    try {
      value = decodeURIComponent(value);
    } catch {
      // Keep raw value when percent-decoding fails
    }
    const lower = value.toLowerCase();
    if (!lower.startsWith("urn:btih:")) continue;
    const hashPart = lower.slice(9).trim();
    if (/^[0-9a-f]{40}$/.test(hashPart)) return hashPart;
    if (/^[a-z2-7]{32}=*$/.test(hashPart)) {
      const decoded = base32ToHex(hashPart);
      if (decoded) return decoded;
    }
  }
  return null;
}

export function buildMagnetUri(infoHash: unknown, displayName?: unknown): string {
  const hash = (infoHash === undefined || infoHash === null ? "" : String(infoHash)).trim().toLowerCase();
  const name = (displayName === undefined || displayName === null ? "" : String(displayName)).trim();
  const base = `magnet:?xt=urn:btih:${hash}`;
  return name !== "" ? `${base}&dn=${encodeMagnetParam(name)}` : base;
}
