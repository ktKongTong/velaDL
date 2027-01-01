package dev.koft.veladl

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.intent.IncomingIntentParser
import dev.koft.veladl.intent.PendingExternalInput
import dev.koft.veladl.service.TorrentForegroundService
import dev.koft.veladl.ui.navigation.VelaAppShell
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.PlatformIncomingInput
import dev.koft.veladl.ui.platform.rememberAndroidPlatformActions
import dev.koft.veladl.ui.theme.VelaTheme
import dev.koft.veladl.ui.theme.ThemePresetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {

    private val settingsRepository: SettingsRepository by inject()
    private val taskRepository: TaskRepository by inject()
    private var pendingExternalInput by mutableStateOf<PendingExternalInput?>(null)

    private val requestNotificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        maybeRequestAllFilesAccessPermission()
    }

    private val requestLegacyStoragePermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Match the window background to the persisted theme before the first Compose frame draws.
        window.setBackgroundDrawable(
            ColorDrawable(ThemePresetStore.resolveWindowBackgroundColor()),
        )
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            captureExternalIntent(intent)
            maybeRequestStartupPermissions()
        }
        resumeActiveTasksOnLaunch()

        val initialDynamicColor = ThemePresetStore.readDynamicColorEnabledSync()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings(dynamicColorEnabled = initialDynamicColor),
            )
            val effectiveDynamicColor = settings.dynamicColorEnabled
            LaunchedEffect(effectiveDynamicColor) {
                ThemePresetStore.mirrorDynamicColorEnabled(effectiveDynamicColor)
            }
            val platformActions = rememberAndroidPlatformActions()
            var resolvedPlatformInput by remember { mutableStateOf<PlatformIncomingInput?>(null) }
            LaunchedEffect(pendingExternalInput) {
                val input = pendingExternalInput ?: run {
                    resolvedPlatformInput = null
                    return@LaunchedEffect
                }
                resolvedPlatformInput = when (input) {
                    is PendingExternalInput.Magnet -> PlatformIncomingInput.Magnet(input.uri, input.nonce)
                    is PendingExternalInput.RemoteTorrent -> PlatformIncomingInput.RemoteTorrent(input.url, input.nonce)
                    is PendingExternalInput.RawLinkInput -> PlatformIncomingInput.RawLinkInput(input.text, input.nonce)
                    is PendingExternalInput.TorrentContent -> {
                        val bytes = withContext(Dispatchers.IO) {
                            runCatching {
                                contentResolver.openInputStream(input.uri)?.use { it.readBytes() }
                            }.getOrNull()
                        }
                        if (bytes != null) {
                            PlatformIncomingInput.TorrentBytes(
                                name = input.uri.lastPathSegment.orEmpty().ifBlank { "torrent" },
                                bytes = bytes,
                                uriString = input.uri.toString(),
                                nonce = input.nonce,
                            )
                        } else {
                            null
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalPlatformActions provides platformActions) {
                VelaTheme(
                    darkTheme = isSystemInDarkTheme(),
                    dynamicColor = effectiveDynamicColor,
                ) {
                    VelaAppShell(
                        pendingExternalInput = resolvedPlatformInput,
                        onConsumePendingExternalInput = {
                            pendingExternalInput = null
                            resolvedPlatformInput = null
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureExternalIntent(intent)
    }

    private fun captureExternalIntent(intent: Intent?) {
        val parsed = IncomingIntentParser.fromIntent(intent)
        if (parsed != null) {
            pendingExternalInput = parsed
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

    private fun maybeRequestStartupPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        maybeRequestAllFilesAccessPermission()
    }

    private fun maybeRequestAllFilesAccessPermission() {
        if (DownloadTaskManager.hasPublicStorageAccess(this)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { startActivity(appIntent) }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        } else {
            requestLegacyStoragePermissions.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
            )
        }
    }
}
