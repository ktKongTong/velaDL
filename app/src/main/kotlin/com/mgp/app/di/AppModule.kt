package com.mgp.app.di

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.mgp.app.data.local.AppDatabase
import com.mgp.app.data.media.DefaultMediaMetadataResolver
import com.mgp.app.data.media.MediaMetadataResolver
import com.mgp.app.data.media.SearchMediaEnricher
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.AcgRipRssAdapter
import com.mgp.app.data.remote.ApiBayAdapter
import com.mgp.app.data.remote.BangumiApiClient
import com.mgp.app.data.remote.KnabenAdapter
import com.mgp.app.data.remote.MikanMetadataClient
import com.mgp.app.data.remote.MikanRssAdapter
import com.mgp.app.data.remote.NyaaRssAdapter
import com.mgp.app.data.remote.TorrentSourceAdapter
import com.mgp.app.data.remote.TorrentsCsvAdapter
import com.mgp.app.data.remote.TorznabRssAdapter
import com.mgp.app.data.remote.TpbHtmlAdapter
import com.mgp.app.data.remote.YtsAdapter
import com.mgp.app.data.repository.SearchRepositoryImpl
import com.mgp.app.data.repository.SettingsRepositoryImpl
import com.mgp.app.data.repository.TaskRepositoryImpl
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.download.HttpDownloadProvider
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.torrent.AnacrolixEngineManager
import com.mgp.app.torrent.TorrentEngineManager
import com.mgp.app.torrent.TorrentEngineRouter
import com.mgp.app.ui.screens.SearchViewModel
import com.mgp.app.ui.screens.SettingsViewModel
import com.mgp.app.ui.screens.TasksViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.util.concurrent.TimeUnit

/**
 * Koin DI container for mgp.
 *
 * Uses Koin 4.2.2 instead of Dagger/Hilt 2.61 because Hilt's `hiltJavaCompileDebug` processor
 * currently embeds `kotlin-metadata-jvm` supporting up to Kotlin 2.4.0 metadata and fails on
 * Kotlin 2.5.0 bytecode ("Provided Metadata instance has version 2.5.0, while maximum supported
 * version is 2.4.0"). Room3 KSP 2.3.16 compiles cleanly on Kotlin 2.5.0.
 */
val appModule = module {
    single {
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }

    single {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    single {
        Room.databaseBuilder<AppDatabase>(
            context = androidContext(),
            name = androidContext().getDatabasePath("mgp.db").absolutePath,
        )
            .setDriver(AndroidSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(AppDatabase.MIGRATION_3_4)
            .fallbackToDestructiveMigration(true)
            .build()
    }

    single { get<AppDatabase>().downloadTaskDao() }

    single { SettingsDataStore(androidContext(), get()) }

    single<List<TorrentSourceAdapter>> {
        listOf(
            KnabenAdapter(get(), get()),
            TorrentsCsvAdapter(get(), get()),
            ApiBayAdapter(get(), get()),
            YtsAdapter(get(), get()),
            NyaaRssAdapter(get()),
            MikanRssAdapter(get()),
            AcgRipRssAdapter(get()),
            TpbHtmlAdapter(get()),
            TorznabRssAdapter(get()),
        )
    }

    single<SearchRepository> { SearchRepositoryImpl(get()) }
    single<TaskRepository> { TaskRepositoryImpl(get()) }
    single<SettingsRepository> { SettingsRepositoryImpl(get()) }

    single { MikanMetadataClient(get()) }
    single { BangumiApiClient(get(), get()) }
    single<MediaMetadataResolver> { DefaultMediaMetadataResolver(get(), get()) }
    single { SearchMediaEnricher(get()) }

    single { TorrentEngineManager(androidContext(), get()) }
    single { AnacrolixEngineManager(androidContext(), get()) }
    single { TorrentEngineRouter(get(), get()) }
    single { HttpDownloadProvider(androidContext(), get()) }
    single { DownloadTaskManager(androidContext(), get(), get(), get(), get()) }
    single { LocalStreamServer(get(), get(), get()) }

    viewModel { SearchViewModel(androidContext(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { TasksViewModel(androidContext(), get(), get(), get(), get(), get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get()) }
}
