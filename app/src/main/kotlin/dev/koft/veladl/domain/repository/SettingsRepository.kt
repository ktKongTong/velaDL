package dev.koft.veladl.domain.repository

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setDynamicColorEnabled(enabled: Boolean)
    suspend fun setStorageMode(mode: DownloadStorageMode)
    suspend fun setTorrentEngineId(engineId: String)
    suspend fun setSequentialStreaming(enabled: Boolean)
    suspend fun setWebSeedEnabled(enabled: Boolean)
    suspend fun setCloudSeedBaseUrl(url: String)
    suspend fun setMaxConcurrentDownloads(count: Int)
    suspend fun setMaxConnections(connections: Int)
    suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int)
    suspend fun setCellularDownloadLimitMb(limitMb: Int)
    suspend fun setPreferTcpSpeed(enabled: Boolean)
    suspend fun setEnableUtp(enabled: Boolean)
    suspend fun setForceEncryption(enabled: Boolean)
    suspend fun setIpv6Mode(mode: Ipv6Mode)
    suspend fun resetDownloadParameters()
    suspend fun setUseBuiltinPlayer(enabled: Boolean) {}
    suspend fun setPreferredPlayerPackage(packageName: String)
    suspend fun setOpenSubtitlesConfig(
        authMode: String,
        apiKey: String,
        username: String,
        password: String,
    ) {}
    suspend fun setAssrtApiToken(token: String) {}
    suspend fun addSearchHistory(query: String)
    suspend fun removeSearchHistory(query: String)
    suspend fun clearSearchHistory()
    suspend fun setSearchSourceOrder(order: List<String>) {}
    suspend fun setSelectedSearchSourceId(sourceId: String) {}
    suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?)
    suspend fun setScraperProviderConfig(provider: ScraperProviderKey, baseUrl: String = "", token: String = "")
    suspend fun setDhtEnabled(enabled: Boolean)
    suspend fun setDhtBootstrapNodes(nodes: String)
    suspend fun setSearchProxyUrl(url: String)
    suspend fun updateDhtBootstrapNodes(transform: (String) -> String) {
        setDhtBootstrapNodes(transform(settings.first().dhtBootstrapNodes))
    }
    suspend fun addTrackerSubscription(url: String, label: String = ""): TrackerSubscription?
    suspend fun setTrackerAutoSyncConfig(enabled: Boolean, intervalHours: Int) {}
    suspend fun removeTrackerSubscription(id: String)
    suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long)
    suspend fun saveCustomTrackers(trackers: List<String>)
    suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) {
        saveCustomTrackers(transform(settings.first().customTrackers))
    }
    suspend fun setAutoCheckUpdate(enabled: Boolean)
    suspend fun setUpdateChannel(channel: dev.koft.veladl.domain.model.UpdateChannel)
    suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String)
    suspend fun setIgnoredUpdateTag(tag: String)
}
