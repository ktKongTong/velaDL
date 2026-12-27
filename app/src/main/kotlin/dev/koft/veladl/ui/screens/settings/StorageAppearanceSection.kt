package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.koft.veladl.ui.theme.LiquidGlassIntensity
import dev.koft.veladl.ui.theme.VelaDarkMode
import dev.koft.veladl.ui.theme.VelaPresetBackground
import dev.koft.veladl.ui.theme.VelaThemePreset

@Composable
internal fun AppearanceSectionCard(
    selectedDarkMode: VelaDarkMode,
    selectedPreset: VelaThemePreset,
    selectedThemePresetBackgroundId: String?,
    selectedLiquidIntensity: LiquidGlassIntensity,
    hasCustomBackground: Boolean,
    followDesktopBackground: Boolean,
    selectedPresetBackgroundId: String?,
    onEditDarkMode: (Rect) -> Unit,
    onEditLiquidIntensity: (Rect) -> Unit,
    onEditThemePreset: () -> Unit,
    onEditBackground: () -> Unit,
) {
    val swatchColor = MaterialTheme.colorScheme.primary
    val presetBg = VelaPresetBackground.fromId(selectedPresetBackgroundId)
    val themePresetBg = if (selectedPreset == VelaThemePreset.CUSTOM) {
        VelaPresetBackground.fromId(selectedThemePresetBackgroundId)
    } else {
        null
    }

    var darkModeAnchor by remember { mutableStateOf(Rect.Zero) }
    var liquidAnchor by remember { mutableStateOf(Rect.Zero) }
    SettingsTonalCard {
        SettingsValueRow(
            title = "深色模式",
            icon = Icons.Rounded.DarkMode,
            value = selectedDarkMode.label,
            modifier = Modifier.onGloballyPositioned { darkModeAnchor = it.boundsInRoot() },
            onClick = { onEditDarkMode(darkModeAnchor) },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "液态玻璃",
            icon = Icons.Rounded.BlurOn,
            value = selectedLiquidIntensity.label,
            modifier = Modifier.onGloballyPositioned { liquidAnchor = it.boundsInRoot() },
            onClick = { onEditLiquidIntensity(liquidAnchor) },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "主题配色",
            icon = Icons.Rounded.Palette,
            value = themePresetBg?.label ?: selectedPreset.label,
            onClick = onEditThemePreset,
            leadingTrailingContent = {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                )
            },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "背景",
            icon = Icons.Rounded.Wallpaper,
            value = when {
                followDesktopBackground -> "跟随桌面"
                presetBg != null -> presetBg.label
                hasCustomBackground -> "自定义"
                else -> "默认"
            },
            onClick = onEditBackground,
        )
    }
}
