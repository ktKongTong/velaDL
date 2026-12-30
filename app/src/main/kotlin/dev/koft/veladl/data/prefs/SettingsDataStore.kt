package dev.koft.veladl.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.engine.EngineId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val Context.velaDataStore: DataStore<Preferences> by preferencesDataStore(name = "vela_settings")

class SettingsDataStore(
    private val context: Context,
    private val json: Json,
    private val pluginRegistry: PluginRegistry,
) {
    private object Keys {
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val storageMode = stringPreferencesKey("download_storage_mode")
        val torrentEngine = stringPreferencesKey("torrent_engine")
        val sequentialStreaming = booleanPreferencesKey("sequential_streaming")
        val webSeedEnabled = booleanPreferencesKey("web_seed_enabled")
        val cloudSeedBaseUrl = stringPreferencesKey("cloud_seed_base_url")
        val maxConcurrentDownloads = intPreferencesKey("max_concurrent_downloads")
        val maxConnections = intPreferencesKey("max_connections")
        val downloadLimitKbps = intPreferencesKey("download_limit_kbps")
        val uploadLimitKbps = intPreferencesKey("upload_limit_kbps")
        val cellularDownloadLimitMb = intPreferencesKey("cellular_download_limit_mb")
        val preferTcpSpeed = booleanPreferencesKey("prefer_tcp_speed")
        val enableUtp = booleanPreferencesKey("enable_utp")
        val forceEncryption = booleanPreferencesKey("force_encryption")
        val ipv6Mode = stringPreferencesKey("ipv6_mode")
        val useBuiltinPlayer = booleanPreferencesKey("use_builtin_player")
        val preferredPlayer = stringPreferencesKey("preferred_player")
        val searchHistoryJson = stringPreferencesKey("search_history_json")
        val searchSourceOrderJson = stringPreferencesKey("search_source_order_json")
        val selectedSearchSourceId = stringPreferencesKey("selected_search_source_id")
        val dhtEnabled = booleanPreferencesKey("dht_enabled")
        val dhtBootstrapNodes = stringPreferencesKey("dht_bootstrap_nodes")
        val trackerSubscriptionsJson = stringPreferencesKey("tracker_subscriptions_json")
        val trackerAutoSyncEnabled = booleanPreferencesKey("tracker_auto_sync_enabled")
        val trackerAutoSyncIntervalHours = intPreferencesKey("tracker_auto_sync_interval_hours")
        val customTrackersJson = stringPreferencesKey("custom_trackers_json")
        val searchProxyUrl = stringPreferencesKey("search_proxy_url")
        val metaTubeBaseUrl = stringPreferencesKey("metatube_base_url")
        val metaTubeToken = stringPreferencesKey("metatube_token")
        val bangumiBaseUrl = stringPreferencesKey("bangumi_base_url")
        val bangumiToken = stringPreferencesKey("bangumi_token")
        val imdbCinemetaBaseUrl = stringPreferencesKey("imdb_cinemeta_base_url")
        val tmdbBaseUrl = stringPreferencesKey("tmdb_base_url")
        val tmdbApiKey = stringPreferencesKey("tmdb_api_key")
        val openSubtitlesAuthMode = stringPreferencesKey("opensubtitles_auth_mode")
        val openSubtitlesApiKey = stringPreferencesKey("opensubtitles_api_key")
        val openSubtitlesUsername = stringPreferencesKey("opensubtitles_username")
        val openSubtitlesPassword = stringPreferencesKey("opensubtitles_password")
        val assrtApiToken = stringPreferencesKey("assrt_api_token")
        val autoCheckUpdate = booleanPreferencesKey("auto_check_update")
        val updateChannel = stringPreferencesKey("update_channel")
        val lastUpdateCheckAt = longPreferencesKey("last_update_check_at")
        val lastUpdateEtag = stringPreferencesKey("last_update_etag")
        val cachedLatestReleaseJson = stringPreferencesKey("cached_latest_release_json")
        val ignoredUpdateTag = stringPreferencesKey("ignored_update_tag")
        val webDavUrl = stringPreferencesKey("webdav_url")
        val webDavUsername = stringPreferencesKey("webdav_username")
        val webDavPassword = stringPreferencesKey("webdav_password")
        val webDavRemotePath = stringPreferencesKey("webdav_remote_path")
        val webDavRetainCount = intPreferencesKey("webdav_retain_count")
        val webDavLastBackupAt = longPreferencesKey("webdav_last_backup_at")
    }

    val webDavConfigFlow: Flow<dev.koft.veladl.data.backup.WebDavConfig> =
        kotlinx.coroutines.flow.flow {
            context.velaDataStore.data.collect { prefs ->
                emit(
                    dev.koft.veladl.data.backup.WebDavConfig(
                        url = prefs[Keys.webDavUrl] ?: "",
                        username = prefs[Keys.webDavUsername] ?: "",
                        password = prefs[Keys.webDavPassword] ?: "",
                        remotePath = prefs[Keys.webDavRemotePath]
                            ?.takeIf { it.isNotBlank() }
                            ?: dev.koft.veladl.data.backup.WebDavConfig.DEFAULT_REMOTE_PATH,
                        retainCount = (prefs[Keys.webDavRetainCount]
                            ?: dev.koft.veladl.data.backup.WebDavConfig.DEFAULT_RETAIN_COUNT)
                            .coerceIn(
                                dev.koft.veladl.data.backup.WebDavConfig.MIN_RETAIN_COUNT,
                                dev.koft.veladl.data.backup.WebDavConfig.MAX_RETAIN_COUNT,
                            ),
                        lastBackupAtMs = prefs[Keys.webDavLastBackupAt] ?: 0L,
                    ),
                )
            }
        }

    val settingsFlow: Flow<AppSettings> = combine(
        context.velaDataStore.data,
        pluginRegistry.pluginsFlow,
        pluginRegistry.overridesFlow,
    ) { prefs, _, overrides ->
        val history = prefs.decodeStringList(Keys.searchHistoryJson)
        val sourceOrder = prefs.decodeStringList(Keys.searchSourceOrderJson)
        val savedSelectedSourceId = prefs[Keys.selectedSearchSourceId].orEmpty()

        val sources = pluginRegistry.resolveSources(overrides, sourceOrder)

        val trackerSubscriptions = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
        val customTrackers = prefs.decodeStringList(Keys.customTrackersJson)

        val resolvedStorageMode = prefs[Keys.storageMode]
            ?.let { raw -> runCatching { DownloadStorageMode.valueOf(raw) }.getOrNull() }
            ?: DownloadStorageMode.PRIVATE

        AppSettings(
            storageMode = resolvedStorageMode,
            dynamicColorEnabled = prefs[Keys.dynamicColor] ?: true,
            torrentEngineId = prefs[Keys.torrentEngine]
                ?.let(EngineId::normalizeRaw)
                ?.takeIf { it.isNotEmpty() }
                ?: EngineId.LIBTORRENT_VALUE,
            sequentialStreaming = prefs[Keys.sequentialStreaming] ?: false,
            webSeedEnabled = prefs[Keys.webSeedEnabled] ?: true,
            cloudSeedBaseUrl = prefs[Keys.cloudSeedBaseUrl] ?: "",
            maxConcurrentDownloads = (prefs[Keys.maxConcurrentDownloads]
                ?: AppSettings.DEFAULT_MAX_CONCURRENT_DOWNLOADS)
                .coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, AppSettings.MAX_CONCURRENT_DOWNLOADS_LIMIT),
            maxConnections = (prefs[Keys.maxConnections] ?: AppSettings.DEFAULT_MAX_CONNECTIONS)
                .coerceIn(50, 2000),
            downloadLimitKbps = (prefs[Keys.downloadLimitKbps] ?: 0).coerceAtLeast(0),
            uploadLimitKbps = (prefs[Keys.uploadLimitKbps] ?: AppSettings.DEFAULT_UPLOAD_LIMIT_KBPS).coerceAtLeast(0),
            cellularDownloadLimitMb = (prefs[Keys.cellularDownloadLimitMb]
                ?: AppSettings.DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB).coerceAtLeast(0),
            preferTcpSpeed = prefs[Keys.preferTcpSpeed] ?: true,
            enableUtp = prefs[Keys.enableUtp] ?: false,
            forceEncryption = prefs[Keys.forceEncryption] ?: false,
            ipv6Mode = prefs[Keys.ipv6Mode]
                ?.let { raw -> runCatching { Ipv6Mode.valueOf(raw) }.getOrNull() }
                ?: Ipv6Mode.AUTO,
            useBuiltinPlayer = prefs[Keys.useBuiltinPlayer] ?: true,
            preferredPlayerPackage = prefs[Keys.preferredPlayer] ?: "",
            dhtEnabled = prefs[Keys.dhtEnabled] ?: true,
            dhtBootstrapNodes = prefs[Keys.dhtBootstrapNodes] ?: AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
            trackerSubscriptions = trackerSubscriptions,
            trackerAutoSyncEnabled = prefs[Keys.trackerAutoSyncEnabled] ?: true,
            trackerAutoSyncIntervalHours = (prefs[Keys.trackerAutoSyncIntervalHours]
                ?: AppSettings.DEFAULT_TRACKER_AUTO_SYNC_INTERVAL_HOURS)
                .coerceIn(
                    AppSettings.MIN_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
                    AppSettings.MAX_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
                ),
            customTrackers = customTrackers,
            searchProxyUrl = prefs[Keys.searchProxyUrl] ?: "",
            searchHistory = history,
            searchSourceOrder = sourceOrder,
            selectedSearchSourceId = savedSelectedSourceId,
            sources = sources,
            metaTubeBaseUrl = prefs[Keys.metaTubeBaseUrl] ?: "",
            metaTubeToken = prefs[Keys.metaTubeToken] ?: "",
            bangumiBaseUrl = prefs[Keys.bangumiBaseUrl]?.takeIf { it.isNotBlank() } ?: "https://api.bgm.tv",
            bangumiToken = prefs[Keys.bangumiToken] ?: "",
            imdbCinemetaBaseUrl = prefs[Keys.imdbCinemetaBaseUrl]?.takeIf { it.isNotBlank() } ?: "https://v3-cinemeta.strem.io",
            tmdbBaseUrl = prefs[Keys.tmdbBaseUrl]?.takeIf { it.isNotBlank() } ?: "https://api.themoviedb.org/3",
            tmdbApiKey = prefs[Keys.tmdbApiKey] ?: "",
            openSubtitlesAuthMode = prefs[Keys.openSubtitlesAuthMode] ?: "",
            openSubtitlesApiKey = prefs[Keys.openSubtitlesApiKey] ?: "",
            openSubtitlesUsername = prefs[Keys.openSubtitlesUsername] ?: "",
            openSubtitlesPassword = prefs[Keys.openSubtitlesPassword] ?: "",
            assrtApiToken = prefs[Keys.assrtApiToken] ?: "",
            autoCheckUpdate = prefs[Keys.autoCheckUpdate] ?: true,
            updateChannel = prefs[Keys.updateChannel]
                ?.let { raw -> runCatching { dev.koft.veladl.domain.model.UpdateChannel.valueOf(raw) }.getOrNull() }
                ?: dev.koft.veladl.domain.model.UpdateChannel.STABLE,
            lastUpdateCheckAtMs = prefs[Keys.lastUpdateCheckAt] ?: 0L,
            lastUpdateEtag = prefs[Keys.lastUpdateEtag] ?: "",
            cachedLatestReleaseJson = prefs[Keys.cachedLatestReleaseJson] ?: "",
            ignoredUpdateTag = prefs[Keys.ignoredUpdateTag] ?: "",
        )
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.dynamicColor] = enabled }
    }

    suspend fun setStorageMode(mode: DownloadStorageMode) {
        context.velaDataStore.edit { it[Keys.storageMode] = mode.name }
    }

    suspend fun setTorrentEngineId(engineId: String) {
        context.velaDataStore.edit { it[Keys.torrentEngine] = EngineId.normalizeRaw(engineId) }
    }

    suspend fun setSequentialStreaming(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.sequentialStreaming] = enabled }
    }

    suspend fun setWebSeedEnabled(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.webSeedEnabled] = enabled }
    }

    suspend fun setCloudSeedBaseUrl(url: String) {
        context.velaDataStore.edit { it[Keys.cloudSeedBaseUrl] = url.trim() }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, AppSettings.MAX_CONCURRENT_DOWNLOADS_LIMIT)
        context.velaDataStore.edit { it[Keys.maxConcurrentDownloads] = clamped }
    }

    suspend fun setMaxConnections(connections: Int) {
        val clamped = connections.coerceIn(50, 2000)
        context.velaDataStore.edit { it[Keys.maxConnections] = clamped }
    }

    suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.downloadLimitKbps] = downloadKbps.coerceAtLeast(0)
            prefs[Keys.uploadLimitKbps] = uploadKbps.coerceAtLeast(0)
        }
    }

    suspend fun setCellularDownloadLimitMb(limitMb: Int) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.cellularDownloadLimitMb] = limitMb.coerceAtLeast(0)
        }
    }

    suspend fun setPreferTcpSpeed(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.preferTcpSpeed] = enabled }
    }

    suspend fun setEnableUtp(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.enableUtp] = enabled }
    }

    suspend fun setForceEncryption(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.forceEncryption] = enabled }
    }

    suspend fun setIpv6Mode(mode: Ipv6Mode) {
        context.velaDataStore.edit { it[Keys.ipv6Mode] = mode.name }
    }

    suspend fun resetDownloadParameters() {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.maxConcurrentDownloads] = AppSettings.DEFAULT_MAX_CONCURRENT_DOWNLOADS
            prefs[Keys.maxConnections] = AppSettings.DEFAULT_MAX_CONNECTIONS
            prefs[Keys.downloadLimitKbps] = 0
            prefs[Keys.uploadLimitKbps] = AppSettings.DEFAULT_UPLOAD_LIMIT_KBPS
            prefs[Keys.cellularDownloadLimitMb] = AppSettings.DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB
            prefs[Keys.sequentialStreaming] = false
            prefs[Keys.webSeedEnabled] = true
            prefs[Keys.preferTcpSpeed] = true
            prefs[Keys.enableUtp] = false
            prefs[Keys.forceEncryption] = false
            prefs[Keys.ipv6Mode] = Ipv6Mode.AUTO.name
        }
    }

    suspend fun setUseBuiltinPlayer(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.useBuiltinPlayer] = enabled }
    }

    suspend fun setPreferredPlayerPackage(packageName: String) {
        context.velaDataStore.edit { it[Keys.preferredPlayer] = packageName }
    }

    suspend fun setOpenSubtitlesConfig(
        authMode: String,
        apiKey: String,
        username: String,
        password: String,
    ) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.openSubtitlesAuthMode] = authMode.trim()
            prefs[Keys.openSubtitlesApiKey] = apiKey.trim()
            prefs[Keys.openSubtitlesUsername] = username.trim()
            prefs[Keys.openSubtitlesPassword] = password
        }
    }

    suspend fun setAssrtApiToken(token: String) {
        context.velaDataStore.edit { it[Keys.assrtApiToken] = token.trim() }
    }

    suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        context.velaDataStore.edit { prefs ->
            val current = prefs.decodeStringList(Keys.searchHistoryJson)
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) })
                .take(15)
            prefs[Keys.searchHistoryJson] = json.encodeToString(updated)
        }
    }

    suspend fun removeSearchHistory(query: String) {
        context.velaDataStore.edit { prefs ->
            val current = prefs.decodeStringList(Keys.searchHistoryJson)
            val updated = current.filterNot { it.equals(query, ignoreCase = true) }
            prefs[Keys.searchHistoryJson] = json.encodeToString(updated)
        }
    }

    suspend fun clearSearchHistory() {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.searchHistoryJson] = "[]"
        }
    }

    suspend fun setSearchSourceOrder(order: List<String>) {
        val cleaned = order.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        context.velaDataStore.edit { prefs ->
            prefs[Keys.searchSourceOrderJson] = json.encodeToString(cleaned)
        }
    }

    suspend fun setSelectedSearchSourceId(sourceId: String) {
        context.velaDataStore.edit { prefs ->
            val trimmed = sourceId.trim()
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.selectedSearchSourceId)
            } else {
                prefs[Keys.selectedSearchSourceId] = trimmed
            }
        }
    }

    suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) {
        pluginRegistry.updatePluginOverride(pluginId, override)
    }

    suspend fun setScraperProviderConfig(
        provider: ScraperProviderKey,
        baseUrl: String = "",
        token: String = "",
    ) {
        context.velaDataStore.edit { prefs ->
            when (provider) {
                ScraperProviderKey.METATUBE -> {
                    prefs[Keys.metaTubeBaseUrl] = normalizeScraperBaseUrl(baseUrl)
                    prefs[Keys.metaTubeToken] = token.trim()
                }
                ScraperProviderKey.BANGUMI -> {
                    prefs[Keys.bangumiBaseUrl] = normalizeScraperBaseUrl(baseUrl).ifBlank { "https://api.bgm.tv" }
                    prefs[Keys.bangumiToken] = token.trim()
                }
                ScraperProviderKey.IMDB -> {
                    prefs[Keys.imdbCinemetaBaseUrl] = normalizeScraperBaseUrl(baseUrl).ifBlank { "https://v3-cinemeta.strem.io" }
                }
                ScraperProviderKey.TMDB -> {
                    prefs[Keys.tmdbBaseUrl] = normalizeScraperBaseUrl(baseUrl).ifBlank { "https://api.themoviedb.org/3" }
                    prefs[Keys.tmdbApiKey] = token.trim()
                }
            }
        }
    }

    suspend fun setDhtEnabled(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.dhtEnabled] = enabled }
    }

    suspend fun setDhtBootstrapNodes(nodes: String) {
        context.velaDataStore.edit { it[Keys.dhtBootstrapNodes] = nodes.trim() }
    }

    suspend fun setSearchProxyUrl(url: String) {
        context.velaDataStore.edit { it[Keys.searchProxyUrl] = url.trim() }
    }

    suspend fun setAutoCheckUpdate(enabled: Boolean) {
        context.velaDataStore.edit { it[Keys.autoCheckUpdate] = enabled }
    }

    suspend fun setUpdateChannel(channel: dev.koft.veladl.domain.model.UpdateChannel) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.updateChannel] = channel.name
            prefs[Keys.lastUpdateCheckAt] = 0L
            prefs[Keys.lastUpdateEtag] = ""
            prefs[Keys.cachedLatestReleaseJson] = ""
        }
    }

    suspend fun saveUpdateCheckCache(
        checkedAtMs: Long,
        etag: String,
        cachedReleaseJson: String,
    ) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.lastUpdateCheckAt] = checkedAtMs
            prefs[Keys.lastUpdateEtag] = etag
            prefs[Keys.cachedLatestReleaseJson] = cachedReleaseJson
        }
    }

    suspend fun setIgnoredUpdateTag(tag: String) {
        context.velaDataStore.edit { it[Keys.ignoredUpdateTag] = tag.trim() }
    }

    suspend fun saveWebDavConfig(config: dev.koft.veladl.data.backup.WebDavConfig) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.webDavUrl] = config.url.trim().trimEnd('/')
            prefs[Keys.webDavUsername] = config.username.trim()
            prefs[Keys.webDavPassword] = config.password
            prefs[Keys.webDavRemotePath] = config.remotePath.trim()
                .ifBlank { dev.koft.veladl.data.backup.WebDavConfig.DEFAULT_REMOTE_PATH }
            prefs[Keys.webDavRetainCount] = config.retainCount.coerceIn(
                dev.koft.veladl.data.backup.WebDavConfig.MIN_RETAIN_COUNT,
                dev.koft.veladl.data.backup.WebDavConfig.MAX_RETAIN_COUNT,
            )
        }
    }

    suspend fun setWebDavLastBackupAt(timestampMs: Long) {
        context.velaDataStore.edit { it[Keys.webDavLastBackupAt] = timestampMs }
    }

    suspend fun restoreSettings(backup: dev.koft.veladl.data.backup.BackupSettings) {
        context.velaDataStore.edit { prefs ->
            runCatching { DownloadStorageMode.valueOf(backup.storageMode) }
                .getOrNull()?.let { prefs[Keys.storageMode] = it.name }
            prefs[Keys.dynamicColor] = backup.dynamicColorEnabled
            prefs[Keys.useBuiltinPlayer] = backup.useBuiltinPlayer
            prefs[Keys.preferredPlayer] = backup.preferredPlayerPackage
            EngineId.normalizeRaw(backup.torrentEngineId)
                .takeIf { it.isNotEmpty() }
                ?.let { prefs[Keys.torrentEngine] = it }
            prefs[Keys.sequentialStreaming] = backup.sequentialStreaming
            prefs[Keys.webSeedEnabled] = backup.webSeedEnabled
            prefs[Keys.cloudSeedBaseUrl] = backup.cloudSeedBaseUrl.trim()
            prefs[Keys.maxConcurrentDownloads] = backup.maxConcurrentDownloads.coerceIn(
                AppSettings.MIN_CONCURRENT_DOWNLOADS,
                AppSettings.MAX_CONCURRENT_DOWNLOADS_LIMIT,
            )
            prefs[Keys.maxConnections] = backup.maxConnections.coerceIn(50, 2000)
            prefs[Keys.downloadLimitKbps] = backup.downloadLimitKbps.coerceAtLeast(0)
            prefs[Keys.uploadLimitKbps] = backup.uploadLimitKbps.coerceAtLeast(0)
            prefs[Keys.cellularDownloadLimitMb] = backup.cellularDownloadLimitMb.coerceAtLeast(0)
            prefs[Keys.preferTcpSpeed] = backup.preferTcpSpeed
            prefs[Keys.enableUtp] = backup.enableUtp
            prefs[Keys.forceEncryption] = backup.forceEncryption
            runCatching { Ipv6Mode.valueOf(backup.ipv6Mode) }
                .getOrNull()?.let { prefs[Keys.ipv6Mode] = it.name }
            prefs[Keys.dhtEnabled] = backup.dhtEnabled
            prefs[Keys.dhtBootstrapNodes] = backup.dhtBootstrapNodes.trim()
            prefs[Keys.trackerSubscriptionsJson] = json.encodeToString(backup.trackerSubscriptions)
            prefs[Keys.customTrackersJson] = json.encodeToString(backup.customTrackers)
            prefs[Keys.searchProxyUrl] = backup.searchProxyUrl.trim()
            prefs[Keys.metaTubeBaseUrl] = normalizeScraperBaseUrl(backup.metaTubeBaseUrl)
            prefs[Keys.metaTubeToken] = backup.metaTubeToken.trim()
            prefs[Keys.bangumiBaseUrl] = normalizeScraperBaseUrl(backup.bangumiBaseUrl)
                .ifBlank { "https://api.bgm.tv" }
            prefs[Keys.bangumiToken] = backup.bangumiToken.trim()
            prefs[Keys.imdbCinemetaBaseUrl] = normalizeScraperBaseUrl(backup.imdbCinemetaBaseUrl)
                .ifBlank { "https://v3-cinemeta.strem.io" }
            prefs[Keys.tmdbBaseUrl] = normalizeScraperBaseUrl(backup.tmdbBaseUrl)
                .ifBlank { "https://api.themoviedb.org/3" }
            prefs[Keys.tmdbApiKey] = backup.tmdbApiKey.trim()
            prefs[Keys.autoCheckUpdate] = backup.autoCheckUpdate
            runCatching { dev.koft.veladl.domain.model.UpdateChannel.valueOf(backup.updateChannel) }
                .getOrNull()?.let { prefs[Keys.updateChannel] = it.name }
        }
    }

    suspend fun updateDhtBootstrapNodes(transform: (String) -> String) {
        context.velaDataStore.edit { prefs ->
            val current = prefs[Keys.dhtBootstrapNodes] ?: AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES
            prefs[Keys.dhtBootstrapNodes] = transform(current).trim()
        }
    }

    private fun Preferences.decodeStringList(key: Preferences.Key<String>): List<String> =
        this[key]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }.orEmpty()

    private fun decodeSubscriptions(raw: String?): List<TrackerSubscription> =
        raw?.let {
            runCatching { json.decodeFromString<List<TrackerSubscription>>(it) }.getOrNull()
        } ?: TrackerSubscription.defaultList()

    @OptIn(ExperimentalUuidApi::class)
    suspend fun addTrackerSubscription(url: String, label: String): TrackerSubscription? {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) return null
        var result: TrackerSubscription? = null
        context.velaDataStore.edit { prefs ->
            val current = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
            val existing = current.firstOrNull { it.url.equals(cleaned, ignoreCase = true) }
            if (existing != null) {
                result = existing
            } else {
                val created = TrackerSubscription(
                    id = "sub_${Uuid.random().toHexDashString().take(8)}",
                    url = cleaned,
                    label = label.trim(),
                )
                prefs[Keys.trackerSubscriptionsJson] = json.encodeToString(current + created)
                result = created
            }
        }
        return result
    }

    suspend fun setTrackerAutoSyncConfig(enabled: Boolean, intervalHours: Int) {
        val clamped = intervalHours.coerceIn(
            AppSettings.MIN_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
            AppSettings.MAX_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
        )
        context.velaDataStore.edit { prefs ->
            prefs[Keys.trackerAutoSyncEnabled] = enabled
            prefs[Keys.trackerAutoSyncIntervalHours] = clamped
        }
    }

    suspend fun removeTrackerSubscription(id: String) {
        context.velaDataStore.edit { prefs ->
            val current = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
            prefs[Keys.trackerSubscriptionsJson] = json.encodeToString(current.filterNot { it.id == id })
        }
    }

    suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) {
        context.velaDataStore.edit { prefs ->
            val current = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
            val next = current.map { sub ->
                if (sub.id == id) sub.copy(trackers = trackers, lastSyncedAtMs = syncedAtMs) else sub
            }
            prefs[Keys.trackerSubscriptionsJson] = json.encodeToString(next)
        }
    }

    suspend fun saveCustomTrackers(trackers: List<String>) {
        context.velaDataStore.edit { prefs ->
            prefs[Keys.customTrackersJson] = json.encodeToString(trackers)
        }
    }

    suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) {
        context.velaDataStore.edit { prefs ->
            val current = prefs.decodeStringList(Keys.customTrackersJson)
            prefs[Keys.customTrackersJson] = json.encodeToString(transform(current))
        }
    }
}

fun normalizeScraperBaseUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return ""
    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
    return withScheme.trimEnd('/')
}
