package dev.koft.veladl.desktop.platform

import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import javax.swing.JFileChooser

enum class DesktopOs {
    MACOS,
    WINDOWS,
    LINUX,
    OTHER,
}

data class DesktopPlatformInfo(
    val os: DesktopOs,
    val osName: String,
    val osVersion: String,
    val arch: String,
    val jvmVersion: String,
    val appDataDir: File,
    val defaultDownloadDir: File,
) {
    val targetSlug: String
        get() = when (os) {
            DesktopOs.MACOS -> if (isArm64) "macos-arm64" else "macos-x64"
            DesktopOs.WINDOWS -> if (isArm64) "windows-arm64" else "windows-x64"
            DesktopOs.LINUX -> if (isArm64) "linux-arm64" else "linux-x64"
            DesktopOs.OTHER -> "jvm-unknown"
        }

    val isArm64: Boolean
        get() = arch.equals("aarch64", ignoreCase = true) || arch.equals("arm64", ignoreCase = true)
}

object DesktopPlatformPaths {
    private const val APP_NAME = "velaDL"

    fun detectOs(osName: String = System.getProperty("os.name").orEmpty()): DesktopOs {
        val lower = osName.lowercase()
        return when {
            "mac" in lower || "darwin" in lower -> DesktopOs.MACOS
            "win" in lower -> DesktopOs.WINDOWS
            "linux" in lower -> DesktopOs.LINUX
            else -> DesktopOs.OTHER
        }
    }

    fun resolveAppDataDir(
        os: DesktopOs = detectOs(),
        userHome: String = System.getProperty("user.home").orEmpty(),
        env: Map<String, String> = System.getenv(),
    ): File = when (os) {
        DesktopOs.MACOS -> File(userHome, "Library/Application Support/$APP_NAME")
        DesktopOs.WINDOWS -> {
            val appData = env["APPDATA"]?.takeIf { it.isNotBlank() } ?: "$userHome/AppData/Roaming"
            File(appData, APP_NAME)
        }
        DesktopOs.LINUX, DesktopOs.OTHER -> {
            val xdg = env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() } ?: "$userHome/.local/share"
            File(xdg, APP_NAME)
        }
    }

    fun resolveDefaultDownloadDir(
        userHome: String = System.getProperty("user.home").orEmpty(),
    ): File = File(userHome, "Downloads/$APP_NAME")

    fun currentInfo(): DesktopPlatformInfo {
        val osName = System.getProperty("os.name").orEmpty()
        val os = detectOs(osName)
        return DesktopPlatformInfo(
            os = os,
            osName = osName,
            osVersion = System.getProperty("os.version").orEmpty(),
            arch = System.getProperty("os.arch").orEmpty(),
            jvmVersion = System.getProperty("java.version").orEmpty(),
            appDataDir = resolveAppDataDir(os),
            defaultDownloadDir = resolveDefaultDownloadDir(),
        )
    }

    fun databaseFile(appDataDir: File): File = File(appDataDir, "vela.db")

    fun preferencesFile(appDataDir: File): File = File(appDataDir, "vela_settings.preferences_pb")

    fun pluginsStorageDir(appDataDir: File): File = appDataDir

    fun fastResumeDir(appDataDir: File): File = File(appDataDir, "fastresume")
}

data class DetectedExternalPlayer(
    val id: String,
    val label: String,
    val appPath: String,
)

object DesktopSystemActions {
    fun openInFileManager(target: File): Result<Unit> = runCatching {
        val resolved = if (target.exists()) target else target.parentFile ?: target
        val os = DesktopPlatformPaths.detectOs()
        when (os) {
            DesktopOs.MACOS -> {
                val args = if (resolved.isFile) listOf("open", "-R", resolved.absolutePath) else listOf("open", resolved.absolutePath)
                ProcessBuilder(args).start()
            }
            DesktopOs.WINDOWS -> {
                val args = if (resolved.isFile) {
                    listOf("explorer.exe", "/select,", resolved.absolutePath)
                } else {
                    listOf("explorer.exe", resolved.absolutePath)
                }
                ProcessBuilder(args).start()
            }
            DesktopOs.LINUX, DesktopOs.OTHER -> {
                val dir = if (resolved.isFile) resolved.parentFile ?: resolved else resolved
                ProcessBuilder("xdg-open", dir.absolutePath).start()
            }
        }
        Unit
    }

    fun openUrl(url: String): Result<Unit> = runCatching {
        val os = DesktopPlatformPaths.detectOs()
        when {
            os == DesktopOs.MACOS -> {
                ProcessBuilder("open", url).start()
            }
            Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE) -> {
                Desktop.getDesktop().browse(URI(url))
            }
            os == DesktopOs.WINDOWS -> {
                ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start()
            }
            else -> {
                ProcessBuilder("xdg-open", url).start()
            }
        }
        Unit
    }

    fun detectExternalPlayers(): List<DetectedExternalPlayer> {
        if (DesktopPlatformPaths.detectOs() != DesktopOs.MACOS) return emptyList()
        val candidates = listOf(
            DetectedExternalPlayer("iina", "IINA", "/Applications/IINA.app"),
            DetectedExternalPlayer("infuse", "Infuse", "/Applications/Infuse.app"),
            DetectedExternalPlayer("vlc", "VLC", "/Applications/VLC.app"),
            DetectedExternalPlayer("mpv", "mpv", "/Applications/mpv.app"),
            DetectedExternalPlayer("movist", "Movist Pro", "/Applications/Movist Pro.app"),
        )
        return candidates.filter { File(it.appPath).exists() }
    }

    fun openMediaUrl(url: String, preferredAppPath: String? = null): Result<Unit> = runCatching {
        val os = DesktopPlatformPaths.detectOs()
        when {
            os == DesktopOs.MACOS && !preferredAppPath.isNullOrBlank() && File(preferredAppPath).exists() -> {
                ProcessBuilder("open", "-a", preferredAppPath, url).start()
            }
            os == DesktopOs.MACOS -> {
                ProcessBuilder("open", url).start()
            }
            os == DesktopOs.WINDOWS -> {
                val uri = runCatching { URI(url) }.getOrNull()
                if (uri?.scheme.equals("file", ignoreCase = true) && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(File(uri!!))
                } else {
                    // Never invoke cmd.exe /c start because filenames may contain '&' or shell metacharacters.
                    ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start()
                }
            }
            else -> {
                ProcessBuilder("xdg-open", url).start()
            }
        }
        Unit
    }

    fun pickFile(title: String, extensions: List<String>): File? {
        val os = DesktopPlatformPaths.detectOs()
        if (os == DesktopOs.MACOS) {
            val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
            val normalized = extensions.map { it.lowercase().removePrefix(".") }.toSet()
            dialog.setFilenameFilter { _, name ->
                normalized.isEmpty() || normalized.any { name.lowercase().endsWith(".$it") }
            }
            dialog.isVisible = true
            val dir = dialog.directory ?: return null
            val file = dialog.file ?: return null
            return File(dir, file)
        }
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.FILES_ONLY
        }
        return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    fun pickDirectory(title: String, initialDir: File? = null): File? {
        val os = DesktopPlatformPaths.detectOs()
        if (os == DesktopOs.MACOS) {
            System.setProperty("apple.awt.fileDialogForDirectories", "true")
            return try {
                val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
                    if (initialDir != null && initialDir.isDirectory) {
                        directory = initialDir.absolutePath
                    }
                }
                dialog.isVisible = true
                val dir = dialog.directory ?: return null
                val file = dialog.file ?: return null
                File(dir, file)
            } finally {
                System.setProperty("apple.awt.fileDialogForDirectories", "false")
            }
        }
        val chooser = JFileChooser(initialDir).apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }
}
