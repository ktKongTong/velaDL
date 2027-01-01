package dev.koft.veladl.data.backup

import android.content.Context
import android.net.Uri
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.plugin.ensureInitialized
import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.ui.theme.ThemePresetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupManager(
    private val context: Context,
    private val json: Json,
    private val settingsDataStore: SettingsDataStore,
    private val pluginRegistry: PluginRegistry,
    private val webDavClient: WebDavClient,
) {
    val webDavConfigFlow: Flow<WebDavConfig> = settingsDataStore.webDavConfigFlow

    fun defaultBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs))
        return "${WebDavClient.BACKUP_FILE_PREFIX}$stamp.json"
    }

    suspend fun createPayload(nowMs: Long = System.currentTimeMillis()): BackupPayload {
        val settings = settingsDataStore.settingsFlow.first()
        pluginRegistry.ensureInitialized(context, json)
        val overrides = pluginRegistry.overridesFlow.value
        val installedIds = pluginRegistry.all().map { it.id }.sorted()
        val theme = ThemePresetStore.exportSnapshot()
        return BackupPayload(
            createdAtMs = nowMs,
            appVersion = BuildConfig.VERSION_NAME,
            appPackage = context.packageName,
            settings = BackupSettings.fromAppSettings(settings),
            theme = theme,
            plugins = BackupPlugins(
                overrides = overrides,
                installedPluginIds = installedIds,
            ),
        )
    }

    suspend fun encodeCurrentBackup(passphrase: String? = null): String {
        val payload = createPayload()
        return withContext(Dispatchers.Default) {
            BackupCrypto.encode(payload, passphrase, json)
        }
    }

    fun isEncryptedBackup(rawJson: String): Boolean =
        BackupCrypto.isEncryptedBackup(rawJson, json)

    suspend fun exportToUri(uri: Uri, passphrase: String? = null): Result<Unit> = runCatching {
        val content = encodeCurrentBackup(passphrase)
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("无法打开目标文件进行写入")
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }
    }

    suspend fun readFromUri(uri: Uri): Result<String> = runCatching {
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选备份文件")
            stream.use { it.readBytes().toString(Charsets.UTF_8) }
        }
    }

    suspend fun restoreFromJson(
        rawJson: String,
        passphrase: String? = null,
    ): Result<BackupRestoreReport> = runCatching {
        val payload = withContext(Dispatchers.Default) {
            BackupCrypto.decode(rawJson, passphrase, json)
        }
        applyPayload(payload)
    }

    suspend fun applyPayload(payload: BackupPayload): BackupRestoreReport {
        settingsDataStore.restoreSettings(payload.settings)
        ThemePresetStore.mirrorDynamicColorEnabled(payload.settings.dynamicColorEnabled)
        ThemePresetStore.restoreSnapshot(payload.theme)

        pluginRegistry.ensureInitialized(context, json)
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

    suspend fun saveWebDavConfig(config: WebDavConfig) {
        settingsDataStore.saveWebDavConfig(config)
    }

    suspend fun testWebDav(config: WebDavConfig): Result<Unit> =
        webDavClient.testConnection(config)

    suspend fun listWebDavBackups(config: WebDavConfig): Result<List<WebDavBackupFile>> =
        webDavClient.listBackups(config)

    suspend fun backupToWebDav(
        config: WebDavConfig,
        passphrase: String? = null,
    ): Result<WebDavBackupFile> = runCatching {
        val now = System.currentTimeMillis()
        val content = encodeCurrentBackup(passphrase)
        val fileName = defaultBackupFileName(now)
        val uploaded = webDavClient.uploadBackup(config, fileName, content).getOrThrow()
        settingsDataStore.setWebDavLastBackupAt(now)
        uploaded
    }

    suspend fun downloadWebDavBackup(
        config: WebDavConfig,
        file: WebDavBackupFile,
    ): Result<String> = webDavClient.downloadBackup(config, file.remoteUrl)

    suspend fun deleteWebDavBackup(
        config: WebDavConfig,
        file: WebDavBackupFile,
    ): Result<Unit> = webDavClient.deleteBackup(config, file.remoteUrl)
}
