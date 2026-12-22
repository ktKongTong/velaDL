package com.mgp.app.ui.screens.search

import com.mgp.app.domain.model.ParsedReleaseTitle
import com.mgp.app.domain.model.SubtitleLanguage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class MediaFilter(
    val key: String,
    val label: String,
    val fallbackMediaKey: String? = null,
)

/**
 * Fixed quality filter options for Mikan (independent of which results happen to be on screen).
 */
enum class MikanQuality(val label: String) {
    P720("720p"),
    P1080("1080p"),
    P2160("2160p"),
    K4("4K"),
    K8("8K");

    fun matches(resolution: String?): Boolean {
        val norm = resolution?.trim()?.lowercase() ?: return false
        return when (this) {
            P720 -> norm == "720p"
            P1080 -> norm == "1080p"
            P2160, K4 -> norm == "2160p" || norm == "4k" || norm == "uhd"
            K8 -> norm == "8k" || norm == "4320p"
        }
    }
}

/**
 * Mikan-specific filter state.
 * - Release group: single-select from parsed subtitle groups.
 * - Quality: fixed options (720p / 1080p / 2160p / 4K / 8K).
 * - Subtitle languages: multi-select over independent languages (简中 / 繁中 / 日 / 英).
 * - Batch only: toggle for collection / full-season packs.
 */
data class MikanFilterState(
    val releaseGroup: String? = null,
    val quality: MikanQuality? = null,
    val subtitleLanguages: Set<SubtitleLanguage> = emptySet(),
    val batchOnly: Boolean = false,
) {
    val activeFilterCount: Int
        get() = listOf(
            releaseGroup != null,
            quality != null,
            subtitleLanguages.isNotEmpty(),
            batchOnly,
        ).count { it }

    val hasActiveFilter: Boolean
        get() = activeFilterCount > 0

    fun matches(parsed: ParsedReleaseTitle?): Boolean {
        if (!hasActiveFilter) return true
        if (parsed == null) return false
        if (releaseGroup != null && parsed.releaseGroup != releaseGroup) return false
        if (quality != null && !quality.matches(parsed.resolution)) return false
        if (subtitleLanguages.isNotEmpty() && !parsed.subtitleLanguages.containsAll(subtitleLanguages)) return false
        if (batchOnly && !parsed.isBatch) return false
        return true
    }
}

data class FacetOption(
    val value: String,
    val count: Int,
)

data class MikanFacets(
    val releaseGroups: List<FacetOption> = emptyList(),
    val batchCount: Int = 0,
)

fun buildMikanFacets(parsedList: Collection<ParsedReleaseTitle>): MikanFacets {
    val groups = LinkedHashMap<String, Int>()
    var batches = 0

    for (p in parsedList) {
        p.releaseGroup?.takeIf { it.isNotBlank() }?.let { g ->
            groups[g] = (groups[g] ?: 0) + 1
        }
        if (p.isBatch) batches++
    }

    return MikanFacets(
        releaseGroups = groups.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { FacetOption(it.key, it.value) },
        batchCount = batches,
    )
}

private val DATE_FORMAT_THIS_YEAR = DateTimeFormatter.ofPattern("MM-dd")
private val DATE_FORMAT_OTHER_YEAR = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val DATE_TIME_FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

fun formatPublishedLabel(
    epochMs: Long,
    nowEpochMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val date = Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate()
    val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
    return when (date) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        today.minusDays(2) -> "前天"
        else -> if (date.year == today.year) {
            date.format(DATE_FORMAT_THIS_YEAR)
        } else {
            date.format(DATE_FORMAT_OTHER_YEAR)
        }
    }
}

fun formatPublishedDateTime(
    epochMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = Instant.ofEpochMilli(epochMs).atZone(zoneId).format(DATE_TIME_FULL)
