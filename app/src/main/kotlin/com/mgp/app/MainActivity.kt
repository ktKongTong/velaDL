package com.mgp.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.service.TorrentForegroundService
import com.mgp.app.ui.navigation.MgpAppShell
import com.mgp.app.ui.theme.MgpTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {

    private val settingsRepository: SettingsRepository by inject()
    private val taskRepository: TaskRepository by inject()
    private var pendingMagnetUri by mutableStateOf<String?>(null)

    private val requestNotificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureMagnetIntent(intent)
        maybeRequestNotificationsPermission()
        resumeActiveTasksOnLaunch()

        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            MgpTheme(
                darkTheme = isSystemInDarkTheme(),
                dynamicColor = settings.dynamicColorEnabled,
            ) {
                MgpAppShell(
                    pendingMagnetUri = pendingMagnetUri,
                    onConsumePendingMagnet = { pendingMagnetUri = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureMagnetIntent(intent)
    }

    private fun captureMagnetIntent(intent: Intent?) {
        val data = intent?.dataString?.trim()
        if (!data.isNullOrBlank() && data.startsWith("magnet:", ignoreCase = true)) {
            pendingMagnetUri = data
        }
    }

    private fun resumeActiveTasksOnLaunch() {
        lifecycleScope.launch {
            val hasActive = taskRepository.getAllTasks().any {
                it.status in setOf(
                    TaskStatus.PARSING,
                    TaskStatus.WAITING,
                    TaskStatus.DOWNLOADING,
                    TaskStatus.PLAYABLE,
                    TaskStatus.STREAMING,
                )
            }
            if (hasActive) {
                TorrentForegroundService.ensureRunning(this@MainActivity)
            }
        }
    }

    private fun maybeRequestNotificationsPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
