package dev.koft.veladl.desktop.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.model.UpdateChannel
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.engine.EngineId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath
import java.io.File
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class DesktopUiPreferences(
    val themePresetId: String = "ocean",
    val darkModeId: String = "system",
    val liquidGlassEnabled: Boolean = true,
    val downloadDirPath: String = "",
)

/**
 * Desktop-native DataStore (`PreferenceDataStoreFactory.createWithPath`) implementing
 * the shared [SettingsRepository] contract with zero Android dependencies.
 */
class DesktopSettingsStore(
    storageFile: File,
    private val defaultDownloadDir: File,
    private val json: Json,
    private val pluginRegistry: PluginRegistry,
) : SettingsRepository {
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(
        produceFile = {
            storageFile.parentFile?.mkdirs()
            storageFile.toOkioPath()
        },
    )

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
        val themePresetId = stringPreferencesKey("desktop_theme_preset")
        val darkModeId = stringPreferencesKey("desktop_dark_mode")
        val liquidGlassEnabled = booleanPreferencesKey("desktop_liquid_glass")
        val downloadDir = stringPreferencesKey("desktop_download_dir")
    }

    @Volatile
    private var cachedDownloadDirPath: String = defaultDownloadDir.absolutePath

    val desktopUiPrefs: Flow<DesktopUiPreferences> = dataStore.data.map { prefs ->
        val dirPath = prefs[Keys.downloadDir]?.takeIf { it.isNotBlank() }
            ?: defaultDownloadDir.absolutePath
        cachedDownloadDirPath = dirPath
        DesktopUiPreferences(
            themePresetId = prefs[Keys.themePresetId] ?: "ocean",
            darkModeId = prefs[Keys.darkModeId] ?: "system",
            liquidGlassEnabled = prefs[Keys.liquidGlassEnabled] ?: true,
            downloadDirPath = dirPath,
        )
    }.flowOn(Dispatchers.IO)

    fun currentDownloadDir(): File = File(cachedDownloadDirPath.ifBlank { defaultDownloadDir.absolutePath })

    override val settings: Flow<AppSettings> = combine(
        dataStore.data,
        pluginRegistry.pluginsFlow,
        pluginRegistry.overridesFlow,
    ) { prefs, _, overrides ->
        val history = prefs.decodeStringList(Keys.searchHistoryJson)
        val sourceOrder = prefs.decodeStringList(Keys.searchSourceOrderJson)
        val sources = pluginRegistry.resolveSources(overrides, sourceOrder)
        val trackerSubscriptions = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
        val customTrackers = prefs.decodeStringList(Keys.customTrackersJson)
        val resolvedStorageMode = prefs[Keys.storageMode]
            ?.let { raw -> runCatching { DownloadStorageMode.valueOf(raw) }.getOrNull() }
            ?: DownloadStorageMode.PUBLIC_DOWNLOAD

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
            useBuiltinPlayer = prefs[Keys.useBuiltinPlayer] ?: false,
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
            selectedSearchSourceId = prefs[Keys.selectedSearchSourceId].orEmpty(),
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
                ?.let { raw -> runCatching { UpdateChannel.valueOf(raw) }.getOrNull() }
                ?: UpdateChannel.STABLE,
            lastUpdateCheckAtMs = prefs[Keys.lastUpdateCheckAt] ?: 0L,
            lastUpdateEtag = prefs[Keys.lastUpdateEtag] ?: "",
            cachedLatestReleaseJson = prefs[Keys.cachedLatestReleaseJson] ?: "",
            ignoredUpdateTag = prefs[Keys.ignoredUpdateTag] ?: "",
        )
    }.flowOn(Dispatchers.Default)

    suspend fun setThemePresetId(id: String) {
        dataStore.edit { it[Keys.themePresetId] = id }
    }

    suspend fun setDarkModeId(id: String) {
        dataStore.edit { it[Keys.darkModeId] = id }
    }

    suspend fun setLiquidGlassEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.liquidGlassEnabled] = enabled }
    }

    suspend fun setDownloadDir(dir: File) {
        cachedDownloadDirPath = dir.absolutePath
        dataStore.edit { it[Keys.downloadDir] = dir.absolutePath }
    }

    override suspend fun setDynamicColorEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.dynamicColor] = enabled }
    }

    override suspend fun setStorageMode(mode: DownloadStorageMode) {
        dataStore.edit { it[Keys.storageMode] = mode.name }
    }

    override suspend fun setTorrentEngineId(engineId: String) {
        dataStore.edit { it[Keys.torrentEngine] = EngineId.normalizeRaw(engineId) }
    }

    override suspend fun setSequentialStreaming(enabled: Boolean) {
        dataStore.edit { it[Keys.sequentialStreaming] = enabled }
    }

    override suspend fun setWebSeedEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.webSeedEnabled] = enabled }
    }

    override suspend fun setCloudSeedBaseUrl(url: String) {
        dataStore.edit { it[Keys.cloudSeedBaseUrl] = url.trim() }
    }

    override suspend fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, AppSettings.MAX_CONCURRENT_DOWNLOADS_LIMIT)
        dataStore.edit { it[Keys.maxConcurrentDownloads] = clamped }
    }

    override suspend fun setMaxConnections(connections: Int) {
        dataStore.edit { it[Keys.maxConnections] = connections.coerceIn(50, 2000) }
    }

    override suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.downloadLimitKbps] = downloadKbps.coerceAtLeast(0)
            prefs[Keys.uploadLimitKbps] = uploadKbps.coerceAtLeast(0)
        }
    }

    override suspend fun setCellularDownloadLimitMb(limitMb: Int) {
        dataStore.edit { it[Keys.cellularDownloadLimitMb] = limitMb.coerceAtLeast(0) }
    }

    override suspend fun setPreferTcpSpeed(enabled: Boolean) {
        dataStore.edit { it[Keys.preferTcpSpeed] = enabled }
    }

    override suspend fun setEnableUtp(enabled: Boolean) {
        dataStore.edit { it[Keys.enableUtp] = enabled }
    }

    override suspend fun setForceEncryption(enabled: Boolean) {
        dataStore.edit { it[Keys.forceEncryption] = enabled }
    }

    override suspend fun setIpv6Mode(mode: Ipv6Mode) {
        dataStore.edit { it[Keys.ipv6Mode] = mode.name }
    }

    override suspend fun resetDownloadParameters() {
        dataStore.edit { prefs ->
            prefs[Keys.maxConcurrentDownloads] = AppSettings.DEFAULT_MAX_CONCURRENT_DOWNLOADS
            prefs[Keys.maxConnections] = AppSettings.DEFAULT_MAX_CONNECTIONS
            prefs[Keys.downloadLimitKbps] = 0
            prefs[Keys.uploadLimitKbps] = AppSettings.DEFAULT_UPLOAD_LIMIT_KBPS
            prefs[Keys.sequentialStreaming] = false
            prefs[Keys.webSeedEnabled] = true
            prefs[Keys.preferTcpSpeed] = true
            prefs[Keys.enableUtp] = false
            prefs[Keys.forceEncryption] = false
            prefs[Keys.ipv6Mode] = Ipv6Mode.AUTO.name
        }
    }

    override suspend fun setUseBuiltinPlayer(enabled: Boolean) {
        dataStore.edit { it[Keys.useBuiltinPlayer] = enabled }
    }

    override suspend fun setPreferredPlayerPackage(packageName: String) {
        dataStore.edit { it[Keys.preferredPlayer] = packageName }
    }

    override suspend fun setOpenSubtitlesConfig(
        authMode: String,
        apiKey: String,
        username: String,
        password: String,
    ) {
        dataStore.edit { prefs ->
            prefs[Keys.openSubtitlesAuthMode] = authMode.trim()
            prefs[Keys.openSubtitlesApiKey] = apiKey.trim()
            prefs[Keys.openSubtitlesUsername] = username.trim()
            prefs[Keys.openSubtitlesPassword] = password
        }
    }

    override suspend fun setAssrtApiToken(token: String) {
        dataStore.edit { it[Keys.assrtApiToken] = token.trim() }
    }

    override suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        dataStore.edit { prefs ->
            val current = prefs.decodeStringList(Keys.searchHistoryJson)
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) }).take(15)
            prefs[Keys.searchHistoryJson] = json.encodeToString(updated)
        }
    }

    override suspend fun removeSearchHistory(query: String) {
        dataStore.edit { prefs ->
            val current = prefs.decodeStringList(Keys.searchHistoryJson)
            prefs[Keys.searchHistoryJson] = json.encodeToString(current.filterNot { it.equals(query, ignoreCase = true) })
        }
    }

    override suspend fun clearSearchHistory() {
        dataStore.edit { it[Keys.searchHistoryJson] = "[]" }
    }

    override suspend fun setSearchSourceOrder(order: List<String>) {
        val cleaned = order.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        dataStore.edit { it[Keys.searchSourceOrderJson] = json.encodeToString(cleaned) }
    }

    override suspend fun setSelectedSearchSourceId(sourceId: String) {
        dataStore.edit { prefs ->
            val trimmed = sourceId.trim()
            if (trimmed.isEmpty()) prefs.remove(Keys.selectedSearchSourceId)
            else prefs[Keys.selectedSearchSourceId] = trimmed
        }
    }

    override suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) {
        pluginRegistry.updatePluginOverride(pluginId, override)
    }

    override suspend fun setScraperProviderConfig(provider: ScraperProviderKey, baseUrl: String, token: String) {
        dataStore.edit { prefs ->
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

    override suspend fun setDhtEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.dhtEnabled] = enabled }
    }

    override suspend fun setDhtBootstrapNodes(nodes: String) {
        dataStore.edit { it[Keys.dhtBootstrapNodes] = nodes.trim() }
    }

    override suspend fun setSearchProxyUrl(url: String) {
        dataStore.edit { it[Keys.searchProxyUrl] = url.trim() }
    }

    override suspend fun updateDhtBootstrapNodes(transform: (String) -> String) {
        dataStore.edit { prefs ->
            val current = prefs[Keys.dhtBootstrapNodes] ?: AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES
            prefs[Keys.dhtBootstrapNodes] = transform(current).trim()
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun addTrackerSubscription(url: String, label: String): TrackerSubscription? {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) return null
        var result: TrackerSubscription? = null
        dataStore.edit { prefs ->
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

    override suspend fun setTrackerAutoSyncConfig(enabled: Boolean, intervalHours: Int) {
        val clamped = intervalHours.coerceIn(
            AppSettings.MIN_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
            AppSettings.MAX_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
        )
        dataStore.edit { prefs ->
            prefs[Keys.trackerAutoSyncEnabled] = enabled
            prefs[Keys.trackerAutoSyncIntervalHours] = clamped
        }
    }

    override suspend fun removeTrackerSubscription(id: String) {
        dataStore.edit { prefs ->
            val current = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
            prefs[Keys.trackerSubscriptionsJson] = json.encodeToString(current.filterNot { it.id == id })
        }
    }

    override suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) {
        dataStore.edit { prefs ->
            val current = decodeSubscriptions(prefs[Keys.trackerSubscriptionsJson])
            prefs[Keys.trackerSubscriptionsJson] = json.encodeToString(
                current.map { sub ->
                    if (sub.id == id) sub.copy(trackers = trackers, lastSyncedAtMs = syncedAtMs) else sub
                },
            )
        }
    }

    override suspend fun saveCustomTrackers(trackers: List<String>) {
        dataStore.edit { it[Keys.customTrackersJson] = json.encodeToString(trackers) }
    }

    override suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) {
        dataStore.edit { prefs ->
            val current = prefs.decodeStringList(Keys.customTrackersJson)
            prefs[Keys.customTrackersJson] = json.encodeToString(transform(current))
        }
    }

    override suspend fun setAutoCheckUpdate(enabled: Boolean) {
        dataStore.edit { it[Keys.autoCheckUpdate] = enabled }
    }

    override suspend fun setUpdateChannel(channel: UpdateChannel) {
        dataStore.edit { it[Keys.updateChannel] = channel.name }
    }

    override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) {
        dataStore.edit { prefs ->
            prefs[Keys.lastUpdateCheckAt] = checkedAtMs
            prefs[Keys.lastUpdateEtag] = etag
            prefs[Keys.cachedLatestReleaseJson] = cachedReleaseJson
        }
    }

    override suspend fun setIgnoredUpdateTag(tag: String) {
        dataStore.edit { it[Keys.ignoredUpdateTag] = tag.trim() }
    }

    private fun Preferences.decodeStringList(key: Preferences.Key<String>): List<String> =
        this[key]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }.orEmpty()

    private fun decodeSubscriptions(raw: String?): List<TrackerSubscription> =
        raw?.let {
            runCatching { json.decodeFromString<List<TrackerSubscription>>(it) }.getOrNull()
        } ?: TrackerSubscription.defaultList()
}

private fun normalizeScraperBaseUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
}
