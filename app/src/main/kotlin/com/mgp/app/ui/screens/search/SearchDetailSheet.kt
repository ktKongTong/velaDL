package com.mgp.app.ui.screens.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.ParsedReleaseTitle
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.domain.plugin.PluginResourceItem
import com.mgp.app.ui.components.AppBottomSheet
import com.mgp.app.ui.components.AppSheetVariant
import com.mgp.app.ui.components.PosterThumbnail
import java.util.Locale

internal fun copyTextToClipboard(context: Context, label: String, text: String): Boolean {
    if (text.isBlank()) return false
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchDetailBottomSheet(
    item: MagnetResult,
    manifest: PluginManifest?,
    pluginDetail: PluginDetailUiState,
    parsedTitle: ParsedReleaseTitle?,
    mediaInfo: MediaInfo?,
    isAdded: Boolean,
    isEnqueuing: Boolean,
    existingTaskHashes: Set<String>,
    enqueuingResultIds: Set<String>,
    onDismiss: () -> Unit,
    onRetryPluginDetail: () -> Unit,
    onCopyText: (text: String, toast: String?) -> Unit,
    onOpenMagnet: (String) -> Unit,
    onDownloadResource: (PluginResourceItem) -> Unit,
    onStartDownload: () -> Unit,
    onNavigateToTasks: () -> Unit,
) {
    val sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
    val itemPluginData = item.pluginItem
    if (itemPluginData != null && manifest?.capabilities?.detail == true) {
        AppBottomSheet(
            onDismissRequest = onDismiss,
            variant = AppSheetVariant.ImmersiveDetail,
            containerColor = sheetContainerColor,
        ) {
            PluginDetailSheetContent(
                item = itemPluginData,
                detailState = pluginDetail,
                sheetContainerColor = sheetContainerColor,
                existingTaskHashes = existingTaskHashes,
                enqueuingResultIds = enqueuingResultIds,
                onRetry = onRetryPluginDetail,
                onCopyText = onCopyText,
                onOpenMagnet = { uri ->
                    onDismiss()
                    onOpenMagnet(uri)
                },
                onDownloadResource = onDownloadResource,
                onNavigateToTasks = {
                    onDismiss()
                    onNavigateToTasks()
                },
            )
        }
        return
    }

    val shareableLink = item.magnetUri.ifBlank { item.torrentUrl.orEmpty() }
    val hasBackdropCover = !mediaInfo?.coverUrl.isNullOrBlank()

    AppBottomSheet(
        onDismissRequest = onDismiss,
        variant = AppSheetVariant.ImmersiveDetail,
        containerColor = sheetContainerColor,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (hasBackdropCover) {
                val coverMedia = mediaInfo
                PosterThumbnail(
                    coverUrl = coverMedia.coverUrl,
                    contentDescription = coverMedia.title,
                    shape = RectangleShape,
                    showPlaceholder = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .align(Alignment.TopCenter),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                0.0f to sheetContainerColor.copy(alpha = 0.18f),
                                0.28f to sheetContainerColor.copy(alpha = 0.32f),
                                0.55f to sheetContainerColor.copy(alpha = 0.78f),
                                0.78f to sheetContainerColor.copy(alpha = 0.95f),
                                1.0f to sheetContainerColor,
                            ),
                        ),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(modifier = Modifier.height(if (hasBackdropCover) 40.dp else 22.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (mediaInfo != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = mediaInfo.title,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            mediaInfo.originalTitle?.let { orig ->
                                Text(
                                    text = orig,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 2.dp),
                            ) {
                                mediaInfo.year?.let { DetailStatPill(text = "$it") }
                                mediaInfo.rating?.let { r ->
                                    DetailStatPill(
                                        text = String.format(Locale.US, "★ %.1f", r),
                                        contentColor = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                mediaInfo.totalEpisodes?.let { eps ->
                                    DetailStatPill(text = "$eps 集")
                                }
                                DetailStatPill(text = mediaSourceLabel(mediaInfo.source))
                            }
                            mediaInfo.summary?.let { summary ->
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = item.title,
                        style = if (mediaInfo != null) {
                            MaterialTheme.typography.bodyMedium
                        } else {
                            MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                        },
                        color = if (mediaInfo != null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val supportsSeeders = manifest?.capabilities?.supportsSeeders ?: true
                        if (item.sizeBytes > 0L) {
                            DetailStatPill(text = formatBytes(item.sizeBytes))
                        }
                        if (supportsSeeders) {
                            DetailStatPill(
                                text = "${item.seeders} 做种",
                                contentColor = seederHealthColor(item.seeders),
                            )
                            if (item.leechers > 0) {
                                DetailStatPill(text = "${item.leechers} 下载")
                            }
                        } else {
                            item.publishedAtEpochMs?.let { ts ->
                                DetailStatPill(text = formatPublishedDateTime(ts))
                            }
                        }
                        DetailStatPill(text = item.sourceName)
                        parsedTitle?.releaseGroup?.let { DetailStatPill(text = it) }
                        parsedTitle?.compactTags?.forEach { tag -> DetailStatPill(text = tag) }
                    }

                    if (shareableLink.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { onCopyText(shareableLink, "已复制磁力链接") },
                        ) {
                            Text(
                                text = shareableLink,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (item.magnetUri.isNotBlank()) {
                            FilledTonalButton(
                                onClick = {
                                    onDismiss()
                                    onOpenMagnet(item.magnetUri)
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("选文件", maxLines = 1, softWrap = false)
                            }
                        }
                        if (shareableLink.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    onCopyText(shareableLink, "已复制磁力链接")
                                    onDismiss()
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("复制", maxLines = 1, softWrap = false)
                            }
                        }
                        Button(
                            onClick = {
                                onDismiss()
                                if (isAdded) onNavigateToTasks() else onStartDownload()
                            },
                            enabled = !isEnqueuing,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1.15f),
                        ) {
                            Text(
                                text = when {
                                    isEnqueuing -> "添加中"
                                    isAdded -> "查看任务"
                                    else -> "直接下载"
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
