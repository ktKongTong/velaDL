package dev.koft.veladl.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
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
import dev.koft.veladl.data.backup.WebDavConfig
import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.UpdateCheckResult
import dev.koft.veladl.domain.event.AppNotice
import dev.koft.veladl.domain.event.AppNoticeChannel
import dev.koft.veladl.ui.components.AppToastController
import dev.koft.veladl.ui.components.AppToastHost
import dev.koft.veladl.ui.components.AppToastWindowRegistry
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.MagnetPickerSheet
import dev.koft.veladl.ui.components.liquid.LiquidBottomTab
import dev.koft.veladl.ui.components.liquid.LiquidBottomTabs
import dev.koft.veladl.ui.components.liquid.LiquidMenuController
import dev.koft.veladl.ui.components.liquid.LiquidMenuOverlay
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.theme.LocalLiquidGlassStyle
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.LocalVelaWindowSizeClass
import dev.koft.veladl.ui.platform.PlatformBackHandler
import dev.koft.veladl.ui.platform.PlatformIncomingInput
import dev.koft.veladl.ui.platform.VelaWindowSizeClass
import dev.koft.veladl.ui.screens.SearchScreen
import dev.koft.veladl.ui.screens.SearchViewModel
import dev.koft.veladl.ui.screens.SettingsScreen
import dev.koft.veladl.ui.screens.SettingsViewModel
import dev.koft.veladl.ui.screens.TasksScreen
import dev.koft.veladl.ui.screens.TasksViewModel
import dev.koft.veladl.ui.screens.settings.AboutDetailScreen
import dev.koft.veladl.ui.screens.settings.AppUpdateSheet
import dev.koft.veladl.ui.screens.settings.BackupDetailScreen
import dev.koft.veladl.ui.screens.settings.EnginePluginsDetailScreen
import dev.koft.veladl.ui.screens.settings.PluginStoreDetailScreen
import dev.koft.veladl.ui.screens.settings.SourcesDetailScreen
import dev.koft.veladl.ui.screens.settings.SubtitleProvidersDetailScreen
import dev.koft.veladl.ui.screens.settings.TrackersDetailScreen
import dev.koft.veladl.ui.theme.ThemePresetStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs

/** Shell-level backdrop containing only the custom wallpaper and scrim (no glass controls). */
internal val LocalWallpaperBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

enum class VelaDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Search("search", "搜索", Icons.Rounded.Search),
    Tasks("tasks", "任务", Icons.Rounded.Download),
    Settings("settings", "设置", Icons.Rounded.Settings),
}

@Composable
fun VelaAppShell(
    pendingExternalInput: PlatformIncomingInput? = null,
    onConsumePendingExternalInput: () -> Unit = {},
) {
    val actions = LocalPlatformActions.current
    val pagerState = rememberPagerState(
        initialPage = VelaDestination.Search.ordinal,
        pageCount = { VelaDestination.entries.size },
    )
    val coroutineScope = rememberCoroutineScope()
    var pendingTabIndex by remember { mutableStateOf<Int?>(null) }
    var tabSwitchJob by remember { mutableStateOf<Job?>(null) }
    val pagerAlpha = remember { Animatable(1f) }
    val pagerShift = remember { Animatable(0f) }
    val selectedTabIndex = pendingTabIndex ?: pagerState.currentPage
    val tabSlideSpec = remember { spring<Float>(dampingRatio = 0.9f, stiffness = 600f) }
    val tabFadeOutSpec = remember { tween<Float>(durationMillis = 75, easing = FastOutLinearInEasing) }
    val tabFadeInSpec = remember { tween<Float>(durationMillis = 165, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)) }
    val selectTab: (VelaDestination) -> Unit = { destination ->
        val target = destination.ordinal
        val current = pagerState.currentPage
        if (current != target || pendingTabIndex != null) {
            tabSwitchJob?.cancel()
            pendingTabIndex = target
            val direction = if (target > current) 1f else -1f
            val job = coroutineScope.launch {
                try {
                    if (abs(target - current) > 1) {
                        pagerAlpha.animateTo(0f, tabFadeOutSpec)
                        pagerState.scrollToPage(target)
                        pagerShift.snapTo(direction * 1f)
                        launch { pagerAlpha.animateTo(1f, tabFadeInSpec) }
                        pagerShift.animateTo(0f, tabFadeInSpec)
                    } else {
                        launch { pagerAlpha.snapTo(1f) }
                        launch { pagerShift.snapTo(0f) }
                        pagerState.animateScrollToPage(target, animationSpec = tabSlideSpec)
                    }
                } finally {
                    if (pendingTabIndex == target) {
                        pendingTabIndex = null
                    }
                }
            }
            tabSwitchJob = job
        }
    }

    val searchViewModel: SearchViewModel = koinViewModel()
    val tasksViewModel: TasksViewModel = koinViewModel()
    val settingsViewModel: SettingsViewModel = koinViewModel()
    val detailStack = remember { mutableStateListOf<String>() }
    val renderedStack = remember { mutableStateListOf<String>() }
    var splitSettingsRoute by remember { mutableStateOf("sources") }
    val isDetailPushed = detailStack.isNotEmpty()
    val isDetailInTree = renderedStack.isNotEmpty()
    val stackDepth = remember { Animatable(0f) }
    val pushSpec = spring<Float>(dampingRatio = 1f, stiffness = 380f, visibilityThreshold = 0.0005f)

    val stackSnapshot = detailStack.toList()
    LaunchedEffect(stackSnapshot) {
        val targetSize = stackSnapshot.size
        if (targetSize >= renderedStack.size) {
            renderedStack.clear()
            renderedStack.addAll(stackSnapshot)
            stackDepth.animateTo(targetSize.toFloat(), pushSpec)
        } else {
            stackDepth.animateTo(targetSize.toFloat(), pushSpec)
            renderedStack.clear()
            renderedStack.addAll(stackSnapshot)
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

    DisposableEffect(lifecycleOwner, tasksViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tasksViewModel.onAppForegroundResumed()
                ThemePresetStore.syncDesktopBackgroundIfNeeded(force = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(pendingExternalInput) {
        val input = pendingExternalInput ?: return@LaunchedEffect
        when (input) {
            is PlatformIncomingInput.Magnet -> tasksViewModel.openMagnetPreview(input.uri)
            is PlatformIncomingInput.TorrentBytes -> tasksViewModel.openTorrentBytes(input.bytes, input.uriString ?: input.name)
            is PlatformIncomingInput.RemoteTorrent -> tasksViewModel.openRemoteTorrentUrl(input.url)
            is PlatformIncomingInput.RawLinkInput -> tasksViewModel.openAddMagnetSheet(input.text)
        }
        onConsumePendingExternalInput()
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val customBgDim by ThemePresetStore.backgroundDim.collectAsStateWithLifecycle()
    val customBgBitmap by ThemePresetStore.wallpaperBitmap.collectAsStateWithLifecycle()

    val liquidMenuController = remember { LiquidMenuController() }
    val appToastController: AppToastController = koinInject()
    val noticeChannel: AppNoticeChannel = koinInject()
    LaunchedEffect(noticeChannel, appToastController) {
        noticeChannel.events.collect { notice ->
            when (notice) {
                is AppNotice.Toast -> appToastController.show(
                    message = notice.message,
                    autoDismissMs = notice.autoDismissMs,
                )
            }
        }
    }
    val wallpaperBackdrop = rememberLayerBackdrop {
        drawRect(backgroundColor)
        drawContent()
    }
    val dockBackdrop = wallpaperBackdrop

    val statusPadding = WindowInsets.statusBars.asPaddingValues()
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowSizeClass = VelaWindowSizeClass.fromWidth(maxWidth)
        val useSideRail = windowSizeClass.isMediumOrExpanded
        val useSplitSettings = windowSizeClass.isExpanded
        val railReserveStart = if (useSideRail) 108.dp else 0.dp
        val screenPadding = PaddingValues(
            top = statusPadding.calculateTopPadding(),
            bottom = if (useSideRail) navBarBottomPadding + 20.dp else navBarBottomPadding + 116.dp,
        )

        LaunchedEffect(useSplitSettings) {
            if (useSplitSettings && detailStack.isNotEmpty()) {
                splitSettingsRoute = detailStack.last()
                detailStack.clear()
            }
        }

        val openSettingsRoute: (String) -> Unit = { route ->
            if (useSplitSettings) {
                splitSettingsRoute = route
            } else {
                detailStack.add(route)
            }
        }

        CompositionLocalProvider(
            LocalVelaWindowSizeClass provides windowSizeClass,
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
                    beyondViewportPageCount = 2,
                    userScrollEnabled = !isDetailInTree && !useSideRail,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = railReserveStart)
                        .graphicsLayer {
                            val rootCover = if (useSplitSettings) 0f else stackDepth.value.coerceIn(0f, 1f)
                            alpha = pagerAlpha.value
                            translationX = -size.width * 0.3f * rootCover + pagerShift.value * 24.dp.toPx()
                        },
                ) { page ->
                    when (VelaDestination.entries[page]) {
                        VelaDestination.Search -> SearchScreen(
                            contentPadding = screenPadding,
                            onOpenMagnet = { link ->
                                tasksViewModel.openLinkOrPreview(
                                    rawUrl = link,
                                    onNavigateToTasks = { selectTab(VelaDestination.Tasks) },
                                )
                            },
                            onNavigateToTasks = { selectTab(VelaDestination.Tasks) },
                            onNavigateToSettings = { selectTab(VelaDestination.Settings) },
                            viewModel = searchViewModel,
                        )
                        VelaDestination.Tasks -> TasksScreen(
                            contentPadding = screenPadding,
                            viewModel = tasksViewModel,
                        )
                        VelaDestination.Settings -> {
                            if (useSplitSettings) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    Box(modifier = Modifier.width(360.dp).fillMaxHeight()) {
                                        SettingsScreen(
                                            contentPadding = screenPadding,
                                            onOpenSources = { openSettingsRoute("sources") },
                                            onOpenEnginePlugins = { openSettingsRoute("engine_plugins") },
                                            onOpenTrackers = { openSettingsRoute("trackers") },
                                            onOpenSubtitles = { openSettingsRoute("subtitles") },
                                            onOpenBackup = { openSettingsRoute("backup") },
                                            onOpenAbout = { openSettingsRoute("about") },
                                            viewModel = settingsViewModel,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .width(0.5.dp)
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                                    )
                                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                        SettingsDetailRouteContent(
                                            route = splitSettingsRoute,
                                            settingsViewModel = settingsViewModel,
                                            isCheckingUpdate = isCheckingUpdate,
                                            availableUpdate = availableUpdate,
                                            onOpenPluginStore = { splitSettingsRoute = "plugin_store" },
                                            onOpenManualUpdateSheet = { manualUpdateSheetRelease = it },
                                            onBack = {
                                                if (splitSettingsRoute == "plugin_store") {
                                                    splitSettingsRoute = "sources"
                                                }
                                            },
                                            appToastController = appToastController,
                                        )
                                    }
                                }
                            } else {
                                SettingsScreen(
                                    contentPadding = screenPadding,
                                    onOpenSources = { openSettingsRoute("sources") },
                                    onOpenEnginePlugins = { openSettingsRoute("engine_plugins") },
                                    onOpenTrackers = { openSettingsRoute("trackers") },
                                    onOpenSubtitles = { openSettingsRoute("subtitles") },
                                    onOpenBackup = { openSettingsRoute("backup") },
                                    onOpenAbout = { openSettingsRoute("about") },
                                    viewModel = settingsViewModel,
                                )
                            }
                        }
                    }
                }

                // Prism CardPageRoute stack for Compact / Medium widths
                if (!useSplitSettings && isDetailInTree) {
                    PlatformBackHandler(enabled = isDetailPushed, onBack = popTopDetail)

                    renderedStack.forEachIndexed { index, route ->
                        androidx.compose.runtime.key(index, route) {
                            val enterProgress = (stackDepth.value - index.toFloat()).coerceIn(0f, 1f)
                            val coverProgress = (stackDepth.value - (index + 1).toFloat()).coerceIn(0f, 1f)

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = enterProgress }
                                    .background(Color.Black.copy(alpha = 0.1f)),
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = if (useSideRail) railReserveStart else 0.dp)
                                    .graphicsLayer {
                                        val enterOffset = size.width * (1f - enterProgress)
                                        val coverOffset = -size.width * 0.3f * coverProgress
                                        translationX = enterOffset + coverOffset
                                    },
                            ) {
                                SettingsDetailRouteContent(
                                    route = route,
                                    settingsViewModel = settingsViewModel,
                                    isCheckingUpdate = isCheckingUpdate,
                                    availableUpdate = availableUpdate,
                                    onOpenPluginStore = {
                                        if (detailStack.lastOrNull() != "plugin_store") {
                                            detailStack.add("plugin_store")
                                        }
                                    },
                                    onOpenManualUpdateSheet = { manualUpdateSheetRelease = it },
                                    onBack = popTopDetail,
                                    appToastController = appToastController,
                                )
                            }
                        }
                    }
                }

                // Adaptive Navigation: Side Liquid Glass Rail (Medium/Expanded) vs Bottom Dock (Compact)
                if (useSideRail) {
                    LiquidSideNavigationRail(
                        selectedTabIndex = selectedTabIndex,
                        backdrop = dockBackdrop,
                        onSelectTab = selectTab,
                        onAddClick = { tasksViewModel.openAddMagnetSheet() },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 16.dp, top = statusPadding.calculateTopPadding() + 12.dp, bottom = navBarBottomPadding + 12.dp),
                    )
                } else {
                    AnimatedVisibility(
                        visible = !isDetailInTree && !tasksUiStateForDock.isSelectionMode,
                        enter = slideInVertically(animationSpec = tween(260)) { it } + fadeIn(animationSpec = tween(200)),
                        exit = slideOutVertically(animationSpec = tween(220)) { it } + fadeOut(animationSpec = tween(180)),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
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
                                selectedTabIndex = selectedTabIndex,
                                onTabSelected = { index -> selectTab(VelaDestination.entries[index]) },
                                backdrop = dockBackdrop,
                                tabsCount = VelaDestination.entries.size,
                                accentColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            ) {
                                val inLens = dev.koft.veladl.ui.components.liquid.LocalLiquidBottomTabInLens.current
                                VelaDestination.entries.forEach { destination ->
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
                                            contentDescription = destination.label,
                                            tint = contentTint,
                                            modifier = Modifier.size(24.dp),
                                        )
                                        Text(
                                            text = destination.label,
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

                            LiquidGlassAddFab(
                                backdrop = dockBackdrop,
                                onClick = { tasksViewModel.openAddMagnetSheet() },
                            )
                        }
                    }
                }

                val isModalWindowOpen by AppToastWindowRegistry.isModalOpen.collectAsStateWithLifecycle()
                if (!isModalWindowOpen) {
                    AppToastHost(
                        controller = appToastController,
                        bottomPadding = if (useSideRail) navBarBottomPadding + 24.dp else navBarBottomPadding + 108.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = railReserveStart),
                    )
                }

                LiquidMenuOverlay(
                    controller = liquidMenuController,
                    backdrop = dockBackdrop,
                )
            }
        }
    }

    val activeUpdateRelease = manualUpdateSheetRelease ?: pendingUpdatePrompt
    if (activeUpdateRelease != null) {
        val updateInstallState by settingsViewModel.updateInstallState.collectAsStateWithLifecycle()
        AppUpdateSheet(
            release = activeUpdateRelease,
            installState = updateInstallState,
            onStartDownload = { settingsViewModel.downloadAndInstallUpdate(activeUpdateRelease) },
            onRetryInstall = { apkFile -> settingsViewModel.launchPendingApkInstall(apkFile) },
            onOpenPermissionSettings = { settingsViewModel.openInstallPermissionSettings() },
            onIgnore = {
                manualUpdateSheetRelease = null
                settingsViewModel.resetUpdateInstallState()
                settingsViewModel.ignoreUpdate(activeUpdateRelease.tagName)
            },
            onDismiss = {
                manualUpdateSheetRelease = null
                settingsViewModel.resetUpdateInstallState()
                settingsViewModel.dismissUpdatePrompt()
            },
        )
    }

    MagnetPickerSheet(
        state = sheetState,
        onDismiss = tasksViewModel::dismissSheet,
        onParseMagnet = tasksViewModel::openMagnetPreview,
        onPickTorrentFile = {
            actions.pickTorrentFile { picked ->
                if (picked != null) {
                    tasksViewModel.openTorrentBytes(picked.bytes, picked.uriString ?: picked.name)
                }
            }
        },
        onDirectDownloadMagnet = { magnet ->
            tasksViewModel.directDownloadUrl(
                rawUrl = magnet,
                onNavigateToTasks = { selectTab(VelaDestination.Tasks) },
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
                onNavigateToTasks = { selectTab(VelaDestination.Tasks) },
            )
        },
    )
}

@Composable
private fun SettingsDetailRouteContent(
    route: String,
    settingsViewModel: SettingsViewModel,
    isCheckingUpdate: Boolean,
    availableUpdate: AppReleaseInfo?,
    onOpenPluginStore: () -> Unit,
    onOpenManualUpdateSheet: (AppReleaseInfo) -> Unit,
    onBack: () -> Unit,
    appToastController: AppToastController,
) {
    val sourcesUiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val userPluginIds by settingsViewModel.userPluginIds.collectAsStateWithLifecycle()

    when (route) {
        "trackers" -> TrackersDetailScreen(
            subscriptions = sourcesUiState.settings.trackerSubscriptions,
            customTrackers = sourcesUiState.settings.customTrackers,
            isSyncing = sourcesUiState.isSyncingTrackerList,
            syncMessage = sourcesUiState.trackerSyncMessage,
            autoSyncEnabled = sourcesUiState.settings.trackerAutoSyncEnabled,
            autoSyncIntervalHours = sourcesUiState.settings.trackerAutoSyncIntervalHours,
            onUpdateAutoSync = settingsViewModel::setTrackerAutoSyncConfig,
            onConsumeSyncMessage = settingsViewModel::consumeTrackerSyncMessage,
            onSyncAll = settingsViewModel::syncAllSubscriptions,
            onSyncOne = settingsViewModel::syncSingleSubscription,
            onAddSubscription = settingsViewModel::addTrackerSubscription,
            onRemoveSubscription = settingsViewModel::removeSubscriptionAndApply,
            onAddCustomTrackers = settingsViewModel::addManualTrackers,
            onReplaceCustomTrackers = settingsViewModel::replaceCustomTrackers,
            onRemoveCustomTracker = settingsViewModel::removeCustomTracker,
            onBack = onBack,
        )

        "sources" -> {
            val loadedPlugins by settingsViewModel.pluginManager.pluginsFlow.collectAsStateWithLifecycle()
            val manifestsById = remember(loadedPlugins) {
                loadedPlugins.associate { it.id to it.manifest }
            }
            SourcesDetailScreen(
                sources = sourcesUiState.settings.sources,
                loadedPlugins = loadedPlugins,
                manifestsById = manifestsById,
                userPluginIds = userPluginIds,
                onToggleSource = settingsViewModel::toggleSource,
                onSaveSourceOrder = settingsViewModel::saveSourceOrder,
                onProbeMirror = settingsViewModel::probeMirror,
                onSaveConfig = settingsViewModel::updateSourceConfig,
                onRemovePlugin = settingsViewModel::removePlugin,
                onInstallFromBytes = settingsViewModel::installPluginFromBytes,
                onInstallFromUrl = settingsViewModel::installPluginFromUrl,
                onOpenPluginStore = onOpenPluginStore,
                onBack = onBack,
            )
        }

        "plugin_store" -> {
            val loadedPlugins by settingsViewModel.pluginManager.pluginsFlow.collectAsStateWithLifecycle()
            val manifestsById = remember(loadedPlugins) {
                loadedPlugins.associate { it.id to it.manifest }
            }
            PluginStoreDetailScreen(
                loadedPlugins = loadedPlugins,
                manifestsById = manifestsById,
                onFetchIndex = settingsViewModel::fetchPluginIndex,
                onInstallEntry = settingsViewModel::installPluginFromIndex,
                onRemovePlugin = settingsViewModel::removePlugin,
                onBack = onBack,
            )
        }

        "engine_plugins" -> {
            val enginePlugins by settingsViewModel.enginePlugins.collectAsStateWithLifecycle()
            val engineRestartRequired by settingsViewModel.enginePluginRestartRequired.collectAsStateWithLifecycle()
            EnginePluginsDetailScreen(
                plugins = enginePlugins,
                restartRequired = engineRestartRequired,
                onFetchIndex = settingsViewModel::fetchEnginePluginIndex,
                onInstallFromIndex = settingsViewModel::installEnginePluginFromIndex,
                onInstallFromUrl = settingsViewModel::installEnginePluginFromUrl,
                onInstallFromBytes = settingsViewModel::installEnginePluginFromBytes,
                onRemove = settingsViewModel::removeEnginePlugin,
                onRestartApp = settingsViewModel::restartApp,
                onBack = onBack,
            )
        }

        "backup" -> {
            val webDavConfig by settingsViewModel.webDavConfigFlow.collectAsStateWithLifecycle(
                initialValue = WebDavConfig(),
            )
            val port = settingsViewModel.backupPort
            BackupDetailScreen(
                webDavConfig = webDavConfig,
                defaultFileName = port::defaultBackupFileName,
                isEncryptedBackup = port::isEncryptedBackup,
                onExportToWriter = port::exportToWriter,
                onRestoreFromJson = port::restoreFromJson,
                onSaveWebDavConfig = port::saveWebDavConfig,
                onTestWebDav = port::testWebDav,
                onListWebDavBackups = port::listWebDavBackups,
                onBackupToWebDav = port::backupToWebDav,
                onDownloadWebDavBackup = port::downloadWebDavBackup,
                onDeleteWebDavBackup = port::deleteWebDavBackup,
                onBack = onBack,
            )
        }

        "subtitles" -> SubtitleProvidersDetailScreen(
            settings = sourcesUiState.settings,
            onSaveOpenSubtitles = settingsViewModel::setOpenSubtitlesConfig,
            onProbeOpenSubtitles = settingsViewModel::testOpenSubtitlesConfig,
            onSaveAssrtToken = settingsViewModel::setAssrtApiToken,
            onProbeAssrtToken = settingsViewModel::testAssrtApiToken,
            onBack = onBack,
        )

        "about" -> AboutDetailScreen(
            autoCheckUpdate = sourcesUiState.settings.autoCheckUpdate,
            updateChannel = sourcesUiState.settings.updateChannel,
            isCheckingUpdate = isCheckingUpdate,
            availableUpdate = availableUpdate,
            onToggleAutoCheckUpdate = settingsViewModel::setAutoCheckUpdate,
            onSelectUpdateChannel = settingsViewModel::setUpdateChannel,
            onCheckForUpdate = {
                settingsViewModel.checkForUpdateManually { result ->
                    when (result) {
                        UpdateCheckResult.UpToDate ->
                            appToastController.show("当前已是最新版本")
                        is UpdateCheckResult.UpdateAvailable ->
                            onOpenManualUpdateSheet(result.release)
                        is UpdateCheckResult.Failed ->
                            appToastController.show("检查更新失败：${result.message}")
                    }
                }
            },
            onOpenAvailableUpdate = onOpenManualUpdateSheet,
            onBack = onBack,
        )
    }
}

@Composable
private fun LiquidSideNavigationRail(
    selectedTabIndex: Int,
    backdrop: Backdrop,
    onSelectTab: (VelaDestination) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glassStyle = LocalLiquidGlassStyle.current
    val isLightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val railColor = glassStyle.tabScrimColor(MaterialTheme.colorScheme.surfaceContainerLowest)
    val accent = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier.width(76.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { RoundedCornerShape(32.dp) },
                    effects = { glassStyle.applyTabEffects(this) },
                    highlight = { glassStyle.tabHighlight(isLightTheme) },
                    shadow = { glassStyle.tabShadow(isLightTheme) },
                    onDrawSurface = { drawRect(railColor) },
                )
                .clip(RoundedCornerShape(32.dp))
                .padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VelaDestination.entries.forEachIndexed { index, destination ->
                val selected = index == selectedTabIndex
                val contentTint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant
                val pillColor = if (selected) accent.copy(alpha = if (isLightTheme) 0.14f else 0.2f) else Color.Transparent
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(pillColor)
                        .clickable(role = Role.Tab) { onSelectTab(destination) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = destination.label,
                        tint = contentTint,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = destination.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentTint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        LiquidGlassAddFab(
            backdrop = backdrop,
            onClick = onAddClick,
        )
        Spacer(modifier = Modifier.width(1.dp))
    }
}

@Composable
private fun LiquidGlassAddFab(
    backdrop: Backdrop,
    onClick: () -> Unit,
) {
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
                backdrop = backdrop,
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
                    val p = fabPressProgress
                    val s = 1f + 0.1f * p
                    scaleX = s
                    scaleY = s
                },
                onDrawSurface = {
                    val p = fabPressProgress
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
                onClick = onClick,
            ),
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
