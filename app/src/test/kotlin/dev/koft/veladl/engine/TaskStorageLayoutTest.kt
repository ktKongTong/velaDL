package dev.koft.veladl.engine

import dev.koft.veladl.domain.model.TorrentFileEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TaskStorageLayoutTest {
    private fun entry(index: Int, path: String, size: Long = 100L, selected: Boolean = true) =
        TorrentFileEntry(
            index = index,
            path = path,
            sizeBytes = size,
            downloadedBytes = if (selected) size else 0L,
            isVideo = true,
            selected = selected,
        )

    @Test
    fun `single file finalizes directly into download root and cleans working dir and hidden records`() {
        val root = Files.createTempDirectory("layout_single").toFile()
        try {
            val hash = "a".repeat(40)
            val working = TaskStorageLayout.workingDir(root, hash).apply { mkdirs() }
            assertEquals(File(root, ".tasks/$hash").absolutePath, working.absolutePath)

            File(working, "content").mkdirs()
            File(working, "content/movie.mp4").writeText("video")
            File(working, ".${hash.uppercase()}.js").writeText("external-record")

            val result = TaskStorageLayout.finalizeCompletedTask(
                downloadRoot = root,
                workingDir = working,
                taskTitle = "movie",
                files = listOf(entry(0, "content/movie.mp4")),
            )

            assertEquals(root.absolutePath, result.finalSaveDir.absolutePath)
            assertTrue(result.movedAny)
            assertEquals("movie.mp4", result.updatedFiles.single().path)
            assertTrue(File(root, "movie.mp4").isFile)
            assertFalse(working.exists())
            assertFalse(File(root, ".tasks").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `multi file with common folder preserves folder structure and removes records`() {
        val root = Files.createTempDirectory("layout_multi_folder").toFile()
        try {
            val hash = "b".repeat(40)
            val working = TaskStorageLayout.workingDir(root, hash).apply { mkdirs() }
            File(working, "ShowS01").mkdirs()
            File(working, "ShowS01/ep01.mkv").writeText("ep1")
            File(working, "ShowS01/ep02.mkv").writeText("ep2")
            File(working, ".${hash.uppercase()}.js").writeText("record")

            val result = TaskStorageLayout.finalizeCompletedTask(
                downloadRoot = root,
                workingDir = working,
                taskTitle = "ShowS01",
                files = listOf(
                    entry(0, "ShowS01/ep01.mkv", selected = true),
                    entry(1, "ShowS01/ep02.mkv", selected = true),
                ),
            )

            assertEquals(root.absolutePath, result.finalSaveDir.absolutePath)
            assertTrue(File(root, "ShowS01/ep01.mkv").isFile)
            assertTrue(File(root, "ShowS01/ep02.mkv").isFile)
            assertFalse(working.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `loose multi file torrent wraps inside sanitized task folder`() {
        val root = Files.createTempDirectory("layout_multi_loose").toFile()
        try {
            val hash = "c".repeat(40)
            val working = TaskStorageLayout.workingDir(root, hash).apply { mkdirs() }
            File(working, "ep01.mkv").writeText("ep1")
            File(working, "ep02.mkv").writeText("ep2")

            val result = TaskStorageLayout.finalizeCompletedTask(
                downloadRoot = root,
                workingDir = working,
                taskTitle = "My:Show",
                files = listOf(
                    entry(0, "ep01.mkv"),
                    entry(1, "ep02.mkv"),
                ),
            )

            assertTrue(File(root, "My_Show/ep01.mkv").isFile)
            assertTrue(File(root, "My_Show/ep02.mkv").isFile)
            assertEquals("My_Show/ep01.mkv", result.updatedFiles[0].path)
            assertFalse(working.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `restore moves finalized files back to working dir without losing data`() {
        val root = Files.createTempDirectory("layout_restore").toFile()
        try {
            val hash = "d".repeat(40)
            val working = TaskStorageLayout.workingDir(root, hash)
            File(root, "ep01.mkv").writeText("done")

            val restored = TaskStorageLayout.restoreCompletedFilesToWorkingDir(
                downloadRoot = root,
                workingDir = working,
                files = listOf(entry(0, "ep01.mkv"), entry(1, "ep02.mkv", selected = false)),
                originalRelPathByIndex = mapOf(0 to "content/ep01.mkv", 1 to "content/ep02.mkv"),
            )

            assertTrue(restored)
            assertTrue(File(working, "content/ep01.mkv").isFile)
            assertFalse(File(root, "ep01.mkv").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `delete removes only this task files and never touches sibling tasks or root`() {
        val root = Files.createTempDirectory("layout_delete").toFile()
        try {
            val hashA = "e".repeat(40)
            val hashB = "f".repeat(40)
            val workA = TaskStorageLayout.workingDir(root, hashA).apply { mkdirs() }
            val workB = TaskStorageLayout.workingDir(root, hashB).apply { mkdirs() }
            File(workA, "part.bin").writeText("a")
            File(workB, "part.bin").writeText("b")
            File(root, "other.mp4").writeText("keep")
            File(root, "ShowA").mkdirs()
            File(root, "ShowA/ep01.mkv").writeText("del")

            TaskStorageLayout.deleteTaskFiles(
                downloadRoot = root,
                infoHash = hashA,
                recordedSavePath = workA.absolutePath,
                files = listOf(entry(0, "ShowA/ep01.mkv")),
            )

            assertFalse(workA.exists())
            assertFalse(File(root, "ShowA").exists())
            assertTrue(workB.isDirectory)
            assertTrue(File(root, "other.mp4").isFile)
        } finally {
            root.deleteRecursively()
        }
    }
}
