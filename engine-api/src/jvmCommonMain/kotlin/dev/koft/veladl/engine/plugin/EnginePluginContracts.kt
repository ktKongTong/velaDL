package dev.koft.veladl.engine.plugin

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.engine.DownloadEngine
import java.io.File

/**
 * Platform-specific host handle passed via [EngineHostContext.platform].
 * On Android it exposes the application `Context`; on desktop JVM it is empty.
 */
expect class HostPlatformContext

/**
 * Unified host context supplied to dynamically loaded [EnginePluginEntry] implementations.
 */
interface EngineHostContext {
    val platform: HostPlatformContext
    val config: Map<String, String>
    val storageMode: DownloadStorageMode
    val downloadLimitKbps: Int
    val uploadLimitKbps: Int
    val pluginDir: File
    val nativeLibDir: File?
}

/**
 * Unified entry point implemented by external download engine plugin packages.
 */
interface EnginePluginEntry {
    fun createEngine(host: EngineHostContext): DownloadEngine
}
