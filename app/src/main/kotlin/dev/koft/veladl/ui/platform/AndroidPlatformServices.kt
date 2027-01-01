package dev.koft.veladl.ui.platform

import android.content.Context
import android.net.Uri
import dev.koft.veladl.data.backup.BackupManager
import dev.koft.veladl.data.backup.BackupRestoreReport
import dev.koft.veladl.data.backup.WebDavBackupFile
import dev.koft.veladl.data.backup.WebDavConfig
import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginIndexEntry
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.EnginePluginManager
import dev.koft.veladl.data.engineplugin.EnginePluginVersionEntry
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.ensureInitialized
import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.data.update.AppUpdateInstaller
import dev.koft.veladl.data.update.UpdateCheckResult
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.download.CellularDownloadGuard
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.network.NetworkMonitor
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.player.ActivePlaybackState
import dev.koft.veladl.player.ExternalPlayerLauncher
import dev.koft.veladl.player.InstalledVideoPlayer
import dev.koft.veladl.player.PlayerEpisodeItem
import dev.koft.veladl.player.PlayerLaunchResult
import dev.koft.veladl.player.PlayerRequest
import dev.koft.veladl.player.SubtitleSupport
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.service.TorrentForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

class AndroidPlatformServices(
    private val appContext: Context,
    private val downloadTaskManager: DownloadTaskManager,
    private val localStreamServer: LocalStreamServer,
    private val networkMonitor: NetworkMonitor,
    private val cellularDownloadGuard: CellularDownloadGuard,
    private val backupManager: BackupManager,
    private val enginePluginManager: EnginePluginManager,
    private val appUpdateChecker: AppUpdateChecker,
    private val appUpdateInstaller: AppUpdateInstaller,
) : PlatformServices {

    override val networkState: StateFlow<NetworkSnapshot> = networkMonitor.state

    override val backupPort: BackupPort = object : BackupPort {
        override val webDavConfigFlow: Flow<WebDavConfig> = backupManager.webDavConfigFlow
        override fun defaultBackupFileName(): String = backupManager.defaultBackupFileName()
        override fun isEncryptedBackup(rawJson: String): Boolean = backupManager.isEncryptedBackup(rawJson)
        override suspend fun exportToWriter(
            writer: suspend (String) -> Result<Unit>,
            passphrase: String?,
        ): Result<Unit> = runCatching {
            val json = backupManager.encodeCurrentBackup(passphrase)
            writer(json).getOrThrow()
        }
        override suspend fun restoreFromJson(rawJson: String, passphrase: String?): Result<BackupRestoreReport> =
            backupManager.restoreFromJson(rawJson, passphrase)
        override suspend fun saveWebDavConfig(config: WebDavConfig) = backupManager.saveWebDavConfig(config)
        override suspend fun testWebDav(config: WebDavConfig): Result<Unit> = backupManager.testWebDav(config)
        override suspend fun listWebDavBackups(config: WebDavConfig): Result<List<WebDavBackupFile>> =
            backupManager.listWebDavBackups(config)
        override suspend fun backupToWebDav(config: WebDavConfig, passphrase: String?): Result<WebDavBackupFile> =
            backupManager.backupToWebDav(config, passphrase)
        override suspend fun downloadWebDavBackup(config: WebDavConfig, file: WebDavBackupFile): Result<String> =
            backupManager.downloadWebDavBackup(config, file)
        override suspend fun deleteWebDavBackup(config: WebDavConfig, file: WebDavBackupFile): Result<Unit> =
            backupManager.deleteWebDavBackup(config, file)
    }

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
        override suspend fun installFromBytes(bytes: ByteArray, fileName: String): Result<EnginePluginInstallResult> {
            val tmp = File(appContext.cacheDir, "engine_plugin_${System.nanoTime()}.zip")
            return try {
                withContext(Dispatchers.IO) { tmp.writeBytes(bytes) }
                enginePluginManager.installFromUri(appContext.contentResolver, Uri.fromFile(tmp))
            } finally {
                runCatching { tmp.delete() }
            }
        }
        override suspend fun scheduleRemoval(pluginId: String) = enginePluginManager.scheduleRemoval(pluginId)
        override fun restartApp() = enginePluginManager.restartApp(appContext)
    }

    override val appUpdatePort: AppUpdatePort = object : AppUpdatePort {
        override val isChecking: StateFlow<Boolean> = appUpdateChecker.isChecking
        override val availableUpdate: StateFlow<AppReleaseInfo?> = appUpdateChecker.availableUpdate
        override val pendingAutoPrompt: StateFlow<AppReleaseInfo?> = appUpdateChecker.pendingAutoPrompt
        override val installState: StateFlow<AppUpdateInstallState> = appUpdateInstaller.state
        override fun onChannelChanged() = appUpdateChecker.onChannelChanged()
        override suspend fun checkManually(): UpdateCheckResult = appUpdateChecker.checkManually()
        override fun dismissAutoPrompt() = appUpdateChecker.dismissAutoPrompt()
        override suspend fun ignoreUpdate(tagName: String) = appUpdateChecker.ignoreUpdate(tagName)
        override suspend fun downloadAndInstall(release: AppReleaseInfo) =
            appUpdateInstaller.downloadAndInstall(release)
        override fun launchInstaller(apkFile: File) {
            appUpdateInstaller.launchInstaller(apkFile)
        }
        override fun openInstallPermissionSettings() = appUpdateInstaller.openInstallPermissionSettings()
        override fun resetInstallState() = appUpdateInstaller.reset()
    }

    override fun ensureBackgroundServiceRunning() {
        TorrentForegroundService.ensureRunning(appContext)
    }

    override suspend fun ensurePluginsInitialized(pluginManager: PluginManager) {
        pluginManager.ensureInitialized(appContext)
    }

    override fun onAppForegroundResumed(isPreparingPlayback: Boolean) {
        if (isPreparingPlayback || ActivePlaybackState.isInAppPlaybackActive()) return
        localStreamServer.clearBannerOnly()
    }

    override fun onTaskDeleted(infoHash: String) {
        if (localStreamServer.status.value.activeInfoHash == infoHash) {
            localStreamServer.clearBannerOnly()
        }
    }

    override suspend fun onCellularLimitChanged(limitMb: Int) {
        cellularDownloadGuard.onLimitChanged(limitMb)
    }

    override suspend fun listInstalledVideoPlayers(): List<InstalledVideoPlayer> =
        withContext(Dispatchers.IO) {
            ExternalPlayerLauncher.listInstalledVideoPlayers(appContext)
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
        val shouldUseBuiltin = useBuiltinPlayer && !forceExternal && targetFile.isVideo
        if (shouldUseBuiltin) {
            var directStreamUrl: String? = null
            val (sourceUri, isLocalFile) = if (completedLocalFile != null) {
                Uri.fromFile(completedLocalFile).toString() to true
            } else {
                val url = withContext(Dispatchers.IO) {
                    TorrentForegroundService.ensureRunning(appContext)
                    downloadTaskManager.preparePlaybackPriority(task.infoHash, targetFile.index, sequential)
                    val direct = downloadTaskManager.resolveDirectStreamUrl(task, targetFile.index)
                    directStreamUrl = direct
                    direct ?: localStreamServer.buildStreamUrl(
                        infoHash = task.infoHash,
                        fileIndex = targetFile.index,
                        fileName = targetFile.name,
                    )
                }
                url to false
            }

            val companionSubtitles = withContext(Dispatchers.IO) {
                val diskSubs = if (completedLocalFile != null) {
                    SubtitleSupport.discoverCompanionSubtitles(completedLocalFile)
                } else {
                    emptyList()
                }
                if (diskSubs.isNotEmpty()) {
                    diskSubs
                } else {
                    SubtitleSupport.discoverTaskCompanionSubtitles(
                        task = task,
                        targetVideo = targetFile,
                        allowStreamFallback = !isLocalFile && directStreamUrl == null,
                        resolveLocalFile = { subEntry ->
                            downloadTaskManager.resolveCompletedLocalFile(task, subEntry)
                        },
                        buildStreamUrl = { subEntry ->
                            localStreamServer.buildStreamUrl(
                                infoHash = task.infoHash,
                                fileIndex = subEntry.index,
                                fileName = subEntry.name,
                            )
                        },
                    )
                }
            }

            val episodes = task.files
                .filter { it.isVideo }
                .sortedBy { it.path.lowercase() }
                .map { video ->
                    PlayerEpisodeItem(
                        fileIndex = video.index,
                        fileName = video.name,
                        title = video.name.substringBeforeLast('.').ifBlank { video.name },
                        sizeBytes = video.sizeBytes,
                    )
                }

            val req = PlayerRequest(
                taskId = task.infoHash,
                fileIndex = targetFile.index,
                title = targetFile.name.substringBeforeLast('.').ifBlank { task.title },
                fileName = targetFile.name,
                sourceUri = sourceUri,
                isLocalFile = isLocalFile,
                sequentialStreaming = sequential,
                preferredExternalPackage = preferredPlayerPackage,
                subtitles = companionSubtitles,
                episodes = episodes,
            )
            ActivePlaybackState.markActive(task.infoHash, targetFile.index)
            val launched = runCatching {
                appContext.startActivity(req.toIntent(appContext))
            }.isSuccess
            if (!launched) {
                ActivePlaybackState.clear(task.infoHash, targetFile.index)
                if (!isLocalFile) {
                    downloadTaskManager.clearPlaybackPriority()
                }
                onNotice("启动内置播放器失败")
            }
            return
        }

        val result = if (completedLocalFile != null) {
            ExternalPlayerLauncher.launchFile(
                context = appContext,
                file = completedLocalFile,
                fileName = targetFile.name,
                preferredPackage = preferredPlayerPackage,
            )
        } else {
            val streamUrl = withContext(Dispatchers.IO) {
                TorrentForegroundService.ensureRunning(appContext)
                downloadTaskManager.preparePlaybackPriority(task.infoHash, targetFile.index, sequential)
                downloadTaskManager.resolveDirectStreamUrl(task, targetFile.index)
                    ?: localStreamServer.buildStreamUrl(
                        infoHash = task.infoHash,
                        fileIndex = targetFile.index,
                        fileName = targetFile.name,
                    )
            }
            ExternalPlayerLauncher.launchStream(
                context = appContext,
                streamUrl = streamUrl,
                fileName = targetFile.name,
                preferredPackage = preferredPlayerPackage,
            )
        }

        when (result) {
            PlayerLaunchResult.Launched -> localStreamServer.clearBannerOnly()
            is PlayerLaunchResult.NotFound -> {
                if (completedLocalFile == null) {
                    downloadTaskManager.clearPlaybackPriority()
                }
                localStreamServer.setHandoffBanner(
                    infoHash = null,
                    fileIndex = null,
                    fileName = null,
                    streamUrl = null,
                    title = result.message,
                    subtitle = "请先安装 VLC、mpv 或 MX Player",
                    isError = true,
                )
            }
        }
    }
}
