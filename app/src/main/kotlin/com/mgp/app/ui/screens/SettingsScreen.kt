package com.mgp.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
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
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

sealed interface SourceProbeState {
    data object Probing : SourceProbeState
    data class Ok(val latencyMs: Long, val hitCount: Int) : SourceProbeState
    data class Failed(val message: String) : SourceProbeState
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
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

    fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, AppSettings.MAX_CONCURRENT_DOWNLOADS)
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

    fun resetDownloadParameters() {
        viewModelScope.launch {
            settingsRepository.resetDownloadParameters()
            downloadTaskManager.updateMaxConcurrentDownloads(AppSettings.DEFAULT_MAX_CONCURRENT_DOWNLOADS)
            pushEngineConfig(
                maxConnections = AppSettings.DEFAULT_MAX_CONNECTIONS,
                downloadLimitKbps = 0,
                uploadLimitKbps = 0,
                preferTcpSpeed = true,
                enableUtp = false,
                forceEncryption = false,
                ipv6Mode = Ipv6Mode.AUTO,
                streamingStrategy = StreamingStrategy.FAST_SUBPIECE,
                webSeedEnabled = true,
            )
            torrentEngineManager.setSequentialForActiveDownloads(false)
        }
    }

    fun setDhtEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDhtEnabled(enabled)
            pushEngineConfig(dhtEnabled = enabled)
            refreshDhtStatus()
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
            refreshDhtStatus()
        }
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
                val merged = (current.customTrackers + parsed)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                pushEngineConfig(settings = current, extraTrackers = merged)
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

    fun clearTrackerList() {
        trackerSyncJob?.cancel()
        isSyncingTrackerListFlow.value = false
        trackerSyncMessageFlow.value = null
        viewModelScope.launch {
            settingsRepository.saveTrackerList("", emptyList(), 0L)
            val current = uiState.value.settings
            pushEngineConfig(settings = current, extraTrackers = current.customTrackers)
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
            pushEngineConfig(settings = current, extraTrackers = (next + current.syncedTrackers).distinct())
        }
    }

    fun replaceCustomTrackers(rawInput: String) {
        val parsed = parseTrackerLines(rawInput)
        viewModelScope.launch {
            val current = uiState.value.settings
            settingsRepository.saveCustomTrackers(parsed)
            pushEngineConfig(settings = current, extraTrackers = (parsed + current.syncedTrackers).distinct())
        }
    }

    fun removeCustomTracker(url: String) {
        viewModelScope.launch {
            val current = uiState.value.settings
            val next = current.customTrackers.filterNot { it == url }
            settingsRepository.saveCustomTrackers(next)
            pushEngineConfig(settings = current, extraTrackers = (next + current.syncedTrackers).distinct())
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

private fun isValidHttpUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    return (trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)) &&
        trimmed.length > 8
}

private val MIRROR_PRESETS: Map<String, List<Pair<String, String>>> = mapOf(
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

private data class SourceTypeOption(
    val type: SearchSourceType,
    val label: String,
    val urlHint: String,
)

private val TRACKER_LIST_PRESETS: List<Pair<String, String>> = listOf(
    "TrackersList Best" to "https://cf.trackerslist.com/best.txt",
    "TrackersList All" to "https://cf.trackerslist.com/all.txt",
    "ngosang Best" to "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best.txt",
    "XIU2 Best" to "https://raw.githubusercontent.com/XIU2/TrackersListCollection/master/best.txt",
)

private val ADDABLE_SOURCE_TYPES = listOf(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val defaultSourcesById = remember { AppSettings.defaultSources().associateBy { it.id } }

    var hasAllFilesAccess by remember { mutableStateOf(DownloadTaskManager.hasPublicStorageAccess(context)) }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        hasAllFilesAccess = DownloadTaskManager.hasPublicStorageAccess(context)
    }
    var editingSource by remember { mutableStateOf<SearchSource?>(null) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var showResetSourcesDialog by remember { mutableStateOf(false) }
    var showDhtBootstrapDialog by remember { mutableStateOf(false) }
    var showTrackerListDialog by remember { mutableStateOf(false) }
    var showAddManualTrackerDialog by remember { mutableStateOf(false) }
    var showBatchEditTrackersDialog by remember { mutableStateOf(false) }
    var showMaxConnectionsDialog by remember { mutableStateOf(false) }
    var showSpeedLimitsDialog by remember { mutableStateOf(false) }
    var showIpv6ModeDialog by remember { mutableStateOf(false) }
    var showStreamingStrategyDialog by remember { mutableStateOf(false) }
    var showCloudSeedDialog by remember { mutableStateOf(false) }
    var showTorrentEngineDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAllFilesAccess = DownloadTaskManager.hasPublicStorageAccess(context)
                viewModel.refreshDhtStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        item {
            val enabledCount = settings.sources.count { it.enabled }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "搜索源与镜像",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = "$enabledCount/${settings.sources.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = viewModel::testAllEnabledSources,
                        enabled = enabledCount > 0 && !uiState.isBatchProbing,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        if (uiState.isBatchProbing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("测速", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                    FilledTonalButton(
                        onClick = { showAddSourceDialog = true },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("添加源", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    settings.sources.forEachIndexed { index, source ->
                        val defaultSource = defaultSourcesById[source.id]
                        val isBuiltin = defaultSource != null
                        val isCustomMirror = defaultSource != null && source.baseUrl != defaultSource.baseUrl
                        val probe = uiState.probeStates[source.id]

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable { editingSource = source }
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = source.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!isBuiltin) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                        ) {
                                            Text(
                                                text = "自定义",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    } else if (isCustomMirror) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                        ) {
                                            Text(
                                                text = "镜像",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    when (probe) {
                                        SourceProbeState.Probing -> {
                                            Text(
                                                text = "检测中...",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        is SourceProbeState.Ok -> {
                                            Text(
                                                text = "${probe.latencyMs}ms",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        is SourceProbeState.Failed -> {
                                            Text(
                                                text = "不可用",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                        null -> Unit
                                    }
                                }
                                Text(
                                    text = source.baseUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { editingSource = source },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "编辑镜像", modifier = Modifier.size(18.dp))
                            }
                            if (!isBuiltin) {
                                IconButton(
                                    onClick = { viewModel.removeSource(source.id) },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(18.dp))
                                }
                            }
                            Switch(
                                checked = source.enabled,
                                onCheckedChange = { viewModel.toggleSource(source.id, it) },
                            )
                        }
                        if (index < settings.sources.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val allEnabled = settings.sources.isNotEmpty() && settings.sources.all { it.enabled }
                        TextButton(
                            onClick = { viewModel.setAllSourcesEnabled(!allEnabled) },
                            enabled = settings.sources.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (allEnabled) "全部停用" else "全部启用",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        TextButton(
                            onClick = { showResetSourcesDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "恢复默认源",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "下载参数",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showTorrentEngineDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "BT 下载引擎", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = settings.torrentEngine.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = settings.torrentEngine.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { showTorrentEngineDialog = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "切换 BT 引擎", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "最大同时下载数", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "超出上限的任务自动排队，避免连接数过载",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { viewModel.setMaxConcurrentDownloads(settings.maxConcurrentDownloads - 1) },
                                enabled = settings.maxConcurrentDownloads > AppSettings.MIN_CONCURRENT_DOWNLOADS,
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.Remove, contentDescription = "减少", modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = "${settings.maxConcurrentDownloads}",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                            FilledTonalButton(
                                onClick = { viewModel.setMaxConcurrentDownloads(settings.maxConcurrentDownloads + 1) },
                                enabled = settings.maxConcurrentDownloads < AppSettings.MAX_CONCURRENT_DOWNLOADS,
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "增加", modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showMaxConnectionsDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "全局最大连接数", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "当前上限 ${settings.maxConnections} 个 Peer 连接",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { showMaxConnectionsDialog = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "配置最大连接数", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showSpeedLimitsDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "速率限制", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "下载 ${formatRateLimitLabel(settings.downloadLimitKbps)} · 上传 ${formatRateLimitLabel(settings.uploadLimitKbps)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { showSpeedLimitsDialog = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "配置限速", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setSequentialStreaming(!settings.sequentialStreaming) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "顺序下载（优先边下边播）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "默认关闭以启用稀缺分片极速下载；点播时仍自动切回顺序优先",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.sequentialStreaming,
                            onCheckedChange = viewModel::setSequentialStreaming,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showStreamingStrategyDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "流媒体读取策略", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${settings.streamingStrategy.label} · ${settings.streamingStrategy.description}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { showStreamingStrategyDialog = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "配置流媒体读取策略", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setWebSeedEnabled(!settings.webSeedEnabled) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "启用 WebSeed / HTTP 加速源", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "自动注入磁力 ws= 镜像并启用云端 HTTP Range 极速 Seek",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.webSeedEnabled,
                            onCheckedChange = viewModel::setWebSeedEnabled,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showCloudSeedDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "全局云端 / WebSeed 根地址", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = settings.cloudSeedBaseUrl.ifBlank { "未配置（可绑定自建 NAS / AList / WebDAV 镜像根地址）" },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (settings.cloudSeedBaseUrl.isNotBlank()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { showCloudSeedDialog = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "配置云端加速源", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setPreferTcpSpeed(!settings.preferTcpSpeed) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "TCP 优先并发调度", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "关闭 uTP 丢包对 TCP 下载速率的连带限流（推荐开启）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.preferTcpSpeed,
                            onCheckedChange = viewModel::setPreferTcpSpeed,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setEnableUtp(!settings.enableUtp) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "启用 uTP 协议", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "默认关闭以走纯 TCP 极速（对齐 aria2）；NAT 穿透困难时可开启",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.enableUtp,
                            onCheckedChange = viewModel::setEnableUtp,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setForceEncryption(!settings.forceEncryption) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "强制协议加密（抗限速）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "部分运营商对明文 BT 限速时开启；默认自动协商兼容更多节点",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.forceEncryption,
                            onCheckedChange = viewModel::setForceEncryption,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showIpv6ModeDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val diag = uiState.networkDiagnostics
                        val statusDetail = buildString {
                            append(settings.ipv6Mode.label)
                            append(" · ")
                            append(diag.detectedGlobalIpv6 ?: diag.ipv6ProbeReason)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "IPv6 网络策略", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = statusDetail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (diag.listenInterfaces.isNotBlank()) {
                                Text(
                                    text = "监听 ${diag.listenInterfaces}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                viewModel.refreshDhtStatus()
                                showIpv6ModeDialog = true
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "配置 IPv6 策略", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = viewModel::resetDownloadParameters,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "恢复高速默认",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Tracker 与 DHT",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (settings.effectiveTrackers.isNotEmpty()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = "${settings.effectiveTrackers.size} 条",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setDhtEnabled(!settings.dhtEnabled) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "启用 DHT 网络", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = when {
                                    !settings.dhtEnabled -> "已关闭，仅使用 Tracker 或手动节点"
                                    uiState.dhtRunning -> "运行中 · ${uiState.dhtNodes} 节点"
                                    else -> "无 Tracker 时通过去中心化节点发现连接"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.dhtEnabled,
                            onCheckedChange = viewModel::setDhtEnabled,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(enabled = settings.dhtEnabled) { showDhtBootstrapDialog = true }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DHT 引导节点",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (settings.dhtEnabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Text(
                                text = settings.dhtBootstrapNodes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { showDhtBootstrapDialog = true },
                            enabled = settings.dhtEnabled,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "编辑引导节点", modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showTrackerListDialog = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(text = "Tracker List 订阅", style = MaterialTheme.typography.titleSmall)
                                if (settings.syncedTrackers.isNotEmpty()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Text(
                                            text = "已同步 ${settings.syncedTrackers.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = settings.trackerListUrl.ifBlank { "未配置，点击选择预设或输入订阅地址" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            uiState.trackerSyncMessage?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (msg.startsWith("同步失败") || msg.startsWith("未解析") || msg.startsWith("请输入")) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.syncTrackerList() },
                            enabled = settings.trackerListUrl.isNotBlank() && !uiState.isSyncingTrackerList,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            if (uiState.isSyncingTrackerList) {
                                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("同步", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(text = "手动指定 Tracker", style = MaterialTheme.typography.titleSmall)
                                if (settings.customTrackers.isNotEmpty()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ) {
                                        Text(
                                            text = "${settings.customTrackers.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (settings.customTrackers.isNotEmpty()) {
                                    TextButton(
                                        onClick = { showBatchEditTrackersDialog = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text("批量编辑", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { showAddManualTrackerDialog = true },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("添加", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        if (settings.customTrackers.isEmpty()) {
                            Text(
                                text = "未手动指定，可添加 udp:// 或 https:// Tracker（支持多行粘贴）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val displayTrackers = settings.customTrackers.take(5)
                            displayTrackers.forEach { trackerUrl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = trackerUrl,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { viewModel.removeCustomTracker(trackerUrl) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "移除 Tracker",
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                            if (settings.customTrackers.size > 5) {
                                TextButton(
                                    onClick = { showBatchEditTrackersDialog = true },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text(
                                        text = "查看及管理全部 ${settings.customTrackers.size} 条",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "存储与外观",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val resolvedDirPath = remember(context, settings.storageMode, hasAllFilesAccess) {
                        DownloadTaskManager.resolveAndroidDownloadDirectory(context, settings.storageMode).absolutePath
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(text = "下载保存位置", style = MaterialTheme.typography.titleSmall)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DownloadStorageMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.storageMode == mode,
                                    onClick = { viewModel.setStorageMode(mode) },
                                    shape = CircleShape,
                                    label = { Text(mode.label, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                        Text(
                            text = resolvedDirPath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (settings.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    "尚未授予所有文件访问权限，将暂落回应用外部私有目录"
                                } else {
                                    "尚未授予存储读写权限，将暂落回应用外部私有目录"
                                }
                            } else {
                                settings.storageMode.description
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (settings.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    "所有文件访问权限"
                                } else {
                                    "存储读写权限"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = when {
                                    hasAllFilesAccess -> "已授权，可写入公共 Download/mgp/"
                                    settings.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD -> "需授权后才能直接写入公共 Download/mgp/"
                                    else -> "仅在切换到公共目录时需要"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                    runCatching { context.startActivity(intent) }.onFailure {
                                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                    }
                                } else if (!hasAllFilesAccess) {
                                    legacyStorageLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_EXTERNAL_STORAGE,
                                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                        ),
                                    )
                                } else {
                                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(if (hasAllFilesAccess) "已授权" else "去授权", maxLines = 1, softWrap = false)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { viewModel.setDynamicColor(!settings.dynamicColorEnabled) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(text = "Material You 动态取色", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    "跟随 Android 12+ 壁纸提取色调"
                                } else {
                                    "需要 Android 12+，当前系统使用默认主题配色"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.dynamicColorEnabled,
                            onCheckedChange = viewModel::setDynamicColor,
                        )
                    }
                }
            }
        }
    }

    editingSource?.let { src ->
        val defaultSrc = defaultSourcesById[src.id]
        val presets = MIRROR_PRESETS[src.id].orEmpty()
        var nameInput by remember(src.id) { mutableStateOf(src.name) }
        var urlInput by remember(src.id) { mutableStateOf(src.baseUrl) }
        var keyInput by remember(src.id) { mutableStateOf(src.apiKey) }
        var localProbe by remember(src.id) { mutableStateOf<SourceProbeState?>(null) }
        val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
        val urlValid = isValidHttpUrl(urlInput)

        AlertDialog(
            onDismissRequest = { editingSource = null },
            title = { Text("配置 ${src.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (defaultSrc == null) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            label = { Text("名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = {
                            urlInput = it
                            localProbe = null
                        },
                        label = { Text("Base URL / 镜像地址") },
                        singleLine = true,
                        isError = urlInput.isNotBlank() && !urlValid,
                        supportingText = if (urlInput.isNotBlank() && !urlValid) {
                            { Text("请输入以 http:// 或 https:// 开头的地址") }
                        } else {
                            null
                        },
                        trailingIcon = if (urlInput.isNotEmpty()) {
                            {
                                IconButton(onClick = {
                                    urlInput = ""
                                    localProbe = null
                                }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "清除")
                                }
                            }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (src.type == SearchSourceType.TORZNAB_RSS) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (urlValid) {
                                    viewModel.updateSource(src.id, nameInput, urlInput, keyInput)
                                    editingSource = null
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (presets.size > 1) {
                        Text(
                            text = "快捷镜像预设",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            presets.forEach { (label, presetUrl) ->
                                FilterChip(
                                    selected = urlInput.trim().equals(presetUrl, ignoreCase = true),
                                    onClick = {
                                        urlInput = presetUrl
                                        localProbe = null
                                    },
                                    shape = CircleShape,
                                    label = { Text(label, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                    }
                    if (src.type == SearchSourceType.TORZNAB_RSS) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            label = { Text("API Key（可选）") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (urlValid) {
                                        viewModel.updateSource(src.id, nameInput, urlInput, keyInput)
                                        editingSource = null
                                    }
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                coroutineScope.launch(Dispatchers.IO) {
                                    localProbe = SourceProbeState.Probing
                                    localProbe = viewModel.probeMirror(
                                        src.copy(
                                            baseUrl = urlInput.trim(),
                                            apiKey = keyInput.trim(),
                                        ),
                                    )
                                }
                            },
                            enabled = urlValid && localProbe !is SourceProbeState.Probing,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            if (localProbe is SourceProbeState.Probing) {
                                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("测试地址", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                        if (defaultSrc != null && urlInput.trim() != defaultSrc.baseUrl) {
                            TextButton(
                                onClick = {
                                    urlInput = defaultSrc.baseUrl
                                    localProbe = null
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text("恢复默认", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    when (val result = localProbe) {
                        is SourceProbeState.Ok -> Text(
                            text = "连接正常 · ${result.latencyMs}ms · 返回 ${result.hitCount} 条结果",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        is SourceProbeState.Failed -> Text(
                            text = "连接异常：${result.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        else -> Unit
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateSource(src.id, nameInput, urlInput, keyInput)
                        editingSource = null
                    },
                    enabled = urlValid,
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSource = null }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showResetSourcesDialog) {
        AlertDialog(
            onDismissRequest = { showResetSourcesDialog = false },
            title = { Text("恢复默认搜索源") },
            text = { Text("将重置内置搜索源的默认镜像与开关状态，并移除自定义源，确认继续？") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.resetDefaultSources()
                        showResetSourcesDialog = false
                    },
                ) {
                    Text("恢复", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetSourcesDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showAddSourceDialog) {
        var nameInput by remember { mutableStateOf("") }
        var urlInput by remember { mutableStateOf("") }
        var keyInput by remember { mutableStateOf("") }
        var selectedOption by remember { mutableStateOf(ADDABLE_SOURCE_TYPES.first()) }
        val urlValid = isValidHttpUrl(urlInput)
        val canSubmit = nameInput.isNotBlank() && urlValid

        AlertDialog(
            onDismissRequest = { showAddSourceDialog = false },
            title = { Text("添加自定义源 / 镜像") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ADDABLE_SOURCE_TYPES.forEach { option ->
                            FilterChip(
                                selected = selectedOption.type == option.type,
                                onClick = { selectedOption = option },
                                shape = CircleShape,
                                label = { Text(option.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("名称（如 Jackett / Nyaa 镜像）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("接口或镜像地址") },
                        placeholder = { Text(selectedOption.urlHint) },
                        singleLine = true,
                        isError = urlInput.isNotBlank() && !urlValid,
                        supportingText = if (urlInput.isNotBlank() && !urlValid) {
                            { Text("请输入以 http:// 或 https:// 开头的地址") }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (selectedOption.type == SearchSourceType.TORZNAB_RSS) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (canSubmit) {
                                    viewModel.addCustomSource(nameInput, selectedOption.type, urlInput, keyInput)
                                    showAddSourceDialog = false
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AnimatedVisibility(
                        visible = selectedOption.type == SearchSourceType.TORZNAB_RSS,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            label = { Text("API Key（可选）") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (canSubmit) {
                                        viewModel.addCustomSource(nameInput, selectedOption.type, urlInput, keyInput)
                                        showAddSourceDialog = false
                                    }
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addCustomSource(nameInput, selectedOption.type, urlInput, keyInput)
                        showAddSourceDialog = false
                    },
                    enabled = canSubmit,
                ) {
                    Text("添加", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddSourceDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showDhtBootstrapDialog) {
        var nodesInput by remember(settings.dhtBootstrapNodes) { mutableStateOf(settings.dhtBootstrapNodes) }
        AlertDialog(
            onDismissRequest = { showDhtBootstrapDialog = false },
            title = { Text("配置 DHT 引导节点") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nodesInput,
                        onValueChange = { nodesInput = it },
                        label = { Text("引导节点（逗号或换行分隔 host:port）") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (nodesInput.trim() != AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES) {
                        TextButton(
                            onClick = { nodesInput = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) {
                            Text("恢复默认节点", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateDhtBootstrapNodes(nodesInput)
                        showDhtBootstrapDialog = false
                    },
                    enabled = nodesInput.isNotBlank(),
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDhtBootstrapDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showTrackerListDialog) {
        var urlInput by remember(settings.trackerListUrl) { mutableStateOf(settings.trackerListUrl) }
        val urlValid = isValidHttpUrl(urlInput)
        AlertDialog(
            onDismissRequest = { showTrackerListDialog = false },
            title = { Text("配置 Tracker List 订阅") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("Tracker List URL") },
                        placeholder = { Text("https://cf.trackerslist.com/best.txt") },
                        singleLine = true,
                        isError = urlInput.isNotBlank() && !urlValid,
                        supportingText = if (urlInput.isNotBlank() && !urlValid) {
                            { Text("请输入以 http:// 或 https:// 开头的列表地址") }
                        } else {
                            null
                        },
                        trailingIcon = if (urlInput.isNotEmpty()) {
                            {
                                IconButton(onClick = { urlInput = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "清除")
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "快捷订阅预设",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TRACKER_LIST_PRESETS.forEach { (label, presetUrl) ->
                            FilterChip(
                                selected = urlInput.trim().equals(presetUrl, ignoreCase = true),
                                onClick = { urlInput = presetUrl },
                                shape = CircleShape,
                                label = { Text(label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    if (settings.syncedTrackers.isNotEmpty() || settings.trackerListUrl.isNotBlank()) {
                        TextButton(
                            onClick = {
                                viewModel.clearTrackerList()
                                showTrackerListDialog = false
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = "清空已同步订阅 (${settings.syncedTrackers.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.syncTrackerList(urlInput)
                        showTrackerListDialog = false
                    },
                    enabled = urlValid,
                ) {
                    Text("保存并同步", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showTrackerListDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showAddManualTrackerDialog) {
        var rawInput by remember { mutableStateOf("") }
        val parsed = remember(rawInput) { parseTrackerLines(rawInput) }
        val invalidLineExists = rawInput.isNotBlank() && parsed.isEmpty()
        AlertDialog(
            onDismissRequest = { showAddManualTrackerDialog = false },
            title = { Text("手动添加 Tracker") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = { rawInput = it },
                        label = { Text("Tracker 地址（每行一条）") },
                        placeholder = { Text("udp://tracker.opentrackr.org:1337/announce\nhttps://...") },
                        minLines = 3,
                        maxLines = 6,
                        isError = invalidLineExists,
                        supportingText = {
                            Text(
                                text = when {
                                    invalidLineExists -> "请填写有效的 udp://、http(s):// 或 ws(s):// 地址"
                                    parsed.isNotEmpty() -> "已识别 ${parsed.size} 条有效 Tracker"
                                    else -> "支持 udp://、http://、https://、ws://、wss://"
                                },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addManualTrackers(rawInput)
                        showAddManualTrackerDialog = false
                    },
                    enabled = parsed.isNotEmpty(),
                ) {
                    Text("添加", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddManualTrackerDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showBatchEditTrackersDialog) {
        var rawInput by remember(settings.customTrackers) {
            mutableStateOf(settings.customTrackers.joinToString("\n"))
        }
        val parsed = remember(rawInput) { parseTrackerLines(rawInput) }
        AlertDialog(
            onDismissRequest = { showBatchEditTrackersDialog = false },
            title = { Text("批量编辑手动 Tracker") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = { rawInput = it },
                        label = { Text("每行一条（清空即删除全部手动项）") },
                        minLines = 5,
                        maxLines = 10,
                        supportingText = {
                            Text("当前识别 ${parsed.size} 条有效 Tracker")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.replaceCustomTrackers(rawInput)
                        showBatchEditTrackersDialog = false
                    },
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchEditTrackersDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showMaxConnectionsDialog) {
        var input by remember(settings.maxConnections) {
            mutableStateOf(settings.maxConnections.toString())
        }
        val parsed = input.trim().toIntOrNull()
        val isValid = parsed != null && parsed in 50..2000
        val presets = listOf(200, 350, 500, 800, 1200)
        AlertDialog(
            onDismissRequest = { showMaxConnectionsDialog = false },
            title = { Text("全局最大连接数") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { ch -> input = ch.filter { it.isDigit() } },
                        label = { Text("Peer 连接数上限 (50 - 2000)") },
                        singleLine = true,
                        isError = input.isNotBlank() && !isValid,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = parsed == preset,
                                onClick = { input = preset.toString() },
                                shape = CircleShape,
                                label = {
                                    Text(
                                        text = if (preset == AppSettings.DEFAULT_MAX_CONNECTIONS) "$preset (推荐)" else "$preset",
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (parsed != null) {
                            viewModel.setMaxConnections(parsed)
                            showMaxConnectionsDialog = false
                        }
                    },
                    enabled = isValid,
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMaxConnectionsDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showSpeedLimitsDialog) {
        var dlInput by remember(settings.downloadLimitKbps) {
            mutableStateOf(settings.downloadLimitKbps.toString())
        }
        var ulInput by remember(settings.uploadLimitKbps) {
            mutableStateOf(settings.uploadLimitKbps.toString())
        }
        val dlKbps = dlInput.trim().toIntOrNull()
        val ulKbps = ulInput.trim().toIntOrNull()
        val valid = dlKbps != null && dlKbps >= 0 && ulKbps != null && ulKbps >= 0
        val dlPresets = listOf(0 to "不限速", 2048 to "2 MB/s", 5120 to "5 MB/s", 10240 to "10 MB/s")
        val ulPresets = listOf(0 to "不限速", 256 to "256 KB/s", 512 to "512 KB/s", 2048 to "2 MB/s")
        AlertDialog(
            onDismissRequest = { showSpeedLimitsDialog = false },
            title = { Text("速率限制 (KB/s)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("下载限速（0 表示不限速）", style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = dlInput,
                        onValueChange = { s -> dlInput = s.filter { it.isDigit() } },
                        label = { Text("下载上限 (KB/s)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        dlPresets.forEach { (kbps, label) ->
                            FilterChip(
                                selected = dlKbps == kbps,
                                onClick = { dlInput = kbps.toString() },
                                shape = CircleShape,
                                label = { Text(label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Text("上传限速（0 表示不限速）", style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = ulInput,
                        onValueChange = { s -> ulInput = s.filter { it.isDigit() } },
                        label = { Text("上传上限 (KB/s)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ulPresets.forEach { (kbps, label) ->
                            FilterChip(
                                selected = ulKbps == kbps,
                                onClick = { ulInput = kbps.toString() },
                                shape = CircleShape,
                                label = { Text(label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (dlKbps != null && ulKbps != null) {
                            viewModel.setSpeedLimits(dlKbps, ulKbps)
                            showSpeedLimitsDialog = false
                        }
                    },
                    enabled = valid,
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSpeedLimitsDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showIpv6ModeDialog) {
        val diag = uiState.networkDiagnostics
        AlertDialog(
            onDismissRequest = { showIpv6ModeDialog = false },
            title = { Text("IPv6 网络策略") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "当前网络探测：${diag.ipv6ProbeReason}" +
                            (diag.detectedGlobalIpv6?.let { "\n公网地址：$it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Ipv6Mode.entries.forEach { mode ->
                        val selected = settings.ipv6Mode == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    viewModel.setIpv6Mode(mode)
                                    showIpv6ModeDialog = false
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    viewModel.setIpv6Mode(mode)
                                    showIpv6ModeDialog = false
                                },
                            )
                            Column(modifier = Modifier.weight(1f).padding(top = 6.dp)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showIpv6ModeDialog = false }) {
                    Text("关闭", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showTorrentEngineDialog) {
        AlertDialog(
            onDismissRequest = { showTorrentEngineDialog = false },
            title = { Text("切换 BT 下载引擎") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TorrentEngineType.entries.forEach { engine ->
                        val selected = settings.torrentEngine == engine
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    viewModel.setTorrentEngine(engine)
                                    showTorrentEngineDialog = false
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    viewModel.setTorrentEngine(engine)
                                    showTorrentEngineDialog = false
                                },
                            )
                            Column(modifier = Modifier.weight(1f).padding(top = 6.dp)) {
                                Text(text = engine.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = engine.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTorrentEngineDialog = false }) {
                    Text("关闭", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showStreamingStrategyDialog) {
        AlertDialog(
            onDismissRequest = { showStreamingStrategyDialog = false },
            title = { Text("流媒体读取策略") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StreamingStrategy.entries.forEach { strategy ->
                        val selected = settings.streamingStrategy == strategy
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    viewModel.setStreamingStrategy(strategy)
                                    showStreamingStrategyDialog = false
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    viewModel.setStreamingStrategy(strategy)
                                    showStreamingStrategyDialog = false
                                },
                            )
                            Column(modifier = Modifier.weight(1f).padding(top = 6.dp)) {
                                Text(text = strategy.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = strategy.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showStreamingStrategyDialog = false }) {
                    Text("关闭", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showCloudSeedDialog) {
        var baseInput by remember(settings.cloudSeedBaseUrl) { mutableStateOf(settings.cloudSeedBaseUrl) }
        val trimmed = baseInput.trim()
        val valid = trimmed.isEmpty() ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        AlertDialog(
            onDismissRequest = { showCloudSeedDialog = false },
            title = { Text("云端 / WebSeed 根地址") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "配置自建 NAS、AList、WebDAV 或 HTTP 镜像根目录（支持 Range 请求）。播放未完整缓存片段时将优先通过 HTTP Range 秒级响应，并同步作为 BT WebSeed 加速。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = baseInput,
                        onValueChange = { baseInput = it },
                        label = { Text("根地址（http:// 或 https://）") },
                        placeholder = { Text("https://nas.example.com/bt/") },
                        singleLine = true,
                        isError = !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setCloudSeedBaseUrl(trimmed)
                        showCloudSeedDialog = false
                    },
                    enabled = valid,
                ) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (settings.cloudSeedBaseUrl.isNotBlank()) {
                        TextButton(
                            onClick = {
                                viewModel.setCloudSeedBaseUrl("")
                                showCloudSeedDialog = false
                            },
                        ) {
                            Text("清空", maxLines = 1, softWrap = false)
                        }
                    }
                    TextButton(onClick = { showCloudSeedDialog = false }) {
                        Text("取消", maxLines = 1, softWrap = false)
                    }
                }
            },
        )
    }
}

private fun formatRateLimitLabel(kbps: Int): String = when {
    kbps <= 0 -> "不限速"
    kbps >= 1024 && kbps % 1024 == 0 -> "${kbps / 1024} MB/s"
    kbps >= 1024 -> String.format(java.util.Locale.US, "%.1f MB/s", kbps / 1024f)
    else -> "$kbps KB/s"
}
