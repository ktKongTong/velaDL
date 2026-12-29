package dev.koft.veladl.data.backup

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.model.UpdateChannel
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.serialization.Serializable

const val BACKUP_FORMAT = "veladl-backup"
const val BACKUP_SCHEMA_VERSION = 1

@Serializable
data class BackupEnvelope(
    val format: String = BACKUP_FORMAT,
    val schemaVersion: Int = BACKUP_SCHEMA_VERSION,
    val encrypted: Boolean = false,
    val salt: String? = null,
    val iv: String? = null,
    val ciphertext: String? = null,
    val payload: BackupPayload? = null,
)

@Serializable
data class BackupPayload(
    val createdAtMs: Long,
    val appVersion: String,
    val appPackage: String = "",
    val settings: BackupSettings,
    val theme: BackupTheme = BackupTheme(),
    val plugins: BackupPlugins = BackupPlugins(),
)

@Serializable
data class BackupSettings(
    val storageMode: String = DownloadStorageMode.PRIVATE.name,
    val dynamicColorEnabled: Boolean = true,
    val useBuiltinPlayer: Boolean = true,
    val preferredPlayerPackage: String = "",
    val torrentEngineId: String = "",
    val sequentialStreaming: Boolean = false,
    val webSeedEnabled: Boolean = true,
    val cloudSeedBaseUrl: String = "",
    val maxConcurrentDownloads: Int = AppSettings.DEFAULT_MAX_CONCURRENT_DOWNLOADS,
    val maxConnections: Int = AppSettings.DEFAULT_MAX_CONNECTIONS,
    val downloadLimitKbps: Int = 0,
    val uploadLimitKbps: Int = AppSettings.DEFAULT_UPLOAD_LIMIT_KBPS,
    val cellularDownloadLimitMb: Int = AppSettings.DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB,
    val preferTcpSpeed: Boolean = true,
    val enableUtp: Boolean = false,
    val forceEncryption: Boolean = false,
    val ipv6Mode: String = Ipv6Mode.AUTO.name,
    val dhtEnabled: Boolean = true,
    val dhtBootstrapNodes: String = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
    val trackerSubscriptions: List<TrackerSubscription> = TrackerSubscription.defaultList(),
    val customTrackers: List<String> = emptyList(),
    val searchProxyUrl: String = "",
    val metaTubeBaseUrl: String = "",
    val metaTubeToken: String = "",
    val bangumiBaseUrl: String = "https://api.bgm.tv",
    val bangumiToken: String = "",
    val imdbCinemetaBaseUrl: String = "https://v3-cinemeta.strem.io",
    val tmdbBaseUrl: String = "https://api.themoviedb.org/3",
    val tmdbApiKey: String = "",
    val autoCheckUpdate: Boolean = true,
    val updateChannel: String = UpdateChannel.STABLE.name,
) {
    companion object {
        fun fromAppSettings(settings: AppSettings): BackupSettings = BackupSettings(
            storageMode = settings.storageMode.name,
            dynamicColorEnabled = settings.dynamicColorEnabled,
            useBuiltinPlayer = settings.useBuiltinPlayer,
            preferredPlayerPackage = settings.preferredPlayerPackage,
            torrentEngineId = settings.torrentEngineId,
            sequentialStreaming = settings.sequentialStreaming,
            webSeedEnabled = settings.webSeedEnabled,
            cloudSeedBaseUrl = settings.cloudSeedBaseUrl,
            maxConcurrentDownloads = settings.maxConcurrentDownloads,
            maxConnections = settings.maxConnections,
            downloadLimitKbps = settings.downloadLimitKbps,
            uploadLimitKbps = settings.uploadLimitKbps,
            cellularDownloadLimitMb = settings.cellularDownloadLimitMb,
            preferTcpSpeed = settings.preferTcpSpeed,
            enableUtp = settings.enableUtp,
            forceEncryption = settings.forceEncryption,
            ipv6Mode = settings.ipv6Mode.name,
            dhtEnabled = settings.dhtEnabled,
            dhtBootstrapNodes = settings.dhtBootstrapNodes,
            trackerSubscriptions = settings.trackerSubscriptions,
            customTrackers = settings.customTrackers,
            searchProxyUrl = settings.searchProxyUrl,
            metaTubeBaseUrl = settings.metaTubeBaseUrl,
            metaTubeToken = settings.metaTubeToken,
            bangumiBaseUrl = settings.bangumiBaseUrl,
            bangumiToken = settings.bangumiToken,
            imdbCinemetaBaseUrl = settings.imdbCinemetaBaseUrl,
            tmdbBaseUrl = settings.tmdbBaseUrl,
            tmdbApiKey = settings.tmdbApiKey,
            autoCheckUpdate = settings.autoCheckUpdate,
            updateChannel = settings.updateChannel.name,
        )
    }
}

@Serializable
data class BackupTheme(
    val presetId: String = "dynamic",
    val darkModeId: String = "system",
    val liquidIntensityId: String? = null,
    val backgroundDim: Float = 0.72f,
    val followDesktopBackground: Boolean = false,
    val selectedPresetBackgroundId: String? = null,
    val selectedThemePresetBackgroundId: String? = null,
    val customThemeSeedArgb: Int? = null,
)

@Serializable
data class BackupPlugins(
    val overrides: Map<String, PluginSourceOverride> = emptyMap(),
    val installedPluginIds: List<String> = emptyList(),
)

data class BackupRestoreReport(
    val restoredOverridesCount: Int,
    val skippedPluginIds: List<String>,
    val schemaVersion: Int,
    val sourceAppVersion: String,
)

data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val remotePath: String = DEFAULT_REMOTE_PATH,
    val retainCount: Int = DEFAULT_RETAIN_COUNT,
    val lastBackupAtMs: Long = 0L,
) {
    val isConfigured: Boolean
        get() = url.trim().let {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }

    companion object {
        const val DEFAULT_REMOTE_PATH = "/velaDL"
        const val DEFAULT_RETAIN_COUNT = 1
        const val MIN_RETAIN_COUNT = 1
        const val MAX_RETAIN_COUNT = 30
    }
}

data class WebDavBackupFile(
    val name: String,
    val remoteUrl: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)
