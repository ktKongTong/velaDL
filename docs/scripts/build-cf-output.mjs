import { cp, mkdir, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const docsRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const outRoot = path.join(docsRoot, ".cloudflare", "output", "v1");
const workerOutDir = path.join(outRoot, "workers", "default");
const assetsOutDir = path.join(workerOutDir, "assets");
const bundleOutDir = path.join(workerOutDir, "bundle");

const distDir = path.join(docsRoot, "dist");
const workerEntry = path.join(docsRoot, "worker", "index.mjs");
const r2Bucket = process.env.R2_BUCKET?.trim() || "";

if (!r2Bucket && process.env.ALLOW_MISSING_R2_BUCKET !== "1") {
  console.error("Missing R2_BUCKET environment variable for Cloudflare Worker R2 binding.");
  process.exit(1);
}

await rm(outRoot, { recursive: true, force: true });
await mkdir(assetsOutDir, { recursive: true });
await mkdir(bundleOutDir, { recursive: true });

await cp(distDir, assetsOutDir, { recursive: true, dereference: true });
await cp(workerEntry, path.join(bundleOutDir, "index.mjs"));

const rootConfig = {
  producer: { name: "vela-docs", version: "1.0.0" },
  buildContext: { isPreview: false },
};

const workerConfig = {
  name: "veladl-docs",
  compatibilityDate: "2026-12-01",
  observability: {
    enabled: true,
    logs: { enabled: true },
    traces: { enabled: true, headSamplingRate: 0.05 },
    issues: { enabled: true },
  },
  assets: {
    notFoundHandling: "404-page",
    runWorkerFirst: ["/releases/*", "/plugins/*"],
  },
  env: {
    ASSETS: { type: "assets" },
    R2: {
      type: "r2",
      ...(r2Bucket ? { name: r2Bucket } : {}),
    },
  },
  domains: ["veladl.koft.dev"],
  manifest: {
    type: "complete",
    mainModule: "index.mjs",
    modules: {
      "index.mjs": { type: "esm" },
    },
  },
};

await writeFile(path.join(outRoot, "config.json"), JSON.stringify(rootConfig, null, 2) + "\n");
await writeFile(path.join(workerOutDir, "worker.config.json"), JSON.stringify(workerConfig, null, 2) + "\n");
console.log(`Prepared Cloudflare Build Output v1 at ${outRoot}`);
