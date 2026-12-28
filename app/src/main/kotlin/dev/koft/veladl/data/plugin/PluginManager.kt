package dev.koft.veladl.data.plugin

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginDetailModel
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.PluginSearchItem
import dev.koft.veladl.domain.plugin.PluginSearchPage
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

data class PluginInstallResult(
    val id: String,
    val name: String,
    val replacedExisting: Boolean,
)

sealed interface PluginProbeResult {
    data class Ok(val latencyMs: Long, val hitCount: Int) : PluginProbeResult
    data class Failed(val message: String) : PluginProbeResult
}

/**
 * Single facade for the search-plugin subsystem: lifecycle initialization, `.zip` installation,
 * same-ID replacement conflict tracking, removal, per-plugin overrides, health probing, and
 * QuickJS search/detail execution.
 */
class PluginManager(
    val registry: PluginRegistry,
    private val runtime: QuickJsPluginRuntime,
    private val httpClient: HttpClient,
    private val json: Json,
) {
    val pluginsFlow: StateFlow<List<LoadedPlugin>> get() = registry.pluginsFlow
    val userPluginIdsFlow: StateFlow<Set<String>> get() = registry.userPluginIdsFlow
    val overridesFlow: StateFlow<Map<String, PluginSourceOverride>> get() = registry.overridesFlow

    suspend fun ensureInitialized(context: Context): Boolean =
        registry.ensureInitialized(context, json)

    fun all(): List<LoadedPlugin> = registry.all()

    fun get(pluginId: String?): LoadedPlugin? = registry.get(pluginId)

    fun resolveForSource(source: SearchSource): LoadedPlugin? = registry.resolveForSource(source)

    fun expandSearchSources(sources: List<SearchSource>): List<SearchSource> =
        registry.expandSearchSources(sources)

    fun manifestsById(): Map<String, PluginManifest> =
        registry.all().associate { it.id to it.manifest }

    suspend fun installFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Result<PluginInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("无法读取所选文件")
            installFromBytes(bytes)
        }
    }

    suspend fun installFromUrl(url: String): Result<PluginInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = url.trim()
            require(
                trimmed.startsWith("https://", ignoreCase = true) ||
                    trimmed.startsWith("http://", ignoreCase = true),
            ) {
                "请输入 http:// 或 https:// 链接"
            }
            val response = withTimeout(INSTALL_TIMEOUT_MS) { httpClient.get(trimmed) }
            require(response.status.value in 200..299) { "下载失败（HTTP ${response.status.value}）" }
            val bytes = response.bodyAsBytes()
            require(bytes.size <= PluginPackageInstaller.MAX_PACKAGE_BYTES) { "插件包超过 4MB 限制" }
            installFromBytes(bytes)
        }
    }

    private suspend fun installFromBytes(bytes: ByteArray): PluginInstallResult {
        val pkg = PluginPackageInstaller.parse(bytes, json)
        val replaced = registry.get(pkg.manifest.id) != null
        registry.installPackage(pkg)
        return PluginInstallResult(
            id = pkg.manifest.id,
            name = pkg.manifest.name,
            replacedExisting = replaced,
        )
    }

    suspend fun removePlugin(pluginId: String) {
        registry.removePlugin(pluginId)
    }

    suspend fun updateOverride(pluginId: String, override: PluginSourceOverride?) {
        registry.updatePluginOverride(pluginId, override)
    }

    suspend fun search(
        plugin: LoadedPlugin,
        source: SearchSource,
        query: String,
        cursor: String?,
        filters: Map<String, JsonElement> = emptyMap(),
        sortId: String = "default",
    ): PluginSearchPage = runtime.search(
        plugin = plugin,
        source = source,
        query = query,
        cursor = cursor,
        filters = filters,
        sortId = sortId,
    )

    suspend fun loadDetail(
        plugin: LoadedPlugin,
        source: SearchSource,
        item: PluginSearchItem,
        forceRefresh: Boolean = false,
    ): PluginDetailModel = runtime.loadDetail(plugin, source, item, forceRefresh)

    suspend fun probe(source: SearchSource): PluginProbeResult {
        val plugin = registry.resolveForSource(source)
            ?: return PluginProbeResult.Failed("未找到对应插件")
        val startedNs = System.nanoTime()
        return try {
            val page = withTimeout(PROBE_TIMEOUT_MS) {
                runtime.search(plugin, source, query = "ubuntu", cursor = null)
            }
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            PluginProbeResult.Ok(latencyMs = elapsedMs, hitCount = page.items.size)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            PluginProbeResult.Failed(t.message?.takeIf { it.isNotBlank() } ?: "连接失败")
        }
    }

    private companion object {
        const val INSTALL_TIMEOUT_MS = 20_000L
        const val PROBE_TIMEOUT_MS = 10_000L
    }
}
