package dev.koft.veladl.desktop.platform

import dev.koft.veladl.data.backup.BackupCrypto
import dev.koft.veladl.data.backup.BackupPayload
import dev.koft.veladl.data.backup.BackupPlugins
import dev.koft.veladl.data.backup.BackupRestoreReport
import dev.koft.veladl.data.backup.BackupSettings
import dev.koft.veladl.data.backup.WebDavBackupFile
import dev.koft.veladl.data.backup.WebDavClient
import dev.koft.veladl.data.backup.WebDavConfig
import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginIndexEntry
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.EnginePluginVersionEntry
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.data.engineplugin.SharedEnginePluginManager
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.desktop.data.DesktopBundledPluginSource
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.player.InstalledVideoPlayer
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.ui.platform.AppUpdatePort
import dev.koft.veladl.ui.platform.BackupPort
import dev.koft.veladl.ui.platform.EnginePluginPort
import dev.koft.veladl.ui.platform.PlatformServices
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.ui.theme.ThemePresetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    private val settingsRepository: SettingsRepository,
    private val pluginRegistry: PluginRegistry,
    private val enginePluginManager: SharedEnginePluginManager,
    private val restartController: DesktopAppRestartController,
    override val appUpdatePort: AppUpdatePort,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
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

    private val webDavClient = WebDavClient(okHttpClient)
    private val webDavConfigState = MutableStateFlow(loadWebDavConfig())

    override val backupPort: BackupPort = object : BackupPort {
        override val webDavConfigFlow: Flow<WebDavConfig> = webDavConfigState

        override fun defaultBackupFileName(): String {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            return "${WebDavClient.BACKUP_FILE_PREFIX}$stamp.json"
        }

        override fun isEncryptedBackup(rawJson: String): Boolean =
            BackupCrypto.isEncryptedBackup(rawJson, json)

        override suspend fun exportToWriter(
            writer: suspend (String) -> Result<Unit>,
            passphrase: String?,
        ): Result<Unit> = runCatching {
            val encoded = encodeBackup(passphrase)
            writer(encoded).getOrThrow()
        }

        override suspend fun restoreFromJson(rawJson: String, passphrase: String?): Result<BackupRestoreReport> =
            runCatching {
                val payload = withContext(Dispatchers.Default) {
                    BackupCrypto.decode(rawJson, passphrase, json)
                }
                ThemePresetStore.restoreSnapshot(payload.theme)
                val installedIds = pluginRegistry.all().mapTo(HashSet()) { it.id }
                var restored = 0
                val skipped = ArrayList<String>()
                for ((pluginId, override) in payload.plugins.overrides) {
                    if (pluginId in installedIds) {
                        pluginRegistry.updatePluginOverride(pluginId, override)
                        restored++
                    } else {
                        skipped.add(pluginId)
                    }
                }
                BackupRestoreReport(
                    restoredOverridesCount = restored,
                    skippedPluginIds = skipped,
                    schemaVersion = dev.koft.veladl.data.backup.BACKUP_SCHEMA_VERSION,
                    sourceAppVersion = payload.appVersion,
                )
            }

        override suspend fun saveWebDavConfig(config: WebDavConfig) {
            webDavConfigState.value = config
            withContext(Dispatchers.IO) {
                val file = webDavConfigFile()
                file.parentFile?.mkdirs()
                val dto = DesktopWebDavConfigDto(
                    url = config.url,
                    username = config.username,
                    password = config.password,
                    remotePath = config.remotePath,
                    retainCount = config.retainCount,
                    lastBackupAtMs = config.lastBackupAtMs,
                )
                file.writeText(json.encodeToString(DesktopWebDavConfigDto.serializer(), dto), Charsets.UTF_8)
            }
        }

        override suspend fun testWebDav(config: WebDavConfig): Result<Unit> =
            webDavClient.testConnection(config)

        override suspend fun listWebDavBackups(config: WebDavConfig): Result<List<WebDavBackupFile>> =
            webDavClient.listBackups(config)

        override suspend fun backupToWebDav(config: WebDavConfig, passphrase: String?): Result<WebDavBackupFile> =
            runCatching {
                val content = encodeBackup(passphrase)
                val uploaded = webDavClient.uploadBackup(config, defaultBackupFileName(), content).getOrThrow()
                saveWebDavConfig(config.copy(lastBackupAtMs = System.currentTimeMillis()))
                uploaded
            }

        override suspend fun downloadWebDavBackup(config: WebDavConfig, file: WebDavBackupFile): Result<String> =
            webDavClient.downloadBackup(config, file.remoteUrl)

        override suspend fun deleteWebDavBackup(config: WebDavConfig, file: WebDavBackupFile): Result<Unit> =
            webDavClient.deleteBackup(config, file.remoteUrl)
    }

    private suspend fun encodeBackup(passphrase: String?): String {
        val settings = settingsRepository.settings.first()
        val payload = BackupPayload(
            createdAtMs = System.currentTimeMillis(),
            appVersion = VelaAppBuildInfo.current.versionName,
            appPackage = "dev.koft.veladl.desktop",
            settings = BackupSettings.fromAppSettings(settings),
            theme = ThemePresetStore.exportSnapshot(),
            plugins = BackupPlugins(
                overrides = pluginRegistry.overridesFlow.value,
                installedPluginIds = pluginRegistry.all().map { it.id }.sorted(),
            ),
        )
        return withContext(Dispatchers.Default) {
            BackupCrypto.encode(payload, passphrase, json)
        }
    }

    private fun webDavConfigFile(): File = File(platformInfo.appDataDir, "webdav_config.json")

    private fun loadWebDavConfig(): WebDavConfig = runCatching {
        val f = webDavConfigFile()
        if (!f.isFile) return WebDavConfig()
        val dto = json.decodeFromString(DesktopWebDavConfigDto.serializer(), f.readText(Charsets.UTF_8))
        WebDavConfig(
            url = dto.url,
            username = dto.username,
            password = dto.password,
            remotePath = dto.remotePath,
            retainCount = dto.retainCount,
            lastBackupAtMs = dto.lastBackupAtMs,
        )
    }.getOrDefault(WebDavConfig())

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

@Serializable
private data class DesktopWebDavConfigDto(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val remotePath: String = WebDavConfig.DEFAULT_REMOTE_PATH,
    val retainCount: Int = WebDavConfig.DEFAULT_RETAIN_COUNT,
    val lastBackupAtMs: Long = 0L,
)
