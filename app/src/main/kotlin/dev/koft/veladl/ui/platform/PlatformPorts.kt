package dev.koft.veladl.ui.platform

import dev.koft.veladl.data.backup.BackupRestoreReport
import dev.koft.veladl.data.backup.WebDavBackupFile
import dev.koft.veladl.data.backup.WebDavConfig
import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginIndexEntry
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.EnginePluginVersionEntry
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.data.update.UpdateCheckResult
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.player.InstalledVideoPlayer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

interface BackupPort {
    val webDavConfigFlow: Flow<WebDavConfig>
    fun defaultBackupFileName(): String
    fun isEncryptedBackup(rawJson: String): Boolean
    suspend fun exportToWriter(
        writer: suspend (String) -> Result<Unit>,
        passphrase: String?,
    ): Result<Unit>
    suspend fun restoreFromJson(rawJson: String, passphrase: String?): Result<BackupRestoreReport>
    suspend fun saveWebDavConfig(config: WebDavConfig)
    suspend fun testWebDav(config: WebDavConfig): Result<Unit>
    suspend fun listWebDavBackups(config: WebDavConfig): Result<List<WebDavBackupFile>>
    suspend fun backupToWebDav(config: WebDavConfig, passphrase: String?): Result<WebDavBackupFile>
    suspend fun downloadWebDavBackup(config: WebDavConfig, file: WebDavBackupFile): Result<String>
    suspend fun deleteWebDavBackup(config: WebDavConfig, file: WebDavBackupFile): Result<Unit>
}

interface EnginePluginPort {
    val hostTarget: EngineHostTarget
    val pluginsFlow: StateFlow<List<InstalledEnginePlugin>>
    val restartRequiredFlow: StateFlow<Boolean>
    suspend fun fetchIndex(indexUrl: String): Result<EnginePluginIndexDocument>
    suspend fun installFromIndexEntry(
        entry: EnginePluginIndexEntry,
        versionEntry: EnginePluginVersionEntry?,
    ): Result<EnginePluginInstallResult>
    suspend fun installFromUrl(url: String): Result<EnginePluginInstallResult>
    suspend fun installFromBytes(bytes: ByteArray, fileName: String): Result<EnginePluginInstallResult>
    suspend fun scheduleRemoval(pluginId: String)
    fun restartApp()
}

interface AppUpdatePort {
    val isChecking: StateFlow<Boolean>
    val availableUpdate: StateFlow<AppReleaseInfo?>
    val pendingAutoPrompt: StateFlow<AppReleaseInfo?>
    val installState: StateFlow<AppUpdateInstallState>
    fun onChannelChanged()
    suspend fun checkManually(): UpdateCheckResult
    fun dismissAutoPrompt()
    suspend fun ignoreUpdate(tagName: String)
    suspend fun downloadAndInstall(release: AppReleaseInfo)
    fun launchInstaller(apkFile: File)
    fun openInstallPermissionSettings()
    fun resetInstallState()
}

/**
 * Platform-side services injected into shared ViewModels so SearchViewModel, TasksViewModel,
 * and SettingsViewModel compile identically on Android and Desktop without Context dependencies.
 */
interface PlatformServices {
    val networkState: StateFlow<NetworkSnapshot>
    val backupPort: BackupPort
    val enginePluginPort: EnginePluginPort
    val appUpdatePort: AppUpdatePort

    fun ensureBackgroundServiceRunning()
    suspend fun ensurePluginsInitialized(pluginManager: PluginManager)
    fun onAppForegroundResumed(isPreparingPlayback: Boolean)
    fun onTaskDeleted(infoHash: String)
    suspend fun onCellularLimitChanged(limitMb: Int)
    suspend fun listInstalledVideoPlayers(): List<InstalledVideoPlayer>

    suspend fun playTaskFile(
        task: DownloadTask,
        targetFile: TorrentFileEntry,
        completedLocalFile: File?,
        forceExternal: Boolean,
        sequential: Boolean,
        useBuiltinPlayer: Boolean,
        preferredPlayerPackage: String,
        onNotice: (String) -> Unit,
    )
}

object NoopEnginePluginPort : EnginePluginPort {
    override val hostTarget: EngineHostTarget = EngineHostTarget.forDesktop(
        osName = System.getProperty("os.name").orEmpty(),
        arch = System.getProperty("os.arch").orEmpty(),
    )
    override val pluginsFlow: StateFlow<List<InstalledEnginePlugin>> = MutableStateFlow(emptyList())
    override val restartRequiredFlow: StateFlow<Boolean> = MutableStateFlow(false)
    override suspend fun fetchIndex(indexUrl: String): Result<EnginePluginIndexDocument> =
        Result.failure(UnsupportedOperationException("当前平台暂不支持动态引擎插件"))
    override suspend fun installFromIndexEntry(
        entry: EnginePluginIndexEntry,
        versionEntry: EnginePluginVersionEntry?,
    ): Result<EnginePluginInstallResult> =
        Result.failure(UnsupportedOperationException("当前平台暂不支持动态引擎插件"))
    override suspend fun installFromUrl(url: String): Result<EnginePluginInstallResult> =
        Result.failure(UnsupportedOperationException("当前平台暂不支持动态引擎插件"))
    override suspend fun installFromBytes(bytes: ByteArray, fileName: String): Result<EnginePluginInstallResult> =
        Result.failure(UnsupportedOperationException("当前平台暂不支持动态引擎插件"))
    override suspend fun scheduleRemoval(pluginId: String) = Unit
    override fun restartApp() = Unit
}

object NoopAppUpdatePort : AppUpdatePort {
    override val isChecking: StateFlow<Boolean> = MutableStateFlow(false)
    override val availableUpdate: StateFlow<AppReleaseInfo?> = MutableStateFlow(null)
    override val pendingAutoPrompt: StateFlow<AppReleaseInfo?> = MutableStateFlow(null)
    override val installState: StateFlow<AppUpdateInstallState> = MutableStateFlow(AppUpdateInstallState.Idle)
    override fun onChannelChanged() = Unit
    override suspend fun checkManually(): UpdateCheckResult = UpdateCheckResult.UpToDate
    override fun dismissAutoPrompt() = Unit
    override suspend fun ignoreUpdate(tagName: String) = Unit
    override suspend fun downloadAndInstall(release: AppReleaseInfo) = Unit
    override fun launchInstaller(apkFile: File) = Unit
    override fun openInstallPermissionSettings() = Unit
    override fun resetInstallState() = Unit
}
