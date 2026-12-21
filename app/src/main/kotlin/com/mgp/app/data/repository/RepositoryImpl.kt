package com.mgp.app.data.repository

import com.mgp.app.data.local.DownloadTaskDao
import com.mgp.app.data.local.toDomain
import com.mgp.app.data.local.toEntity
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.TorrentSourceAdapter
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SearchRepositoryImpl(
    private val adapters: List<TorrentSourceAdapter>,
) : SearchRepository {
    override suspend fun search(
        query: String,
        sources: List<SearchSource>,
    ): Result<List<MagnetResult>> = runCatching {
        coroutineScope {
            sources
                .filter { it.enabled }
                .mapNotNull { source ->
                    adapters.firstOrNull { it.supportedType == source.type }?.let { adapter ->
                        async { runCatching { adapter.search(query, source) }.getOrDefault(emptyList()) }
                    }
                }
                .awaitAll()
                .flatten()
                .sortedByDescending { it.seeders }
        }
    }
}

class TaskRepositoryImpl(
    private val dao: DownloadTaskDao,
) : TaskRepository {
    override fun observeTasks(): Flow<List<DownloadTask>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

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
