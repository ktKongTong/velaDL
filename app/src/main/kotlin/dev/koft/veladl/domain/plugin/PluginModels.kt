package dev.koft.veladl.domain.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val description: String = "",
    val icon: String = "rss",
    val docsUrl: String? = null,
    val docsLabel: String? = null,
    val defaultEnabled: Boolean = true,
    val multiInstance: Boolean = false,
    val configSchema: List<PluginConfigFieldSpec> = emptyList(),
    val capabilities: PluginCapabilities = PluginCapabilities(),
    val allowedHosts: List<String> = emptyList(),
    val imageHeaders: List<PluginImageHeaderRule> = emptyList(),
    val sortOptions: List<PluginSortOption> = emptyList(),
    val filters: List<PluginFilterFieldSpec> = emptyList(),
    val mediaEnrich: PluginMediaEnrichConfig = PluginMediaEnrichConfig(),
) {
    /**
     * Computes default configuration values purely from [configSchema].
     */
    fun defaultConfig(): Map<String, String> = buildMap {
        configSchema.forEach { field ->
            if (field.default.isNotEmpty() || field.key !in this) {
                put(field.key, field.default)
            }
        }
    }

    /**
     * Returns mirror/value presets declared on the `baseUrl` field, if any.
     */
    val baseUrlPresets: List<PluginMirrorPreset>
        get() = configSchema.firstOrNull { it.key == "baseUrl" }?.presets.orEmpty()

    val defaultBaseUrl: String
        get() = configSchema.firstOrNull { it.key == "baseUrl" }?.default.orEmpty()

    val safeDocsUrl: String?
        get() = docsUrl?.trim()?.takeIf { url ->
            url.startsWith("https://", ignoreCase = true) ||
                url.startsWith("http://", ignoreCase = true)
        }

    /** True when every required field has a non-blank value (or at least one instance exists for multi-instance plugins). */
    fun isConfigured(config: Map<String, String>): Boolean =
        if (multiInstance) {
            parseInstances(config).isNotEmpty()
        } else {
            configSchema
                .filter { it.required }
                .all { config[it.key]?.isNotBlank() == true }
        }

    companion object {
        const val INSTANCES_CONFIG_KEY = "instances"
        const val INSTANCE_ID_SEPARATOR = "#"

        private val instancesJson = Json { ignoreUnknownKeys = true }

        fun basePluginId(sourceId: String): String =
            sourceId.substringBefore(INSTANCE_ID_SEPARATOR)

        fun parseInstances(config: Map<String, String>): List<PluginInstanceConfig> {
            val raw = config[INSTANCES_CONFIG_KEY]
            if (raw != null) {
                val parsed = runCatching {
                    instancesJson.decodeFromString<List<PluginInstanceConfig>>(raw)
                }.getOrDefault(emptyList())
                return parsed.mapNotNull { inst ->
                    val cleanUrl = inst.baseUrl.trim()
                    if (cleanUrl.isEmpty()) return@mapNotNull null
                    inst.copy(
                        id = inst.id.trim().ifEmpty { "inst_${cleanUrl.hashCode().toUInt()}" },
                        name = inst.name.trim().ifEmpty { hostLabelFromUrl(cleanUrl) },
                        baseUrl = cleanUrl,
                        apiKey = inst.apiKey.trim(),
                    )
                }
            }
            val legacyUrl = config["baseUrl"]?.trim().orEmpty()
            if (legacyUrl.isEmpty()) return emptyList()
            return listOf(
                PluginInstanceConfig(
                    id = "default",
                    name = hostLabelFromUrl(legacyUrl),
                    baseUrl = legacyUrl,
                    apiKey = config["apiKey"]?.trim().orEmpty(),
                ),
            )
        }

        fun encodeInstances(instances: List<PluginInstanceConfig>): String =
            instancesJson.encodeToString(instances)

        private fun hostLabelFromUrl(url: String): String =
            url.removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore('?')
                .ifBlank { url }
    }
}

@Serializable
data class PluginInstanceConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
)

@Serializable
data class PluginConfigFieldSpec(
    val key: String,
    val label: String,
    /** One of: "url", "text", "secret", "boolean". */
    val type: String = "text",
    val required: Boolean = false,
    val default: String = "",
    val placeholder: String = "",
    val presets: List<PluginMirrorPreset> = emptyList(),
)

@Serializable
data class PluginMirrorPreset(
    val label: String,
    val value: String,
)

@Serializable
data class PluginSourceOverride(
    val enabled: Boolean? = null,
    val config: Map<String, String> = emptyMap(),
)

@Serializable
data class PluginCapabilities(
    val pagination: Boolean = false,
    val detail: Boolean = false,
    val supportsSeeders: Boolean = true,
)

@Serializable
data class PluginImageHeaderRule(
    val hostContains: String,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class PluginSortOption(
    val id: String,
    val label: String,
    val metric: String = "default",
)

@Serializable
data class PluginFilterOption(
    val value: String,
    val label: String = value,
    val matchValues: List<String> = emptyList(),
)

@Serializable
data class PluginFilterFieldSpec(
    val id: String,
    val label: String,
    /** One of: "segmented_single", "segmented_multi", "drill_in_single", "switch". */
    val type: String,
    /** One of: "local", "remote". */
    val scope: String = "local",
    /** Field key inside [PluginSearchItem.filterData]. */
    val field: String = id,
    val options: List<PluginFilterOption> = emptyList(),
    val dynamicOptions: Boolean = false,
    val matchMode: String = "all",
    val allLabel: String = "全部",
)

@Serializable
data class PluginMediaEnrichConfig(
    val enabled: Boolean = false,
    /** Optional enricher strategy hint (e.g. "mikan", "anime", or null). */
    val strategy: String? = null,
    val preferInline: Boolean = false,
)

@Serializable
data class PluginSearchPage(
    val items: List<PluginSearchItem> = emptyList(),
    val nextCursor: String? = null,
    val error: String? = null,
)

@Serializable
data class PluginSearchItem(
    val id: String,
    val dedupKey: String = id,
    val title: String,
    val card: PluginCardModel,
    val sortMetrics: PluginSortMetrics = PluginSortMetrics(),
    val filterData: Map<String, JsonElement> = emptyMap(),
    val mediaSeed: PluginMediaSeed? = null,
    val primaryAction: PluginUiAction = PluginUiAction(type = "none"),
    val longPressAction: PluginUiAction? = null,
    val payload: JsonObject = JsonObject(emptyMap()),
    val torrentUrl: String? = null,
    val magnetUri: String = "",
    val infoHash: String = "",
    val category: String = "",
    val qualityTag: String = "",
    /**
     * Optional per-item metadata enrichment strategy override emitted by the plugin:
     * - null: fall back to manifest `mediaEnrich`
     * - "none" or "": explicitly skip metadata scraping
     * - "mikan" / "anime" / "video": scrape using that provider strategy
     */
    val enrichStrategy: String? = null,
)

@Serializable
data class PluginCardModel(
    /** "poster_side" or "compact". */
    val layout: String = "compact",
    val coverUrl: String? = null,
    /** Width/height aspect ratio for poster_side images (e.g. 0.667 for 2:3 movie poster). */
    val posterAspect: Float = 0.684f,
    /** "present_only" (hide slot when coverUrl is blank) or "reserve" (keep frame while loading). */
    val posterPolicy: String = "present_only",
    val eyebrow: String? = null,
    /** "text" or "mono" (e.g. movie codes / IMDb IDs). */
    val eyebrowStyle: String = "text",
    val badge: String? = null,
    /** "primary", "secondary", "tertiary", or "default". */
    val badgeTone: String = "primary",
    val title: String,
    val meta: List<PluginMetaItem> = emptyList(),
    val footer: List<PluginMetaItem> = emptyList(),
    val ctaLabel: String? = null,
    val ctaIcon: String? = null,
    val ctaAction: PluginUiAction? = null,
)

@Serializable
data class PluginMetaItem(
    val icon: String? = null,
    val label: String,
    /** "default", "primary", "muted". */
    val tone: String = "default",
)

@Serializable
data class PluginSortMetrics(
    val sizeBytes: Long = 0L,
    val seeders: Int = 0,
    val leechers: Int = 0,
    val publishedAtEpochMs: Long? = null,
)

@Serializable
data class PluginMediaSeed(
    val mediaId: String,
    val title: String,
    val originalTitle: String? = null,
    val coverUrl: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val summary: String? = null,
    val source: String = "MIKAN",
    val subjectUrl: String? = null,
    val totalEpisodes: Int? = null,
)

@Serializable
data class PluginDetailModel(
    val backdropUrl: String? = null,
    val eyebrow: String? = null,
    val title: String,
    val originalTitle: String? = null,
    val summary: String? = null,
    val meta: List<PluginMetaItem> = emptyList(),
    val secondaryLines: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val gallery: List<PluginGalleryItem> = emptyList(),
    val resourcesTitle: String = "磁力链接",
    val resources: List<PluginResourceItem> = emptyList(),
    val primaryAction: PluginUiAction? = null,
)

@Serializable
data class PluginGalleryItem(
    val id: String,
    val thumbUrl: String,
    val fullUrl: String = thumbUrl,
    val badge: String? = null,
)

@Serializable
data class PluginResourceItem(
    val id: String,
    val title: String,
    val infoHash: String = "",
    val magnetUri: String = "",
    val torrentUrl: String? = null,
    val sizeBytes: Long = 0L,
    val sizeLabel: String = "",
    val shareDate: String? = null,
    val meta: List<PluginMetaItem> = emptyList(),
    val copyText: String? = null,
    val openAction: PluginUiAction? = null,
    val downloadAction: PluginUiAction? = null,
)

@Serializable
data class PluginUiAction(
    /**
     * One of:
     * - "open_detail"
     * - "enqueue_magnet"
     * - "enqueue_torrent"
     * - "open_magnet_picker"
     * - "copy"
     * - "navigate_tasks"
     * - "none"
     */
    val type: String = "none",
    val uri: String? = null,
    val torrentUrl: String? = null,
    val infoHash: String? = null,
    val title: String? = null,
    val sizeBytes: Long = 0L,
    val text: String? = null,
    val toast: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Pure filter state for any declarative plugin schema.
 */
data class PluginFilterState(
    val singleValues: Map<String, String> = emptyMap(),
    val multiValues: Map<String, Set<String>> = emptyMap(),
    val toggleValues: Set<String> = emptySet(),
) {
    val activeCount: Int
        get() = singleValues.size + multiValues.count { it.value.isNotEmpty() } + toggleValues.size

    val hasActiveFilter: Boolean
        get() = activeCount > 0

    fun withSingle(fieldId: String, value: String?): PluginFilterState =
        copy(
            singleValues = if (value.isNullOrBlank()) {
                singleValues - fieldId
            } else {
                singleValues + (fieldId to value)
            },
        )

    fun toggleMulti(fieldId: String, value: String): PluginFilterState {
        val current = multiValues[fieldId].orEmpty()
        val updated = if (value in current) current - value else current + value
        return copy(
            multiValues = if (updated.isEmpty()) {
                multiValues - fieldId
            } else {
                multiValues + (fieldId to updated)
            },
        )
    }

    fun toggleSwitch(fieldId: String): PluginFilterState =
        copy(
            toggleValues = if (fieldId in toggleValues) {
                toggleValues - fieldId
            } else {
                toggleValues + fieldId
            },
        )

    fun toRemoteFiltersMap(specs: List<PluginFilterFieldSpec>): Map<String, JsonElement> = buildMap {
        for (spec in specs) {
            if (spec.scope != "remote") continue
            when (spec.type) {
                "segmented_single", "drill_in_single" -> {
                    val value = singleValues[spec.id]?.takeIf { it.isNotBlank() } ?: continue
                    put(spec.field, JsonPrimitive(value))
                }
                "segmented_multi" -> {
                    val values = multiValues[spec.id]?.filter { it.isNotBlank() }.orEmpty()
                    if (values.isNotEmpty()) {
                        put(spec.field, JsonArray(values.sorted().map(::JsonPrimitive)))
                    }
                }
                "switch" -> {
                    if (spec.id in toggleValues) {
                        put(spec.field, JsonPrimitive(true))
                    }
                }
            }
        }
    }
}

data class PluginDynamicOption(
    val value: String,
    val label: String,
    val count: Int,
)

fun matchesPluginFilters(
    item: PluginSearchItem,
    specs: List<PluginFilterFieldSpec>,
    state: PluginFilterState,
): Boolean {
    if (!state.hasActiveFilter) return true
    for (spec in specs) {
        if (spec.scope != "local") continue
        val raw = item.filterData[spec.field]
        when (spec.type) {
            "segmented_single", "drill_in_single" -> {
                val selected = state.singleValues[spec.id] ?: continue
                val actual = raw.asTextOrNull()?.trim()?.lowercase() ?: return false
                val option = spec.options.firstOrNull { it.value == selected }
                val allowed = if (option != null && option.matchValues.isNotEmpty()) {
                    option.matchValues.map { it.trim().lowercase() }.toSet()
                } else {
                    setOf(selected.trim().lowercase())
                }
                if (actual !in allowed) return false
            }
            "segmented_multi" -> {
                val selected = state.multiValues[spec.id]?.takeIf { it.isNotEmpty() } ?: continue
                val actualSet = raw.asTextSet()
                if (spec.matchMode == "any") {
                    if (selected.none { it in actualSet }) return false
                } else {
                    if (!actualSet.containsAll(selected)) return false
                }
            }
            "switch" -> {
                if (spec.id !in state.toggleValues) continue
                val flag = raw.asBoolOrFalse()
                if (!flag) return false
            }
        }
    }
    return true
}

fun buildDynamicFilterOptions(
    items: List<PluginSearchItem>,
    spec: PluginFilterFieldSpec,
): List<PluginDynamicOption> {
    val counts = LinkedHashMap<String, Int>()
    for (item in items) {
        val raw = item.filterData[spec.field]
        when (raw) {
            is JsonArray -> raw.mapNotNull { it.asTextOrNull()?.trim()?.takeIf(String::isNotBlank) }
                .distinct()
                .forEach { v -> counts[v] = (counts[v] ?: 0) + 1 }
            else -> raw.asTextOrNull()?.trim()?.takeIf(String::isNotBlank)?.let { v ->
                counts[v] = (counts[v] ?: 0) + 1
            }
        }
    }
    return counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { PluginDynamicOption(value = it.key, label = it.key, count = it.value) }
}

private fun JsonElement?.asTextOrNull(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.contentOrNull
}

private fun JsonElement?.asTextSet(): Set<String> = when (this) {
    is JsonArray -> mapNotNull { it.asTextOrNull()?.trim()?.takeIf(String::isNotBlank) }.toSet()
    is JsonPrimitive -> asTextOrNull()?.trim()?.takeIf(String::isNotBlank)?.let(::setOf).orEmpty()
    else -> emptySet()
}

private fun JsonElement?.asBoolOrFalse(): Boolean {
    val p = this as? JsonPrimitive ?: return false
    if (p is JsonNull) return false
    return p.booleanOrNull ?: p.contentOrNull.equals("true", ignoreCase = true)
}
