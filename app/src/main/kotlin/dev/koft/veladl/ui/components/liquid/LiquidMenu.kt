package dev.koft.veladl.ui.components.liquid

import androidx.compose.animation.AnimatedContent
import dev.koft.veladl.ui.platform.PlatformBackHandler
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.roundToInt

data class LiquidMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val selectedProvider: (() -> Boolean)? = null,
    val isDestructive: Boolean = false,
    val subtitle: String? = null,
    val leadingContent: (@Composable () -> Unit)? = null,
    val subItems: List<LiquidMenuItem> = emptyList(),
    val keepsOpen: Boolean = false,
    val dividerBefore: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit = {},
) {
    val hasSubMenu: Boolean get() = subItems.isNotEmpty()
}

data class LiquidMenuRequest(
    val anchorBoundsInRoot: Rect,
    val items: List<LiquidMenuItem>,
    val alignEnd: Boolean = false,
    val matchAnchorWidth: Boolean = false,
    val itemsProvider: (@Composable () -> List<LiquidMenuItem>)? = null,
)

data class LiquidMenuLevel(
    val title: String,
    val icon: ImageVector? = null,
    val items: List<LiquidMenuItem>,
)

@Stable
class LiquidMenuController {
    var activeRequest by mutableStateOf<LiquidMenuRequest?>(null)
        private set

    /** Labels of the drilled-in sub-menu levels (empty = root menu). */
    var path by mutableStateOf<List<String>>(emptyList())
        private set

    val isShowingSubMenu: Boolean get() = path.isNotEmpty()

    /** Resolved from the latest items/itemsProvider along [targetPath] so checkmarks and sub items never go stale. */
    fun resolveLevels(
        rootItems: List<LiquidMenuItem>,
        targetPath: List<String> = path,
    ): List<LiquidMenuLevel> {
        val levels = mutableListOf<LiquidMenuLevel>()
        var currentItems = rootItems
        for (label in targetPath) {
            val owner = currentItems.firstOrNull { it.label == label && it.hasSubMenu } ?: break
            currentItems = owner.subItems
            levels.add(LiquidMenuLevel(title = owner.label, icon = owner.icon, items = currentItems))
        }
        return levels
    }

    val currentLevelItems: List<LiquidMenuItem>
        get() = resolveLevels(activeRequest?.items.orEmpty()).lastOrNull()?.items ?: activeRequest?.items.orEmpty()

    fun pushSubMenu(item: LiquidMenuItem) {
        if (!item.hasSubMenu) return
        path = path + item.label
    }

    fun popLevel(): Boolean {
        if (path.isEmpty()) return false
        path = path.dropLast(1)
        return true
    }

    fun handleBack(): Boolean {
        if (activeRequest == null) return false
        if (popLevel()) return true
        dismiss()
        return true
    }

    fun dismiss() {
        activeRequest = null
        path = emptyList()
    }

    fun show(
        anchorBoundsInRoot: Rect,
        items: List<LiquidMenuItem>,
        alignEnd: Boolean = false,
        matchAnchorWidth: Boolean = false,
        itemsProvider: (@Composable () -> List<LiquidMenuItem>)? = null,
    ) {
        path = emptyList()
        activeRequest = LiquidMenuRequest(
            anchorBoundsInRoot = anchorBoundsInRoot,
            items = items,
            alignEnd = alignEnd,
            matchAnchorWidth = matchAnchorWidth,
            itemsProvider = itemsProvider,
        )
    }
}

val LocalLiquidMenuController = staticCompositionLocalOf<LiquidMenuController?> { null }

/**
 * In-window Liquid Glass dropdown menu overlay powered by Kyant0/AndroidLiquidGlass (`drawBackdrop`).
 *
 * Supports FLClash-style multi-level menus inside ONE glass card:
 * - Rows with `subItems` push a level in place (card morphs size, top shows a clickable sub-page header row).
 * - System back pops one level before dismissing the whole menu.
 * - `keepsOpen` rows toggle without dismissing the menu.
 *
 * Rendered as a sibling above the sampling `layerBackdrop` (root or sheet-scoped).
 */
@OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
@Composable
fun LiquidMenuOverlay(
    controller: LiquidMenuController,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    bottomGuard: androidx.compose.ui.unit.Dp = 96.dp,
) {
    val activeRequest = controller.activeRequest
    var displayedRequest by remember { mutableStateOf<LiquidMenuRequest?>(null) }
    var displayedPath by remember { mutableStateOf<List<String>>(emptyList()) }
    var entered by remember { mutableStateOf(false) }

    LaunchedEffect(activeRequest) {
        if (activeRequest != null) {
            displayedRequest = activeRequest
            displayedPath = controller.path
            entered = true
        } else if (displayedRequest != null) {
            entered = false
            delay(130L)
            if (controller.activeRequest == null) {
                displayedRequest = null
                displayedPath = emptyList()
            }
        }
    }
    LaunchedEffect(activeRequest, controller.path) {
        if (activeRequest != null) {
            displayedPath = controller.path
        }
    }

    val request = activeRequest ?: displayedRequest ?: return
    val effectivePath = if (activeRequest != null) controller.path else displayedPath
    val isLightTheme = MaterialTheme.colorScheme.surface.luminance() >= 0.5f
    val density = LocalDensity.current

    PlatformBackHandler(enabled = activeRequest != null) { controller.handleBack() }

    var menuSize by remember(request) { mutableStateOf(IntSize.Zero) }
    val isShowing = activeRequest != null && entered

    val animProgress by animateFloatAsState(
        targetValue = if (isShowing) 1f else 0f,
        animationSpec = if (isShowing) {
            spring(dampingRatio = 0.86f, stiffness = 700f)
        } else {
            tween(durationMillis = 120, easing = FastOutLinearInEasing)
        },
        label = "liquid_menu_scale",
    )
    val animAlpha by animateFloatAsState(
        targetValue = if (isShowing) 1f else 0f,
        animationSpec = if (isShowing) {
            tween(durationMillis = 140, easing = FastOutSlowInEasing)
        } else {
            tween(durationMillis = 120, easing = FastOutLinearInEasing)
        },
        label = "liquid_menu_alpha",
    )

    val menuShape = RoundedCornerShape(22.dp)
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
        alpha = if (isLightTheme) 0.80f else 0.76f,
    )
    val scrollState = rememberScrollState()
    val rootItems = request.itemsProvider?.invoke() ?: request.items
    val levels = controller.resolveLevels(rootItems, effectivePath)
    val levelItems = levels.lastOrNull()?.items ?: rootItems
    LaunchedEffect(effectivePath) {
        scrollState.scrollTo(0)
    }

    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { overlayOriginInRoot = it.positionInRoot() },
    ) {
        val maxWidthPx = constraints.maxWidth
        val maxHeightPx = constraints.maxHeight
        val marginPx = with(density) { 16.dp.roundToPx() }
        val gapPx = with(density) { 6.dp.roundToPx() }
        val bottomGuardPx = with(density) { bottomGuard.roundToPx() }

        // Dismiss scrim as a sibling BELOW the menu card: separate hit-testing trees, zero event competition.
        if (activeRequest != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { controller.dismiss() },
                    ),
            )
        }

        // Convert root-window anchor coordinates into this overlay's local coordinate space
        // (essential when mounted inside a RightSideSheet or offset container).
        val anchor = request.anchorBoundsInRoot.translate(-overlayOriginInRoot.x, -overlayOriginInRoot.y)
        val maxMenuHeightPx = (maxHeightPx - bottomGuardPx - marginPx * 2).coerceAtLeast(with(density) { 200.dp.roundToPx() })

        Box(
            modifier = Modifier
                .offset {
                    // Compute from current measured size each frame so size morphs stay anchored cleanly.
                    val w = if (menuSize.width > 0) menuSize.width else with(density) { 220.dp.roundToPx() }
                    val h = if (menuSize.height > 0) menuSize.height else with(density) { 200.dp.roundToPx() }
                    computeLiquidMenuOffset(
                        anchor = anchor,
                        menuWidthPx = w,
                        menuHeightPx = h,
                        maxWidthPx = maxWidthPx,
                        maxHeightPx = maxHeightPx,
                        marginPx = marginPx,
                        gapPx = gapPx,
                        bottomGuardPx = bottomGuardPx,
                        alignEnd = request.alignEnd,
                    )
                }
                .onSizeChanged { menuSize = it }
                .then(
                    if (request.matchAnchorWidth) {
                        Modifier.width(
                            computeLiquidMenuWidthDp(
                                anchorWidthPx = anchor.width,
                                maxWidthPx = maxWidthPx,
                                density = density.density,
                            ),
                        )
                    } else {
                        Modifier.width(IntrinsicSize.Max).widthIn(min = 188.dp, max = 288.dp)
                    },
                )
                .graphicsLayer {
                    val s = lerp(0.94f, 1f, animProgress)
                    scaleX = s
                    scaleY = s
                    alpha = animAlpha
                }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { menuShape },
                    effects = {
                        vibrancy()
                        blur(14f.dp.toPx())
                        lens(16f.dp.toPx(), 24f.dp.toPx())
                    },
                    highlight = { Highlight.Default.copy(alpha = if (isLightTheme) 0.72f else 0.55f) },
                    shadow = { Shadow(alpha = if (isLightTheme) 0.18f else 0.30f) },
                    onDrawSurface = { drawRect(surfaceColor) },
                )
                .clip(menuShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* consume taps on empty card padding without dismissing */ },
                ),
        ) {
            val maxMenuHeightDp = with(density) { maxMenuHeightPx.toDp() }

            Column(
                modifier = Modifier
                    .heightIn(max = maxMenuHeightDp)
                    .animateContentSize(
                        animationSpec = tween(
                            durationMillis = 180,
                            easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f),
                        ),
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                val currentLevel = levels.lastOrNull()
                // Sub-page header row (FLClash style: icon + current level title + chevron down)
                if (currentLevel != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { controller.popLevel() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "返回上一级",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        if (currentLevel.icon != null) {
                            Icon(
                                imageVector = currentLevel.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = currentLevel.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    )
                }

                Column(
                    modifier = Modifier
                        .heightIn(max = (maxMenuHeightDp - if (currentLevel != null) 64.dp else 0.dp).coerceAtLeast(80.dp))
                        .verticalScroll(scrollState),
                ) {
                    AnimatedContent(
                        targetState = effectivePath.size,
                        transitionSpec = {
                            val direction = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(
                                animationSpec = tween(160, easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)),
                                initialOffsetX = { it / 5 * direction },
                            ) + fadeIn(animationSpec = tween(140))).togetherWith(
                                slideOutHorizontally(
                                    animationSpec = tween(140, easing = FastOutLinearInEasing),
                                    targetOffsetX = { -it / 5 * direction },
                                ) + fadeOut(animationSpec = tween(110)),
                            ) using SizeTransform(clip = false) { _, _ -> snap() }
                        },
                        label = "liquid_menu_level",
                    ) { _ ->
                        Column {
                            levelItems.forEach { item ->
                                if (item.dividerBefore) {
                                    androidx.compose.material3.HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                    )
                                }
                                LiquidMenuRow(
                                    item = item,
                                    onSelect = {
                                        if (activeRequest == null) return@LiquidMenuRow
                                        when {
                                            item.hasSubMenu -> controller.pushSubMenu(item)
                                            item.keepsOpen -> item.onClick()
                                            else -> {
                                                controller.dismiss()
                                                item.onClick()
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun computeLiquidMenuWidthDp(
    anchorWidthPx: Float,
    maxWidthPx: Int,
    density: Float,
): androidx.compose.ui.unit.Dp {
    val safeDensity = density.coerceAtLeast(0.5f)
    val maxWidthDp = maxWidthPx / safeDensity
    val maxAllowedDp = (maxWidthDp * 0.92f).coerceAtLeast(180f)
    val anchorWidthDp = anchorWidthPx / safeDensity
    return (anchorWidthDp * 0.86f).coerceIn(180f, maxAllowedDp).dp
}

internal fun computeLiquidMenuOffset(
    anchor: Rect,
    menuWidthPx: Int,
    menuHeightPx: Int,
    maxWidthPx: Int,
    maxHeightPx: Int,
    marginPx: Int,
    gapPx: Int,
    bottomGuardPx: Int,
    alignEnd: Boolean,
): IntOffset {
    val desiredX = if (alignEnd) {
        anchor.right.roundToInt() - menuWidthPx
    } else {
        anchor.left.roundToInt()
    }
    val maxX = (maxWidthPx - menuWidthPx - marginPx).coerceAtLeast(marginPx)
    val clampedX = desiredX.coerceIn(marginPx, maxX)

    val spaceBelow = maxHeightPx - bottomGuardPx - anchor.bottom.roundToInt() - gapPx
    val desiredY = if (spaceBelow < menuHeightPx && anchor.top > menuHeightPx + gapPx) {
        anchor.top.roundToInt() - menuHeightPx - gapPx
    } else {
        anchor.bottom.roundToInt() + gapPx
    }
    val maxY = (maxHeightPx - bottomGuardPx - menuHeightPx - marginPx).coerceAtLeast(marginPx)
    val clampedY = desiredY.coerceIn(marginPx, maxY)
    return IntOffset(clampedX, clampedY)
}

@Composable
private fun LiquidMenuRow(
    item: LiquidMenuItem,
    onSelect: () -> Unit,
) {
    val enabled = item.enabled
    val isSelected = item.selectedProvider?.invoke() ?: item.selected
    val fgColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
        item.isDestructive -> MaterialTheme.colorScheme.error
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.leadingContent != null) {
            item.leadingContent.invoke()
            Spacer(modifier = Modifier.width(12.dp))
        } else if (item.icon != null) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Normal,
                color = fgColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle != null) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        when {
            item.hasSubMenu -> Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            isSelected -> Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}


