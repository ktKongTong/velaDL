package com.mgp.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.TorrentSourceAdapter
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.domain.model.parseTrackerLines
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.torrent.EngineNetworkDiagnostics
import com.mgp.app.torrent.TorrentEngineRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID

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
    val networkDiagnostics: EngineNetworkDiagnostics = EngineNetworkDiagnostics(),
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val adapters: List<TorrentSourceAdapter>,
    private val okHttpClient: OkHttpClient,
    private val torrentEngineManager: TorrentEngineRouter,
    private val downloadTaskManager: DownloadTaskManager,
) : ViewModel() {
    private val probeStatesFlow = MutableStateFlow<Map<String, SourceProbeState>>(emptyMap())
    private val isBatchProbingFlow = MutableStateFlow(false)
    private val isSyncingTrackerListFlow = MutableStateFlow(false)
    private val trackerSyncMessageFlow = MutableStateFlow<String?>(null)
    private val networkDiagFlow = MutableStateFlow(torrentEngineManager.networkDiagnosticsSummary())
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

    fun refreshDhtStatus() {
        networkDiagFlow.value = torrentEngineManager.networkDiagnosticsSummary()
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDynamicColorEnabled(enabled) }
    }

    fun setStorageMode(mode: DownloadStorageMode) {
        viewModelScope.launch {
            settingsRepository.setStorageMode(mode)
            downloadTaskManager.updateStorageMode(mode)
            torrentEngineManager.updateStorageMode(mode)
        }
    }

    private fun pushEngineConfig(
        settings: AppSettings = uiState.value.settings,
        dhtEnabled: Boolean = settings.dhtEnabled,
        dhtBootstrapNodes: String = settings.dhtBootstrapNodes,
        extraTrackers: List<String> = settings.effectiveTrackers,
        maxConnections: Int = settings.maxConnections,
        downloadLimitKbps: Int = settings.downloadLimitKbps,
        uploadLimitKbps: Int = settings.uploadLimitKbps,
        preferTcpSpeed: Boolean = settings.preferTcpSpeed,
        enableUtp: Boolean = settings.enableUtp,
        forceEncryption: Boolean = settings.forceEncryption,
        ipv6Mode: Ipv6Mode = settings.ipv6Mode,
        streamingStrategy: StreamingStrategy = settings.streamingStrategy,
        webSeedEnabled: Boolean = settings.webSeedEnabled,
        cloudSeedBaseUrl: String = settings.cloudSeedBaseUrl,
    ) {
        torrentEngineManager.updateNetworkConfig(
            dhtEnabled = dhtEnabled,
            dhtBootstrapNodes = dhtBootstrapNodes,
            extraTrackers = extraTrackers,
            maxConnections = maxConnections,
            downloadLimitKbps = downloadLimitKbps,
            uploadLimitKbps = uploadLimitKbps,
            preferTcpSpeed = preferTcpSpeed,
            enableUtp = enableUtp,
            forceEncryption = forceEncryption,
            ipv6Mode = ipv6Mode,
            streamingStrategy = streamingStrategy,
            webSeedEnabled = webSeedEnabled,
            cloudSeedBaseUrl = cloudSeedBaseUrl,
        )
        refreshDhtStatus()
    }

    private fun pushMergedTrackers(
        settings: AppSettings,
        customTrackers: List<String>,
        syncedTrackers: List<String>,
    ) {
        val merged = (customTrackers + syncedTrackers)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        pushEngineConfig(settings = settings, extraTrackers = merged)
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

    fun setSequentialStreaming(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSequentialStreaming(enabled)
            torrentEngineManager.setSequentialForActiveDownloads(enabled)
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

    fun setTorrentEngine(engine: TorrentEngineType) {
        viewModelScope.launch {
            settingsRepository.setTorrentEngine(engine)
            val switched = torrentEngineManager.switchEngine(engine)
            if (switched) {
                val settings = uiState.value.settings
                pushEngineConfig(settings = settings)
                downloadTaskManager.rebindActiveTorrentTasks(settings.sequentialStreaming)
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
        val cleaned = nodes
            .lineSequence()
            .flatMap { it.split(',').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
            .ifEmpty { AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES }
        viewModelScope.launch {
            settingsRepository.setDhtBootstrapNodes(cleaned)
            pushEngineConfig(dhtBootstrapNodes = cleaned)
        }
    }

    fun addDhtBootstrapNodes(rawInput: String) {
        val current = uiState.value.settings.dhtBootstrapNodes
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val additions = rawInput
            .lineSequence()
            .flatMap { it.split(',').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (additions.isEmpty()) return
        val merged = (current + additions).distinct().joinToString(",")
        updateDhtBootstrapNodes(merged)
    }

    fun removeDhtBootstrapNode(node: String) {
        val remaining = uiState.value.settings.dhtBootstrapNodes
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != node }
            .joinToString(",")
        viewModelScope.launch {
            settingsRepository.setDhtBootstrapNodes(remaining)
            pushEngineConfig(dhtBootstrapNodes = remaining.ifEmpty { AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES })
        }
    }

    fun consumeTrackerSyncMessage() {
        trackerSyncMessageFlow.value = null
    }

    fun syncTrackerList(urlOverride: String? = null) {
        val targetUrl = (urlOverride ?: uiState.value.settings.trackerListUrl).trim()
        if (!isValidHttpUrl(targetUrl)) {
            trackerSyncMessageFlow.value = "请输入合法的 http(s):// Tracker List 地址"
            return
        }
        trackerSyncJob?.cancel()
        trackerSyncJob = viewModelScope.launch {
            isSyncingTrackerListFlow.value = true
            trackerSyncMessageFlow.value = null
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val request = Request.Builder()
                        .url(targetUrl)
                        .header("User-Agent", "mgp/1.0")
                        .build()
                    okHttpClient.newCall(request).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            error("HTTP ${resp.code}")
                        }
                        val body = resp.body.string()
                        parseTrackerLines(body)
                    }
                }
                if (parsed.isEmpty()) {
                    trackerSyncMessageFlow.value = "未解析到有效的 Tracker 地址"
                    return@launch
                }
                settingsRepository.saveTrackerList(targetUrl, parsed, System.currentTimeMillis())
                val current = uiState.value.settings
                pushMergedTrackers(current, current.customTrackers, parsed)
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
                        withContext(Dispatchers.IO) {
                            val request = Request.Builder()
                                .url(sub.url)
                                .header("User-Agent", "mgp/1.0")
                                .build()
                            okHttpClient.newCall(request).execute().use { resp ->
                                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                                parseTrackerLines(resp.body.string())
                            }
                        }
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
                val current = uiState.value.settings
                pushMergedTrackers(current, current.customTrackers, mergedSynced)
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
                val parsed = withContext(Dispatchers.IO) {
                    val request = Request.Builder()
                        .url(sub.url)
                        .header("User-Agent", "mgp/1.0")
                        .build()
                    okHttpClient.newCall(request).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        parseTrackerLines(resp.body.string())
                    }
                }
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
                val current = uiState.value.settings
                pushMergedTrackers(current, current.customTrackers, mergedSynced)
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
            val current = uiState.value.settings
            pushMergedTrackers(current, current.customTrackers, mergedSynced)
        }
    }

    fun clearTrackerList() {
        trackerSyncJob?.cancel()
        isSyncingTrackerListFlow.value = false
        trackerSyncMessageFlow.value = null
        viewModelScope.launch {
            settingsRepository.saveTrackerList("", emptyList(), 0L)
            val current = uiState.value.settings
            pushMergedTrackers(current, current.customTrackers, emptyList())
        }
    }

    fun addManualTrackers(rawInput: String) {
        val parsed = parseTrackerLines(rawInput)
        if (parsed.isEmpty()) return
        viewModelScope.launch {
            val current = uiState.value.settings
            val next = (current.customTrackers + parsed)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            settingsRepository.saveCustomTrackers(next)
            pushMergedTrackers(current, next, current.syncedTrackers)
        }
    }

    fun replaceCustomTrackers(rawInput: String) {
        val parsed = parseTrackerLines(rawInput)
        viewModelScope.launch {
            val current = uiState.value.settings
            settingsRepository.saveCustomTrackers(parsed)
            pushMergedTrackers(current, parsed, current.syncedTrackers)
        }
    }

    fun removeCustomTracker(url: String) {
        viewModelScope.launch {
            val current = uiState.value.settings
            val next = current.customTrackers.filterNot { it == url }
            settingsRepository.saveCustomTrackers(next)
            pushMergedTrackers(current, next, current.syncedTrackers)
        }
    }

    fun toggleSource(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            val next = uiState.value.settings.sources.map { s ->
                if (s.id == sourceId) s.copy(enabled = enabled) else s
            }
            settingsRepository.saveSources(next)
        }
    }

    fun setAllSourcesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val next = uiState.value.settings.sources.map { it.copy(enabled = enabled) }
            settingsRepository.saveSources(next)
        }
    }

    fun updateSource(sourceId: String, name: String, baseUrl: String, apiKey: String) {
        val trimmedUrl = baseUrl.trim()
        val trimmedName = name.trim()
        if (trimmedUrl.isBlank()) return
        viewModelScope.launch {
            val next = uiState.value.settings.sources.map { s ->
                if (s.id == sourceId) {
                    s.copy(
                        name = trimmedName.ifBlank { s.name },
                        baseUrl = trimmedUrl,
                        apiKey = apiKey.trim(),
                    )
                } else {
                    s
                }
            }
            settingsRepository.saveSources(next)
            probeStatesFlow.update { it - sourceId }
        }
    }

    fun addCustomSource(name: String, type: SearchSourceType, baseUrl: String, apiKey: String) {
        if (name.isBlank() || baseUrl.isBlank()) return
        viewModelScope.launch {
            val next = uiState.value.settings.sources + SearchSource(
                id = "custom_${UUID.randomUUID().toString().take(8)}",
                name = name.trim(),
                type = type,
                baseUrl = baseUrl.trim(),
                apiKey = apiKey.trim(),
                enabled = true,
            )
            settingsRepository.saveSources(next)
        }
    }

    fun removeSource(sourceId: String) {
        viewModelScope.launch {
            val next = uiState.value.settings.sources.filterNot { it.id == sourceId }
            settingsRepository.saveSources(next)
            probeStatesFlow.update { it - sourceId }
        }
    }

    fun resetDefaultSources() {
        batchProbeJob?.cancel()
        isBatchProbingFlow.value = false
        probeStatesFlow.value = emptyMap()
        viewModelScope.launch {
            settingsRepository.saveSources(AppSettings.defaultSources())
        }
    }

    suspend fun probeMirror(source: SearchSource): SourceProbeState {
        val adapter = adapters.firstOrNull { it.supportedType == source.type }
            ?: return SourceProbeState.Failed("暂不支持的协议类型")
        val startedNs = System.nanoTime()
        return try {
            val results = withTimeout(8_000L) {
                adapter.search("ubuntu", source)
            }
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            SourceProbeState.Ok(latencyMs = elapsedMs, hitCount = results.size)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SourceProbeState.Failed(t.message?.takeIf { it.isNotBlank() } ?: "连接失败")
        }
    }

    fun testAllEnabledSources() {
        val targets = uiState.value.settings.sources.filter { it.enabled }
        if (targets.isEmpty()) return
        batchProbeJob?.cancel()
        batchProbeJob = viewModelScope.launch(Dispatchers.IO) {
            isBatchProbingFlow.value = true
            probeStatesFlow.update { current ->
                current + targets.associate { it.id to SourceProbeState.Probing }
            }
            try {
                coroutineScope {
                    targets.map { source ->
                        async {
                            val result = probeMirror(source)
                            probeStatesFlow.update { current -> current + (source.id to result) }
                        }
                    }.awaitAll()
                }
            } finally {
                isBatchProbingFlow.value = false
            }
        }
    }
}

internal fun isValidHttpUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    return (trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)) &&
        trimmed.length > 8
}

internal val MIRROR_PRESETS: Map<String, List<Pair<String, String>>> = mapOf(
    "knaben" to listOf(
        "官方 API" to "https://api.knaben.org/v1",
    ),
    "torrentscsv" to listOf(
        "官方站" to "https://torrents-csv.com/service/search",
    ),
    "yts" to listOf(
        "Accel 镜像" to "https://movies-api.accel.li/api/v2",
        "YTS.MX" to "https://yts.mx/api/v2",
        "YTS.LT" to "https://yts.lt/api/v2",
    ),
    "nyaa" to listOf(
        "Nyaa.si" to "https://nyaa.si/?page=rss",
        "Nyaa.land 镜像" to "https://nyaa.land/?page=rss",
    ),
    "sukebei" to listOf(
        "Sukebei.nyaa.si" to "https://sukebei.nyaa.si/?page=rss",
        "Sukebei.land 镜像" to "https://sukebei.nyaa.land/?page=rss",
    ),
    "tpb10" to listOf(
        "TPB10" to "https://thepiratebay10.org",
        "ThePirateBay" to "https://thepiratebay.org",
    ),
    "mikan" to listOf(
        "Mikanani.me" to "https://mikanani.me/RSS/Search",
        "Mikanime.tv 镜像" to "https://mikanime.tv/RSS/Search",
    ),
    "acgrip" to listOf(
        "ACG.RIP" to "https://acg.rip/.xml",
    ),
    "apibay" to listOf(
        "APIBay" to "https://apibay.org",
    ),
)

internal data class SourceTypeOption(
    val type: SearchSourceType,
    val label: String,
    val urlHint: String,
)

internal val TRACKER_LIST_PRESETS: List<Pair<String, String>> = listOf(
    "TrackersList Best" to "https://cf.trackerslist.com/best.txt",
    "TrackersList All" to "https://cf.trackerslist.com/all.txt",
    "ngosang Best" to "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best.txt",
    "XIU2 Best" to "https://raw.githubusercontent.com/XIU2/TrackersListCollection/master/best.txt",
)

internal val ADDABLE_SOURCE_TYPES = listOf(
    SourceTypeOption(SearchSourceType.TORZNAB_RSS, "Torznab", "https://jackett.example/api/v2.0/indexers/all/results/torznab/api"),
    SourceTypeOption(SearchSourceType.NYAA_RSS, "Nyaa RSS", "https://nyaa.si/?page=rss"),
    SourceTypeOption(SearchSourceType.MIKAN_RSS, "蜜柑 RSS", "https://mikanani.me/RSS/Search"),
    SourceTypeOption(SearchSourceType.ACGRIP_RSS, "ACG.RIP", "https://acg.rip/.xml"),
    SourceTypeOption(SearchSourceType.YTS, "YTS API", "https://yts.mx/api/v2"),
    SourceTypeOption(SearchSourceType.APIBAY, "APIBay API", "https://apibay.org"),
    SourceTypeOption(SearchSourceType.KNABEN, "Knaben API", "https://api.knaben.org/v1"),
    SourceTypeOption(SearchSourceType.TORRENTS_CSV, "TorrentsCSV", "https://torrents-csv.com/service/search"),
    SourceTypeOption(SearchSourceType.TPB_HTML, "TPB 镜像", "https://thepiratebay10.org"),
)
