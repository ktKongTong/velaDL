package dev.koft.veladl.data.backup

import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun samplePayload() = BackupPayload(
        createdAtMs = 1_760_000_000_000L,
        appVersion = "0.1.1",
        appPackage = "dev.koft.veladl",
        settings = BackupSettings(
            maxConcurrentDownloads = 8,
            cellularDownloadLimitMb = 25,
            bangumiBaseUrl = "https://api.agm.lat",
            tmdbApiKey = "secret-tmdb-key",
            metaTubeToken = "secret-mt-token",
            searchProxyUrl = "http://127.0.0.1:7890",
        ),
        theme = BackupTheme(
            presetId = "custom",
            darkModeId = "dark",
            liquidIntensityId = "high",
            backgroundDim = 0.65f,
            customThemeSeedArgb = 0xFF3366FF.toInt(),
        ),
        plugins = BackupPlugins(
            overrides = mapOf(
                "therarbg" to PluginSourceOverride(
                    enabled = true,
                    config = mapOf("includeAdult" to "true"),
                ),
            ),
            installedPluginIds = listOf("anime_garden", "eztv", "therarbg"),
        ),
    )

    @Test
    fun plainBackup_roundTripsAllFields() {
        val original = samplePayload()
        val encoded = BackupCrypto.encode(original, passphrase = null, json = json)
        assertFalse(BackupCrypto.isEncryptedBackup(encoded, json))
        val decoded = BackupCrypto.decode(encoded, passphrase = null, json = json)
        assertEquals(original, decoded)
    }

    @Test
    fun encryptedBackup_hidesSecretsAndRoundTripsWithPassphrase() {
        val original = samplePayload()
        val encoded = BackupCrypto.encode(original, passphrase = "strong-password-123", json = json)
        assertTrue(BackupCrypto.isEncryptedBackup(encoded, json))
        assertFalse(encoded.contains("secret-tmdb-key"))
        assertFalse(encoded.contains("secret-mt-token"))

        val decoded = BackupCrypto.decode(encoded, passphrase = "strong-password-123", json = json)
        assertEquals(original, decoded)
    }

    @Test(expected = BackupPassphraseRequiredException::class)
    fun encryptedBackup_withoutPassphrase_throwsRequiredException() {
        val encoded = BackupCrypto.encode(samplePayload(), passphrase = "pw", json = json)
        BackupCrypto.decode(encoded, passphrase = null, json = json)
    }

    @Test(expected = BackupWrongPassphraseException::class)
    fun encryptedBackup_withWrongPassphrase_throwsWrongPassphraseException() {
        val encoded = BackupCrypto.encode(samplePayload(), passphrase = "pw", json = json)
        BackupCrypto.decode(encoded, passphrase = "wrong", json = json)
    }

    @Test(expected = IllegalStateException::class)
    fun decode_rejectsUnknownFormat() {
        BackupCrypto.decode("""{"format":"other-app","schemaVersion":1}""", null, json)
    }

    @Test(expected = IllegalStateException::class)
    fun decode_rejectsFutureSchemaVersion() {
        BackupCrypto.decode("""{"format":"$BACKUP_FORMAT","schemaVersion":99}""", null, json)
    }
}
