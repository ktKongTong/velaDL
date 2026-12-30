package dev.koft.veladl.data.repository

import dev.koft.veladl.data.local.DownloadTaskDao
import dev.koft.veladl.data.local.PlaybackHistoryDao
import dev.koft.veladl.data.local.toDomain
import dev.koft.veladl.data.local.toEntity
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.repository.TaskRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TaskRepositoryImpl(
    private val dao: DownloadTaskDao,
    private val playbackHistoryDao: PlaybackHistoryDao? = null,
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
        playbackHistoryDao?.deleteByTaskId(infoHash)
    }
}
