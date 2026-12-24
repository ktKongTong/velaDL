package com.mgp.app.ui.components.liquid

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.Capsule

/**
 * Capsule Liquid Glass surface for the search bar sharing the visual material of the right-side
 * `LiquidButton` buttons (`vibrancy + blur(2dp) + lens(12,24)`, transparent surface, default highlight/shadow).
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
    Row(
        modifier = modifier
            .height(44.dp)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = {
                    vibrancy()
                    blur(2f.dp.toPx())
                    lens(12f.dp.toPx(), 24f.dp.toPx())
                },
            )
            .clip(CircleShape),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
