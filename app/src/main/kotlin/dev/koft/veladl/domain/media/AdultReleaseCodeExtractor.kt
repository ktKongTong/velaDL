package dev.koft.veladl.domain.media

import java.util.Locale

/**
 * Single source of truth for extracting adult release codes from torrent titles.
 *
 * Used by `MetaTubeMetadataProvider` and mirrored by the shared JS helper
 * `plugins/_shared/adult-code.js` (`extractAdultCode`) so plugin classification
 * and host scraping never drift.
 */
object AdultReleaseCodeExtractor {
    private val FC2_REGEX = Regex(
        """(?:^|[^A-Za-z0-9])FC2[\s\-_]?PPV[\s\-_]?(\d{4,8})(?![0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val UNCENSORED_DATE_CODE_REGEX = Regex(
        """(?:^|[^0-9])((?:0[1-9]|1[0-2])(?:0[1-9]|[12][0-9]|3[01])\d{2})[-_](\d{2,3})(?![0-9])""",
    )
    // Generic release-code shapes: letter label + hyphen + digits.
    // Suffixes such as -U, -LTX, .8K, .mp4, _UNCENSORED do not prevent matching.
    // 4-digit years (1900-2099) and resolution tokens (720p/480i) are rejected,
    // except for uppercase 4+ letter labels whose numbers fall in the year range
    // (e.g. DSVR-2028) when the title does not look like a mainstream broadcast.
    private val STD_CODE_REGEX = Regex(
        """(?:^|[^A-Za-z])([A-Za-z]{2,6})-(\d{3,5})(?![0-9]|[pi](?![a-z]))""",
        RegexOption.IGNORE_CASE,
    )
    // Allows trailing media extensions (.mp4, .mkv) and resolution tokens (.8K, .4K)
    // while still rejecting bare decimal version numbers (e.g. SMBD-44.1, ISO-99.2).
    private val SHORT_CODE_REGEX = Regex(
        """(?:^|[^A-Za-z0-9])([A-Z]{3,6})-(\d{2})(?![0-9A-Za-z]|\.\d+(?![Kk](?![A-Za-z0-9])))""",
    )
    private val MIXED_CODE_REGEX = Regex(
        """(?:^|[^A-Za-z0-9])([A-Za-z]\d{2})-(\d{3,5})(?![0-9]|[pi](?![a-z]))""",
        RegexOption.IGNORE_CASE,
    )
    private val TV_SEASON_OR_EP_PREFIX_REGEX = Regex("""^[se]\d{2}$""", RegexOption.IGNORE_CASE)
    private val MAINSTREAM_BROADCAST_REGEX = Regex(
        """\b(?:hdtv|web-?dl|webrip|bluray|blu-ray|bdrip|remux|nf|amzn|hmax|dsnp|atvp|hulu|s\d{1,2}e\d{1,2})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val EXPLICIT_ADULT_MARKER_REGEX = Regex(
        """\b(?:xxx|porns?|hentai|nsfw|jav|uncensored|leaked)\b|無碼|無修正""",
        RegexOption.IGNORE_CASE,
    )

    private val FALSE_CODE_PREFIXES = setOf(
        // Media/container/codec/release terms
        "mp", "ep", "eps", "ch", "chp", "pt", "cd", "av", "ac", "he", "bd", "hd", "sd",
        "bit", "fps", "kbps", "vol", "ver", "part", "disc", "disk", "season", "episode",
        "rar", "zip", "hevc", "avc", "av1", "h26", "x26", "h264", "h265", "x264", "x265",
        "aac", "ddp", "dts", "flac", "mp3", "mp4", "mkv", "avi", "mov", "wav", "ogg", "opus",
        "web", "webrip", "webdl", "bluray", "bdrip", "hdrip", "dvdrip", "hdtv", "remux",
        "uhd", "fhd", "hdr", "xvid", "divx", "dual", "sub", "subs",
        // Language codes
        "eng", "chi", "jpn", "kor", "fra", "fre", "spa", "ger", "ita", "rus", "por",
        // Hardware/OS/software/network/standards
        "utf", "sha", "md", "win", "http", "https", "ftp", "ssh", "api", "sdk", "jdk", "jre",
        "net", "php", "sql", "xml", "html", "css", "json", "yaml", "usb", "tcp", "udp", "ssl",
        "tls", "aes", "rfc", "iso", "ieee", "cve", "astm", "ansi", "din", "jis", "bios", "uefi",
        "sata", "nvme", "ddr", "pcie", "hdmi", "vga", "dvi", "amd", "intel", "nvidia", "geforce",
        "radeon", "ryzen", "xbox", "gdkx", "playstation", "switch", "steam", "gog", "epic",
        "linux", "ubuntu", "debian", "kali", "wiiu", "dev", "kms", "beta", "alpha", "rc",
        // Common generic English labels that appear with years/numbers
        "euro", "fifa", "uefa", "live", "full", "free", "main", "spec", "test", "demo", "build",
        "track", "book", "page", "fig", "sec", "req", "bug", "issue", "task", "plan", "step",
        "mode", "type", "code", "item", "unit",
    )

    fun extract(rawTitle: String): String? {
        if (rawTitle.isBlank()) return null

        FC2_REGEX.find(rawTitle)?.let { m ->
            return "FC2-PPV-${m.groupValues[1]}"
        }
        UNCENSORED_DATE_CODE_REGEX.find(rawTitle)?.let { m ->
            return "${m.groupValues[1]}-${m.groupValues[2]}"
        }

        val allowUppercaseYearBypass =
            !MAINSTREAM_BROADCAST_REGEX.containsMatchIn(rawTitle) ||
                EXPLICIT_ADULT_MARKER_REGEX.containsMatchIn(rawTitle)

        for (m in STD_CODE_REGEX.findAll(rawTitle)) {
            val label = m.groupValues[1]
            val digits = m.groupValues[2]
            if (label.lowercase(Locale.ROOT) in FALSE_CODE_PREFIXES) continue
            if (isYearLike(digits) &&
                !(allowUppercaseYearBypass && label.length >= 4 && isAllUppercase(label))
            ) {
                continue
            }
            return "${label.uppercase(Locale.ROOT)}-$digits"
        }
        for (m in SHORT_CODE_REGEX.findAll(rawTitle)) {
            val label = m.groupValues[1]
            if (label.lowercase(Locale.ROOT) in FALSE_CODE_PREFIXES) continue
            return "$label-${m.groupValues[2]}"
        }
        for (m in MIXED_CODE_REGEX.findAll(rawTitle)) {
            val label = m.groupValues[1]
            val digits = m.groupValues[2]
            if (TV_SEASON_OR_EP_PREFIX_REGEX.matches(label)) continue
            if (label.lowercase(Locale.ROOT) in FALSE_CODE_PREFIXES) continue
            if (isYearLike(digits)) continue
            return "${label.uppercase(Locale.ROOT)}-$digits"
        }
        return null
    }

    private fun isYearLike(digits: String): Boolean =
        digits.length == 4 && digits.toIntOrNull()?.let { it in 1900..2099 } == true

    private fun isAllUppercase(label: String): Boolean =
        label.any { it in 'A'..'Z' } && label.none { it in 'a'..'z' }
}
