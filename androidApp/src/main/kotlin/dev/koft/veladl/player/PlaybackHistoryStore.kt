package dev.koft.veladl.player

import android.content.Context
import dev.koft.veladl.data.local.PlaybackHistoryDao
import dev.koft.veladl.data.local.PlaybackHistoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

data class PlaybackHistoryRecord(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val subtitleSelection: SavedSubtitleSelection? = null,
)

/**
 * Room-backed per-video playback history store (`playback_history` table) with TTL expiry,
 * LRU row cap, and orphaned `filesDir/subtitles/` pruning.
 */
class PlaybackHistoryStore(
    private val dao: PlaybackHistoryDao,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun loadRecord(
        positionKey: String,
        legacyStore: PlayerPositionStore? = null,
    ): PlaybackHistoryRecord? = withContext(Dispatchers.IO) {
        if (positionKey.isBlank()) return@withContext null
        val existing = dao.getByKey(positionKey)
        if (existing != null) {
            return@withContext PlaybackHistoryRecord(
                positionMs = sanitizeResumePosition(existing.positionMs, existing.durationMs),
                durationMs = existing.durationMs,
                subtitleSelection = decodeSubtitle(existing.subtitleSelectionJson),
            )
        }
        val legacy = legacyStore?.consumeLegacyEntry(positionKey) ?: return@withContext null
        val now = clockMs()
        val pos = sanitizeResumePosition(legacy.first, 0L)
        if (pos > 0L || legacy.second != null) {
            dao.upsert(
                PlaybackHistoryEntity(
                    positionKey = positionKey,
                    taskId = extractTaskId(positionKey),
                    positionMs = pos,
                    durationMs = 0L,
                    subtitleSelectionJson = legacy.second?.let {
                        historyJson.encodeToString(SavedSubtitleSelection.serializer(), it)
                    },
                    updatedAtMs = now,
                ),
            )
            return@withContext PlaybackHistoryRecord(
                positionMs = pos,
                durationMs = 0L,
                subtitleSelection = legacy.second,
            )
        }
        null
    }

    suspend fun savePosition(
        positionKey: String,
        taskId: String,
        positionMs: Long,
        durationMs: Long,
    ) = withContext(Dispatchers.IO) {
        if (positionKey.isBlank()) return@withContext
        val sanitizedPos = sanitizeResumePosition(positionMs, durationMs)
        val existing = dao.getByKey(positionKey)
        if (sanitizedPos <= 0L && existing?.subtitleSelectionJson.isNullOrBlank()) {
            if (existing != null) {
                dao.deleteByKey(positionKey)
            }
            return@withContext
        }
        dao.upsert(
            PlaybackHistoryEntity(
                positionKey = positionKey,
                taskId = taskId.ifBlank { existing?.taskId.orEmpty() }.lowercase(),
                positionMs = sanitizedPos,
                durationMs = durationMs.coerceAtLeast(0L),
                subtitleSelectionJson = existing?.subtitleSelectionJson,
                updatedAtMs = clockMs(),
            ),
        )
    }

    suspend fun saveSubtitleSelection(
        positionKey: String,
        taskId: String,
        selection: SavedSubtitleSelection,
    ) = withContext(Dispatchers.IO) {
        if (positionKey.isBlank()) return@withContext
        val existing = dao.getByKey(positionKey)
        val encoded = historyJson.encodeToString(SavedSubtitleSelection.serializer(), selection)
        dao.upsert(
            PlaybackHistoryEntity(
                positionKey = positionKey,
                taskId = taskId.ifBlank { existing?.taskId.orEmpty() }.lowercase(),
                positionMs = existing?.positionMs ?: 0L,
                durationMs = existing?.durationMs ?: 0L,
                subtitleSelectionJson = encoded,
                updatedAtMs = clockMs(),
            ),
        )
    }

    /**
     * Removes expired / over-cap history rows along with their cached subtitle directories, and
     * clears any legacy per-file keys remaining in `vela_player_prefs`.
     */
    suspend fun pruneExpired(
        context: Context,
        legacyStore: PlayerPositionStore? = null,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
        ttlMs: Long = DEFAULT_TTL_MS,
        maxSubtitleBytes: Long = DEFAULT_MAX_SUBTITLE_DIR_BYTES,
    ) = withContext(Dispatchers.IO) {
        val now = clockMs()
        val cutoffMs = now - ttlMs

        val expiredKeys = dao.getKeysOlderThan(cutoffMs)
        if (expiredKeys.isNotEmpty()) {
            dao.deleteOlderThan(cutoffMs)
            deleteSubtitleDirs(context, expiredKeys)
        }

        val overflowKeys = dao.getKeysBeyondLimit(maxEntries.coerceAtLeast(1))
        if (overflowKeys.isNotEmpty()) {
            dao.pruneToLimit(maxEntries.coerceAtLeast(1))
            deleteSubtitleDirs(context, overflowKeys)
        }

        pruneSubtitleRootDir(
            root = File(context.filesDir, "subtitles"),
            cutoffMs = cutoffMs,
            maxTotalBytes = maxSubtitleBytes,
        )

        legacyStore?.clearLegacyPerFileEntries()
    }

    private fun deleteSubtitleDirs(context: Context, positionKeys: List<String>) {
        val root = File(context.filesDir, "subtitles")
        if (!root.isDirectory) return
        for (key in positionKeys) {
            val dir = File(root, SubtitleSupport.subtitleDirName(key))
            if (dir.isDirectory) {
                runCatching { dir.deleteRecursively() }
            }
        }
    }

    private fun decodeSubtitle(raw: String?): SavedSubtitleSelection? {
        val text = raw?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { historyJson.decodeFromString<SavedSubtitleSelection>(text) }.getOrNull()
    }

    private fun extractTaskId(positionKey: String): String {
        val idx = positionKey.indexOf(':')
        return if (idx > 0 && !positionKey.startsWith("http", ignoreCase = true) && !positionKey.startsWith("file:", ignoreCase = true)) {
            positionKey.substring(0, idx).lowercase()
        } else {
            ""
        }
    }

    companion object {
        const val MIN_RESUME_MS = 5_000L
        const val MAX_RESUME_RATIO = 0.97f
        const val DEFAULT_MAX_ENTRIES = 200
        const val DEFAULT_TTL_MS = 90L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_SUBTITLE_DIR_BYTES = 100L * 1024L * 1024L

        private val historyJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun sanitizeResumePosition(positionMs: Long, durationMs: Long): Long {
            if (positionMs < MIN_RESUME_MS) return 0L
            if (durationMs > 0L && positionMs >= (durationMs * MAX_RESUME_RATIO).toLong()) return 0L
            return positionMs
        }

        internal fun pruneSubtitleRootDir(
            root: File,
            cutoffMs: Long,
            maxTotalBytes: Long,
        ) {
            if (!root.isDirectory) return
            val dirs = root.listFiles()?.filter { it.isDirectory }.orEmpty()
            val survivors = mutableListOf<Triple<File, Long, Long>>()
            for (dir in dirs) {
                val files = dir.walkTopDown().filter { it.isFile }.toList()
                val lastMod = files.maxOfOrNull { it.lastModified() } ?: dir.lastModified()
                if (files.isEmpty() || lastMod < cutoffMs) {
                    runCatching { dir.deleteRecursively() }
                } else {
                    val bytes = files.sumOf { it.length() }
                    survivors += Triple(dir, lastMod, bytes)
                }
            }
            var totalBytes = survivors.sumOf { it.third }
            if (totalBytes > maxTotalBytes) {
                for ((dir, _, bytes) in survivors.sortedBy { it.second }) {
                    if (totalBytes <= maxTotalBytes) break
                    if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                        totalBytes -= bytes
                    }
                }
            }
        }
    }
}
