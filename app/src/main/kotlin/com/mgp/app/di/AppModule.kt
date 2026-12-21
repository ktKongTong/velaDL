package com.mgp.app.di

import androidx.room.Room
import com.mgp.app.data.local.AppDatabase
import com.mgp.app.data.prefs.SettingsDataStore
import com.mgp.app.data.remote.ApiBayAdapter
import com.mgp.app.data.remote.NyaaRssAdapter
import com.mgp.app.data.remote.TorrentSourceAdapter
import com.mgp.app.data.remote.TorznabRssAdapter
import com.mgp.app.data.remote.YtsAdapter
import com.mgp.app.data.repository.SearchRepositoryImpl
import com.mgp.app.data.repository.SettingsRepositoryImpl
import com.mgp.app.data.repository.TaskRepositoryImpl
import com.mgp.app.domain.repository.SearchRepository
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.torrent.TorrentEngineManager
import com.mgp.app.ui.screens.SearchViewModel
import com.mgp.app.ui.screens.SettingsViewModel
import com.mgp.app.ui.screens.TasksViewModel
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
 * version is 2.4.0"). Room KSP 2.3.16 compiles cleanly on Kotlin 2.5.0.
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
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    single {
        Room.databaseBuilder(androidContext(), AppDatabase::class.java, "mgp.db").build()
    }

    single { get<AppDatabase>().downloadTaskDao() }

    single { SettingsDataStore(androidContext(), get()) }

    single<List<TorrentSourceAdapter>> {
        listOf(
            ApiBayAdapter(get(), get()),
            YtsAdapter(get(), get()),
            NyaaRssAdapter(get()),
            TorznabRssAdapter(get()),
        )
    }

    single<SearchRepository> { SearchRepositoryImpl(get()) }
    single<TaskRepository> { TaskRepositoryImpl(get()) }
    single<SettingsRepository> { SettingsRepositoryImpl(get()) }

    single { TorrentEngineManager(androidContext()) }
    single { LocalStreamServer() }

    viewModel { SearchViewModel(get(), get()) }
    viewModel { TasksViewModel(get(), get()) }
    viewModel { SettingsViewModel(get()) }
}
