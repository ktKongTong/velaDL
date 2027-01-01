package dev.koft.veladl

import android.app.Application
import android.util.Log
import dev.koft.veladl.data.engineplugin.EnginePluginManager
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.ensureInitialized
import dev.koft.veladl.data.remote.DynamicAppProxySelector
import dev.koft.veladl.data.remote.TrackerAutoSyncer
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.di.appModule
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.download.CellularDownloadGuard
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.ui.platform.AndroidThemeBackend
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.ui.platform.buildAndroidAppBuildInfo
import dev.koft.veladl.ui.theme.ThemePresetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class VelaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@VelaApplication)
            modules(appModule)
        }
        // Initialize shared multiplatform build metadata and theme backend before first Compose frame.
        VelaAppBuildInfo.current = buildAndroidAppBuildInfo()
        ThemePresetStore.installBackend(AndroidThemeBackend(this))
        // Load lightweight theme preferences synchronously before any Activity composes,
        // and decode full-res wallpaper and plugins on background threads (never block frame 1).
        ThemePresetStore.ensureLoaded()
        ThemePresetStore.preloadWallpaperAsync()

        val koin = GlobalContext.get()
        val engineRegistry = koin.get<EngineRegistry>()
        val enginePluginManager = koin.get<EnginePluginManager>()
        // Load installed dynamic engine plugins before first UI / DownloadTaskManager access.
        enginePluginManager.initializeAndLoad(engineRegistry)

        val pluginManager = koin.get<PluginManager>()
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
                Log.w("VelaApplication", "Background update check failed: ${e.message}")
            }
        }
        koin.get<TrackerAutoSyncer>().start(appScope)
        appScope.launch {
            runCatching {
                pluginManager.ensureInitialized(this@VelaApplication)
            }.onFailure { e ->
                Log.w("VelaApplication", "Background plugin initialization failed; will retry on demand: ${e.message}")
            }
        }
    }
}
