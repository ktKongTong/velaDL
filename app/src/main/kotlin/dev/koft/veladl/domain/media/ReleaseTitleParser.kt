package dev.koft.veladl.domain.media

import dev.koft.veladl.domain.model.ParsedReleaseTitle
import dev.koft.veladl.domain.model.SubtitleLanguage
import java.util.Locale

/**
 * Lenient, pure-Kotlin parser for torrent release titles (anime fansubs, movies, TV series).
 *
 * Philosophy:
 * - Return nullable best-effort guesses; never throw.
 * - Prefer `cleanTitle = null` over returning pure noise (e.g. "1080p", "[Complete]").
 * - Normalise [ParsedReleaseTitle.mediaKey] so related episodes/versions coalesce in the
 *   request layer (singleflight + cache) without requiring UI-level collapsing.
 */
object ReleaseTitleParser {

    private val VIDEO_EXT_REGEX = Regex(
        """\.(mkv|mp4|avi|mov|wmv|flv|ts|m2ts|webm|m4v|mpg|mpeg|rmvb|iso|ass|srt)$""",
        RegexOption.IGNORE_CASE,
    )

    private val YTS_FORMAT_REGEX = Regex(
        """^(.+?)(?:\s*\((\d{4})\))?(?:\s*·\s*.+)+$""",
    )

    private val LEADING_BRACKET_REGEX = Regex("""^\s*[\[【(（]([^\]】)）]{1,40})[\]】)）]\s*""")

    private val ZERO_WIDTH_REGEX = Regex("""[\u200B-\u200D\uFEFF]""")

    private val SEASON_PROMO_REGEX = Regex(
        """^[★☆♪]*\s*(?:\d{1,2}\s*月新番|\d{4}\s*年?\s*\d{1,2}\s*月新番|剧场版|劇場版|特别篇|特別篇|电影|電影|OVA|OAD)\s*[★☆♪]*\s*""",
        RegexOption.IGNORE_CASE,
    )

    private val BRACKET_BLOCK_REGEX = Regex("""[\[【(（]([^\]】)）]*)[\]】)）]""")

    private val CRC32_REGEX = Regex("""^[0-9A-Fa-f]{8}$""")

    private val RESOLUTION_REGEX = Regex(
        """\b(4320p|8k|2160p|1080p|720p|576p|480p|360p|4k|uhd)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val CODEC_REGEX = Regex(
        """\b(hevc|x265|h\.?265|avc|x264|h\.?264|av1)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val YEAR_REGEX = Regex("""\b(19[5-9]\d|20[0-3]\d)\b""")

    private val SXXEXX_REGEX = Regex(
        """\bS(\d{1,2})\s*E(\d{1,3}(?:\s*-\s*E?\d{1,3})?)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val MULTI_SEASON_REGEX = Regex(
        """\bS(\d{1,2})\s*(?:[-~～+]|&|and)\s*S(\d{1,2})\b""",
        RegexOption.IGNORE_CASE,
    )

    private val SEASON_ONLY_REGEX = Regex(
        """\b(?:S(\d{1,2})(?:v\d+)?|Season\s*(\d{1,2}))\b(?!\s*E\d)""",
        RegexOption.IGNORE_CASE,
    )

    private val ORDINAL_SEASON_REGEX = Regex(
        """\b(\d{1,2})(?:st|nd|rd|th)\s+Season\b""",
        RegexOption.IGNORE_CASE,
    )

    private val CN_SEASON_REGEX = Regex("""第\s*([0-9一二三四五六七八九十]+)\s*[季期]""")

    private val EPISODE_RANGE_REGEX = Regex(
        """(?:^|[\s\-_\[\(【（])(\d{1,3})\s*[-~～]\s*(\d{1,3})(?:\s*(?:v\d|END|FIN))?(?:$|[\s\-_\]\)】）])""",
        RegexOption.IGNORE_CASE,
    )

    private val EPISODE_AFTER_DASH_REGEX = Regex(
        """\s[-–—]\s*(\d{1,3}(?:\.\d+)?)(?:v\d)?(?:\s*END|\s*FIN)?(?:\s|$|[\[【(（])""",
        RegexOption.IGNORE_CASE,
    )

    private val EPISODE_CN_REGEX = Regex(
        """第\s*(\d{1,3}(?:\s*[-~～]\s*\d{1,3})?)\s*[话集話]""",
    )

    private val EPISODE_PREFIX_REGEX = Regex(
        """\b(?:EP?|Episode)\s*(\d{1,3})(?:v\d)?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val BATCH_KEYWORD_REGEX = Regex(
        """(?:合集|全集|全\s*\d+\s*[话集話]|完整版|完结|\bcomplete\b|\bbatch\b|\bcollection\b|\bseason\s*pack\b|\bfin\b|\bend\b)""",
        RegexOption.IGNORE_CASE,
    )

    private val SUB_CHS_REGEX = Regex(
        """(?:简繁|繁简|簡繁|繁簡|简日|簡日|简体|簡體|简中|簡中|中字|(?<!繁[体體])中文字幕|简内|簡內|简外|簡外|简双|簡雙|(?:^|[\s\[\(【（_+\-/&.])(?:CHS|SC|GB)(?:$|[\s\]\)】）_+\-/&.]))""",
        RegexOption.IGNORE_CASE,
    )
    private val SUB_CHT_REGEX = Regex(
        """(?:简繁|繁简|簡繁|繁簡|繁日|繁体|繁體|繁中|繁内|繁內|繁外|繁双|繁雙|(?:^|[\s\[\(【（_+\-/&.])(?:CHT|TC|BIG5)(?:$|[\s\]\)】）_+\-/&.]))""",
        RegexOption.IGNORE_CASE,
    )
    private val SUB_JPN_REGEX = Regex(
        """(?:简日|簡日|繁日|简繁日|繁简日|簡繁日|繁簡日|粤日|粵日|中日|日中|日英|日语|日本語|(?:^|[\s\[\(【（_+\-/&.])(?:JPN|JP)(?:$|[\s\]\)】）_+\-/&.]))""",
        RegexOption.IGNORE_CASE,
    )
    private val SUB_ENG_REGEX = Regex(
        """(?:日英|中英|英字|英语|Multi[\s\-]?Sub|(?:^|[\s\[\(【（_+\-/&.])(?:ENG|EN)(?:$|[\s\]\)】）_+\-/&.]))""",
        RegexOption.IGNORE_CASE,
    )

    private val TECHNICAL_CUTOFF_REGEX = Regex(
        """(?:^|[\s._\-\[\(【（])(?:2160p|1080p|720p|576p|480p|4k|uhd|web[\s\-]?dl|web[\s\-]?rip|webrip|webdl|bluray|blu[\s\-]?ray|bdrip|bd[\s\-]?rip|bd|remux|hdtv|dvdrip|hdrip|hevc|x265|h\.?265|avc|x264|h\.?264|av1|10bit|8bit|hi10p|aac|flac|opus|ddp\d(?:\.\d)?|ac3|dts|atmos|hdr10\+?|hdr|dv|dolby[\s._]?vision|truehd|baha|bilibili|bili|cr|crunchyroll|netflix|nf|amzn|dsnp|max|atvp|hmax)(?:$|[\s._\-\]\)】）])""",
        RegexOption.IGNORE_CASE,
    )

    private val NOISE_ONLY_WORDS = setOf(
        "complete", "batch", "collection", "movie", "movies", "ova", "oad", "sp",
        "special", "specials", "nced", "ncop", "pv", "cm", "menu", "scan", "scans",
        "cd", "cds", "ost", "soundtrack", "raw", "raws", "sub", "subs", "rip",
        "web", "webdl", "webrip", "bd", "bdrip", "bluray", "remux", "hdtv", "dvd",
        "1080p", "2160p", "720p", "480p", "4k", "uhd", "hevc", "avc", "x264", "x265",
        "h264", "h265", "av1", "aac", "flac", "hdr", "dv", "10bit", "8bit",
        "chs", "cht", "eng", "jpn", "gb", "big5", "multi", "dual", "audio",
        "合集", "全集", "字幕", "内封", "外挂", "内嵌", "简体", "繁体", "搬运",
        "更新", "新番", "完结", "修正", "重制",
    )

    private val PURE_TECHNICAL_BRACKET_REGEX = Regex(
        """^(?:[0-9A-Fa-f]{8}|(?:\d{3,4}p|4k|uhd|web[\s\-]?dl|web[\s\-]?rip|webrip|bdrip|bd[\s\-]?rip|bluray|hevc|x265|h\.?265|avc|x264|h\.?264|av1|10[\s\-]?bit|8[\s\-]?bit|ma10p|hi10p|aac|flac|opus|ddp[\d.]*|ac3|dts|atmos|hdr10\+?|hdr|dv|chs|cht|gb|big5|jpn|eng|jp|cn|tc|sc|baha|cr|nf|v\d+|end|fin|batch|complete|collection|raws?|mp4|mkv|avi|内封|內封|内嵌|內嵌|外挂|外掛|简繁|簡繁|繁简|繁簡|简日|簡日|繁日|简体|簡體|繁体|繁體|中字|双语|雙語|字幕|合集|全集|搬运|搬運|更新|新番|招募|压制|壓制|校对|校對|整理|修正|无修|無修|未删减|未刪減|国语|國語|粤语|粵語|日语|日語|英语|英語|多音轨|多音軌|国日|國日|日粤|日粵|代理商|[\s&+\-_/×,.:\d]|(?:月新番))*)$""",
        RegexOption.IGNORE_CASE,
    )

    private val CJK_REGEX = Regex("""[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF]""")

    private val TRAILING_RELEASE_GROUP_REGEX = Regex("""-([A-Za-z][A-Za-z0-9]{1,18})$""")

    private val NORMALIZE_KEY_STRIP_REGEX = Regex("""[\s\-_.:：·・,，!！?？'"“”‘’/\\|()\[\]{}（）【】]+""")

    private val PROMO_BRACKET_REGEX = Regex("""(?:招募|招新|翻译|校对|时轴|压制|月新番|字幕组|搬运|地址|发布页|备用)""")

    fun parse(rawTitle: String): ParsedReleaseTitle {
        val original = rawTitle.replace(ZERO_WIDTH_REGEX, "").trim()
        if (original.isEmpty()) {
            return ParsedReleaseTitle(rawTitle = rawTitle, cleanTitle = null, mediaKey = null)
        }

        // Fast path for YTS normalized titles like "Inception (2010) · 1080p · bluray"
        YTS_FORMAT_REGEX.matchEntire(original)?.let { m ->
            val ytsTitle = m.groupValues[1].trim()
            val ytsYear = m.groupValues[2].toIntOrNull()
            val ytsRes = RESOLUTION_REGEX.find(original)?.groupValues?.get(1)?.let(::normalizeResolution)
            val ytsCodec = CODEC_REGEX.find(original)?.groupValues?.get(1)?.let(::normalizeCodec)
            val clean = sanitizeCleanTitle(ytsTitle)
            return ParsedReleaseTitle(
                rawTitle = original,
                cleanTitle = clean,
                mediaKey = clean?.let(::normalizeMediaKey),
                year = ytsYear,
                resolution = ytsRes,
                codec = ytsCodec,
            )
        }

        val withoutExt = original.replace(VIDEO_EXT_REGEX, "").trim()

        // Extract global technical attributes from the full title before stripping.
        val resolution = RESOLUTION_REGEX.find(withoutExt)?.groupValues?.get(1)?.let(::normalizeResolution)
        val codec = CODEC_REGEX.find(withoutExt)?.groupValues?.get(1)?.let(::normalizeCodec)
        val subtitleLanguages = extractSubtitleLanguages(withoutExt)
        val subtitleTag = formatSubtitleTag(subtitleLanguages)

        val isBatchKeyword = BATCH_KEYWORD_REGEX.containsMatchIn(withoutExt)

        // Extract season/episode carefully.
        var season: Int? = null
        var episode: String? = null
        var isBatch = isBatchKeyword

        SXXEXX_REGEX.find(withoutExt)?.let { m ->
            season = m.groupValues[1].toIntOrNull()
            val epRaw = m.groupValues[2].replace(" ", "").uppercase(Locale.ROOT).replace("E", "")
            episode = epRaw
            if ('-' in epRaw) isBatch = true
        }
        if (season == null) {
            if (MULTI_SEASON_REGEX.containsMatchIn(withoutExt)) {
                isBatch = true
                // Keep season = null for multi-season packs (e.g. "S1-S2", "S01 + S02").
            } else {
                ORDINAL_SEASON_REGEX.find(withoutExt)?.let { m ->
                    season = m.groupValues[1].toIntOrNull()
                } ?: SEASON_ONLY_REGEX.find(withoutExt)?.let { m ->
                    season = (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull()
                    if (episode == null) isBatch = true
                } ?: CN_SEASON_REGEX.find(withoutExt)?.let { m ->
                    season = parseChineseNumber(m.groupValues[1])
                }
            }
        }

        // Extract leading release group if present (e.g. "[ANi]", "【喵萌奶茶屋】").
        var working = withoutExt
        var releaseGroup: String? = null

        val leadingMatch = LEADING_BRACKET_REGEX.find(working)
        if (leadingMatch != null) {
            val candidate = leadingMatch.groupValues[1].trim()
            if (!isPureTechnicalBracket(candidate) && !SEASON_PROMO_REGEX.containsMatchIn(candidate)) {
                releaseGroup = candidate.takeIf { it.isNotBlank() && it.length <= 32 }
                working = working.substring(leadingMatch.range.last + 1).trim()
            }
        }

        // Remove leading season promo like "★01月新番★"
        working = working.replace(SEASON_PROMO_REGEX, "").trim()

        // Many Chinese fansubs wrap the actual title in brackets right after the group:
        // e.g. "【喵萌奶茶屋】★01月新番★[葬送的芙莉莲][01][1080p][简日双语]"
        val bracketedTitleCandidate = if (working.startsWith("[") || working.startsWith("【")) {
            extractTitleFromBracketedAnime(working)
        } else {
            null
        }

        // Check episode numbers from full working string before cutting.
        if (episode == null) {
            EPISODE_CN_REGEX.find(working)?.let { m ->
                val rawEp = m.groupValues[1].replace(Regex("""\s+"""), "")
                episode = normalizeEpisodeValue(rawEp)
                if ('-' in rawEp || '~' in rawEp || '～' in rawEp) isBatch = true
            }
        }
        if (episode == null) {
            EPISODE_PREFIX_REGEX.find(working)?.let { m ->
                episode = normalizeEpisodeValue(m.groupValues[1])
            }
        }
        if (episode == null) {
            EPISODE_AFTER_DASH_REGEX.find(working)?.let { m ->
                episode = normalizeEpisodeValue(m.groupValues[1])
            }
        }
        if (episode == null) {
            EPISODE_RANGE_REGEX.find(working)?.let { m ->
                val start = m.groupValues[1].toIntOrNull()
                val end = m.groupValues[2].toIntOrNull()
                if (start != null && end != null && start < end && end <= 500 &&
                    !(start in 1950..2035 || end in 1950..2035) &&
                    !(start == 264 || start == 265 || end == 264 || end == 265)
                ) {
                    episode = "${m.groupValues[1].padStart(2, '0')}-${m.groupValues[2].padStart(2, '0')}"
                    isBatch = true
                }
            }
        }

        // Extract episode inside pure numeric bracket like "[01]" or "[01-12]" for bracketed fansubs.
        if (episode == null) {
            for (bm in BRACKET_BLOCK_REGEX.findAll(working)) {
                val content = bm.groupValues[1].trim()
                if (Regex("""^\d{1,3}(?:v\d)?$""").matches(content)) {
                    episode = normalizeEpisodeValue(content.substringBefore('v').substringBefore('V'))
                    break
                }
                val rangeMatch = Regex("""^(\d{1,3})\s*[-~～]\s*(\d{1,3})(?:\s*(?:v\d|END|FIN))?$""", RegexOption.IGNORE_CASE)
                    .matchEntire(content)
                if (rangeMatch != null) {
                    val s = rangeMatch.groupValues[1].toIntOrNull()
                    val e = rangeMatch.groupValues[2].toIntOrNull()
                    if (s != null && e != null && s < e && e <= 500) {
                        episode = "${rangeMatch.groupValues[1].padStart(2, '0')}-${rangeMatch.groupValues[2].padStart(2, '0')}"
                        isBatch = true
                        break
                    }
                }
            }
        }

        // Extract trailing scene release group (e.g. "...H.265-FLUX") if we didn't get a bracket group.
        if (releaseGroup == null) {
            TRAILING_RELEASE_GROUP_REGEX.find(working)?.let { m ->
                val group = m.groupValues[1]
                if (!group.equals("bit", ignoreCase = true) &&
                    !group.equals("dl", ignoreCase = true) &&
                    !group.equals("rip", ignoreCase = true) &&
                    !group.equals("ray", ignoreCase = true)
                ) {
                    releaseGroup = group
                }
            }
        }

        // Extract year (prefer year NOT at the very start of the string, since "2001 A Space Odyssey" starts with a year).
        val year = extractReleaseYear(bracketedTitleCandidate ?: working)

        // Now derive the clean title.
        var titleCandidate = bracketedTitleCandidate ?: working

        // Strip trailing/inline bracket blocks that are technical / CRC / promo / episode numbers.
        titleCandidate = BRACKET_BLOCK_REGEX.replace(titleCandidate) { m ->
            val inner = m.groupValues[1].trim()
            when {
                inner.isEmpty() -> " "
                CRC32_REGEX.matches(inner) -> " "
                isPureTechnicalBracket(inner) -> " "
                PROMO_BRACKET_REGEX.containsMatchIn(inner) -> " "
                Regex("""^\d{1,3}(?:\s*[-~～]\s*\d{1,3})?(?:\s*(?:v\d|END|FIN))?$""", RegexOption.IGNORE_CASE).matches(inner) -> " "
                YEAR_REGEX.matches(inner) -> " "
                else -> " $inner "
            }
        }

        // Replace dots/underscores used as word separators in scene releases (e.g. "Dune.Part.Two.2024.2160p").
        if (!titleCandidate.contains(' ') && (titleCandidate.contains('.') || titleCandidate.contains('_'))) {
            titleCandidate = titleCandidate.replace('.', ' ').replace('_', ' ')
        } else if (titleCandidate.count { it == '.' } >= 2 && titleCandidate.count { it == ' ' } <= 1) {
            titleCandidate = titleCandidate.replace('.', ' ').replace('_', ' ')
        } else {
            titleCandidate = titleCandidate.replace('_', ' ')
        }

        // Cut at earliest marker: SxxExx, technical token, or dash-episode separator.
        titleCandidate = cutAtFirstMatch(titleCandidate, SXXEXX_REGEX)
        titleCandidate = cutAtFirstMatch(titleCandidate, TECHNICAL_CUTOFF_REGEX)
        titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_CN_REGEX)
        titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_PREFIX_REGEX)
        titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_AFTER_DASH_REGEX)
        titleCandidate = cutAtFirstMatch(titleCandidate, EPISODE_RANGE_REGEX)

        // Cut trailing year ONLY if there is already meaningful title text before it.
        YEAR_REGEX.findAll(titleCandidate).forEach { ym ->
            if (ym.range.first >= 2) {
                val before = titleCandidate.substring(0, ym.range.first).trim()
                if (before.length >= 2) {
                    titleCandidate = before
                    return@forEach
                }
            }
        }

        // Handle bilingual slash-separated anime titles (e.g. "葬送的芙莉莲 / Sousou no Frieren").
        titleCandidate = pickPreferredSegment(titleCandidate)

        // Strip trailing batch/season suffixes so all seasons share the same base cleanTitle,
        // while keeping `season` as a separate first-class field.
        titleCandidate = titleCandidate
            .replace(MULTI_SEASON_REGEX, " ")
            .replace(ORDINAL_SEASON_REGEX, " ")
            .replace(SEASON_ONLY_REGEX, " ")
            .replace(CN_SEASON_REGEX, " ")
            .replace(BATCH_KEYWORD_REGEX, " ")
            .trim()

        val cleanTitle = sanitizeCleanTitle(titleCandidate)

        // Guard English prose keywords like "A complete guide to Ubuntu" from showing a bogus "合集" tag
        // when the title has no media/video signals at all.
        val hasStructuredMediaSignal = season != null || episode != null || year != null ||
            resolution != null || codec != null || subtitleLanguages.isNotEmpty()
        val finalIsBatch = if (isBatch && !hasStructuredMediaSignal &&
            !Regex("""(?:合集|全集|全\s*\d+\s*[话集話]|完整版|完结|\bbatch\b|\bseason\s*pack\b)""", RegexOption.IGNORE_CASE).containsMatchIn(withoutExt)
        ) {
            false
        } else {
            isBatch
        }

        return ParsedReleaseTitle(
            rawTitle = original,
            cleanTitle = cleanTitle,
            mediaKey = cleanTitle?.let(::normalizeMediaKey),
            releaseGroup = releaseGroup,
            season = season,
            episode = episode,
            isBatch = finalIsBatch,
            year = year,
            resolution = resolution,
            codec = codec,
            subtitleTag = subtitleTag,
            subtitleLanguages = subtitleLanguages,
        )
    }

    private fun extractTitleFromBracketedAnime(working: String): String? {
        val candidates = mutableListOf<String>()
        var cursor = 0
        while (cursor < working.length) {
            val match = BRACKET_BLOCK_REGEX.find(working, startIndex = cursor) ?: break
            // Only keep leading contiguous bracket blocks (ignoring whitespace).
            val gap = working.substring(cursor, match.range.first)
            if (gap.isNotBlank()) break
            val inner = match.groupValues[1].trim()
            if (inner.isNotEmpty() &&
                !CRC32_REGEX.matches(inner) &&
                !isPureTechnicalBracket(inner) &&
                !PROMO_BRACKET_REGEX.containsMatchIn(inner) &&
                !Regex("""^\d{1,3}(?:\s*[-~～]\s*\d{1,3})?(?:\s*(?:v\d|END|FIN))?$""", RegexOption.IGNORE_CASE).matches(inner) &&
                !YEAR_REGEX.matches(inner)
            ) {
                candidates += inner
            }
            cursor = match.range.last + 1
        }
        return candidates.firstOrNull()
    }

    private fun pickPreferredSegment(input: String): String {
        val spacedParts = input.split(Regex("""\s+/\s+|｜|\|"""))
            .map { it.trim() }
            .filter { it.isNotBlank() && !isPureTechnicalBracket(it) }
        val base = if (spacedParts.size > 1) {
            spacedParts.firstOrNull { CJK_REGEX.containsMatchIn(it) } ?: spacedParts.first()
        } else {
            input
        }

        // Handle unspaced bilingual titles like "葬送的芙莉莲/Sousou no Frieren" while keeping
        // Latin titles like "Fate/stay night" or "99/100" intact.
        val unspacedSlash = base.indexOf('/')
        if (unspacedSlash > 1 && unspacedSlash < base.lastIndex) {
            val left = base.substring(0, unspacedSlash).trim()
            val right = base.substring(unspacedSlash + 1).trim()
            val leftHasCjk = CJK_REGEX.containsMatchIn(left)
            val rightHasCjk = CJK_REGEX.containsMatchIn(right)
            if (leftHasCjk != rightHasCjk) {
                return if (leftHasCjk) left else right
            }
        }
        return base
    }

    private fun cutAtFirstMatch(input: String, regex: Regex): String {
        val match = regex.find(input) ?: return input
        if (match.range.first < 2) return input
        val prefix = input.substring(0, match.range.first).trim()
        return if (prefix.length >= 2) prefix else input
    }

    private fun extractReleaseYear(text: String): Int? {
        val matches = YEAR_REGEX.findAll(text).toList()
        if (matches.isEmpty()) return null
        // Prefer a year that is not at index 0 (avoid "2001 A Space Odyssey").
        return matches.firstOrNull { it.range.first > 0 }?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun isPureTechnicalBracket(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (CRC32_REGEX.matches(trimmed)) return true
        if (PURE_TECHNICAL_BRACKET_REGEX.matches(trimmed)) return true
        // Treat very short ALL-CAPS ascii tags like "TV", "BD", "SP", "NF" as technical
        if (trimmed.length <= 3 && trimmed.all { it in 'A'..'Z' || it in '0'..'9' }) return true
        return false
    }

    private fun sanitizeCleanTitle(raw: String): String? {
        val cleaned = raw
            .replace(Regex("""^[\s\-–—_.:：·・/\\\[\](){}（）【】]+"""), "")
            .replace(Regex("""[\s\-–—_.:：·・/\\\[\](){}（）【】]+$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        if (cleaned.length < 2) return null

        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower in NOISE_ONLY_WORDS) return null
        if (isPureTechnicalBracket(cleaned)) return null

        // Reject if no letters or CJK characters remain (e.g. pure numbers/symbols).
        val hasMeaningfulChar = cleaned.any { it.isLetter() } || CJK_REGEX.containsMatchIn(cleaned)
        if (!hasMeaningfulChar) return null

        // Reject if every whitespace-separated token is a known noise word.
        val tokens = lower.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.isNotEmpty() && tokens.all { it in NOISE_ONLY_WORDS || it.all(Char::isDigit) }) {
            return null
        }

        return cleaned
    }

    fun normalizeMediaKey(cleanTitle: String): String =
        cleanTitle
            .lowercase(Locale.ROOT)
            .replace(NORMALIZE_KEY_STRIP_REGEX, "")
            .trim()

    private fun normalizeResolution(raw: String): String = when (raw.uppercase(Locale.ROOT)) {
        "8K", "4320P" -> "8K"
        "4K", "UHD" -> "4K"
        else -> raw.lowercase(Locale.ROOT)
    }

    private fun normalizeCodec(raw: String): String = when (raw.lowercase(Locale.ROOT).replace(".", "")) {
        "hevc", "x265", "h265" -> "HEVC"
        "avc", "x264", "h264" -> "AVC"
        "av1" -> "AV1"
        else -> raw.uppercase(Locale.ROOT)
    }

    private fun extractSubtitleLanguages(text: String): Set<SubtitleLanguage> = buildSet {
        if (SUB_CHS_REGEX.containsMatchIn(text)) add(SubtitleLanguage.CHS)
        if (SUB_CHT_REGEX.containsMatchIn(text)) add(SubtitleLanguage.CHT)
        if (SUB_JPN_REGEX.containsMatchIn(text)) add(SubtitleLanguage.JPN)
        if (SUB_ENG_REGEX.containsMatchIn(text)) add(SubtitleLanguage.ENG)
    }

    private fun formatSubtitleTag(languages: Set<SubtitleLanguage>): String? {
        if (languages.isEmpty()) return null
        return SubtitleLanguage.entries
            .filter { it in languages }
            .joinToString(" ") { it.label }
    }

    private fun normalizeEpisodeValue(raw: String): String {
        val normalized = raw.replace('~', '-').replace('～', '-').replace(Regex("""\s+"""), "")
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

    private fun parseChineseNumber(raw: String): Int? =
        raw.toIntOrNull() ?: when (raw.trim()) {
            "一" -> 1
            "二", "两" -> 2
            "三" -> 3
            "四" -> 4
            "五" -> 5
            "六" -> 6
            "七" -> 7
            "八" -> 8
            "九" -> 9
            "十" -> 10
            else -> null
        }
}
