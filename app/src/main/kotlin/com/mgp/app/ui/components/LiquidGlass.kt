package com.mgp.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * Lightweight translucent glass capsule for secondary in-page surfaces (search pill, action bar,
 * playback status pill), avoiding nested GraphicsLayer backdrop captures inside the root backdrop.
 */
@Composable
fun Modifier.translucentGlassPill(
    containerColor: Color,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
): Modifier = this
    .clip(CircleShape)
    .background(
        brush = Brush.verticalGradient(
            colors = listOf(
                containerColor.copy(alpha = (containerColor.alpha + 0.12f).coerceAtMost(0.95f)),
                containerColor,
            ),
        ),
    )
    .border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = if (isSystemInDarkTheme()) 0.18f else 0.55f),
                borderColor,
            ),
        ),
        shape = CircleShape,
    )

internal val LocalLiquidBottomTabScale = staticCompositionLocalOf { 1f }

/**
 * Floating Liquid Glass bottom tab bar powered by Kyant0/AndroidLiquidGlass (`backdrop`).
 *
 * Uses a single backdrop pass for the outer refractive capsule and a crisp specular pill
 * indicator behind a single tab Row so taps, drags, and API 31–32 fallbacks remain responsive
 * with zero duplicate composable evaluation or flicker.
 */
@Composable
fun LiquidBottomTabs(
    selectedTabIndex: Int,
    onTabSelected: (index: Int) -> Unit,
    backdrop: Backdrop,
    tabsCount: Int,
    accentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val safeTabsCount = tabsCount.coerceAtLeast(1)
    val isLightTheme = !isSystemInDarkTheme()
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val maxWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val tabWidth = with(density) {
            ((maxWidthPx - 8f.dp.toPx()) / safeTabsCount).coerceAtLeast(1f)
        }
        val maxPanelShiftPx = with(density) { 4f.dp.toPx() }

        val pillIndexAnim = remember { Animatable(selectedTabIndex.toFloat()) }
        val pressAnim = remember { Animatable(0f) }
        val panelOffsetAnim = remember { Animatable(0f) }
        var isDragging by remember { mutableStateOf(false) }
        var dragTargetIndex by remember { mutableFloatStateOf(selectedTabIndex.toFloat()) }
        var dragPanOffset by remember { mutableFloatStateOf(0f) }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val scope = rememberCoroutineScope()

        LaunchedEffect(selectedTabIndex, isDragging) {
            if (!isDragging) {
                pillIndexAnim.animateTo(
                    targetValue = selectedTabIndex.toFloat(),
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
                )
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
                        pressAnim.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 700f))
                    }
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    val deltaIndex = (dragAmount / tabWidth) * if (isLtr) 1f else -1f
                    dragTargetIndex = (dragTargetIndex + deltaIndex).fastCoerceIn(0f, (safeTabsCount - 1).toFloat())
                    dragPanOffset = (dragPanOffset + dragAmount).fastCoerceIn(-maxWidthPx, maxWidthPx)
                },
                onDragEnd = {
                    val endIndex = dragTargetIndex
                    val endPan = dragPanOffset
                    val target = endIndex.fastRoundToInt().fastCoerceIn(0, safeTabsCount - 1)
                    scope.launch {
                        pillIndexAnim.snapTo(endIndex)
                        panelOffsetAnim.snapTo(endPan)
                        isDragging = false
                        launch {
                            pressAnim.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
                        }
                        launch {
                            panelOffsetAnim.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f))
                        }
                    }
                    currentOnTabSelected(target)
                },
                onDragCancel = {
                    val endIndex = dragTargetIndex
                    val endPan = dragPanOffset
                    scope.launch {
                        pillIndexAnim.snapTo(endIndex)
                        panelOffsetAnim.snapTo(endPan)
                        isDragging = false
                        launch {
                            pressAnim.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
                        }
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

        // Layer 1: Outer Liquid Glass capsule backdrop
        Box(
            Modifier
                .graphicsLayer { translationX = computePanelShiftPx() }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(10f.dp.toPx())
                        lens(20f.dp.toPx(), 24f.dp.toPx())
                    },
                    highlight = { Highlight.Default.copy(alpha = 0.6f) },
                    shadow = { Shadow(alpha = 0.28f) },
                    layerBlock = {
                        val progress = pressAnim.value
                        val scale = lerp(1f, 1f + 10f.dp.toPx() / size.width.coerceAtLeast(1f), progress)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
                .height(64f.dp)
                .fillMaxWidth(),
        )

        // Layer 2: Active specular glass pill indicator (always visible on API 31+ and during drag)
        val pillTintTop = accentColor.copy(alpha = if (isLightTheme) 0.16f else 0.24f)
        val pillTintBottom = accentColor.copy(alpha = if (isLightTheme) 0.08f else 0.14f)
        val pillBorderTop = Color.White.copy(alpha = if (isLightTheme) 0.7f else 0.26f)
        val pillBorderBottom = accentColor.copy(alpha = if (isLightTheme) 0.22f else 0.30f)

        Box(
            Modifier
                .padding(horizontal = 4f.dp)
                .graphicsLayer {
                    val activeIndex = if (isDragging) dragTargetIndex else pillIndexAnim.value
                    val panShift = computePanelShiftPx()
                    translationX = if (isLtr) {
                        activeIndex * tabWidth + panShift
                    } else {
                        -(activeIndex * tabWidth) + panShift
                    }
                    val scale = lerp(1f, 1.06f, pressAnim.value)
                    scaleX = scale
                    scaleY = scale
                }
                .height(56f.dp)
                .fillMaxWidth(1f / safeTabsCount)
                .clip(CircleShape)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(pillTintTop, pillTintBottom),
                    ),
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(pillBorderTop, pillBorderBottom),
                    ),
                    shape = CircleShape,
                ),
        )

        // Layer 3: Single foreground tab Row (taps + horizontal drag gestures)
        CompositionLocalProvider(
            LocalLiquidBottomTabScale provides lerp(1f, 1.06f, pressAnim.value),
        ) {
            Row(
                Modifier
                    .graphicsLayer { translationX = computePanelShiftPx() }
                    .then(dragModifier)
                    .height(64f.dp)
                    .fillMaxWidth()
                    .padding(4f.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
fun RowScope.LiquidBottomTab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scale = LocalLiquidBottomTabScale.current
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier
            .clip(Capsule())
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .fillMaxHeight()
            .weight(1f)
            .padding(horizontal = 2.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        verticalArrangement = Arrangement.spacedBy(2f.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}
