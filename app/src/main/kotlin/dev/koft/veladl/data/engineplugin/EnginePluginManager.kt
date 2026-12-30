package dev.koft.veladl.data.engineplugin

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import dalvik.system.DexClassLoader
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.plugin.PluginIndexDocument
import dev.koft.veladl.data.plugin.PluginIndexEntry
import dev.koft.veladl.data.plugin.PluginVersionEntry
import dev.koft.veladl.data.remote.readBytesBounded
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.plugin.ENGINE_PLUGIN_API_VERSION
import dev.koft.veladl.engine.plugin.EngineHostContext
import dev.koft.veladl.engine.plugin.EnginePluginEntry
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.asInputStream
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import java.util.zip.ZipInputStream
import kotlin.system.exitProcess

/**
 * Manages dynamically loaded native download engine plugins packaged as `.zip` archives:
 *
 * Layout under `<filesDir>/engine_plugins/<id>/`:
 * - `versions/<version>/manifest.json`
 * - `versions/<version>/classes.dex`   (marked read-only before `DexClassLoader` for Android 14+ DCL)
 * - `versions/<version>/lib/<abi>/`    (shared libraries marked read-only; passed as `librarySearchPath`)
 * - `active`                            (version name to load on startup)
 * - `pending_removal`                   (if set, deleted on next startup)
 * - `config.json`                       (optional persisted config overrides)
 */
@OptIn(ExperimentalAtomicApi::class)
class EnginePluginManager(
    private val context: Context,
    private val httpClient: HttpClient,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val onBeforeRestart: (suspend () -> Unit)? = null,
) {
    private val rootDir: File
        get() = File(context.filesDir, ROOT_DIR_NAME).apply { mkdirs() }

    private val _pluginsFlow = MutableStateFlow<List<InstalledEnginePlugin>>(emptyList())
    val pluginsFlow: StateFlow<List<InstalledEnginePlugin>> = _pluginsFlow.asStateFlow()

    private val _restartRequiredFlow = MutableStateFlow(false)
    val restartRequiredFlow: StateFlow<Boolean> = _restartRequiredFlow.asStateFlow()

    private val loadedPluginIds = LinkedHashSet<String>()
    private val loadedDexHashes = LinkedHashMap<String, String>()
    private val loadErrors = LinkedHashMap<String, String>()
    private val activeClassLoaders = LinkedHashMap<String, ClassLoader>()
    private val restarting = AtomicBoolean(false)
    private val restartScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var initialized = false

    /**
     * Loads all active installed engine plugins and registers them into [engineRegistry].
     * Should be called once during `Application.onCreate()` before UI resolves engine defaults.
     */
    fun initializeAndLoad(engineRegistry: EngineRegistry) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            val dirs = rootDir.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
            for (pluginDir in dirs) {
                if (File(pluginDir, PENDING_REMOVAL_FILE).exists()) {
                    runCatching { pluginDir.deleteRecursively() }
                    Log.i(TAG, "Removed pending engine plugin '${pluginDir.name}'")
                    continue
                }
                val activeFile = File(pluginDir, ACTIVE_VERSION_FILE)
                val activeVersion = activeFile.takeIf { it.isFile }?.let { readUtf8(it) }?.trim().orEmpty()
                if (activeVersion.isEmpty()) continue

                val versionDir = File(File(pluginDir, VERSIONS_DIR_NAME), activeVersion)
                if (!versionDir.isDirectory) {
                    loadErrors[pluginDir.name] = "版本目录缺失：$activeVersion"
                    continue
                }
                // Prune older version folders safely before loading the active version.
                File(pluginDir, VERSIONS_DIR_NAME).listFiles()?.forEach { sibling ->
                    if (sibling.isDirectory && sibling.name != activeVersion) {
                        runCatching { sibling.deleteRecursively() }
                    }
                }

                runCatching {
                    loadPluginFromVersionDir(pluginDir, versionDir, engineRegistry)
                }.onSuccess { id ->
                    loadedPluginIds.add(id)
                    loadErrors.remove(id)
                    Log.i(TAG, "Loaded engine plugin '$id' v$activeVersion")
                }.onFailure { err ->
                    val message = err.message ?: err.javaClass.simpleName
                    loadErrors[pluginDir.name] = message
                    Log.e(TAG, "Failed to load engine plugin '${pluginDir.name}' v$activeVersion: $message", err)
                }
            }
            refreshPluginsList()
        }
    }

    private fun loadPluginFromVersionDir(
        pluginDir: File,
        versionDir: File,
        engineRegistry: EngineRegistry,
    ): String {
        val manifestFile = File(versionDir, "manifest.json")
        require(manifestFile.isFile) { "manifest.json 缺失" }
        val manifest = json.decodeFromString(
            EnginePluginManifest.serializer(),
            readUtf8(manifestFile),
        )
        require(manifest.apiVersion == ENGINE_PLUGIN_API_VERSION) {
            "API 版本不兼容（插件 v${manifest.apiVersion}，宿主 v$ENGINE_PLUGIN_API_VERSION）"
        }
        val abi = pickSupportedAbi(manifest.abi)
            ?: throw IllegalStateException("不支持的 ABI：${manifest.abi.joinToString()}")

        val dexFile = File(versionDir, "classes.dex")
        require(dexFile.isFile) { "classes.dex 缺失" }
        val nativeLibDir = File(versionDir, "lib/$abi")
        require(nativeLibDir.isDirectory) { "lib/$abi 目录缺失" }

        // Verify SHA-256 checksums for every file listed in manifest.json.
        verifyFileHashes(versionDir, manifest.files)

        // Android 14+ requires DCL code files to be read-only before DexClassLoader loads them.
        dexFile.setReadOnly()
        nativeLibDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }?.forEach { so ->
            so.setReadOnly()
        }

        val classLoader = DexClassLoader(
            dexFile.absolutePath,
            null,
            nativeLibDir.absolutePath,
            context.classLoader,
        )
        val entryClass = classLoader.loadClass(manifest.entryClass)
        val entry = entryClass.getDeclaredConstructor().newInstance() as EnginePluginEntry

        val mergedConfig = buildMergedConfig(pluginDir, manifest)
        val initialSettings = runCatching {
            runBlocking(Dispatchers.IO) { settingsRepository.settings.first() }
        }.getOrNull()

        val host = object : EngineHostContext {
            override val context: Context = this@EnginePluginManager.context.applicationContext
            override val config: Map<String, String> = mergedConfig
            override val storageMode: DownloadStorageMode =
                initialSettings?.storageMode ?: DownloadStorageMode.PRIVATE
            override val downloadLimitKbps: Int = initialSettings?.downloadLimitKbps ?: 0
            override val uploadLimitKbps: Int = initialSettings?.uploadLimitKbps ?: 1024
            override val pluginDir: File = pluginDir.apply { mkdirs() }
        }
        val engine = entry.createEngine(host)
        activeClassLoaders[manifest.id] = classLoader
        loadedDexHashes[manifest.id] = sha256Hex(dexFile)
        engineRegistry.register(engine)
        return manifest.id
    }

    suspend fun installFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Result<EnginePluginInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("无法读取所选文件")
            installFromBytes(bytes)
        }
    }

    suspend fun fetchIndex(indexUrl: String): Result<PluginIndexDocument> =
        PluginIndexClient.fetchIndexDocument(httpClient, json, indexUrl)

    suspend fun installFromIndexEntry(
        entry: PluginIndexEntry,
        versionEntry: PluginVersionEntry? = null,
        hostVersionCode: Int = BuildConfig.VERSION_CODE,
    ): Result<EnginePluginInstallResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = versionEntry
                    ?: entry.recommendedVersion(
                        hostApiVersion = ENGINE_PLUGIN_API_VERSION,
                        hostVersionCode = hostVersionCode,
                    )
                    ?: entry.effectiveVersions().firstOrNull()
                    ?: throw IllegalArgumentException("索引中无可用版本")
                val remoteApi = target.apiVersion ?: entry.apiVersion
                require(remoteApi == null || remoteApi == ENGINE_PLUGIN_API_VERSION) {
                    "API 版本不兼容（插件 v$remoteApi，宿主 v$ENGINE_PLUGIN_API_VERSION）"
                }
                val minAppCode = target.minAppVersionCode ?: entry.minAppVersionCode
                require(minAppCode == null || hostVersionCode >= minAppCode) {
                    "当前应用版本过低，需要 versionCode >= $minAppCode（当前 $hostVersionCode）"
                }
                val url = target.downloadUrl.trim()
                require(
                    url.startsWith("https://", ignoreCase = true) ||
                        url.startsWith("http://", ignoreCase = true),
                ) {
                    "无效的插件下载地址"
                }
                val response = withTimeout(INSTALL_TIMEOUT_MS) { httpClient.get(url) }
                require(response.status.value in 200..299) {
                    "下载插件失败（HTTP ${response.status.value}）"
                }
                val bytes = response.readBytesBounded(MAX_PACKAGE_BYTES)
                val expectedSha = target.sha256.trim().lowercase()
                if (expectedSha.isNotEmpty()) {
                    val actualSha = PluginIndexClient.sha256Hex(bytes)
                    require(actualSha.equals(expectedSha, ignoreCase = true)) {
                        "插件校验失败（SHA-256 不匹配）"
                    }
                }
                installFromBytes(
                    bytes = bytes,
                    expectedId = entry.id,
                    expectedVersion = target.version.trim().ifEmpty { null },
                )
            }
        }

    suspend fun installFromUrl(url: String): Result<EnginePluginInstallResult> = withContext(Dispatchers.IO) {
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
            val bytes = response.readBytesBounded(MAX_PACKAGE_BYTES)
            installFromBytes(bytes)
        }
    }

    internal suspend fun installFromBytes(
        bytes: ByteArray,
        expectedId: String? = null,
        expectedVersion: String? = null,
    ): EnginePluginInstallResult = withContext(Dispatchers.IO) {
        require(bytes.isNotEmpty()) { "引擎插件包为空" }
        require(bytes.size <= MAX_PACKAGE_BYTES) { "引擎插件包超过 64MB 限制" }
        require(bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            "仅支持 .zip 引擎插件包"
        }

        val entries = LinkedHashMap<String, ByteArray>()
        val input = Buffer().apply { write(bytes) }.asInputStream()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val clean = sanitizeZipEntryPath(entry.name)
                    if (clean != null && !clean.contains("__MACOSX")) {
                        val content = zis.readBytes()
                        require(content.size <= MAX_ENTRY_BYTES) { "插件内文件过大: $clean" }
                        entries[clean] = content
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val manifestBytes = entries["manifest.json"]
            ?: throw IllegalArgumentException("插件包缺少 manifest.json")
        val manifest = json.decodeFromString(
            EnginePluginManifest.serializer(),
            manifestBytes.toString(Charsets.UTF_8),
        )
        require(PLUGIN_ID_REGEX.matches(manifest.id)) { "无效的插件 ID: ${manifest.id}" }
        if (expectedId != null) {
            require(manifest.id == expectedId) {
                "插件包 ID 与索引不一致（期望 $expectedId，实际 ${manifest.id}）"
            }
        }
        require(VERSION_REGEX.matches(manifest.version)) { "无效的版本号: ${manifest.version}" }
        if (expectedVersion != null) {
            require(manifest.version == expectedVersion) {
                "插件包版本与索引不一致（期望 $expectedVersion，实际 ${manifest.version}）"
            }
        }
        require(manifest.apiVersion == ENGINE_PLUGIN_API_VERSION) {
            "API 版本不兼容（插件 v${manifest.apiVersion}，宿主 v$ENGINE_PLUGIN_API_VERSION）"
        }
        val matchedAbi = pickSupportedAbi(manifest.abi)
            ?: throw IllegalArgumentException("插件不支持当前设备架构 (${Build.SUPPORTED_ABIS.joinToString()})")
        require(entries.containsKey("classes.dex")) { "插件包缺少 classes.dex" }
        val abiPrefix = "lib/$matchedAbi/"
        require(entries.keys.any { it.startsWith(abiPrefix) && it.endsWith(".so") }) {
            "插件包缺少 $abiPrefix 下的原生库 (.so)"
        }

        // Write into staged version dir, verify checksums, mark read-only, then flip active pointer.
        val pluginDir = File(rootDir, manifest.id).apply { mkdirs() }
        val versionDir = File(File(pluginDir, VERSIONS_DIR_NAME), manifest.version)
        val tmpDir = File(File(pluginDir, VERSIONS_DIR_NAME), ".tmp-${System.currentTimeMillis()}")
        try {
            tmpDir.mkdirs()
            entries.forEach { (relPath, data) ->
                val target = File(tmpDir, relPath)
                target.parentFile?.let { SystemFileSystem.createDirectories(Path(it.path)) }
                SystemFileSystem.sink(Path(target.path)).buffered().use { it.write(data) }
            }
            verifyFileHashes(tmpDir, manifest.files)
            File(tmpDir, "classes.dex").setReadOnly()
            File(tmpDir, abiPrefix).listFiles { f -> f.isFile && f.name.endsWith(".so") }?.forEach {
                it.setReadOnly()
            }
            if (versionDir.exists()) {
                versionDir.deleteRecursively()
            }
            check(tmpDir.renameTo(versionDir)) { "无法提交插件版本目录" }
        } catch (t: Throwable) {
            runCatching { tmpDir.deleteRecursively() }
            throw t
        }

        val activeFile = File(pluginDir, ACTIVE_VERSION_FILE)
        val hadExisting = activeFile.isFile || loadedPluginIds.contains(manifest.id)
        SystemFileSystem.delete(Path(File(pluginDir, PENDING_REMOVAL_FILE).path), mustExist = false)
        writeUtf8(activeFile, manifest.version)

        _restartRequiredFlow.value = true
        refreshPluginsList()
        EnginePluginInstallResult(
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            replacedExisting = hadExisting,
        )
    }

    suspend fun scheduleRemoval(pluginId: String) = withContext(Dispatchers.IO) {
        val pluginDir = File(rootDir, pluginId)
        if (!pluginDir.isDirectory) return@withContext
        if (loadedPluginIds.contains(pluginId)) {
            writeUtf8(File(pluginDir, PENDING_REMOVAL_FILE), "1")
            _restartRequiredFlow.value = true
        } else {
            runCatching { pluginDir.deleteRecursively() }
        }
        refreshPluginsList()
    }

    fun refreshPluginsList() {
        val list = mutableListOf<InstalledEnginePlugin>()
        val dirs = rootDir.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        for (pluginDir in dirs) {
            val activeVersion = File(pluginDir, ACTIVE_VERSION_FILE)
                .takeIf { it.isFile }?.let { readUtf8(it) }?.trim()?.takeIf { it.isNotEmpty() }
            val versionDir = activeVersion?.let { File(File(pluginDir, VERSIONS_DIR_NAME), it) }
            val manifest = versionDir
                ?.let { File(it, "manifest.json") }
                ?.takeIf { it.isFile }
                ?.let {
                    runCatching {
                        json.decodeFromString(EnginePluginManifest.serializer(), readUtf8(it))
                    }.getOrNull()
                }
            val isLoaded = loadedPluginIds.contains(pluginDir.name)
            val pendingRemoval = File(pluginDir, PENDING_REMOVAL_FILE).exists()
            val diskDexHash = versionDir?.let { File(it, "classes.dex") }
                ?.takeIf { it.isFile }
                ?.let { runCatching { sha256Hex(it) }.getOrNull() }
            val loadedHash = loadedDexHashes[pluginDir.name]
            val pendingUpdate = isLoaded && !pendingRemoval && diskDexHash != null &&
                loadedHash != null && !diskDexHash.equals(loadedHash, ignoreCase = true)
            val pendingVersion = if (!isLoaded && activeVersion != null && !pendingRemoval) {
                activeVersion
            } else {
                null
            }
            list += InstalledEnginePlugin(
                id = manifest?.id ?: pluginDir.name,
                name = manifest?.name ?: pluginDir.name,
                version = manifest?.version ?: activeVersion.orEmpty(),
                description = manifest?.description.orEmpty(),
                activeVersion = if (isLoaded) activeVersion else null,
                pendingVersion = pendingVersion,
                pendingUpdate = pendingUpdate,
                pendingRemoval = pendingRemoval,
                loaded = isLoaded,
                loadError = loadErrors[pluginDir.name],
            )
        }
        _pluginsFlow.value = list
    }

    /**
     * Gracefully stops active download engines/services (bounded by [GRACEFUL_SHUTDOWN_TIMEOUT_MS])
     * so in-progress tasks can flush resume metadata to disk before relaunching the process.
     */
    fun restartApp(activityContext: Context) {
        if (!restarting.compareAndSet(false, true)) return
        val appCtx = activityContext.applicationContext
        val launchIntent = appCtx.packageManager.getLaunchIntentForPackage(appCtx.packageName)
        val component = launchIntent?.component
        if (component == null) {
            restarting.store(false)
            return
        }
        restartScope.launch {
            val callback = onBeforeRestart
            if (callback != null) {
                withTimeoutOrNull(GRACEFUL_SHUTDOWN_TIMEOUT_MS) {
                    runCatching { callback() }.onFailure { err ->
                        Log.w(TAG, "Graceful shutdown before restart failed: ${err.message}")
                    }
                }
                delay(150L)
            }
            val restartIntent = Intent.makeRestartActivityTask(component)
            appCtx.startActivity(restartIntent)
            Runtime.getRuntime().exit(0)
            exitProcess(0)
        }
    }

    private fun buildMergedConfig(pluginDir: File, manifest: EnginePluginManifest): Map<String, String> {
        val merged = LinkedHashMap<String, String>(manifest.defaultConfig)
        val configFile = File(pluginDir, CONFIG_FILE_NAME)
        if (configFile.isFile) {
            runCatching {
                val obj = json.parseToJsonElement(readUtf8(configFile)).jsonObject
                obj.forEach { (k, v) ->
                    if (v is kotlinx.serialization.json.JsonPrimitive) {
                        merged[k] = v.content
                    }
                }
            }
        }
        return merged
    }

    private fun verifyFileHashes(baseDir: File, expected: Map<String, String>) {
        expected.forEach { (relPath, expectedHex) ->
            val clean = sanitizeZipEntryPath(relPath)
                ?: throw IllegalArgumentException("manifest 文件路径不安全: $relPath")
            val target = File(baseDir, clean)
            require(target.isFile) { "缺少校验文件: $clean" }
            val actualHex = sha256Hex(target)
            require(actualHex.equals(expectedHex, ignoreCase = true)) {
                "文件校验失败: $clean"
            }
        }
    }

    private fun pickSupportedAbi(manifestAbis: List<String>): String? {
        if (manifestAbis.isEmpty()) return null
        val deviceAbis = Build.SUPPORTED_ABIS.orEmpty()
        return deviceAbis.firstOrNull { abi -> manifestAbis.any { it.equals(abi, ignoreCase = true) } }
    }

    companion object {
        private const val TAG = "EnginePluginManager"
        private const val ROOT_DIR_NAME = "engine_plugins"
        private const val VERSIONS_DIR_NAME = "versions"
        private const val ACTIVE_VERSION_FILE = "active"
        private const val PENDING_REMOVAL_FILE = "pending_removal"
        private const val CONFIG_FILE_NAME = "config.json"
        private const val INSTALL_TIMEOUT_MS = 60_000L
        private const val GRACEFUL_SHUTDOWN_TIMEOUT_MS = 3_000L
        const val MAX_PACKAGE_BYTES = 64 * 1024 * 1024
        private const val MAX_ENTRY_BYTES = 48 * 1024 * 1024
        private val PLUGIN_ID_REGEX = Regex("""^[a-zA-Z0-9_\-]{1,64}$""")
        private val VERSION_REGEX = Regex("""^[a-zA-Z0-9._\-]{1,32}$""")

        internal fun sanitizeZipEntryPath(rawName: String): String? {
            val clean = rawName.replace('\\', '/').removePrefix("./").trimStart('/')
            if (clean.isEmpty()) return null
            if (clean.contains("..") || clean.startsWith('/')) return null
            return clean
        }

        private fun readUtf8(file: File): String =
            SystemFileSystem.source(Path(file.path)).buffered().use { it.readString() }

        private fun writeUtf8(file: File, text: String) {
            file.parentFile?.let { SystemFileSystem.createDirectories(Path(it.path)) }
            SystemFileSystem.sink(Path(file.path)).buffered().use { it.writeString(text) }
        }

        internal fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            SystemFileSystem.source(Path(file.path)).buffered().use { source ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = source.readAtMostTo(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
