package dev.koft.veladl.desktop.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.domain.model.DownloadStorageMode
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath
import java.io.File

fun createDesktopPreferencesDataStore(storageFile: File): DataStore<Preferences> {
    storageFile.parentFile?.mkdirs()
    return PreferenceDataStoreFactory.createWithPath(
        produceFile = { storageFile.toOkioPath() },
    )
}

fun createDesktopSettingsDataStore(
    storageFile: File,
    json: Json,
    pluginRegistry: PluginRegistry,
): SettingsDataStore = SettingsDataStore(
    dataStore = createDesktopPreferencesDataStore(storageFile),
    json = json,
    pluginRegistry = pluginRegistry,
    defaultStorageMode = DownloadStorageMode.PUBLIC_DOWNLOAD,
)
