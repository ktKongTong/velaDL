package com.mgp.app.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mgp.app.ui.theme.MgpThemePreset

@Composable
internal fun AppearanceSectionCard(
    selectedPreset: MgpThemePreset,
    onEditThemePreset: () -> Unit,
) {
    val label = if (selectedPreset == MgpThemePreset.DYNAMIC && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        MgpThemePreset.OCEAN.label
    } else {
        selectedPreset.label
    }
    val swatchColor = if (selectedPreset == MgpThemePreset.DYNAMIC) {
        MaterialTheme.colorScheme.primary
    } else {
        selectedPreset.swatchColor
    }

    SettingsTonalCard(verticalSpacing = 2, contentPaddingVertical = 6) {
        SettingsValueRow(
            title = "主题配色",
            value = label,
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
    }
}
