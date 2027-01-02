package dev.koft.veladl.data.engineplugin

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import dalvik.system.DexClassLoader
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.plugin.EngineHostContext
import dev.koft.veladl.engine.plugin.EnginePluginEntry
import dev.koft.veladl.engine.plugin.HostPlatformContext
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Android DEX engine plugin manager backed by [SharedEnginePluginManager].
 * Supports both legacy v1 (`abi`, `classes.dex`, flat `dlengine.json`) and v2 multi-platform packages.
 */
class EnginePluginManager(
    private val context: Context,
    httpClient: HttpClient,
    json: Json,
    settingsRepository: SettingsRepository,
    private val onBeforeRestart: (suspend () -> Unit)? = null,
) {
    private val adapter = AndroidDexEngineAdapter(context.applicationContext)
    private val core = SharedEnginePluginManager(
        rootDirProvider = { File(context.filesDir, SharedEnginePluginManager.ROOT_DIR_NAME) },
        httpClient = httpClient,
        json = json,
        settingsRepository = settingsRepository,
        adapter = adapter,
    )

    val hostTarget: EngineHostTarget
        get() = core.hostTarget

    val pluginsFlow: StateFlow<List<InstalledEnginePlugin>> = core.pluginsFlow
    val restartRequiredFlow: StateFlow<Boolean> = core.restartRequiredFlow

    private val restarting = AtomicBoolean(false)
    private val restartScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun initializeAndLoad(engineRegistry: EngineRegistry) = core.initializeAndLoad(engineRegistry)

    suspend fun installFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Result<EnginePluginInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("无法读取所选文件")
            core.installFromBytes(bytes).getOrThrow()
        }
    }

    suspend fun fetchIndex(indexUrl: String): Result<EnginePluginIndexDocument> =
        core.fetchIndex(indexUrl)

    suspend fun installFromIndexEntry(
        entry: EnginePluginIndexEntry,
        versionEntry: EnginePluginVersionEntry? = null,
        hostVersionCode: Int = BuildConfig.VERSION_CODE,
    ): Result<EnginePluginInstallResult> =
        core.installFromIndexEntry(entry, versionEntry, hostVersionCode)

    suspend fun installFromUrl(url: String): Result<EnginePluginInstallResult> =
        core.installFromUrl(url)

    internal suspend fun installFromBytes(
        bytes: ByteArray,
        expectedId: String? = null,
        expectedVersion: String? = null,
    ): EnginePluginInstallResult = core.installFromBytes(bytes, expectedId, expectedVersion).getOrThrow()

    suspend fun scheduleRemoval(pluginId: String) = core.scheduleRemoval(pluginId)

    fun refreshPluginsList() = core.refreshPluginsList()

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
            restarting.set(false)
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

    companion object {
        private const val TAG = "EnginePluginManager"
        private const val GRACEFUL_SHUTDOWN_TIMEOUT_MS = 3_000L
        const val MAX_PACKAGE_BYTES = SharedEnginePluginManager.MAX_PACKAGE_BYTES

        internal fun sanitizeZipEntryPath(rawName: String): String? =
            SharedEnginePluginManager.sanitizeZipEntryPath(rawName)
    }
}

private class AndroidDexEngineAdapter(
    private val appContext: Context,
) : EnginePluginRuntimeAdapter {
    override val hostTarget: EngineHostTarget =
        EngineHostTarget.forAndroidAbis(Build.SUPPORTED_ABIS.orEmpty().toList())

    override val hostVersionCode: Int = BuildConfig.VERSION_CODE

    override fun validatePackage(entries: Map<String, ByteArray>, manifest: EnginePluginManifest): String {
        val matchedAbi = pickSupportedAbi(manifest)
            ?: throw IllegalArgumentException("插件不支持当前设备架构 (${Build.SUPPORTED_ABIS.joinToString()})")
        val codeFile = SharedEnginePluginManager.sanitizeZipEntryPath(manifest.effectiveCodeFile)
            ?: throw IllegalArgumentException("无效的代码文件路径: ${manifest.effectiveCodeFile}")
        require(entries.containsKey(codeFile)) { "插件包缺少 $codeFile" }
        val abiPrefix = "lib/$matchedAbi/"
        require(entries.keys.any { it.startsWith(abiPrefix) && it.endsWith(".so") }) {
            "插件包缺少 $abiPrefix 下的原生库 (.so)"
        }
        return codeFile
    }

    override fun prepareExtractedVersion(versionDir: File, manifest: EnginePluginManifest, codeFile: String) {
        val matchedAbi = pickSupportedAbi(manifest) ?: return
        File(versionDir, codeFile).setReadOnly()
        File(versionDir, "lib/$matchedAbi").listFiles { f -> f.isFile && f.name.endsWith(".so") }?.forEach {
            it.setReadOnly()
        }
    }

    override fun loadEngine(request: EngineRuntimeLoadRequest): LoadedEngineHandle {
        val abi = pickSupportedAbi(request.manifest)
            ?: throw IllegalStateException("不支持的 ABI：${request.manifest.abi.ifEmpty { request.manifest.targets }.joinToString()}")
        val dexFile = File(request.versionDir, request.codeFile)
        require(dexFile.isFile) { "${request.codeFile} 缺失" }
        val nativeLibDir = File(request.versionDir, "lib/$abi")
        require(nativeLibDir.isDirectory) { "lib/$abi 目录缺失" }

        // Android 14+ requires DCL code files to be read-only before DexClassLoader loads them.
        dexFile.setReadOnly()
        nativeLibDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }?.forEach { so ->
            so.setReadOnly()
        }

        val classLoader = DexClassLoader(
            dexFile.absolutePath,
            null,
            nativeLibDir.absolutePath,
            appContext.classLoader,
        )
        val entryClass = classLoader.loadClass(request.manifest.entryClass)
        val entry = entryClass.getDeclaredConstructor().newInstance() as EnginePluginEntry
        val host = object : EngineHostContext {
            override val platform: HostPlatformContext = HostPlatformContext(appContext)
            override val config: Map<String, String> = request.config
            override val storageMode = request.storageMode
            override val downloadLimitKbps: Int = request.downloadLimitKbps
            override val uploadLimitKbps: Int = request.uploadLimitKbps
            override val pluginDir: File = request.pluginDir
            override val nativeLibDir: File? = nativeLibDir.takeIf { it.isDirectory }
        }
        val engine = entry.createEngine(host)
        return LoadedEngineHandle(
            engine = engine,
            codeHash = SharedEnginePluginManager.sha256Hex(dexFile),
            classLoader = classLoader,
        )
    }

    private fun pickSupportedAbi(manifest: EnginePluginManifest): String? {
        val deviceAbis = Build.SUPPORTED_ABIS.orEmpty()
        if (deviceAbis.isEmpty()) return null
        if (manifest.abi.isNotEmpty()) {
            return deviceAbis.firstOrNull { abi ->
                manifest.abi.any { it.equals(abi, ignoreCase = true) }
            }
        }
        if (manifest.targets.isNotEmpty()) {
            val mappedAbis = manifest.targets.mapNotNull { target ->
                val lower = target.trim().lowercase()
                if (lower == EnginePluginRuntime.DEX) return deviceAbis.firstOrNull()
                EngineHostTarget.targetToAbi(lower)
            }
            return deviceAbis.firstOrNull { abi ->
                mappedAbis.any { it.equals(abi, ignoreCase = true) }
            }
        }
        return null
    }

    override fun logInfo(message: String) {
        Log.i(TAG, message)
    }

    override fun logWarn(message: String) {
        Log.w(TAG, message)
    }

    override fun logError(message: String, error: Throwable?) {
        Log.e(TAG, message, error)
    }

    companion object {
        private const val TAG = "EnginePluginManager"
    }
}
