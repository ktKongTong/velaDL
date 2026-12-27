package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.theme.ThemePresetStore

@Composable
internal fun CustomBackgroundDialog(
    hasBackground: Boolean,
    followDesktop: Boolean,
    dim: Float,
    onPickImage: () -> Unit,
    onFollowDesktopChange: (Boolean) -> Unit,
    onDimChange: (Float) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.background
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val previewBitmap by ThemePresetStore.wallpaperBitmap.collectAsStateWithLifecycle()

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = "自定义背景",
        actions = if (hasBackground || followDesktop) {
            listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Restore,
                    description = "恢复默认",
                    onClick = onClear,
                ),
            )
        } else {
            emptyList()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Source selector: two equal segmented cards
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SourceOption(
                    icon = Icons.Rounded.Image,
                    label = "自定义图片",
                    selected = !followDesktop,
                    onClick = { onFollowDesktopChange(false) },
                    modifier = Modifier.weight(1f),
                )
                SourceOption(
                    icon = Icons.Rounded.Home,
                    label = "跟随桌面",
                    selected = followDesktop,
                    onClick = { onFollowDesktopChange(true) },
                    modifier = Modifier.weight(1f),
                )
            }

            // Wallpaper preview (tappable to pick an image in custom-image mode)
            val previewShape = RoundedCornerShape(22.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(previewShape)
                    .background(cardColor)
                    .then(
                        if (!followDesktop) {
                            Modifier.clickable(onClick = onPickImage)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                val bmp = previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(backgroundColor.copy(alpha = dim)),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Wallpaper,
                            contentDescription = null,
                            tint = onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }

                // Hint in the center when in custom mode
                if (!followDesktop) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(backgroundColor.copy(alpha = 0.88f))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "更换图片",
                            style = MaterialTheme.typography.labelLarge,
                            color = onSurface,
                            maxLines = 1,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp)
                        .clip(CircleShape)
                        .background(backgroundColor.copy(alpha = 0.82f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (followDesktop) Icons.Rounded.Home else Icons.Rounded.Image,
                        contentDescription = null,
                        tint = onSurface,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = when {
                            followDesktop -> "当前桌面壁纸"
                            hasBackground -> "自定义图片"
                            else -> "默认纯色背景"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = onSurface,
                        maxLines = 1,
                    )
                }
            }

            // Dim slider card
            if (hasBackground || followDesktop) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardColor)
                        .padding(bottom = 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "遮罩",
                            style = MaterialTheme.typography.bodyLarge,
                            color = onSurface,
                        )
                        Text(
                            text = "${(dim * 100).toInt()}%",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                        )
                    }
                    Slider(
                        value = dim,
                        onValueChange = onDimChange,
                        valueRange = 0.25f..0.92f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "更通透",
                            style = MaterialTheme.typography.labelSmall,
                            color = onSurfaceVariant,
                        )
                        Text(
                            text = "更柔和",
                            style = MaterialTheme.typography.labelSmall,
                            color = onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SourceOption(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val bg = if (selected) primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLowest
    val borderColor = if (selected) primary else Color.Transparent
    val contentColor = if (selected) primary else onSurfaceVariant

    Row(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(19.dp),
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) primary else onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
