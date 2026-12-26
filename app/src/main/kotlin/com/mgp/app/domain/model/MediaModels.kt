package com.mgp.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaSource {
    MIKAN,
    BANGUMI,
    YTS,
    IMDB,
    METATUBE,
    TMDB,
    PLUGIN,
}

enum class SubtitleLanguage(val label: String) {
    CHS("简"),
    CHT("繁"),
    JPN("日"),
    ENG("英"),
}

@Serializable
data class MediaInfo(
    val mediaId: String,
    val title: String,
    val originalTitle: String? = null,
    val coverUrl: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val summary: String? = null,
    val source: MediaSource,
    val subjectUrl: String? = null,
    val totalEpisodes: Int? = null,
    val tags: List<String> = emptyList(),
    val backdropUrl: String? = null,
    val code: String? = null,
    val releaseDate: String? = null,
    val runtimeMinutes: Int? = null,
    val actors: List<String> = emptyList(),
    val director: String? = null,
    val studio: String? = null,
    val label: String? = null,
    val series: String? = null,
    val genres: List<String> = emptyList(),
    val previewImages: List<String> = emptyList(),
) {
    val isSparsePluginSeed: Boolean
        get() = source == MediaSource.PLUGIN &&
            summary.isNullOrBlank() &&
            actors.isEmpty() &&
            genres.isEmpty() &&
            releaseDate.isNullOrBlank() &&
            previewImages.isEmpty() &&
            studio.isNullOrBlank()
}

/**
 * Best-effort structured fields extracted from a raw torrent release title.
 * All fields except [rawTitle] and [isBatch] are nullable by design:
 * callers should skip remote scraping whenever [cleanTitle] is null.
 */
data class ParsedReleaseTitle(
    val rawTitle: String,
    val cleanTitle: String?,
    val mediaKey: String?,
    val releaseGroup: String? = null,
    val season: Int? = null,
    val episode: String? = null,
    val isBatch: Boolean = false,
    val year: Int? = null,
    val resolution: String? = null,
    val codec: String? = null,
    val subtitleTag: String? = null,
    val subtitleLanguages: Set<SubtitleLanguage> = emptySet(),
) {
    val episodeLabel: String?
        get() = when {
            !episode.isNullOrBlank() && season != null -> {
                "S${season.toString().padStart(2, '0')}E$episode"
            }
            !episode.isNullOrBlank() -> "EP$episode"
            isBatch && season != null -> "S${season.toString().padStart(2, '0')} 合集"
            isBatch -> "合集"
            else -> null
        }

    val compactTags: List<String>
        get() = buildList {
            episodeLabel?.let(::add)
            resolution?.let(::add)
            codec?.let(::add)
            subtitleTag?.let(::add)
        }
}
