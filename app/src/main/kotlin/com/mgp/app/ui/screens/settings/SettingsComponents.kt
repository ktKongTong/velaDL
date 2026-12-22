package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

internal enum class SettingsScope {
    UNIVERSAL,
    ENGINE,
    ENGINE_IGNORED,
}

@Composable
internal fun SettingsTonalCard(
    modifier: Modifier = Modifier,
    verticalSpacing: Int = 12,
    contentPaddingHorizontal: Int = 16,
    contentPaddingVertical: Int = 16,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = contentPaddingHorizontal.dp,
                vertical = contentPaddingVertical.dp,
            ),
            verticalArrangement = if (verticalSpacing > 0) Arrangement.spacedBy(verticalSpacing.dp) else Arrangement.Top,
            content = content,
        )
    }
}

@Composable
internal fun SettingsSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    countBadge: String? = null,
    scopeBadge: SettingsScope? = null,
    scopeLabel: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (countBadge != null) {
                SettingsStatusPill(
                    text = countBadge,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    horizontalPadding = 8,
                    verticalPadding = 2,
                )
            }
            if (scopeBadge != null) {
                SettingsScopeBadge(scope = scopeBadge, labelOverride = scopeLabel)
            }
        }
        trailing?.invoke()
    }
}

@Composable
internal fun SettingsStatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    horizontalPadding: Int = 6,
    verticalPadding: Int = 1,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(
                horizontal = horizontalPadding.dp,
                vertical = verticalPadding.dp,
            ),
        )
    }
}

@Composable
internal fun SettingsScopeBadge(
    scope: SettingsScope,
    modifier: Modifier = Modifier,
    labelOverride: String? = null,
) {
    val (defaultLabel, containerColor, contentColor) = when (scope) {
        SettingsScope.UNIVERSAL -> Triple(
            "通用",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsScope.ENGINE -> Triple(
            "当前引擎",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        SettingsScope.ENGINE_IGNORED -> Triple(
            "当前引擎未启用",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    SettingsStatusPill(
        text = labelOverride ?: defaultLabel,
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier,
    )
}

@Composable
internal fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}

@Composable
internal fun SettingsClickableRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    subtitleMaxLines: Int = 2,
    extraCaption: String? = null,
    extraCaptionColor: Color = MaterialTheme.colorScheme.primary,
    extraCaptionMaxLines: Int = 2,
    scopeBadge: SettingsScope? = null,
    scopeLabel: String? = null,
    trailingIcon: ImageVector = Icons.Rounded.Edit,
    trailingContentDescription: String,
    onTrailingClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (scopeBadge != null) {
                    SettingsScopeBadge(scope = scopeBadge, labelOverride = scopeLabel)
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (extraCaption != null) {
                Text(
                    text = extraCaption,
                    style = MaterialTheme.typography.labelSmall,
                    color = extraCaptionColor,
                    maxLines = extraCaptionMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onTrailingClick ?: onClick,
            enabled = enabled,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = trailingContentDescription,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
    captionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    scopeBadge: SettingsScope? = null,
    scopeLabel: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                if (scopeBadge != null) {
                    SettingsScopeBadge(scope = scopeBadge, labelOverride = scopeLabel)
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (caption != null) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = captionColor,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

internal fun formatRateLimitLabel(kbps: Int): String = when {
    kbps <= 0 -> "不限速"
    kbps >= 1024 && kbps % 1024 == 0 -> "${kbps / 1024} MB/s"
    kbps >= 1024 -> String.format(Locale.US, "%.1f MB/s", kbps / 1024f)
    else -> "$kbps KB/s"
}
