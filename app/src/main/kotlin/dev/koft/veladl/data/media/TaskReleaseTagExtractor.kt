package dev.koft.veladl.data.media

import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import dev.koft.veladl.domain.model.isArchiveFileName
import java.util.Locale

data class ExtractedReleaseTags(
    val releaseGroup: String? = null,
    val episodeTag: String? = null,
    val batchTag: String? = null,
    val specialTag: String? = null,
    val resolution: String? = null,
    val sourceMedium: String? = null,
    val hdrTag: String? = null,
    val codec: String? = null,
    val subtitleTag: String? = null,
) {
    fun toOrderedList(): List<String> = buildList {
        episodeTag?.takeIf { it.isNotBlank() }?.let(::add)
        batchTag?.takeIf { it.isNotBlank() }?.let(::add)
        specialTag?.takeIf { it.isNotBlank() }?.let(::add)
        resolution?.takeIf { it.isNotBlank() }?.let(::add)
        releaseGroup?.takeIf { it.isNotBlank() }?.let(::add)
        subtitleTag?.takeIf { it.isNotBlank() }?.let(::add)
        hdrTag?.takeIf { it.isNotBlank() }?.let(::add)
        codec?.takeIf { it.isNotBlank() }?.let(::add)
        sourceMedium?.takeIf { it.isNotBlank() }?.let(::add)
    }.distinct()
}

/**
 * Extracts structured, human-readable release tags (episode/season, batch/complete/collection,
 * resolution, release group, subtitle language, HDR, codec, source medium) from torrent or file
 * titles without modifying `ReleaseTitleParser`.
 */
object TaskReleaseTagExtractor {
    private val HEX_40_REGEX = Regex("""^[0-9a-f]{40}$""", RegexOption.IGNORE_CASE)
    private val ARCHIVE_EXTENSION_SUFFIX_REGEX = Regex(
        """(?:\.part\d+\.(?:rar|zip|7z)|\.(?:tar\.(?:gz|bz2|xz)|zip|rar|7z|tgz|tar|gz|bz2|xz|iso|cbz|cbr|r\d{2}|z\d{2}|\d{3}))$""",
        RegexOption.IGNORE_CASE,
    )
    private val COMBINED_SEASON_EPISODE_REGEX = Regex(
        """\b(?:S|Season\s*)(\d{1,2})[\s._-]*(?:EP?|Episode)[\s._-]*(\d{1,3}(?:\s*[-~～]\s*(?:EP?)?\d{1,3})?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val MULTI_SEASON_EN_REGEX = Regex(
        """\bS(\d{1,2})\s*[-~～+]\s*S(\d{1,2})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val MULTI_SEASON_CN_REGEX = Regex(
        """第\s*(\d{1,2})\s*[-~～]\s*(\d{1,2})\s*[季期]""",
    )
    private val CN_ALL_EPISODES_REGEX = Regex("""全\s*(\d{1,3})\s*[话集話]""")
    private val CN_COMPLETE_REGEX = Regex("""全集|完整版|完结|完結""")
    private val EN_COMPLETE_REGEX = Regex("""\bcomplete\b""", RegexOption.IGNORE_CASE)
    private val EXPLICIT_COLLECTION_REGEX = Regex(
        """合集|\bbatch\b|\bcollection\b|\bseason\s*pack\b""",
        RegexOption.IGNORE_CASE,
    )
    private val MOVIE_SPECIAL_REGEX = Regex("""剧场版|劇場版""")
    private val OVA_REGEX = Regex("""\bOVA\b""", RegexOption.IGNORE_CASE)
    private val OAD_REGEX = Regex("""\bOAD\b""", RegexOption.IGNORE_CASE)
    private val DOVI_EXPLICIT_REGEX = Regex("""Dolby[\s._-]?Vision|\bDoVi\b""", RegexOption.IGNORE_CASE)
    private val DV_SHORT_REGEX = Regex("""\bDV\b""", RegexOption.IGNORE_CASE)
    private val HDR10_PLUS_REGEX = Regex("""\bHDR10\+""", RegexOption.IGNORE_CASE)
    private val HDR_REGEX = Regex("""\bHDR(?:10)?\b""", RegexOption.IGNORE_CASE)
    private val REMUX_REGEX = Regex("""\bREMUX\b""", RegexOption.IGNORE_CASE)
    private val BLURAY_REGEX = Regex("""\b(?:Blu[\s._-]?Ray|BDRip|BD[\s._-]?Rip)\b""", RegexOption.IGNORE_CASE)
    private val WEBDL_REGEX = Regex("""\bWEB[\s._-]?DL\b""", RegexOption.IGNORE_CASE)
    private val WEBRIP_REGEX = Regex("""\bWEB[\s._-]?Rip\b""", RegexOption.IGNORE_CASE)
    private val PROMO_GROUP_REGEX = Regex("""招募|招新|搬运|搬運|地址|发布页|發布頁|月新番""")
    private val PURE_DIGITS_OR_HEX_REGEX = Regex("""^(?:\d+|[0-9a-f]{8})$""", RegexOption.IGNORE_CASE)
    private val HIGHLIGHT_TAG_REGEX = Regex(
        """^(?:S\d{2}(?:E\d{2,3}(?:-\d{2,3})?|-S\d{2})?|EP\d{2,3}(?:-\d{2,3})?|全\d+集|全集|合集|剧场版|OVA|OAD)$""",
        RegexOption.IGNORE_CASE,
    )

    internal fun stripArchiveExtensions(raw: String): String {
        var current = raw.trim()
        repeat(2) {
            val next = ARCHIVE_EXTENSION_SUFFIX_REGEX.replace(current, "").trim()
            if (next == current) return current
            current = next
        }
        return current
    }

    fun extract(rawTitle: String): ExtractedReleaseTags {
        val cleaned = stripArchiveExtensions(rawTitle)
        if (cleaned.isEmpty() || HEX_40_REGEX.matches(cleaned)) {
            return ExtractedReleaseTags()
        }
        val parsed = ReleaseTitleParser.parse(cleaned)
        val hasMediaSignal = hasMediaSignal(parsed)

        var isSingleEpisode = false
        var isMultiSeason = false

        val combinedMatch = COMBINED_SEASON_EPISODE_REGEX.find(cleaned)
        val multiSeasonEnMatch = MULTI_SEASON_EN_REGEX.find(cleaned)
        val multiSeasonCnMatch = MULTI_SEASON_CN_REGEX.find(cleaned)

        val episodeTag: String? = when {
            combinedMatch != null -> {
                val season = combinedMatch.groupValues[1].padStart(2, '0')
                val normEp = normalizeEpisodeSegment(combinedMatch.groupValues[2])
                isSingleEpisode = '-' !in normEp
                "S${season}E$normEp"
            }
            multiSeasonEnMatch != null -> {
                isMultiSeason = true
                val s1 = multiSeasonEnMatch.groupValues[1].padStart(2, '0')
                val s2 = multiSeasonEnMatch.groupValues[2].padStart(2, '0')
                "S$s1-S$s2"
            }
            multiSeasonCnMatch != null -> {
                isMultiSeason = true
                val s1 = multiSeasonCnMatch.groupValues[1].padStart(2, '0')
                val s2 = multiSeasonCnMatch.groupValues[2].padStart(2, '0')
                "S$s1-S$s2"
            }
            parsed.season != null && !parsed.episode.isNullOrBlank() -> {
                val ep = parsed.episode
                isSingleEpisode = '-' !in ep
                "S${parsed.season.toString().padStart(2, '0')}E$ep"
            }
            !parsed.episode.isNullOrBlank() -> {
                val ep = parsed.episode
                isSingleEpisode = '-' !in ep
                "EP$ep"
            }
            parsed.season != null -> "S${parsed.season.toString().padStart(2, '0')}"
            else -> null
        }

        val cnAllMatch = CN_ALL_EPISODES_REGEX.find(cleaned)
        val batchTag: String? = when {
            cnAllMatch != null -> "全${cnAllMatch.groupValues[1]}集"
            CN_COMPLETE_REGEX.containsMatchIn(cleaned) -> "全集"
            EN_COMPLETE_REGEX.containsMatchIn(cleaned) && (hasMediaSignal || episodeTag != null) -> "全集"
            EXPLICIT_COLLECTION_REGEX.containsMatchIn(cleaned) -> "合集"
            isMultiSeason ||
                (episodeTag != null && '-' in episodeTag) ||
                (parsed.isBatch && !isSingleEpisode) -> "合集"
            else -> null
        }

        val specialTag: String? = when {
            MOVIE_SPECIAL_REGEX.containsMatchIn(cleaned) -> "剧场版"
            OVA_REGEX.containsMatchIn(cleaned) -> "OVA"
            OAD_REGEX.containsMatchIn(cleaned) -> "OAD"
            else -> null
        }

        val resolution = parsed.resolution?.let {
            if (it.equals("2160p", ignoreCase = true)) "4K" else it
        }
        val subtitleTag = parsed.subtitleTag?.replace(" ", "")?.takeIf { it.isNotBlank() }
        val codec = parsed.codec

        val hdrTag: String? = when {
            DOVI_EXPLICIT_REGEX.containsMatchIn(cleaned) -> "DV"
            DV_SHORT_REGEX.containsMatchIn(cleaned) && (hasMediaSignal || episodeTag != null) -> "DV"
            HDR10_PLUS_REGEX.containsMatchIn(cleaned) -> "HDR10+"
            HDR_REGEX.containsMatchIn(cleaned) -> "HDR"
            else -> null
        }

        val sourceMedium: String? = when {
            REMUX_REGEX.containsMatchIn(cleaned) -> "REMUX"
            BLURAY_REGEX.containsMatchIn(cleaned) -> "BluRay"
            WEBDL_REGEX.containsMatchIn(cleaned) -> "WEB-DL"
            WEBRIP_REGEX.containsMatchIn(cleaned) -> "WEBRip"
            else -> null
        }

        val existingLower = setOfNotNull(
            episodeTag,
            batchTag,
            specialTag,
            resolution,
            codec,
            sourceMedium,
            hdrTag,
            subtitleTag,
        ).mapTo(HashSet()) { it.lowercase(Locale.ROOT) }

        val releaseGroup = parsed.releaseGroup
            ?.trim()
            ?.takeIf { candidate ->
                candidate.isNotEmpty() &&
                    candidate.length <= 20 &&
                    !PROMO_GROUP_REGEX.containsMatchIn(candidate) &&
                    !PURE_DIGITS_OR_HEX_REGEX.matches(candidate) &&
                    candidate.lowercase(Locale.ROOT) !in existingLower
            }

        return ExtractedReleaseTags(
            releaseGroup = releaseGroup,
            episodeTag = episodeTag,
            batchTag = batchTag,
            specialTag = specialTag,
            resolution = resolution,
            sourceMedium = sourceMedium,
            hdrTag = hdrTag,
            codec = codec,
            subtitleTag = subtitleTag,
        )
    }

    fun extractFromTitles(
        titles: List<String>,
        allowEpisodeFromSecondary: Boolean = true,
    ): ExtractedReleaseTags {
        var merged = ExtractedReleaseTags()
        titles.forEachIndexed { index, raw ->
            if (raw.isBlank()) return@forEachIndexed
            val current = extract(raw)
            merged = if (index == 0) {
                current
            } else {
                ExtractedReleaseTags(
                    releaseGroup = merged.releaseGroup ?: current.releaseGroup,
                    episodeTag = merged.episodeTag ?: if (allowEpisodeFromSecondary) current.episodeTag else null,
                    batchTag = merged.batchTag ?: if (allowEpisodeFromSecondary) current.batchTag else null,
                    specialTag = merged.specialTag ?: if (allowEpisodeFromSecondary) current.specialTag else null,
                    resolution = merged.resolution ?: current.resolution,
                    sourceMedium = merged.sourceMedium ?: current.sourceMedium,
                    hdrTag = merged.hdrTag ?: current.hdrTag,
                    codec = merged.codec ?: current.codec,
                    subtitleTag = merged.subtitleTag ?: current.subtitleTag,
                )
            }
        }
        return merged
    }

    fun extractForTask(task: DownloadTask): ExtractedReleaseTags {
        val hash = task.infoHash.trim().lowercase(Locale.ROOT)
        val titles = buildList {
            val primary = task.title.trim()
            if (primary.isNotEmpty() && !HEX_40_REGEX.matches(primary) && !primary.equals(hash, ignoreCase = true)) {
                add(primary)
            }
            val largestVideo = task.files
                .filter { it.selected && it.isVideo }
                .maxByOrNull { it.sizeBytes }
                ?: task.files.filter { it.isVideo }.maxByOrNull { it.sizeBytes }
            largestVideo?.name?.takeIf { it.isNotBlank() }?.let(::add)

            val largestArchive = task.files
                .filter { it.selected && isArchiveFileName(it.path) }
                .maxByOrNull { it.sizeBytes }
                ?: task.files.filter { isArchiveFileName(it.path) }.maxByOrNull { it.sizeBytes }
            largestArchive?.name?.takeIf { it.isNotBlank() }?.let(::add)
        }
        if (titles.isEmpty()) return ExtractedReleaseTags()
        val allowEpisodeFromSecondary = task.files.count { it.isVideo } <= 1
        return extractFromTitles(titles, allowEpisodeFromSecondary = allowEpisodeFromSecondary)
    }

    fun isHighlightTag(tag: String): Boolean =
        HIGHLIGHT_TAG_REGEX.matches(tag.trim())

    private fun normalizeEpisodeSegment(raw: String): String {
        val normalized = raw
            .replace(Regex("""\s+"""), "")
            .replace('~', '-')
            .replace('～', '-')
            .uppercase(Locale.ROOT)
            .replace(Regex("""-EP?"""), "-")
        return if ('-' in normalized) {
            normalized.split('-').joinToString("-") { part ->
                if (part.all(Char::isDigit) && part.length == 1) "0$part" else part
            }
        } else if (normalized.all(Char::isDigit) && normalized.length == 1) {
            "0$normalized"
        } else {
            normalized
        }
    }

    private fun hasMediaSignal(parsed: ParsedReleaseTitle): Boolean =
        parsed.season != null ||
            parsed.episode != null ||
            parsed.resolution != null ||
            parsed.codec != null ||
            parsed.year != null ||
            parsed.subtitleLanguages.isNotEmpty()
}
