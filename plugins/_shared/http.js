export async function fetchText(url, options) {
  const res = await fetch(url, options);
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.text();
}

export function resolveEndpointUrl(rawBaseUrl, fallbackBaseUrl, endpointPath) {
  const base = String(rawBaseUrl || fallbackBaseUrl || "").trim().replace(/\/+$/, "");
  return base ? base + endpointPath : "";
}
