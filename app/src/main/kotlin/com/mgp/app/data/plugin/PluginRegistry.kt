package com.mgp.app.data.plugin

import android.content.Context
import android.util.Log
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.domain.plugin.PluginSourceOverride
import kotlinx.serialization.json.Json

data class LoadedPlugin(
    val manifest: PluginManifest,
    val scriptSource: String,
) {
    val id: String get() = manifest.id

    /**
     * Builds the effective 1:1 [SearchSource] by overlaying persisted user [override]
     * on top of defaults declared purely in this plugin's `manifest.json`.
     */
    fun toSearchSource(override: PluginSourceOverride? = null): SearchSource {
        val mergedConfig = LinkedHashMap<String, String>()
        mergedConfig.putAll(manifest.defaultConfig())
        override?.config?.forEach { (key, value) ->
            mergedConfig[key] = value
        }
        val baseUrl = mergedConfig["baseUrl"].orEmpty().trim()
        val configured = manifest.configSchema
            .filter { it.required }
            .all { mergedConfig[it.key]?.isNotBlank() == true }
        val enabled = if (override?.enabled != null) {
            override.enabled
        } else {
            manifest.defaultEnabled && (configured || baseUrl.isNotEmpty())
        }
        return SearchSource(
            id = manifest.id,
            name = override?.name?.trim()?.takeIf { it.isNotEmpty() } ?: manifest.name,
            enabled = enabled,
            config = mergedConfig,
        )
    }
}

/**
 * Provides per-URL HTTP headers contributed by registered plugins
 * (e.g. `Referer` headers for hotlink-protected cover art hosts).
 */
interface ImageRequestPolicy {
    fun headersFor(url: String): Map<String, String>

    companion object {
        val EMPTY: ImageRequestPolicy = object : ImageRequestPolicy {
            override fun headersFor(url: String): Map<String, String> = emptyMap()
        }
    }
}

class PluginRegistry(
    plugins: List<LoadedPlugin> = emptyList(),
) : ImageRequestPolicy {
    private val byId: LinkedHashMap<String, LoadedPlugin> = LinkedHashMap<String, LoadedPlugin>().apply {
        plugins.forEach { put(it.id, it) }
    }

    fun all(): List<LoadedPlugin> = byId.values.toList()

    fun get(pluginId: String?): LoadedPlugin? =
        pluginId?.takeIf { it.isNotBlank() }?.let(byId::get)

    fun resolveForSource(source: SearchSource): LoadedPlugin? = get(source.id)

    fun resolveSources(overrides: Map<String, PluginSourceOverride>): List<SearchSource> =
        byId.values.map { plugin -> plugin.toSearchSource(overrides[plugin.id]) }

    override fun headersFor(url: String): Map<String, String> {
        if (url.isBlank()) return emptyMap()
        val lower = url.lowercase()
        val merged = LinkedHashMap<String, String>()
        for (plugin in byId.values) {
            for (rule in plugin.manifest.imageHeaders) {
                val pattern = rule.hostContains.trim().lowercase()
                if (pattern.isNotEmpty() && lower.contains(pattern)) {
                    merged.putAll(rule.headers)
                }
            }
        }
        return merged
    }

    companion object {
        private const val TAG = "PluginRegistry"
        private const val ASSETS_ROOT = "plugins"

        fun loadFromAssets(context: Context, json: Json): PluginRegistry {
            val assets = context.assets
            val dirs = runCatching { assets.list(ASSETS_ROOT).orEmpty().sorted() }.getOrDefault(emptyList())
            val loaded = mutableListOf<LoadedPlugin>()
            for (dir in dirs) {
                val manifestText = runCatching {
                    assets.open("$ASSETS_ROOT/$dir/manifest.json").bufferedReader().use { it.readText() }
                }.getOrNull() ?: continue
                val scriptText = runCatching {
                    assets.open("$ASSETS_ROOT/$dir/main.js").bufferedReader().use { it.readText() }
                }.getOrNull() ?: continue
                try {
                    val manifest = json.decodeFromString(PluginManifest.serializer(), manifestText)
                    if (manifest.id.isNotBlank()) {
                        loaded += LoadedPlugin(manifest = manifest, scriptSource = scriptText)
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Skipping plugin '$dir': ${t::class.simpleName}: ${t.message}")
                }
            }
            return PluginRegistry(loaded)
        }
    }
}
