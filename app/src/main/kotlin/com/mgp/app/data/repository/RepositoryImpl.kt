package com.mgp.app.data.repository

import com.mgp.app.data.local.DownloadTaskDao
import com.mgp.app.data.local.toDomain
import com.mgp.app.data.local.toEntity
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.TorrentSourceAdapter
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.domain.repository.SearchOutcome
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout

class SearchRepositoryImpl(
    private val adapters: List<TorrentSourceAdapter>,
    private val perSourceTimeoutMs: Long = 12_000L,
) : SearchRepository {
    override suspend fun search(
        query: String,
        sources: List<SearchSource>,
    ): Result<SearchOutcome> = runCatching {
        coroutineScope {
            val outcomes = sources
                .filter { it.enabled }
                .mapNotNull { source ->
                    adapters.firstOrNull { it.supportedType == source.type }?.let { adapter ->
                        async {
                            try {
                                val list = withTimeout(perSourceTimeoutMs) {
                                    adapter.search(query, source)
                                }
                                list to null
                            } catch (_: TimeoutCancellationException) {
                                emptyList<com.mgp.app.domain.model.MagnetResult>() to "${source.name}: 请求超时"
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                emptyList<com.mgp.app.domain.model.MagnetResult>() to "${source.name}: ${t.message ?: "请求失败"}"
                            }
                        }
                    }
                }
                .awaitAll()

            val merged = outcomes
                .flatMap { it.first }
                .distinctBy { if (it.infoHash.isNotBlank()) it.infoHash.lowercase() else it.id }
                .sortedByDescending { it.seeders }
            val errors = outcomes.mapNotNull { it.second }
            SearchOutcome(results = merged, errors = errors)
        }
    }
}

class TaskRepositoryImpl(
    private val dao: DownloadTaskDao,
) : TaskRepository {
    override fun observeTasks(): Flow<List<DownloadTask>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun getTask(infoHash: String): DownloadTask? =
        dao.getByInfoHash(infoHash)?.toDomain()

    override suspend fun getAllTasks(): List<DownloadTask> =
        dao.getAll().map { it.toDomain() }

    override suspend fun upsertTask(task: DownloadTask) {
        dao.upsert(task.toEntity())
    }

    override suspend fun deleteTask(infoHash: String) {
        dao.deleteByInfoHash(infoHash)
    }
}

class SettingsRepositoryImpl(
    private val dataStore: SettingsDataStore,
) : SettingsRepository {
    override val settings: Flow<AppSettings> = dataStore.settingsFlow

    override suspend fun setDynamicColorEnabled(enabled: Boolean) =
        dataStore.setDynamicColorEnabled(enabled)

    override suspend fun setStorageMode(mode: DownloadStorageMode) =
        dataStore.setStorageMode(mode)

    override suspend fun setTorrentEngine(engine: TorrentEngineType) =
        dataStore.setTorrentEngine(engine)

    override suspend fun setSequentialStreaming(enabled: Boolean) =
        dataStore.setSequentialStreaming(enabled)

    override suspend fun setStreamingStrategy(strategy: StreamingStrategy) =
        dataStore.setStreamingStrategy(strategy)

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

    override suspend fun setPreferredPlayerPackage(packageName: String) =
        dataStore.setPreferredPlayerPackage(packageName)

    override suspend fun addSearchHistory(query: String) =
        dataStore.addSearchHistory(query)

    override suspend fun removeSearchHistory(query: String) =
        dataStore.removeSearchHistory(query)

    override suspend fun clearSearchHistory() =
        dataStore.clearSearchHistory()

    override suspend fun saveSources(sources: List<SearchSource>) =
        dataStore.saveSources(sources)

    override suspend fun setDhtEnabled(enabled: Boolean) =
        dataStore.setDhtEnabled(enabled)

    override suspend fun setDhtBootstrapNodes(nodes: String) =
        dataStore.setDhtBootstrapNodes(nodes)

    override suspend fun saveTrackerList(url: String, trackers: List<String>, updatedAtMs: Long) =
        dataStore.saveTrackerList(url, trackers, updatedAtMs)

    override suspend fun saveCustomTrackers(trackers: List<String>) =
        dataStore.saveCustomTrackers(trackers)
}
