package dev.koft.veladl.desktop.platform

import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginIndexEntry
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.EnginePluginVersionEntry
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.data.engineplugin.SharedEnginePluginManager
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.desktop.data.DesktopBundledPluginSource
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.player.InstalledVideoPlayer
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.ui.platform.AppUpdatePort
import dev.koft.veladl.ui.platform.BackupPort
import dev.koft.veladl.ui.platform.EnginePluginPort
import dev.koft.veladl.ui.platform.PlatformServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File

class DesktopAppRestartController {
    @Volatile
    var onRestart: (() -> Unit)? = null

    fun restart() {
        onRestart?.invoke()
    }
}

class DesktopPlatformServices(
    private val platformInfo: DesktopPlatformInfo,
    private val bundledPlugins: DesktopBundledPluginSource,
    private val taskManager: DownloadTaskManager,
    private val streamServer: LocalStreamServer,
    private val enginePluginManager: SharedEnginePluginManager,
    private val restartController: DesktopAppRestartController,
    override val backupPort: BackupPort,
    override val appUpdatePort: AppUpdatePort,
) : PlatformServices {

    override val networkState: StateFlow<NetworkSnapshot> = MutableStateFlow(NetworkSnapshot.DESKTOP_DEFAULT)
    override val enginePluginPort: EnginePluginPort = object : EnginePluginPort {
        override val hostTarget: EngineHostTarget = enginePluginManager.hostTarget
        override val pluginsFlow: StateFlow<List<InstalledEnginePlugin>> = enginePluginManager.pluginsFlow
        override val restartRequiredFlow: StateFlow<Boolean> = enginePluginManager.restartRequiredFlow
        override suspend fun fetchIndex(indexUrl: String): Result<EnginePluginIndexDocument> =
            enginePluginManager.fetchIndex(indexUrl)
        override suspend fun installFromIndexEntry(
            entry: EnginePluginIndexEntry,
            versionEntry: EnginePluginVersionEntry?,
        ): Result<EnginePluginInstallResult> =
            enginePluginManager.installFromIndexEntry(entry, versionEntry)
        override suspend fun installFromUrl(url: String): Result<EnginePluginInstallResult> =
            enginePluginManager.installFromUrl(url)
        override suspend fun installFromBytes(bytes: ByteArray, fileName: String): Result<EnginePluginInstallResult> =
            enginePluginManager.installFromBytes(bytes)
        override suspend fun scheduleRemoval(pluginId: String) = enginePluginManager.scheduleRemoval(pluginId)
        override fun restartApp() = restartController.restart()
    }

    override fun ensureBackgroundServiceRunning() = Unit

    override suspend fun ensurePluginsInitialized(pluginManager: PluginManager) {
        pluginManager.ensureInitialized(
            storageDir = DesktopPlatformPaths.pluginsStorageDir(platformInfo.appDataDir),
            bundled = bundledPlugins,
        )
    }

    override fun onAppForegroundResumed(isPreparingPlayback: Boolean) = Unit

    override fun onTaskDeleted(infoHash: String) = Unit

    override suspend fun onCellularLimitChanged(limitMb: Int) = Unit

    override suspend fun listInstalledVideoPlayers(): List<InstalledVideoPlayer> = withContext(Dispatchers.IO) {
        DesktopSystemActions.detectExternalPlayers().map {
            InstalledVideoPlayer(packageName = it.id, label = it.label)
        }
    }

    override suspend fun playTaskFile(
        task: DownloadTask,
        targetFile: TorrentFileEntry,
        completedLocalFile: File?,
        forceExternal: Boolean,
        sequential: Boolean,
        useBuiltinPlayer: Boolean,
        preferredPlayerPackage: String,
        onNotice: (String) -> Unit,
    ) {
        val opened = if (completedLocalFile != null && completedLocalFile.isFile) {
            withContext(Dispatchers.IO) { openLocalFile(completedLocalFile, preferredPlayerPackage) }
        } else {
            val streamUrl = withContext(Dispatchers.IO) {
                taskManager.preparePlaybackPriority(task.infoHash, targetFile.index, sequential)
                taskManager.resolveDirectStreamUrl(task, targetFile.index)
                    ?: streamServer.buildStreamUrl(
                        infoHash = task.infoHash,
                        fileIndex = targetFile.index,
                        fileName = targetFile.name,
                    )
            }
            withContext(Dispatchers.IO) { openStreamUrl(streamUrl, preferredPlayerPackage) }
        }
        if (!opened) {
            onNotice("未能启动外部播放器，请确认已安装 Infuse / IINA / VLC / mpv / Movist Pro")
        }
    }

    private fun resolvePlayerAppPath(preferred: String): String? {
        val players = DesktopSystemActions.detectExternalPlayers()
        if (players.isEmpty()) return null
        val key = preferred.trim().lowercase()
        if (key.isNotEmpty()) {
            players.firstOrNull {
                it.id.equals(key, ignoreCase = true) || it.label.equals(key, ignoreCase = true)
            }?.let { return it.appPath }
        }
        return players.first().appPath
    }

    private fun openLocalFile(file: File, preferred: String): Boolean = runCatching {
        val os = System.getProperty("os.name").lowercase()
        if ("mac" in os || "darwin" in os) {
            val appPath = resolvePlayerAppPath(preferred)
            if (appPath != null) {
                val code = ProcessBuilder("open", "-a", appPath, file.absolutePath).start().waitFor()
                if (code == 0) return@runCatching true
            }
            return@runCatching ProcessBuilder("open", file.absolutePath).start().waitFor() == 0
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(file)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    private fun openStreamUrl(url: String, preferred: String): Boolean = runCatching {
        val os = System.getProperty("os.name").lowercase()
        if ("mac" in os || "darwin" in os) {
            // Never fall back to `open <http-url>`, which sends the stream URL to the default browser.
            val appPath = resolvePlayerAppPath(preferred) ?: return@runCatching false
            return@runCatching ProcessBuilder("open", "-a", appPath, url).start().waitFor() == 0
        }
        false
    }.getOrDefault(false)
}
