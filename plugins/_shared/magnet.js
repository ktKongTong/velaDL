import { decode, encode } from "magnet-uri";

export function extractInfoHash(magnetUri) {
  const raw = magnetUri === undefined || magnetUri === null ? "" : String(magnetUri);
  if (raw.toLowerCase().indexOf("magnet:") < 0) return null;

  const parsed = decode(raw);
  const hash = parsed && parsed.infoHash;
  if (typeof hash !== "string" || !/^[0-9a-f]{40}$/.test(hash)) return null;
  return hash;
}

export function buildMagnetUri(infoHash, displayName) {
  const hash = (infoHash === undefined || infoHash === null ? "" : String(infoHash)).trim().toLowerCase();
  const name = (displayName === undefined || displayName === null ? "" : String(displayName)).trim();
  const options = { infoHash: hash };
  if (name !== "") options.name = name;
  return encode(options);
}
