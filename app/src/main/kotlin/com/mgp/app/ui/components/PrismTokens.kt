package com.mgp.app.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design tokens derived from FLClash's `prism_ui` package
 * (`metrics.dart`, `shape.dart`, `typography.dart`, `surface.dart`).
 */
object PrismCorner {
    val card: Dp = 16.dp
    val listGroup: Dp = 26.dp
    val sheet: Dp = 38.dp
    val alert: Dp = 34.dp
    val full: Dp = 1000.dp
}

object PrismSpacing {
    val pageMargin: Dp = 16.dp
    val sectionGap: Dp = 35.dp
    val headerBottomGap: Dp = 6.dp
    val footerTopGap: Dp = 6.5.dp
    val rowMinHeight: Dp = 53.dp
    val rowHorizontalPadding: Dp = 16.dp
    val rowSingleLineVPadding: Dp = 15.5.dp
    val rowTwoLineVPadding: Dp = 10.dp
    val leadingSlot: Dp = 24.dp
    val leadingTitleGap: Dp = 16.dp
    val titleValueGap: Dp = 16.dp
    val sheetDragHandleWidth: Dp = 28.dp
    val sheetDragHandleHeight: Dp = 4.dp
    val sheetBarHeight: Dp = 68.dp
    val barButtonSize: Dp = 40.dp
}

/**
 * iOS Dynamic Type scale used by prism_ui (`AppTextStyle` in `typography.dart`).
 */
object PrismText {
    val body: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp)
    val bodyEmphasized: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    val title3: TextStyle = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    val header: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    val subheadline: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp)
    val footnote: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp)
    val caption2Emphasized: TextStyle = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
}

/**
 * Surfaces form a strict ladder (never two grays stacked on the same level):
 * light: page = surfaceContainer, card = surfaceBright (near white), block = surfaceContainer, inset = surfaceContainerHighest.
 * dark:  page = surface, card = surfaceContainer, block = surfaceContainerHigh, inset = surfaceContainerHighest.
 */
enum class PrismSurfaceLevel {
    page,
    card,
    block,
    inset;

    val next: PrismSurfaceLevel
        get() = when (this) {
            page -> card
            card -> block
            block, inset -> inset
        }
}

fun PrismSurfaceLevel.colorOf(colorScheme: ColorScheme, isDark: Boolean): Color {
    // Never use `surfaceBright`: MgpTheme does not override it, so Material3's default
    // pink-tinted #FEF7FF leaks through and clashes with Mgp's neutral/cool palette.
    // Use the exact tokens of SettingsScreen + SettingsTonalCard.
    return when (this) {
        PrismSurfaceLevel.page -> colorScheme.surface
        PrismSurfaceLevel.card -> if (isDark) {
            colorScheme.surfaceContainer
        } else {
            colorScheme.surfaceContainerLowest
        }
        PrismSurfaceLevel.block -> if (isDark) {
            colorScheme.surfaceContainerHigh
        } else {
            colorScheme.surfaceContainerLow
        }
        PrismSurfaceLevel.inset -> colorScheme.surfaceContainerHigh
    }
}

@Composable
fun prismSurfaceColor(level: PrismSurfaceLevel): Color {
    // Respect the app's in-app theme override (manual light/dark), not the system night mode flag.
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    return level.colorOf(scheme, isDark)
}

val LocalPrismSurfaceLevel = staticCompositionLocalOf { PrismSurfaceLevel.page }

@Composable
fun rememberPrismCardColor(): Color = prismSurfaceColor(LocalPrismSurfaceLevel.current)

@Immutable
data class PrismGroupShapeSpec(
    val topRadius: Dp,
    val bottomRadius: Dp,
) {
    fun shape(): RoundedCornerShape = RoundedCornerShape(
        topStart = topRadius,
        topEnd = topRadius,
        bottomStart = bottomRadius,
        bottomEnd = bottomRadius,
    )
}

fun prismGroupItemShape(index: Int, count: Int): PrismGroupShapeSpec = when {
    count <= 1 -> PrismGroupShapeSpec(PrismCorner.listGroup, PrismCorner.listGroup)
    index == 0 -> PrismGroupShapeSpec(PrismCorner.listGroup, 0.dp)
    index == count - 1 -> PrismGroupShapeSpec(0.dp, PrismCorner.listGroup)
    else -> PrismGroupShapeSpec(0.dp, 0.dp)
}
