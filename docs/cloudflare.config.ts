import { bindings, defineConfig } from "cf/config";

export default defineConfig({
  worker: {
    name: "veladl-docs",
    compatibilityDate: "2026-12-01",
    entrypoint: "./worker/index.mjs",
    assets: {
      notFoundHandling: "404-page",
      runWorkerFirst: ["/releases/latest", "/releases/*"],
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
