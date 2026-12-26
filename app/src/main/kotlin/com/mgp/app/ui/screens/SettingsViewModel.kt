package com.mgp.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import android.net.Uri
import com.mgp.app.data.plugin.PluginPackageInstaller
import com.mgp.app.data.plugin.PluginRegistry
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import com.mgp.app.data.plugin.QuickJsPluginRuntime
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.AppProxyConfig
import com.mgp.app.data.remote.DynamicAppProxySelector
import com.mgp.app.data.remote.TrackerListClient
import com.mgp.app.data.update.AppReleaseInfo
import com.mgp.app.data.update.AppUpdateChecker
import com.mgp.app.data.update.UpdateCheckResult
import com.mgp.app.data.remote.metadata.MetaTubeApiClient
import com.mgp.app.data.remote.metadata.TmdbMetadataClient
import com.mgp.app.data.remote.metadata.BangumiApiClient
import com.mgp.app.data.prefs.ScraperProviderKey
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.parseTrackerLines
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.domain.plugin.PluginSourceOverride
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.download.CellularDownloadGuard
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.engine.EngineDescriptor
import com.mgp.app.engine.EngineDiagnostics
import com.mgp.app.engine.EngineNetworkConfig
import com.mgp.app.engine.EngineRegistry
import com.mgp.app.engine.ProtocolFamily
import com.mgp.app.network.NetworkMonitor
import com.mgp.app.network.NetworkSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface SourceProbeState {
    data object Probing : SourceProbeState
    data class Ok(val latencyMs: Long, val hitCount: Int) : SourceProbeState
    data class Failed(val message: String) : SourceProbeState
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(
        maxConcurrentDownloads = SettingsDataStore.DEFAULT_MAX_CONCURRENT_DOWNLOADS,
        maxConnections = SettingsDataStore.DEFAULT_MAX_CONNECTIONS,
        uploadLimitKbps = SettingsDataStore.DEFAULT_UPLOAD_LIMIT_KBPS,
    ),
    val probeStates: Map<String, SourceProbeState> = emptyMap(),
    val isBatchProbing: Boolean = false,
    val isSyncingTrackerList: Boolean = false,
    val trackerSyncMessage: String? = null,
    val dhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val networkDiagnostics: EngineDiagnostics = EngineDiagnostics(),
)

class SettingsViewModel(
    private val appContext: Context,
    private val settingsRepository: SettingsRepository,
    val pluginRegistry: PluginRegistry,
    private val pluginRuntime: QuickJsPluginRuntime,
    private val metaTubeClient: MetaTubeApiClient,
    private val bangumiClient: BangumiApiClient,
    private val imdbClient: com.mgp.app.data.remote.metadata.ImdbMetadataClient,
    private val tmdbClient: TmdbMetadataClient,
    private val trackerListClient: TrackerListClient,
    private val engineRegistry: EngineRegistry,
    private val downloadTaskManager: DownloadTaskManager,
    private val httpClient: HttpClient,
    private val json: Json,
    private val proxySelector: DynamicAppProxySelector,
    private val networkMonitor: NetworkMonitor,
    private val cellularDownloadGuard: CellularDownloadGuard,
    private val appUpdateChecker: AppUpdateChecker,
) : ViewModel() {
    val networkState: StateFlow<NetworkSnapshot> = networkMonitor.state
    val isCheckingUpdate: StateFlow<Boolean> = appUpdateChecker.isChecking
    val availableUpdate: StateFlow<AppReleaseInfo?> = appUpdateChecker.availableUpdate
    val pendingUpdatePrompt: StateFlow<AppReleaseInfo?> = appUpdateChecker.pendingAutoPrompt
    fun appContextPublic(): android.content.Context = appContext

    val manifestsById: Map<String, PluginManifest>
        get() = pluginRegistry.all().associate { it.id to it.manifest }
    val userPluginIds: StateFlow<Set<String>> = pluginRegistry.userPluginIdsFlow
    private val probeStatesFlow = MutableStateFlow<Map<String, SourceProbeState>>(emptyMap())
    private val isBatchProbingFlow = MutableStateFlow(false)
    private val isSyncingTrackerListFlow = MutableStateFlow(false)
    private val trackerSyncMessageFlow = MutableStateFlow<String?>(null)
    // Default placeholder avoids synchronous ConnectivityManager Binder IPC during ViewModel construction;
    // real diagnostics are refreshed asynchronously in refreshDhtStatus().
    private val networkDiagFlow = MutableStateFlow(EngineDiagnostics())
    private var batchProbeJob: Job? = null
    private var trackerSyncJob: Job? = null

    private val probeMetaFlow = combine(probeStatesFlow, isBatchProbingFlow) { probes, batchProbing ->
        probes to batchProbing
    }

    private val networkMetaFlow = combine(
        isSyncingTrackerListFlow,
        trackerSyncMessageFlow,
        networkDiagFlow,
    ) { syncing, message, diag ->
        Triple(syncing, message, diag)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        probeMetaFlow,
        networkMetaFlow,
    ) { settings, (probes, batchProbing), (syncing, syncMessage, diag) ->
        SettingsUiState(
            settings = settings,
            probeStates = probes,
            isBatchProbing = batchProbing,
            isSyncingTrackerList = syncing,
            trackerSyncMessage = syncMessage,
            dhtRunning = diag.dhtRunning,
            dhtNodes = diag.dhtNodes,
            networkDiagnostics = diag,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    suspend fun ensureTrackerSubscriptionsLoaded() {
        val s = settingsRepository.settings.first()
        com.mgp.app.data.prefs.TrackerSubscriptionStore.ensureLoaded(
            context = appContext,
            legacyUrl = s.trackerListUrl,
            legacySyncedTrackers = s.syncedTrackers,
            legacyUpdatedAtMs = s.trackerListUpdatedAtMs,
        )
    }

    fun refreshDhtStatus() {
        viewModelScope.launch {
            networkDiagFlow.value = withContext(Dispatchers.IO) {
                engineRegistry.activeDiagnostics()
            }
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDynamicColorEnabled(enabled) }
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoCheckUpdate(enabled) }
    }

    fun checkForUpdateManually(onResult: (UpdateCheckResult) -> Unit) {
        viewModelScope.launch {
            val result = appUpdateChecker.checkManually()
            onResult(result)
        }
    }

    fun dismissUpdatePrompt() {
        appUpdateChecker.dismissAutoPrompt()
    }

    fun ignoreUpdate(tagName: String) {
        viewModelScope.launch { appUpdateChecker.ignoreUpdate(tagName) }
    }

    fun setStorageMode(mode: DownloadStorageMode) {
        viewModelScope.launch {
            settingsRepository.setStorageMode(mode)
            downloadTaskManager.updateStorageMode(mode)
            engineRegistry.updateStorageModeAll(mode)
        }
    }

    private suspend fun pushEngineConfig(
        settings: AppSettings? = null,
        dhtEnabled: Boolean? = null,
        dhtBootstrapNodes: String? = null,
        extraTrackers: List<String>? = null,
        maxConnections: Int? = null,
        downloadLimitKbps: Int? = null,
        uploadLimitKbps: Int? = null,
        preferTcpSpeed: Boolean? = null,
        enableUtp: Boolean? = null,
        forceEncryption: Boolean? = null,
        ipv6Mode: Ipv6Mode? = null,
        streamingStrategy: StreamingStrategy? = null,
        webSeedEnabled: Boolean? = null,
        cloudSeedBaseUrl: String? = null,
    ) {
        val base = settings ?: settingsRepository.settings.first()
        val config = EngineNetworkConfig(
            dhtEnabled = dhtEnabled ?: base.dhtEnabled,
            dhtBootstrapNodes = dhtBootstrapNodes ?: base.dhtBootstrapNodes,
            extraTrackers = extraTrackers ?: base.effectiveTrackers,
            maxConnections = maxConnections ?: base.maxConnections,
            downloadLimitKbps = downloadLimitKbps ?: base.downloadLimitKbps,
            uploadLimitKbps = uploadLimitKbps ?: base.uploadLimitKbps,
            preferTcpSpeed = preferTcpSpeed ?: base.preferTcpSpeed,
            enableUtp = enableUtp ?: base.enableUtp,
            forceEncryption = forceEncryption ?: base.forceEncryption,
            ipv6Mode = ipv6Mode ?: base.ipv6Mode,
            streamingStrategy = streamingStrategy ?: base.streamingStrategy,
            webSeedEnabled = webSeedEnabled ?: base.webSeedEnabled,
            cloudSeedBaseUrl = cloudSeedBaseUrl ?: base.cloudSeedBaseUrl,
        )
        withContext(Dispatchers.IO) {
            engineRegistry.applyConfigAll(config)
            networkDiagFlow.value = engineRegistry.activeDiagnostics()
        }
    }

    private suspend fun pushMergedTrackers() {
        val latest = settingsRepository.settings.first()
        val merged = (latest.customTrackers + latest.syncedTrackers)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        pushEngineConfig(extraTrackers = merged)
    }

    fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(
            AppSettings.MIN_CONCURRENT_DOWNLOADS,
            com.mgp.app.data.prefs.SettingsDataStore.MAX_CONCURRENT_DOWNLOADS_LIMIT,
        )
        viewModelScope.launch {
            settingsRepository.setMaxConcurrentDownloads(clamped)
            downloadTaskManager.updateMaxConcurrentDownloads(clamped)
        }
    }

    fun setMaxConnections(connections: Int) {
        val clamped = connections.coerceIn(50, 2000)
        viewModelScope.launch {
            settingsRepository.setMaxConnections(clamped)
            pushEngineConfig(maxConnections = clamped)
        }
    }

    fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) {
        val dl = downloadKbps.coerceAtLeast(0)
        val ul = uploadKbps.coerceAtLeast(0)
        viewModelScope.launch {
            settingsRepository.setSpeedLimits(dl, ul)
            pushEngineConfig(downloadLimitKbps = dl, uploadLimitKbps = ul)
        }
    }

    fun setCellularDownloadLimitMb(limitMb: Int) {
        val clamped = limitMb.coerceAtLeast(0)
        viewModelScope.launch {
            settingsRepository.setCellularDownloadLimitMb(clamped)
            cellularDownloadGuard.onLimitChanged(clamped)
        }
    }

    fun setSequentialStreaming(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSequentialStreaming(enabled)
            engineRegistry.setSequentialActiveAll(enabled)
        }
    }

    fun setPreferTcpSpeed(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setPreferTcpSpeed(enabled)
            pushEngineConfig(preferTcpSpeed = enabled)
        }
    }

    fun setEnableUtp(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnableUtp(enabled)
            pushEngineConfig(enableUtp = enabled)
        }
    }

    fun setForceEncryption(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setForceEncryption(enabled)
            pushEngineConfig(forceEncryption = enabled)
        }
    }

    fun setIpv6Mode(mode: Ipv6Mode) {
        viewModelScope.launch {
            settingsRepository.setIpv6Mode(mode)
            pushEngineConfig(ipv6Mode = mode)
        }
    }

    fun availableTorrentEngines(): List<EngineDescriptor> =
        engineRegistry.enginesForFamily(ProtocolFamily.TORRENT).map { it.descriptor }

    fun descriptorForEngine(engineId: String): EngineDescriptor? =
        engineRegistry.get(engineId)?.descriptor

    fun setTorrentEngineId(engineId: String) {
        viewModelScope.launch {
            settingsRepository.setTorrentEngineId(engineId)
            val switched = withContext(Dispatchers.IO) {
                engineRegistry.setDefaultEngine(ProtocolFamily.TORRENT, engineId)
            }
            val settings = settingsRepository.settings.first()
            if (switched) {
                // Only new tasks use the new default engine; existing tasks remain bound to their engineId.
                pushEngineConfig(settings = settings)
            }
            refreshDhtStatus()
        }
    }

    fun setStreamingStrategy(strategy: StreamingStrategy) {
        viewModelScope.launch {
            settingsRepository.setStreamingStrategy(strategy)
            pushEngineConfig(streamingStrategy = strategy)
        }
    }

    fun setWebSeedEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setWebSeedEnabled(enabled)
            pushEngineConfig(webSeedEnabled = enabled)
        }
    }

    fun setCloudSeedBaseUrl(url: String) {
        val cleaned = url.trim()
        viewModelScope.launch {
            settingsRepository.setCloudSeedBaseUrl(cleaned)
            pushEngineConfig(cloudSeedBaseUrl = cleaned)
        }
    }

    fun resetNetworkDiscoveryDefaults() {
        viewModelScope.launch {
            settingsRepository.setMaxConnections(SettingsDataStore.DEFAULT_MAX_CONNECTIONS)
            settingsRepository.setIpv6Mode(Ipv6Mode.AUTO)
            settingsRepository.setPreferTcpSpeed(true)
            settingsRepository.setEnableUtp(false)
            settingsRepository.setForceEncryption(false)
            settingsRepository.setDhtEnabled(true)
            settingsRepository.setDhtBootstrapNodes(AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES)
            pushEngineConfig(
                dhtEnabled = true,
                dhtBootstrapNodes = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
                maxConnections = SettingsDataStore.DEFAULT_MAX_CONNECTIONS,
                preferTcpSpeed = true,
                enableUtp = false,
                forceEncryption = false,
                ipv6Mode = Ipv6Mode.AUTO,
            )
        }
    }

    fun setDhtEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDhtEnabled(enabled)
            pushEngineConfig(dhtEnabled = enabled)
        }
    }

    fun updateDhtBootstrapNodes(nodes: String) {
        val cleaned = com.mgp.app.data.prefs.splitDhtNodes(nodes).joinToString(",")
        viewModelScope.launch {
            settingsRepository.setDhtBootstrapNodes(cleaned)
            pushEngineConfig(dhtBootstrapNodes = cleaned)
        }
    }

    fun addDhtBootstrapNodes(rawInput: String) {
        val additions = com.mgp.app.data.prefs.splitDhtNodes(rawInput)
        if (additions.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.updateDhtBootstrapNodes { current ->
                com.mgp.app.data.prefs.mergeDhtNodes(current, rawInput)
            }
            pushEngineConfig()
        }
    }

    fun removeDhtBootstrapNode(node: String) {
        viewModelScope.launch {
            settingsRepository.updateDhtBootstrapNodes { current ->
                com.mgp.app.data.prefs.removeDhtNode(current, node)
            }
            pushEngineConfig()
        }
    }

    fun consumeTrackerSyncMessage() {
        trackerSyncMessageFlow.value = null
    }

    fun syncTrackerList(urlOverride: String? = null) {
        trackerSyncJob?.cancel()
        trackerSyncJob = viewModelScope.launch {
            val targetUrl = (urlOverride ?: settingsRepository.settings.first().trackerListUrl).trim()
            if (!isValidHttpUrl(targetUrl)) {
                trackerSyncMessageFlow.value = "请输入合法的 http(s):// Tracker List 地址"
                return@launch
            }
            isSyncingTrackerListFlow.value = true
            trackerSyncMessageFlow.value = null
            try {
                val parsed = parseTrackerLines(trackerListClient.fetchTrackerListText(targetUrl))
                if (parsed.isEmpty()) {
                    trackerSyncMessageFlow.value = "未解析到有效的 Tracker 地址"
                    return@launch
                }
                settingsRepository.saveTrackerList(targetUrl, parsed, System.currentTimeMillis())
                pushMergedTrackers()
                trackerSyncMessageFlow.value = "已同步 ${parsed.size} 条 Tracker"
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                trackerSyncMessageFlow.value = "同步失败：${t.message ?: "网络异常"}"
            } finally {
                isSyncingTrackerListFlow.value = false
            }
        }
    }

    fun syncAllSubscriptions(
        context: android.content.Context,
    ) {
        val subs = com.mgp.app.data.prefs.TrackerSubscriptionStore.subscriptions.value
        if (subs.isEmpty()) {
            trackerSyncMessageFlow.value = "请先添加订阅地址"
            return
        }
        trackerSyncJob?.cancel()
        trackerSyncJob = viewModelScope.launch {
            isSyncingTrackerListFlow.value = true
            var okCount = 0
            var failCount = 0
            try {
                for (sub in subs) {
                    if (!isValidHttpUrl(sub.url)) {
                        failCount += 1
                        continue
                    }
                    val parsed = runCatching {
                        parseTrackerLines(trackerListClient.fetchTrackerListText(sub.url))
                    }.getOrNull()
                    if (!parsed.isNullOrEmpty()) {
                        com.mgp.app.data.prefs.TrackerSubscriptionStore.updateSynced(
                            context = context,
                            id = sub.id,
                            trackers = parsed,
                            syncedAtMs = System.currentTimeMillis(),
                        )
                        okCount += 1
                    } else {
                        failCount += 1
                    }
                }
                val mergedSynced = com.mgp.app.data.prefs.TrackerSubscriptionStore.allSyncedTrackers()
                val firstUrl = subs.firstOrNull()?.url.orEmpty()
                settingsRepository.saveTrackerList(firstUrl, mergedSynced, System.currentTimeMillis())
                pushMergedTrackers()
                trackerSyncMessageFlow.value = when {
                    failCount == 0 -> "已同步 ${mergedSynced.size} 条 Tracker"
                    okCount == 0 -> "订阅同步失败"
                    else -> "已同步 ${mergedSynced.size} 条（$failCount 个失败）"
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                isSyncingTrackerListFlow.value = false
            }
        }
    }

    fun syncSingleSubscription(
        context: android.content.Context,
        sub: com.mgp.app.data.prefs.TrackerSubscription,
    ) {
        if (!isValidHttpUrl(sub.url)) {
            trackerSyncMessageFlow.value = "请输入合法的订阅地址"
            return
        }
        trackerSyncJob?.cancel()
        trackerSyncJob = viewModelScope.launch {
            isSyncingTrackerListFlow.value = true
            try {
                val parsed = parseTrackerLines(trackerListClient.fetchTrackerListText(sub.url))
                if (parsed.isEmpty()) {
                    trackerSyncMessageFlow.value = "未解析到有效 Tracker"
                    return@launch
                }
                com.mgp.app.data.prefs.TrackerSubscriptionStore.updateSynced(
                    context = context,
                    id = sub.id,
                    trackers = parsed,
                    syncedAtMs = System.currentTimeMillis(),
                )
                val mergedSynced = com.mgp.app.data.prefs.TrackerSubscriptionStore.allSyncedTrackers()
                settingsRepository.saveTrackerList(sub.url, mergedSynced, System.currentTimeMillis())
                pushMergedTrackers()
                trackerSyncMessageFlow.value = "已同步 ${parsed.size} 条 Tracker"
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                trackerSyncMessageFlow.value = "同步失败：${t.message ?: "网络异常"}"
            } finally {
                isSyncingTrackerListFlow.value = false
            }
        }
    }

    fun removeSubscriptionAndApply(
        context: android.content.Context,
        id: String,
    ) {
        com.mgp.app.data.prefs.TrackerSubscriptionStore.remove(context, id)
        viewModelScope.launch {
            val mergedSynced = com.mgp.app.data.prefs.TrackerSubscriptionStore.allSyncedTrackers()
            val firstUrl = com.mgp.app.data.prefs.TrackerSubscriptionStore.subscriptions.value
                .firstOrNull()?.url.orEmpty()
            settingsRepository.saveTrackerList(firstUrl, mergedSynced, System.currentTimeMillis())
            pushMergedTrackers()
        }
    }

    fun clearTrackerList() {
        trackerSyncJob?.cancel()
        isSyncingTrackerListFlow.value = false
        trackerSyncMessageFlow.value = null
        viewModelScope.launch {
            settingsRepository.saveTrackerList("", emptyList(), 0L)
            pushMergedTrackers()
        }
    }

    fun addManualTrackers(rawInput: String) {
        val parsed = parseTrackerLines(rawInput)
        if (parsed.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.updateCustomTrackers { current ->
                com.mgp.app.data.prefs.mergeCustomTrackers(current, parsed)
            }
            pushMergedTrackers()
        }
    }

    fun replaceCustomTrackers(rawInput: String) {
        val parsed = parseTrackerLines(rawInput)
        viewModelScope.launch {
            settingsRepository.saveCustomTrackers(parsed)
            pushMergedTrackers()
        }
    }

    fun removeCustomTracker(url: String) {
        viewModelScope.launch {
            settingsRepository.updateCustomTrackers { current ->
                com.mgp.app.data.prefs.removeCustomTrackers(current, setOf(url))
            }
            pushMergedTrackers()
        }
    }

    fun toggleSource(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsRepository.settings.first().sources.firstOrNull { it.id == sourceId } ?: return@launch
            val manifest = manifestsById[sourceId]
            if (enabled && manifest != null && !manifest.isConfigured(current.config)) return@launch
            val override = PluginSourceOverride(
                enabled = enabled,
                name = null,
                config = current.config.filter { (k, v) -> manifest?.defaultConfig()?.get(k) != v },
            )
            settingsRepository.updatePluginSourceOverride(sourceId, override)
        }
    }

    fun updateSourceConfig(sourceId: String, config: Map<String, String>) {
        val manifest = manifestsById[sourceId] ?: return
        val trimmedConfig = config.mapValues { it.value.trim() }
        val defaults = manifest.defaultConfig()
        val diffConfig = trimmedConfig.filter { (k, v) -> defaults[k] != v }
        viewModelScope.launch {
            val current = settingsRepository.settings.first().sources.firstOrNull { it.id == sourceId }
            val nextEnabled = manifest.isConfigured(trimmedConfig) && (current?.enabled ?: manifest.defaultEnabled)
            val override = PluginSourceOverride(
                enabled = nextEnabled,
                name = null,
                config = diffConfig,
            )
            settingsRepository.updatePluginSourceOverride(sourceId, override)
            probeStatesFlow.update { it - sourceId }
        }
    }

    fun resetDefaultSources() {
        batchProbeJob?.cancel()
        isBatchProbingFlow.value = false
        probeStatesFlow.value = emptyMap()
        viewModelScope.launch {
            settingsRepository.clearPluginSourceOverrides()
        }
    }

    fun setScraperProviderConfig(
        provider: ScraperProviderKey,
        baseUrl: String = "",
        token: String = "",
    ) {
        viewModelScope.launch {
            settingsRepository.setScraperProviderConfig(provider, baseUrl, token)
        }
    }

    fun setSearchProxyUrl(url: String) {
        val normalized = AppProxyConfig.parse(url)?.toUrlString() ?: ""
        proxySelector.updateFromUrl(normalized)
        viewModelScope.launch {
            settingsRepository.setSearchProxyUrl(normalized)
        }
    }

    suspend fun probeScraper(
        provider: ScraperProviderKey,
        baseUrl: String,
        token: String,
    ): Result<String> =
        try {
            val msg = withTimeout(14_000L) {
                when (provider) {
                    ScraperProviderKey.METATUBE -> {
                        val count = metaTubeClient.probeProviders(baseUrl, token)
                        "连接成功（$count 个电影 Provider）"
                    }
                    ScraperProviderKey.BANGUMI -> bangumiClient.probe(baseUrl, token)
                    ScraperProviderKey.IMDB -> imdbClient.probe(baseUrl)
                    ScraperProviderKey.TMDB -> tmdbClient.probe(baseUrl, token)
                }
            }
            Result.success(msg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    suspend fun probeMetaTube(baseUrl: String, token: String): Result<Int> =
        try {
            Result.success(
                withTimeout(12_000L) {
                    metaTubeClient.probeProviders(baseUrl, token)
                },
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    suspend fun probeMirror(source: SearchSource): SourceProbeState {
        val plugin = pluginRegistry.resolveForSource(source)
            ?: return SourceProbeState.Failed("未找到对应插件")
        val startedNs = System.nanoTime()
        return try {
            val page = withTimeout(10_000L) {
                pluginRuntime.search(plugin, source, query = "ubuntu", cursor = null)
            }
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            SourceProbeState.Ok(latencyMs = elapsedMs, hitCount = page.items.size)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SourceProbeState.Failed(t.message?.takeIf { it.isNotBlank() } ?: "连接失败")
        }
    }

    suspend fun installPluginFromUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("无法读取所选文件")
            val pkg = PluginPackageInstaller.parse(bytes, json)
            pluginRegistry.installPackage(pkg)
            pkg.manifest.name
        }
    }

    suspend fun installPluginFromUrl(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = url.trim()
            require(trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
                "请输入 http:// 或 https:// 链接"
            }
            val response = withTimeout(20_000L) { httpClient.get(trimmed) }
            require(response.status.value in 200..299) { "下载失败（HTTP ${response.status.value}）" }
            val bytes = response.bodyAsBytes()
            require(bytes.size <= PluginPackageInstaller.MAX_PACKAGE_BYTES) { "插件包超过 4MB 限制" }
            val pkg = PluginPackageInstaller.parse(bytes, json)
            pluginRegistry.installPackage(pkg)
            pkg.manifest.name
        }
    }

    fun removePlugin(pluginId: String) {
        viewModelScope.launch {
            pluginRegistry.removePlugin(pluginId)
            settingsRepository.updatePluginSourceOverride(pluginId, null)
            probeStatesFlow.update { it - pluginId }
        }
    }

}

internal fun isValidHttpUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    return (trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)) &&
        trimmed.length > 8
}
