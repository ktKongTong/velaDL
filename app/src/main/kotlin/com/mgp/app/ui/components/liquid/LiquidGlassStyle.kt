package com.mgp.app.ui.components.liquid

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

/**
 * Shared optical parameters controlled by the Liquid Glass intensity setting.
 *
 * Top controls (buttons, search bar) use edge-refraction Liquid Glass; the bottom tab bar uses a
 * frosted blur without a lens so tab switches never produce refraction artefacts.
 */
@Immutable
data class LiquidGlassStyle(
    val blurRadius: Dp,
    val refractionHeight: Dp,
    val refractionAmount: Dp,
    val highlightAlpha: Float,
    val shadowAlpha: Float,
    val surfaceOverlayAlpha: Float,
    val toggleLensScale: Float,
    val tabBlurRadius: Dp,
    val tabScrimAlpha: Float,
    val tabHighlightAlpha: Float,
    val tabShadowAlpha: Float,
) {
    /** Liquid glass effects for top buttons and the search bar. */
    fun applyEffects(scope: BackdropEffectScope) = with(scope) {
        vibrancy()
        blur(blurRadius.toPx())
        lens(refractionHeight.toPx(), refractionAmount.toPx())
    }

    fun highlight(lightTheme: Boolean): Highlight = Highlight.Default.copy(
        alpha = highlightAlpha * if (lightTheme) 1f else 0.85f,
    )

    fun shadow(lightTheme: Boolean): Shadow = Shadow(
        alpha = shadowAlpha * if (lightTheme) 1f else 1.12f,
    )

    fun surfaceColor(surfaceContainerHigh: Color): Color =
        surfaceContainerHigh.copy(alpha = surfaceOverlayAlpha)

    /** Frosted effects for the bottom tab bar. */
    fun applyTabEffects(scope: BackdropEffectScope) = with(scope) {
        vibrancy()
        blur(tabBlurRadius.toPx())
    }

    fun tabHighlight(lightTheme: Boolean): Highlight = Highlight.Default.copy(
        alpha = if (lightTheme) tabHighlightAlpha else tabHighlightAlpha * 0.72f,
    )

    fun tabShadow(lightTheme: Boolean): Shadow = Shadow(
        alpha = if (lightTheme) tabShadowAlpha else tabShadowAlpha * 1.12f,
    )

    fun tabScrimColor(surfaceContainerLowest: Color): Color =
        surfaceContainerLowest.copy(alpha = tabScrimAlpha)
}

enum class LiquidGlassIntensity(
    val id: String,
    val label: String,
    val style: LiquidGlassStyle,
) {
    WEAK(
        "weak",
        "弱",
        LiquidGlassStyle(
            blurRadius = 1.dp,
            refractionHeight = 8.dp,
            refractionAmount = 14.dp,
            highlightAlpha = 0.75f,
            shadowAlpha = 0.7f,
            surfaceOverlayAlpha = 0f,
            toggleLensScale = 0.65f,
            tabBlurRadius = 18.dp,
            tabScrimAlpha = 0.30f,
            tabHighlightAlpha = 0.45f,
            tabShadowAlpha = 0.14f,
        ),
    ),
    MEDIUM(
        "medium",
        "中",
        LiquidGlassStyle(
            blurRadius = 2.dp,
            refractionHeight = 12.dp,
            refractionAmount = 24.dp,
            highlightAlpha = 1f,
            shadowAlpha = 1f,
            surfaceOverlayAlpha = 0f,
            toggleLensScale = 1f,
            tabBlurRadius = 26.dp,
            tabScrimAlpha = 0.42f,
            tabHighlightAlpha = 0.60f,
            tabShadowAlpha = 0.18f,
        ),
    ),
    STRONG(
        "strong",
        "强",
        LiquidGlassStyle(
            blurRadius = 4.dp,
            refractionHeight = 18.dp,
            refractionAmount = 34.dp,
            highlightAlpha = 1f,
            shadowAlpha = 1f,
            surfaceOverlayAlpha = 0.10f,
            toggleLensScale = 1.3f,
            tabBlurRadius = 36.dp,
            tabScrimAlpha = 0.56f,
            tabHighlightAlpha = 0.75f,
            tabShadowAlpha = 0.22f,
        ),
    );

    companion object {
        val default: LiquidGlassIntensity = MEDIUM

        fun fromId(id: String?): LiquidGlassIntensity =
            entries.firstOrNull { it.id == id } ?: default
    }
}

val LocalLiquidGlassStyle = staticCompositionLocalOf {
    LiquidGlassIntensity.default.style
}
