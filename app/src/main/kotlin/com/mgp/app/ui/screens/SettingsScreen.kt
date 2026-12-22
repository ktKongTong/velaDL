package com.mgp.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.ui.screens.settings.AddManualTrackerDialog
import com.mgp.app.ui.screens.settings.AddSourceDialog
import com.mgp.app.ui.screens.settings.BatchEditTrackersDialog
import com.mgp.app.ui.screens.settings.CloudSeedDialog
import com.mgp.app.ui.screens.settings.DhtBootstrapDialog
import com.mgp.app.ui.screens.settings.DownloadSettingsSectionHeader
import com.mgp.app.ui.screens.settings.EditSourceDialog
import com.mgp.app.ui.screens.settings.EngineParametersCard
import com.mgp.app.ui.screens.settings.EngineParametersSectionHeader
import com.mgp.app.ui.screens.settings.Ipv6ModeDialog
import com.mgp.app.ui.screens.settings.MaxConnectionsDialog
import com.mgp.app.ui.screens.settings.ResetSourcesDialog
import com.mgp.app.ui.screens.settings.SourcesSectionCard
import com.mgp.app.ui.screens.settings.SourcesSectionHeader
import com.mgp.app.ui.screens.settings.SpeedLimitsDialog
import com.mgp.app.ui.screens.settings.StorageAppearanceSectionCard
import com.mgp.app.ui.screens.settings.StorageAppearanceSectionHeader
import com.mgp.app.ui.screens.settings.StreamingStrategyDialog
import com.mgp.app.ui.screens.settings.TorrentEngineDialog
import com.mgp.app.ui.screens.settings.TrackerDhtSectionCard
import com.mgp.app.ui.screens.settings.TrackerDhtSectionHeader
import com.mgp.app.ui.screens.settings.TrackerListDialog
import com.mgp.app.ui.screens.settings.UniversalDownloadSettingsCard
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
    val defaultSourcesById = remember { AppSettings.defaultSources().associateBy { it.id } }

    var hasAllFilesAccess by remember { mutableStateOf(DownloadTaskManager.hasPublicStorageAccess(context)) }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        hasAllFilesAccess = DownloadTaskManager.hasPublicStorageAccess(context)
    }

    var editingSource by remember { mutableStateOf<SearchSource?>(null) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var showResetSourcesDialog by remember { mutableStateOf(false) }
    var showDhtBootstrapDialog by remember { mutableStateOf(false) }
    var showTrackerListDialog by remember { mutableStateOf(false) }
    var showAddManualTrackerDialog by remember { mutableStateOf(false) }
    var showBatchEditTrackersDialog by remember { mutableStateOf(false) }
    var showMaxConnectionsDialog by remember { mutableStateOf(false) }
    var showSpeedLimitsDialog by remember { mutableStateOf(false) }
    var showIpv6ModeDialog by remember { mutableStateOf(false) }
    var showStreamingStrategyDialog by remember { mutableStateOf(false) }
    var showCloudSeedDialog by remember { mutableStateOf(false) }
    var showTorrentEngineDialog by remember { mutableStateOf(false) }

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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        item {
            SourcesSectionHeader(
                enabledCount = settings.sources.count { it.enabled },
                totalCount = settings.sources.size,
                isBatchProbing = uiState.isBatchProbing,
                onTestAll = viewModel::testAllEnabledSources,
                onAddSource = { showAddSourceDialog = true },
            )
        }
        item {
            SourcesSectionCard(
                sources = settings.sources,
                defaultSourcesById = defaultSourcesById,
                probeStates = uiState.probeStates,
                onEditSource = { editingSource = it },
                onRemoveSource = viewModel::removeSource,
                onToggleSource = viewModel::toggleSource,
                onSetAllEnabled = viewModel::setAllSourcesEnabled,
                onResetSources = { showResetSourcesDialog = true },
            )
        }

        item { DownloadSettingsSectionHeader() }
        item {
            UniversalDownloadSettingsCard(
                settings = settings,
                onEditTorrentEngine = { showTorrentEngineDialog = true },
                onChangeMaxConcurrent = viewModel::setMaxConcurrentDownloads,
                onEditSpeedLimits = { showSpeedLimitsDialog = true },
                onToggleSequentialStreaming = viewModel::setSequentialStreaming,
            )
        }

        item { EngineParametersSectionHeader(activeEngine = settings.torrentEngine) }
        item {
            EngineParametersCard(
                settings = settings,
                networkDiagnostics = uiState.networkDiagnostics,
                onEditMaxConnections = { showMaxConnectionsDialog = true },
                onEditStreamingStrategy = { showStreamingStrategyDialog = true },
                onToggleWebSeed = viewModel::setWebSeedEnabled,
                onEditCloudSeed = { showCloudSeedDialog = true },
                onTogglePreferTcpSpeed = viewModel::setPreferTcpSpeed,
                onToggleEnableUtp = viewModel::setEnableUtp,
                onToggleForceEncryption = viewModel::setForceEncryption,
                onEditIpv6Mode = { showIpv6ModeDialog = true },
                onRefreshAndEditIpv6 = {
                    viewModel.refreshDhtStatus()
                    showIpv6ModeDialog = true
                },
                onResetDefaults = viewModel::resetDownloadParameters,
            )
        }

        item { TrackerDhtSectionHeader(effectiveTrackerCount = settings.effectiveTrackers.size) }
        item {
            TrackerDhtSectionCard(
                settings = settings,
                dhtRunning = uiState.dhtRunning,
                dhtNodes = uiState.dhtNodes,
                isSyncingTrackerList = uiState.isSyncingTrackerList,
                trackerSyncMessage = uiState.trackerSyncMessage,
                onToggleDht = viewModel::setDhtEnabled,
                onEditDhtBootstrap = { showDhtBootstrapDialog = true },
                onEditTrackerList = { showTrackerListDialog = true },
                onSyncTrackerList = { viewModel.syncTrackerList() },
                onOpenAddManualTracker = { showAddManualTrackerDialog = true },
                onOpenBatchEditTrackers = { showBatchEditTrackersDialog = true },
                onRemoveCustomTracker = viewModel::removeCustomTracker,
            )
        }

        item { StorageAppearanceSectionHeader() }
        item {
            StorageAppearanceSectionCard(
                storageMode = settings.storageMode,
                hasAllFilesAccess = hasAllFilesAccess,
                dynamicColorEnabled = settings.dynamicColorEnabled,
                onSelectStorageMode = viewModel::setStorageMode,
                onRequestStoragePermission = {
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
                },
                onToggleDynamicColor = viewModel::setDynamicColor,
            )
        }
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
    if (showIpv6ModeDialog) {
        Ipv6ModeDialog(
            currentMode = settings.ipv6Mode,
            diagnostics = uiState.networkDiagnostics,
            onSelect = {
                viewModel.setIpv6Mode(it)
                showIpv6ModeDialog = false
            },
            onDismiss = { showIpv6ModeDialog = false },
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
}
