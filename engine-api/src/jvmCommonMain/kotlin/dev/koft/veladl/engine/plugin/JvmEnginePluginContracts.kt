package dev.koft.veladl.engine.plugin

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.engine.DownloadEngine
import java.io.File

/**
 * Pure-JVM host context supplied to dynamically loaded desktop [JvmEnginePluginEntry] packages.
 */
interface JvmEngineHostContext {
    val config: Map<String, String>
    val storageMode: DownloadStorageMode
    val downloadLimitKbps: Int
    val uploadLimitKbps: Int
    val pluginDir: File
    val nativeLibDir: File?
}

/**
 * Entry point implemented by JVM (`runtime: "jvm"`) download engine plugin packages.
 */
interface JvmEnginePluginEntry {
    fun createEngine(host: JvmEngineHostContext): DownloadEngine
}
