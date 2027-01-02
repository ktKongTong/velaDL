package dev.koft.veladl.desktop.di

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.koft.veladl.data.backup.SharedBackupService
import dev.koft.veladl.data.backup.WebDavClient
import dev.koft.veladl.data.engineplugin.SharedEnginePluginManager
import dev.koft.veladl.data.local.AppDatabase
import dev.koft.veladl.data.local.MIGRATION_7_8
import dev.koft.veladl.data.media.DefaultMediaMetadataResolver
import dev.koft.veladl.data.media.MediaMetadataResolver
import dev.koft.veladl.data.media.MetadataProvider
import dev.koft.veladl.data.media.ScraperRuntimeConfig
import dev.koft.veladl.data.media.SearchMediaEnricher
import dev.koft.veladl.data.media.TaskMediaScraper
import dev.koft.veladl.data.plugin.ImageRequestPolicy
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.plugin.QuickJsPluginRuntime
import dev.koft.veladl.data.prefs.SettingsDataStore
import dev.koft.veladl.data.remote.DynamicAppProxySelector
import dev.koft.veladl.data.remote.TorrentFileClient
import dev.koft.veladl.data.remote.TrackerAutoSyncer
import dev.koft.veladl.data.remote.TrackerListClient
import dev.koft.veladl.data.remote.createAppHttpClient
import dev.koft.veladl.data.remote.metadata.BangumiApiClient
import dev.koft.veladl.data.remote.metadata.BangumiMetadataProvider
import dev.koft.veladl.data.remote.metadata.ImdbMetadataClient
import dev.koft.veladl.data.remote.metadata.ImdbMetadataProvider
import dev.koft.veladl.data.remote.metadata.MetaTubeApiClient
import dev.koft.veladl.data.remote.metadata.MetaTubeMetadataProvider
import dev.koft.veladl.data.remote.metadata.MetadataHttpClients
import dev.koft.veladl.data.remote.metadata.MikanMetadataClient
import dev.koft.veladl.data.remote.metadata.MikanMetadataProvider
import dev.koft.veladl.data.remote.metadata.TmdbMetadataClient
import dev.koft.veladl.data.remote.metadata.TmdbMetadataProvider
import dev.koft.veladl.data.repository.SearchRepositoryImpl
import dev.koft.veladl.data.repository.SettingsRepositoryImpl
import dev.koft.veladl.data.repository.TaskRepositoryImpl
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.data.update.selectPreferredDesktopAsset
import dev.koft.veladl.desktop.data.DesktopBundledPluginSource
import dev.koft.veladl.desktop.data.createDesktopSettingsDataStore
import dev.koft.veladl.desktop.engine.DesktopTorrentPlatformEnv
import dev.koft.veladl.desktop.engine.JvmEnginePluginAdapter
import dev.koft.veladl.desktop.platform.DesktopAppRestartController
import dev.koft.veladl.desktop.platform.DesktopPlatformInfo
import dev.koft.veladl.desktop.platform.DesktopPlatformPaths
import dev.koft.veladl.desktop.platform.DesktopPlatformServices
import dev.koft.veladl.desktop.update.DesktopAppUpdatePort
import dev.koft.veladl.domain.event.AppNoticeChannel
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
import dev.koft.veladl.domain.repository.SearchRepository
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.domain.resolver.RemoteTorrentFetcher
import dev.koft.veladl.domain.resolver.TorrentMetadataPort
import dev.koft.veladl.download.DownloadTaskController
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.torrent.TorrentEngineManager
import dev.koft.veladl.player.AssrtSubtitleClient
import dev.koft.veladl.player.OpenSubtitlesAuthMode
import dev.koft.veladl.player.OpenSubtitlesClient
import dev.koft.veladl.player.OpenSubtitlesConfig
import dev.koft.veladl.resolver.DirectHttpLinkResolver
import dev.koft.veladl.resolver.DownloadLinkResolverPipeline
import dev.koft.veladl.resolver.LinkResolverRegistry
import dev.koft.veladl.resolver.LocalTorrentLinkResolver
import dev.koft.veladl.resolver.MagnetLinkResolver
import dev.koft.veladl.resolver.RemoteTorrentLinkResolver
import dev.koft.veladl.ui.components.AppToastController
import dev.koft.veladl.ui.platform.AppUpdatePort
import dev.koft.veladl.ui.platform.BackupPort
import dev.koft.veladl.ui.platform.PlatformServices
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.ui.screens.SearchViewModel
import dev.koft.veladl.ui.screens.SettingsViewModel
import dev.koft.veladl.ui.screens.TasksViewModel
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Koin dependency graph for the Compose Multiplatform Desktop host.
 * Reuses velaDL's shared domain, Room3 schema, QuickJS runtime, resolvers,
 * metadata providers, and engine registry directly.
 */
fun createDesktopModule(platformInfo: DesktopPlatformInfo = DesktopPlatformPaths.currentInfo()) = module {
    single { platformInfo }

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
        val dbFile = DesktopPlatformPaths.databaseFile(get<DesktopPlatformInfo>().appDataDir)
        dbFile.parentFile?.mkdirs()
        Room.databaseBuilder<AppDatabase>(name = dbFile.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIGRATION_7_8)
            .build()
    }
    single { get<AppDatabase>().downloadTaskDao() }
    single { get<AppDatabase>().playbackHistoryDao() }

    single { PluginRegistry() }
    single<ImageRequestPolicy> { get<PluginRegistry>() }
    single { DesktopBundledPluginSource() }
    single { QuickJsPluginRuntime(get(), get()) }
    single { PluginManager(get(), get(), get(), get()) }
    single { PluginIndexClient(get(), get(), get()) }

    single {
        val info = get<DesktopPlatformInfo>()
        createDesktopSettingsDataStore(
            storageFile = DesktopPlatformPaths.preferencesFile(info.appDataDir),
            json = get(),
            pluginRegistry = get(),
        )
    }
    single<SettingsRepository> { SettingsRepositoryImpl(get<SettingsDataStore>()) }

    single<SearchRepository> { SearchRepositoryImpl(get()) }
    single<TaskRepository> { TaskRepositoryImpl(get(), get()) }

    single { TrackerListClient(get()) }
    single { TorrentFileClient(get()) }
    single<RemoteTorrentFetcher> { get<TorrentFileClient>() }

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
        val settingsRepo: SettingsRepository = get()
        ImdbMetadataClient(
            suggestionApi = get<MetadataHttpClients>().imdbSuggestion,
            cinemetaApi = get<MetadataHttpClients>().cinemeta,
            json = get(),
            cinemetaBaseUrlProvider = { settingsRepo.settings.first().imdbCinemetaBaseUrl },
        )
    }
    single { MetaTubeApiClient(get<MetadataHttpClients>().metaTube, get()) }
    single { TmdbMetadataClient(get<MetadataHttpClients>().tmdb, get()) }
    single<MediaMetadataResolver> {
        val settingsRepo: SettingsRepository = get()
        val providers: List<MetadataProvider> = listOf(
            MikanMetadataProvider(get(), get()),
            BangumiMetadataProvider(get()),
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
                ScraperRuntimeConfig(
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

    single {
        val info = get<DesktopPlatformInfo>()
        val cacheDir = File(info.appDataDir, "cache").apply { mkdirs() }
        TorrentEngineManager(
            env = DesktopTorrentPlatformEnv(
                appDataDir = info.appDataDir,
                cacheDir = cacheDir,
                downloadDirProvider = { info.defaultDownloadDir.apply { mkdirs() } },
            ),
            settingsRepository = get(),
        )
    }
    single {
        EngineRegistry().apply {
            register(get<TorrentEngineManager>())
        }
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
    single {
        val info = get<DesktopPlatformInfo>()
        DownloadTaskManager(
            taskRepository = get(),
            engineRegistry = get(),
            downloadDirResolver = {
                info.defaultDownloadDir.apply { mkdirs() }
            },
            settingsRepository = get(),
            subtitleCacheDirProvider = { File(info.appDataDir, "subtitles") },
        )
    }
    single<DownloadTaskController> { get<DownloadTaskManager>() }
    single { LocalStreamServer(get(), get(), get()) }
    single { TrackerAutoSyncer.fromEngineRegistry(get(), get(), get()) }
    single { AppToastController() }
    single { AppNoticeChannel() }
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
            userAgent = "velaDL v${VelaAppBuildInfo.current.versionName}",
        )
    }
    single {
        val settingsRepo: SettingsRepository = get()
        AssrtSubtitleClient(
            okHttpClient = get(),
            json = get(),
            tokenProvider = { settingsRepo.settings.first().assrtApiToken },
            userAgent = "velaDL v${VelaAppBuildInfo.current.versionName}",
        )
    }
    single {
        val info = get<DesktopPlatformInfo>()
        AppUpdateChecker(
            okHttpClient = get(),
            json = get(),
            settingsRepository = get(),
            currentVersionName = VelaAppBuildInfo.current.versionName,
            currentReleaseTag = VelaAppBuildInfo.current.releaseTag,
            assetSelector = { assets ->
                selectPreferredDesktopAsset(assets, osName = info.osName, arch = info.arch)
            },
            allowReleaseWithoutAsset = true,
        )
    }
    single<AppUpdatePort> {
        val info = get<DesktopPlatformInfo>()
        DesktopAppUpdatePort(
            checker = get(),
            okHttpClient = get(),
            updatesDir = File(info.appDataDir, "cache/updates"),
        )
    }
    single {
        val info = get<DesktopPlatformInfo>()
        SharedEnginePluginManager(
            rootDirProvider = { File(info.appDataDir, SharedEnginePluginManager.ROOT_DIR_NAME) },
            httpClient = get(),
            json = get(),
            settingsRepository = get(),
            adapter = JvmEnginePluginAdapter(
                platformInfo = info,
                hostVersionCode = VelaAppBuildInfo.current.versionCode,
            ),
        )
    }
    single { WebDavClient(get()) }
    single<BackupPort> {
        val info = get<DesktopPlatformInfo>()
        val bundled = get<DesktopBundledPluginSource>()
        val pluginManager = get<PluginManager>()
        SharedBackupService(
            json = get(),
            settingsDataStore = get(),
            pluginRegistry = get(),
            webDavClient = get(),
            appPackage = "dev.koft.veladl.desktop",
            appVersionProvider = { VelaAppBuildInfo.current.versionName },
            ensurePluginsInitialized = {
                pluginManager.ensureInitialized(
                    storageDir = DesktopPlatformPaths.pluginsStorageDir(info.appDataDir),
                    bundled = bundled,
                )
            },
        )
    }
    single { DesktopAppRestartController() }
    single<PlatformServices> {
        DesktopPlatformServices(
            platformInfo = get(),
            bundledPlugins = get(),
            taskManager = get(),
            streamServer = get(),
            enginePluginManager = get(),
            restartController = get(),
            backupPort = get(),
            appUpdatePort = get(),
        )
    }

    viewModel { SearchViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { TasksViewModel(get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
}
