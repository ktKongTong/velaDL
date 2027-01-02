package dev.koft.veladl.data.local

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.engine.ProtocolFamily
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
    val protocolFamily: String = ProtocolFamily.TORRENT.name,
    val engineId: String = "",
    val selectedFileIndicesCsv: String,
    val primaryMediaFile: String?,
    val filesJson: String = "[]",
    val streamingFileIndex: Int? = null,
    val cloudMirrorUrl: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
    val mediaInfoJson: String? = null,
)

fun DownloadTaskEntity.toDomain(): DownloadTask {
    val parsedFiles = runCatching {
        dbJson.decodeFromString<List<TorrentFileEntry>>(filesJson)
    }.getOrDefault(emptyList())
    val parsedMediaInfo = mediaInfoJson?.let { raw ->
        runCatching { dbJson.decodeFromString<MediaInfo>(raw) }.getOrNull()
    }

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
        status = when (status) {
            "PLAYABLE", "STREAMING" -> TaskStatus.WAITING
            else -> runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.WAITING)
        },
        protocolFamily = runCatching { ProtocolFamily.valueOf(protocolFamily) }
            .getOrDefault(ProtocolFamily.TORRENT),
        engineId = engineId,
        selectedFileIndices = selectedFileIndicesCsv
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() },
        primaryMediaFile = primaryMediaFile,
        files = parsedFiles,
        streamingFileIndex = streamingFileIndex,
        cloudMirrorUrl = cloudMirrorUrl,
        errorMessage = errorMessage,
        createdAtEpochMs = createdAtEpochMs,
        mediaInfo = parsedMediaInfo,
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
    protocolFamily = protocolFamily.name,
    engineId = engineId,
    selectedFileIndicesCsv = selectedFileIndices.joinToString(","),
    primaryMediaFile = primaryMediaFile,
    filesJson = dbJson.encodeToString(files),
    streamingFileIndex = streamingFileIndex,
    cloudMirrorUrl = cloudMirrorUrl,
    errorMessage = errorMessage,
    createdAtEpochMs = createdAtEpochMs,
    mediaInfoJson = mediaInfo?.let { dbJson.encodeToString(it) },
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

@Entity(
    tableName = "playback_history",
    indices = [
        Index(value = ["taskId"]),
        Index(value = ["updatedAtMs"]),
    ],
)
data class PlaybackHistoryEntity(
    @PrimaryKey val positionKey: String,
    val taskId: String,
    val positionMs: Long,
    val durationMs: Long,
    val subtitleSelectionJson: String? = null,
    val updatedAtMs: Long,
)

@Dao
interface PlaybackHistoryDao {
    @Query("SELECT * FROM playback_history WHERE positionKey = :positionKey LIMIT 1")
    suspend fun getByKey(positionKey: String): PlaybackHistoryEntity?

    @Upsert
    suspend fun upsert(entity: PlaybackHistoryEntity)

    @Query("DELETE FROM playback_history WHERE positionKey = :positionKey")
    suspend fun deleteByKey(positionKey: String)

    @Query("DELETE FROM playback_history WHERE LOWER(taskId) = LOWER(:taskId)")
    suspend fun deleteByTaskId(taskId: String)

    @Query("SELECT positionKey FROM playback_history WHERE updatedAtMs < :cutoffMs")
    suspend fun getKeysOlderThan(cutoffMs: Long): List<String>

    @Query("DELETE FROM playback_history WHERE updatedAtMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("SELECT positionKey FROM playback_history ORDER BY updatedAtMs DESC LIMIT -1 OFFSET :maxEntries")
    suspend fun getKeysBeyondLimit(maxEntries: Int): List<String>

    @Query(
        "DELETE FROM playback_history WHERE positionKey IN " +
            "(SELECT positionKey FROM playback_history ORDER BY updatedAtMs DESC LIMIT -1 OFFSET :maxEntries)",
    )
    suspend fun pruneToLimit(maxEntries: Int): Int

    @Query("SELECT COUNT(*) FROM playback_history")
    suspend fun count(): Int
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `playback_history` (
                `positionKey` TEXT NOT NULL,
                `taskId` TEXT NOT NULL,
                `positionMs` INTEGER NOT NULL,
                `durationMs` INTEGER NOT NULL,
                `subtitleSelectionJson` TEXT,
                `updatedAtMs` INTEGER NOT NULL,
                PRIMARY KEY(`positionKey`)
            )
            """.trimIndent(),
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_playback_history_taskId` ON `playback_history` (`taskId`)",
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_playback_history_updatedAtMs` ON `playback_history` (`updatedAtMs`)",
        )
    }
}

@Database(
    entities = [DownloadTaskEntity::class, PlaybackHistoryEntity::class],
    version = 8,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
}
