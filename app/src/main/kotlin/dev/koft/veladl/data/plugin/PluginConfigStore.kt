package dev.koft.veladl.data.plugin

import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.json.Json

/**
 * Stores each plugin's user configuration as `config.json` inside the plugin's private directory.
 */
internal object PluginConfigStore {
    const val CONFIG_FILE_NAME = "config.json"

    fun read(path: Path, json: Json): PluginSourceOverride? {
        if (SystemFileSystem.metadataOrNull(path)?.isRegularFile != true) return null
        return runCatching {
            val text = SystemFileSystem.source(path).buffered().use { it.readString() }
            json.decodeFromString(PluginSourceOverride.serializer(), text)
        }.getOrNull()
    }

    fun write(path: Path, override: PluginSourceOverride, json: Json) {
        path.parent?.let { SystemFileSystem.createDirectories(it) }
        val encoded = json.encodeToString(PluginSourceOverride.serializer(), override)
        SystemFileSystem.sink(path).buffered().use { it.writeString(encoded) }
    }
}
