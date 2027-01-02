package dev.koft.veladl.ui.platform

import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.util.Properties
import javax.swing.SwingUtilities

class DesktopPlatformActions(
    private val appDataDir: File,
    private val cacheDir: File,
) : PlatformActions {
    private val prefLock = Any()

    override val supportsDynamicColor: Boolean = false
    override val supportsDesktopWallpaperSync: Boolean = false
    override val supportsAppUpdateInstall: Boolean = true
    override val supportsEnginePlugins: Boolean = true
    override val supportsStorageModeSwitch: Boolean = false
    override val supportsBuiltinPlayerToggle: Boolean = false
    override val supportsCellularLimit: Boolean = false
    override val defaultUserAgent: String = "velaDL/0.3 (Desktop)"

    override fun appFilesDir(): File = File(appDataDir, "files").apply { mkdirs() }
    override fun appCacheDir(): File = cacheDir.apply { mkdirs() }

    override fun copyText(text: String, label: String): Boolean {
        if (text.isBlank()) return false
        return runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            true
        }.getOrDefault(false)
    }

    override fun readClipboardText(): String? = runCatching {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        val str = cb.getData(DataFlavor.stringFlavor) as? String
        str?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    override fun openUrl(url: String): Boolean = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else {
            false
        }
    }.getOrDefault(false)

    override fun hasPublicStorageAccess(): Boolean = true

    override fun requestPublicStorageAccess() = Unit

    override fun getPreference(namespace: String, key: String): String? = synchronized(prefLock) {
        val file = prefFile(namespace)
        if (!file.isFile) return null
        val props = Properties()
        runCatching { file.inputStream().use { props.load(it) } }
        props.getProperty(key)
    }

    override fun putPreference(namespace: String, key: String, value: String?) {
        synchronized(prefLock) {
            val file = prefFile(namespace)
            val props = Properties()
            if (file.isFile) runCatching { file.inputStream().use { props.load(it) } }
            if (value == null) props.remove(key) else props.setProperty(key, value)
            file.parentFile?.mkdirs()
            runCatching { file.outputStream().use { props.store(it, "velaDL") } }
        }
    }

    private fun prefFile(namespace: String): File =
        File(appDataDir, "prefs/${namespace.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.properties")

    override fun pickTorrentFile(onResult: (PickedFile?) -> Unit) {
        openNativeFileDialog("选择种子文件", listOf("torrent"), maxBytes = 10 * 1024 * 1024, onResult)
    }

    override fun pickPluginFile(onResult: (PickedFile?) -> Unit) {
        openNativeFileDialog("选择搜索源插件包", listOf("zip", "velaplugin"), maxBytes = 20 * 1024 * 1024, onResult)
    }

    override fun pickEnginePluginFile(onResult: (PickedFile?) -> Unit) {
        openNativeFileDialog("选择引擎插件包", listOf("zip"), maxBytes = 64 * 1024 * 1024, onResult)
    }

    override fun pickImageFile(onResult: (PickedFile?) -> Unit) {
        openNativeFileDialog("选择背景图片", listOf("png", "jpg", "jpeg", "webp"), maxBytes = 32 * 1024 * 1024, onResult)
    }

    override fun pickBackupForExport(
        suggestedName: String,
        onTargetReady: (suspend (String) -> Result<Unit>) -> Unit,
    ) {
        SwingUtilities.invokeLater {
            val dialog = FileDialog(null as Frame?, "导出备份", FileDialog.SAVE).apply {
                file = suggestedName
                isVisible = true
            }
            val dir = dialog.directory ?: return@invokeLater
            val name = dialog.file ?: return@invokeLater
            val target = File(dir, name)
            onTargetReady { content ->
                runCatching {
                    target.parentFile?.mkdirs()
                    target.writeText(content, Charsets.UTF_8)
                }
            }
        }
    }

    override fun pickBackupForImport(onResult: (Result<String>?) -> Unit) {
        SwingUtilities.invokeLater {
            val dialog = FileDialog(null as Frame?, "导入备份", FileDialog.LOAD).apply {
                setFilenameFilter { _, name -> name.endsWith(".json", ignoreCase = true) }
                isVisible = true
            }
            val dir = dialog.directory
            val name = dialog.file
            if (dir == null || name == null) {
                onResult(null)
                return@invokeLater
            }
            val target = File(dir, name)
            onResult(runCatching { target.readText(Charsets.UTF_8) })
        }
    }

    private fun openNativeFileDialog(
        title: String,
        extensions: List<String>,
        maxBytes: Int,
        onResult: (PickedFile?) -> Unit,
    ) {
        SwingUtilities.invokeLater {
            val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
                if (extensions.isNotEmpty()) {
                    setFilenameFilter { _, name ->
                        val lower = name.lowercase()
                        extensions.any { lower.endsWith(".$it") }
                    }
                }
                isVisible = true
            }
            val dir = dialog.directory
            val name = dialog.file
            if (dir == null || name == null) {
                onResult(null)
                return@invokeLater
            }
            val file = File(dir, name)
            val picked = runCatching {
                require(file.length() <= maxBytes) { "文件过大" }
                PickedFile(
                    name = file.name,
                    bytes = file.readBytes(),
                    uriString = file.toURI().toString(),
                )
            }.getOrNull()
            onResult(picked)
        }
    }
}
