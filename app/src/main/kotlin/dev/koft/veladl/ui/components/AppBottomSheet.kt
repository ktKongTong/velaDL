package dev.koft.veladl.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.koft.veladl.ui.components.liquid.LiquidMenuController
import dev.koft.veladl.ui.components.liquid.LiquidMenuOverlay
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.platform.LocalTopWindowChromePadding
import dev.koft.veladl.ui.platform.LocalVelaWindowSizeClass
import dev.koft.veladl.ui.platform.PlatformBackHandler

/** Default Prism text styles used by the shared sheet chrome. */
object AppSheetText {
    val title: TextStyle = TextStyle(
        fontSize = 20.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
    )
}

data class AppSheetAction(
    val icon: ImageVector,
    val description: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val isLoading: Boolean = false,
    val highlighted: Boolean = false,
    val label: String? = null,
)

enum class AppSheetVariant { Form, ImmersiveDetail }

@Stable
class RightSideSheetEntry(
    val key: Any,
    renderer: @Composable () -> Unit,
) {
    var renderer: @Composable () -> Unit by mutableStateOf(renderer)
    var onDismiss: () -> Unit by mutableStateOf({})
    val visibleState: MutableTransitionState<Boolean> = MutableTransitionState(false)
}

/**
 * In-window host for wide-screen right-side sheets so sheets render inside the primary window
 * without spawning a secondary native Dialog window (avoiding stretched aspect ratios and
 * multi-window Metal/Skiko compositing overhead on macOS).
 */
@Stable
class RightSideSheetHost {
    val entries = mutableStateListOf<RightSideSheetEntry>()

    fun put(entry: RightSideSheetEntry) {
        if (entry !in entries) entries.add(entry)
        entry.visibleState.targetState = true
    }

    fun remove(entry: RightSideSheetEntry) {
        entry.visibleState.targetState = false
    }

    fun finalizeRemoval(entry: RightSideSheetEntry) {
        if (!entry.visibleState.targetState && !entry.visibleState.currentState && entry.visibleState.isIdle) {
            entries.remove(entry)
        }
    }
}

val LocalRightSideSheetHost = staticCompositionLocalOf<RightSideSheetHost?> { null }

/**
 * Host for wide-screen (`Expanded`) inline third-pane detail views (e.g., Settings sub-panels).
 * When mounted, [AppBottomSheet] renders directly inside the third pane instead of opening an
 * overlaid [RightSideSheet], keeping Settings navigation visually consistent.
 */
@Stable
class InlinePaneHost {
    var current: RightSideSheetEntry? by mutableStateOf(null)
        private set

    fun put(entry: RightSideSheetEntry) {
        val prev = current
        if (prev !== entry && prev != null) {
            prev.onDismiss()
        }
        current = entry
    }

    fun remove(entry: RightSideSheetEntry) {
        if (current === entry) {
            current = null
        }
    }

    fun dismissCurrent() {
        val active = current
        current = null
        active?.onDismiss?.invoke()
    }
}

val LocalInlinePaneHost = staticCompositionLocalOf<InlinePaneHost?> { null }

/**
 * Scoped host passed only to Settings' top-level sub-panels so nested dialogs opened inside
 * detail routes keep using [RightSideSheetOverlay] instead of replacing the route pane.
 */
val LocalSettingsPaneHost = staticCompositionLocalOf<InlinePaneHost?> { null }

@Composable
fun RightSideSheetOverlay(
    host: RightSideSheetHost,
    modifier: Modifier = Modifier,
) {
    val activeEntries = host.entries.filter { it.visibleState.targetState }
    val active = activeEntries.isNotEmpty()
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = active,
            enter = fadeIn(tween(220, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        host.entries.lastOrNull { it.visibleState.targetState }?.onDismiss?.invoke()
                    },
            )
        }

        host.entries.forEach { entry ->
            key(entry.key) {
                val isTop = activeEntries.lastOrNull() === entry
                LaunchedEffect(
                    entry.visibleState.currentState,
                    entry.visibleState.targetState,
                    entry.visibleState.isIdle,
                ) {
                    host.finalizeRemoval(entry)
                }
                AnimatedVisibility(
                    visibleState = entry.visibleState,
                    enter = slideInHorizontally(
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                    ) { it } + fadeIn(tween(180, easing = FastOutSlowInEasing)),
                    exit = slideOutHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                    ) { it } + fadeOut(tween(150, easing = FastOutSlowInEasing)),
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Box(modifier = Modifier.fillMaxHeight()) {
                        entry.renderer()
                        if (!isTop && entry.visibleState.targetState) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(Color.Black.copy(alpha = 0.14f)),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The single adaptive Sheet shell for the whole app (FLClash Prism visual language).
 *
 * - On `Compact` windows: renders [ModalBottomSheet] with 38dp top corners and drag handle.
 * - On `Medium` / `Expanded` windows: renders an in-window full-height `RightSideSheet`
 *   docked to the trailing edge (falling back to a right-aligned [Dialog] if no host is mounted).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    variant: AppSheetVariant = AppSheetVariant.Form,
    title: String = "",
    onLeadingClick: (() -> Unit)? = null,
    leadingIcon: ImageVector = Icons.Rounded.Close,
    leadingDescription: String = "关闭",
    actions: List<AppSheetAction> = emptyList(),
    pageKey: String = title,
    containerColor: Color? = null,
    contentScrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowSizeClass = LocalVelaWindowSizeClass.current
    val defaultPageColor = prismSurfaceColor(PrismSurfaceLevel.page)
    val pageColor = containerColor ?: defaultPageColor
    val effectiveLeadingClick = onLeadingClick ?: onDismissRequest

    if (windowSizeClass.isExpanded) {
        val inlineHost = LocalInlinePaneHost.current
        if (inlineHost != null) {
            val latestContent by rememberUpdatedState(content)
            val latestActions by rememberUpdatedState(actions)
            val latestTitle by rememberUpdatedState(title)
            val latestPageKey by rememberUpdatedState(pageKey)
            val latestPageColor by rememberUpdatedState(pageColor)
            val latestLeadingClick by rememberUpdatedState(effectiveLeadingClick)
            val latestOnLeadingClick by rememberUpdatedState(onLeadingClick)
            val latestLeadingIcon by rememberUpdatedState(leadingIcon)
            val latestLeadingDesc by rememberUpdatedState(leadingDescription)
            val latestVariant by rememberUpdatedState(variant)
            val latestScrollable by rememberUpdatedState(contentScrollable)
            val latestModifier by rememberUpdatedState(modifier)

            val entry = remember {
                RightSideSheetEntry(key = Any()) {
                    Box(
                        modifier = latestModifier
                            .fillMaxSize()
                            .background(latestPageColor),
                    ) {
                        AppSheetInnerChrome(
                            isSideSheet = true,
                            variant = latestVariant,
                            title = latestTitle,
                            pageColor = latestPageColor,
                            onLeadingClick = latestOnLeadingClick,
                            effectiveLeadingClick = latestLeadingClick,
                            leadingIcon = latestLeadingIcon,
                            leadingDescription = latestLeadingDesc,
                            actions = latestActions,
                            pageKey = latestPageKey,
                            contentScrollable = latestScrollable,
                            content = latestContent,
                        )
                    }
                }
            }
            entry.onDismiss = latestLeadingClick

            DisposableEffect(inlineHost, entry) {
                inlineHost.put(entry)
                onDispose { inlineHost.remove(entry) }
            }
            return
        }
    }

    if (windowSizeClass.isMediumOrExpanded) {
        val sideWidth = if (variant == AppSheetVariant.ImmersiveDetail) 520.dp else 440.dp
        val host = LocalRightSideSheetHost.current
        if (host != null) {
            val latestContent by rememberUpdatedState(content)
            val latestActions by rememberUpdatedState(actions)
            val latestTitle by rememberUpdatedState(title)
            val latestPageKey by rememberUpdatedState(pageKey)
            val latestPageColor by rememberUpdatedState(pageColor)
            val latestLeadingClick by rememberUpdatedState(effectiveLeadingClick)
            val latestOnLeadingClick by rememberUpdatedState(onLeadingClick)
            val latestLeadingIcon by rememberUpdatedState(leadingIcon)
            val latestLeadingDesc by rememberUpdatedState(leadingDescription)
            val latestVariant by rememberUpdatedState(variant)
            val latestScrollable by rememberUpdatedState(contentScrollable)
            val latestModifier by rememberUpdatedState(modifier)
            val latestSideWidth by rememberUpdatedState(sideWidth)

            val entry = remember {
                RightSideSheetEntry(key = Any()) {
                    RightSideSheetSurface(
                        sideWidth = latestSideWidth,
                        pageColor = latestPageColor,
                        variant = latestVariant,
                        title = latestTitle,
                        onLeadingClick = latestOnLeadingClick,
                        effectiveLeadingClick = latestLeadingClick,
                        leadingIcon = latestLeadingIcon,
                        leadingDescription = latestLeadingDesc,
                        actions = latestActions,
                        pageKey = latestPageKey,
                        contentScrollable = latestScrollable,
                        modifier = latestModifier,
                        content = latestContent,
                    )
                }
            }
            entry.onDismiss = latestLeadingClick

            DisposableEffect(host, entry) {
                host.put(entry)
                onDispose { host.remove(entry) }
            }
            return
        }

        Dialog(
            onDismissRequest = effectiveLeadingClick,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                RightSideSheetSurface(
                    sideWidth = sideWidth,
                    pageColor = pageColor,
                    variant = variant,
                    title = title,
                    onLeadingClick = onLeadingClick,
                    effectiveLeadingClick = effectiveLeadingClick,
                    leadingIcon = leadingIcon,
                    leadingDescription = leadingDescription,
                    actions = actions,
                    pageKey = pageKey,
                    contentScrollable = contentScrollable,
                    modifier = modifier.align(Alignment.CenterEnd),
                    content = content,
                )
            }
        }
        return
    }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(
        onDismissRequest = effectiveLeadingClick,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        containerColor = pageColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
        modifier = modifier,
    ) {
        AppSheetInnerChrome(
            isSideSheet = false,
            variant = variant,
            title = title,
            pageColor = pageColor,
            onLeadingClick = onLeadingClick,
            effectiveLeadingClick = effectiveLeadingClick,
            leadingIcon = leadingIcon,
            leadingDescription = leadingDescription,
            actions = actions,
            pageKey = pageKey,
            contentScrollable = contentScrollable,
            content = content,
        )
    }
}

@Composable
private fun RightSideSheetSurface(
    sideWidth: androidx.compose.ui.unit.Dp,
    pageColor: Color,
    variant: AppSheetVariant,
    title: String,
    onLeadingClick: (() -> Unit)?,
    effectiveLeadingClick: () -> Unit,
    leadingIcon: ImageVector,
    leadingDescription: String,
    actions: List<AppSheetAction>,
    pageKey: String,
    contentScrollable: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
        color = pageColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 20.dp,
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
        ),
        modifier = modifier
            .fillMaxHeight()
            .width(sideWidth)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
    ) {
        AppSheetInnerChrome(
            isSideSheet = true,
            variant = variant,
            title = title,
            pageColor = pageColor,
            onLeadingClick = onLeadingClick,
            effectiveLeadingClick = effectiveLeadingClick,
            leadingIcon = leadingIcon,
            leadingDescription = leadingDescription,
            actions = actions,
            pageKey = pageKey,
            contentScrollable = contentScrollable,
            content = content,
        )
    }
}

@Composable
private fun AppSheetInnerChrome(
    isSideSheet: Boolean,
    variant: AppSheetVariant,
    title: String,
    pageColor: Color,
    onLeadingClick: (() -> Unit)?,
    effectiveLeadingClick: () -> Unit,
    leadingIcon: ImageVector,
    leadingDescription: String,
    actions: List<AppSheetAction>,
    pageKey: String,
    contentScrollable: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardColor = prismSurfaceColor(PrismSurfaceLevel.card)
    val subtleBorder = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
    val sheetMenuController = remember { LiquidMenuController() }
    val sheetBackdrop = rememberLayerBackdrop {
        drawRect(pageColor)
        drawContent()
    }
    CompositionLocalProvider(
        LocalPrismSurfaceLevel provides PrismSurfaceLevel.page,
        LocalLiquidMenuController provides sheetMenuController,
    ) {
        PlatformBackHandler(enabled = onLeadingClick != null || isSideSheet) {
            effectiveLeadingClick()
        }

        val appToastController = LocalAppToastController.current
        DisposableEffect(appToastController, isSideSheet) {
            if (!isSideSheet) {
                AppToastWindowRegistry.onModalWindowAttached()
            }
            onDispose {
                if (!isSideSheet) {
                    AppToastWindowRegistry.onModalWindowDetached()
                    if (appToastController != null) {
                        val activeId = appToastController.current.value?.id
                        if (activeId != null) appToastController.dismiss(activeId)
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().then(if (isSideSheet) Modifier.fillMaxHeight() else Modifier)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isSideSheet) Modifier.fillMaxHeight() else Modifier)
                    .layerBackdrop(sheetBackdrop),
            ) {
                when (variant) {
                    AppSheetVariant.ImmersiveDetail -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isSideSheet) Modifier.fillMaxHeight() else Modifier.imePadding().navigationBarsPadding()),
                        ) {
                            if (contentScrollable) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (isSideSheet) Modifier.weight(1f) else Modifier)
                                        .verticalScroll(rememberScrollState()),
                                ) {
                                    content()
                                }
                            } else {
                                content()
                            }
                        }
                    }

                    AppSheetVariant.Form -> {
                        val topChromeDp = LocalTopWindowChromePadding.current
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isSideSheet) {
                                        Modifier
                                            .fillMaxHeight()
                                            .statusBarsPadding()
                                            .padding(top = topChromeDp + 12.dp)
                                    } else {
                                        Modifier.statusBarsPadding().imePadding().navigationBarsPadding()
                                    },
                                ),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().background(pageColor)) {
                                if (!isSideSheet) {
                                    AppSheetDragHandle(modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = cardColor,
                                        border = BorderStroke(0.5.dp, subtleBorder),
                                        shadowElevation = 0.dp,
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .size(40.dp)
                                            .clickable(onClick = effectiveLeadingClick),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = leadingIcon,
                                                contentDescription = leadingDescription,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(22.dp),
                                            )
                                        }
                                    }

                                    if (title.isNotBlank()) {
                                        Text(
                                            text = title,
                                            style = AppSheetText.title,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .widthIn(max = if (isSideSheet) 240.dp else 190.dp)
                                                .padding(horizontal = 6.dp),
                                        )
                                    }

                                    if (actions.isNotEmpty()) {
                                        Surface(
                                            shape = CircleShape,
                                            color = cardColor,
                                            border = BorderStroke(0.5.dp, subtleBorder),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier
                                                .align(Alignment.CenterEnd)
                                                .height(40.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 4.dp),
                                            ) {
                                                actions.forEachIndexed { index, action ->
                                                    if (index > 0) {
                                                        Box(
                                                            modifier = Modifier
                                                                .width(0.5.dp)
                                                                .height(18.dp)
                                                                .background(
                                                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                                                ),
                                                        )
                                                    }
                                                    val isTextAction = !action.label.isNullOrBlank()
                                                    Box(
                                                        modifier = Modifier
                                                            .then(
                                                                if (isTextAction) {
                                                                    Modifier
                                                                        .height(36.dp)
                                                                        .clip(CircleShape)
                                                                        .clickable(enabled = action.enabled, onClick = action.onClick)
                                                                        .padding(horizontal = 12.dp)
                                                                } else {
                                                                    Modifier
                                                                        .size(36.dp)
                                                                        .clip(CircleShape)
                                                                        .clickable(enabled = action.enabled, onClick = action.onClick)
                                                                },
                                                            ),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        val actionTint = when {
                                                            !action.enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                                                            action.highlighted -> MaterialTheme.colorScheme.primary
                                                            else -> MaterialTheme.colorScheme.onSurface
                                                        }
                                                        if (action.isLoading) {
                                                            CircularProgressIndicator(
                                                                modifier = Modifier.size(18.dp),
                                                                strokeWidth = 2.dp,
                                                            )
                                                        } else if (isTextAction) {
                                                            Text(
                                                                text = action.label,
                                                                style = MaterialTheme.typography.labelLarge,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = actionTint,
                                                                maxLines = 1,
                                                                softWrap = false,
                                                            )
                                                        } else {
                                                            Icon(
                                                                imageVector = action.icon,
                                                                contentDescription = action.description,
                                                                tint = actionTint,
                                                                modifier = Modifier.size(21.dp),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                Box(modifier = Modifier.fillMaxWidth().height(10.dp))
                            }

                            AnimatedContent(
                                targetState = pageKey,
                                transitionSpec = {
                                    (slideInHorizontally(tween(260)) { it } + fadeIn(tween(180)))
                                        .togetherWith(
                                            slideOutHorizontally(tween(260)) { -it / 3 } + fadeOut(tween(150)),
                                        )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = isSideSheet),
                                label = "app_sheet_page",
                            ) { _ ->
                                if (contentScrollable) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(rememberScrollState())
                                            .padding(bottom = 28.dp),
                                    ) {
                                        content()
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 28.dp),
                                    ) {
                                        content()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (variant == AppSheetVariant.ImmersiveDetail && !isSideSheet) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 9.dp)
                        .width(36.dp)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.22f))
                        .padding(horizontal = 0.5.dp, vertical = 0.75.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.82f)),
                    )
                }
            }

            if (variant == AppSheetVariant.ImmersiveDetail && isSideSheet) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                    border = BorderStroke(0.5.dp, subtleBorder),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                        .size(36.dp)
                        .clickable(onClick = effectiveLeadingClick),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = leadingDescription,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            LiquidMenuOverlay(
                controller = sheetMenuController,
                backdrop = sheetBackdrop,
                bottomGuard = 0.dp,
            )

            if (appToastController != null) {
                AppToastHost(
                    controller = appToastController,
                    bottomPadding = 20.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AppSheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().height(PrismSpacing.sheetDragHandleHeight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(PrismSpacing.sheetDragHandleWidth)
                .height(PrismSpacing.sheetDragHandleHeight)
                .background(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    shape = CircleShape,
                ),
        )
    }
}
