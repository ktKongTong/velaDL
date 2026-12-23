package com.mgp.app.data.plugin

import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.define
import com.mgp.app.data.remote.buildMagnetUri
import com.mgp.app.data.remote.extractInfoHash
import com.mgp.app.data.remote.parseHumanSize
import com.mgp.app.data.remote.parseRssPubDateEpochMs
import com.mgp.app.data.remote.parseXmlToJson
import com.mgp.app.domain.media.AdultReleaseCodeExtractor
import com.mgp.app.domain.media.ReleaseTitleParser
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SubtitleLanguage
import com.mgp.app.domain.model.formatBytes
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
import kotlinx.serialization.json.buildJsonArray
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
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Sandboxed QuickJS runtime for JSON+JS declarative search plugins.
 *
 * Security & reliability guardrails:
 * - No filesystem, clipboard, Intent, Context, or reflection access.
 * - HTTP bridge validates `http/https`, blocks SSRF (loopback/private/link-local hosts),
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
        val qjs = QuickJs.create(Dispatchers.Default)
        var resolvedJson: String? = null
        var scriptError: String? = null
        return try {
            qjs.memoryLimit = MAX_MEMORY_BYTES
            qjs.maxStackSize = MAX_STACK_BYTES
            qjs.evaluationTimeoutMillis = EVAL_TIMEOUT_MS
            installHostBridge(
                qjs = qjs,
                pluginId = plugin.id,
                allowedHosts = allowedHosts,
                onResolve = { resolvedJson = it },
                onReject = { scriptError = it },
            )

            val escapedReq = json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(requestJson))
            val runner = """
                ${plugin.scriptSource}
                ;
                (async () => {
                    try {
                        if (typeof $functionName !== "function") {
                            throw new Error("Plugin '${plugin.id}' does not export $functionName()");
                        }
                        const __req = JSON.parse($escapedReq);
                        const __res = await $functionName(__req);
                        host.__resolve(JSON.stringify(__res ?? {}));
                    } catch (__err) {
                        host.__reject(String((__err && __err.message) ? __err.message : __err));
                    }
                })();
            """.trimIndent()

            withTimeout(CALL_TIMEOUT_MS) {
                qjs.evaluate<Any?>(runner, "${plugin.id}.js", false)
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

    private fun installHostBridge(
        qjs: QuickJs,
        pluginId: String,
        allowedHosts: Set<String>,
        onResolve: (String) -> Unit,
        onReject: (String) -> Unit,
    ) {
        qjs.define("host") {
            function("__resolve") { args ->
                onResolve(args.getOrNull(0)?.toString() ?: "{}")
            }
            function("__reject") { args ->
                onReject(args.getOrNull(0)?.toString() ?: "未知插件错误")
            }
            function("log") { args ->
                val level = args.getOrNull(0)?.toString().orEmpty()
                val msg = args.getOrNull(1)?.toString().orEmpty()
                when (level.lowercase()) {
                    "error", "e" -> Log.e("Plugin:$pluginId", msg)
                    "warn", "w" -> Log.w("Plugin:$pluginId", msg)
                    else -> Log.d("Plugin:$pluginId", msg)
                }
            }

            define("http") {
                asyncFunction("get") { args ->
                    val url = args.getOrNull(0)?.toString().orEmpty()
                    val headers = parseHeadersArg(args.getOrNull(1)?.toString())
                    executePluginHttp(
                        url = url,
                        method = "GET",
                        body = null,
                        headers = headers,
                        allowedHosts = allowedHosts,
                    )
                }
                asyncFunction("post") { args ->
                    val url = args.getOrNull(0)?.toString().orEmpty()
                    val body = args.getOrNull(1)?.toString().orEmpty()
                    val headers = parseHeadersArg(args.getOrNull(2)?.toString())
                    executePluginHttp(
                        url = url,
                        method = "POST",
                        body = body,
                        headers = headers,
                        allowedHosts = allowedHosts,
                    )
                }
            }

            define("xml") {
                // Schema-agnostic XML-to-JSON tree parser: { tag, attrs, text, children }.
                function("parse") { args ->
                    val xml = args.getOrNull(0)?.toString().orEmpty()
                    parseXmlToJson(xml).toString()
                }
            }

            define("media") {
                // Exposes the default host ReleaseTitleParser; plugins may skip it and parse titles in JS.
                function("parseTitle") { args ->
                    val title = args.getOrNull(0)?.toString().orEmpty()
                    val p = ReleaseTitleParser.parse(title)
                    buildJsonObject {
                        p.cleanTitle?.let { put("cleanTitle", it) }
                        p.mediaKey?.let { put("mediaKey", it) }
                        p.releaseGroup?.let { put("releaseGroup", it) }
                        p.season?.let { put("season", it) }
                        p.episode?.let { put("episode", it) }
                        p.episodeLabel?.let { put("episodeLabel", it) }
                        put("isBatch", p.isBatch)
                        p.year?.let { put("year", it) }
                        p.resolution?.let { put("resolution", it) }
                        p.codec?.let { put("codec", it) }
                        p.subtitleTag?.let { put("subtitleTag", it) }
                        put(
                            "subtitleLanguages",
                            buildJsonArray {
                                p.subtitleLanguages.forEach { add(JsonPrimitive(it.name)) }
                            },
                        )
                    }.toString()
                }
                // Shared adult release-code extractor (single source of truth with MetaTubeMetadataProvider).
                function("extractAdultCode") { args ->
                    AdultReleaseCodeExtractor.extract(args.getOrNull(0)?.toString().orEmpty()).orEmpty()
                }
            }

            define("url") {
                function("encode") { args ->
                    URLEncoder.encode(args.getOrNull(0)?.toString().orEmpty(), StandardCharsets.UTF_8.name())
                }
            }

            define("size") {
                function("parse") { args ->
                    parseHumanSize(args.getOrNull(0)?.toString().orEmpty()).toDouble()
                }
            }

            define("date") {
                function("parse") { args ->
                    val raw = args.getOrNull(0)?.toString().orEmpty().trim()
                    val epoch = parseRssPubDateEpochMs(raw)
                        ?: runCatching {
                            LocalDate.parse(raw).atStartOfDay(SHANGHAI_ZONE).toInstant().toEpochMilli()
                        }.getOrNull()
                    (epoch ?: 0L).toDouble()
                }
            }

            define("magnet") {
                function("extractHash") { args ->
                    extractInfoHash(args.getOrNull(0)?.toString().orEmpty()).orEmpty()
                }
                function("build") { args ->
                    val hash = args.getOrNull(0)?.toString().orEmpty()
                    val title = args.getOrNull(1)?.toString().orEmpty()
                    buildMagnetUri(hash, title)
                }
            }

            define("format") {
                function("bytes") { args ->
                    val raw = args.getOrNull(0)?.toString()?.trim()?.toDoubleOrNull()?.toLong() ?: 0L
                    if (raw > 0L) formatBytes(raw) else ""
                }
                function("relativeDate") { args ->
                    val epochMs = args.getOrNull(0)?.toString()?.trim()?.toDoubleOrNull()?.toLong() ?: 0L
                    formatRelativeDate(epochMs)
                }
                function("langLabels") { args ->
                    val csv = args.getOrNull(0)?.toString().orEmpty()
                    csv.split(',')
                        .mapNotNull { token ->
                            val code = token.trim()
                            if (code.isEmpty()) {
                                null
                            } else {
                                runCatching { SubtitleLanguage.valueOf(code).label }.getOrNull() ?: code
                            }
                        }
                        .joinToString(" ")
                }
            }
        }
    }

    private fun formatRelativeDate(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val date = Instant.ofEpochMilli(epochMs).atZone(SHANGHAI_ZONE).toLocalDate()
        val today = LocalDate.now(SHANGHAI_ZONE)
        return when (date) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            today.minusDays(2) -> "前天"
            else -> if (date.year == today.year) {
                date.format(FORMAT_MM_DD)
            } else {
                date.format(FORMAT_YYYY_MM_DD)
            }
        }
    }

    private suspend fun executePluginHttp(
        url: String,
        method: String,
        body: String?,
        headers: Map<String, String>,
        allowedHosts: Set<String>,
    ): String {
        validatePluginUrl(url, allowedHosts)
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && !k.equals("Host", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        if (method == "POST") {
            val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                ?: "application/json; charset=utf-8"
            reqBuilder.post((body ?: "").toRequestBody(contentType.toMediaType()))
        } else {
            reqBuilder.get()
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
                        if (!res.isSuccessful) {
                            if (cont.isActive) {
                                cont.resumeWithException(IllegalStateException("HTTP ${res.code}"))
                            }
                            return
                        }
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
                            if (cont.isActive) cont.resume(String(bytes, StandardCharsets.UTF_8))
                        } catch (io: IOException) {
                            if (cont.isActive) cont.resumeWithException(io)
                        }
                    }
                }
            })
        }
    }

    private fun parseHeadersArg(raw: String?): Map<String, String> {
        val text = raw?.trim().orEmpty()
        if (!text.startsWith("{")) return emptyMap()
        return runCatching {
            val obj = json.parseToJsonElement(text) as? JsonObject ?: return@runCatching emptyMap()
            buildMap {
                obj.forEach { (k, v) ->
                    val valStr = (v as? JsonPrimitive)?.contentOrNull
                    if (k.isNotBlank() && valStr != null) put(k, valStr)
                }
            }
        }.getOrDefault(emptyMap())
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
        private val SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai")
        private val FORMAT_MM_DD: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")
        private val FORMAT_YYYY_MM_DD: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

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
