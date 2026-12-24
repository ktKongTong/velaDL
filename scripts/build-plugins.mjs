import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";
import { build } from "tsdown";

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

function validatePlugins(plugins) {
  const manifests = new Map();
  for (const plugin of plugins) {
    const manifestRaw = fs.readFileSync(plugin.manifestPath, "utf8");
    const manifest = JSON.parse(manifestRaw);
    if (manifest.id !== plugin.id) {
      throw new Error(
        `Plugin directory '${plugin.id}' does not match manifest.id '${manifest.id}'`,
      );
    }
    manifests.set(plugin.id, manifestRaw);
  }
  return manifests;
}

function checkSyntax(code, filename) {
  try {
    execFileSync(process.execPath, ["--input-type=module", "--check"], {
      input: code,
      stdio: ["pipe", "inherit", "inherit"],
    });
  } catch (err) {
    throw new Error(`Syntax check failed for '${filename}'`);
  }
}

async function main() {
  const { outDir, checkOnly } = parseArgs(process.argv.slice(2));
  const plugins = discoverPlugins();
  if (plugins.length === 0) {
    throw new Error(`No plugins found in ${pluginsRoot}`);
  }
  const manifests = validatePlugins(plugins);

  if (!checkOnly) {
    fs.rmSync(outDir, { recursive: true, force: true });
    fs.mkdirSync(outDir, { recursive: true });
  }

  for (const plugin of plugins) {
    const pluginOutDir = checkOnly ? undefined : path.join(outDir, plugin.id);
    const result = await build({
      cwd: repoRoot,
      entry: { main: plugin.entryPath },
      outDir: pluginOutDir ?? path.join(outDir, plugin.id),
      format: "esm",
      platform: "neutral",
      target: "es2020",
      minify: true,
      clean: false,
      fixedExtension: false,
      deps: { alwaysBundle: [/.*/], onlyBundle: false },
      inputOptions: { resolve: { mainFields: ["module", "main"] } },
      outputOptions: {
        entryFileNames: "main.js",
        codeSplitting: false,
      },
      write: !checkOnly,
      logLevel: "silent",
    });

    const chunks = (result?.bundles ?? []).flatMap((bundle) => bundle.chunks ?? []);
    if (chunks.length !== 1 || chunks[0].fileName !== "main.js") {
      throw new Error(
        `Expected a single 'main.js' module for plugin '${plugin.id}', got: ${chunks.map((c) => c.fileName).join(", ")}`,
      );
    }

    if (checkOnly) {
      checkSyntax(chunks[0].code ?? "", `${plugin.id}/main.js`);
    } else {
      fs.writeFileSync(path.join(pluginOutDir, "manifest.json"), manifests.get(plugin.id), "utf8");
      // Bundle optional icon image file when referenced by manifest.icon (e.g. "icon.png") or present by convention.
      const manifestObj = JSON.parse(manifests.get(plugin.id));
      const iconCandidates = [];
      if (typeof manifestObj.icon === "string" && /\.(png|webp|jpe?g)$/i.test(manifestObj.icon)) {
        if (!manifestObj.icon.includes("..") && !manifestObj.icon.includes("/") && !manifestObj.icon.includes("\\")) {
          iconCandidates.push(manifestObj.icon);
        }
      }
      iconCandidates.push("icon.png", "icon.webp");
      for (const name of Array.from(new Set(iconCandidates))) {
        const src = path.join(plugin.dir, name);
        if (fs.existsSync(src) && fs.statSync(src).isFile()) {
          fs.copyFileSync(src, path.join(pluginOutDir, name));
          break;
        }
      }
    }
  }

  const label = checkOnly ? "Checked" : `Built -> ${outDir}`;
  console.log(`[plugins] ${label} (${plugins.length} plugins: ${plugins.map((p) => p.id).join(", ")})`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
