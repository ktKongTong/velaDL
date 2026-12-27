import { defineConfig } from "tsdown";

export default defineConfig({
  entry: { main: "src/main.ts" },
  outDir: "dist",
  format: "esm",
  platform: "neutral",
  target: "es2020",
  minify: true,
  dts: false,
  clean: true,
  fixedExtension: false,
  deps: { alwaysBundle: [/.*/], onlyBundle: false },
  inputOptions: { resolve: { mainFields: ["module", "main"] } },
  outputOptions: {
    entryFileNames: "main.js",
    codeSplitting: false,
  },
  copy: ["manifest.json", "icon.png"],
});
