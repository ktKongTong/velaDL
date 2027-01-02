package dev.koft.veladl.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.path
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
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
import dev.koft.veladl.ui.components.InlinePaneHost
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.LocalRightSideSheetHost
import dev.koft.veladl.ui.components.LocalSettingsPaneHost
import dev.koft.veladl.ui.components.MagnetPickerSheet
import dev.koft.veladl.ui.components.RightSideSheetHost
import dev.koft.veladl.ui.components.RightSideSheetOverlay
import dev.koft.veladl.ui.components.liquid.LiquidBottomTab
import dev.koft.veladl.ui.components.liquid.LiquidBottomTabs
import dev.koft.veladl.ui.components.liquid.LiquidMenuController
import dev.koft.veladl.ui.components.liquid.LiquidMenuOverlay
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.LocalTopWindowChromePadding
import dev.koft.veladl.ui.platform.LocalVelaWindowSizeClass
import dev.koft.veladl.ui.platform.LocalWindowDragArea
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
    val rightSideSheetHost = remember { RightSideSheetHost() }
    val settingsPaneHost = remember { InlinePaneHost() }
    var isSidebarExpanded by remember { mutableStateOf(true) }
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
    val topChromePadding = LocalTopWindowChromePadding.current
    val windowDragArea = LocalWindowDragArea.current
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowSizeClass = VelaWindowSizeClass.fromWidth(maxWidth)
        val useSideRail = windowSizeClass.isMediumOrExpanded
        val useSplitSettings = windowSizeClass.isExpanded
        val effectiveSidebarExpanded = useSideRail && isSidebarExpanded && useSplitSettings
        // Single phase-locked progress drives width, label alpha, and bottom CTA in unison so
        // icons never jump horizontally during collapse/expand.
        val sidebarExpandProgress by animateFloatAsState(
            targetValue = if (effectiveSidebarExpanded) 1f else 0f,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "sidebar_expand_progress",
        )
        val railReserveStart = if (useSideRail) {
            lerp(68.dp, 200.dp, sidebarExpandProgress)
        } else {
            0.dp
        }
        val screenPadding = PaddingValues(
            top = if (useSideRail) {
                statusPadding.calculateTopPadding()
            } else {
                statusPadding.calculateTopPadding() + topChromePadding
            },
            bottom = if (useSideRail) navBarBottomPadding + 20.dp else navBarBottomPadding + 116.dp,
        )

        val selectTabAdaptive: (VelaDestination) -> Unit = { destination ->
            if (useSideRail) {
                val target = destination.ordinal
                tabSwitchJob?.cancel()
                pendingTabIndex = null
                coroutineScope.launch {
                    pagerAlpha.snapTo(1f)
                    pagerShift.snapTo(0f)
                    pagerState.scrollToPage(target)
                }
            } else {
                selectTab(destination)
            }
        }

        LaunchedEffect(useSplitSettings) {
            if (useSplitSettings && detailStack.isNotEmpty()) {
                splitSettingsRoute = detailStack.last()
                detailStack.clear()
            }
        }

        val openSettingsRoute: (String) -> Unit = { route ->
            if (useSplitSettings) {
                settingsPaneHost.dismissCurrent()
                splitSettingsRoute = route
            } else {
                detailStack.add(route)
            }
        }

        LaunchedEffect(useSplitSettings) {
            if (!useSplitSettings && settingsPaneHost.current != null) {
                settingsPaneHost.dismissCurrent()
            }
        }

        CompositionLocalProvider(
            LocalVelaWindowSizeClass provides windowSizeClass,
            LocalTopWindowChromePadding provides (if (useSideRail) 0.dp else topChromePadding),
            LocalLiquidMenuController provides liquidMenuController,
            LocalAppToastController provides appToastController,
            LocalWallpaperBackdrop provides wallpaperBackdrop,
            LocalRightSideSheetHost provides rightSideSheetHost,
            LocalSettingsPaneHost provides (if (useSplitSettings) settingsPaneHost else null),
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

                // Transparent macOS titlebar drag zone behind interactive page/header controls so
                // empty top chrome stays draggable without intercepting toolbar button clicks.
                if (topChromePadding > 0.dp) {
                    windowDragArea(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(topChromePadding),
                    )
                }

                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = if (useSideRail) 0 else 2,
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
                                    onNavigateToTasks = { selectTabAdaptive(VelaDestination.Tasks) },
                                )
                            },
                            onNavigateToTasks = { selectTabAdaptive(VelaDestination.Tasks) },
                            onNavigateToSettings = { selectTabAdaptive(VelaDestination.Settings) },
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
                                        val activeInlinePane = settingsPaneHost.current
                                        if (activeInlinePane != null) {
                                            androidx.compose.runtime.key(activeInlinePane.key) {
                                                activeInlinePane.renderer()
                                            }
                                        } else {
                                            SettingsDetailRouteContent(
                                                route = splitSettingsRoute,
                                                settingsViewModel = settingsViewModel,
                                                isCheckingUpdate = isCheckingUpdate,
                                                availableUpdate = availableUpdate,
                                                onOpenPluginStore = {
                                                    settingsPaneHost.dismissCurrent()
                                                    splitSettingsRoute = "plugin_store"
                                                },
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

                // Adaptive Navigation: FlClash-style collapsible left sidebar (Medium/Expanded) vs Bottom Dock (Compact)
                if (useSideRail) {
                    CollapsibleSidebar(
                        selectedTabIndex = selectedTabIndex,
                        expandProgress = sidebarExpandProgress,
                        expanded = effectiveSidebarExpanded,
                        canToggleExpand = useSplitSettings,
                        width = railReserveStart,
                        topChromePadding = topChromePadding,
                        onToggleExpand = { isSidebarExpanded = !isSidebarExpanded },
                        onSelectTab = selectTabAdaptive,
                        onAddClick = { tasksViewModel.openAddMagnetSheet() },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxHeight(),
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

                RightSideSheetOverlay(
                    host = rightSideSheetHost,
                    modifier = Modifier.fillMaxSize(),
                )

                LiquidMenuOverlay(
                    controller = liquidMenuController,
                    backdrop = dockBackdrop,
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
                        onNavigateToTasks = { selectTabAdaptive(VelaDestination.Tasks) },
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
                        onNavigateToTasks = { selectTabAdaptive(VelaDestination.Tasks) },
                    )
                },
            )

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
        }
    }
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
                hostTarget = settingsViewModel.enginePluginHostTarget,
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
private fun CollapsibleSidebar(
    selectedTabIndex: Int,
    expandProgress: Float,
    expanded: Boolean,
    canToggleExpand: Boolean,
    width: Dp,
    topChromePadding: Dp,
    onToggleExpand: () -> Unit,
    onSelectTab: (VelaDestination) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val sidebarBg = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = if (isLightTheme) 0.86f else 0.9f)
    val dividerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val selectedBg = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isLightTheme) 0.08f else 0.12f)
    val accent = MaterialTheme.colorScheme.primary
    // Fade labels in slightly after width starts expanding, and out before collapse finishes.
    val labelAlpha = ((expandProgress - 0.18f) / 0.82f).coerceIn(0f, 1f)
    val labelOffsetX = (1f - expandProgress) * -8f

    Row(modifier = modifier.width(width).background(sidebarBg)) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(
                    start = 10.dp,
                    end = 10.dp,
                    top = topChromePadding + 10.dp,
                    bottom = 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (canToggleExpand) {
                // Match nav item geometry (20dp icon at start=14dp) with no resting background,
                // keeping the toggle icon aligned vertically with the tabs below in both states.
                Box(
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .size(width = 48.dp, height = 38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onToggleExpand)
                        .padding(start = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Icon(
                        imageVector = SidebarToggleIcon,
                        contentDescription = if (expanded) "收起" else "展开",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            VelaDestination.entries.forEachIndexed { index, destination ->
                val selected = index == selectedTabIndex
                val contentTint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) selectedBg else Color.Transparent)
                        .clickable(role = Role.Tab) { onSelectTab(destination) },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(3.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accent),
                        )
                    }
                    // Collapsed inner width is 48dp; 20dp icon at start=14dp is centered when collapsed
                    // and never shifts horizontally during expand/collapse.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = destination.icon,
                            contentDescription = destination.label,
                            tint = if (selected) accent else contentTint,
                            modifier = Modifier.size(20.dp),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clipToBounds(),
                        ) {
                            Text(
                                text = destination.label,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = contentTint,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                                modifier = Modifier
                                    .padding(start = 12.dp, end = 10.dp)
                                    .graphicsLayer {
                                        alpha = labelAlpha
                                        translationX = labelOffsetX
                                    },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = accent.copy(alpha = if (isLightTheme) 0.14f else 0.2f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onAddClick),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "添加磁力或种子",
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clipToBounds(),
                    ) {
                        Text(
                            text = "添加下载",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier
                                .padding(start = 10.dp, end = 10.dp)
                                .graphicsLayer {
                                    alpha = labelAlpha
                                    translationX = labelOffsetX
                                },
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(0.5.dp)
                .background(dividerColor),
        )
    }
}

private val SidebarToggleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "SidebarLeft",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        // Outer rounded frame matching macOS / FlClash left sidebar toggle.
        path(
            fill = null,
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.5f, 4.5f)
            lineTo(17.5f, 4.5f)
            quadTo(20.5f, 4.5f, 20.5f, 7.5f)
            lineTo(20.5f, 16.5f)
            quadTo(20.5f, 19.5f, 17.5f, 19.5f)
            lineTo(6.5f, 19.5f)
            quadTo(3.5f, 19.5f, 3.5f, 16.5f)
            lineTo(3.5f, 7.5f)
            quadTo(3.5f, 4.5f, 6.5f, 4.5f)
            close()
            // Left pane divider line.
            moveTo(9f, 4.8f)
            lineTo(9f, 19.2f)
        }
        // Three small indicator dots inside the left pane.
        val r = 0.85f
        for (cy in listOf(8.6f, 12f, 15.4f)) {
            path(fill = stroke) {
                moveTo(6.25f, cy - r)
                arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, 6.24f, cy - r)
                close()
            }
        }
    }.build()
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
