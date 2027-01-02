package dev.koft.veladl.engine

import dev.koft.veladl.domain.model.TorrentFileEntry
import java.io.File

data class FinalizeTaskResult(
    val finalSaveDir: File,
    val updatedFiles: List<TorrentFileEntry>,
    val movedAny: Boolean,
)

/**
 * Engine-agnostic download directory layout:
 * - Active/incomplete tasks download into `<downloadRoot>/.tasks/<infoHash>/` together with any
 *   engine-specific resume/record files, isolating in-progress work per task.
 * - Completed tasks are moved to their expected final location under `<downloadRoot>/` and the
 *   working folder (including hidden engine record files) is removed.
 * - When a completed task is reactivated (e.g. selecting additional files), existing completed
 *   files are moved back into the working folder via same-volume rename so nothing is re-downloaded.
 */
object TaskStorageLayout {
    const val WORKING_ROOT_NAME = ".tasks"

    fun workingDir(downloadRoot: File, infoHash: String): File =
        File(File(downloadRoot, WORKING_ROOT_NAME), infoHash.trim().lowercase())

    fun isWorkingDir(downloadRoot: File, dir: File): Boolean = runCatching {
        val workingRoot = File(downloadRoot, WORKING_ROOT_NAME).canonicalFile
        val candidate = dir.canonicalFile
        candidate.parentFile == workingRoot
    }.getOrDefault(false)

    private val COMPOUND_EXTENSIONS = listOf(
        ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz", ".tar.lzma",
    )

    fun resolveUniqueRelativePath(baseDir: File, relativePath: String): String {
        val clean = relativePath.replace('\\', '/').trim('/')
        if (clean.isEmpty()) return clean
        if (!File(baseDir, clean).exists()) return clean

        val parent = if ('/' in clean) clean.substringBeforeLast('/') + "/" else ""
        val fileName = clean.substringAfterLast('/')
        val (stem, ext) = splitStemAndExtension(fileName)

        var counter = 1
        while (counter < 10_000) {
            val candidate = "$parent$stem ($counter)$ext"
            if (!File(baseDir, candidate).exists()) return candidate
            counter++
        }
        return "$parent$stem (${System.currentTimeMillis()})$ext"
    }

    fun resolveUniqueFolderName(baseDir: File, folderName: String): String {
        val clean = sanitizeFolderName(folderName)
        if (!File(baseDir, clean).exists()) return clean
        var counter = 1
        while (counter < 10_000) {
            val candidate = "$clean ($counter)"
            if (!File(baseDir, candidate).exists()) return candidate
            counter++
        }
        return "$clean (${System.currentTimeMillis()})"
    }

    private fun splitStemAndExtension(fileName: String): Pair<String, String> {
        val lower = fileName.lowercase()
        val compound = COMPOUND_EXTENSIONS.firstOrNull { lower.endsWith(it) && fileName.length > it.length }
        if (compound != null) {
            return fileName.dropLast(compound.length) to fileName.takeLast(compound.length)
        }
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0) return fileName to ""
        return fileName.substring(0, dot) to fileName.substring(dot)
    }

    fun finalizeCompletedTask(
        downloadRoot: File,
        workingDir: File,
        taskTitle: String,
        files: List<TorrentFileEntry>,
    ): FinalizeTaskResult {
        if (!workingDir.isDirectory) {
            return FinalizeTaskResult(
                finalSaveDir = downloadRoot,
                updatedFiles = files,
                movedAny = false,
            )
        }

        val selectedCompleted = files.filter { it.selected }
        if (selectedCompleted.isEmpty()) {
            return FinalizeTaskResult(
                finalSaveDir = workingDir,
                updatedFiles = files,
                movedAny = false,
            )
        }

        val singleFileMode = files.size == 1
        val needsWrapperFolder = !singleFileMode && !hasCommonTopFolder(selectedCompleted.map { it.path })
        val originalTopFolder = when {
            singleFileMode -> ""
            needsWrapperFolder -> sanitizeFolderName(taskTitle)
            else -> selectedCompleted.first().path.replace('\\', '/').trim('/').substringBefore('/')
        }
        val targetTopFolder = if (singleFileMode) {
            ""
        } else {
            resolveUniqueFolderName(downloadRoot, originalTopFolder)
        }

        var movedAny = false
        var allPresentAtDest = true
        val updatedFiles = files.map { entry ->
            if (!entry.selected) return@map entry
            val baseRelDest = computeFinalRelativePath(
                entryPath = entry.path,
                singleFileMode = singleFileMode,
                wrapperFolder = if (needsWrapperFolder) targetTopFolder else "",
            )
            if (baseRelDest.isEmpty()) return@map entry

            val relDest = when {
                singleFileMode -> resolveUniqueRelativePath(downloadRoot, baseRelDest)
                !needsWrapperFolder && originalTopFolder.isNotEmpty() && targetTopFolder != originalTopFolder &&
                    baseRelDest.startsWith("$originalTopFolder/") ->
                    "$targetTopFolder/${baseRelDest.removePrefix("$originalTopFolder/")}"
                else -> baseRelDest
            }

            val dest = File(downloadRoot, relDest)
            if (!isInsideDir(downloadRoot, dest)) {
                allPresentAtDest = false
                return@map entry
            }

            val src = resolveSourceInWorkingDir(workingDir, entry.path, taskTitle)
            if (src != null && src.isFile) {
                val moved = moveFile(src, dest, allowOverwrite = false)
                if (moved) {
                    movedAny = true
                    entry.copy(path = relDest)
                } else {
                    allPresentAtDest = false
                    entry
                }
            } else if (dest.isFile) {
                entry.copy(path = relDest)
            } else {
                allPresentAtDest = false
                entry
            }
        }

        if (allPresentAtDest) {
            try { workingDir.deleteRecursively() } catch (_: Throwable) {}
            pruneEmptyParents(workingDir.parentFile, stopAt = downloadRoot)
            return FinalizeTaskResult(
                finalSaveDir = downloadRoot,
                updatedFiles = updatedFiles,
                movedAny = movedAny,
            )
        }

        return FinalizeTaskResult(
            finalSaveDir = workingDir,
            updatedFiles = updatedFiles,
            movedAny = movedAny,
        )
    }

    /**
     * Moves already-completed files from `<downloadRoot>` back into `<workingDir>` so an engine
     * can resume/expand a previously finalized task without re-downloading completed files.
     */
    fun restoreCompletedFilesToWorkingDir(
        downloadRoot: File,
        workingDir: File,
        files: List<TorrentFileEntry>,
        originalRelPathByIndex: Map<Int, String> = emptyMap(),
    ): Boolean {
        var restoredAny = false
        for (entry in files) {
            val currentRel = entry.path.replace('\\', '/').trim('/')
            if (currentRel.isEmpty()) continue
            val src = File(downloadRoot, currentRel)
            if (!src.isFile || !isInsideDir(downloadRoot, src)) continue
            val targetRel = (originalRelPathByIndex[entry.index] ?: currentRel)
                .replace('\\', '/')
                .trim('/')
            if (targetRel.isEmpty()) continue
            val dest = File(workingDir, targetRel)
            if (!isInsideDir(workingDir, dest)) continue
            if (moveFile(src, dest, allowOverwrite = true)) {
                restoredAny = true
                pruneEmptyParents(src.parentFile, stopAt = downloadRoot)
            }
        }
        return restoredAny
    }

    fun deleteTaskFiles(
        downloadRoot: File,
        infoHash: String,
        recordedSavePath: String?,
        files: List<TorrentFileEntry>,
        extraWorkingDirs: List<File> = emptyList(),
    ) {
        val candidates = LinkedHashSet<File>()
        candidates += workingDir(downloadRoot, infoHash)
        candidates.addAll(extraWorkingDirs)
        recordedSavePath?.takeIf { it.isNotBlank() }?.let { raw ->
            val recorded = File(raw)
            if (isWorkingDir(downloadRoot, recorded)) {
                candidates += recorded
            }
        }
        candidates.forEach { dir ->
            try {
                if (dir.exists()) dir.deleteRecursively()
            } catch (_: Throwable) {}
        }
        pruneEmptyParents(File(downloadRoot, WORKING_ROOT_NAME), stopAt = downloadRoot)

        for (entry in files) {
            val rel = entry.path.replace('\\', '/').trim('/')
            if (rel.isEmpty()) continue
            val target = File(downloadRoot, rel)
            if (isInsideDir(downloadRoot, target) && target.isFile) {
                try { target.delete() } catch (_: Throwable) {}
                pruneEmptyParents(target.parentFile, stopAt = downloadRoot)
            }
        }
    }

    fun resolveTaskFile(
        downloadRoot: File,
        infoHash: String,
        recordedSavePath: String?,
        relativePaths: List<String>,
    ): File? {
        val working = workingDir(downloadRoot, infoHash)
        val roots = buildList {
            add(working)
            recordedSavePath?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            add(downloadRoot)
        }.distinctBy { it.absolutePath }

        for (root in roots) {
            for (rel in relativePaths) {
                val clean = rel.replace('\\', '/').trim('/')
                if (clean.isEmpty()) continue
                val candidate = File(root, clean)
                if (isInsideDir(root, candidate) && candidate.exists()) {
                    return candidate
                }
            }
        }
        return null
    }

    internal fun computeFinalRelativePath(
        entryPath: String,
        singleFileMode: Boolean,
        wrapperFolder: String,
    ): String {
        val clean = entryPath.replace('\\', '/').trim('/')
        if (clean.isEmpty()) return ""
        return when {
            singleFileMode -> clean.substringAfterLast('/')
            wrapperFolder.isNotEmpty() && !clean.startsWith("$wrapperFolder/") -> "$wrapperFolder/$clean"
            else -> clean
        }
    }

    private fun resolveSourceInWorkingDir(
        workingDir: File,
        entryPath: String,
        taskTitle: String,
    ): File? {
        val clean = entryPath.replace('\\', '/').trim('/')
        if (clean.isEmpty()) return null
        val direct = File(workingDir, clean)
        if (isInsideDir(workingDir, direct) && direct.isFile) return direct
        val base = taskTitle.replace('\\', '/').trim('/')
        if (base.isNotEmpty() && !clean.startsWith("$base/")) {
            val nested = File(workingDir, "$base/$clean")
            if (isInsideDir(workingDir, nested) && nested.isFile) return nested
        }
        return null
    }

    private fun hasCommonTopFolder(paths: List<String>): Boolean {
        val normalized = paths.map { it.replace('\\', '/').trim('/') }.filter { it.isNotEmpty() }
        if (normalized.isEmpty()) return false
        if (normalized.any { '/' !in it }) return false
        val firstTop = normalized.first().substringBefore('/')
        return firstTop.isNotEmpty() && normalized.all { it.substringBefore('/') == firstTop }
    }

    private fun sanitizeFolderName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim('.', ' ')
        return cleaned.ifEmpty { "download" }
    }

    private fun moveFile(src: File, dest: File, allowOverwrite: Boolean): Boolean {
        if (src.absolutePath == dest.absolutePath) return dest.isFile
        dest.parentFile?.mkdirs()
        if (dest.exists()) {
            if (!allowOverwrite) return false
            dest.delete()
        }
        if (src.renameTo(dest)) return true
        return runCatching {
            src.copyTo(dest, overwrite = allowOverwrite)
            src.delete()
            true
        }.getOrDefault(false)
    }

    private fun pruneEmptyParents(startDir: File?, stopAt: File) {
        val stopCanonical = runCatching { stopAt.canonicalFile }.getOrNull() ?: return
        var dir = startDir
        while (dir != null) {
            val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: break
            if (canonical == stopCanonical) break
            if (!canonical.path.startsWith(stopCanonical.path + File.separator)) break
            if (dir.isDirectory && dir.listFiles()?.isEmpty() == true) {
                dir.delete()
                dir = dir.parentFile
            } else {
                break
            }
        }
    }

    private fun isInsideDir(baseDir: File, target: File): Boolean = runCatching {
        val basePath = baseDir.canonicalPath
        val targetPath = target.canonicalPath
        targetPath.startsWith(basePath + File.separator)
    }.getOrDefault(false)
}
