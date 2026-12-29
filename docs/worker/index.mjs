const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, HEAD, OPTIONS",
  "Access-Control-Allow-Headers": "Range, If-None-Match, If-Modified-Since",
};

const RELEASES_PREFIX = "releases/";
const PLUGINS_PREFIX = "plugins/";
const LATEST_POINTER_KEY = "releases/latest.json";
const SHORT_CACHE_KEYS = new Set([
  LATEST_POINTER_KEY,
  "plugins/search.json",
  "plugins/dlengine.json",
]);

function inferContentType(key) {
  const lower = key.toLowerCase();
  if (lower.endsWith(".apk")) return "application/vnd.android.package-archive";
  if (lower.endsWith(".zip")) return "application/zip";
  if (lower.endsWith(".json")) return "application/json; charset=utf-8";
  if (lower.endsWith(".txt")) return "text/plain; charset=utf-8";
  if (lower.endsWith(".png")) return "image/png";
  if (lower.endsWith(".webp")) return "image/webp";
  if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
  if (lower.endsWith(".svg")) return "image/svg+xml";
  return "application/octet-stream";
}

function cacheControlFor(key) {
  const lower = key.toLowerCase();
  if (SHORT_CACHE_KEYS.has(lower)) return "public, max-age=60, s-maxage=60";
  if (lower.startsWith(RELEASES_PREFIX) && lower.endsWith(".apk")) {
    return "public, max-age=86400, s-maxage=604800";
  }
  if (lower.startsWith(PLUGINS_PREFIX) && (lower.endsWith(".zip") || lower.includes("/icons/"))) {
    return "public, max-age=86400, s-maxage=86400";
  }
  if (lower.endsWith(".txt") || lower.endsWith(".json")) return "public, max-age=300, s-maxage=300";
  return "public, max-age=3600, s-maxage=3600";
}

function parseObjectKey(pathname, prefix) {
  let decoded;
  try {
    decoded = decodeURIComponent(pathname);
  } catch {
    return null;
  }
  const key = decoded.replace(/^\/+/, "");
  if (!key.startsWith(prefix) || key === prefix) return null;
  if (key.includes("..") || key.includes("\\") || key.includes("\0")) return null;
  return key;
}

function etagMatches(headerValue, etag) {
  if (!headerValue || !etag) return false;
  const trimmed = headerValue.trim();
  if (trimmed === "*") return true;
  const normalizedTarget = etag.replace(/^W\//, "");
  return trimmed.split(",").some((candidate) => {
    const clean = candidate.trim().replace(/^W\//, "");
    return clean === normalizedTarget;
  });
}

function buildObjectHeaders(object, key) {
  const headers = new Headers(CORS_HEADERS);
  object.writeHttpMetadata(headers);
  if (!headers.get("Content-Type")) {
    headers.set("Content-Type", inferContentType(key));
  }
  if (object.httpEtag) {
    headers.set("ETag", object.httpEtag);
  }
  headers.set("Cache-Control", cacheControlFor(key));
  headers.set("Accept-Ranges", "bytes");
  headers.set("Content-Length", String(object.size));
  return headers;
}

function computeContentRange(range, totalSize) {
  if (!range || totalSize <= 0) return null;
  if ("offset" in range || "length" in range) {
    const start = range.offset ?? 0;
    const len = range.length ?? (totalSize - start);
    const end = Math.min(start + len - 1, totalSize - 1);
    return `bytes ${start}-${end}/${totalSize}`;
  }
  if ("suffix" in range) {
    const start = Math.max(0, totalSize - range.suffix);
    return `bytes ${start}-${totalSize - 1}/${totalSize}`;
  }
  return null;
}

async function handleR2ObjectRequest(request, env, ctx, url, prefix) {
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: CORS_HEADERS });
  }
  if (request.method !== "GET" && request.method !== "HEAD") {
    return new Response("Method Not Allowed", {
      status: 405,
      headers: { ...CORS_HEADERS, Allow: "GET, HEAD, OPTIONS" },
    });
  }

  const key = parseObjectKey(url.pathname, prefix);
  if (!key) {
    return new Response("Bad Request", {
      status: 400,
      headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
    });
  }
  if (!env.R2) {
    return new Response("R2 binding not configured", {
      status: 503,
      headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
    });
  }

  if (request.method === "HEAD") {
    const object = await env.R2.head(key);
    if (!object) {
      return new Response("Not Found", {
        status: 404,
        headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
      });
    }
    const headers = buildObjectHeaders(object, key);
    if (etagMatches(request.headers.get("If-None-Match"), object.httpEtag)) {
      return new Response(null, { status: 304, headers });
    }
    return new Response(null, { status: 200, headers });
  }

  const rangeHeader = request.headers.get("Range");
  if (rangeHeader) {
    const object = await env.R2.get(key, { range: request.headers });
    if (!object) {
      return new Response("Not Found", {
        status: 404,
        headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
      });
    }
    const headers = buildObjectHeaders(object, key);
    const contentRange = computeContentRange(object.range, object.size);
    if (contentRange) {
      headers.set("Content-Range", contentRange);
      if (object.range && "length" in object.range && object.range.length != null) {
        headers.set("Content-Length", String(object.range.length));
      } else if (object.range && "offset" in object.range && object.range.offset != null) {
        headers.set("Content-Length", String(object.size - object.range.offset));
      } else if (object.range && "suffix" in object.range && object.range.suffix != null) {
        headers.set("Content-Length", String(Math.min(object.range.suffix, object.size)));
      }
      return new Response(object.body, { status: 206, headers });
    }
    return new Response(object.body, { status: 200, headers });
  }

  const cache = caches.default;
  const cacheKey = new Request(url.toString(), { method: "GET" });
  const ifNoneMatch = request.headers.get("If-None-Match");

  const cached = await cache.match(cacheKey);
  if (cached) {
    if (etagMatches(ifNoneMatch, cached.headers.get("ETag"))) {
      return new Response(null, { status: 304, headers: cached.headers });
    }
    return cached;
  }

  const object = await env.R2.get(key);
  if (!object) {
    return new Response("Not Found", {
      status: 404,
      headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
    });
  }

  const headers = buildObjectHeaders(object, key);
  const response = new Response(object.body, { status: 200, headers });
  ctx.waitUntil(cache.put(cacheKey, response.clone()));

  if (etagMatches(ifNoneMatch, object.httpEtag)) {
    return new Response(null, { status: 304, headers });
  }
  return response;
}

async function loadLatestPointer(env, ctx, origin) {
  const cache = caches.default;
  const cacheKey = new Request(`${origin}/${LATEST_POINTER_KEY}`, { method: "GET" });
  let response = await cache.match(cacheKey);
  if (!response) {
    const object = await env.R2.get(LATEST_POINTER_KEY);
    if (!object) return null;
    const headers = buildObjectHeaders(object, LATEST_POINTER_KEY);
    response = new Response(object.body, { status: 200, headers });
    ctx.waitUntil(cache.put(cacheKey, response.clone()));
  }
  try {
    return await response.json();
  } catch {
    return null;
  }
}

async function handleLatestAlias(request, env, ctx, url) {
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: CORS_HEADERS });
  }
  if (request.method !== "GET" && request.method !== "HEAD") {
    return new Response("Method Not Allowed", {
      status: 405,
      headers: { ...CORS_HEADERS, Allow: "GET, HEAD, OPTIONS" },
    });
  }
  if (!env.R2) {
    return new Response("R2 binding not configured", {
      status: 503,
      headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
    });
  }

  const latest = await loadLatestPointer(env, ctx, url.origin);
  if (!latest || typeof latest.apkUrl !== "string" || !latest.apkUrl.startsWith("/releases/")) {
    return new Response("Latest release not found", {
      status: 404,
      headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
    });
  }

  const suffix = url.pathname.replace(/^\/releases\/latest\/?/, "");
  let targetPath = null;
  if (suffix === "" || suffix === "apk" || suffix.toLowerCase().endsWith(".apk")) {
    targetPath = latest.apkUrl;
  } else if (
    suffix === "sha256sums.txt" &&
    typeof latest.sha256sumsUrl === "string" &&
    latest.sha256sumsUrl.startsWith("/releases/")
  ) {
    targetPath = latest.sha256sumsUrl;
  } else if (suffix === "latest.json") {
    targetPath = `/${LATEST_POINTER_KEY}`;
  }

  if (!targetPath) {
    return new Response("Not Found", {
      status: 404,
      headers: { ...CORS_HEADERS, "Content-Type": "text/plain; charset=utf-8" },
    });
  }

  return new Response(null, {
    status: 302,
    headers: {
      ...CORS_HEADERS,
      Location: `${url.origin}${targetPath}`,
      "Cache-Control": "public, max-age=60, s-maxage=60",
    },
  });
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/releases/latest" || url.pathname.startsWith("/releases/latest/")) {
      return handleLatestAlias(request, env, ctx, url);
    }
    if (url.pathname.startsWith("/releases/")) {
      return handleR2ObjectRequest(request, env, ctx, url, RELEASES_PREFIX);
    }
    if (url.pathname.startsWith("/plugins/")) {
      return handleR2ObjectRequest(request, env, ctx, url, PLUGINS_PREFIX);
    }
    return env.ASSETS.fetch(request);
  },
};
