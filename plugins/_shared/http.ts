export async function fetchText(url: string, options?: RequestInit): Promise<string> {
  const res = await fetch(url, options);
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.text();
}

export function resolveEndpointUrl(
  rawBaseUrl: string | undefined | null,
  fallbackBaseUrl: string,
  endpointPath: string,
): string {
  const base = String(rawBaseUrl || fallbackBaseUrl || "").trim().replace(/\/+$/, "");
  return base ? base + endpointPath : "";
}
