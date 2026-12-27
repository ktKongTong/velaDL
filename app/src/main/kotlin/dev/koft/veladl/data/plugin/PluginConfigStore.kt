package dev.koft.veladl.data.plugin

import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Stores each plugin's user configuration as `config.json` inside the plugin's private directory.
 */
internal object PluginConfigStore {
    const val CONFIG_FILE_NAME = "config.json"

    fun read(file: File, json: Json): PluginSourceOverride? {
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(PluginSourceOverride.serializer(), file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun write(file: File, override: PluginSourceOverride, json: Json) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(PluginSourceOverride.serializer(), override), Charsets.UTF_8)
    }
}
