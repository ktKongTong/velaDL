package dev.koft.veladl.data.plugin

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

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

@Serializable
internal data class PluginStoreState(
    val seededBuiltIns: Map<String, String> = emptyMap(),
    val userPluginIds: Set<String> = emptySet(),
)

internal interface BundledPluginSource {
    fun listPluginIds(): List<String>
    fun listFiles(pluginId: String): List<String>
    fun readBytes(pluginId: String, fileName: String): ByteArray?
}

private class AssetBundledPluginSource(private val assets: AssetManager) : BundledPluginSource {
    override fun listPluginIds(): List<String> =
        runCatching { assets.list(ASSETS_ROOT).orEmpty().sorted() }.getOrDefault(emptyList())

    override fun listFiles(pluginId: String): List<String> =
        runCatching { assets.list("$ASSETS_ROOT/$pluginId").orEmpty().sorted() }.getOrDefault(emptyList())

    override fun readBytes(pluginId: String, fileName: String): ByteArray? =
        runCatching {
            assets.open("$ASSETS_ROOT/$pluginId/$fileName").use { it.readBytes() }
        }.getOrNull()

    private companion object {
        const val ASSETS_ROOT = "plugins"
    }
}

class PluginRegistry(
    plugins: List<LoadedPlugin> = emptyList(),
) : ImageRequestPolicy {
    private val _pluginsFlow = MutableStateFlow(plugins)
    val pluginsFlow: StateFlow<List<LoadedPlugin>> = _pluginsFlow.asStateFlow()

    private val _userPluginIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    val userPluginIdsFlow: StateFlow<Set<String>> = _userPluginIdsFlow.asStateFlow()

    private val _overridesFlow = MutableStateFlow<Map<String, PluginSourceOverride>>(emptyMap())
    val overridesFlow: StateFlow<Map<String, PluginSourceOverride>> = _overridesFlow.asStateFlow()

    private val mutex = Mutex()
    private var appContext: Context? = null
    private var jsonCodec: Json? = null

    @Volatile
    private var initJob: Deferred<Boolean>? = null

    /** Non-blocking lazy initialization: seeds built-in plugins and loads from private storage once. */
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

    fun resolveForSource(source: SearchSource): LoadedPlugin? =
        get(PluginManifest.basePluginId(source.id))

    fun resolveSources(
        overrides: Map<String, PluginSourceOverride>,
        preferredOrder: List<String> = emptyList(),
    ): List<SearchSource> =
        sortSources(
            sources = _pluginsFlow.value.map { plugin -> plugin.toSearchSource(overrides[plugin.id]) },
            preferredOrder = preferredOrder,
        )

    /**
     * Expands enabled multi-instance plugins (e.g. Torznab) into one selectable [SearchSource]
     * per configured instance so users can target a single instance during search.
     */
    fun expandSearchSources(sources: List<SearchSource>): List<SearchSource> = buildList {
        for (source in sources) {
            val plugin = resolveForSource(source)
            if (plugin != null && plugin.manifest.multiInstance) {
                if (!source.enabled) continue
                val instances = PluginManifest.parseInstances(source.config)
                instances.forEach { inst ->
                    add(
                        SearchSource(
                            id = "${plugin.id}${PluginManifest.INSTANCE_ID_SEPARATOR}${inst.id}",
                            name = inst.name.trim().ifEmpty { plugin.manifest.name },
                            enabled = true,
                            config = buildMap {
                                put("baseUrl", inst.baseUrl)
                                if (inst.apiKey.isNotEmpty()) put("apiKey", inst.apiKey)
                            },
                        ),
                    )
                }
            } else {
                add(source)
            }
        }
    }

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

    private fun loadInternal(context: Context, json: Json) {
        val pluginsDir = pluginsRootDir(context)
        val stateFile = stateFile(context)
        val state = seedBundledPlugins(
            pluginsDir = pluginsDir,
            stateFile = stateFile,
            bundled = AssetBundledPluginSource(context.assets),
            json = json,
        )
        val (loadedPlugins, overrides) = loadPluginsFromDir(
            pluginsDir = pluginsDir,
            json = json,
            warn = { msg -> Log.w(TAG, msg) },
        )
        val loadedIds = loadedPlugins.mapTo(HashSet()) { it.id }
        _userPluginIdsFlow.value = state.userPluginIds.intersect(loadedIds)
        _overridesFlow.value = overrides
        _pluginsFlow.value = loadedPlugins
    }

    suspend fun installPackage(pkg: ParsedPluginPackage): Unit = mutex.withLock {
        val context = appContext ?: throw IllegalStateException("PluginRegistry 尚未初始化")
        val codec = jsonCodec ?: throw IllegalStateException("PluginRegistry 尚未初始化")
        val pkgDir = pluginDirectory(context, pkg.manifest.id)
        val state = withContext(Dispatchers.IO) {
            PluginPackageInstaller.installToDir(pkgDir, pkg, codec)
            markUserPluginInstalled(stateFile(context), pkg.manifest.id, codec)
        }

        val updated = _pluginsFlow.value.toMutableList()
        val loaded = LoadedPlugin(
            manifest = pkg.manifest.copy(allowedHosts = PluginPackageInstaller.mergedAllowedHosts(pkg.manifest)),
            scriptSource = pkg.scriptSource,
            iconFile = PluginPackageInstaller.resolveIconFile(pkgDir, pkg.manifest),
        )
        val idx = updated.indexOfFirst { it.id == pkg.manifest.id }
        if (idx >= 0) updated[idx] = loaded else updated.add(loaded)
        _pluginsFlow.value = updated
        _userPluginIdsFlow.value = state.userPluginIds
        val override = PluginConfigStore.read(Path(pkgDir.path, PluginConfigStore.CONFIG_FILE_NAME), codec)
        _overridesFlow.value = if (override != null) {
            _overridesFlow.value + (pkg.manifest.id to override)
        } else {
            _overridesFlow.value - pkg.manifest.id
        }
    }

    /**
     * Removes a plugin by deleting its directory (manifest, script, icon, and config.json).
     * Built-in IDs remain recorded in [PluginStoreState.seededBuiltIns] so they are not re-seeded.
     */
    suspend fun removePlugin(pluginId: String): Unit = mutex.withLock {
        val context = appContext ?: return@withLock
        val codec = jsonCodec ?: return@withLock
        require(PluginPackageInstaller.PLUGIN_ID_REGEX.matches(pluginId)) { "非法插件 id" }
        val state = withContext(Dispatchers.IO) {
            removePluginFromDir(pluginsRootDir(context), stateFile(context), pluginId, codec)
        }
        _userPluginIdsFlow.value = state.userPluginIds
        _overridesFlow.value = _overridesFlow.value - pluginId
        _pluginsFlow.value = _pluginsFlow.value.filterNot { it.id == pluginId }
    }

    suspend fun updatePluginOverride(pluginId: String, override: PluginSourceOverride?): Unit = mutex.withLock {
        val context = appContext ?: throw IllegalStateException("PluginRegistry 尚未初始化")
        val codec = jsonCodec ?: throw IllegalStateException("PluginRegistry 尚未初始化")
        require(PluginPackageInstaller.PLUGIN_ID_REGEX.matches(pluginId)) { "非法插件 id" }
        require(_pluginsFlow.value.any { it.id == pluginId }) { "未找到插件：$pluginId" }
        val configPath = Path(pluginDirectory(context, pluginId).path, PluginConfigStore.CONFIG_FILE_NAME)
        withContext(Dispatchers.IO) {
            if (override == null) {
                SystemFileSystem.delete(configPath, mustExist = false)
            } else {
                PluginConfigStore.write(configPath, override, codec)
            }
        }
        _overridesFlow.value = if (override == null) {
            _overridesFlow.value - pluginId
        } else {
            _overridesFlow.value + (pluginId to override)
        }
    }

    private fun pluginsRootDir(context: Context): File =
        File(context.filesDir, USER_PLUGINS_DIR)

    private fun pluginDirectory(context: Context, pluginId: String): File =
        File(pluginsRootDir(context), pluginId)

    private fun stateFile(context: Context): File =
        File(context.filesDir, PLUGIN_STATE_FILE)

    companion object {
        private const val TAG = "PluginRegistry"
        private const val USER_PLUGINS_DIR = "installed_plugins"
        private const val PLUGIN_STATE_FILE = "plugin_state.json"
        private val ICON_FILE_NAMES = listOf("icon.png", "icon.webp", "icon.jpg", "icon.jpeg")

        internal fun seedBundledPlugins(
            pluginsDir: File,
            stateFile: File,
            bundled: BundledPluginSource,
            json: Json,
        ): PluginStoreState {
            val hadStateFile = stateFile.isFile
            val initialState = readState(stateFile, json)
            val bundledIds = bundled.listPluginIds()
                .filter { PluginPackageInstaller.PLUGIN_ID_REGEX.matches(it) }

            val nextSeeded = LinkedHashMap(initialState.seededBuiltIns)
            val nextUserIds = LinkedHashSet(initialState.userPluginIds)
            var changed = !hadStateFile

            for (id in bundledIds) {
                val files = bundled.listFiles(id)
                val manifestBytes = if ("manifest.json" in files) bundled.readBytes(id, "manifest.json") else null
                val scriptBytes = if ("main.js" in files) bundled.readBytes(id, "main.js") else null
                if (manifestBytes == null || manifestBytes.isEmpty() || scriptBytes == null || scriptBytes.isEmpty()) {
                    continue
                }
                val iconFiles = files.filter { PluginPackageInstaller.isSafeIconName(it) }
                    .mapNotNull { name -> bundled.readBytes(id, name)?.takeIf { it.isNotEmpty() }?.let { name to it } }
                val fingerprint = computeFingerprint(manifestBytes, scriptBytes, iconFiles)

                val pluginDir = File(pluginsDir, id)
                val alreadySeeded = id in initialState.seededBuiltIns
                val isUserOverride = id in nextUserIds
                val upToDate = initialState.seededBuiltIns[id] == fingerprint

                // Never resurrect a deleted built-in plugin or overwrite a user-installed override.
                if (alreadySeeded && (!pluginDir.isDirectory || isUserOverride || upToDate)) {
                    continue
                }

                val dirPath = Path(pluginDir.path)
                SystemFileSystem.createDirectories(dirPath)
                SystemFileSystem.sink(Path(dirPath, "manifest.json")).buffered().use { it.write(manifestBytes) }
                SystemFileSystem.sink(Path(dirPath, "main.js")).buffered().use { it.write(scriptBytes) }
                ICON_FILE_NAMES.forEach { SystemFileSystem.delete(Path(dirPath, it), mustExist = false) }
                iconFiles.forEach { (name, bytes) ->
                    SystemFileSystem.sink(Path(dirPath, name)).buffered().use { it.write(bytes) }
                }
                nextSeeded[id] = fingerprint
                changed = true
            }

            val finalState = PluginStoreState(seededBuiltIns = nextSeeded, userPluginIds = nextUserIds)
            if (changed) {
                writeState(stateFile, finalState, json)
            }
            return finalState
        }

        internal fun loadPluginsFromDir(
            pluginsDir: File,
            json: Json,
            warn: (String) -> Unit = {},
        ): Pair<List<LoadedPlugin>, Map<String, PluginSourceOverride>> {
            val loaded = mutableListOf<LoadedPlugin>()
            val overrides = LinkedHashMap<String, PluginSourceOverride>()
            val dirs = pluginsDir.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
            for (dir in dirs) {
                val manifestFile = File(dir, "manifest.json")
                val scriptFile = File(dir, "main.js")
                if (!manifestFile.isFile || !scriptFile.isFile) continue
                runCatching {
                    val manifest = json.decodeFromString(
                        PluginManifest.serializer(),
                        SystemFileSystem.source(Path(manifestFile.path)).buffered().use { it.readString() },
                    )
                    if (manifest.id == dir.name && manifest.id.isNotBlank()) {
                        val scriptPath = Path(scriptFile.path)
                        loaded += LoadedPlugin(
                            manifest = manifest,
                            iconFile = PluginPackageInstaller.resolveIconFile(dir, manifest),
                            scriptLoader = { SystemFileSystem.source(scriptPath).buffered().use { it.readString() } },
                        )
                        val configPath = Path(dir.path, PluginConfigStore.CONFIG_FILE_NAME)
                        val override = PluginConfigStore.read(configPath, json)
                        if (override != null) {
                            overrides[manifest.id] = override
                        } else if (SystemFileSystem.metadataOrNull(configPath)?.isRegularFile == true) {
                            warn("Ignoring invalid config for plugin ${manifest.id}")
                        }
                    }
                }.onFailure { t ->
                    warn("Failed to load plugin ${dir.name}: ${t.message}")
                }
            }
            return loaded to overrides
        }

        internal fun markUserPluginInstalled(
            stateFile: File,
            pluginId: String,
            json: Json,
        ): PluginStoreState {
            val current = readState(stateFile, json)
            val updated = current.copy(userPluginIds = current.userPluginIds + pluginId)
            writeState(stateFile, updated, json)
            return updated
        }

        internal fun removePluginFromDir(
            pluginsDir: File,
            stateFile: File,
            pluginId: String,
            json: Json,
        ): PluginStoreState {
            File(pluginsDir, pluginId).deleteRecursively()
            val current = readState(stateFile, json)
            val updated = current.copy(userPluginIds = current.userPluginIds - pluginId)
            writeState(stateFile, updated, json)
            return updated
        }

        private fun readState(stateFile: File, json: Json): PluginStoreState {
            val path = Path(stateFile.path)
            if (SystemFileSystem.metadataOrNull(path)?.isRegularFile != true) return PluginStoreState()
            return runCatching {
                val text = SystemFileSystem.source(path).buffered().use { it.readString() }
                json.decodeFromString(PluginStoreState.serializer(), text)
            }.getOrDefault(PluginStoreState())
        }

        private fun writeState(stateFile: File, state: PluginStoreState, json: Json) {
            val path = Path(stateFile.path)
            path.parent?.let { SystemFileSystem.createDirectories(it) }
            val text = json.encodeToString(PluginStoreState.serializer(), state)
            SystemFileSystem.sink(path).buffered().use { it.writeString(text) }
        }

        private fun computeFingerprint(
            manifestBytes: ByteArray,
            scriptBytes: ByteArray,
            iconFiles: List<Pair<String, ByteArray>>,
        ): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun feed(name: String, bytes: ByteArray) {
                digest.update(name.toByteArray(Charsets.UTF_8))
                digest.update(0)
                digest.update(bytes)
                digest.update(0)
            }
            feed("manifest.json", manifestBytes)
            feed("main.js", scriptBytes)
            iconFiles.sortedBy { it.first }.forEach { (name, bytes) -> feed(name, bytes) }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun sortSources(
            sources: List<SearchSource>,
            preferredOrder: List<String>,
        ): List<SearchSource> {
            if (sources.size <= 1 || preferredOrder.isEmpty()) return sources
            val rankById = HashMap<String, Int>(preferredOrder.size)
            preferredOrder.forEachIndexed { idx, id ->
                val clean = id.trim()
                if (clean.isNotEmpty() && clean !in rankById) {
                    rankById[clean] = idx
                }
            }
            if (rankById.isEmpty()) return sources
            return sources
                .withIndex()
                .sortedWith(
                    compareBy<IndexedValue<SearchSource>> { rankById[it.value.id] ?: Int.MAX_VALUE }
                        .thenBy { it.index },
                )
                .map { it.value }
        }

        fun moveSourceId(
            currentIds: List<String>,
            targetId: String,
            action: SourceMoveAction,
        ): List<String> {
            val cleaned = currentIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val index = cleaned.indexOf(targetId)
            if (index < 0 || cleaned.size <= 1) return cleaned
            val mutable = cleaned.toMutableList()
            when (action) {
                SourceMoveAction.TOP -> {
                    if (index == 0) return cleaned
                    val item = mutable.removeAt(index)
                    mutable.add(0, item)
                }
                SourceMoveAction.UP -> {
                    if (index == 0) return cleaned
                    val tmp = mutable[index - 1]
                    mutable[index - 1] = mutable[index]
                    mutable[index] = tmp
                }
                SourceMoveAction.DOWN -> {
                    if (index >= mutable.lastIndex) return cleaned
                    val tmp = mutable[index + 1]
                    mutable[index + 1] = mutable[index]
                    mutable[index] = tmp
                }
            }
            return mutable
        }

        fun resolveEffectiveSearchSourceId(
            enabledSourceIds: List<String>,
            sessionSelectedId: String?,
            savedSelectedId: String?,
        ): String? {
            if (enabledSourceIds.isEmpty()) return null
            sessionSelectedId?.takeIf { it.isNotBlank() && it in enabledSourceIds }?.let { return it }
            savedSelectedId?.takeIf { it.isNotBlank() && it in enabledSourceIds }?.let { return it }
            return enabledSourceIds.first()
        }
    }
}

enum class SourceMoveAction {
    TOP,
    UP,
    DOWN,
}
