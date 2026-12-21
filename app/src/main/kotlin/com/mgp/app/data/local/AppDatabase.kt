package com.mgp.app.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val infoHash: String,
    val title: String,
    val magnetUri: String,
    val savePath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val downloadSpeedBytes: Long,
    val uploadSpeedBytes: Long,
    val peers: Int,
    val status: String,
    val selectedFileIndicesCsv: String,
    val primaryMediaFile: String?,
    val createdAtEpochMs: Long,
)

fun DownloadTaskEntity.toDomain(): DownloadTask = DownloadTask(
    infoHash = infoHash,
    title = title,
    magnetUri = magnetUri,
    savePath = savePath,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    downloadSpeedBytes = downloadSpeedBytes,
    uploadSpeedBytes = uploadSpeedBytes,
    peers = peers,
    status = runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.QUEUED),
    selectedFileIndices = selectedFileIndicesCsv
        .split(",")
        .mapNotNull { it.trim().toIntOrNull() },
    primaryMediaFile = primaryMediaFile,
    createdAtEpochMs = createdAtEpochMs,
)

fun DownloadTask.toEntity(): DownloadTaskEntity = DownloadTaskEntity(
    infoHash = infoHash,
    title = title,
    magnetUri = magnetUri,
    savePath = savePath,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    downloadSpeedBytes = downloadSpeedBytes,
    uploadSpeedBytes = uploadSpeedBytes,
    peers = peers,
    status = status.name,
    selectedFileIndicesCsv = selectedFileIndices.joinToString(","),
    primaryMediaFile = primaryMediaFile,
    createdAtEpochMs = createdAtEpochMs,
)

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Upsert
    suspend fun upsert(entity: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE infoHash = :infoHash")
    suspend fun deleteByInfoHash(infoHash: String)
}

@Database(
    entities = [DownloadTaskEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadTaskDao(): DownloadTaskDao
}
