package dev.koft.veladl.data.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SharedBackupServiceTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun newService(
        tempDir: File,
        onInit: () -> Unit,
    ): Pair<SharedBackupService, SettingsDataStore> {
        val dataStore = PreferenceDataStoreFactory.createWithPath(
            produceFile = { File(tempDir, "prefs.preferences_pb").toOkioPath() },
        )
        val registry = PluginRegistry()
        val settingsStore = SettingsDataStore(
            dataStore = dataStore,
            json = json,
            pluginRegistry = registry,
            defaultStorageMode = DownloadStorageMode.PRIVATE,
        )
        val service = SharedBackupService(
            json = json,
            settingsDataStore = settingsStore,
            pluginRegistry = registry,
            webDavClient = WebDavClient(OkHttpClient()),
            appPackage = "dev.koft.veladl.test",
            appVersionProvider = { "1.2.3" },
            ensurePluginsInitialized = { onInit() },
            exportTheme = { BackupTheme(presetId = "ocean") },
            restoreTheme = { _, _ -> },
        )
        return service to settingsStore
    }

    @Test
    fun defaultBackupFileName_includesSeconds() {
        val tempDir = Files.createTempDirectory("vela-backup-name-").toFile()
        try {
            val (service, _) = newService(tempDir) {}
            val name = service.defaultBackupFileName(1_700_000_000_000L)
            assertTrue(
                "Expected yyyyMMdd-HHmmss suffix, got $name",
                Regex("""^${Regex.escape(WebDavClient.BACKUP_FILE_PREFIX)}\d{8}-\d{6}\.json$""").matches(name),
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun encryptedExportAndRestore_initializesPluginsRestoresSettingsAndSortsSkippedIds() = runTest {
        val tempDir = Files.createTempDirectory("vela-backup-rt-").toFile()
        try {
            var initCalls = 0
            val (service, settingsStore) = newService(tempDir) { initCalls++ }

            settingsStore.setSpeedLimits(4096, 512)
            var exported = ""
            val exportRes = service.exportToWriter(
                writer = { content ->
                    exported = content
                    Result.success(Unit)
                },
                passphrase = "secret-pass",
            )
            assertTrue(exportRes.isSuccess)
            assertTrue(service.isEncryptedBackup(exported))
            assertEquals(1, initCalls)

            // Mutate setting so restore must actually overwrite it.
            settingsStore.setSpeedLimits(128, 64)
            val restoreRes = service.restoreFromJson(exported, "secret-pass")
            assertTrue(restoreRes.isSuccess)
            assertEquals(4096, settingsStore.settingsFlow.first().downloadLimitKbps)
            assertEquals(2, initCalls)

            val wrongPass = service.restoreFromJson(exported, "wrong-pass")
            assertTrue(wrongPass.isFailure)

            val payload = BackupPayload(
                createdAtMs = 1_700_000_000_000L,
                appVersion = "1.2.3",
                appPackage = "dev.koft.veladl.test",
                settings = BackupSettings(downloadLimitKbps = 2048),
                plugins = BackupPlugins(
                    overrides = linkedMapOf(
                        "zeta_plugin" to PluginSourceOverride(enabled = false),
                        "alpha_plugin" to PluginSourceOverride(enabled = true),
                    ),
                ),
            )
            val report = service.applyPayload(payload)
            assertEquals(0, report.restoredOverridesCount)
            assertEquals(listOf("alpha_plugin", "zeta_plugin"), report.skippedPluginIds)
            assertEquals("1.2.3", report.sourceAppVersion)
            assertEquals(3, initCalls)

            val plain = service.encodeCurrentBackup(passphrase = null)
            assertFalse(service.isEncryptedBackup(plain))
            assertEquals(4, initCalls)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
