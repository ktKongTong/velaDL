package dev.koft.veladl.data.media

import dev.koft.veladl.domain.media.AdultReleaseCodeExtractor
import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import dev.koft.veladl.domain.model.isArchiveFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

sealed interface TaskScrapeOutcome {
    data class Found(val mediaInfo: MediaInfo) : TaskScrapeOutcome
    data object NotFound : TaskScrapeOutcome
    data object Skipped : TaskScrapeOutcome
    data object TransientError : TaskScrapeOutcome
}

/**
 * Universal task metadata scraper covering direct magnets, `.torrent` files, HTTP downloads,
 * and archived video releases (e.g. `.zip`, `.rar`, `.7z`, `.part1.rar`, `.tar.gz`).
 *
 * Wraps the existing [MediaMetadataResolver] chain without altering `ReleaseTitleParser` or
 * `AdultReleaseCodeExtractor`, stripping trailing archive extensions before parsing.
 */
class TaskMediaScraper(
    private val resolver: MediaMetadataResolver,
    private val maxConcurrency: Int = 2,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val stateMutex = Mutex()
    private val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val attemptedSignatures = HashMap<String, String>()
    private val transientCooldownUntilMs = HashMap<String, Long>()
    private val inFlight = HashMap<String, CompletableDeferred<TaskScrapeOutcome>>()

    internal fun stripArchiveExtensions(raw: String): String =
        TaskReleaseTagExtractor.stripArchiveExtensions(raw)

    internal fun extractCandidateTitles(task: DownloadTask): List<String> {
        val hash = task.infoHash.trim().lowercase()
        val result = ArrayList<String>(3)
        val seen = HashSet<String>()

        fun addCandidate(raw: String?) {
            if (result.size >= 3) return
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return
            if (HEX_40_REGEX.matches(trimmed) || trimmed.equals(hash, ignoreCase = true)) return
            val cleaned = stripArchiveExtensions(trimmed)
            if (cleaned.isEmpty() || HEX_40_REGEX.matches(cleaned) || cleaned.equals(hash, ignoreCase = true)) return
            val key = cleaned.lowercase()
            if (seen.add(key)) {
                result.add(cleaned)
            }
        }

        addCandidate(task.title)

        val largestVideo = task.files
            .filter { it.selected && it.isVideo }
            .maxByOrNull { it.sizeBytes }
            ?: task.files.filter { it.isVideo }.maxByOrNull { it.sizeBytes }
        addCandidate(largestVideo?.name)

        val largestArchive = task.files
            .filter { it.selected && isArchiveFileName(it.path) }
            .maxByOrNull { it.sizeBytes }
            ?: task.files.filter { isArchiveFileName(it.path) }.maxByOrNull { it.sizeBytes }
        addCandidate(largestArchive?.name)

        return result
    }

    fun shouldAutoScrape(task: DownloadTask): Boolean {
        val existingMedia = task.mediaInfo
        if (existingMedia != null && !existingMedia.isSparsePluginSeed) return false
        val candidates = extractCandidateTitles(task)
        if (candidates.isEmpty()) return false
        if (task.files.isEmpty()) return true
        if (task.files.any { it.isVideo || isArchiveFileName(it.path) } || isArchiveFileName(task.title)) {
            return true
        }
        return candidates.any { candidate ->
            AdultReleaseCodeExtractor.extract(candidate) != null ||
                hasVideoSignal(ReleaseTitleParser.parse(candidate))
        }
    }

    internal fun strategiesFor(
        rawTitle: String,
        parsed: ParsedReleaseTitle,
        has40HexHash: Boolean,
    ): List<String> {
        val videoStrategy = if (hasVideoSignal(parsed)) "video" else "video_relaxed"
        val animeStrategy = if (has40HexHash) "mikan" else "anime"

        if (AdultReleaseCodeExtractor.extract(rawTitle) != null) {
            return buildList {
                add("adult")
                if (parsed.year != null || parsed.season != null || parsed.episode != null) {
                    add("video")
                }
            }
        }
        if (CJK_REGEX.containsMatchIn(rawTitle) &&
            (parsed.releaseGroup != null || parsed.episode != null || KANA_REGEX.containsMatchIn(rawTitle))
        ) {
            return listOf(animeStrategy, videoStrategy)
        }
        if (CJK_REGEX.containsMatchIn(rawTitle)) {
            return listOf(videoStrategy, animeStrategy)
        }
        return when {
            hasVideoSignal(parsed) -> listOf("video")
            (parsed.cleanTitle?.length ?: 0) >= 3 -> listOf("video_relaxed")
            else -> emptyList()
        }
    }

    suspend fun scrape(task: DownloadTask, force: Boolean = false): TaskScrapeOutcome {
        val hash = task.infoHash.trim().lowercase()
        val candidates = extractCandidateTitles(task)
        if (candidates.isEmpty()) return TaskScrapeOutcome.Skipped
        if (!force && !shouldAutoScrape(task)) return TaskScrapeOutcome.Skipped

        val signature = "$hash|${candidates.joinToString("|")}"

        val (deferred, isOwner) = stateMutex.withLock {
            if (force) {
                attemptedSignatures.remove(hash)
                transientCooldownUntilMs.remove(hash)
            } else {
                if (attemptedSignatures[hash] == signature) {
                    return TaskScrapeOutcome.Skipped
                }
                val cooldownUntil = transientCooldownUntilMs[hash] ?: 0L
                if (cooldownUntil > nowMs()) {
                    return TaskScrapeOutcome.Skipped
                }
            }
            val existing = inFlight[hash]
            if (existing != null && existing.isActive) {
                existing to false
            } else {
                val created = CompletableDeferred<TaskScrapeOutcome>()
                inFlight[hash] = created
                created to true
            }
        }
        if (!isOwner) {
            return if (force) {
                deferred.await()
                scrape(task, force = true)
            } else {
                deferred.await()
            }
        }

        return try {
            val outcome = semaphore.withPermit {
                val has40HexHash = HEX_40_REGEX.matches(hash)
                var sawTransient = false
                var found: MediaInfo? = null

                outer@ for (candidate in candidates) {
                    val parsed = ReleaseTitleParser.parse(candidate)
                    val strategies = strategiesFor(candidate, parsed, has40HexHash)
                    for (strategy in strategies) {
                        val synthetic = MagnetResult(
                            id = "task:$hash",
                            title = candidate,
                            magnetUri = task.magnetUri,
                            infoHash = hash,
                            sizeBytes = task.totalBytes,
                            seeders = 0,
                            leechers = 0,
                            sourceName = "task",
                            enrichStrategy = strategy,
                        )
                        if (!resolver.supports(synthetic, parsed)) continue
                        when (val lookup = resolver.resolve(synthetic, parsed, sourceOrigin = null)) {
                            is MetadataLookupResult.Found -> {
                                found = lookup.info
                                break@outer
                            }
                            MetadataLookupResult.TransientError -> sawTransient = true
                            MetadataLookupResult.NotFound,
                            MetadataLookupResult.Skipped,
                            -> Unit
                        }
                    }
                }

                val resolvedFound = found
                when {
                    resolvedFound != null -> {
                        val existing = task.mediaInfo
                        val extractedTags = TaskReleaseTagExtractor.extractForTask(task).toOrderedList()
                        val mergedTags = buildList {
                            if (existing != null && existing.isSparsePluginSeed) addAll(existing.tags)
                            addAll(resolvedFound.tags)
                            addAll(extractedTags)
                        }.distinct()
                        val enrichedMedia = resolvedFound.copy(
                            coverUrl = existing?.takeIf { it.isSparsePluginSeed && !it.coverUrl.isNullOrBlank() }?.coverUrl
                                ?: resolvedFound.coverUrl,
                            tags = mergedTags,
                        )
                        stateMutex.withLock {
                            attemptedSignatures[hash] = signature
                            transientCooldownUntilMs.remove(hash)
                        }
                        TaskScrapeOutcome.Found(enrichedMedia)
                    }
                    sawTransient -> {
                        stateMutex.withLock {
                            transientCooldownUntilMs[hash] = nowMs() + TRANSIENT_COOLDOWN_MS
                        }
                        TaskScrapeOutcome.TransientError
                    }
                    else -> {
                        stateMutex.withLock {
                            attemptedSignatures[hash] = signature
                            transientCooldownUntilMs.remove(hash)
                        }
                        TaskScrapeOutcome.NotFound
                    }
                }
            }
            deferred.complete(outcome)
            outcome
        } catch (ce: CancellationException) {
            deferred.cancel(ce)
            throw ce
        } catch (_: Throwable) {
            deferred.complete(TaskScrapeOutcome.TransientError)
            TaskScrapeOutcome.TransientError
        } finally {
            withContext(NonCancellable) {
                stateMutex.withLock {
                    if (inFlight[hash] === deferred) {
                        inFlight.remove(hash)
                    }
                }
            }
        }
    }

    private fun hasVideoSignal(parsed: ParsedReleaseTitle): Boolean =
        parsed.resolution != null ||
            parsed.codec != null ||
            parsed.year != null ||
            parsed.season != null ||
            parsed.episode != null

    private companion object {
        const val TRANSIENT_COOLDOWN_MS = 60_000L
        val HEX_40_REGEX = Regex("""^[0-9a-f]{40}$""", RegexOption.IGNORE_CASE)
        val CJK_REGEX = Regex("""[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF]""")
        val KANA_REGEX = Regex("""[\u3040-\u30FF]""")
    }
}
