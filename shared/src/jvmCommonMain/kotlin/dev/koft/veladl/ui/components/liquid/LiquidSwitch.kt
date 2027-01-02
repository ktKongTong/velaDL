package dev.koft.veladl.ui.components.liquid

import dev.koft.veladl.ui.theme.LocalLiquidGlassStyle
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.flow.collectLatest

/**
 * Kyant official catalog `LiquidSwitch` visual/animation model (`DampedDragAnimation` +
 * refractive thumb + velocity stretch), with two host-safe adjustments:
 * 1. Single gesture owner on the full track bounds that consumes pointer down/move/up on the
 *    Main pass so parent row `clickable` never fires and taps outside the thumb still toggle.
 * 2. Track is painted via coordinate-independent `rememberCanvasBackdrop` (no nested
 *    `layerBackdrop` GraphicsLayer inside ancestor backdrops, avoiding backdrop feedback).
 */
@Composable
fun LiquidSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val selected: () -> Boolean = { checked }
    val onSelect: (Boolean) -> Unit = { next -> onCheckedChange?.invoke(next) }
    val accentColor = MaterialTheme.colorScheme.primary
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val trackColor =
        if (isDarkTheme) Color(0xFF787880).copy(0.36f)
        else Color(0xFF787878).copy(0.2f)

    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val dragWidth = with(density) { 20f.dp.toPx() }
    val animationScope = rememberCoroutineScope()

    var dragFraction by remember { mutableFloatStateOf(if (selected()) 1f else 0f) }
    val currentSelected by rememberUpdatedState(selected())
    val currentOnSelect by rememberUpdatedState(onSelect)
    var isDragging by remember { mutableStateOf(false) }

    val dampedDragAnimation = remember(animationScope) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = if (selected()) 1f else 0f,
            valueRange = 0f..1f,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 1.35f,
            onDragStarted = {},
            onDragStopped = {},
            onDrag = { _, _ -> },
        )
    }

    LaunchedEffect(selected) {
        snapshotFlow { selected() }.collectLatest { isSelected ->
            if (!isDragging) {
                val target = if (isSelected) 1f else 0f
                if (target != dampedDragAnimation.targetValue) {
                    dragFraction = target
                    if (enabled) dampedDragAnimation.animateToValue(target)
                    else dampedDragAnimation.updateValue(target)
                }
            }
        }
    }

    val trackColorState = rememberUpdatedState(
        lerp(trackColor, if (enabled) accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f), dampedDragAnimation.value),
    )
    val trackBackdrop = rememberCanvasBackdrop {
        drawRect(trackColorState.value)
    }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    LaunchedEffect(isPressed) {
        if (!enabled) return@LaunchedEffect
        if (isPressed) dampedDragAnimation.press() else if (!isDragging) dampedDragAnimation.release()
    }

    val dragModifier = Modifier.pointerInput(enabled, isLtr, dragWidth) {
        if (!enabled) return@pointerInput
        detectHorizontalDragGestures(
            onDragStart = {
                isDragging = true
                dragFraction = dampedDragAnimation.value
                dampedDragAnimation.press()
            },
            onHorizontalDrag = { change, dragAmount ->
                change.consume()
                val delta = (dragAmount / dragWidth) * if (isLtr) 1f else -1f
                dragFraction = (dragFraction + delta).fastCoerceIn(0f, 1f)
                dampedDragAnimation.updateValue(dragFraction)
            },
            onDragEnd = {
                isDragging = false
                val nextSelected = dragFraction >= 0.5f
                if (nextSelected != currentSelected) currentOnSelect(nextSelected)
                val finalTarget = if (nextSelected) 1f else 0f
                dragFraction = finalTarget
                dampedDragAnimation.animateToValue(finalTarget)
            },
            onDragCancel = {
                isDragging = false
                dampedDragAnimation.release()
            },
        )
    }

    val toggleLensScale = LocalLiquidGlassStyle.current.toggleLensScale
    Box(
        modifier
            .size(width = 52.dp, height = 32.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.52f }
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                toggleableState = ToggleableState(selected())
            }
            .clip(Capsule())
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
            ) {
                currentOnSelect(!currentSelected)
            }
            .then(dragModifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Track
        Box(
            Modifier
                .clip(Capsule())
                .size(52f.dp, 32f.dp)
                .drawBehind {
                    drawRect(trackColorState.value)
                },
        )

        // Glass thumb
        Box(
            Modifier
                .graphicsLayer {
                    val fraction = dampedDragAnimation.value
                    val padding = 4f.dp.toPx()
                    translationX =
                        if (isLtr) lerp(padding, padding + dragWidth, fraction)
                        else lerp(-padding, -(padding + dragWidth), fraction)
                }
                .drawBackdrop(
                    backdrop = rememberBackdrop(trackBackdrop) { drawBackdrop ->
                        val progress = dampedDragAnimation.pressProgress
                        val scaleX = lerp(0.78f, 1.35f, progress)
                        val scaleY = lerp(0.78f, 1.35f, progress)
                        scale(scaleX, scaleY) {
                            drawBackdrop()
                        }
                    },
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        lens(
                            6f.dp.toPx() * progress * toggleLensScale,
                            10f.dp.toPx() * progress * toggleLensScale,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress,
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 4f.dp,
                            color = Color.Black.copy(alpha = 0.06f),
                        )
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(
                            radius = 4f.dp * progress,
                            alpha = progress,
                        )
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 50f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(Color.White.copy(alpha = 1f - progress))
                    },
                )
                .size(24f.dp, 24f.dp),
        )
    }
}
