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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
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
 * Floating Liquid Glass bottom tab bar powered by Kyant0/AndroidLiquidGlass (`backdrop`),
 * engineered so tap switching and horizontal drag scrubbing never fight each other.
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
    val isLightTheme = !isSystemInDarkTheme()
    val tabsBackdrop = rememberLayerBackdrop()
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            ((constraints.maxWidth.toFloat() - 8f.dp.toPx()) / tabsCount).coerceAtLeast(1f)
        }

        val pillIndexAnim = remember { Animatable(selectedTabIndex.toFloat()) }
        val pressAnim = remember { Animatable(0f) }
        val panelOffsetAnim = remember { Animatable(0f) }
        var isDragging by remember { mutableStateOf(false) }
        var dragTargetIndex by remember { mutableFloatStateOf(selectedTabIndex.toFloat()) }

        val panelOffset by remember(density) {
            derivedStateOf {
                val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val fraction = (panelOffsetAnim.value / width).fastCoerceIn(-1f, 1f)
                with(density) {
                    4f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val scope = rememberCoroutineScope()

        LaunchedEffect(selectedTabIndex) {
            if (!isDragging) {
                pillIndexAnim.animateTo(
                    targetValue = selectedTabIndex.toFloat(),
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
                )
            }
        }

        val dragModifier = Modifier.pointerInput(tabsCount, tabWidth, isLtr) {
            detectHorizontalDragGestures(
                onDragStart = {
                    isDragging = true
                    dragTargetIndex = pillIndexAnim.value
                    scope.launch {
                        pressAnim.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 700f))
                    }
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    val deltaIndex = (dragAmount / tabWidth) * if (isLtr) 1f else -1f
                    dragTargetIndex = (dragTargetIndex + deltaIndex).fastCoerceIn(0f, (tabsCount - 1).toFloat())
                    scope.launch {
                        pillIndexAnim.snapTo(dragTargetIndex)
                        panelOffsetAnim.snapTo(panelOffsetAnim.value + dragAmount)
                    }
                },
                onDragEnd = {
                    val target = dragTargetIndex.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    isDragging = false
                    scope.launch {
                        launch {
                            pillIndexAnim.animateTo(
                                target.toFloat(),
                                spring(dampingRatio = 0.82f, stiffness = 520f),
                            )
                        }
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
                    isDragging = false
                    scope.launch {
                        launch { pillIndexAnim.animateTo(selectedTabIndex.toFloat()) }
                        launch { pressAnim.animateTo(0f) }
                        launch { panelOffsetAnim.animateTo(0f) }
                    }
                },
            )
        }

        // Base glass capsule + clickable tabs
        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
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
                        val scale = lerp(1f, 1f + 12f.dp.toPx() / size.width.coerceAtLeast(1f), progress)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
                .then(dragModifier)
                .height(64f.dp)
                .fillMaxWidth()
                .padding(4f.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )

        // Hidden tinted backdrop layer sampled by the floating lens pill
        CompositionLocalProvider(
            LocalLiquidBottomTabScale provides lerp(1f, 1.12f, pressAnim.value),
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { Capsule() },
                        effects = {
                            val progress = pressAnim.value
                            vibrancy()
                            blur(10f.dp.toPx())
                            lens(20f.dp.toPx() * progress, 24f.dp.toPx() * progress)
                        },
                        highlight = { Highlight.Default.copy(alpha = pressAnim.value) },
                        onDrawSurface = { drawRect(containerColor) },
                    )
                    .height(56f.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 4f.dp)
                    .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }

        // Active refractive lens pill (does NOT intercept single taps on other tabs!)
        Box(
            Modifier
                .padding(horizontal = 4f.dp)
                .graphicsLayer {
                    translationX =
                        if (isLtr) pillIndexAnim.value * tabWidth + panelOffset
                        else size.width - (pillIndexAnim.value + 1f) * tabWidth + panelOffset
                    val scale = lerp(1f, 1.08f, pressAnim.value)
                    scaleX = scale
                    scaleY = scale
                }
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { Capsule() },
                    effects = {
                        val progress = pressAnim.value
                        lens(
                            10f.dp.toPx() * progress,
                            14f.dp.toPx() * progress,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        val progress = pressAnim.value
                        Highlight.Default.copy(alpha = 0.45f + 0.55f * progress)
                    },
                    shadow = { Shadow(alpha = pressAnim.value) },
                    innerShadow = {
                        InnerShadow(
                            radius = 8f.dp * pressAnim.value,
                            alpha = pressAnim.value,
                        )
                    },
                    onDrawSurface = {
                        val progress = pressAnim.value
                        drawRect(
                            if (isLightTheme) Color.Black.copy(0.08f)
                            else Color.White.copy(0.14f),
                            alpha = 1f - progress,
                        )
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    },
                )
                .height(56f.dp)
                .fillMaxWidth(1f / tabsCount),
        )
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
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        verticalArrangement = Arrangement.spacedBy(2f.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}
