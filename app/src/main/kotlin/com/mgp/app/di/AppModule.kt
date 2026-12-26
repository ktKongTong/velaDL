package com.mgp.app.di

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.mgp.app.data.local.AppDatabase
import com.mgp.app.data.media.DefaultMediaMetadataResolver
import com.mgp.app.data.media.MediaMetadataResolver
import com.mgp.app.data.media.MetadataProvider
import com.mgp.app.data.media.SearchMediaEnricher
import com.mgp.app.data.media.TaskMediaScraper
import com.mgp.app.data.plugin.ImageRequestPolicy
import com.mgp.app.data.plugin.PluginManager
import com.mgp.app.data.plugin.PluginRegistry
import com.mgp.app.data.plugin.QuickJsPluginRuntime
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.DynamicAppProxySelector
import com.mgp.app.data.remote.TorrentFileClient
import com.mgp.app.data.remote.TrackerListClient
import com.mgp.app.data.remote.createAppHttpClient
import com.mgp.app.data.update.AppUpdateChecker
import com.mgp.app.data.remote.metadata.BangumiApiClient
import com.mgp.app.data.remote.metadata.BangumiMetadataProvider
import com.mgp.app.data.remote.metadata.ImdbMetadataClient
import com.mgp.app.data.remote.metadata.ImdbMetadataProvider
import com.mgp.app.data.remote.metadata.MetaTubeApiClient
import com.mgp.app.data.remote.metadata.TmdbMetadataClient
import com.mgp.app.data.remote.metadata.TmdbMetadataProvider
import com.mgp.app.data.remote.metadata.MetaTubeMetadataProvider
import com.mgp.app.data.remote.metadata.MetadataHttpClients
import com.mgp.app.data.remote.metadata.MikanMetadataClient
import com.mgp.app.data.remote.metadata.MikanMetadataProvider
import com.mgp.app.data.repository.SearchRepositoryImpl
import com.mgp.app.data.repository.SettingsRepositoryImpl
import com.mgp.app.data.repository.TaskRepositoryImpl
import com.mgp.app.domain.event.AppNoticeChannel
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.domain.resolver.RemoteTorrentFetcher
import com.mgp.app.domain.resolver.TorrentMetadataPort
import com.mgp.app.download.CellularDownloadGuard
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.engine.EngineRegistry
import com.mgp.app.network.AndroidNetworkMonitor
import com.mgp.app.network.NetworkMonitor
import com.mgp.app.resolver.DirectHttpLinkResolver
import com.mgp.app.resolver.DownloadLinkResolverPipeline
import com.mgp.app.resolver.LinkResolverRegistry
import com.mgp.app.resolver.LocalTorrentLinkResolver
import com.mgp.app.resolver.MagnetLinkResolver
import com.mgp.app.resolver.RemoteTorrentLinkResolver
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.domain.model.ParsedTorrentMetadata
import com.mgp.app.torrent.ExternalEngineManager
import com.mgp.app.torrent.TorrentEngineManager
import com.mgp.app.ui.screens.SearchViewModel
import com.mgp.app.ui.screens.SettingsViewModel
import com.mgp.app.ui.screens.TasksViewModel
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
import com.mgp.app.ui.components.AppToastController

/**
 * Koin DI container for mgp.
 */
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
            name = androidContext().getDatabasePath("mgp.db").absolutePath,
        )
            .setDriver(AndroidSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigration(true)
            .build()
    }

    single { get<AppDatabase>().downloadTaskDao() }

    single { PluginRegistry() }
    single<ImageRequestPolicy> { get<PluginRegistry>() }
    single { QuickJsPluginRuntime(get(), get()) }
    single { PluginManager(get(), get(), get(), get()) }
    single { TrackerListClient(get()) }
    single { TorrentFileClient(get()) }
    single<RemoteTorrentFetcher> { get<TorrentFileClient>() }
    single { AppUpdateChecker(get(), get(), get()) }

    single { SettingsDataStore(androidContext(), get(), get()) }

    single<SearchRepository> {
        SearchRepositoryImpl(
            pluginManager = get(),
        )
    }
    single<TaskRepository> { TaskRepositoryImpl(get()) }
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
                com.mgp.app.data.media.ScraperRuntimeConfig(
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

    single { TorrentEngineManager(androidContext(), get()) }
    single { ExternalEngineManager(androidContext(), get()) }
    // anacrolix not registered until libgojni.so packages libc++_shared.so.
    single {
        EngineRegistry().apply {
            register(get<ExternalEngineManager>())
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
    single<NetworkMonitor> { AndroidNetworkMonitor(androidContext()) }
    single { DownloadTaskManager(androidContext(), get(), get(), get()) }
    single { LocalStreamServer(get(), get(), get()) }
    single { AppToastController() }
    single { AppNoticeChannel() }
    single { CellularDownloadGuard(get(), get(), get(), get(), get()) }

    viewModel { SearchViewModel(androidContext(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { TasksViewModel(androidContext(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { SettingsViewModel(androidContext(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
}
