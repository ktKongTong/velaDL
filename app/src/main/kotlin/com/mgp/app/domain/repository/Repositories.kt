package com.mgp.app.domain.repository

import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.plugin.PluginSourceOverride
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

data class SearchOutcome(
    val results: List<MagnetResult>,
    val errors: List<String> = emptyList(),
    val nextCursors: Map<String, String> = emptyMap(),
) {
    val hasMore: Boolean
        get() = nextCursors.isNotEmpty()
}

interface SearchRepository {
    suspend fun search(query: String, sources: List<SearchSource>): Result<SearchOutcome>

    suspend fun searchPage(
        query: String,
        sources: List<SearchSource>,
        cursors: Map<String, String>,
    ): Result<SearchOutcome> = search(query, sources)
}

interface TaskRepository {
    fun observeTasks(): Flow<List<DownloadTask>>
    suspend fun getTask(infoHash: String): DownloadTask?
    suspend fun getAllTasks(): List<DownloadTask>
    suspend fun upsertTask(task: DownloadTask)
    suspend fun deleteTask(infoHash: String)
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setDynamicColorEnabled(enabled: Boolean)
    suspend fun setStorageMode(mode: DownloadStorageMode)
    suspend fun setTorrentEngineId(engineId: String)
    suspend fun setSequentialStreaming(enabled: Boolean)
    suspend fun setStreamingStrategy(strategy: StreamingStrategy)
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
    suspend fun setPreferredPlayerPackage(packageName: String)
    suspend fun addSearchHistory(query: String)
    suspend fun removeSearchHistory(query: String)
    suspend fun clearSearchHistory()
    suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?)
    suspend fun clearPluginSourceOverrides()
    suspend fun setScraperProviderConfig(provider: com.mgp.app.data.prefs.ScraperProviderKey, baseUrl: String = "", token: String = "")
    suspend fun setDhtEnabled(enabled: Boolean)
    suspend fun setDhtBootstrapNodes(nodes: String)
    suspend fun setSearchProxyUrl(url: String)
    suspend fun updateDhtBootstrapNodes(transform: (String) -> String) {
        setDhtBootstrapNodes(transform(settings.first().dhtBootstrapNodes))
    }
    suspend fun saveTrackerList(url: String, trackers: List<String>, updatedAtMs: Long)
    suspend fun saveCustomTrackers(trackers: List<String>)
    suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) {
        saveCustomTrackers(transform(settings.first().customTrackers))
    }
    suspend fun setAutoCheckUpdate(enabled: Boolean) = Unit
    suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) = Unit
    suspend fun setIgnoredUpdateTag(tag: String) = Unit
}
