package dev.koft.veladl.desktop.engine

import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginManifest
import dev.koft.veladl.data.engineplugin.EnginePluginRuntime
import dev.koft.veladl.data.engineplugin.EnginePluginRuntimeAdapter
import dev.koft.veladl.data.engineplugin.EngineRuntimeLoadRequest
import dev.koft.veladl.data.engineplugin.LoadedEngineHandle
import dev.koft.veladl.data.engineplugin.SharedEnginePluginManager
import dev.koft.veladl.desktop.platform.DesktopPlatformInfo
import dev.koft.veladl.engine.plugin.EngineHostContext
import dev.koft.veladl.engine.plugin.EnginePluginEntry
import dev.koft.veladl.engine.plugin.HostPlatformContext
import java.io.File
import java.net.URLClassLoader
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Desktop JVM runtime adapter that loads `runtime: "jvm"` engine plugin packages via [URLClassLoader].
 * Pure-JVM plugins may omit `targets` or specify `["jvm"]`; native-backed plugins specify exact
 * `<os>-<arch>` targets (e.g. `["macos-arm64"]`) and optional `native/<target>/` libraries.
 */
class JvmEnginePluginAdapter(
    platformInfo: DesktopPlatformInfo,
    override val hostVersionCode: Int,
) : EnginePluginRuntimeAdapter {
    override val hostTarget: EngineHostTarget =
        EngineHostTarget.forDesktop(osName = platformInfo.osName, arch = platformInfo.arch)

    override fun validatePackage(entries: Map<String, ByteArray>, manifest: EnginePluginManifest): String {
        require(manifest.effectiveRuntime == EnginePluginRuntime.JVM) {
            "插件运行时不兼容（插件 ${manifest.effectiveRuntime}，宿主 ${EnginePluginRuntime.JVM}）"
        }
        require(isTargetSupported(manifest)) {
            "插件不支持当前平台 (${hostTarget.primaryTarget})，支持：${manifest.targets.joinToString()}"
        }
        val codeFile = SharedEnginePluginManager.sanitizeZipEntryPath(manifest.effectiveCodeFile)
            ?: throw IllegalArgumentException("无效的代码文件路径: ${manifest.effectiveCodeFile}")
        require(codeFile.endsWith(".jar", ignoreCase = true)) {
            "桌面端引擎插件代码文件必须为 .jar（当前：$codeFile）"
        }
        require(entries.containsKey(codeFile)) { "插件包缺少 $codeFile" }
        return codeFile
    }

    override fun loadEngine(request: EngineRuntimeLoadRequest): LoadedEngineHandle {
        val manifest = request.manifest
        require(manifest.effectiveRuntime == EnginePluginRuntime.JVM) {
            "插件运行时不兼容（插件 ${manifest.effectiveRuntime}，宿主 ${EnginePluginRuntime.JVM}）"
        }
        require(isTargetSupported(manifest)) {
            "插件不支持当前平台 (${hostTarget.primaryTarget})，支持：${manifest.targets.joinToString()}"
        }
        val jarFile = File(request.versionDir, request.codeFile)
        require(jarFile.isFile) { "${request.codeFile} 缺失" }

        val nativeLibDir = File(request.versionDir, "native/${hostTarget.primaryTarget}")
            .takeIf { it.isDirectory }
        val classLoader = URLClassLoader(arrayOf(jarFile.toURI().toURL()), this::class.java.classLoader)
        return try {
            val entryClass = classLoader.loadClass(manifest.entryClass)
            val entry = entryClass.getDeclaredConstructor().newInstance() as EnginePluginEntry
            val host = object : EngineHostContext {
                override val platform: HostPlatformContext = HostPlatformContext()
                override val config: Map<String, String> = request.config
                override val storageMode = request.storageMode
                override val downloadLimitKbps: Int = request.downloadLimitKbps
                override val uploadLimitKbps: Int = request.uploadLimitKbps
                override val pluginDir: File = request.pluginDir
                override val nativeLibDir: File? = nativeLibDir
            }
            val engine = entry.createEngine(host)
            LoadedEngineHandle(
                engine = engine,
                codeHash = SharedEnginePluginManager.sha256Hex(jarFile),
                classLoader = classLoader,
            )
        } catch (t: Throwable) {
            runCatching { classLoader.close() }
            throw t
        }
    }

    private fun isTargetSupported(manifest: EnginePluginManifest): Boolean {
        if (manifest.targets.isEmpty()) return true
        val allowed = manifest.targets.map { it.trim().lowercase() }.toSet()
        if (EnginePluginRuntime.JVM in allowed) return true
        return hostTarget.targets.any { it.lowercase() in allowed }
    }

    override fun logInfo(message: String) {
        LOGGER.info(message)
    }

    override fun logWarn(message: String) {
        LOGGER.warning(message)
    }

    override fun logError(message: String, error: Throwable?) {
        LOGGER.log(Level.SEVERE, message, error)
    }

    companion object {
        private val LOGGER = Logger.getLogger("JvmEnginePluginAdapter")
    }
}
