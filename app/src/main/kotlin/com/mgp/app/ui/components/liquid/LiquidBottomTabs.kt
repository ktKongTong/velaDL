package com.mgp.app.ui.components.liquid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

internal val LocalLiquidBottomTabScale = staticCompositionLocalOf { 1f }

/**
 * Floating bottom tab bar modeled after FLClash's Prism navigation dock (two-layer structure).
 *
 * - Bottom layer: one frosted-glass capsule containing the full row of neutral-tinted tabs.
 * - Top layer: a clear Liquid Glass selection lens that refracts a combined backdrop of the bottom
 *   capsule and an accent-tinted copy of the tabs, so the lens interior always shows accent-colored
 *   content bending at its rim. The lens lifts and scales slightly while active or switching tabs.
 */
@Composable
fun LiquidBottomTabs(
    selectedTabIndex: Int,
    onTabSelected: (index: Int) -> Unit,
    backdrop: Backdrop,
    tabsCount: Int,
    accentColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val safeTabsCount = tabsCount.coerceAtLeast(1)
    val isLightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val barHeight = 62f.dp
        val barPadding = 4f.dp
        val barPaddingPx = with(density) { barPadding.toPx() }
        val maxWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val tabWidth = with(density) {
            ((maxWidthPx - barPaddingPx * 2f) / safeTabsCount).coerceAtLeast(1f)
        }
        val maxPanelShiftPx = with(density) { 4f.dp.toPx() }

        val pillIndexAnim = remember { Animatable(selectedTabIndex.toFloat()) }
        val liftAnim = remember { Animatable(0f) }
        val panelOffsetAnim = remember { Animatable(0f) }
        var isDragging by remember { mutableStateOf(false) }
        var dragTargetIndex by remember { mutableFloatStateOf(selectedTabIndex.toFloat()) }
        var dragPanOffset by remember { mutableFloatStateOf(0f) }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val scope = rememberCoroutineScope()

        LaunchedEffect(selectedTabIndex, isDragging) {
            if (!isDragging) {
                launch {
                    pillIndexAnim.animateTo(
                        targetValue = selectedTabIndex.toFloat(),
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f),
                    )
                }
                // Smooth lift pulse on tab switch (continues velocity from current lift value).
                launch {
                    liftAnim.animateTo(0.7f, tween(durationMillis = 130))
                    liftAnim.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
                }
            }
        }

        LaunchedEffect(isDragging) {
            if (isDragging) {
                liftAnim.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 500f))
            }
        }

        val dragModifier = Modifier.pointerInput(safeTabsCount, tabWidth, isLtr) {
            detectHorizontalDragGestures(
                onDragStart = {
                    dragTargetIndex = pillIndexAnim.value.fastCoerceIn(0f, (safeTabsCount - 1).toFloat())
                    dragPanOffset = panelOffsetAnim.value
                    isDragging = true
                    scope.launch {
                        pillIndexAnim.stop()
                        panelOffsetAnim.stop()
                    }
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    val deltaIndex = (dragAmount / tabWidth) * if (isLtr) 1f else -1f
                    val next = (dragTargetIndex + deltaIndex).fastCoerceIn(0f, (safeTabsCount - 1).toFloat())
                    dragTargetIndex = next
                    dragPanOffset = (dragPanOffset + dragAmount).fastCoerceIn(-maxWidthPx, maxWidthPx)
                    scope.launch {
                        pillIndexAnim.snapTo(next)
                    }
                },
                onDragEnd = {
                    val target = dragTargetIndex.fastRoundToInt().fastCoerceIn(0, safeTabsCount - 1)
                    val endPan = dragPanOffset
                    scope.launch {
                        panelOffsetAnim.snapTo(endPan)
                        isDragging = false
                        launch {
                            panelOffsetAnim.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f))
                        }
                    }
                    currentOnTabSelected(target)
                },
                onDragCancel = {
                    val endPan = dragPanOffset
                    scope.launch {
                        panelOffsetAnim.snapTo(endPan)
                        isDragging = false
                        launch {
                            panelOffsetAnim.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f))
                        }
                    }
                },
            )
        }

        fun computePanelShiftPx(): Float {
            val rawPan = if (isDragging) dragPanOffset else panelOffsetAnim.value
            val fraction = (rawPan / maxWidthPx).fastCoerceIn(-1f, 1f)
            return maxPanelShiftPx * fraction.sign * EaseOut.transform(abs(fraction))
        }

        // Two layers recorded inside a common wrapper with zero local transforms so their
        // coordinates stay pixel-identical: bottom capsule (frosted glass + grey tabs) and an
        // invisible accent-tinted copy of the same tab row (alpha(0f) applied before layerBackdrop).
        val barContentBackdrop = rememberLayerBackdrop()
        val accentTabsBackdrop = rememberLayerBackdrop()
        val lensSourceBackdrop = rememberCombinedBackdrop(barContentBackdrop, accentTabsBackdrop)
        val glassStyle = LocalLiquidGlassStyle.current
        val scrimColor = MaterialTheme.colorScheme.surfaceContainerLowest

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .graphicsLayer { translationX = computePanelShiftPx() },
        ) {
            // Bottom layer: frosted glass capsule + full row of neutral-tinted tabs.
            Row(
                Modifier
                    .layerBackdrop(barContentBackdrop)
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { Capsule() },
                        effects = {
                            glassStyle.applyTabEffects(this)
                        },
                        highlight = { glassStyle.tabHighlight(isLightTheme) },
                        shadow = { glassStyle.tabShadow(isLightTheme) },
                        onDrawSurface = {
                            drawRect(glassStyle.tabScrimColor(scrimColor))
                        },
                    )
                    .then(dragModifier)
                    .height(barHeight)
                    .fillMaxWidth()
                    .padding(barPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(
                    LocalLiquidBottomTabScale provides 1f,
                    LocalLiquidBottomTabInLens provides false,
                ) {
                    content()
                }
            }

            // Hidden accent-tinted copy used only inside the selection lens.
            CompositionLocalProvider(
                LocalLiquidBottomTabScale provides 1f,
                LocalLiquidBottomTabInLens provides true,
            ) {
                Row(
                    Modifier
                        .alpha(0f)
                        .layerBackdrop(accentTabsBackdrop)
                        .clearAndSetSemantics { }
                        .height(barHeight)
                        .fillMaxWidth()
                        .padding(barPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }

        // Top layer: clear Liquid Glass selection lens (no blur). Scales up via layerBlock while
        // active (pressed/dragging or switching) so Kyant's inverse transform keeps sampling aligned.
        Box(
            Modifier
                .padding(barPadding)
                .graphicsLayer {
                    val activeIndex = pillIndexAnim.value
                    val panShift = computePanelShiftPx()
                    translationX = if (isLtr) {
                        activeIndex * tabWidth + panShift
                    } else {
                        -(activeIndex * tabWidth) + panShift
                    }
                }
                .height(barHeight - barPadding * 2f)
                .fillMaxWidth(1f / safeTabsCount)
                .drawBackdrop(
                    backdrop = lensSourceBackdrop,
                    shape = { Capsule() },
                    effects = {
                        val lift = liftAnim.value.fastCoerceIn(0f, 1.2f)
                        lens(
                            refractionHeight = (8f + 4f * lift).dp.toPx(),
                            refractionAmount = (10f + 8f * lift).dp.toPx(),
                            chromaticAberration = false,
                        )
                    },
                    highlight = {
                        val lift = liftAnim.value.fastCoerceIn(0f, 1.2f)
                        Highlight.Default.copy(alpha = 0.45f + 0.25f * lift)
                    },
                    shadow = {
                        val lift = liftAnim.value.fastCoerceIn(0f, 1.2f)
                        Shadow(alpha = 0.45f + 0.35f * lift)
                    },
                    innerShadow = {
                        InnerShadow(radius = 6f.dp, alpha = 0.08f)
                    },
                    layerBlock = {
                        val lift = liftAnim.value.fastCoerceIn(0f, 1.2f)
                        val s = 1f + 0.12f * lift
                        scaleX = s
                        scaleY = s
                    },
                    onDrawSurface = {
                        val lift = liftAnim.value.fastCoerceIn(0f, 1.2f)
                        drawRect(
                            color = accentColor.copy(
                                alpha = (if (isLightTheme) 0.06f else 0.12f) * (1f - 0.5f * lift).coerceAtLeast(0f),
                            ),
                        )
                    },
                ),
        )
    }
}

val LocalLiquidBottomTabInLens = staticCompositionLocalOf { false }

@Composable
fun RowScope.LiquidBottomTab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scale = LocalLiquidBottomTabScale.current
    val inLens = LocalLiquidBottomTabInLens.current
    Column(
        modifier
            .clip(Capsule())
            .then(
                if (inLens) {
                    Modifier
                } else {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = onClick,
                    )
                },
            )
            .fillMaxHeight()
            .weight(1f)
            .padding(horizontal = 2.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        verticalArrangement = Arrangement.spacedBy(1f.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}
