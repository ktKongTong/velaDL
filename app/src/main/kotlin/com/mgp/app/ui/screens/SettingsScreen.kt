package com.mgp.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.ui.screens.settings.AddManualTrackerDialog
import com.mgp.app.ui.screens.settings.AddSourceDialog
import com.mgp.app.ui.screens.settings.AppearanceSectionCard
import com.mgp.app.ui.screens.settings.BatchEditTrackersDialog
import com.mgp.app.ui.screens.settings.CloudSeedDialog
import com.mgp.app.ui.screens.settings.DarkModeDialog
import com.mgp.app.ui.screens.settings.DhtBootstrapDialog
import com.mgp.app.ui.screens.settings.DownloadSectionCard
import com.mgp.app.ui.screens.settings.EditSourceDialog
import com.mgp.app.ui.screens.settings.MaxConcurrentDialog
import com.mgp.app.ui.screens.settings.MaxConnectionsDialog
import com.mgp.app.ui.screens.settings.NetworkDiscoverySectionCard
import com.mgp.app.ui.screens.settings.ResetSourcesDialog
import com.mgp.app.ui.screens.settings.SettingsSectionHeader
import com.mgp.app.ui.screens.settings.SettingsTonalCard
import com.mgp.app.ui.screens.settings.SettingsValueRow
import com.mgp.app.ui.screens.settings.SourcesManagerSheet
import com.mgp.app.ui.screens.settings.SpeedLimitsDialog
import com.mgp.app.ui.screens.settings.StorageLocationDialog
import com.mgp.app.ui.screens.settings.StreamingSectionCard
import com.mgp.app.ui.screens.settings.StreamingStrategyDialog
import com.mgp.app.ui.screens.settings.ThemePresetDialog
import com.mgp.app.ui.screens.settings.TorrentEngineDialog
import com.mgp.app.ui.screens.settings.TrackerListDialog
import com.mgp.app.ui.theme.ThemePresetStore
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val selectedThemePreset by ThemePresetStore.preset.collectAsStateWithLifecycle()
    val selectedDarkMode by ThemePresetStore.darkMode.collectAsStateWithLifecycle()
    val defaultSourcesById = remember { AppSettings.defaultSources().associateBy { it.id } }

    var hasAllFilesAccess by remember { mutableStateOf(DownloadTaskManager.hasPublicStorageAccess(context)) }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        hasAllFilesAccess = DownloadTaskManager.hasPublicStorageAccess(context)
    }

    fun requestPublicStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            runCatching { context.startActivity(intent) }.onFailure {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else if (!hasAllFilesAccess) {
            legacyStorageLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
            )
        } else {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
        }
    }

    var showSourcesSheet by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<SearchSource?>(null) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var showResetSourcesDialog by remember { mutableStateOf(false) }
    var showTorrentEngineDialog by remember { mutableStateOf(false) }
    var showStorageLocationDialog by remember { mutableStateOf(false) }
    var showMaxConcurrentDialog by remember { mutableStateOf(false) }
    var showSpeedLimitsDialog by remember { mutableStateOf(false) }
    var showStreamingStrategyDialog by remember { mutableStateOf(false) }
    var showCloudSeedDialog by remember { mutableStateOf(false) }
    var showMaxConnectionsDialog by remember { mutableStateOf(false) }
    var showDhtBootstrapDialog by remember { mutableStateOf(false) }
    var showTrackerListDialog by remember { mutableStateOf(false) }
    var showAddManualTrackerDialog by remember { mutableStateOf(false) }
    var showBatchEditTrackersDialog by remember { mutableStateOf(false) }
    var showDarkModeDialog by remember { mutableStateOf(false) }
    var showThemePresetDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAllFilesAccess = DownloadTaskManager.hasPublicStorageAccess(context)
                viewModel.refreshDhtStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val topInset = contentPadding.calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(
                top = topInset + 8.dp,
                bottom = contentPadding.calculateBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }

            item { SettingsSectionHeader(title = "搜索") }
            item {
                val enabledCount = settings.sources.count { it.enabled }
                SettingsTonalCard(verticalSpacing = 0, contentPaddingVertical = 6) {
                    SettingsValueRow(
                        title = "搜索源",
                        value = "$enabledCount/${settings.sources.size}",
                        onClick = { showSourcesSheet = true },
                    )
                }
            }

            item { SettingsSectionHeader(title = "下载") }
            item {
                DownloadSectionCard(
                    settings = settings,
                    hasAllFilesAccess = hasAllFilesAccess,
                    onEditTorrentEngine = { showTorrentEngineDialog = true },
                    onEditStorageLocation = { showStorageLocationDialog = true },
                    onRequestStoragePermission = ::requestPublicStoragePermission,
                    onEditMaxConcurrent = { showMaxConcurrentDialog = true },
                    onEditSpeedLimits = { showSpeedLimitsDialog = true },
                    onToggleSequentialStreaming = viewModel::setSequentialStreaming,
                )
            }

            item { SettingsSectionHeader(title = "流式与加速") }
            item {
                StreamingSectionCard(
                    settings = settings,
                    onEditStreamingStrategy = { showStreamingStrategyDialog = true },
                    onToggleWebSeed = viewModel::setWebSeedEnabled,
                    onEditCloudSeed = { showCloudSeedDialog = true },
                )
            }

            item { SettingsSectionHeader(title = "网络与发现") }
            item {
                NetworkDiscoverySectionCard(
                    settings = settings,
                    networkDiagnostics = uiState.networkDiagnostics,
                    dhtRunning = uiState.dhtRunning,
                    dhtNodes = uiState.dhtNodes,
                    isSyncingTrackerList = uiState.isSyncingTrackerList,
                    trackerSyncMessage = uiState.trackerSyncMessage,
                    onEditMaxConnections = { showMaxConnectionsDialog = true },
                    onToggleIpv6 = { enabled ->
                        viewModel.setIpv6Mode(if (enabled) Ipv6Mode.AUTO else Ipv6Mode.IPV4_ONLY)
                    },
                    onTogglePreferTcpSpeed = viewModel::setPreferTcpSpeed,
                    onToggleEnableUtp = viewModel::setEnableUtp,
                    onToggleForceEncryption = viewModel::setForceEncryption,
                    onToggleDht = viewModel::setDhtEnabled,
                    onEditDhtBootstrap = { showDhtBootstrapDialog = true },
                    onEditTrackerList = { showTrackerListDialog = true },
                    onSyncTrackerList = { viewModel.syncTrackerList() },
                    onOpenManualTrackers = {
                        if (settings.customTrackers.isEmpty()) {
                            showAddManualTrackerDialog = true
                        } else {
                            showBatchEditTrackersDialog = true
                        }
                    },
                    onResetDefaults = viewModel::resetDownloadParameters,
                )
            }

            item { SettingsSectionHeader(title = "外观") }
            item {
                AppearanceSectionCard(
                    selectedDarkMode = selectedDarkMode,
                    selectedPreset = selectedThemePreset,
                    onEditDarkMode = { showDarkModeDialog = true },
                    onEditThemePreset = { showThemePresetDialog = true },
                )
            }
        }

        // Soft top scrim so scrolled content never clashes with system status bar icons
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topInset + 16.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            backgroundColor,
                            backgroundColor.copy(alpha = 0.85f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
    }

    if (showSourcesSheet) {
        SourcesManagerSheet(
            sources = settings.sources,
            defaultSourcesById = defaultSourcesById,
            probeStates = uiState.probeStates,
            isBatchProbing = uiState.isBatchProbing,
            onTestAll = viewModel::testAllEnabledSources,
            onAddSource = { showAddSourceDialog = true },
            onEditSource = { editingSource = it },
            onRemoveSource = viewModel::removeSource,
            onToggleSource = viewModel::toggleSource,
            onSetAllEnabled = viewModel::setAllSourcesEnabled,
            onResetSources = { showResetSourcesDialog = true },
            onDismiss = { showSourcesSheet = false },
        )
    }

    editingSource?.let { src ->
        EditSourceDialog(
            source = src,
            defaultSource = defaultSourcesById[src.id],
            onProbeMirror = viewModel::probeMirror,
            onSave = { name, url, key ->
                viewModel.updateSource(src.id, name, url, key)
                editingSource = null
            },
            onDismiss = { editingSource = null },
        )
    }
    if (showResetSourcesDialog) {
        ResetSourcesDialog(
            onConfirm = {
                viewModel.resetDefaultSources()
                showResetSourcesDialog = false
            },
            onDismiss = { showResetSourcesDialog = false },
        )
    }
    if (showAddSourceDialog) {
        AddSourceDialog(
            onAdd = { name, type, url, key ->
                viewModel.addCustomSource(name, type, url, key)
                showAddSourceDialog = false
            },
            onDismiss = { showAddSourceDialog = false },
        )
    }
    if (showTorrentEngineDialog) {
        TorrentEngineDialog(
            currentEngine = settings.torrentEngine,
            onSelect = {
                viewModel.setTorrentEngine(it)
                showTorrentEngineDialog = false
            },
            onDismiss = { showTorrentEngineDialog = false },
        )
    }
    if (showStorageLocationDialog) {
        StorageLocationDialog(
            currentMode = settings.storageMode,
            hasAllFilesAccess = hasAllFilesAccess,
            onSelect = { mode ->
                viewModel.setStorageMode(mode)
                showStorageLocationDialog = false
                if (mode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess) {
                    requestPublicStoragePermission()
                }
            },
            onDismiss = { showStorageLocationDialog = false },
        )
    }
    if (showMaxConcurrentDialog) {
        MaxConcurrentDialog(
            initialCount = settings.maxConcurrentDownloads,
            onSave = {
                viewModel.setMaxConcurrentDownloads(it)
                showMaxConcurrentDialog = false
            },
            onDismiss = { showMaxConcurrentDialog = false },
        )
    }
    if (showSpeedLimitsDialog) {
        SpeedLimitsDialog(
            initialDownloadKbps = settings.downloadLimitKbps,
            initialUploadKbps = settings.uploadLimitKbps,
            onSave = { dl, ul ->
                viewModel.setSpeedLimits(dl, ul)
                showSpeedLimitsDialog = false
            },
            onDismiss = { showSpeedLimitsDialog = false },
        )
    }
    if (showStreamingStrategyDialog) {
        StreamingStrategyDialog(
            currentStrategy = settings.streamingStrategy,
            activeEngine = settings.torrentEngine,
            onSelect = {
                viewModel.setStreamingStrategy(it)
                showStreamingStrategyDialog = false
            },
            onDismiss = { showStreamingStrategyDialog = false },
        )
    }
    if (showCloudSeedDialog) {
        CloudSeedDialog(
            initialUrl = settings.cloudSeedBaseUrl,
            onSave = {
                viewModel.setCloudSeedBaseUrl(it)
                showCloudSeedDialog = false
            },
            onClear = {
                viewModel.setCloudSeedBaseUrl("")
                showCloudSeedDialog = false
            },
            onDismiss = { showCloudSeedDialog = false },
        )
    }
    if (showMaxConnectionsDialog) {
        MaxConnectionsDialog(
            initialConnections = settings.maxConnections,
            onSave = {
                viewModel.setMaxConnections(it)
                showMaxConnectionsDialog = false
            },
            onDismiss = { showMaxConnectionsDialog = false },
        )
    }
    if (showDhtBootstrapDialog) {
        DhtBootstrapDialog(
            initialNodes = settings.dhtBootstrapNodes,
            onSave = {
                viewModel.updateDhtBootstrapNodes(it)
                showDhtBootstrapDialog = false
            },
            onDismiss = { showDhtBootstrapDialog = false },
        )
    }
    if (showTrackerListDialog) {
        TrackerListDialog(
            initialUrl = settings.trackerListUrl,
            syncedTrackerCount = settings.syncedTrackers.size,
            onSaveAndSync = {
                viewModel.syncTrackerList(it)
                showTrackerListDialog = false
            },
            onClear = {
                viewModel.clearTrackerList()
                showTrackerListDialog = false
            },
            onDismiss = { showTrackerListDialog = false },
        )
    }
    if (showAddManualTrackerDialog) {
        AddManualTrackerDialog(
            onAdd = {
                viewModel.addManualTrackers(it)
                showAddManualTrackerDialog = false
            },
            onDismiss = { showAddManualTrackerDialog = false },
        )
    }
    if (showBatchEditTrackersDialog) {
        BatchEditTrackersDialog(
            customTrackers = settings.customTrackers,
            onSave = {
                viewModel.replaceCustomTrackers(it)
                showBatchEditTrackersDialog = false
            },
            onDismiss = { showBatchEditTrackersDialog = false },
        )
    }
    if (showDarkModeDialog) {
        DarkModeDialog(
            selectedMode = selectedDarkMode,
            onSelect = { mode ->
                ThemePresetStore.selectDarkMode(context, mode)
                showDarkModeDialog = false
            },
            onDismiss = { showDarkModeDialog = false },
        )
    }
    if (showThemePresetDialog) {
        ThemePresetDialog(
            selectedPreset = selectedThemePreset,
            onSelect = { preset ->
                ThemePresetStore.select(context, preset)
                viewModel.setDynamicColor(preset == com.mgp.app.ui.theme.MgpThemePreset.DYNAMIC)
                showThemePresetDialog = false
            },
            onDismiss = { showThemePresetDialog = false },
        )
    }
}
