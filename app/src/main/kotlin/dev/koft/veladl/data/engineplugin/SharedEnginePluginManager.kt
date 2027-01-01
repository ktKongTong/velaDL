package dev.koft.veladl.data.engineplugin

import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.remote.readBytesBounded
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.engine.DownloadEngine
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.plugin.ENGINE_PLUGIN_API_VERSION
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.asInputStream
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class EngineRuntimeLoadRequest(
    val pluginDir: File,
    val versionDir: File,
    val manifest: EnginePluginManifest,
    val codeFile: String,
    val config: Map<String, String>,
    val storageMode: DownloadStorageMode,
    val downloadLimitKbps: Int,
    val uploadLimitKbps: Int,
)

data class LoadedEngineHandle(
    val engine: DownloadEngine,
    val codeHash: String,
    val classLoader: ClassLoader,
)

/**
 * Platform-specific runtime adapter for dynamic download engine packages.
 * Android implements `dex` loading via `DexClassLoader`; Desktop implements `jvm` loading via `URLClassLoader`.
 */
interface EnginePluginRuntimeAdapter {
    val hostTarget: EngineHostTarget
    val hostVersionCode: Int

    /**
     * Validates manifest compatibility and package entries for this runtime,
     * returning the relative code file path (e.g. `classes.dex` or `engine.jar`).
     */
    fun validatePackage(entries: Map<String, ByteArray>, manifest: EnginePluginManifest): String

    /**
     * Optional post-extraction preparation (e.g. Android 14+ read-only DCL flags).
     */
    fun prepareExtractedVersion(versionDir: File, manifest: EnginePluginManifest, codeFile: String) = Unit

    fun loadEngine(request: EngineRuntimeLoadRequest): LoadedEngineHandle

    fun logInfo(message: String) = Unit
    fun logWarn(message: String) = Unit
    fun logError(message: String, error: Throwable?) = Unit
}

/**
 * Shared download engine plugin lifecycle manager used identically on Android and Desktop:
 * index fetching (`dlengine.json` v1/v2), multi-platform artifact resolution, safe ZIP extraction,
 * SHA-256 verification, atomic version promotion, pending removal, and runtime registration.
 */
class SharedEnginePluginManager(
    private val rootDirProvider: () -> File,
    private val httpClient: HttpClient,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val adapter: EnginePluginRuntimeAdapter,
) {
    private val rootDir: File
        get() = rootDirProvider().apply { mkdirs() }

    val hostTarget: EngineHostTarget
        get() = adapter.hostTarget

    private val _pluginsFlow = MutableStateFlow<List<InstalledEnginePlugin>>(emptyList())
    val pluginsFlow: StateFlow<List<InstalledEnginePlugin>> = _pluginsFlow.asStateFlow()

    private val _restartRequiredFlow = MutableStateFlow(false)
    val restartRequiredFlow: StateFlow<Boolean> = _restartRequiredFlow.asStateFlow()

    private val loadedPluginIds = LinkedHashSet<String>()
    private val loadedCodeHashes = LinkedHashMap<String, String>()
    private val loadErrors = LinkedHashMap<String, String>()
    private val activeClassLoaders = LinkedHashMap<String, ClassLoader>()

    @Volatile
    private var initialized = false

    fun initializeAndLoad(engineRegistry: EngineRegistry) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            val dirs = rootDir.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
            for (pluginDir in dirs) {
                if (File(pluginDir, PENDING_REMOVAL_FILE).exists()) {
                    runCatching { pluginDir.deleteRecursively() }
                    adapter.logInfo("Removed pending engine plugin '${pluginDir.name}'")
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
                    adapter.logInfo("Loaded engine plugin '$id' v$activeVersion")
                }.onFailure { err ->
                    val message = err.message ?: err.javaClass.simpleName
                    loadErrors[pluginDir.name] = message
                    adapter.logError("Failed to load engine plugin '${pluginDir.name}' v$activeVersion: $message", err)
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
        verifyFileHashes(versionDir, manifest.files)
        val codeFile = sanitizeZipEntryPath(manifest.effectiveCodeFile)
            ?: throw IllegalArgumentException("无效的代码文件路径: ${manifest.effectiveCodeFile}")
        val mergedConfig = buildMergedConfig(pluginDir, manifest)
        val initialSettings = runCatching {
            runBlocking(Dispatchers.IO) { settingsRepository.settings.first() }
        }.getOrNull()

        val handle = adapter.loadEngine(
            EngineRuntimeLoadRequest(
                pluginDir = pluginDir.apply { mkdirs() },
                versionDir = versionDir,
                manifest = manifest,
                codeFile = codeFile,
                config = mergedConfig,
                storageMode = initialSettings?.storageMode ?: DownloadStorageMode.PRIVATE,
                downloadLimitKbps = initialSettings?.downloadLimitKbps ?: 0,
                uploadLimitKbps = initialSettings?.uploadLimitKbps ?: 1024,
            ),
        )
        activeClassLoaders[manifest.id] = handle.classLoader
        loadedCodeHashes[manifest.id] = handle.codeHash
        engineRegistry.register(handle.engine)
        return manifest.id
    }

    suspend fun fetchIndex(indexUrl: String): Result<EnginePluginIndexDocument> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = indexUrl.trim()
                require(
                    trimmed.startsWith("https://", ignoreCase = true) ||
                        trimmed.startsWith("http://", ignoreCase = true),
                ) {
                    "请输入 http:// 或 https:// 索引地址"
                }
                val response = withTimeout(INDEX_TIMEOUT_MS) { httpClient.get(trimmed) }
                require(response.status.value in 200..299) {
                    "获取引擎插件索引失败（HTTP ${response.status.value}）"
                }
                val text = response.readBytesBounded(MAX_INDEX_BYTES).decodeToString()
                json.decodeFromString(EnginePluginIndexDocument.serializer(), text)
            }
        }

    suspend fun installFromIndexEntry(
        entry: EnginePluginIndexEntry,
        versionEntry: EnginePluginVersionEntry? = null,
        hostVersionCode: Int = adapter.hostVersionCode,
    ): Result<EnginePluginInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val target = versionEntry
                ?: entry.recommendedVersion(
                    hostApiVersion = ENGINE_PLUGIN_API_VERSION,
                    hostVersionCode = hostVersionCode,
                    hostTarget = adapter.hostTarget,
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
            val artifact = target.resolveArtifact(adapter.hostTarget)
                ?: throw IllegalArgumentException(
                    "插件 v${target.version} 不支持当前平台 (${adapter.hostTarget.primaryTarget})",
                )
            val url = artifact.downloadUrl.trim()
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
            val expectedSha = artifact.sha256.trim().lowercase()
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
            ).getOrThrow()
        }
    }

    suspend fun installFromUrl(url: String): Result<EnginePluginInstallResult> =
        withContext(Dispatchers.IO) {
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
                installFromBytes(bytes).getOrThrow()
            }
        }

    suspend fun installFromBytes(
        bytes: ByteArray,
        expectedId: String? = null,
        expectedVersion: String? = null,
    ): Result<EnginePluginInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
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
        require(manifest.effectiveRuntime == adapter.hostTarget.runtime) {
            "插件运行时不兼容（插件 ${manifest.effectiveRuntime}，宿主 ${adapter.hostTarget.runtime}）"
        }
        val codeFile = adapter.validatePackage(entries, manifest)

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
            adapter.prepareExtractedVersion(tmpDir, manifest, codeFile)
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
            val rawCodeRel = manifest?.effectiveCodeFile ?: if (adapter.hostTarget.runtime == EnginePluginRuntime.JVM) {
                "engine.jar"
            } else {
                "classes.dex"
            }
            val codeRel = sanitizeZipEntryPath(rawCodeRel) ?: "classes.dex"
            val diskCodeHash = versionDir?.let { File(it, codeRel) }
                ?.takeIf { it.isFile }
                ?.let { runCatching { sha256Hex(it) }.getOrNull() }
            val loadedHash = loadedCodeHashes[pluginDir.name]
            val pendingUpdate = isLoaded && !pendingRemoval && diskCodeHash != null &&
                loadedHash != null && !diskCodeHash.equals(loadedHash, ignoreCase = true)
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

    private fun buildMergedConfig(pluginDir: File, manifest: EnginePluginManifest): Map<String, String> {
        val merged = LinkedHashMap<String, String>(manifest.defaultConfig)
        val configFile = File(pluginDir, CONFIG_FILE_NAME)
        if (configFile.isFile) {
            runCatching {
                val obj = json.parseToJsonElement(readUtf8(configFile)).jsonObject
                obj.forEach { (k, v) ->
                    if (v is JsonPrimitive) {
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

    companion object {
        const val ROOT_DIR_NAME = "engine_plugins"
        private const val VERSIONS_DIR_NAME = "versions"
        private const val ACTIVE_VERSION_FILE = "active"
        private const val PENDING_REMOVAL_FILE = "pending_removal"
        private const val CONFIG_FILE_NAME = "config.json"
        private const val INDEX_TIMEOUT_MS = 20_000L
        private const val INSTALL_TIMEOUT_MS = 60_000L
        private const val MAX_INDEX_BYTES = 2 * 1024 * 1024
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

        internal fun readUtf8(file: File): String =
            SystemFileSystem.source(Path(file.path)).buffered().use { it.readString() }

        internal fun writeUtf8(file: File, text: String) {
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
