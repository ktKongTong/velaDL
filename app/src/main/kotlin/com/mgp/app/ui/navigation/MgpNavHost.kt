package com.mgp.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.mgp.app.R
import com.mgp.app.intent.PendingExternalInput
import com.mgp.app.ui.screens.SearchScreen
import com.mgp.app.ui.screens.SearchViewModel
import com.mgp.app.ui.screens.SettingsScreen
import com.mgp.app.data.update.AppReleaseInfo
import com.mgp.app.data.update.UpdateCheckResult
import com.mgp.app.ui.screens.settings.AboutDetailScreen
import com.mgp.app.ui.screens.settings.AppUpdateSheet
import com.mgp.app.ui.screens.settings.SourcesDetailScreen
import com.mgp.app.ui.screens.settings.TrackersDetailScreen
import com.mgp.app.data.prefs.TrackerSubscriptionStore
import com.mgp.app.ui.screens.SettingsViewModel
import com.mgp.app.ui.screens.TasksScreen
import com.mgp.app.ui.screens.TasksViewModel
import com.mgp.app.ui.theme.ThemePresetStore
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import com.mgp.app.ui.components.liquid.LiquidBottomTab
import com.mgp.app.ui.components.liquid.LiquidBottomTabs
import com.mgp.app.ui.components.liquid.LiquidMenuController
import com.mgp.app.ui.components.liquid.LiquidMenuOverlay
import com.mgp.app.ui.components.liquid.LocalLiquidMenuController
import com.mgp.app.ui.components.AppToastController
import com.mgp.app.ui.components.AppToastHost
import com.mgp.app.ui.components.AppToastWindowRegistry
import com.mgp.app.ui.components.LocalAppToastController
import com.mgp.app.ui.components.MagnetPickerSheet

/** Shell-level backdrop containing only the custom wallpaper and scrim (no glass controls). */
internal val LocalWallpaperBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

enum class MgpDestination(
    val route: String,
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    Search("search", R.string.tab_search, Icons.Rounded.Search),
    Tasks("tasks", R.string.tab_tasks, Icons.Rounded.Download),
    Settings("settings", R.string.tab_settings, Icons.Rounded.Settings),
}

@Composable
fun MgpAppShell(
    pendingExternalInput: PendingExternalInput? = null,
    onConsumePendingExternalInput: () -> Unit = {},
) {
    val pagerState = rememberPagerState(
        initialPage = MgpDestination.Search.ordinal,
        pageCount = { MgpDestination.entries.size },
    )
    val coroutineScope = rememberCoroutineScope()
    val selectedTab = MgpDestination.entries[pagerState.currentPage]
    val selectTab: (MgpDestination) -> Unit = { destination ->
        if (pagerState.currentPage != destination.ordinal) {
            coroutineScope.launch {
                pagerState.animateScrollToPage(destination.ordinal)
            }
        }
    }

    // Hoist ViewModels to MgpAppShell so switching tabs never loses state or re-subscribes flows
    val searchViewModel: SearchViewModel = koinViewModel()
    val tasksViewModel: TasksViewModel = koinViewModel()
    val settingsViewModel: SettingsViewModel = koinViewModel()
    val detailStack = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val isDetailPushed = detailStack.isNotEmpty()
    var isDetailInTree by remember { mutableStateOf(false) }
    var shownDetailRoute by remember { mutableStateOf<String?>(null) }
    val pushProgress = remember { Animatable(0f) }
    val pushSpec = spring<Float>(dampingRatio = 1f, stiffness = 380f, visibilityThreshold = 0.0005f)

    LaunchedEffect(isDetailPushed) {
        if (isDetailPushed) {
            isDetailInTree = true
            shownDetailRoute = detailStack.last()
            pushProgress.animateTo(1f, pushSpec)
        } else if (isDetailInTree) {
            pushProgress.animateTo(0f, pushSpec)
            isDetailInTree = false
            shownDetailRoute = null
        }
    }

    val popTopDetail: () -> Unit = {
        if (detailStack.isNotEmpty()) detailStack.removeAt(detailStack.lastIndex)
    }
    val sheetState by tasksViewModel.sheetState.collectAsStateWithLifecycle()
    val tasksUiStateForDock by tasksViewModel.uiState.collectAsStateWithLifecycle()
    val isCheckingUpdate by settingsViewModel.isCheckingUpdate.collectAsStateWithLifecycle()
    val availableUpdate by settingsViewModel.availableUpdate.collectAsStateWithLifecycle()
    val pendingUpdatePrompt by settingsViewModel.pendingUpdatePrompt.collectAsStateWithLifecycle()
    var manualUpdateSheetRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    DisposableEffect(lifecycleOwner, tasksViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tasksViewModel.onAppForegroundResumed()
                ThemePresetStore.syncDesktopBackgroundIfNeeded(context, force = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val torrentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            tasksViewModel.openTorrentUri(uri)
        }
    }

    LaunchedEffect(pendingExternalInput) {
        val input = pendingExternalInput ?: return@LaunchedEffect
        when (input) {
            is PendingExternalInput.Magnet -> tasksViewModel.openMagnetPreview(input.uri)
            is PendingExternalInput.TorrentContent -> tasksViewModel.openTorrentUri(input.uri)
            is PendingExternalInput.RemoteTorrent -> tasksViewModel.openRemoteTorrentUrl(input.url)
            is PendingExternalInput.RawLinkInput -> tasksViewModel.openAddMagnetSheet(input.text)
        }
        onConsumePendingExternalInput()
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val customBgDim by ThemePresetStore.backgroundDim.collectAsStateWithLifecycle()
    // Pre-decoded by ThemePresetStore (thumbnail on frame 1, full-res once decoded in background).
    val customBgBitmap by ThemePresetStore.wallpaperBitmap.collectAsStateWithLifecycle()

    val liquidMenuController = remember { LiquidMenuController() }
    val appToastController: AppToastController = org.koin.compose.koinInject()
    val wallpaperBackdrop = rememberLayerBackdrop {
        drawRect(backgroundColor)
        drawContent()
    }
    val dockBackdrop = wallpaperBackdrop

    val statusPadding = WindowInsets.statusBars.asPaddingValues()
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val screenPadding = PaddingValues(
        top = statusPadding.calculateTopPadding(),
        bottom = navBarBottomPadding + 116.dp,
    )

    CompositionLocalProvider(
        LocalLiquidMenuController provides liquidMenuController,
        LocalAppToastController provides appToastController,
        LocalWallpaperBackdrop provides wallpaperBackdrop,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(wallpaperBackdrop),
            ) {
                val bg = customBgBitmap
                if (bg != null) {
                    Image(
                        bitmap = bg,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(backgroundColor.copy(alpha = customBgDim)),
                    )
                }
            }
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 0,
                userScrollEnabled = !isDetailInTree,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = -size.width * 0.3f * pushProgress.value
                    },
            ) { page ->
                when (MgpDestination.entries[page]) {
                    MgpDestination.Search -> SearchScreen(
                        contentPadding = screenPadding,
                        onOpenMagnet = { link ->
                            tasksViewModel.openLinkOrPreview(
                                rawUrl = link,
                                onNavigateToTasks = { selectTab(MgpDestination.Tasks) },
                            )
                        },
                        onNavigateToTasks = { selectTab(MgpDestination.Tasks) },
                        onNavigateToSettings = { selectTab(MgpDestination.Settings) },
                        viewModel = searchViewModel,
                    )
                    MgpDestination.Tasks -> TasksScreen(
                        contentPadding = screenPadding,
                        viewModel = tasksViewModel,
                    )
                    MgpDestination.Settings -> SettingsScreen(
                        contentPadding = screenPadding,
                        onOpenSources = { detailStack.add("sources") },
                        onOpenTrackers = { detailStack.add("trackers") },
                        onOpenAbout = { detailStack.add("about") },
                        viewModel = settingsViewModel,
                    )
                }
            }

                // Prism CardPageRoute: underlying page dims by 10% as the new card slides in from the right
                if (isDetailInTree) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = pushProgress.value }
                            .background(Color.Black.copy(alpha = 0.1f)),
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = size.width * (1f - pushProgress.value)
                            },
                    ) {
                        val sourcesUiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
                        val userPluginIds by settingsViewModel.userPluginIds.collectAsStateWithLifecycle()
                        BackHandler(enabled = isDetailInTree, onBack = popTopDetail)
                        when (shownDetailRoute) {
                            "trackers" -> {
                                val subList by TrackerSubscriptionStore.subscriptions.collectAsStateWithLifecycle()
                                TrackersDetailScreen(
                                    subscriptions = subList,
                                    customTrackers = sourcesUiState.settings.customTrackers,
                                    syncedTrackers = sourcesUiState.settings.syncedTrackers,
                                    isSyncing = sourcesUiState.isSyncingTrackerList,
                                    syncMessage = sourcesUiState.trackerSyncMessage,
                                    onConsumeSyncMessage = settingsViewModel::consumeTrackerSyncMessage,
                                    onSyncAll = { settingsViewModel.syncAllSubscriptions(settingsViewModel.appContextPublic()) },
                                    onSyncOne = { sub -> settingsViewModel.syncSingleSubscription(settingsViewModel.appContextPublic(), sub) },
                                    onAddSubscription = { url, label ->
                                        val ctx = settingsViewModel.appContextPublic()
                                        val added = TrackerSubscriptionStore.add(ctx, url, label)
                                        if (added != null) settingsViewModel.syncSingleSubscription(ctx, added)
                                    },
                                    onRemoveSubscription = { id -> settingsViewModel.removeSubscriptionAndApply(settingsViewModel.appContextPublic(), id) },
                                    onAddCustomTrackers = settingsViewModel::addManualTrackers,
                                    onReplaceCustomTrackers = settingsViewModel::replaceCustomTrackers,
                                    onRemoveCustomTracker = settingsViewModel::removeCustomTracker,
                                    onBack = popTopDetail,
                                )
                            }

                            "sources" -> SourcesDetailScreen(
                                sources = sourcesUiState.settings.sources,
                                manifestsById = settingsViewModel.manifestsById,
                                userPluginIds = userPluginIds,
                                probeStates = sourcesUiState.probeStates,
                                onToggleSource = settingsViewModel::toggleSource,
                                onProbeMirror = settingsViewModel::probeMirror,
                                onSaveConfig = settingsViewModel::updateSourceConfig,
                                onRemovePlugin = settingsViewModel::removePlugin,
                                onInstallFromUri = settingsViewModel::installPluginFromUri,
                                onInstallFromUrl = settingsViewModel::installPluginFromUrl,
                                onBack = popTopDetail,
                            )

                            "about" -> AboutDetailScreen(
                                autoCheckUpdate = sourcesUiState.settings.autoCheckUpdate,
                                isCheckingUpdate = isCheckingUpdate,
                                availableUpdate = availableUpdate,
                                onToggleAutoCheckUpdate = settingsViewModel::setAutoCheckUpdate,
                                onCheckForUpdate = {
                                    settingsViewModel.checkForUpdateManually { result ->
                                        when (result) {
                                            UpdateCheckResult.RepoNotConfigured ->
                                                appToastController.show("暂未配置 GitHub 发布仓库")
                                            UpdateCheckResult.UpToDate ->
                                                appToastController.show("当前已是最新版本")
                                            is UpdateCheckResult.UpdateAvailable ->
                                                manualUpdateSheetRelease = result.release
                                            is UpdateCheckResult.Failed ->
                                                appToastController.show("检查更新失败：${result.message}")
                                        }
                                    }
                                },
                                onOpenAvailableUpdate = { release ->
                                    manualUpdateSheetRelease = release
                                },
                                onBack = popTopDetail,
                            )
                        }
                    }
                }
        AnimatedVisibility(
            visible = !isDetailInTree && !tasksUiStateForDock.isSelectionMode,
            enter = slideInVertically(animationSpec = tween(260)) { it } + fadeIn(animationSpec = tween(200)),
            exit = slideOutVertically(animationSpec = tween(220)) { it } + fadeOut(animationSpec = tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
        // Persistent bottom dock: Left = Liquid Glass 3-tab bar, Right = Liquid Glass 64dp FAB icon button
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LiquidBottomTabs(
                selectedTabIndex = selectedTab.ordinal,
                onTabSelected = { index -> selectTab(MgpDestination.entries[index]) },
                backdrop = dockBackdrop,
                tabsCount = MgpDestination.entries.size,
                accentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            ) {
                val inLens = com.mgp.app.ui.components.liquid.LocalLiquidBottomTabInLens.current
                MgpDestination.entries.forEach { destination ->
                    val contentTint = if (inLens) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    LiquidBottomTab(
                        onClick = { selectTab(destination) },
                    ) {
                        Icon(
                            imageVector = destination.icon,
                            contentDescription = stringResource(destination.labelRes),
                            tint = contentTint,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = stringResource(destination.labelRes),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.Medium,
                            color = contentTint,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            val fabTint = MaterialTheme.colorScheme.primary
            val fabContentColor = MaterialTheme.colorScheme.onPrimary
            val isLightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
            val fabInteractionSource = remember { MutableInteractionSource() }
            val fabPressed by fabInteractionSource.collectIsPressedAsState()
            val fabPressProgress by animateFloatAsState(
                targetValue = if (fabPressed) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
                label = "fab_press_progress",
            )
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .drawBackdrop(
                        backdrop = dockBackdrop,
                        shape = { Capsule() },
                        effects = {
                            val p = fabPressProgress
                            vibrancy()
                            blur(3f.dp.toPx())
                            lens(
                                refractionHeight = (10f + 3f * p).dp.toPx(),
                                refractionAmount = (18f + 8f * p).dp.toPx(),
                            )
                        },
                        highlight = {
                            Highlight.Default.copy(alpha = 0.5f + 0.2f * fabPressProgress)
                        },
                        shadow = {
                            Shadow(
                                radius = 24.dp,
                                offset = DpOffset(0.dp, 8.dp),
                                alpha = (0.75f + 0.25f * fabPressProgress),
                            )
                        },
                        layerBlock = {
                            // iOS-style elastic swell (press lifts and grows, never shrinks).
                            val p = fabPressProgress
                            val s = 1f + 0.1f * p
                            scaleX = s
                            scaleY = s
                        },
                        onDrawSurface = {
                            val p = fabPressProgress
                            // Primary-tinted glass (like LiquidGlassStyle.tinted), deepens slightly on press.
                            drawRect(fabTint.copy(alpha = (if (isLightTheme) 0.76f else 0.72f) + 0.08f * p))
                            if (p > 0.01f) {
                                drawRect(Color.White.copy(alpha = 0.06f * p))
                            }
                        },
                    )
                    .clip(Capsule())
                    .clickable(
                        interactionSource = fabInteractionSource,
                        indication = null,
                        role = Role.Button,
                    ) {
                        tasksViewModel.openAddMagnetSheet()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "添加磁力或种子",
                    tint = fabContentColor,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        }

            val isModalWindowOpen by AppToastWindowRegistry.isModalOpen.collectAsStateWithLifecycle()
            if (!isModalWindowOpen) {
                AppToastHost(
                    controller = appToastController,
                    bottomPadding = navBarBottomPadding + 108.dp,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            LiquidMenuOverlay(
                controller = liquidMenuController,
                backdrop = dockBackdrop,
            )
        }
    }

    val activeUpdateRelease = manualUpdateSheetRelease ?: pendingUpdatePrompt
    if (activeUpdateRelease != null) {
        AppUpdateSheet(
            release = activeUpdateRelease,
            onIgnore = {
                manualUpdateSheetRelease = null
                settingsViewModel.ignoreUpdate(activeUpdateRelease.tagName)
            },
            onDismiss = {
                manualUpdateSheetRelease = null
                settingsViewModel.dismissUpdatePrompt()
            },
        )
    }

    MagnetPickerSheet(
        state = sheetState,
        onDismiss = tasksViewModel::dismissSheet,
        onParseMagnet = tasksViewModel::openMagnetPreview,
        onPickTorrentFile = {
            torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*"))
        },
        onDirectDownloadMagnet = { magnet ->
            tasksViewModel.directDownloadUrl(
                rawUrl = magnet,
                onNavigateToTasks = { selectTab(MgpDestination.Tasks) },
            )
        },
        onToggleFile = tasksViewModel::toggleFileSelection,
        onToggleVideoOnlyFilter = tasksViewModel::toggleVideoOnlyFilter,
        onSelectIndices = tasksViewModel::selectFileIndices,
        onClearAll = tasksViewModel::clearAllFiles,
        onConfirmDownload = { meta, indices, streamMode ->
            tasksViewModel.confirmParsedDownload(
                metadata = meta,
                selectedIndices = indices,
                streamMode = streamMode,
                onNavigateToTasks = { selectTab(MgpDestination.Tasks) },
            )
        },
    )
}
