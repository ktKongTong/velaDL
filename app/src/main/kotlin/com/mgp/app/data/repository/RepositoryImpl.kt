package com.mgp.app.data.repository

import com.mgp.app.data.local.DownloadTaskDao
import com.mgp.app.data.local.toDomain
import com.mgp.app.data.local.toEntity
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.TorrentSourceAdapter
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.SearchSource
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

    override suspend fun setSequentialStreaming(enabled: Boolean) =
        dataStore.setSequentialStreaming(enabled)

    override suspend fun setPreferredPlayerPackage(packageName: String) =
        dataStore.setPreferredPlayerPackage(packageName)

    override suspend fun addSearchHistory(query: String) =
        dataStore.addSearchHistory(query)

    override suspend fun saveSources(sources: List<SearchSource>) =
        dataStore.saveSources(sources)
}
