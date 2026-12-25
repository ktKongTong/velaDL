package com.mgp.app.data.plugin

import android.content.Context
import android.util.Log
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.domain.plugin.PluginSourceOverride
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

data class LoadedPlugin(
    val manifest: PluginManifest,
    private val scriptSourceValue: String? = null,
    val iconFile: File? = null,
    private val scriptLoader: (() -> String)? = null,
) {
    private val cachedScript: String by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        scriptSourceValue ?: scriptLoader?.invoke().orEmpty()
    }

    val scriptSource: String get() = cachedScript

    constructor(
        manifest: PluginManifest,
        scriptSource: String,
        iconFile: File? = null,
    ) : this(manifest = manifest, scriptSourceValue = scriptSource, iconFile = iconFile, scriptLoader = null)

    val id: String get() = manifest.id

    fun toSearchSource(override: PluginSourceOverride? = null): SearchSource {
        val mergedConfig = LinkedHashMap<String, String>()
        mergedConfig.putAll(manifest.defaultConfig())
        override?.config?.forEach { (key, value) ->
            mergedConfig[key] = value
        }
        val enabled = manifest.isConfigured(mergedConfig) &&
            (override?.enabled ?: manifest.defaultEnabled)
        return SearchSource(
            id = manifest.id,
            name = manifest.name,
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
    private val _pluginsFlow = MutableStateFlow(plugins)
    val pluginsFlow: StateFlow<List<LoadedPlugin>> = _pluginsFlow.asStateFlow()

    private val _userPluginIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    val userPluginIdsFlow: StateFlow<Set<String>> = _userPluginIdsFlow.asStateFlow()

    private val mutex = Mutex()
    private var appContext: Context? = null
    private var jsonCodec: Json? = null
    private var builtInById: Map<String, LoadedPlugin> = plugins.associateBy { it.id }

    @Volatile
    private var initJob: Deferred<Boolean>? = null

    /** Non-blocking lazy initialization: loads manifests and user plugins on Dispatchers.IO once. */
    suspend fun ensureInitialized(context: Context, json: Json): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val winner = synchronized(this) {
            val current = initJob
            if (current != null) {
                current
            } else {
                initJob = deferred
                deferred
            }
        }
        if (winner === deferred) {
            try {
                mutex.withLock {
                    appContext = context.applicationContext
                    jsonCodec = json
                    if (_pluginsFlow.value.isEmpty()) {
                        withContext(Dispatchers.IO) {
                            loadInternal(context.applicationContext, json)
                        }
                    }
                }
                deferred.complete(true)
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
                synchronized(this) { if (initJob === deferred) initJob = null }
            }
        }
        return winner.await()
    }

    fun all(): List<LoadedPlugin> = _pluginsFlow.value

    fun get(pluginId: String?): LoadedPlugin? =
        pluginId?.takeIf { it.isNotBlank() }?.let { id -> _pluginsFlow.value.firstOrNull { it.id == id } }

    fun isBuiltIn(pluginId: String): Boolean = builtInById.containsKey(pluginId)

    fun resolveForSource(source: SearchSource): LoadedPlugin? = get(source.id)

    fun resolveSources(overrides: Map<String, PluginSourceOverride>): List<SearchSource> =
        _pluginsFlow.value.map { plugin -> plugin.toSearchSource(overrides[plugin.id]) }

    override fun headersFor(url: String): Map<String, String> {
        if (url.isBlank()) return emptyMap()
        val lower = url.lowercase()
        val merged = LinkedHashMap<String, String>()
        for (plugin in _pluginsFlow.value) {
            for (rule in plugin.manifest.imageHeaders) {
                val pattern = rule.hostContains.trim().lowercase()
                if (pattern.isNotEmpty() && lower.contains(pattern)) {
                    merged.putAll(rule.headers)
                }
            }
        }
        return merged
    }

    /** Load built-in plugins plus any user-installed plugins persisted on disk. */
    suspend fun initialize(context: Context, json: Json) = mutex.withLock {
        appContext = context.applicationContext
        jsonCodec = json
        withContext(Dispatchers.IO) {
            loadInternal(context.applicationContext, json)
        }
        (initJob as? CompletableDeferred<Boolean>)?.complete(true)
    }

    private fun loadInternal(context: Context, json: Json) {
        val rawBuiltIn = loadFromAssets(context, json)
        val builtIn = rawBuiltIn.map { lp ->
            lp.copy(iconFile = extractAssetIcon(context, lp.manifest))
        }
        builtInById = builtIn.associateBy { it.id }

        val removed = readRemovedBuiltIns(context)
        val merged = LinkedHashMap<String, LoadedPlugin>()
        builtIn.forEach { if (it.id !in removed) merged[it.id] = it }

        val uDir = File(context.filesDir, USER_PLUGINS_DIR)
        val userIds = LinkedHashSet<String>()
        val dirs = uDir.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        for (dir in dirs) {
            runCatching {
                val manifestFile = File(dir, "manifest.json")
                val scriptFile = File(dir, "main.js")
                val manifest = json.decodeFromString(PluginManifest.serializer(), manifestFile.readText(Charsets.UTF_8))
                if (manifest.id == dir.name && manifest.id.isNotBlank()) {
                    merged[manifest.id] = LoadedPlugin(
                        manifest = manifest,
                        iconFile = PluginPackageInstaller.resolveIconFile(dir, manifest),
                        scriptLoader = { scriptFile.readText(Charsets.UTF_8) },
                    )
                    userIds += manifest.id
                }
            }.onFailure { t ->
                Log.w(TAG, "Failed to load user plugin ${dir.name}: ${t.message}")
            }
        }
        _userPluginIdsFlow.value = userIds
        _pluginsFlow.value = merged.values.toList()
    }

    suspend fun installPackage(pkg: ParsedPluginPackage): Unit = mutex.withLock {
        val context = appContext ?: throw IllegalStateException("PluginRegistry 尚未初始化")
        val codec = jsonCodec ?: throw IllegalStateException("PluginRegistry 尚未初始化")
        val uDir = File(context.filesDir, USER_PLUGINS_DIR)
        PluginPackageInstaller.installToDir(File(uDir, pkg.manifest.id), pkg, codec)

        val removed = readRemovedBuiltIns(context) - pkg.manifest.id
        writeRemovedBuiltIns(context, removed)

        val updated = _pluginsFlow.value.toMutableList()
        val pkgDir = File(uDir, pkg.manifest.id)
        val loaded = LoadedPlugin(
            manifest = pkg.manifest.copy(allowedHosts = PluginPackageInstaller.mergedAllowedHosts(pkg.manifest)),
            scriptSource = pkg.scriptSource,
            iconFile = PluginPackageInstaller.resolveIconFile(pkgDir, pkg.manifest),
        )
        val idx = updated.indexOfFirst { it.id == pkg.manifest.id }
        if (idx >= 0) updated[idx] = loaded else updated.add(loaded)
        _pluginsFlow.value = updated
        _userPluginIdsFlow.value = _userPluginIdsFlow.value + pkg.manifest.id
    }

    /**
     * Removes a plugin: deletes user-installed plugin files, or records built-in plugin
     * ids in a tombstone file so they stay removed until restored.
     */
    suspend fun removePlugin(pluginId: String): Unit = mutex.withLock {
        val context = appContext ?: return@withLock
        File(context.filesDir, "$USER_PLUGINS_DIR/$pluginId").deleteRecursively()

        if (builtInById.containsKey(pluginId)) {
            writeRemovedBuiltIns(context, readRemovedBuiltIns(context) + pluginId)
        }

        _userPluginIdsFlow.value = _userPluginIdsFlow.value - pluginId
        _pluginsFlow.value = _pluginsFlow.value.filterNot { it.id == pluginId }
    }

    /** Restore a removed/overridden built-in plugin back to its bundled version. */
    suspend fun restoreBuiltIn(pluginId: String): Unit = mutex.withLock {
        val context = appContext ?: return@withLock
        val builtIn = builtInById[pluginId] ?: return@withLock
        File(context.filesDir, "$USER_PLUGINS_DIR/$pluginId").deleteRecursively()
        writeRemovedBuiltIns(context, readRemovedBuiltIns(context) - pluginId)

        val remainingUser = _pluginsFlow.value.filter { it.id !in builtInById }
        val otherBuiltIn = _pluginsFlow.value.filter { it.id in builtInById && it.id != pluginId }
        val remainingBuiltInIds = otherBuiltIn.map { p -> p.id }.toSet() + pluginId
        _pluginsFlow.value = builtInById.values.filter { it.id in remainingBuiltInIds } + remainingUser
        _userPluginIdsFlow.value = _userPluginIdsFlow.value - pluginId
    }

    suspend fun restoreAllBuiltIn(): Unit = mutex.withLock {
        val context = appContext ?: return@withLock
        val builtInIds = builtInById.keys.toSet()
        val removed = readRemovedBuiltIns(context) - builtInIds
        writeRemovedBuiltIns(context, removed)
        val remainingUser = _pluginsFlow.value.filter { it.id !in builtInIds }
        _pluginsFlow.value = builtInById.values.toList() + remainingUser
        _userPluginIdsFlow.value = remainingUser.map { it.id }.toSet()
    }

    private fun extractAssetIcon(context: Context, manifest: PluginManifest): File? {
        val assets = context.assets
        val dirPath = "$ASSETS_ROOT/${manifest.id}"
        val listed = runCatching { assets.list(dirPath).orEmpty().toList() }.getOrDefault(emptyList())
        val declared = manifest.icon.trim()
        val candidates = buildList {
            if (PluginPackageInstaller.isSafeIconName(declared)) add(declared)
            add("icon.png")
            add("icon.webp")
            add("icon.jpg")
        }.distinct()
        for (name in candidates) {
            if (name !in listed) continue
            val outDir = File(context.filesDir, BUILTIN_ICON_DIR).apply { mkdirs() }
            val outFile = File(outDir, "${manifest.id}_$name")
            val written = runCatching {
                assets.open("$dirPath/$name").use { input -> outFile.writeBytes(input.readBytes()) }
            }.isSuccess
            if (written) return outFile.takeIf { it.exists() && it.length() > 0L }
        }
        return null
    }

    private fun readRemovedBuiltIns(context: Context): Set<String> {
        val file = File(context.filesDir, REMOVED_BUILT_IN_FILE)
        if (!file.exists()) return emptySet()
        return runCatching {
            file.readText(Charsets.UTF_8).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())
    }

    private fun writeRemovedBuiltIns(context: Context, ids: Set<String>) {
        val file = File(context.filesDir, REMOVED_BUILT_IN_FILE)
        if (ids.isEmpty()) {
            file.delete()
        } else {
            file.writeText(ids.joinToString("\n"), Charsets.UTF_8)
        }
    }

    companion object {
        private const val TAG = "PluginRegistry"
        private const val ASSETS_ROOT = "plugins"
        private const val USER_PLUGINS_DIR = "installed_plugins"
        private const val BUILTIN_ICON_DIR = "plugin_icons"
        private const val REMOVED_BUILT_IN_FILE = "removed_builtin_plugins.txt"

        fun loadFromAssets(context: Context, json: Json): List<LoadedPlugin> {
            val assets = context.assets
            val dirs = runCatching { assets.list(ASSETS_ROOT).orEmpty().sorted() }.getOrDefault(emptyList())
            val loaded = mutableListOf<LoadedPlugin>()
            for (dir in dirs) {
                val manifestText = runCatching {
                    assets.open("$ASSETS_ROOT/$dir/manifest.json").bufferedReader().use { it.readText() }
                }.getOrNull() ?: continue
                val scriptPath = "$ASSETS_ROOT/$dir/main.js"
                val hasScript = runCatching {
                    assets.open(scriptPath).use { it.available() > 0 }
                }.getOrDefault(false)
                if (!hasScript) continue
                try {
                    val manifest = json.decodeFromString(PluginManifest.serializer(), manifestText)
                    if (manifest.id.isNotBlank()) {
                        loaded += LoadedPlugin(
                            manifest = manifest,
                            iconFile = null,
                            scriptLoader = {
                                assets.open(scriptPath).bufferedReader().use { it.readText() }
                            },
                        )
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Skipping plugin '$dir': ${t::class.simpleName}: ${t.message}")
                }
            }
            return loaded
        }
    }
}
