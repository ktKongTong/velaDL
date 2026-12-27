package dev.koft.veladl.ui.screens.search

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.data.media.TaskReleaseTagExtractor
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.PluginResourceItem
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetVariant
import dev.koft.veladl.ui.components.PosterThumbnail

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
    val backdropUrl = mediaInfo?.backdropUrl?.takeIf { it.isNotBlank() }
        ?: mediaInfo?.coverUrl?.takeIf { it.isNotBlank() }
    val hasBackdropCover = backdropUrl != null
    var galleryStartIndex by remember(item.id) { mutableStateOf<Int?>(null) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        variant = AppSheetVariant.ImmersiveDetail,
        containerColor = sheetContainerColor,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (hasBackdropCover) {
                PosterThumbnail(
                    coverUrl = backdropUrl,
                    contentDescription = mediaInfo?.title ?: item.title,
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

                if (mediaInfo != null) {
                    val code = mediaInfo.code?.takeIf { it.isNotBlank() }
                    val headingTitle = if (code != null && mediaInfo.title.startsWith("$code ", ignoreCase = true)) {
                        mediaInfo.title.removePrefix(code).trim().ifBlank { mediaInfo.title }
                    } else {
                        mediaInfo.title
                    }
                    val displaySummary = mediaInfo.summary?.takeIf { s ->
                        s.isNotBlank() && !(mediaInfo.actors.isNotEmpty() && s.startsWith("演员："))
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (code != null) {
                            Text(
                                text = code,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            text = headingTitle,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        mediaInfo.originalTitle?.takeIf {
                            it.isNotBlank() && it != mediaInfo.title && it != headingTitle
                        }?.let { orig ->
                            Text(
                                text = orig,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        MediaMetadataLine(
                            mediaInfo = mediaInfo,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        MediaDetailsBlock(
                            mediaInfo = mediaInfo,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        displaySummary?.let { summary ->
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

                    if (mediaInfo.previewImages.isNotEmpty()) {
                        MediaPreviewGallery(
                            images = mediaInfo.previewImages,
                            onImageClick = { galleryStartIndex = it },
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {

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

                    val supportsSeeders = manifest?.capabilities?.supportsSeeders ?: true
                    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    val resourceStats = buildList<@Composable () -> Unit> {
                        if (item.sizeBytes > 0L) {
                            add {
                                Text(
                                    text = formatBytes(item.sizeBytes),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        if (supportsSeeders) {
                            add {
                                Text(
                                    text = "${item.seeders} 做种",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = seederHealthColor(item.seeders),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (item.leechers > 0) {
                                add {
                                    Text(
                                        text = "${item.leechers} 下载",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        } else {
                            item.publishedAtEpochMs?.let { ts ->
                                add {
                                    Text(
                                        text = formatPublishedDateTime(ts),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        if (item.sourceName.isNotBlank()) {
                            add {
                                Text(
                                    text = item.sourceName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    if (resourceStats.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            resourceStats.forEachIndexed { index, stat ->
                                if (index > 0) {
                                    Text(
                                        text = "·",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = dotColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                stat()
                            }
                        }
                    }
                    val extractedTags = remember(item.title) {
                        TaskReleaseTagExtractor.extractFromTitles(listOf(item.title)).toOrderedList()
                    }
                    if (extractedTags.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            extractedTags.forEach { tag ->
                                DetailStatPill(
                                    text = tag,
                                    contentColor = if (TaskReleaseTagExtractor.isHighlightTag(tag)) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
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
                        if (!isAdded && item.magnetUri.isNotBlank()) {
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

    galleryStartIndex?.let { startIndex ->
        MediaGalleryViewerDialog(
            images = mediaInfo?.previewImages.orEmpty(),
            initialIndex = startIndex,
            onDismiss = { galleryStartIndex = null },
        )
    }
}
