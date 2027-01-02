package dev.koft.veladl.domain.repository

import dev.koft.veladl.domain.model.DownloadTask
import kotlinx.coroutines.flow.Flow

interface TaskRepository {
    fun observeTasks(): Flow<List<DownloadTask>>
    suspend fun getTask(infoHash: String): DownloadTask?
    suspend fun getAllTasks(): List<DownloadTask>
    suspend fun upsertTask(task: DownloadTask)
    suspend fun deleteTask(infoHash: String)
}
