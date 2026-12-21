package com.mgp.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.SearchSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.mgpDataStore: DataStore<Preferences> by preferencesDataStore(name = "mgp_settings")

class SettingsDataStore(
    private val context: Context,
    private val json: Json,
) {
    private object Keys {
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val sequentialStreaming = booleanPreferencesKey("sequential_streaming")
        val preferredPlayer = stringPreferencesKey("preferred_player")
        val searchHistoryJson = stringPreferencesKey("search_history_json")
        val sourcesJson = stringPreferencesKey("sources_json")
    }

    val settingsFlow: Flow<AppSettings> = context.mgpDataStore.data.map { prefs ->
        val history = prefs[Keys.searchHistoryJson]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }.orEmpty()

        val savedSources = prefs[Keys.sourcesJson]?.let { raw ->
            runCatching { json.decodeFromString<List<SearchSource>>(raw) }.getOrNull()
        }
        val sources = if (savedSources == null) {
            AppSettings.defaultSources()
        } else {
            val migrated = savedSources.map { src ->
                if (src.id == "yts" && src.baseUrl == "https://yts.mx/api/v2") {
                    src.copy(baseUrl = "https://movies-api.accel.li/api/v2")
                } else {
                    src
                }
            }
            val existingIds = migrated.map { it.id }.toSet()
            val missingDefaults = AppSettings.defaultSources().filterNot { it.id in existingIds }
            missingDefaults + migrated
        }

        AppSettings(
            dynamicColorEnabled = prefs[Keys.dynamicColor] ?: true,
            sequentialStreaming = prefs[Keys.sequentialStreaming] ?: true,
            preferredPlayerPackage = prefs[Keys.preferredPlayer] ?: "",
            searchHistory = history,
            sources = sources,
        )
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.dynamicColor] = enabled }
    }

    suspend fun setSequentialStreaming(enabled: Boolean) {
        context.mgpDataStore.edit { it[Keys.sequentialStreaming] = enabled }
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

    suspend fun saveSources(sources: List<SearchSource>) {
        context.mgpDataStore.edit { prefs ->
            prefs[Keys.sourcesJson] = json.encodeToString(sources)
        }
    }
}
