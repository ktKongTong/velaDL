package com.mgp.app

import android.app.Application
import com.mgp.app.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class MgpApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@MgpApplication)
            modules(appModule)
        }
    }
}
