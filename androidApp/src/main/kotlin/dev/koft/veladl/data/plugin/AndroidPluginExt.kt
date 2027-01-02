package dev.koft.veladl.data.plugin

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class AssetBundledPluginSource(private val assets: AssetManager) : BundledPluginSource {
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

suspend fun PluginRegistry.ensureInitialized(context: Context, json: Json): Boolean =
    ensureInitialized(
        storageDir = context.applicationContext.filesDir,
        bundled = AssetBundledPluginSource(context.applicationContext.assets),
        json = json,
    )

suspend fun PluginManager.ensureInitialized(context: Context): Boolean =
    registry.ensureInitialized(context, jsonCodec())

suspend fun PluginManager.installFromUri(
    contentResolver: ContentResolver,
    uri: Uri,
): Result<PluginInstallResult> = withContext(Dispatchers.IO) {
    runCatching {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("无法读取所选文件")
        installFromBytes(bytes)
    }
}
