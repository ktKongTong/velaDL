package dev.koft.veladl.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.cos
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.platform.LocalTopWindowChromePadding

/**
 * Shared detail-page scaffold matching FLClash prism_ui (`PrismScaffold` + `AppBar` + `FloatingHeader`):
 *
 * - `AppBar` itself has NO background of its own; leading `<` glass button sits on the left,
 *   title is left-aligned right next to the leading button, optional [actions] sit on the right.
 * - The bar's scrim is a pure `page` color gradient (alpha 0.9 -> 0 with ease-in-out curve, 16dp overhang),
 *   never a solid rectangle and never a blurry black smudge.
 * - Body runs full-bleed underneath and receives `topContentPadding` so initial content starts below the bar
 *   while scrolled items pass under the header fade.
 *
 * Content uses the shared [backdrop] for `drawBackdrop` glass buttons (placed outside `layerBackdrop`).
 */
@Composable
fun AppDetailScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable () -> Unit = {
        androidx.compose.material3.Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "返回",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
    },
    actions: @Composable RowScope.(backdrop: Backdrop) -> Unit = {},
    content: @Composable BoxScope.(topContentPadding: androidx.compose.ui.unit.Dp, backdrop: Backdrop) -> Unit,
) {
    val pageBg = prismSurfaceColor(PrismSurfaceLevel.page)
    val detailBackdrop = rememberLayerBackdrop {
        drawRect(pageBg)
        drawContent()
    }
    val density = LocalDensity.current
    val topChromeDp = LocalTopWindowChromePadding.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density) + with(density) { topChromeDp.roundToPx() }
    val barBottom = with(density) { statusBarTopPx.toDp() } + 64.dp
    val topContentPadding = barBottom

    val scrimHeightPx = with(density) { (barBottom + 16.dp).toPx() }
    val fadeStart = (statusBarTopPx / scrimHeightPx.coerceAtLeast(1f)).coerceIn(0f, 0.5f)
    val fadeStops = ArrayList<Float>(10)
    val fadeColors = ArrayList<Color>(10)
    fadeStops.add(0f)
    fadeColors.add(pageBg.copy(alpha = 0.9f))
    for (i in 0..8) {
        val t = i / 8f
        val eased = 0.5f - 0.5f * cos((Math.PI * t).toFloat())
        fadeStops.add(fadeStart + (1f - fadeStart) * t)
        fadeColors.add(pageBg.copy(alpha = 0.9f * (1f - eased)))
    }
    val colorStops = Array(fadeStops.size) { idx -> fadeStops[idx] to fadeColors[idx] }

    Box(modifier = modifier.fillMaxSize()) {
        // Sampled body layer (full bleed, body starts at y=0; caller uses topContentPadding)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(detailBackdrop)
                .background(pageBg),
        ) {
            content(topContentPadding, detailBackdrop)
        }

        // FloatingHeader scrim (IgnorePointer so taps pass through outside buttons)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barBottom + 16.dp)
                .graphicsLayer { alpha = 1f }
                .background(
                    brush = Brush.verticalGradient(colorStops = colorStops),
                )
                .then(Modifier),
        )

        // Toolbar Row (transparent background, taps only on buttons)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = topChromeDp)
                .height(64.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LiquidButton(
                backdrop = detailBackdrop,
                onClick = onBack,
                contentDescription = "返回",
            ) {
                leadingIcon()
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            actions(detailBackdrop)
        }
    }
}
