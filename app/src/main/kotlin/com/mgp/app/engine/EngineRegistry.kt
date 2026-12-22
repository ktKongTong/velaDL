package com.mgp.app.engine

/**
 * Reason why task engine resolution fell back to the default engine instead of using
 * a sticky task-level binding.
 */
enum class FallbackReason {
    UNASSIGNED,
    REQUESTED_ENGINE_NOT_REGISTERED,
}

/**
 * Explicit outcome of resolving the engine plugin for a specific task.
 */
sealed interface TaskEngineResolution {
    /** The task's assigned engine was registered and returned directly (sticky binding). */
    data class Bound(val plugin: TorrentEnginePlugin) : TaskEngineResolution

    /** The task had no binding or its engine is unavailable, so the default engine was selected. */
    data class FallbackToDefault(
        val plugin: TorrentEnginePlugin,
        val requestedEngineId: String?,
        val reason: FallbackReason,
    ) : TaskEngineResolution

    /** Neither the assigned engine nor the fallback default engine is registered. */
    data class Unavailable(
        val requestedEngineId: String?,
        val fallbackDefaultId: String,
    ) : TaskEngineResolution
}

/**
 * Thread-safe runtime registry for [TorrentEnginePlugin] implementations.
 *
 * Guarantees sticky task-level binding: once a task is associated with a registered
 * `assignedEngineId`, [resolveForTask] and [resolveTaskBinding] always return that plugin
 * regardless of the current [defaultEngineId].
 */
class EngineRegistry(
    initialDefaultEngineId: String = EngineId.LIBTORRENT_VALUE,
) {
    private val lock = Any()
    private val plugins = LinkedHashMap<String, TorrentEnginePlugin>()

    @Volatile
    private var _defaultEngineId: String = EngineId.normalizeRaw(initialDefaultEngineId)
        .ifEmpty { EngineId.LIBTORRENT_VALUE }

    val defaultEngineId: String
        get() = _defaultEngineId

    /**
     * Updates the default engine ID used for newly created tasks and missing-binding fallbacks.
     *
     * @return `true` if the target engine ID is already registered.
     */
    fun setDefaultEngineId(engineId: String): Boolean {
        val normalized = EngineId.normalizeRaw(engineId)
        require(normalized.isNotEmpty()) { "defaultEngineId must not be blank" }
        synchronized(lock) {
            _defaultEngineId = normalized
            return normalized in plugins
        }
    }

    fun setDefaultEngineId(engineId: EngineId): Boolean = setDefaultEngineId(engineId.value)

    /**
     * Registers or replaces a plugin under its normalized descriptor ID.
     *
     * @return the previously registered plugin for the same ID, if any.
     */
    fun register(plugin: TorrentEnginePlugin): TorrentEnginePlugin? {
        val normalized = EngineId.normalizeRaw(plugin.descriptor.id.value)
        synchronized(lock) {
            return plugins.put(normalized, plugin)
        }
    }

    fun unregister(engineId: String): TorrentEnginePlugin? {
        val normalized = EngineId.normalizeRaw(engineId)
        synchronized(lock) {
            return plugins.remove(normalized)
        }
    }

    fun unregister(engineId: EngineId): TorrentEnginePlugin? = unregister(engineId.value)

    fun get(engineId: String): TorrentEnginePlugin? {
        val normalized = EngineId.normalizeRaw(engineId)
        if (normalized.isEmpty()) return null
        synchronized(lock) {
            return plugins[normalized]
        }
    }

    fun get(engineId: EngineId): TorrentEnginePlugin? = get(engineId.value)

    fun require(engineId: String): TorrentEnginePlugin =
        get(engineId) ?: throw IllegalStateException(
            "Torrent engine plugin '${EngineId.normalizeRaw(engineId)}' is not registered",
        )

    fun require(engineId: EngineId): TorrentEnginePlugin = require(engineId.value)

    fun allPlugins(): List<TorrentEnginePlugin> = synchronized(lock) {
        plugins.values.toList()
    }

    fun allDescriptors(): List<EngineDescriptor> = synchronized(lock) {
        plugins.values.map { it.descriptor }
    }

    /**
     * Resolves a task's engine plugin with explicit sticky/fallback/unavailable status.
     */
    fun resolveTaskBinding(
        assignedEngineId: String?,
        fallbackDefaultId: String = defaultEngineId,
    ): TaskEngineResolution {
        val normalizedAssigned = assignedEngineId
            ?.let(EngineId::normalizeRaw)
            ?.takeIf { it.isNotEmpty() }
        val normalizedFallback = EngineId.normalizeRaw(fallbackDefaultId)

        synchronized(lock) {
            if (normalizedAssigned != null) {
                plugins[normalizedAssigned]?.let { bound ->
                    return TaskEngineResolution.Bound(bound)
                }
            }
            val fallbackPlugin = plugins[normalizedFallback]
            if (fallbackPlugin != null) {
                val reason = if (normalizedAssigned == null) {
                    FallbackReason.UNASSIGNED
                } else {
                    FallbackReason.REQUESTED_ENGINE_NOT_REGISTERED
                }
                return TaskEngineResolution.FallbackToDefault(
                    plugin = fallbackPlugin,
                    requestedEngineId = normalizedAssigned,
                    reason = reason,
                )
            }
            return TaskEngineResolution.Unavailable(
                requestedEngineId = normalizedAssigned,
                fallbackDefaultId = normalizedFallback,
            )
        }
    }

    /**
     * Resolves the plugin for a task, honoring sticky task-level binding whenever the
     * assigned plugin is registered and falling back to [fallbackDefaultId] otherwise.
     */
    fun resolveForTask(
        assignedEngineId: String?,
        fallbackDefaultId: String = defaultEngineId,
    ): TorrentEnginePlugin = when (val result = resolveTaskBinding(assignedEngineId, fallbackDefaultId)) {
        is TaskEngineResolution.Bound -> result.plugin
        is TaskEngineResolution.FallbackToDefault -> result.plugin
        is TaskEngineResolution.Unavailable -> throw IllegalStateException(
            "No torrent engine plugin available (requested=${result.requestedEngineId}, fallback=${result.fallbackDefaultId})",
        )
    }

    /**
     * Returns normalized IDs of registered engines that are safe to shut down without
     * interrupting active tasks, streaming sessions, or the current default engine.
     *
     * @param onlyRunning when `true`, includes only engines whose `isRunning` state is currently `true`.
     */
    fun idleEngineIds(
        activeTaskEngineIds: Set<String>,
        streamingEngineIds: Set<String>,
        defaultEngineId: String = this.defaultEngineId,
        onlyRunning: Boolean = false,
    ): List<String> {
        val protectedIds = buildSet {
            activeTaskEngineIds.mapTo(this, EngineId::normalizeRaw)
            streamingEngineIds.mapTo(this, EngineId::normalizeRaw)
            val normalizedDefault = EngineId.normalizeRaw(defaultEngineId)
            if (normalizedDefault.isNotEmpty()) {
                add(normalizedDefault)
            }
        }
        synchronized(lock) {
            return plugins.entries
                .asSequence()
                .filter { (id, plugin) ->
                    id !in protectedIds && (!onlyRunning || plugin.isRunning.value)
                }
                .map { (id, _) -> id }
                .toList()
        }
    }
}
