package dev.koft.veladl.data.backup

import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.ui.platform.BackupPort
import dev.koft.veladl.ui.theme.ThemePresetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SharedBackupService(
    private val json: Json,
    private val settingsDataStore: SettingsDataStore,
    private val pluginRegistry: PluginRegistry,
    private val webDavClient: WebDavClient,
    private val appPackage: String,
    private val appVersionProvider: () -> String,
    private val ensurePluginsInitialized: suspend () -> Unit,
    private val exportTheme: () -> BackupTheme = ThemePresetStore::exportSnapshot,
    private val restoreTheme: suspend (theme: BackupTheme, dynamicColorEnabled: Boolean) -> Unit = { theme, dynamicColorEnabled ->
        ThemePresetStore.mirrorDynamicColorEnabled(dynamicColorEnabled)
        ThemePresetStore.restoreSnapshot(theme)
    },
) : BackupPort {

    override val webDavConfigFlow: Flow<WebDavConfig> = settingsDataStore.webDavConfigFlow

    override fun defaultBackupFileName(): String = defaultBackupFileName(System.currentTimeMillis())

    fun defaultBackupFileName(nowMs: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs))
        return "${WebDavClient.BACKUP_FILE_PREFIX}$stamp.json"
    }

    suspend fun createPayload(nowMs: Long = System.currentTimeMillis()): BackupPayload {
        val settings = settingsDataStore.settingsFlow.first()
        ensurePluginsInitialized()
        val overrides = pluginRegistry.overridesFlow.value
        val installedIds = pluginRegistry.all().map { it.id }.sorted()
        val theme = exportTheme()
        return BackupPayload(
            createdAtMs = nowMs,
            appVersion = appVersionProvider(),
            appPackage = appPackage,
            settings = BackupSettings.fromAppSettings(settings),
            theme = theme,
            plugins = BackupPlugins(
                overrides = overrides,
                installedPluginIds = installedIds,
            ),
        )
    }

    suspend fun encodeCurrentBackup(passphrase: String? = null, nowMs: Long = System.currentTimeMillis()): String {
        val payload = createPayload(nowMs)
        return withContext(Dispatchers.Default) {
            BackupCrypto.encode(payload, passphrase, json)
        }
    }

    override fun isEncryptedBackup(rawJson: String): Boolean =
        BackupCrypto.isEncryptedBackup(rawJson, json)

    override suspend fun exportToWriter(
        writer: suspend (String) -> Result<Unit>,
        passphrase: String?,
    ): Result<Unit> = runCatching {
        val encoded = encodeCurrentBackup(passphrase)
        writer(encoded).getOrThrow()
    }

    override suspend fun restoreFromJson(
        rawJson: String,
        passphrase: String?,
    ): Result<BackupRestoreReport> = runCatching {
        val payload = withContext(Dispatchers.Default) {
            BackupCrypto.decode(rawJson, passphrase, json)
        }
        applyPayload(payload)
    }

    suspend fun applyPayload(payload: BackupPayload): BackupRestoreReport {
        settingsDataStore.restoreSettings(payload.settings)
        restoreTheme(payload.theme, payload.settings.dynamicColorEnabled)

        ensurePluginsInitialized()
        val installedIds = pluginRegistry.all().mapTo(HashSet()) { it.id }
        var restoredOverrides = 0
        val skippedPlugins = ArrayList<String>()
        for ((pluginId, override) in payload.plugins.overrides) {
            if (pluginId in installedIds) {
                pluginRegistry.updatePluginOverride(pluginId, override)
                restoredOverrides++
            } else {
                skippedPlugins += pluginId
            }
        }
        return BackupRestoreReport(
            restoredOverridesCount = restoredOverrides,
            skippedPluginIds = skippedPlugins.sorted(),
            schemaVersion = BACKUP_SCHEMA_VERSION,
            sourceAppVersion = payload.appVersion,
        )
    }

    override suspend fun saveWebDavConfig(config: WebDavConfig) {
        settingsDataStore.saveWebDavConfig(config)
    }

    override suspend fun testWebDav(config: WebDavConfig): Result<Unit> =
        webDavClient.testConnection(config)

    override suspend fun listWebDavBackups(config: WebDavConfig): Result<List<WebDavBackupFile>> =
        webDavClient.listBackups(config)

    override suspend fun backupToWebDav(
        config: WebDavConfig,
        passphrase: String?,
    ): Result<WebDavBackupFile> = runCatching {
        val now = System.currentTimeMillis()
        val content = encodeCurrentBackup(passphrase, now)
        val fileName = defaultBackupFileName(now)
        val uploaded = webDavClient.uploadBackup(config, fileName, content).getOrThrow()
        settingsDataStore.setWebDavLastBackupAt(now)
        uploaded
    }

    override suspend fun downloadWebDavBackup(
        config: WebDavConfig,
        file: WebDavBackupFile,
    ): Result<String> = webDavClient.downloadBackup(config, file.remoteUrl)

    override suspend fun deleteWebDavBackup(
        config: WebDavConfig,
        file: WebDavBackupFile,
    ): Result<Unit> = webDavClient.deleteBackup(config, file.remoteUrl)
}
