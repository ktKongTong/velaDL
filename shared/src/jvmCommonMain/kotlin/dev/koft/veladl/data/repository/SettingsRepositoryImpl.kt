package dev.koft.veladl.data.repository

import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow

class SettingsRepositoryImpl(
    private val dataStore: SettingsDataStore,
) : SettingsRepository {
    override val settings: Flow<AppSettings> = dataStore.settingsFlow

    override suspend fun setDynamicColorEnabled(enabled: Boolean) =
        dataStore.setDynamicColorEnabled(enabled)

    override suspend fun setStorageMode(mode: DownloadStorageMode) =
        dataStore.setStorageMode(mode)

    override suspend fun setTorrentEngineId(engineId: String) =
        dataStore.setTorrentEngineId(engineId)

    override suspend fun setSequentialStreaming(enabled: Boolean) =
        dataStore.setSequentialStreaming(enabled)

    override suspend fun setWebSeedEnabled(enabled: Boolean) =
        dataStore.setWebSeedEnabled(enabled)

    override suspend fun setCloudSeedBaseUrl(url: String) =
        dataStore.setCloudSeedBaseUrl(url)

    override suspend fun setMaxConcurrentDownloads(count: Int) =
        dataStore.setMaxConcurrentDownloads(count)

    override suspend fun setMaxConnections(connections: Int) =
        dataStore.setMaxConnections(connections)

    override suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) =
        dataStore.setSpeedLimits(downloadKbps, uploadKbps)

    override suspend fun setCellularDownloadLimitMb(limitMb: Int) =
        dataStore.setCellularDownloadLimitMb(limitMb)

    override suspend fun setPreferTcpSpeed(enabled: Boolean) =
        dataStore.setPreferTcpSpeed(enabled)

    override suspend fun setEnableUtp(enabled: Boolean) =
        dataStore.setEnableUtp(enabled)

    override suspend fun setForceEncryption(enabled: Boolean) =
        dataStore.setForceEncryption(enabled)

    override suspend fun setIpv6Mode(mode: Ipv6Mode) =
        dataStore.setIpv6Mode(mode)

    override suspend fun resetDownloadParameters() =
        dataStore.resetDownloadParameters()

    override suspend fun setUseBuiltinPlayer(enabled: Boolean) =
        dataStore.setUseBuiltinPlayer(enabled)

    override suspend fun setPreferredPlayerPackage(packageName: String) =
        dataStore.setPreferredPlayerPackage(packageName)

    override suspend fun setOpenSubtitlesConfig(
        authMode: String,
        apiKey: String,
        username: String,
        password: String,
    ) = dataStore.setOpenSubtitlesConfig(authMode, apiKey, username, password)

    override suspend fun setAssrtApiToken(token: String) =
        dataStore.setAssrtApiToken(token)

    override suspend fun addSearchHistory(query: String) =
        dataStore.addSearchHistory(query)

    override suspend fun removeSearchHistory(query: String) =
        dataStore.removeSearchHistory(query)

    override suspend fun clearSearchHistory() =
        dataStore.clearSearchHistory()

    override suspend fun setSearchSourceOrder(order: List<String>) =
        dataStore.setSearchSourceOrder(order)

    override suspend fun setSelectedSearchSourceId(sourceId: String) =
        dataStore.setSelectedSearchSourceId(sourceId)

    override suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) =
        dataStore.updatePluginSourceOverride(pluginId, override)

    override suspend fun setScraperProviderConfig(provider: ScraperProviderKey, baseUrl: String, token: String) =
        dataStore.setScraperProviderConfig(provider, baseUrl, token)

    override suspend fun setDhtEnabled(enabled: Boolean) =
        dataStore.setDhtEnabled(enabled)

    override suspend fun setDhtBootstrapNodes(nodes: String) =
        dataStore.setDhtBootstrapNodes(nodes)

    override suspend fun setSearchProxyUrl(url: String) =
        dataStore.setSearchProxyUrl(url)

    override suspend fun updateDhtBootstrapNodes(transform: (String) -> String) =
        dataStore.updateDhtBootstrapNodes(transform)

    override suspend fun addTrackerSubscription(url: String, label: String): TrackerSubscription? =
        dataStore.addTrackerSubscription(url, label)

    override suspend fun setTrackerAutoSyncConfig(enabled: Boolean, intervalHours: Int) =
        dataStore.setTrackerAutoSyncConfig(enabled, intervalHours)

    override suspend fun removeTrackerSubscription(id: String) =
        dataStore.removeTrackerSubscription(id)

    override suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) =
        dataStore.updateTrackerSubscription(id, trackers, syncedAtMs)

    override suspend fun saveCustomTrackers(trackers: List<String>) =
        dataStore.saveCustomTrackers(trackers)

    override suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) =
        dataStore.updateCustomTrackers(transform)

    override suspend fun setAutoCheckUpdate(enabled: Boolean) =
        dataStore.setAutoCheckUpdate(enabled)

    override suspend fun setUpdateChannel(channel: dev.koft.veladl.domain.model.UpdateChannel) =
        dataStore.setUpdateChannel(channel)

    override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) =
        dataStore.saveUpdateCheckCache(checkedAtMs, etag, cachedReleaseJson)

    override suspend fun setIgnoredUpdateTag(tag: String) =
        dataStore.setIgnoredUpdateTag(tag)
}
