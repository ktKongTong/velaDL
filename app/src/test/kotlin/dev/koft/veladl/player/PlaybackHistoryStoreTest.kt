package dev.koft.veladl.player

import dev.koft.veladl.data.local.PlaybackHistoryDao
import dev.koft.veladl.data.local.PlaybackHistoryEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlaybackHistoryStoreTest {

    private class FakePlaybackHistoryDao : PlaybackHistoryDao {
        val rows = LinkedHashMap<String, PlaybackHistoryEntity>()

        override suspend fun getByKey(positionKey: String): PlaybackHistoryEntity? = rows[positionKey]

        override suspend fun upsert(entity: PlaybackHistoryEntity) {
            rows[entity.positionKey] = entity
        }

        override suspend fun deleteByKey(positionKey: String) {
            rows.remove(positionKey)
        }

        override suspend fun deleteByTaskId(taskId: String) {
            rows.entries.removeAll { it.value.taskId.equals(taskId, ignoreCase = true) }
        }

        override suspend fun getKeysOlderThan(cutoffMs: Long): List<String> =
            rows.values.filter { it.updatedAtMs < cutoffMs }.map { it.positionKey }

        override suspend fun deleteOlderThan(cutoffMs: Long): Int {
            val before = rows.size
            rows.entries.removeAll { it.value.updatedAtMs < cutoffMs }
            return before - rows.size
        }

        override suspend fun getKeysBeyondLimit(maxEntries: Int): List<String> =
            rows.values.sortedByDescending { it.updatedAtMs }.drop(maxEntries).map { it.positionKey }

        override suspend fun pruneToLimit(maxEntries: Int): Int {
            val drop = getKeysBeyondLimit(maxEntries)
            drop.forEach(rows::remove)
            return drop.size
        }

        override suspend fun count(): Int = rows.size
    }

    @Test
    fun `sanitizeResumePosition filters too-early and near-end timestamps`() {
        assertEquals(0L, PlaybackHistoryStore.sanitizeResumePosition(0L, 60_000L))
        assertEquals(0L, PlaybackHistoryStore.sanitizeResumePosition(4_999L, 60_000L))
        assertEquals(12_000L, PlaybackHistoryStore.sanitizeResumePosition(12_000L, 60_000L))
        assertEquals(0L, PlaybackHistoryStore.sanitizeResumePosition(59_000L, 60_000L))
        assertEquals(12_000L, PlaybackHistoryStore.sanitizeResumePosition(12_000L, 0L))
    }

    @Test
    fun `savePosition and saveSubtitleSelection merge without clobbering each other`() = runTest {
        val dao = FakePlaybackHistoryDao()
        var now = 1_000L
        val store = PlaybackHistoryStore(dao = dao, clockMs = { now })

        store.savePosition("abc:0", "ABC", 45_000L, 120_000L)
        now = 2_000L
        val sub = SavedSubtitleSelection(disabled = false, trackId = "online:1", isExternal = true, label = "chs.ass")
        store.saveSubtitleSelection("abc:0", "ABC", sub)

        val loaded = store.loadRecord("abc:0")
        assertNotNull(loaded)
        assertEquals(45_000L, loaded!!.positionMs)
        assertEquals(120_000L, loaded.durationMs)
        assertEquals(sub, loaded.subtitleSelection)
        assertEquals("abc", dao.rows["abc:0"]?.taskId)

        // Updating position to end (0) keeps the row because subtitle selection still exists.
        now = 3_000L
        store.savePosition("abc:0", "ABC", 119_500L, 120_000L)
        val afterFinish = store.loadRecord("abc:0")
        assertNotNull(afterFinish)
        assertEquals(0L, afterFinish!!.positionMs)
        assertEquals(sub, afterFinish.subtitleSelection)

        // Saving near-end position when no subtitle selection exists removes the row.
        store.savePosition("def:0", "def", 12_000L, 100_000L)
        assertNotNull(dao.rows["def:0"])
        store.savePosition("def:0", "def", 99_000L, 100_000L)
        assertNull(dao.rows["def:0"])
    }

    @Test
    fun `pruneSubtitleRootDir removes expired empty and oldest over-budget directories`() {
        val root = File.createTempFile("vela_sub_prune", "").apply {
            delete()
            mkdirs()
        }
        try {
            val expired = File(root, "old").apply { mkdirs() }
            File(expired, "a.srt").apply {
                writeBytes(ByteArray(10))
                setLastModified(1_000L)
            }
            val emptyDir = File(root, "empty").apply { mkdirs() }

            val keepOld = File(root, "keep_older").apply { mkdirs() }
            File(keepOld, "b.srt").apply {
                writeBytes(ByteArray(60))
                setLastModified(5_000L)
            }
            val keepNew = File(root, "keep_newer").apply { mkdirs() }
            File(keepNew, "c.srt").apply {
                writeBytes(ByteArray(60))
                setLastModified(9_000L)
            }

            PlaybackHistoryStore.pruneSubtitleRootDir(
                root = root,
                cutoffMs = 3_000L,
                maxTotalBytes = 100L,
            )

            assertFalse(expired.exists())
            assertFalse(emptyDir.exists())
            assertFalse(keepOld.exists())
            assertTrue(keepNew.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
