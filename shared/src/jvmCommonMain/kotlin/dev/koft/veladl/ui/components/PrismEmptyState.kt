package dev.koft.veladl.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class EmptyIllustrationKind {
    /** Initial search page before query submitted. */
    SearchReady,
    /** Query submitted but zero matches. */
    SearchNone,
    /** Tasks list empty. */
    Download,
    /** Filtered list has no items under current filter. */
    Filter,
}

/**
 * Business empty state: custom SVG illustration per scenario + short title (no description text).
 * Positioned slightly above center (`BiasAlignment(0f, -0.2f)`), with a gentle entrance animation.
 */
@Composable
fun PrismEmptyState(
    kind: EmptyIllustrationKind,
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    fillAvailableHeight: Boolean = true,
    action: (@Composable () -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val illustrationPainter = rememberVectorPainter(
        image = remember(kind, colorScheme) { emptyIllustrationImageVector(kind, colorScheme) },
    )

    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 480, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)),
        )
    }
    val progress = entrance.value

    val containerModifier = if (fillAvailableHeight) {
        modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)
    } else {
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp)
    }

    Box(
        modifier = containerModifier,
        contentAlignment = if (fillAvailableHeight) BiasAlignment(0f, -0.2f) else Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 320.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = illustrationPainter,
                contentDescription = label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(164.dp)
                    .graphicsLayer {
                        val s = 0.9f + 0.1f * progress
                        scaleX = s
                        scaleY = s
                        translationY = (1f - progress) * 12f.dp.toPx()
                        alpha = progress.coerceIn(0f, 1f)
                    },
            )

            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 19.sp,
                    lineHeight = 26.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            if (action != null) {
                Spacer(modifier = Modifier.height(20.dp))
                action()
            }
        }
    }
}
