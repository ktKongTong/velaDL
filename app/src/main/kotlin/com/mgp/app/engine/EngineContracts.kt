package com.mgp.app.engine

import com.mgp.app.download.DownloadProvider
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

/**
 * Open, extensible identifier for a download engine backend.
 *
 * Uses a value class instead of a closed enum so future engines (e.g. external/third-party
 * plugins or multi-module backends) can register without modifying core contracts.
 */
@Serializable
@JvmInline
value class EngineId(val value: String) {
    init {
        require(value.isNotBlank()) { "EngineId must not be blank" }
    }

    override fun toString(): String = value

    companion object {
        const val LIBTORRENT_VALUE: String = "libtorrent"
        const val ANACROLIX_VALUE: String = "anacrolix"

        val LIBTORRENT: EngineId = EngineId(LIBTORRENT_VALUE)
        val ANACROLIX: EngineId = EngineId(ANACROLIX_VALUE)

        fun normalizeRaw(raw: String): String = raw.trim().lowercase(Locale.ROOT)

        fun normalized(raw: String): EngineId = EngineId(normalizeRaw(raw))
    }
}

/**
 * Capabilities a download engine may declare so UI, config persistence, and schedulers
 * can gate features honestly instead of exposing no-op controls.
 */
@Serializable
enum class EngineCapability {
    CONCURRENT_LIMIT,
    SPEED_LIMIT,
    MAX_CONNECTIONS,
    SEQUENTIAL_DOWNLOAD,
    STREAMING_STRATEGY,
    WEB_SEED,
    CLOUD_MIRROR,
    CUSTOM_TRACKERS,
    TRACKER_SUBSCRIPTION,
    DHT,
    DHT_BOOTSTRAP,
    TCP_PRIORITY,
    UTP,
    FORCE_ENCRYPTION,
    IPV6_POLICY,
    NETWORK_DIAGNOSTICS,
    METADATA_PREVIEW,
    TORRENT_FILE_PARSE,
}

/**
 * Policy governing how existing tasks behave when the user changes the default engine.
 */
@Serializable
enum class EngineSwitchPolicy {
    /** Existing tasks remain bound to their original engine; only new tasks use the new default. */
    NEW_TASKS_ONLY,

    /** Allow migrating existing tasks if the target descriptor declares compatibility. */
    ALLOW_COMPATIBLE_MIGRATION,
}

/**
 * Sticky task-to-engine binding recorded when a task is created.
 */
@Serializable
data class TaskEngineBinding(
    val infoHash: String,
    val engineId: String,
    val createdWithDefault: Boolean = true,
) {
    val normalizedInfoHash: String
        get() = infoHash.trim().lowercase(Locale.ROOT)

    val normalizedEngineId: String
        get() = EngineId.normalizeRaw(engineId)
}

@Serializable
data class EngineSettingChoice(
    val value: String,
    val label: String,
    val description: String? = null,
)

/**
 * Declarative setting item emitted by an engine plugin so settings screens can render
 * engine-specific controls without hardcoding every engine's internals.
 */
@Serializable
sealed interface EngineSettingItem {
    val key: String
    val title: String
    val description: String
    val defaultValue: String
    val requiredCapability: EngineCapability?

    @Serializable
    data class Toggle(
        override val key: String,
        override val title: String,
        override val description: String,
        override val defaultValue: String = "false",
        override val requiredCapability: EngineCapability? = null,
    ) : EngineSettingItem {
        val defaultEnabled: Boolean
            get() = defaultValue.toBooleanStrictOrNull() ?: false
    }

    @Serializable
    data class SingleChoice(
        override val key: String,
        override val title: String,
        override val description: String,
        override val defaultValue: String,
        val options: List<EngineSettingChoice>,
        override val requiredCapability: EngineCapability? = null,
    ) : EngineSettingItem

    @Serializable
    data class IntRange(
        override val key: String,
        override val title: String,
        override val description: String,
        override val defaultValue: String,
        val min: Int,
        val max: Int,
        val step: Int = 1,
        val unit: String? = null,
        override val requiredCapability: EngineCapability? = null,
    ) : EngineSettingItem {
        val defaultInt: Int
            get() = defaultValue.toIntOrNull()?.coerceIn(min, max) ?: min
    }

    @Serializable
    data class Text(
        override val key: String,
        override val title: String,
        override val description: String,
        override val defaultValue: String = "",
        val placeholder: String = "",
        val multiline: Boolean = false,
        override val requiredCapability: EngineCapability? = null,
    ) : EngineSettingItem

    @Serializable
    data class Action(
        override val key: String,
        override val title: String,
        override val description: String,
        override val defaultValue: String = "",
        val actionLabel: String = "",
        override val requiredCapability: EngineCapability? = null,
    ) : EngineSettingItem
}

@Serializable
data class EngineSettingGroup(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val items: List<EngineSettingItem>,
)

/**
 * Static metadata describing a pluggable engine's identity, capabilities, settings schema,
 * and migration compatibility.
 */
@Serializable
data class EngineDescriptor(
    val id: EngineId,
    val displayName: String,
    val shortLabel: String,
    val description: String,
    val badge: String? = null,
    val isExperimental: Boolean = false,
    val capabilities: Set<EngineCapability>,
    val settingGroups: List<EngineSettingGroup>,
    val compatibleMigrationFrom: Set<String> = emptySet(),
) {
    fun supports(capability: EngineCapability): Boolean = capability in capabilities

    fun canMigrateFrom(sourceEngineId: String): Boolean {
        val normalizedSource = EngineId.normalizeRaw(sourceEngineId)
        if (normalizedSource == EngineId.normalizeRaw(id.value)) return true
        return compatibleMigrationFrom.any { EngineId.normalizeRaw(it) == normalizedSource }
    }
}

/**
 * Serializable, engine-agnostic network diagnostics snapshot exposed by [TorrentEnginePlugin].
 */
@Serializable
data class EngineDiagnosticsSnapshot(
    val engineId: String,
    val isRunning: Boolean,
    val dhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val listenInterfaces: String = "",
    val boundEndpoints: List<String> = emptyList(),
    val ipv6Active: Boolean = false,
    val detectedGlobalIpv6: String? = null,
    val ipv6ProbeReason: String = "",
    val notes: String? = null,
)

/**
 * Namespaced per-engine configuration store (`engineId -> (key -> value)`).
 *
 * Switching the default engine never overwrites another engine's settings because every
 * engine writes inside its own normalized namespace.
 */
@Serializable
data class EngineConfigStore(
    val namespaces: Map<String, Map<String, String>> = emptyMap(),
) {
    fun namespace(engineId: String): Map<String, String> =
        namespaces[EngineId.normalizeRaw(engineId)].orEmpty()

    fun namespace(engineId: EngineId): Map<String, String> = namespace(engineId.value)

    fun knownEngineIds(): Set<String> = namespaces.keys

    fun getString(engineId: String, key: String, default: String = ""): String =
        namespace(engineId)[key] ?: default

    fun getString(engineId: EngineId, key: String, default: String = ""): String =
        getString(engineId.value, key, default)

    fun getBoolean(engineId: String, key: String, default: Boolean = false): Boolean =
        namespace(engineId)[key]?.toBooleanStrictOrNull() ?: default

    fun getBoolean(engineId: EngineId, key: String, default: Boolean = false): Boolean =
        getBoolean(engineId.value, key, default)

    fun getInt(engineId: String, key: String, default: Int = 0): Int =
        namespace(engineId)[key]?.toIntOrNull() ?: default

    fun getInt(engineId: EngineId, key: String, default: Int = 0): Int =
        getInt(engineId.value, key, default)

    fun getLong(engineId: String, key: String, default: Long = 0L): Long =
        namespace(engineId)[key]?.toLongOrNull() ?: default

    fun getLong(engineId: EngineId, key: String, default: Long = 0L): Long =
        getLong(engineId.value, key, default)

    fun getList(engineId: String, key: String, delimiter: String = ","): List<String> {
        val raw = namespace(engineId)[key].orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(delimiter)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    fun getList(engineId: EngineId, key: String, delimiter: String = ","): List<String> =
        getList(engineId.value, key, delimiter)

    fun withValue(engineId: String, key: String, value: String): EngineConfigStore {
        val normalizedId = EngineId.normalizeRaw(engineId)
        val updated = LinkedHashMap<String, Map<String, String>>(namespaces)
        val engineMap = LinkedHashMap<String, String>(updated[normalizedId].orEmpty())
        engineMap[key] = value
        updated[normalizedId] = engineMap
        return EngineConfigStore(updated)
    }

    fun withValue(engineId: EngineId, key: String, value: String): EngineConfigStore =
        withValue(engineId.value, key, value)

    fun withBoolean(engineId: String, key: String, value: Boolean): EngineConfigStore =
        withValue(engineId, key, value.toString())

    fun withBoolean(engineId: EngineId, key: String, value: Boolean): EngineConfigStore =
        withBoolean(engineId.value, key, value)

    fun withInt(engineId: String, key: String, value: Int): EngineConfigStore =
        withValue(engineId, key, value.toString())

    fun withInt(engineId: EngineId, key: String, value: Int): EngineConfigStore =
        withInt(engineId.value, key, value)

    fun withLong(engineId: String, key: String, value: Long): EngineConfigStore =
        withValue(engineId, key, value.toString())

    fun withLong(engineId: EngineId, key: String, value: Long): EngineConfigStore =
        withLong(engineId.value, key, value)

    fun withList(
        engineId: String,
        key: String,
        values: List<String>,
        delimiter: String = ",",
    ): EngineConfigStore = withValue(
        engineId = engineId,
        key = key,
        value = values.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(delimiter),
    )

    fun withList(
        engineId: EngineId,
        key: String,
        values: List<String>,
        delimiter: String = ",",
    ): EngineConfigStore = withList(engineId.value, key, values, delimiter)

    fun withNamespace(engineId: String, values: Map<String, String>): EngineConfigStore {
        val normalizedId = EngineId.normalizeRaw(engineId)
        val updated = LinkedHashMap<String, Map<String, String>>(namespaces)
        updated[normalizedId] = LinkedHashMap(values)
        return EngineConfigStore(updated)
    }

    fun withNamespace(engineId: EngineId, values: Map<String, String>): EngineConfigStore =
        withNamespace(engineId.value, values)

    fun withoutKey(engineId: String, key: String): EngineConfigStore {
        val normalizedId = EngineId.normalizeRaw(engineId)
        val existing = namespaces[normalizedId] ?: return this
        if (key !in existing) return this
        val updated = LinkedHashMap<String, Map<String, String>>(namespaces)
        val engineMap = LinkedHashMap<String, String>(existing).apply { remove(key) }
        if (engineMap.isEmpty()) {
            updated.remove(normalizedId)
        } else {
            updated[normalizedId] = engineMap
        }
        return EngineConfigStore(updated)
    }

    fun withoutKey(engineId: EngineId, key: String): EngineConfigStore =
        withoutKey(engineId.value, key)

    fun withoutNamespace(engineId: String): EngineConfigStore {
        val normalizedId = EngineId.normalizeRaw(engineId)
        if (normalizedId !in namespaces) return this
        val updated = LinkedHashMap<String, Map<String, String>>(namespaces)
        updated.remove(normalizedId)
        return EngineConfigStore(updated)
    }

    fun withoutNamespace(engineId: EngineId): EngineConfigStore =
        withoutNamespace(engineId.value)

    fun toJson(): String = jsonCodec.encodeToString(namespaces)

    companion object {
        val EMPTY: EngineConfigStore = EngineConfigStore()

        private val jsonCodec = Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
        }

        fun fromJson(raw: String): EngineConfigStore {
            if (raw.isBlank()) return EMPTY
            val decoded = jsonCodec.decodeFromString<Map<String, Map<String, String>>>(raw)
            if (decoded.isEmpty()) return EMPTY
            val normalized = LinkedHashMap<String, Map<String, String>>(decoded.size)
            for ((engineKey, entries) in decoded) {
                val trimmedKey = EngineId.normalizeRaw(engineKey)
                if (trimmedKey.isNotEmpty()) {
                    val merged = LinkedHashMap<String, String>(normalized[trimmedKey].orEmpty())
                    merged.putAll(entries)
                    normalized[trimmedKey] = merged
                }
            }
            return EngineConfigStore(normalized)
        }

        fun fromJsonOrEmpty(raw: String): EngineConfigStore =
            runCatching { fromJson(raw) }.getOrDefault(EMPTY)
    }
}

/**
 * Plugin contract implemented by each torrent/download engine backend.
 */
interface TorrentEnginePlugin {
    val descriptor: EngineDescriptor
    val isRunning: StateFlow<Boolean>
    val provider: DownloadProvider

    fun start()
    fun stop()
    fun applyConfig(config: Map<String, String>)
    fun diagnostics(): EngineDiagnosticsSnapshot

    fun updateCloudMirror(taskId: String, mirrorUrl: String?) {}
}
