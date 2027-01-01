package dev.koft.veladl.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginIndexEntry
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.EnginePluginVersionEntry
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.plugin.PluginIndexDocument
import dev.koft.veladl.data.plugin.PluginIndexEntry
import dev.koft.veladl.data.plugin.PluginVersionEntry
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.PluginProbeResult
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.data.remote.AppProxyConfig
import dev.koft.veladl.data.remote.DynamicAppProxySelector
import dev.koft.veladl.data.remote.TrackerListClient
import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.UpdateCheckResult
import dev.koft.veladl.data.remote.metadata.MetaTubeApiClient
import dev.koft.veladl.data.remote.metadata.TmdbMetadataClient
import dev.koft.veladl.data.remote.metadata.BangumiApiClient
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.model.parseTrackerLines
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.download.DownloadTaskController
import dev.koft.veladl.player.AssrtSubtitleClient
import dev.koft.veladl.player.InstalledVideoPlayer
import dev.koft.veladl.player.OpenSubtitlesAuthMode
import dev.koft.veladl.player.OpenSubtitlesClient
import dev.koft.veladl.player.OpenSubtitlesConfig
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.engine.EngineDiagnostics
import dev.koft.veladl.engine.EngineNetworkConfig
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.ui.platform.BackupPort
import dev.koft.veladl.ui.platform.PlatformServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface SourceProbeState {
    data class Ok(val latencyMs: Long, val hitCount: Int) : SourceProbeState
    data class Failed(val message: String) : SourceProbeState
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(
        maxConcurrentDownloads = AppSettings.DEFAULT_MAX_CONCURRENT_DOWNLOADS,
        maxConnections = AppSettings.DEFAULT_MAX_CONNECTIONS,
        uploadLimitKbps = AppSettings.DEFAULT_UPLOAD_LIMIT_KBPS,
    ),
    val isSyncingTrackerList: Boolean = false,
    val trackerSyncMessage: String? = null,
    val dhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val networkDiagnostics: EngineDiagnostics = EngineDiagnostics(),
)

class SettingsViewModel(
    private val platformServices: PlatformServices,
    private val settingsRepository: SettingsRepository,
    val pluginManager: PluginManager,
    private val metaTubeClient: MetaTubeApiClient,
    private val bangumiClient: BangumiApiClient,
    private val imdbClient: dev.koft.veladl.data.remote.metadata.ImdbMetadataClient,
    private val tmdbClient: TmdbMetadataClient,
    private val trackerListClient: TrackerListClient,
    private val engineRegistry: EngineRegistry,
    private val downloadTaskManager: DownloadTaskController,
    private val proxySelector: DynamicAppProxySelector,
    private val pluginIndexClient: PluginIndexClient,
    private val openSubtitlesClient: OpenSubtitlesClient,
    private val assrtSubtitleClient: AssrtSubtitleClient,
) : ViewModel() {
    val networkState: StateFlow<NetworkSnapshot> = platformServices.networkState
    val isCheckingUpdate: StateFlow<Boolean> = platformServices.appUpdatePort.isChecking
    val availableUpdate: StateFlow<AppReleaseInfo?> = platformServices.appUpdatePort.availableUpdate
    val pendingUpdatePrompt: StateFlow<AppReleaseInfo?> = platformServices.appUpdatePort.pendingAutoPrompt
    val updateInstallState: StateFlow<AppUpdateInstallState> = platformServices.appUpdatePort.installState
    val backupPort: BackupPort get() = platformServices.backupPort
    val webDavConfigFlow = platformServices.backupPort.webDavConfigFlow

    suspend fun listInstalledVideoPlayers(): List<InstalledVideoPlayer> =
        platformServices.listInstalledVideoPlayers()

    suspend fun fetchPluginIndex(indexUrl: String): Result<PluginIndexDocument> =
        pluginIndexClient.fetchIndex(indexUrl)

    suspend fun installPluginFromIndex(entry: PluginIndexEntry): Result<String> =
        pluginIndexClient.installFromEntry(entry)

    val manifestsById: Map<String, PluginManifest>
        get() = pluginManager.manifestsById()
    val userPluginIds: StateFlow<Set<String>> = pluginManager.userPluginIdsFlow
    val enginePluginHostTarget: EngineHostTarget = platformServices.enginePluginPort.hostTarget
    val enginePlugins: StateFlow<List<InstalledEnginePlugin>> = platformServices.enginePluginPort.pluginsFlow
    val enginePluginRestartRequired: StateFlow<Boolean> = platformServices.enginePluginPort.restartRequiredFlow

    suspend fun fetchEnginePluginIndex(indexUrl: String): Result<EnginePluginIndexDocument> =
        platformServices.enginePluginPort.fetchIndex(indexUrl)

    suspend fun installEnginePluginFromIndex(
        entry: EnginePluginIndexEntry,
        versionEntry: EnginePluginVersionEntry? = null,
    ): Result<EnginePluginInstallResult> =
        platformServices.enginePluginPort.installFromIndexEntry(entry, versionEntry)

    suspend fun installEnginePluginFromUrl(url: String): Result<EnginePluginInstallResult> =
        platformServices.enginePluginPort.installFromUrl(url)

    suspend fun installEnginePluginFromBytes(bytes: ByteArray, fileName: String): Result<EnginePluginInstallResult> =
        platformServices.enginePluginPort.installFromBytes(bytes, fileName)

    fun removeEnginePlugin(pluginId: String) {
        viewModelScope.launch {
            platformServices.enginePluginPort.scheduleRemoval(pluginId)
        }
    }

    fun restartApp() {
        platformServices.enginePluginPort.restartApp()
    }
    private val isSyncingTrackerListFlow = MutableStateFlow(false)
    private val trackerSyncMessageFlow = MutableStateFlow<String?>(null)
    // Default placeholder avoids synchronous ConnectivityManager Binder IPC during ViewModel construction;
    // real diagnostics are refreshed asynchronously in refreshDhtStatus().
    private val networkDiagFlow = MutableStateFlow(EngineDiagnostics())
    private var trackerSyncJob: Job? = null

    private val networkMetaFlow = combine(
        isSyncingTrackerListFlow,
        trackerSyncMessageFlow,
        networkDiagFlow,
    ) { syncing, message, diag ->
        Triple(syncing, message, diag)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        networkMetaFlow,
    ) { settings, (syncing, syncMessage, diag) ->
        SettingsUiState(
            settings = settings,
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
        viewModelScope.launch {
            networkDiagFlow.value = withContext(Dispatchers.IO) {
                engineRegistry.activeDiagnostics()
            }
        }
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoCheckUpdate(enabled) }
    }

    fun setUpdateChannel(channel: dev.koft.veladl.domain.model.UpdateChannel) {
        platformServices.appUpdatePort.onChannelChanged()
        viewModelScope.launch { settingsRepository.setUpdateChannel(channel) }
    }

    fun checkForUpdateManually(onResult: (UpdateCheckResult) -> Unit) {
        viewModelScope.launch {
            val result = platformServices.appUpdatePort.checkManually()
            onResult(result)
        }
    }

    fun dismissUpdatePrompt() {
        platformServices.appUpdatePort.dismissAutoPrompt()
    }

    fun ignoreUpdate(tagName: String) {
        viewModelScope.launch { platformServices.appUpdatePort.ignoreUpdate(tagName) }
    }

    fun downloadAndInstallUpdate(release: AppReleaseInfo) {
        viewModelScope.launch { platformServices.appUpdatePort.downloadAndInstall(release) }
    }

    fun launchPendingApkInstall(apkFile: java.io.File) {
        platformServices.appUpdatePort.launchInstaller(apkFile)
    }

    fun openInstallPermissionSettings() {
        platformServices.appUpdatePort.openInstallPermissionSettings()
    }

    fun resetUpdateInstallState() {
        platformServices.appUpdatePort.resetInstallState()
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
        pushEngineConfig(extraTrackers = latest.effectiveTrackers)
    }

    fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(
            AppSettings.MIN_CONCURRENT_DOWNLOADS,
            AppSettings.MAX_CONCURRENT_DOWNLOADS_LIMIT,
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
            platformServices.onCellularLimitChanged(clamped)
        }
    }

    fun setSequentialStreaming(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSequentialStreaming(enabled)
            engineRegistry.setSequentialActiveAll(enabled)
        }
    }

    fun setUseBuiltinPlayer(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setUseBuiltinPlayer(enabled)
        }
    }

    fun setPreferredPlayerPackage(packageName: String) {
        viewModelScope.launch {
            settingsRepository.setPreferredPlayerPackage(packageName)
        }
    }

    fun setOpenSubtitlesConfig(
        authMode: String,
        apiKey: String,
        username: String,
        password: String,
    ) {
        viewModelScope.launch {
            settingsRepository.setOpenSubtitlesConfig(authMode, apiKey, username, password)
        }
    }

    suspend fun testOpenSubtitlesConfig(
        authMode: String,
        apiKey: String,
        username: String,
        password: String,
    ): Result<String> = openSubtitlesClient.verifyConfig(
        OpenSubtitlesConfig(
            authMode = OpenSubtitlesAuthMode.resolve(authMode, username, password),
            apiKey = apiKey,
            username = username,
            password = password,
        ),
    )

    fun setAssrtApiToken(token: String) {
        viewModelScope.launch {
            settingsRepository.setAssrtApiToken(token)
        }
    }

    suspend fun testAssrtApiToken(token: String): Result<String> =
        assrtSubtitleClient.verifyToken(token)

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
            settingsRepository.setMaxConnections(AppSettings.DEFAULT_MAX_CONNECTIONS)
            settingsRepository.setIpv6Mode(Ipv6Mode.AUTO)
            settingsRepository.setPreferTcpSpeed(true)
            settingsRepository.setEnableUtp(false)
            settingsRepository.setForceEncryption(false)
            settingsRepository.setDhtEnabled(true)
            settingsRepository.setDhtBootstrapNodes(AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES)
            pushEngineConfig(
                dhtEnabled = true,
                dhtBootstrapNodes = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
                maxConnections = AppSettings.DEFAULT_MAX_CONNECTIONS,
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
        val cleaned = dev.koft.veladl.data.prefs.splitDhtNodes(nodes).joinToString(",")
        viewModelScope.launch {
            settingsRepository.setDhtBootstrapNodes(cleaned)
            pushEngineConfig(dhtBootstrapNodes = cleaned)
        }
    }

    fun addDhtBootstrapNodes(rawInput: String) {
        val additions = dev.koft.veladl.data.prefs.splitDhtNodes(rawInput)
        if (additions.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.updateDhtBootstrapNodes { current ->
                dev.koft.veladl.data.prefs.mergeDhtNodes(current, rawInput)
            }
            pushEngineConfig()
        }
    }

    fun removeDhtBootstrapNode(node: String) {
        viewModelScope.launch {
            settingsRepository.updateDhtBootstrapNodes { current ->
                dev.koft.veladl.data.prefs.removeDhtNode(current, node)
            }
            pushEngineConfig()
        }
    }

    fun consumeTrackerSyncMessage() {
        trackerSyncMessageFlow.value = null
    }

    fun addTrackerSubscription(url: String, label: String) {
        viewModelScope.launch {
            val added = settingsRepository.addTrackerSubscription(url, label) ?: return@launch
            syncSingleSubscription(added)
        }
    }

    fun syncAllSubscriptions() {
        trackerSyncJob?.cancel()
        trackerSyncJob = viewModelScope.launch {
            val subs = settingsRepository.settings.first().trackerSubscriptions
            if (subs.isEmpty()) {
                trackerSyncMessageFlow.value = "请先添加订阅地址"
                return@launch
            }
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
                        settingsRepository.updateTrackerSubscription(
                            id = sub.id,
                            trackers = parsed,
                            syncedAtMs = System.currentTimeMillis(),
                        )
                        okCount += 1
                    } else {
                        failCount += 1
                    }
                }
                val latest = settingsRepository.settings.first()
                val syncedCount = latest.trackerSubscriptions.flatMap { it.trackers }.distinct().size
                pushMergedTrackers()
                trackerSyncMessageFlow.value = when {
                    failCount == 0 -> "已同步 $syncedCount 条 Tracker"
                    okCount == 0 -> "订阅同步失败"
                    else -> "已同步 $syncedCount 条（$failCount 个失败）"
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                isSyncingTrackerListFlow.value = false
            }
        }
    }

    fun syncSingleSubscription(sub: TrackerSubscription) {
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
                settingsRepository.updateTrackerSubscription(
                    id = sub.id,
                    trackers = parsed,
                    syncedAtMs = System.currentTimeMillis(),
                )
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

    fun removeSubscriptionAndApply(id: String) {
        viewModelScope.launch {
            settingsRepository.removeTrackerSubscription(id)
            pushMergedTrackers()
        }
    }

    fun setTrackerAutoSyncConfig(enabled: Boolean, intervalHours: Int) {
        viewModelScope.launch {
            settingsRepository.setTrackerAutoSyncConfig(enabled, intervalHours)
        }
    }

    fun addManualTrackers(rawInput: String) {
        val parsed = parseTrackerLines(rawInput)
        if (parsed.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.updateCustomTrackers { current ->
                dev.koft.veladl.data.prefs.mergeCustomTrackers(current, parsed)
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
                dev.koft.veladl.data.prefs.removeCustomTrackers(current, setOf(url))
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
                config = current.config.filter { (k, v) -> manifest?.defaultConfig()?.get(k) != v },
            )
            settingsRepository.updatePluginSourceOverride(sourceId, override)
        }
    }

    fun saveSourceOrder(order: List<String>) {
        viewModelScope.launch {
            val cleaned = order.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val currentIds = settingsRepository.settings.first().sources.map { it.id }
            if (cleaned.isNotEmpty() && cleaned != currentIds) {
                settingsRepository.setSearchSourceOrder(cleaned)
            }
        }
    }

    fun updateSourceConfig(sourceId: String, config: Map<String, String>) {
        val manifest = manifestsById[sourceId] ?: return
        val trimmedConfig = config.mapValues { it.value.trim() }
        val defaults = manifest.defaultConfig()
        val diffConfig = trimmedConfig.filter { (k, v) -> defaults[k] != v }
        viewModelScope.launch {
            val current = settingsRepository.settings.first().sources.firstOrNull { it.id == sourceId }
            val wasConfigured = current?.let { manifest.isConfigured(it.config) } ?: false
            val isNowConfigured = manifest.isConfigured(trimmedConfig)
            val nextEnabled = isNowConfigured && if (!wasConfigured) {
                true
            } else {
                current?.enabled ?: manifest.defaultEnabled
            }
            val override = PluginSourceOverride(
                enabled = nextEnabled,
                config = diffConfig,
            )
            settingsRepository.updatePluginSourceOverride(sourceId, override)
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

    suspend fun probeMirror(source: SearchSource): SourceProbeState =
        when (val res = pluginManager.probe(source)) {
            is PluginProbeResult.Ok -> SourceProbeState.Ok(res.latencyMs, res.hitCount)
            is PluginProbeResult.Failed -> SourceProbeState.Failed(res.message)
        }

    suspend fun installPluginFromBytes(bytes: ByteArray): Result<String> = runCatching {
        val res = pluginManager.installFromBytes(bytes)
        if (res.replacedExisting) "${res.name}（已更新）" else res.name
    }

    suspend fun installPluginFromUrl(url: String): Result<String> =
        pluginManager.installFromUrl(url).map { res ->
            if (res.replacedExisting) "${res.name}（已更新）" else res.name
        }

    fun removePlugin(pluginId: String) {
        viewModelScope.launch {
            pluginManager.removePlugin(pluginId)
        }
    }

}

internal fun isValidHttpUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    return (trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)) &&
        trimmed.length > 8
}
