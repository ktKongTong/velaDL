package dev.koft.veladl.engine

import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter

object WebSeedHelper {
    private val WS_PARAM_REGEX = Regex("(?:^|[?&])(?:ws|as)=([^&]+)", RegexOption.IGNORE_CASE)

    fun normalizeHttpUrl(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = clean.lowercase()
        return if (lower.startsWith("https://") || lower.startsWith("http://")) clean else null
    }

    fun extractWebSeedsFromMagnet(magnetUri: String): List<String> {
        if (magnetUri.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in WS_PARAM_REGEX.findAll(magnetUri)) {
            val decoded = runCatching {
                match.groupValues[1].decodeURLQueryComponent(plusIsSpace = true)
            }.getOrNull()
            val normalized = normalizeHttpUrl(decoded) ?: continue
            seen += normalized
        }
        return seen.toList()
    }

    fun buildCandidateWebSeeds(
        magnetUri: String,
        taskCloudMirrorUrl: String?,
        globalCloudBaseUrl: String,
        webSeedEnabled: Boolean,
    ): List<String> {
        val result = LinkedHashSet<String>()
        normalizeHttpUrl(taskCloudMirrorUrl)?.let { result += it }
        if (webSeedEnabled) {
            result.addAll(extractWebSeedsFromMagnet(magnetUri))
            normalizeHttpUrl(globalCloudBaseUrl)?.let { base ->
                result += if (base.endsWith("/")) base else "$base/"
            }
        }
        return result.toList()
    }

    fun resolveDirectMirrorUrls(
        magnetUri: String,
        taskCloudMirrorUrl: String?,
        globalCloudBaseUrl: String,
        webSeedEnabled: Boolean,
        filePath: String?,
    ): List<String> {
        val candidates = LinkedHashSet<String>()
        val encodedRelPath = filePath
            ?.split('/')
            ?.filter { it.isNotBlank() }
            ?.joinToString("/") { seg ->
                seg.encodeURLParameter(spaceToPlus = false)
            }

        normalizeHttpUrl(taskCloudMirrorUrl)?.let { explicit ->
            if (explicit.endsWith("/")) {
                if (!encodedRelPath.isNullOrBlank()) {
                    candidates += "$explicit$encodedRelPath"
                }
            } else {
                candidates += explicit
            }
        }

        if (webSeedEnabled) {
            normalizeHttpUrl(globalCloudBaseUrl)?.let { globalBase ->
                val baseWithSlash = if (globalBase.endsWith("/")) globalBase else "$globalBase/"
                if (!encodedRelPath.isNullOrBlank()) {
                    candidates += "$baseWithSlash$encodedRelPath"
                }
            }
            for (ws in extractWebSeedsFromMagnet(magnetUri)) {
                if (ws.endsWith("/")) {
                    if (!encodedRelPath.isNullOrBlank()) {
                        candidates += "$ws$encodedRelPath"
                    }
                } else {
                    candidates += ws
                }
            }
        }
        return candidates.toList()
    }
}
