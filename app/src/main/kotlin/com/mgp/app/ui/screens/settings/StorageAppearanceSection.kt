package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mgp.app.ui.theme.MgpDarkMode
import com.mgp.app.ui.theme.MgpThemePreset

@Composable
internal fun AppearanceSectionCard(
    selectedDarkMode: MgpDarkMode,
    selectedPreset: MgpThemePreset,
    hasCustomBackground: Boolean,
    onEditDarkMode: () -> Unit,
    onEditThemePreset: () -> Unit,
    onEditBackground: () -> Unit,
) {
    val swatchColor = if (selectedPreset == MgpThemePreset.DYNAMIC) {
        MaterialTheme.colorScheme.primary
    } else {
        selectedPreset.swatchColor
    }

    SettingsTonalCard {
        SettingsValueRow(
            title = "深色模式",
            icon = Icons.Outlined.DarkMode,
            value = selectedDarkMode.label,
            onClick = onEditDarkMode,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "主题配色",
            icon = Icons.Outlined.Palette,
            value = selectedPreset.label,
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
            title = "自定义背景",
            icon = Icons.Outlined.Wallpaper,
            value = if (hasCustomBackground) "已设置" else "默认",
            onClick = onEditBackground,
        )
    }
}
