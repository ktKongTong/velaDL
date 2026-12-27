package dev.koft.veladl.ui.components.liquid

import dev.koft.veladl.ui.theme.LocalLiquidGlassStyle
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.shapes.Capsule

/**
 * Capsule Liquid Glass surface for the search bar sharing the [LocalLiquidGlassStyle] material
 * with toolbar `LiquidButton` buttons.
 *
 * Intentionally does NOT use `layerBlock` or `InteractiveHighlight` hardware-layer scaling:
 * an input field toggles IME focus and sits over a live `layerBackdrop` sampling scrolling results,
 * where dynamic nested layer recording triggers recursive RenderNode traversal crashes on MIUI.
 */
@Composable
fun LiquidSearchBarSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val glassStyle = LocalLiquidGlassStyle.current
    val isLightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val scrimHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        modifier = modifier
            .height(44.dp)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = {
                    glassStyle.applyEffects(this)
                },
                highlight = { glassStyle.highlight(isLightTheme) },
                shadow = { glassStyle.shadow(isLightTheme) },
                onDrawSurface = {
                    if (glassStyle.surfaceOverlayAlpha > 0f) {
                        drawRect(glassStyle.surfaceColor(scrimHigh))
                    }
                },
            )
            .clip(CircleShape),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
