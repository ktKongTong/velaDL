package dev.koft.veladl.desktop.data

import dev.koft.veladl.data.plugin.BundledPluginSource

/**
 * Loads built-in QuickJS search plugins packaged into classpath resources by
 * `generateDesktopPluginList` (`plugins/index.txt` + `plugins/<id>/<file>`).
 */
class DesktopBundledPluginSource : BundledPluginSource {
    private val manifestMap: Map<String, List<String>> by lazy {
        val indexStream = javaClass.getResourceAsStream("/$ROOT/index.txt") ?: return@lazy emptyMap()
        indexStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            buildMap {
                lines.forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty()) return@forEach
                    val colon = line.indexOf(':')
                    if (colon <= 0) return@forEach
                    val id = line.substring(0, colon).trim()
                    val files = line.substring(colon + 1)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    if (id.isNotEmpty() && files.isNotEmpty()) {
                        put(id, files)
                    }
                }
            }
        }
    }

    override fun listPluginIds(): List<String> = manifestMap.keys.sorted()

    override fun listFiles(pluginId: String): List<String> = manifestMap[pluginId].orEmpty()

    override fun readBytes(pluginId: String, fileName: String): ByteArray? =
        runCatching {
            javaClass.getResourceAsStream("/$ROOT/$pluginId/$fileName")?.use { it.readBytes() }
        }.getOrNull()

    private companion object {
        const val ROOT = "plugins"
    }
}
