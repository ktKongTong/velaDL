package com.mgp.app.engine

import com.mgp.app.domain.model.DownloadStorageMode

/**
 * Thread-safe runtime registry for [DownloadEngine] implementations.
 *
 * A single engine (e.g. `external` or `aria2`) may support multiple [ProtocolFamily] entries.
 *
 * Enforces sticky task-level binding:
 * - Newly created tasks pick the current default engine for their [ProtocolFamily] (or the
 *   first registered engine supporting that protocol if no explicit default is set).
 * - Existing tasks carrying a non-blank `engineId` always resolve strictly to that engine.
 *   If that engine is no longer registered, [resolveForTask] returns `null` instead of
 *   silently swapping engines.
 */
class EngineRegistry(
    initialDefaultTorrentEngineId: String = EngineId.LIBTORRENT_VALUE,
    initialDefaultHttpEngineId: String? = null,
) {
    private val lock = Any()
    private val engines = LinkedHashMap<String, DownloadEngine>()
    private val defaultsByFamily = LinkedHashMap<ProtocolFamily, String>()

    init {
        defaultsByFamily[ProtocolFamily.TORRENT] = EngineId.normalizeRaw(initialDefaultTorrentEngineId)
            .ifEmpty { EngineId.LIBTORRENT_VALUE }
        initialDefaultHttpEngineId
            ?.let(EngineId::normalizeRaw)
            ?.takeIf { it.isNotEmpty() }
            ?.let { defaultsByFamily[ProtocolFamily.HTTP] = it }
    }

    val defaultTorrentEngineId: String
        get() = synchronized(lock) { defaultsByFamily[ProtocolFamily.TORRENT] ?: EngineId.LIBTORRENT_VALUE }

    /**
     * Registers or replaces an engine under its normalized descriptor ID.
     */
    fun register(engine: DownloadEngine): DownloadEngine? {
        val normalized = EngineId.normalizeRaw(engine.descriptor.id.value)
        synchronized(lock) {
            return engines.put(normalized, engine)
        }
    }

    fun unregister(engineId: String): DownloadEngine? {
        val normalized = EngineId.normalizeRaw(engineId)
        synchronized(lock) {
            return engines.remove(normalized)
        }
    }

    fun get(engineId: String): DownloadEngine? {
        val normalized = EngineId.normalizeRaw(engineId)
        if (normalized.isEmpty()) return null
        synchronized(lock) {
            return engines[normalized]
        }
    }

    fun get(engineId: EngineId): DownloadEngine? = get(engineId.value)

    fun require(engineId: String): DownloadEngine =
        get(engineId) ?: throw IllegalStateException(
            "Download engine '${EngineId.normalizeRaw(engineId)}' is not registered",
        )

    fun allEngines(): List<DownloadEngine> = synchronized(lock) {
        engines.values.toList()
    }

    fun allDescriptors(): List<EngineDescriptor> = synchronized(lock) {
        engines.values.map { it.descriptor }
    }

    fun enginesForFamily(family: ProtocolFamily): List<DownloadEngine> = synchronized(lock) {
        engines.values.filter { it.descriptor.supportsProtocol(family) }
    }

    /**
     * Updates the default engine used for **newly created** tasks in [family].
     * Does not restart or rebind already-created tasks.
     *
     * @return `true` if the normalized engine ID changed.
     */
    fun setDefaultEngine(family: ProtocolFamily, engineId: String): Boolean {
        val normalized = EngineId.normalizeRaw(engineId)
        require(normalized.isNotEmpty()) { "default engineId must not be blank" }
        synchronized(lock) {
            val prev = defaultsByFamily[family]
            defaultsByFamily[family] = normalized
            return prev != normalized
        }
    }

    fun defaultEngineIdFor(family: ProtocolFamily): String = synchronized(lock) {
        defaultsByFamily[family] ?: engines.values
            .firstOrNull { it.descriptor.supportsProtocol(family) }
            ?.descriptor?.id?.value
            ?: ""
    }

    fun defaultEngineFor(family: ProtocolFamily): DownloadEngine? = synchronized(lock) {
        val defaultId = defaultsByFamily[family]
        if (defaultId != null) {
            engines[defaultId]?.takeIf { it.descriptor.supportsProtocol(family) }?.let { return it }
        }
        engines.values.firstOrNull { it.descriptor.supportsProtocol(family) }
    }

    fun defaultTorrentEngine(): DownloadEngine? = defaultEngineFor(ProtocolFamily.TORRENT)

    fun defaultTorrentCapability(): TorrentCapability? =
        defaultTorrentEngine() as? TorrentCapability

    fun setSequentialActiveAll(sequential: Boolean) {
        allEngines().forEach { engine ->
            if (engine.descriptor.supports(EngineCapability.SEQUENTIAL_DOWNLOAD)) {
                (engine as? TorrentCapability)?.setSequentialActive(sequential)
            }
        }
    }

    /**
     * Resolves an existing task's engine strictly by its persisted [assignedEngineId].
     * Only when [assignedEngineId] is blank (e.g. legacy/unassigned row) does it fall back
     * to the current default for [fallbackFamily].
     */
    fun resolveForTask(
        assignedEngineId: String?,
        fallbackFamily: ProtocolFamily,
    ): DownloadEngine? {
        val normalized = assignedEngineId
            ?.let(EngineId::normalizeRaw)
            ?.takeIf { it.isNotEmpty() }
        if (normalized != null) {
            return get(normalized)
        }
        return defaultEngineFor(fallbackFamily)
    }

    fun resolveByUri(uri: String): DownloadEngine? = synchronized(lock) {
        val ordered = buildList {
            defaultsByFamily[ProtocolFamily.TORRENT]?.let { engines[it]?.let(::add) }
            defaultsByFamily[ProtocolFamily.HTTP]?.let { engines[it]?.let(::add) }
            for (engine in engines.values) {
                if (engine !in this) add(engine)
            }
        }
        ordered.firstOrNull { it.canHandle(uri) }
    }

    /**
     * Returns normalized IDs of registered engines that are safe to stop without interrupting
     * active tasks, streaming sessions, or current protocol-family defaults.
     */
    fun idleEngineIds(
        activeTaskEngineIds: Set<String>,
        streamingEngineIds: Set<String>,
        onlyRunning: Boolean = false,
    ): List<String> = synchronized(lock) {
        val protectedIds = buildSet {
            activeTaskEngineIds.mapTo(this, EngineId::normalizeRaw)
            streamingEngineIds.mapTo(this, EngineId::normalizeRaw)
            defaultsByFamily.values.mapTo(this, EngineId::normalizeRaw)
        }
        engines.entries
            .asSequence()
            .filter { (id, engine) ->
                id !in protectedIds && (!onlyRunning || engine.isRunning.value)
            }
            .map { (id, _) -> id }
            .toList()
    }

    fun applyConfigAll(config: EngineNetworkConfig) {
        allEngines().forEach { it.applyConfig(config) }
    }

    fun updateStorageModeAll(mode: DownloadStorageMode) {
        allEngines().forEach { it.updateStorageMode(mode) }
    }

    fun startDefaultTorrentEngine() {
        defaultTorrentEngine()?.start()
    }

    fun stopAll() {
        allEngines().forEach { it.stop() }
    }

    fun activeDiagnostics(): EngineDiagnostics =
        defaultTorrentEngine()?.diagnostics() ?: EngineDiagnostics(engineId = defaultTorrentEngineId)

    fun activeDhtStatus(): Pair<Boolean, Long> {
        val diag = activeDiagnostics()
        return diag.dhtRunning to diag.dhtNodes
    }

    fun availableFreeSpaceBytes(): Long =
        defaultTorrentEngine()?.availableFreeSpaceBytes()
            ?: defaultEngineFor(ProtocolFamily.HTTP)?.availableFreeSpaceBytes()
            ?: 0L
}
