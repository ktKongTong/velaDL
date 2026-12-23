import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";
import esbuild from "esbuild";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const pluginsRoot = path.join(repoRoot, "plugins");

function parseArgs(argv) {
  let outDir = path.join(repoRoot, "dist", "plugins");
  let checkOnly = false;
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--out" && argv[i + 1]) {
      outDir = path.resolve(argv[++i]);
    } else if (arg === "--check") {
      checkOnly = true;
    } else {
      throw new Error(`Unknown argument: ${arg}`);
    }
  }
  return { outDir, checkOnly };
}

function discoverPlugins() {
  if (!fs.existsSync(pluginsRoot)) return [];
  return fs
    .readdirSync(pluginsRoot, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && !entry.name.startsWith("_"))
    .map((entry) => {
      const dir = path.join(pluginsRoot, entry.name);
      const manifestPath = path.join(dir, "manifest.json");
      const entryPath = path.join(dir, "src", "main.js");
      if (!fs.existsSync(manifestPath) || !fs.existsSync(entryPath)) return null;
      return { id: entry.name, dir, manifestPath, entryPath };
    })
    .filter(Boolean)
    .sort((a, b) => a.id.localeCompare(b.id));
}

async function main() {
  const { outDir, checkOnly } = parseArgs(process.argv.slice(2));
  const plugins = discoverPlugins();
  if (plugins.length === 0) {
    throw new Error(`No plugins found in ${pluginsRoot}`);
  }

  if (!checkOnly) {
    fs.rmSync(outDir, { recursive: true, force: true });
    fs.mkdirSync(outDir, { recursive: true });
  }

  for (const plugin of plugins) {
    const manifestRaw = fs.readFileSync(plugin.manifestPath, "utf8");
    const manifest = JSON.parse(manifestRaw);
    if (manifest.id !== plugin.id) {
      throw new Error(
        `Plugin directory '${plugin.id}' does not match manifest.id '${manifest.id}'`,
      );
    }

    const pluginOutDir = path.join(outDir, plugin.id);
    const outFile = path.join(pluginOutDir, "main.js");

    const result = await esbuild.build({
      entryPoints: [plugin.entryPath],
      bundle: true,
      platform: "neutral",
      format: "iife",
      globalName: "__plugin",
      target: ["es2020"],
      minify: false,
      charset: "utf8",
      footer: {
        js: "var search = __plugin.search;\nvar loadDetail = __plugin.loadDetail;",
      },
      write: !checkOnly,
      outfile: checkOnly ? undefined : outFile,
      logLevel: "silent",
    });

    if (result.errors.length > 0) {
      throw new Error(`Build failed for plugin '${plugin.id}'`);
    }

    if (!checkOnly) {
      fs.mkdirSync(pluginOutDir, { recursive: true });
      fs.writeFileSync(path.join(pluginOutDir, "manifest.json"), manifestRaw, "utf8");
      execFileSync(process.execPath, ["--check", outFile], { stdio: "inherit" });
    }
  }

  const label = checkOnly ? "Checked" : `Built -> ${outDir}`;
  console.log(`[plugins] ${label} (${plugins.length} plugins: ${plugins.map((p) => p.id).join(", ")})`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
