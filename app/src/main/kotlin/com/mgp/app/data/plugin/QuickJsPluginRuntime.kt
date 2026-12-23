package com.mgp.app.data.plugin

import android.util.Log
import com.dokar.quickjs.ModuleContent
import com.dokar.quickjs.ModuleImportType
import com.dokar.quickjs.ModuleLoader
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.define
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.plugin.PluginDetailModel
import com.mgp.app.domain.plugin.PluginSearchItem
import com.mgp.app.domain.plugin.PluginSearchPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Sandboxed QuickJS runtime for JSON+JS declarative search plugins.
 *
 * Security & reliability guardrails:
 * - No filesystem, clipboard, Intent, Context, or reflection access.
 * - The runtime shim ([SHIM_SOURCE]) is loaded as an ES module and exposes
 *   web-standard APIs such as `fetch`, `console`, `TextEncoder`, `TextDecoder`,
 *   `URLSearchParams`, `atob`, and `btoa`.
 * - Plugins are evaluated as single ES module files through a per-call [ModuleLoader].
 * - `fetch` validates `http/https`, blocks SSRF (loopback/private/link-local hosts),
 *   enforces per-plugin allowed hosts (plus the user-configured `source.baseUrl` host),
 *   caps response size at [MAX_RESPONSE_BYTES], and propagates coroutine cancellation.
 * - Every call runs in an isolated [QuickJs] instance with strict memory, stack, and
 *   evaluation timeout limits to prevent cross-call state leaks or runaway scripts.
 */
class QuickJsPluginRuntime(
    private val httpClient: OkHttpClient,
    private val json: Json,
) {
    private val pluginHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    private val shimSource: String by lazy { loadShimSource() }

    private val detailCacheMutex = Mutex()
    private val detailCache = object : LinkedHashMap<String, PluginDetailModel>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PluginDetailModel>?): Boolean =
            size > MAX_DETAIL_CACHE_ENTRIES
    }

    suspend fun search(
        plugin: LoadedPlugin,
        source: SearchSource,
        query: String,
        cursor: String? = null,
        filters: Map<String, JsonElement> = emptyMap(),
        sortId: String = "default",
    ): PluginSearchPage {
        val requestJson = buildJsonObject {
            put("query", query)
            if (cursor != null) put("cursor", cursor) else put("cursor", kotlinx.serialization.json.JsonNull)
            put("sortId", sortId)
            put("filters", JsonObject(filters))
            put("source", sourceToJson(source))
        }.toString()

        val raw = invokeEntryFunction(
            plugin = plugin,
            source = source,
            functionName = "search",
            requestJson = requestJson,
        )
        return json.decodeFromString(PluginSearchPage.serializer(), raw)
    }

    suspend fun loadDetail(
        plugin: LoadedPlugin,
        source: SearchSource,
        item: PluginSearchItem,
        forceRefresh: Boolean = false,
    ): PluginDetailModel {
        val cacheKey = buildDetailCacheKey(plugin.id, source, item.id)
        if (!forceRefresh) {
            detailCacheMutex.withLock { detailCache[cacheKey] }?.let { return it }
        }

        val requestJson = buildJsonObject {
            put("source", sourceToJson(source))
            put("item", json.encodeToJsonElement(PluginSearchItem.serializer(), item))
        }.toString()

        val raw = invokeEntryFunction(
            plugin = plugin,
            source = source,
            functionName = "loadDetail",
            requestJson = requestJson,
        )
        val detail = json.decodeFromString(PluginDetailModel.serializer(), raw)
        detailCacheMutex.withLock {
            detailCache[cacheKey] = detail
        }
        return detail
    }

    suspend fun clearDetailCache() {
        detailCacheMutex.withLock { detailCache.clear() }
    }

    private suspend fun invokeEntryFunction(
        plugin: LoadedPlugin,
        source: SearchSource,
        functionName: String,
        requestJson: String,
    ): String {
        val allowedHosts = buildAllowedHosts(plugin, source)
        val moduleLoader = createModuleLoader(plugin)
        val qjs = QuickJs.create(Dispatchers.Default, moduleLoader)
        var resolvedJson: String? = null
        var scriptError: String? = null
        return try {
            qjs.memoryLimit = MAX_MEMORY_BYTES
            qjs.maxStackSize = MAX_STACK_BYTES
            qjs.evaluationTimeoutMillis = EVAL_TIMEOUT_MS
            installRuntimeBridge(
                qjs = qjs,
                pluginId = plugin.id,
                allowedHosts = allowedHosts,
                onResolve = { resolvedJson = it },
                onReject = { scriptError = it },
            )

            val escapedReq = json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(requestJson))
            val entryName = "${plugin.id}/main.js"
            val runner = buildString {
                append("import \"${SHIM_MODULE}\";\n")
                append("import { $functionName as __mgpEntryFunction } from \"$entryName\";\n")
                append("try {\n")
                append("  if (typeof __mgpEntryFunction !== 'function') {\n")
                append("    throw new Error(\"Plugin '${plugin.id}' does not export $functionName()\");\n")
                append("  }\n")
                append("  const __req = JSON.parse($escapedReq);\n")
                append("  const __res = await __mgpEntryFunction(__req);\n")
                append("  __mgp.__resolve(JSON.stringify(__res ?? {}));\n")
                append("} catch (__err) {\n")
                append("  __mgp.__reject(String((__err && __err.message) ? __err.message : __err));\n")
                append("}\n")
            }

            withTimeout(CALL_TIMEOUT_MS) {
                qjs.evaluate<Any?>(runner, "${plugin.id}.bootstrap.mjs", true)
            }
            scriptError?.let { throw IllegalStateException(it) }
            resolvedJson ?: throw IllegalStateException("插件 ${plugin.manifest.name} 未返回结果")
        } catch (ce: CancellationException) {
            qjs.interruptEvaluation()
            throw ce
        } catch (ie: QuickJsInterruptedException) {
            throw IllegalStateException("插件 ${plugin.manifest.name} 执行超时", ie)
        } catch (qe: QuickJsException) {
            throw IllegalStateException(qe.message ?: "插件 ${plugin.manifest.name} 执行失败", qe)
        } finally {
            qjs.close()
        }
    }

    private fun createModuleLoader(plugin: LoadedPlugin): ModuleLoader {
        val entryName = "${plugin.id}/main.js"
        val sources = mapOf(
            SHIM_MODULE to shimSource,
            entryName to plugin.scriptSource,
        )
        return ModuleLoader { name, type ->
            if (type != ModuleImportType.Js) return@ModuleLoader null
            sources[name]?.let { ModuleContent.Source(it) }
        }
    }

    private fun installRuntimeBridge(
        qjs: QuickJs,
        pluginId: String,
        allowedHosts: Set<String>,
        onResolve: (String) -> Unit,
        onReject: (String) -> Unit,
    ) {
        qjs.define("__mgp") {
            function("__resolve") { args ->
                onResolve(args.getOrNull(0)?.toString() ?: "{}")
            }
            function("__reject") { args ->
                onReject(args.getOrNull(0)?.toString() ?: "未知插件错误")
            }
            function("log") { args ->
                val level = args.getOrNull(0)?.toString().orEmpty()
                val msg = args.getOrNull(1)?.toString().orEmpty()
                when (level.lowercase(Locale.ROOT)) {
                    "error", "e" -> Log.e("Plugin:$pluginId", msg)
                    "warn", "w" -> Log.w("Plugin:$pluginId", msg)
                    else -> Log.d("Plugin:$pluginId", msg)
                }
            }
            asyncFunction("http") { args ->
                executePluginFetch(
                    requestJson = args.getOrNull(0)?.toString().orEmpty(),
                    allowedHosts = allowedHosts,
                )
            }
        }
    }

    private suspend fun executePluginFetch(
        requestJson: String,
        allowedHosts: Set<String>,
    ): String {
        val request = runCatching { json.parseToJsonElement(requestJson) as? JsonObject }.getOrNull()
            ?: throw IllegalArgumentException("无效的 fetch 请求")
        val url = request.stringField("url").trim()
        val method = request.stringField("method").trim().ifEmpty { "GET" }.uppercase(Locale.ROOT)
        val body = request.nullableStringField("body")
        val headers = (request["headers"] as? JsonObject)?.let { parseHeadersObject(it) }.orEmpty()

        validatePluginUrl(url, allowedHosts)
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && !k.equals("Host", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        when (method) {
            "GET" -> reqBuilder.get()
            "POST" -> {
                val contentType = headers.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value
                    ?: "application/json; charset=utf-8"
                val mediaType = runCatching { contentType.toMediaType() }
                    .getOrElse { "application/json; charset=utf-8".toMediaType() }
                reqBuilder.post((body ?: "").toRequestBody(mediaType))
            }
            else -> throw IllegalArgumentException("不支持的请求方法: $method")
        }

        return suspendCancellableCoroutine { cont ->
            val call = pluginHttpClient.newCall(reqBuilder.build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val len = res.body.contentLength()
                        if (len > MAX_RESPONSE_BYTES) {
                            if (cont.isActive) {
                                cont.resumeWithException(IllegalStateException("响应体积超出上限"))
                            }
                            return
                        }
                        try {
                            val bytes = res.body.bytes()
                            if (bytes.size > MAX_RESPONSE_BYTES) {
                                if (cont.isActive) {
                                    cont.resumeWithException(IllegalStateException("响应体积超出上限"))
                                }
                                return
                            }
                            val responseHeaders = buildJsonObject {
                                res.headers.toMultimap().forEach { (name, values) ->
                                    put(name.lowercase(Locale.ROOT), values.joinToString(", "))
                                }
                            }
                            val payload = buildJsonObject {
                                put("status", res.code)
                                put("statusText", res.message)
                                put("headers", responseHeaders)
                                put("body", String(bytes, StandardCharsets.UTF_8))
                            }.toString()
                            if (cont.isActive) cont.resume(payload)
                        } catch (io: IOException) {
                            if (cont.isActive) cont.resumeWithException(io)
                        }
                    }
                }
            })
        }
    }

    private fun JsonObject.stringField(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.nullableStringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun parseHeadersObject(obj: JsonObject): Map<String, String> = buildMap {
        obj.forEach { (k, v) ->
            val valStr = (v as? JsonPrimitive)?.contentOrNull
            if (k.isNotBlank() && valStr != null) put(k, valStr)
        }
    }

    private fun sourceToJson(source: SearchSource): JsonObject = buildJsonObject {
        put("id", source.id)
        put("name", source.name)
        put("baseUrl", source.baseUrl)
        put("apiKey", source.apiKey)
        put(
            "config",
            buildJsonObject {
                source.config.forEach { (k, v) -> put(k, v) }
            },
        )
    }

    companion object {
        private const val MAX_MEMORY_BYTES = 24L * 1024 * 1024
        private const val MAX_STACK_BYTES = 1024L * 1024
        private const val EVAL_TIMEOUT_MS = 18_000L
        private const val CALL_TIMEOUT_MS = 22_000L
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        private const val MAX_DETAIL_CACHE_ENTRIES = 32
        private const val DEFAULT_USER_AGENT = "mgp/1.0 (Android)"
        private const val SHIM_RESOURCE = "/plugin_runtime/shim.js"
        internal const val SHIM_MODULE = "__mgp_runtime__/shim.js"

        internal fun loadShimSource(): String =
            QuickJsPluginRuntime::class.java.getResourceAsStream(SHIM_RESOURCE)
                ?.bufferedReader(StandardCharsets.UTF_8)
                ?.use { it.readText() }
                ?: error("Missing plugin runtime shim resource: $SHIM_RESOURCE")

        internal fun buildDetailCacheKey(pluginId: String, source: SearchSource, itemId: String): String =
            "$pluginId|${source.id}|${source.baseUrl.trim().trimEnd('/')}|$itemId"

        internal fun buildAllowedHosts(plugin: LoadedPlugin, source: SearchSource): Set<String> = buildSet {
            plugin.manifest.allowedHosts.forEach { raw ->
                val clean = raw.trim().lowercase()
                if (clean.isNotEmpty()) add(clean)
            }
            extractHost(source.baseUrl)?.let(::add)
            extractHost(plugin.manifest.defaultBaseUrl)?.let(::add)
        }

        internal fun extractHost(url: String): String? = runCatching {
            URI(url.trim()).host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        }.getOrNull()

        internal fun validatePluginUrl(url: String, allowedHosts: Set<String>) {
            val uri = runCatching { URI(url.trim()) }.getOrNull()
                ?: throw IllegalArgumentException("无效的请求地址")
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme != "http" && scheme != "https") {
                throw IllegalArgumentException("仅允许 http/https 请求")
            }
            val host = uri.host?.trim()?.lowercase().orEmpty()
            if (host.isEmpty()) {
                throw IllegalArgumentException("请求缺少主机名")
            }
            if (isBlockedSsrfHost(host)) {
                throw IllegalArgumentException("已拦截内网或回环地址请求")
            }
            if (allowedHosts.isNotEmpty()) {
                val allowed = allowedHosts.any { pattern ->
                    if (pattern.startsWith("*.")) {
                        val suffix = pattern.removePrefix("*.")
                        host == suffix || host.endsWith(".$suffix")
                    } else {
                        host == pattern
                    }
                }
                if (!allowed) {
                    throw IllegalArgumentException("域名未在插件白名单中: $host")
                }
            }
        }

        internal fun isBlockedSsrfHost(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local") || host == "::1" || host == "[::1]") {
                return true
            }
            // Only parse IP literals to avoid blocking on DNS lookup in validation.
            val isIpv4Literal = host.matches(Regex("""^\d{1,3}(\.\d{1,3}){3}$"""))
            val isIpv6Literal = host.contains(':')
            if (!isIpv4Literal && !isIpv6Literal) return false
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return true
            return addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isAnyLocalAddress ||
                addr.isMulticastAddress
        }
    }
}
