package dev.koft.veladl.di

import android.content.Context
import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.koft.veladl.data.engineplugin.EnginePluginManager
import dev.koft.veladl.service.TorrentForegroundService
import dev.koft.veladl.data.local.AppDatabase
import dev.koft.veladl.data.local.MIGRATION_7_8
import dev.koft.veladl.data.media.DefaultMediaMetadataResolver
import dev.koft.veladl.data.media.MediaMetadataResolver
import dev.koft.veladl.data.media.MetadataProvider
import dev.koft.veladl.data.media.SearchMediaEnricher
import dev.koft.veladl.data.media.TaskMediaScraper
import dev.koft.veladl.data.plugin.ImageRequestPolicy
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.plugin.QuickJsPluginRuntime
import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.data.remote.DynamicAppProxySelector
import dev.koft.veladl.data.remote.TorrentFileClient
import dev.koft.veladl.data.remote.TrackerAutoSyncer
import dev.koft.veladl.data.remote.TrackerListClient
import dev.koft.veladl.data.remote.createAppHttpClient
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.plugin.ensureInitialized
import dev.koft.veladl.data.backup.SharedBackupService
import dev.koft.veladl.data.backup.WebDavClient
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.data.update.AppUpdateInstaller
import dev.koft.veladl.data.update.SharedAppUpdatePort
import dev.koft.veladl.ui.platform.AppUpdatePort
import dev.koft.veladl.ui.platform.BackupPort
import dev.koft.veladl.data.remote.metadata.BangumiApiClient
import dev.koft.veladl.data.remote.metadata.BangumiMetadataProvider
import dev.koft.veladl.data.remote.metadata.ImdbMetadataClient
import dev.koft.veladl.data.remote.metadata.ImdbMetadataProvider
import dev.koft.veladl.data.remote.metadata.MetaTubeApiClient
import dev.koft.veladl.data.remote.metadata.TmdbMetadataClient
import dev.koft.veladl.data.remote.metadata.TmdbMetadataProvider
import dev.koft.veladl.data.remote.metadata.MetaTubeMetadataProvider
import dev.koft.veladl.data.remote.metadata.MetadataHttpClients
import dev.koft.veladl.data.remote.metadata.MikanMetadataClient
import dev.koft.veladl.data.remote.metadata.MikanMetadataProvider
import dev.koft.veladl.data.repository.SearchRepositoryImpl
import dev.koft.veladl.data.repository.SettingsRepositoryImpl
import dev.koft.veladl.data.repository.TaskRepositoryImpl
import dev.koft.veladl.domain.event.AppNoticeChannel
import dev.koft.veladl.domain.repository.SearchRepository
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.domain.resolver.RemoteTorrentFetcher
import dev.koft.veladl.domain.resolver.TorrentMetadataPort
import dev.koft.veladl.download.CellularDownloadGuard
import dev.koft.veladl.download.DownloadTaskController
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.ui.platform.AndroidPlatformServices
import dev.koft.veladl.ui.platform.PlatformServices
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.network.AndroidNetworkMonitor
import dev.koft.veladl.network.NetworkMonitor
import dev.koft.veladl.player.AssrtSubtitleClient
import dev.koft.veladl.player.OpenSubtitlesAuthMode
import dev.koft.veladl.player.OpenSubtitlesClient
import dev.koft.veladl.player.OpenSubtitlesConfig
import dev.koft.veladl.player.PlaybackHistoryStore
import dev.koft.veladl.player.XunleiHeatmapClient
import dev.koft.veladl.player.XunleiSubtitleClient
import dev.koft.veladl.resolver.DirectHttpLinkResolver
import dev.koft.veladl.resolver.DownloadLinkResolverPipeline
import dev.koft.veladl.resolver.LinkResolverRegistry
import dev.koft.veladl.resolver.LocalTorrentLinkResolver
import dev.koft.veladl.resolver.MagnetLinkResolver
import dev.koft.veladl.resolver.RemoteTorrentLinkResolver
import dev.koft.veladl.engine.resolveAndroidDownloadDirectory
import dev.koft.veladl.cast.CastController
import dev.koft.veladl.cast.CastSessionManager
import dev.koft.veladl.cast.DlnaCastController
import dev.koft.veladl.cast.SsdpDiscovery
import dev.koft.veladl.server.LanStreamServer
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.torrent.AndroidTorrentPlatformEnv
import dev.koft.veladl.torrent.TorrentEngineManager
import java.io.File
import dev.koft.veladl.ui.screens.SearchViewModel
import dev.koft.veladl.ui.screens.SettingsViewModel
import dev.koft.veladl.ui.screens.TasksViewModel
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import dev.koft.veladl.ui.components.AppToastController

/**
 * Koin DI container for velaDL.
 */
private val Context.velaDataStore: DataStore<Preferences> by preferencesDataStore(name = "vela_settings")

val appModule = module {
    single {
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }

    single { DynamicAppProxySelector() }
    single {
        val proxySelector = get<DynamicAppProxySelector>()
        OkHttpClient.Builder()
            .proxySelector(proxySelector)
            .proxyAuthenticator(proxySelector.httpProxyAuthenticator())
            .connectTimeout(12.seconds.toJavaDuration())
            .readTimeout(20.seconds.toJavaDuration())
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
    single<HttpClient> { createAppHttpClient(get()) }

    single {
        Room.databaseBuilder<AppDatabase>(
            context = androidContext(),
            name = androidContext().getDatabasePath("vela.db").absolutePath,
        )
            .setDriver(AndroidSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIGRATION_7_8)
            .fallbackToDestructiveMigration(true)
            .build()
    }

    single { get<AppDatabase>().downloadTaskDao() }
    single { get<AppDatabase>().playbackHistoryDao() }
    single { PlaybackHistoryStore(get()) }

    single { PluginRegistry() }
    single<ImageRequestPolicy> { get<PluginRegistry>() }
    single { QuickJsPluginRuntime(get(), get()) }
    single { PluginManager(get(), get(), get(), get()) }
    single { TrackerListClient(get()) }
    single { TorrentFileClient(get()) }
    single<RemoteTorrentFetcher> { get<TorrentFileClient>() }
    single {
        AppUpdateChecker(
            okHttpClient = get(),
            json = get(),
            settingsRepository = get(),
            repo = BuildConfig.GITHUB_UPDATE_REPO,
            releaseMirrorBaseUrls = listOf(BuildConfig.RELEASE_R2_BASE_URL),
            currentVersionName = BuildConfig.VERSION_NAME,
            currentReleaseTag = BuildConfig.RELEASE_TAG,
            supportedAbisProvider = { android.os.Build.SUPPORTED_ABIS.toList() },
        )
    }
    single { AppUpdateInstaller(androidContext()) }
    single<AppUpdatePort> {
        val ctx = androidContext()
        val installer: AppUpdateInstaller = get()
        SharedAppUpdatePort(
            checker = get(),
            okHttpClient = get(),
            updatesDir = File(ctx.cacheDir, AppUpdateInstaller.UPDATES_DIR_NAME),
            missingDownloadUrlMessage = "当前版本未提供 APK 下载直链",
            fileNameSanitizer = AppUpdateInstaller::apkFileName,
            onLaunchInstaller = installer::launchInstaller,
            onOpenInstallPermissionSettings = installer::openInstallPermissionSettings,
        )
    }
    single { WebDavClient(get()) }
    single<BackupPort> {
        val ctx = androidContext()
        val registry: PluginRegistry = get()
        SharedBackupService(
            json = get(),
            settingsDataStore = get(),
            pluginRegistry = registry,
            webDavClient = get(),
            appPackage = ctx.packageName,
            appVersionProvider = { BuildConfig.VERSION_NAME },
            ensurePluginsInitialized = { registry.ensureInitialized(ctx, get()) },
        )
    }
    single { PluginIndexClient(get(), get(), get()) }

    single { SettingsDataStore(androidContext().velaDataStore, get(), get()) }

    single<SearchRepository> {
        SearchRepositoryImpl(
            pluginManager = get(),
        )
    }
    single<TaskRepository> { TaskRepositoryImpl(get(), get()) }
    single<SettingsRepository> { SettingsRepositoryImpl(get()) }

    single { MetadataHttpClients(get()) }
    single { MikanMetadataClient(get<MetadataHttpClients>().mikan) }
    single {
        val settingsRepo: SettingsRepository = get()
        BangumiApiClient(
            api = get<MetadataHttpClients>().bangumi,
            json = get(),
            baseUrlProvider = { settingsRepo.settings.first().bangumiBaseUrl },
            tokenProvider = { settingsRepo.settings.first().bangumiToken },
        )
    }
    single {
        ImdbMetadataClient(
            suggestionApi = get<MetadataHttpClients>().imdbSuggestion,
            cinemetaApi = get<MetadataHttpClients>().cinemeta,
            json = get(),
            cinemetaBaseUrlProvider = {
                val settingsRepo: SettingsRepository = get()
                settingsRepo.settings.first().imdbCinemetaBaseUrl
            },
        )
    }
    single { MetaTubeApiClient(get<MetadataHttpClients>().metaTube, get()) }
    single { TmdbMetadataClient(get<MetadataHttpClients>().tmdb, get()) }
    single<MediaMetadataResolver> {
        val settingsRepo: SettingsRepository = get()
        val providers: List<MetadataProvider> = listOf(
            MikanMetadataProvider(get(), get()),
            BangumiMetadataProvider(get()),
            // TMDB takes priority for video when configured; IMDb is the fallback.
            TmdbMetadataProvider(get()),
            ImdbMetadataProvider(get()),
            MetaTubeMetadataProvider(
                metaTubeClient = get(),
                configProvider = {
                    val s = settingsRepo.settings.first()
                    s.metaTubeBaseUrl to s.metaTubeToken
                },
            ),
        )
        DefaultMediaMetadataResolver(
            providers = providers,
            runtimeConfigProvider = {
                val s = settingsRepo.settings.first()
                dev.koft.veladl.data.media.ScraperRuntimeConfig(
                    metaTubeBaseUrl = s.metaTubeBaseUrl,
                    metaTubeToken = s.metaTubeToken,
                    bangumiBaseUrl = s.bangumiBaseUrl,
                    bangumiToken = s.bangumiToken,
                    imdbCinemetaBaseUrl = s.imdbCinemetaBaseUrl,
                    tmdbBaseUrl = s.tmdbBaseUrl,
                    tmdbApiKey = s.tmdbApiKey,
                )
            },
        )
    }
    single { SearchMediaEnricher(get()) }
    single { TaskMediaScraper(get()) }

    single { TorrentEngineManager(AndroidTorrentPlatformEnv(androidContext()), get()) }
    single {
        EngineRegistry().apply {
            register(get<TorrentEngineManager>())
        }
    }
    single {
        val appContext = androidContext()
        EnginePluginManager(
            context = appContext,
            httpClient = get(),
            json = get(),
            settingsRepository = get(),
            onBeforeRestart = {
                appContext.stopService(Intent(appContext, TorrentForegroundService::class.java))
                get<CastSessionManager>().stopAll()
                get<LocalStreamServer>().stop()
                get<EngineRegistry>().stopAll()
            },
        )
    }
    single<TorrentMetadataPort> {
        val registry: EngineRegistry = get()
        object : TorrentMetadataPort {
            override suspend fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMetadata> {
                val cap = registry.defaultTorrentCapability()
                    ?: return Result.failure(IllegalStateException("没有可用的种子解析引擎"))
                return cap.parseTorrentBytes(bytes)
            }

            override suspend fun fetchMagnetMetadata(
                magnetUri: String,
                timeoutMs: Long,
            ): Result<ParsedTorrentMetadata> {
                val cap = registry.defaultTorrentCapability()
                    ?: return Result.failure(IllegalStateException("没有可用的磁力解析引擎"))
                return cap.fetchMagnetMetadata(magnetUri, timeoutMs)
            }
        }
    }
    single {
        LinkResolverRegistry(
            initialResolvers = listOf(
                MagnetLinkResolver(),
                LocalTorrentLinkResolver(),
                RemoteTorrentLinkResolver(get()),
                DirectHttpLinkResolver(),
            ),
        )
    }
    single {
        DownloadLinkResolverPipeline(
            registry = get(),
            metadataPort = get(),
            remoteTorrentFetcher = get(),
        )
    }
    single<NetworkMonitor> { AndroidNetworkMonitor(androidContext()) }
    single {
        val ctx = androidContext()
        DownloadTaskManager(
            taskRepository = get(),
            engineRegistry = get(),
            downloadDirResolver = { resolveAndroidDownloadDirectory(ctx, dev.koft.veladl.domain.model.DownloadStorageMode.PRIVATE) },
            settingsRepository = get(),
            downloadDirForMode = { mode -> resolveAndroidDownloadDirectory(ctx, mode) },
            subtitleCacheDirProvider = { File(ctx.filesDir, "subtitles") },
        )
    }
    single<DownloadTaskController> { get<DownloadTaskManager>() }
    single<PlatformServices> {
        AndroidPlatformServices(
            appContext = androidContext(),
            downloadTaskManager = get(),
            localStreamServer = get(),
            networkMonitor = get(),
            cellularDownloadGuard = get(),
            backupPort = get(),
            enginePluginManager = get(),
            appUpdatePort = get(),
        )
    }
    single { LocalStreamServer(get(), get(), get()) }
    single { LanStreamServer(get(), get(), get()) }
    single { SsdpDiscovery(androidContext()) }
    single<CastController> { DlnaCastController() }
    single { CastSessionManager(get(), get(), get()) }
    single { XunleiSubtitleClient(get(), get()) }
    single {
        val settingsRepo: SettingsRepository = get()
        OpenSubtitlesClient(
            okHttpClient = get(),
            json = get(),
            configProvider = {
                val s = settingsRepo.settings.first()
                OpenSubtitlesConfig(
                    authMode = OpenSubtitlesAuthMode.resolve(
                        raw = s.openSubtitlesAuthMode,
                        username = s.openSubtitlesUsername,
                        password = s.openSubtitlesPassword,
                    ),
                    apiKey = s.openSubtitlesApiKey,
                    username = s.openSubtitlesUsername,
                    password = s.openSubtitlesPassword,
                )
            },
            userAgent = "velaDL v${dev.koft.veladl.BuildConfig.VERSION_NAME}",
        )
    }
    single {
        val settingsRepo: SettingsRepository = get()
        AssrtSubtitleClient(
            okHttpClient = get(),
            json = get(),
            tokenProvider = { settingsRepo.settings.first().assrtApiToken },
            userAgent = "velaDL v${dev.koft.veladl.BuildConfig.VERSION_NAME}",
        )
    }
    single { XunleiHeatmapClient(get(), get()) }
    single { AppToastController() }
    single { AppNoticeChannel() }
    single { CellularDownloadGuard(get(), get(), get(), get(), get()) }
    single { TrackerAutoSyncer.fromEngineRegistry(get(), get(), get()) }

    viewModel { SearchViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { TasksViewModel(get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
}
