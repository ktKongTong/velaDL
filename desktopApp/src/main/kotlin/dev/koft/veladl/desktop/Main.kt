package dev.koft.veladl.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.koft.veladl.data.engineplugin.SharedEnginePluginManager
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.remote.DynamicAppProxySelector
import dev.koft.veladl.data.remote.TrackerAutoSyncer
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.desktop.data.DesktopBundledPluginSource
import dev.koft.veladl.desktop.di.createDesktopModule
import dev.koft.veladl.desktop.platform.DesktopAppRestartController
import dev.koft.veladl.desktop.platform.DesktopOs
import dev.koft.veladl.desktop.platform.DesktopPlatformPaths
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.EngineNetworkConfig
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.fromSettings
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.torrent.TorrentEngineManager
import dev.koft.veladl.ui.navigation.VelaAppShell
import dev.koft.veladl.ui.platform.AppBuildInfo
import dev.koft.veladl.ui.platform.DesktopBackDispatcher
import dev.koft.veladl.ui.platform.DesktopPlatformActions
import dev.koft.veladl.ui.platform.DesktopThemeBackend
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.LocalTopWindowChromePadding
import dev.koft.veladl.ui.platform.LocalWindowDragArea
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.ui.theme.ThemePresetStore
import dev.koft.veladl.ui.theme.VelaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import java.awt.Dimension
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date
import java.util.logging.Logger

private val LOGGER = Logger.getLogger("velaDL-Desktop")

private fun installCrashLogger() {
    val logFile = File(System.getProperty("user.home"), "Library/Logs/velaDL-desktop.log")
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching {
            logFile.parentFile?.mkdirs()
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            logFile.appendText("[${Date()}] Uncaught on ${thread.name}:\n$sw\n")
        }
        throwable.printStackTrace()
    }
}

fun main() {
    installCrashLogger()
    val platformInfo = DesktopPlatformPaths.currentInfo()
    platformInfo.appDataDir.mkdirs()
    platformInfo.defaultDownloadDir.mkdirs()
    DesktopPlatformPaths.fastResumeDir(platformInfo.appDataDir).mkdirs()

    val resolvedVersion = System.getProperty("vela.app.version")
        ?.takeIf { it.isNotBlank() }
        ?: System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() }
        ?: "0.3.0"
    val resolvedEngineIndexUrl = System.getProperty("vela.enginePluginIndexUrl")
        ?.takeIf { it.isNotBlank() }
        ?: AppBuildInfo().enginePluginIndexUrl
    VelaAppBuildInfo.current = AppBuildInfo(
        versionName = resolvedVersion,
        versionCode = 30000,
        buildType = "desktop",
        releaseTag = "v$resolvedVersion-desktop",
        enginePluginIndexUrl = resolvedEngineIndexUrl,
        platformSummary = "${platformInfo.osName} ${platformInfo.osVersion} (${platformInfo.arch})",
    )
    ThemePresetStore.installBackend(DesktopThemeBackend(platformInfo.appDataDir))
    ThemePresetStore.ensureLoaded()
    ThemePresetStore.preloadWallpaperAsync()

    val koinApp = startKoin {
        modules(createDesktopModule(platformInfo))
    }
    val koin = koinApp.koin
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepo = koin.get<SettingsRepository>()
    val proxySelector = koin.get<DynamicAppProxySelector>()
    val pluginManager = koin.get<PluginManager>()
    val bundledSource = koin.get<DesktopBundledPluginSource>()
    val engineRegistry = koin.get<EngineRegistry>()
    val enginePluginManager = koin.get<SharedEnginePluginManager>()
    val restartController = koin.get<DesktopAppRestartController>()
    val torrentEngine = koin.get<TorrentEngineManager>()
    val taskManager = koin.get<DownloadTaskManager>()
    val trackerAutoSyncer = koin.get<TrackerAutoSyncer>()
    val streamServer = koin.get<LocalStreamServer>()
    val appUpdateChecker = koin.get<AppUpdateChecker>()
    val settingsRepoRef = settingsRepo

    enginePluginManager.initializeAndLoad(engineRegistry)

    appScope.launch {
        runCatching {
            val s = settingsRepoRef.settings.first()
            proxySelector.updateFromUrl(s.searchProxyUrl)
            engineRegistry.applyConfigAll(EngineNetworkConfig.fromSettings(s))
        }.onFailure { LOGGER.warning("Initial settings sync failed: ${it.message}") }

        runCatching {
            pluginManager.ensureInitialized(
                storageDir = DesktopPlatformPaths.pluginsStorageDir(platformInfo.appDataDir),
                bundled = bundledSource,
            )
            LOGGER.info("Loaded ${pluginManager.all().size} QuickJS plugins")
        }.onFailure { LOGGER.warning("Plugin init failed: ${it.message}") }

        runCatching {
            torrentEngine.start()
            taskManager.restoreSavedTasks(sequential = false)
            LOGGER.info("Shared TorrentEngineManager started")
        }.onFailure { LOGGER.warning("Torrent engine start failed: ${it.message}") }

        trackerAutoSyncer.start(appScope)
        runCatching { appUpdateChecker.checkAutomaticallyIfDue() }
            .onFailure { LOGGER.warning("Auto update check failed: ${it.message}") }
    }

    appScope.launch {
        while (true) {
            kotlinx.coroutines.delay(1000L)
            runCatching { taskManager.syncTasksToDatabase() }
        }
    }

    val cacheDir = File(platformInfo.appDataDir, "cache").apply { mkdirs() }

    application {
        val windowState = rememberWindowState(width = 1180.dp, height = 780.dp)
        val shutdownAndExit: (Boolean) -> Unit = { relaunch ->
            appScope.cancel()
            streamServer.stop()
            engineRegistry.stopAll()
            koinApp.close()
            if (relaunch) {
                val cmd = ProcessHandle.current().info().command().orElse(null)
                val isPackagedBinary = cmd != null &&
                    !File(cmd).name.startsWith("java", ignoreCase = true)
                if (isPackagedBinary) {
                    runCatching { ProcessBuilder(cmd).start() }
                        .onFailure { LOGGER.warning("Failed to relaunch $cmd: ${it.message}") }
                }
            }
            exitApplication()
        }
        restartController.onRestart = { shutdownAndExit(true) }
        Window(
            onCloseRequest = { shutdownAndExit(false) },
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    DesktopBackDispatcher.dispatch()
                } else {
                    false
                }
            },
            state = windowState,
            title = "velaDL",
        ) {
            val isMacOs = platformInfo.os == DesktopOs.MACOS
            LaunchedEffect(window, isMacOs) {
                if (isMacOs) {
                    window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                    window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
                    window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                }
            }
            window.minimumSize = Dimension(420, 620)
            val platformActions = remember { DesktopPlatformActions(platformInfo.appDataDir, cacheDir) }
            val settings by settingsRepo.settings.collectAsState(initial = AppSettings(dynamicColorEnabled = false))
            CompositionLocalProvider(
                LocalPlatformActions provides platformActions,
                LocalTopWindowChromePadding provides (if (isMacOs) 38.dp else 0.dp),
                LocalWindowDragArea provides { dragMod ->
                    if (isMacOs) {
                        WindowDraggableArea(modifier = dragMod)
                    }
                },
            ) {
                VelaTheme(
                    darkTheme = isSystemInDarkTheme(),
                    dynamicColor = settings.dynamicColorEnabled,
                ) {
                    VelaAppShell()
                }
            }
        }
    }
}
