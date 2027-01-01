package dev.koft.veladl.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Adaptive window width classification shared across Android and Desktop.
 * Controls layout shell transitions (bottom dock vs navigation rail, sheets vs centered dialogs,
 * single-column vs split-pane layouts) without altering visual components or design tokens.
 */
enum class VelaWindowSizeClass {
    Compact,
    Medium,
    Expanded;

    val isCompact: Boolean get() = this == Compact
    val isMediumOrExpanded: Boolean get() = this != Compact
    val isExpanded: Boolean get() = this == Expanded

    companion object {
        val MEDIUM_BREAKPOINT: Dp = 600.dp
        val EXPANDED_BREAKPOINT: Dp = 840.dp

        fun fromWidth(width: Dp): VelaWindowSizeClass = when {
            width < MEDIUM_BREAKPOINT -> Compact
            width < EXPANDED_BREAKPOINT -> Medium
            else -> Expanded
        }
    }
}

val LocalVelaWindowSizeClass = staticCompositionLocalOf { VelaWindowSizeClass.Compact }

/**
 * Extra top padding reserved for desktop window chrome (e.g., macOS native traffic lights inside a
 * full-size transparent title bar). Always `0.dp` on Android and non-macOS Desktop.
 */
val LocalTopWindowChromePadding = staticCompositionLocalOf { 0.dp }

/**
 * Platform hook wrapping an empty top strip so users can drag the window on Desktop when using a
 * transparent title bar. No-op on Android.
 */
val LocalWindowDragArea = staticCompositionLocalOf<@Composable (Modifier) -> Unit> { { _ -> } }
