import { bindings, defineConfig } from "cf/config";

export default defineConfig({
  worker: {
    name: "veladl-docs",
    compatibilityDate: "2026-12-01",
    entrypoint: "./worker/index.mjs",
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
      ASSETS: bindings.assets(),
      R2: bindings.r2({
        ...(process.env.R2_BUCKET ? { name: process.env.R2_BUCKET } : {}),
      }),
    },
    domains: ["veladl.koft.dev"],
  },
});
