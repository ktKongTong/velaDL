import { defineConfig } from "cf/config";

export default defineConfig({
  worker: {
    name: "veladl-docs",
    compatibilityDate: "2026-12-01",
    assets: {
      notFoundHandling: "404-page",
    },
    domains: ["veladl.koft.dev"],
  },
});
