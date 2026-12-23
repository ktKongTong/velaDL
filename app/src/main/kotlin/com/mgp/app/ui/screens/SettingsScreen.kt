package com.mgp.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.mgp.app.data.prefs.TrackerSubscriptionStore
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.ui.screens.settings.AddManualTrackerDialog
import com.mgp.app.ui.screens.settings.AppearanceSectionCard
import com.mgp.app.ui.screens.settings.BatchEditTrackersDialog
import com.mgp.app.ui.screens.settings.CustomBackgroundDialog
import com.mgp.app.ui.screens.settings.CustomTrackersSheet
import com.mgp.app.ui.screens.settings.DarkModeDialog
import com.mgp.app.ui.screens.settings.DhtBootstrapSheet
import com.mgp.app.ui.screens.settings.DownloadSectionCard
import com.mgp.app.ui.screens.settings.EditSourceDialog
import com.mgp.app.ui.screens.settings.GeneralSectionCard
import com.mgp.app.ui.screens.settings.MaxConcurrentDialog
import com.mgp.app.ui.screens.settings.MaxConnectionsDialog
import com.mgp.app.ui.screens.settings.MetaTubeDialog
import com.mgp.app.ui.screens.settings.NetworkDiscoverySectionCard
import com.mgp.app.ui.screens.settings.RateLimitDialog
import com.mgp.app.ui.screens.settings.ResetSourcesDialog
import com.mgp.app.ui.screens.settings.SettingsSectionHeader
import com.mgp.app.ui.screens.settings.SourcesManagerSheet
import com.mgp.app.ui.screens.settings.StorageLocationDialog
import com.mgp.app.ui.screens.settings.StreamingStrategyDialog
import com.mgp.app.ui.screens.settings.ThemePresetDialog
import com.mgp.app.ui.screens.settings.TorrentEngineDialog
import com.mgp.app.ui.screens.settings.TrackerSubscriptionsSheet
import com.mgp.app.ui.theme.MgpThemePreset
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
    val customBgPath by ThemePresetStore.customBackgroundPath.collectAsStateWithLifecycle()
    val customBgDim by ThemePresetStore.backgroundDim.collectAsStateWithLifecycle()
    val subscriptions by TrackerSubscriptionStore.subscriptions.collectAsStateWithLifecycle()
    val manifestsById = viewModel.manifestsById
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(context, settings.trackerListUrl, settings.syncedTrackers.size) {
        TrackerSubscriptionStore.ensureLoaded(
            context = context,
            legacyUrl = settings.trackerListUrl,
            legacySyncedTrackers = settings.syncedTrackers,
            legacyUpdatedAtMs = settings.trackerListUpdatedAtMs,
        )
    }

    LaunchedEffect(uiState.trackerSyncMessage) {
        val msg = uiState.trackerSyncMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeTrackerSyncMessage()
    }

    var hasAllFilesAccess by remember { mutableStateOf(DownloadTaskManager.hasPublicStorageAccess(context)) }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        hasAllFilesAccess = DownloadTaskManager.hasPublicStorageAccess(context)
    }
    val backgroundPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            ThemePresetStore.setCustomBackgroundFromUri(context, uri)
        }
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
    var showMetaTubeDialog by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<SearchSource?>(null) }
    var showResetSourcesDialog by remember { mutableStateOf(false) }
    var showTorrentEngineDialog by remember { mutableStateOf(false) }
    var showStorageLocationDialog by remember { mutableStateOf(false) }
    var showMaxConcurrentDialog by remember { mutableStateOf(false) }
    var showDownloadLimitDialog by remember { mutableStateOf(false) }
    var showUploadLimitDialog by remember { mutableStateOf(false) }
    var showStreamingStrategyDialog by remember { mutableStateOf(false) }
    var showMaxConnectionsDialog by remember { mutableStateOf(false) }
    var showDhtBootstrapSheet by remember { mutableStateOf(false) }
    var showTrackerSubsSheet by remember { mutableStateOf(false) }
    var showCustomTrackersSheet by remember { mutableStateOf(false) }
    var showAddManualTrackerDialog by remember { mutableStateOf(false) }
    var showBatchEditTrackersDialog by remember { mutableStateOf(false) }
    var showDarkModeDialog by remember { mutableStateOf(false) }
    var showThemePresetDialog by remember { mutableStateOf(false) }
    var showCustomBgDialog by remember { mutableStateOf(false) }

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
    val hasCustomBg = !customBgPath.isNullOrBlank()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(
                top = topInset + 8.dp,
                bottom = contentPadding.calculateBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp, bottom = 2.dp),
                )
            }

            item { SettingsSectionHeader(title = "通用") }
            item {
                GeneralSectionCard(
                    settings = settings,
                    onOpenSources = { showSourcesSheet = true },
                    onOpenMetaTube = { showMetaTubeDialog = true },
                    onEditStreamingStrategy = { showStreamingStrategyDialog = true },
                )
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
                    onEditDownloadLimit = { showDownloadLimitDialog = true },
                    onEditUploadLimit = { showUploadLimitDialog = true },
                )
            }

            item { SettingsSectionHeader(title = "网络与发现") }
            item {
                NetworkDiscoverySectionCard(
                    settings = settings,
                    networkDiagnostics = uiState.networkDiagnostics,
                    dhtRunning = uiState.dhtRunning,
                    dhtNodes = uiState.dhtNodes,
                    subscriptionCount = subscriptions.size,
                    onEditMaxConnections = { showMaxConnectionsDialog = true },
                    onToggleIpv6 = { enabled ->
                        viewModel.setIpv6Mode(if (enabled) Ipv6Mode.AUTO else Ipv6Mode.IPV4_ONLY)
                    },
                    onTogglePreferTcpSpeed = viewModel::setPreferTcpSpeed,
                    onToggleEnableUtp = viewModel::setEnableUtp,
                    onToggleForceEncryption = viewModel::setForceEncryption,
                    onToggleDht = viewModel::setDhtEnabled,
                    onOpenDhtBootstrap = { showDhtBootstrapSheet = true },
                    onOpenTrackerSubscriptions = { showTrackerSubsSheet = true },
                    onOpenCustomTrackers = { showCustomTrackersSheet = true },
                    onResetDefaults = viewModel::resetNetworkDiscoveryDefaults,
                )
            }

            item { SettingsSectionHeader(title = "外观") }
            item {
                AppearanceSectionCard(
                    selectedDarkMode = selectedDarkMode,
                    selectedPreset = selectedThemePreset,
                    hasCustomBackground = hasCustomBg,
                    onEditDarkMode = { showDarkModeDialog = true },
                    onEditThemePreset = { showThemePresetDialog = true },
                    onEditBackground = { showCustomBgDialog = true },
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
                        colors = if (hasCustomBg) {
                            listOf(backgroundColor.copy(alpha = 0.55f), Color.Transparent)
                        } else {
                            listOf(backgroundColor, backgroundColor.copy(alpha = 0.85f), Color.Transparent)
                        },
                    ),
                ),
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp)
                .padding(bottom = contentPadding.calculateBottomPadding()),
        )
    }

    if (showSourcesSheet) {
        SourcesManagerSheet(
            sources = settings.sources,
            manifestsById = manifestsById,
            probeStates = uiState.probeStates,
            isBatchProbing = uiState.isBatchProbing,
            onTestAll = viewModel::testAllEnabledSources,
            onEditSource = { editingSource = it },
            onToggleSource = viewModel::toggleSource,
            onSetAllEnabled = viewModel::setAllSourcesEnabled,
            onResetSources = { showResetSourcesDialog = true },
            onDismiss = { showSourcesSheet = false },
        )
    }

    if (showMetaTubeDialog) {
        MetaTubeDialog(
            initialBaseUrl = settings.metaTubeBaseUrl,
            initialToken = settings.metaTubeToken,
            onProbe = viewModel::probeMetaTube,
            onSave = { url, token ->
                viewModel.setMetaTubeConfig(url, token)
                showMetaTubeDialog = false
            },
            onDismiss = { showMetaTubeDialog = false },
        )
    }

    editingSource?.let { src ->
        val manifest = manifestsById[src.id]
        if (manifest != null) {
            EditSourceDialog(
                source = src,
                manifest = manifest,
                onProbeMirror = viewModel::probeMirror,
                onSave = { name, config ->
                    viewModel.updateSourceConfig(src.id, name, config)
                    editingSource = null
                },
                onDismiss = { editingSource = null },
            )
        } else {
            editingSource = null
        }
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
    if (showDownloadLimitDialog) {
        RateLimitDialog(
            title = "下载限速",
            initialKbps = settings.downloadLimitKbps,
            presets = listOf(0 to "不限速", 2048 to "2M", 5120 to "5M", 10240 to "10M"),
            onSave = { dl ->
                viewModel.setSpeedLimits(dl, settings.uploadLimitKbps)
                showDownloadLimitDialog = false
            },
            onDismiss = { showDownloadLimitDialog = false },
        )
    }
    if (showUploadLimitDialog) {
        RateLimitDialog(
            title = "上传限速",
            initialKbps = settings.uploadLimitKbps,
            presets = listOf(0 to "不限速", 256 to "256K", 512 to "512K", 1024 to "1M"),
            onSave = { ul ->
                viewModel.setSpeedLimits(settings.downloadLimitKbps, ul)
                showUploadLimitDialog = false
            },
            onDismiss = { showUploadLimitDialog = false },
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
    if (showDhtBootstrapSheet) {
        DhtBootstrapSheet(
            rawNodes = settings.dhtBootstrapNodes,
            onAddNodes = viewModel::addDhtBootstrapNodes,
            onRemoveNode = viewModel::removeDhtBootstrapNode,
            onResetDefault = {
                viewModel.updateDhtBootstrapNodes(AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES)
            },
            onDismiss = { showDhtBootstrapSheet = false },
        )
    }
    if (showTrackerSubsSheet) {
        TrackerSubscriptionsSheet(
            subscriptions = subscriptions,
            isSyncing = uiState.isSyncingTrackerList,
            snackbarMessage = uiState.trackerSyncMessage,
            onConsumeSnackbar = viewModel::consumeTrackerSyncMessage,
            onSyncAll = { viewModel.syncAllSubscriptions(context) },
            onSyncOne = { sub -> viewModel.syncSingleSubscription(context, sub) },
            onAdd = { url, label ->
                val added = TrackerSubscriptionStore.add(context, url, label)
                if (added != null) {
                    viewModel.syncSingleSubscription(context, added)
                }
            },
            onRemove = { id -> viewModel.removeSubscriptionAndApply(context, id) },
            onDismiss = { showTrackerSubsSheet = false },
        )
    }
    if (showCustomTrackersSheet) {
        CustomTrackersSheet(
            customTrackers = settings.customTrackers,
            onAddManual = { showAddManualTrackerDialog = true },
            onBatchEditManual = { showBatchEditTrackersDialog = true },
            onRemoveCustom = viewModel::removeCustomTracker,
            onDismiss = { showCustomTrackersSheet = false },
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
                viewModel.setDynamicColor(preset == MgpThemePreset.DYNAMIC)
                showThemePresetDialog = false
            },
            onDismiss = { showThemePresetDialog = false },
        )
    }
    if (showCustomBgDialog) {
        CustomBackgroundDialog(
            hasBackground = hasCustomBg,
            dim = customBgDim,
            onPickImage = {
                backgroundPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            onDimChange = { ThemePresetStore.setBackgroundDim(context, it) },
            onClear = {
                ThemePresetStore.clearCustomBackground(context)
                showCustomBgDialog = false
            },
            onDismiss = { showCustomBgDialog = false },
        )
    }
}
