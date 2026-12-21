package com.mgp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.ui.navigation.MgpAppShell
import com.mgp.app.ui.theme.MgpTheme
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {

    private val settingsRepository: SettingsRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            MgpTheme(
                darkTheme = isSystemInDarkTheme(),
                dynamicColor = settings.dynamicColorEnabled,
            ) {
                MgpAppShell()
            }
        }
    }
}
