import vm from "node:vm";
import { describe, expect, it } from "vitest";
import { createMockBridge, createPluginContext, shimSource } from "../../_fixtures/runtime.ts";

describe("plugin runtime shim", () => {
  it("exposes web-standard APIs backed by __vela", async () => {
    const bridge = createMockBridge({
      "GET https://example.test/echo?q=a%20b": {
        status: 200,
        statusText: "OK",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ ok: true }),
      },
      "POST https://example.test/post": {
        status: 201,
        statusText: "Created",
        headers: { "content-type": "text/plain" },
        body: "created",
      },
      "GET https://example.test/missing": {
        status: 404,
        statusText: "Not Found",
        body: "nope",
      },
    });
    const ctx = createPluginContext(bridge);
    vm.runInContext(shimSource, ctx, { filename: "plugin_runtime/shim.js" });
    const result = await vm.runInContext(
      `(async () => {
        const getRes = await fetch("https://example.test/echo?q=" + encodeURIComponent("a b"));
        const getJson = await getRes.json();
        const postRes = await fetch("https://example.test/post", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ hello: "世界" })
        });
        const missing = await fetch("https://example.test/missing");
        const encoder = new TextEncoder();
        const decoder = new TextDecoder();
        const bytes = encoder.encode("你好, Vela");
        const roundTrip = decoder.decode(bytes);
        const params = new URLSearchParams("a=1&b=hello+world&a=2");
        const b64 = btoa("hello");
        const raw = atob(b64);
        return {
          getStatus: getRes.status,
          getOk: getRes.ok,
          getJson,
          postStatus: postRes.status,
          postText: await postRes.text(),
          missingOk: missing.ok,
          missingStatus: missing.status,
          byteLength: bytes.length,
          roundTrip,
          paramsA: params.getAll("a"),
          paramsB: params.get("b"),
          paramsString: params.toString(),
          b64,
          raw
        };
      })()`,
      ctx,
    );

    expect(result.getStatus).toBe(200);
    expect(result.getOk).toBe(true);
    expect(result.getJson.ok).toBe(true);
    expect(result.postStatus).toBe(201);
    expect(result.postText).toBe("created");
    expect(result.missingOk).toBe(false);
    expect(result.missingStatus).toBe(404);
    expect(result.byteLength).toBe(Buffer.byteLength("你好, Vela"));
    expect(result.roundTrip).toBe("你好, Vela");
    expect(result.paramsA).toEqual(["1", "2"]);
    expect(result.paramsB).toBe("hello world");
    expect(result.paramsString).toBe("a=1&b=hello+world&a=2");
    expect(result.b64).toBe("aGVsbG8=");
    expect(result.raw).toBe("hello");

    expect(bridge.calls[0].method).toBe("GET");
    expect(bridge.calls[0].url).toBe("https://example.test/echo?q=a%20b");
    expect(bridge.calls[1].method).toBe("POST");
    expect(bridge.calls[1].headers["content-type"]).toBe("application/json");
    expect(bridge.calls[1].body).toBe(JSON.stringify({ hello: "世界" }));
  });
});
