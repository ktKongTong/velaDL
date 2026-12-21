package com.mgp.app.domain.repository

import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import kotlinx.coroutines.flow.Flow

data class SearchOutcome(
    val results: List<MagnetResult>,
    val errors: List<String> = emptyList(),
)

interface SearchRepository {
    suspend fun search(query: String, sources: List<SearchSource>): Result<SearchOutcome>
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
    suspend fun setSequentialStreaming(enabled: Boolean)
    suspend fun setPreferredPlayerPackage(packageName: String)
    suspend fun addSearchHistory(query: String)
    suspend fun saveSources(sources: List<SearchSource>)
}
