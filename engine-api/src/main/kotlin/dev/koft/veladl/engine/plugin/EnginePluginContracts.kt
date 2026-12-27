package dev.koft.veladl.engine.plugin

import android.content.Context
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.engine.DownloadEngine
import java.io.File

const val ENGINE_PLUGIN_API_VERSION = 1

/**
 * Host context supplied to dynamically loaded [EnginePluginEntry] implementations.
 */
interface EngineHostContext {
    val context: Context
    val config: Map<String, String>
    val storageMode: DownloadStorageMode
    val downloadLimitKbps: Int
    val uploadLimitKbps: Int
    val pluginDir: File
}

/**
 * Entry point implemented by external download engine plugin packages.
 */
interface EnginePluginEntry {
    fun createEngine(host: EngineHostContext): DownloadEngine
}
