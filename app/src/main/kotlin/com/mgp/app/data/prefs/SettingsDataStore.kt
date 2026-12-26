package com.mgp.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mgp.app.data.plugin.PluginRegistry
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.plugin.PluginSourceOverride
import com.mgp.app.engine.EngineId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val Context.mgpDataStore: DataStore<Preferences> by preferencesDataStore(name = "mgp_settings")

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
        val streamingStrategy = stringPreferencesKey("streaming_strategy")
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
        val preferredPlayer = stringPreferencesKey("preferred_player")
        val searchHistoryJson = stringPreferencesKey("search_history_json")
        val pluginSourceOverridesJson = stringPreferencesKey("plugin_source_overrides_json")
        val dhtEnabled = booleanPreferencesKey("dht_enabled")
        val dhtBootstrapNodes = stringPreferencesKey("dht_bootstrap_nodes")
        val trackerListUrl = stringPreferencesKey("tracker_list_url")
        val syncedTrackersJson = stringPreferencesKey("synced_trackers_json")
        val trackerListUpdatedAt = longPreferencesKey("tracker_list_updated_at")
        val customTrackersJson = stringPreferencesKey("custom_trackers_json")
        val searchProxyUrl = stringPreferencesKey("search_proxy_url")
        val metaTubeBaseUrl = stringPreferencesKey("metatube_base_url")
        val metaTubeToken = stringPreferencesKey("metatube_token")
        val bangumiBaseUrl = stringPreferencesKey("bangumi_base_url")
        val bangumiToken = stringPreferencesKey("bangumi_token")
        val imdbCinemetaBaseUrl = stringPreferencesKey("imdb_cinemeta_base_url")
        val tmdbBaseUrl = stringPreferencesKey("tmdb_base_url")
        val tmdbApiKey = stringPreferencesKey("tmdb_api_key")
        val autoCheckUpdate = booleanPreferencesKey("auto_check_update")
        val lastUpdateCheckAt = longPreferencesKey("last_update_check_at")
        val lastUpdateEtag = stringPreferencesKey("last_update_etag")
        val cachedLatestReleaseJson = stringPreferencesKey("cached_latest_release_json")
        val ignoredUpdateTag = stringPreferencesKey("ignored_update_tag")
    }

    val settingsFlow: Flow<AppSettings> = combine(
        context.mgpDataStore.data,
        pluginRegistry.pluginsFlow,
    ) { prefs, _ ->
        val history = prefs[Keys.searchHistoryJson]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }.orEmpty()

        val overrides = prefs[Keys.pluginSourceOverridesJson]?.let { raw ->
            decodeOverridesLeniently(json, raw)
        }.orEmpty()
        val sources = pluginRegistry.resolveSources(overrides)

        val syncedTrackers = prefs[Keys.syncedTrackersJson]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }.orEmpty()
        val customTrackers = prefs[Keys.customTrackersJson]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }.orEmpty()

        val resolvedStorageMode = prefs[Keys.storageMode]
            ?.let { raw -> runCatching { DownloadStorageMode.valueOf(raw) }.getOrNull() }
            ?: DownloadStorageMode.PRIVATE

        AppSettings(
            storageMode = resolvedStorageMode,
            dynamicColorEnabled = prefs[Keys.dynamicColor] ?: true,
            torrentEngineId = prefs[Keys.torrentEngine]
                ?.let(EngineId::normalizeRaw)
                ?.takeIf { it.isNotEmpty() }
                ?: EngineId.EXTERNAL_VALUE,
            sequentialStreaming = prefs[Keys.sequentialStreaming] ?: false,
            streamingStrategy = prefs[Keys.streamingStrategy]
                ?.let { raw -> runCatching { StreamingStrategy.valueOf(raw) }.getOrNull() }
                ?: StreamingStrategy.FAST_SUBPIECE,
            webSeedEnabled = prefs[Keys.webSeedEnabled] ?: true,
            cloudSeedBaseUrl = prefs[Keys.cloudSeedBaseUrl] ?: "",
            maxConcurrentDownloads = (prefs[Keys.maxConcurrentDownloads]
                ?: DEFAULT_MAX_CONCURRENT_DOWNLOADS)
                .coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, MAX_CONCURRENT_DOWNLOADS_LIMIT),
            maxConnections = (prefs[Keys.maxConnections] ?: DEFAULT_MAX_CONNECTIONS)
                .coerceIn(50, 2000),
            downloadLimitKbps = (prefs[Keys.downloadLimitKbps] ?: 0).coerceAtLeast(0),
            uploadLimitKbps = (prefs[Keys.uploadLimitKbps] ?: DEFAULT_UPLOAD_LIMIT_KBPS).coerceAtLeast(0),
            cellularDownloadLimitMb = (prefs[Keys.cellularDownloadLimitMb]
                ?: AppSettings.DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB).coerceAtLeast(0),
            preferTcpSpeed = prefs[Keys.preferTcpSpeed] ?: true,
            enableUtp = prefs[Keys.enableUtp] ?: false,
            forceEncryption = prefs[Keys.forceEncryption] ?: false,
            ipv6Mode = prefs[Keys.ipv6Mode]
                ?.let { raw -> runCatching { Ipv6Mode.valueOf(raw) }.getOrNull() }
                ?: Ipv6Mode.AUTO,
            preferredPlayerPackage = prefs[Keys.preferredPlayer] ?: "",
            dhtEnabled = prefs[Keys.dhtEnabled] ?: true,
            dhtBootstrapNodes = prefs[Keys.dhtBootstrapNodes] ?: AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
            trackerListUrl = prefs[Keys.trackerListUrl] ?: AppSettings.DEFAULT_TRACKER_LIST_URL,
            syncedTrackers = syncedTrackers,
            trackerListUpdatedAtMs = prefs[Keys.trackerListUpdatedAt] ?: 0L,
            customTrackers = customTrackers,
            searchProxyUrl = prefs[Keys.searchProxyUrl] ?: "",
            searchHistory = history,
            sources = sources,
            metaTubeBaseUrl = prefs[Keys.metaTubeBaseUrl] ?: "",
            metaTubeToken = prefs[Keys.metaTubeToken] ?: "",
            bangumiBaseUrl = prefs[Keys.bangumiBaseUrl]?.takeIf { it.isNotBlank() } ?: "https://api.bgm.tv",
            bangumiToken = prefs[Keys.bangumiToken] ?: "",
            imdbCinemetaBaseUrl = prefs[Keys.imdbCinemetaBaseUrl]?.takeIf { it.isNotBlank() } ?: "https://v3-cinemeta.strem.io",
            tmdbBaseUrl = prefs[Keys.tmdbBaseUrl]?.takeIf { it.isNotBlank() } ?: "https://api.themoviedb.org/3",
            tmdbApiKey = prefs[Keys.tmdbApiKey] ?: "",
            autoCheckUpdate = prefs[Keys.autoCheckUpdate] ?: true,
            lastUpdateCheckAtMs = prefs[Keys.lastUpdateCheckAt] ?: 0L,
            lastUpdateEtag = prefs[Keys.lastUpdateEtag] ?: "",
            cachedLatestReleaseJson = prefs[Keys.cachedLatestReleaseJson] ?: "",
            ignoredUpdateTag = prefs[Keys.ignoredUpdateTag] ?: "",
        )
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.dynamicColor] = enabled }
    }

    suspend fun setStorageMode(mode: DownloadStorageMode) {
        context.mgpDataStore.edit { it[Keys.storageMode] = mode.name }
    }

    suspend fun setTorrentEngineId(engineId: String) {
        context.mgpDataStore.edit { it[Keys.torrentEngine] = EngineId.normalizeRaw(engineId) }
    }

    suspend fun setSequentialStreaming(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.sequentialStreaming] = enabled }
    }

    suspend fun setStreamingStrategy(strategy: StreamingStrategy) {
        context.mgpDataStore.edit { it[Keys.streamingStrategy] = strategy.name }
    }

    suspend fun setWebSeedEnabled(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.webSeedEnabled] = enabled }
    }

    suspend fun setCloudSeedBaseUrl(url: String) {
        context.mgpDataStore.edit { it[Keys.cloudSeedBaseUrl] = url.trim() }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, MAX_CONCURRENT_DOWNLOADS_LIMIT)
        context.mgpDataStore.edit { it[Keys.maxConcurrentDownloads] = clamped }
    }

    suspend fun setMaxConnections(connections: Int) {
        val clamped = connections.coerceIn(50, 2000)
        context.mgpDataStore.edit { it[Keys.maxConnections] = clamped }
    }

    suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.downloadLimitKbps] = downloadKbps.coerceAtLeast(0)
            prefs[Keys.uploadLimitKbps] = uploadKbps.coerceAtLeast(0)
        }
    }

    suspend fun setCellularDownloadLimitMb(limitMb: Int) {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.cellularDownloadLimitMb] = limitMb.coerceAtLeast(0)
        }
    }

    suspend fun setPreferTcpSpeed(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.preferTcpSpeed] = enabled }
    }

    suspend fun setEnableUtp(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.enableUtp] = enabled }
    }

    suspend fun setForceEncryption(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.forceEncryption] = enabled }
    }

    suspend fun setIpv6Mode(mode: Ipv6Mode) {
        context.mgpDataStore.edit { it[Keys.ipv6Mode] = mode.name }
    }

    suspend fun resetDownloadParameters() {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.maxConcurrentDownloads] = DEFAULT_MAX_CONCURRENT_DOWNLOADS
            prefs[Keys.maxConnections] = DEFAULT_MAX_CONNECTIONS
            prefs[Keys.downloadLimitKbps] = 0
            prefs[Keys.uploadLimitKbps] = DEFAULT_UPLOAD_LIMIT_KBPS
            prefs[Keys.cellularDownloadLimitMb] = AppSettings.DEFAULT_CELLULAR_DOWNLOAD_LIMIT_MB
            prefs[Keys.sequentialStreaming] = false
            prefs[Keys.streamingStrategy] = StreamingStrategy.FAST_SUBPIECE.name
            prefs[Keys.webSeedEnabled] = true
            prefs[Keys.preferTcpSpeed] = true
            prefs[Keys.enableUtp] = false
            prefs[Keys.forceEncryption] = false
            prefs[Keys.ipv6Mode] = Ipv6Mode.AUTO.name
        }
    }

    suspend fun setPreferredPlayerPackage(packageName: String) {
        context.mgpDataStore.edit { it[Keys.preferredPlayer] = packageName }
    }

    suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        context.mgpDataStore.edit { prefs ->
            val current = prefs[Keys.searchHistoryJson]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            }.orEmpty()
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) })
                .take(15)
            prefs[Keys.searchHistoryJson] = json.encodeToString(updated)
        }
    }

    suspend fun removeSearchHistory(query: String) {
        context.mgpDataStore.edit { prefs ->
            val current = prefs[Keys.searchHistoryJson]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            }.orEmpty()
            val updated = current.filterNot { it.equals(query, ignoreCase = true) }
            prefs[Keys.searchHistoryJson] = json.encodeToString(updated)
        }
    }

    suspend fun clearSearchHistory() {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.searchHistoryJson] = "[]"
        }
    }

    suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) {
        context.mgpDataStore.edit { prefs ->
            val current = prefs[Keys.pluginSourceOverridesJson]?.let { raw ->
                decodeOverridesLeniently(json, raw)
            }.orEmpty().toMutableMap()
            if (override == null) {
                current.remove(pluginId)
            } else {
                current[pluginId] = override
            }
            prefs[Keys.pluginSourceOverridesJson] = json.encodeToString(current)
        }
    }

    suspend fun clearPluginSourceOverrides() {
        context.mgpDataStore.edit { prefs ->
            prefs.remove(Keys.pluginSourceOverridesJson)
        }
    }

    suspend fun setScraperProviderConfig(
        provider: ScraperProviderKey,
        baseUrl: String = "",
        token: String = "",
    ) {
        context.mgpDataStore.edit { prefs ->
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
        context.mgpDataStore.edit { it[Keys.dhtEnabled] = enabled }
    }

    suspend fun setDhtBootstrapNodes(nodes: String) {
        context.mgpDataStore.edit { it[Keys.dhtBootstrapNodes] = nodes.trim() }
    }

    suspend fun setSearchProxyUrl(url: String) {
        context.mgpDataStore.edit { it[Keys.searchProxyUrl] = url.trim() }
    }

    suspend fun setAutoCheckUpdate(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.autoCheckUpdate] = enabled }
    }

    suspend fun saveUpdateCheckCache(
        checkedAtMs: Long,
        etag: String,
        cachedReleaseJson: String,
    ) {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.lastUpdateCheckAt] = checkedAtMs
            prefs[Keys.lastUpdateEtag] = etag
            prefs[Keys.cachedLatestReleaseJson] = cachedReleaseJson
        }
    }

    suspend fun setIgnoredUpdateTag(tag: String) {
        context.mgpDataStore.edit { it[Keys.ignoredUpdateTag] = tag.trim() }
    }

    suspend fun updateDhtBootstrapNodes(transform: (String) -> String) {
        context.mgpDataStore.edit { prefs ->
            val current = prefs[Keys.dhtBootstrapNodes] ?: AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES
            prefs[Keys.dhtBootstrapNodes] = transform(current).trim()
        }
    }

    suspend fun saveTrackerList(url: String, trackers: List<String>, updatedAtMs: Long) {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.trackerListUrl] = url.trim()
            prefs[Keys.syncedTrackersJson] = json.encodeToString(trackers)
            prefs[Keys.trackerListUpdatedAt] = updatedAtMs
        }
    }

    suspend fun saveCustomTrackers(trackers: List<String>) {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.customTrackersJson] = json.encodeToString(trackers)
        }
    }

    suspend fun updateCustomTrackers(transform: (List<String>) -> List<String>) {
        context.mgpDataStore.edit { prefs ->
            val current = prefs[Keys.customTrackersJson]
                ?.let { raw -> runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull() }
                .orEmpty()
            prefs[Keys.customTrackersJson] = json.encodeToString(transform(current))
        }
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_DOWNLOADS = 5
        const val DEFAULT_MAX_CONNECTIONS = 300
        const val DEFAULT_UPLOAD_LIMIT_KBPS = 1024
        const val MAX_CONCURRENT_DOWNLOADS_LIMIT = 20

        /**
         * Decodes per-plugin user overrides one entry at a time so removing or renaming
         * a plugin never affects other saved overrides.
         */
        internal fun decodeOverridesLeniently(json: Json, raw: String): Map<String, PluginSourceOverride> {
            val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return emptyMap()
            val decoded = LinkedHashMap<String, PluginSourceOverride>()
            obj.forEach { (pluginId, element) ->
                runCatching {
                    json.decodeFromJsonElement(PluginSourceOverride.serializer(), element)
                }.getOrNull()?.let { override ->
                    decoded[pluginId] = override
                }
            }
            return decoded
        }
    }
}

enum class ScraperProviderKey { METATUBE, BANGUMI, IMDB, TMDB }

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
