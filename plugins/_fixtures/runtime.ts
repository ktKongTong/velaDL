import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const fixturesDir = path.dirname(fileURLToPath(import.meta.url));
export const pluginsRoot = path.resolve(fixturesDir, "..");
export const repoRoot = path.resolve(pluginsRoot, "..");
export const SHIM_MODULE = "__vela_runtime__/shim.js";

const shimPath = path.join(
  repoRoot,
  "app",
  "src",
  "main",
  "resources",
  "plugin_runtime",
  "shim.js",
);

export const shimSource = fs.readFileSync(shimPath, "utf8");

export interface MockHttpCall {
  url: string;
  method: string;
  headers: Record<string, string>;
  body: string | null;
}

export interface MockHttpResponse {
  status?: number;
  statusText?: string;
  headers?: Record<string, string>;
  body?: string;
}

export type MockResponseEntry = string | Error | MockHttpResponse;

export interface MockBridge {
  calls: MockHttpCall[];
  __resolve(): void;
  __reject(): void;
  log(): void;
  http(requestJson: string): Promise<string>;
}

export function createMockBridge(
  responses: Record<string, MockResponseEntry> = {},
): MockBridge {
  const calls: MockHttpCall[] = [];
  return {
    calls,
    __resolve() {},
    __reject() {},
    log() {},
    async http(requestJson: string): Promise<string> {
      const request = JSON.parse(requestJson) as MockHttpCall;
      calls.push(request);
      const key = `${request.method} ${request.url}`;
      const response = responses[key] ?? responses[request.url];
      if (response === undefined) {
        throw new Error(`Unexpected ${request.method}: ${request.url}`);
      }
      if (response instanceof Error) throw response;
      if (typeof response === "object" && response !== null) {
        return JSON.stringify({
          status: response.status ?? 200,
          statusText: response.statusText ?? "OK",
          headers: response.headers ?? {},
          body: response.body ?? "",
        });
      }
      return JSON.stringify({
        status: 200,
        statusText: "OK",
        headers: {},
        body: String(response),
      });
    },
  };
}

export function createPluginContext(mockBridge: MockBridge): vm.Context {
  return vm.createContext({ __vela: mockBridge });
}

export function resolvePluginBundleDir(pluginId: string): string {
  const overrideDir = process.env.VELA_PLUGINS_DIR;
  return overrideDir
    ? path.join(path.resolve(overrideDir), pluginId)
    : path.join(pluginsRoot, pluginId, "dist");
}

export function readPluginBundleSource(pluginId: string): string {
  return fs.readFileSync(path.join(resolvePluginBundleDir(pluginId), "main.js"), "utf8");
}

export async function loadPluginBundle<
  TNamespace extends object = Record<string, unknown>,
>(pluginId: string, mockBridge: MockBridge = createMockBridge({})): Promise<TNamespace> {
  const ctx = createPluginContext(mockBridge);
  const modules = new Map<string, vm.SourceTextModule>();

  const loadModule = async (name: string, code: string): Promise<vm.SourceTextModule> => {
    const existing = modules.get(name);
    if (existing) return existing;
    const mod = new vm.SourceTextModule(code, { context: ctx, identifier: name });
    modules.set(name, mod);
    await mod.link((specifier: string) => {
      if (specifier !== SHIM_MODULE) {
        throw new Error(`Unexpected import '${specifier}' in plugin '${pluginId}'`);
      }
      return loadModule(SHIM_MODULE, shimSource);
    });
    return mod;
  };

  const shimModule = await loadModule(SHIM_MODULE, shimSource);
  await shimModule.evaluate();

  const code = readPluginBundleSource(pluginId);
  const entry = await loadModule(`${pluginId}/main.js`, code);
  await entry.evaluate();
  return entry.namespace as TNamespace;
}
