package com.mgp.app.data.local

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import com.mgp.app.domain.model.DownloadProviderType
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

private val dbJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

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
    val providerType: String = DownloadProviderType.TORRENT.name,
    val selectedFileIndicesCsv: String,
    val primaryMediaFile: String?,
    val filesJson: String = "[]",
    val streamingFileIndex: Int? = null,
    val cloudMirrorUrl: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
)

fun DownloadTaskEntity.toDomain(): DownloadTask {
    val parsedFiles = runCatching {
        dbJson.decodeFromString<List<TorrentFileEntry>>(filesJson)
    }.getOrDefault(emptyList())

    return DownloadTask(
        infoHash = infoHash,
        title = title,
        magnetUri = magnetUri,
        savePath = savePath,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        downloadSpeedBytes = downloadSpeedBytes,
        uploadSpeedBytes = uploadSpeedBytes,
        peers = peers,
        status = runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.WAITING),
        providerType = runCatching { DownloadProviderType.valueOf(providerType) }
            .getOrDefault(DownloadProviderType.TORRENT),
        selectedFileIndices = selectedFileIndicesCsv
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() },
        primaryMediaFile = primaryMediaFile,
        files = parsedFiles,
        streamingFileIndex = streamingFileIndex,
        cloudMirrorUrl = cloudMirrorUrl,
        errorMessage = errorMessage,
        createdAtEpochMs = createdAtEpochMs,
    )
}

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
    providerType = providerType.name,
    selectedFileIndicesCsv = selectedFileIndices.joinToString(","),
    primaryMediaFile = primaryMediaFile,
    filesJson = dbJson.encodeToString(files),
    streamingFileIndex = streamingFileIndex,
    cloudMirrorUrl = cloudMirrorUrl,
    errorMessage = errorMessage,
    createdAtEpochMs = createdAtEpochMs,
)

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE infoHash = :infoHash LIMIT 1")
    suspend fun getByInfoHash(infoHash: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks ORDER BY createdAtEpochMs DESC")
    suspend fun getAll(): List<DownloadTaskEntity>

    @Upsert
    suspend fun upsert(entity: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE infoHash = :infoHash")
    suspend fun deleteByInfoHash(infoHash: String)
}

@Database(
    entities = [DownloadTaskEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadTaskDao(): DownloadTaskDao

    companion object {
        val MIGRATION_3_4 = Migration(3, 4) { connection ->
            connection.prepare("ALTER TABLE download_tasks ADD COLUMN cloudMirrorUrl TEXT").use { stmt ->
                stmt.step()
            }
        }
    }
}
