package com.mgp.app.data.repository

import com.mgp.app.data.local.DownloadTaskDao
import com.mgp.app.data.local.toDomain
import com.mgp.app.data.local.toEntity
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.repository.TaskRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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
