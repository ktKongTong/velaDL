package com.mgp.app

import android.app.Application
import android.util.Log
import com.mgp.app.data.plugin.PluginRegistry
import com.mgp.app.data.remote.DynamicAppProxySelector
import com.mgp.app.data.update.AppUpdateChecker
import com.mgp.app.di.appModule
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.download.CellularDownloadGuard
import com.mgp.app.ui.theme.ThemePresetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class MgpApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@MgpApplication)
            modules(appModule)
        }
        // Load lightweight theme preferences synchronously before any Activity composes,
        // and decode full-res wallpaper and plugins on background threads (never block frame 1).
        ThemePresetStore.ensureLoaded(this)
        ThemePresetStore.preloadWallpaperAsync(this)

        val koin = GlobalContext.get()
        val registry = koin.get<PluginRegistry>()
        val json = koin.get<Json>()
        val proxySelector = koin.get<DynamicAppProxySelector>()
        val settingsRepository = koin.get<SettingsRepository>()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        appScope.launch {
            koin.get<CellularDownloadGuard>().start(appScope)
        }
        appScope.launch {
            settingsRepository.settings
                .map { it.searchProxyUrl }
                .distinctUntilChanged()
                .collect { proxyUrl -> proxySelector.updateFromUrl(proxyUrl) }
        }
        appScope.launch {
            runCatching {
                proxySelector.updateFromUrl(settingsRepository.settings.first().searchProxyUrl)
                koin.get<AppUpdateChecker>().checkAutomaticallyIfDue()
            }.onFailure { e ->
                Log.w("MgpApplication", "Background update check failed: ${e.message}")
            }
        }
        appScope.launch {
            runCatching {
                registry.ensureInitialized(this@MgpApplication, json)
            }.onFailure { e ->
                Log.w("MgpApplication", "Background plugin initialization failed; will retry on demand: ${e.message}")
            }
        }
    }
}
