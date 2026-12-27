package dev.koft.veladl.ui.screens.tasks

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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.data.media.TaskReleaseTagExtractor
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.domain.model.formatSpeed
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.engine.WebSeedHelper
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetVariant
import dev.koft.veladl.ui.components.PosterThumbnail
import dev.koft.veladl.ui.screens.search.DetailStatPill
import dev.koft.veladl.ui.screens.search.MediaDetailsBlock
import dev.koft.veladl.ui.screens.search.MediaGalleryViewerDialog
import dev.koft.veladl.ui.screens.search.MediaMetadataLine
import dev.koft.veladl.ui.screens.search.MediaPreviewGallery
import dev.koft.veladl.ui.screens.search.formatPublishedDateTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskDetailSheet(
    task: DownloadTask,
    engineDisplayName: String,
    isQueued: Boolean,
    isLaunchingPlay: Boolean,
    pendingPlayFileIndex: Int?,
    supportsCloudMirror: Boolean,
    onDismiss: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlayFile: (TorrentFileEntry?) -> Unit,
    onEditCloudMirror: () -> Unit,
    onEditFiles: () -> Unit,
    onCopyText: (label: String, text: String, toastMessage: String) -> Unit,
    onRequestDelete: () -> Unit,
) {
    val sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
    val mediaInfo = task.mediaInfo
    val releaseTags = remember(mediaInfo?.tags, task.title, task.files) {
        mediaInfo?.tags?.takeIf { it.isNotEmpty() }
            ?: TaskReleaseTagExtractor.extractForTask(task).toOrderedList()
    }
    val backdropUrl = mediaInfo?.backdropUrl?.takeIf { it.isNotBlank() }
        ?: mediaInfo?.coverUrl?.takeIf { it.isNotBlank() }
    val hasCover = backdropUrl != null
    val visualState = resolveTaskVisualState(task, isQueued)
    val isPaused = visualState == TaskVisualState.PAUSED
    val isError = visualState == TaskVisualState.ERROR
    val isCompleted = visualState == TaskVisualState.COMPLETED
    val isParsing = visualState == TaskVisualState.PARSING
    val isWaiting = task.status == TaskStatus.WAITING

    val subtaskFiles = remember(task.files) {
        task.files.filter { it.selected }.ifEmpty { task.files }
    }
    val hasVideo = remember(task.files) { task.files.any { it.isVideo } }
    val showPlayButton = hasVideo &&
        !isPaused &&
        !isError &&
        (isCompleted || task.isPlayable || task.downloadedBytes > 0L)

    var summaryExpanded by remember(task.infoHash) { mutableStateOf(false) }
    var galleryStartIndex by remember(task.infoHash) { mutableStateOf<Int?>(null) }

    val statusLabel = when (visualState) {
        TaskVisualState.PARSING -> "解析元数据中"
        TaskVisualState.QUEUED -> "排队中"
        TaskVisualState.ERROR -> "下载失败"
        TaskVisualState.PAUSED -> "已暂停"
        TaskVisualState.COMPLETED -> "已完成"
        TaskVisualState.PLAYABLE -> "可边下边播"
        TaskVisualState.DOWNLOADING -> "下载中"
    }
    val accentColor = when (visualState) {
        TaskVisualState.PAUSED -> MaterialTheme.colorScheme.outline
        TaskVisualState.ERROR -> MaterialTheme.colorScheme.error
        TaskVisualState.COMPLETED -> MaterialTheme.colorScheme.secondary
        TaskVisualState.PARSING -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val addedTimeText = remember(task.createdAtEpochMs) {
        formatPublishedDateTime(task.createdAtEpochMs)
    }
    val embeddedWebSeedCount = remember(task.magnetUri) {
        WebSeedHelper.extractWebSeedsFromMagnet(task.magnetUri).size
    }
    val cloudMirrorUrl = task.cloudMirrorUrl
    val cloudMirrorText: String = when {
        !cloudMirrorUrl.isNullOrBlank() -> cloudMirrorUrl
        embeddedWebSeedCount > 0 -> "磁力内置 $embeddedWebSeedCount 个 WebSeed"
        else -> "未绑定"
    }
    val etaText = if (!isPaused && !isError && !isCompleted && task.totalBytes > task.downloadedBytes) {
        formatEta(task.totalBytes - task.downloadedBytes, task.downloadSpeedBytes)
    } else {
        null
    }
    val progressBytesText = when {
        isCompleted && task.totalBytes > 0L -> formatBytes(task.totalBytes)
        task.totalBytes > 0L -> "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
        task.downloadedBytes > 0L -> formatBytes(task.downloadedBytes)
        else -> "—"
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        variant = AppSheetVariant.ImmersiveDetail,
        containerColor = sheetContainerColor,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (hasCover) {
                PosterThumbnail(
                    coverUrl = backdropUrl,
                    contentDescription = mediaInfo?.title ?: task.title,
                    shape = RectangleShape,
                    showPlaceholder = false,
                    maxTargetPx = 560,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .align(Alignment.TopCenter),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                0.0f to sheetContainerColor.copy(alpha = 0.16f),
                                0.30f to sheetContainerColor.copy(alpha = 0.35f),
                                0.60f to sheetContainerColor.copy(alpha = 0.80f),
                                0.82f to sheetContainerColor.copy(alpha = 0.96f),
                                1.0f to sheetContainerColor,
                            ),
                        ),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Spacer(modifier = Modifier.height(if (hasCover) 40.dp else 22.dp))

                // Header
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
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        mediaInfo.originalTitle?.takeIf {
                            it.isNotBlank() && it != mediaInfo.title && it != headingTitle
                        }?.let { orig ->
                            Text(
                                text = orig,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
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
                                maxLines = if (summaryExpanded) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { summaryExpanded = !summaryExpanded },
                            )
                        }
                    }

                    if (mediaInfo.previewImages.isNotEmpty()) {
                        MediaPreviewGallery(
                            images = mediaInfo.previewImages,
                            onImageClick = { galleryStartIndex = it },
                        )
                    }

                    val showRawTitle = task.title.isNotBlank() &&
                        !task.title.equals(mediaInfo.title, ignoreCase = true) &&
                        !task.title.equals(headingTitle, ignoreCase = true)
                    if (showRawTitle || releaseTags.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showRawTitle) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                )
                            }
                            if (releaseTags.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    releaseTags.forEach { tag ->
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
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (releaseTags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                releaseTags.forEach { tag ->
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
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Primary actions row
                    if (showPlayButton || !isCompleted) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showPlayButton) {
                                Button(
                                    onClick = { onPlayFile(null) },
                                    enabled = !isLaunchingPlay,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (isLaunchingPlay) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("播放", maxLines = 1, softWrap = false)
                                }
                            }

                            if (!isCompleted) {
                                val (label, icon, action) = when (visualState) {
                                    TaskVisualState.PAUSED -> Triple("继续下载", Icons.Rounded.Download, onResume)
                                    TaskVisualState.ERROR -> Triple("重试下载", Icons.Rounded.Refresh, onResume)
                                    else -> Triple("暂停下载", Icons.Rounded.Pause, onPause)
                                }
                                FilledTonalButton(
                                    onClick = action,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(label, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    // Transfer status card
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = accentColor,
                                )
                                if (task.totalBytes > 0L) {
                                    Text(
                                        text = formatProgressPercent(task.progress),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = accentColor,
                                    )
                                }
                            }

                            if (!isCompleted) {
                                if (isParsing || (isWaiting && task.totalBytes <= 0L)) {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape),
                                        color = accentColor,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        strokeCap = StrokeCap.Round,
                                        gapSize = 0.dp,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        progress = { task.progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape),
                                        color = accentColor,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        strokeCap = StrokeCap.Round,
                                        gapSize = 0.dp,
                                        drawStopIndicator = {},
                                    )
                                }
                            }

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = progressBytesText,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFeatureSettings = "tnum",
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (!isPaused && !isError && !isCompleted && !isParsing && !isQueued) {
                                    Text(
                                        text = "↓ ${formatSpeed(task.downloadSpeedBytes)}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (task.uploadSpeedBytes > 0L) {
                                        Text(
                                            text = "↑ ${formatSpeed(task.uploadSpeedBytes)}",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (etaText != null) {
                                        Text(
                                            text = "剩余 $etaText",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (task.peers > 0) {
                                    Text(
                                        text = "${task.peers} 节点",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            val errorText = task.errorMessage
                            if (isError && !errorText.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = errorText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Secondary info section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "传输与存储",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                DetailInfoRow(label = "下载引擎", value = engineDisplayName)
                                DetailRowDivider()
                                DetailInfoRow(
                                    label = "协议",
                                    value = if (task.protocolFamily == ProtocolFamily.HTTP) "HTTP(S)" else "BitTorrent",
                                )
                                if (supportsCloudMirror) {
                                    DetailRowDivider()
                                    DetailInfoRow(
                                        label = "加速源",
                                        value = cloudMirrorText,
                                        valueColor = if (!task.cloudMirrorUrl.isNullOrBlank()) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        onClick = onEditCloudMirror,
                                    )
                                }
                                DetailRowDivider()
                                DetailInfoRow(label = "添加时间", value = addedTimeText)
                                DetailRowDivider()
                                DetailInfoRow(
                                    label = "保存路径",
                                    value = task.savePath,
                                    onClick = { onCopyText("vela_path", task.savePath, "已复制保存路径") },
                                )
                                DetailRowDivider()
                                DetailInfoRow(
                                    label = "InfoHash / ID",
                                    value = task.infoHash,
                                    monospace = true,
                                    onClick = { onCopyText("vela_hash", task.infoHash, "已复制任务 ID") },
                                )
                            }
                        }
                    }

                    // Source link card
                    if (task.magnetUri.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "来源链接",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onCopyText("vela_link", task.magnetUri, "已复制下载链接") },
                            ) {
                                Text(
                                    text = task.magnetUri,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }

                    // Files list (for multi-file tasks)
                    if (task.files.size > 1) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val headerTitle = if (subtaskFiles.size < task.files.size) {
                                    "文件列表 (${subtaskFiles.size}/${task.files.size})"
                                } else {
                                    "文件列表 (${subtaskFiles.size})"
                                }
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                                TextButton(
                                    onClick = onEditFiles,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("修改文件", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                subtaskFiles.forEach { file ->
                                    SubtaskProgressRow(
                                        file = file,
                                        isParentPaused = isPaused,
                                        isParentError = isError,
                                        isParentCompleted = isCompleted,
                                        isLaunchingPlay = pendingPlayFileIndex == file.index,
                                        onPlay = { onPlayFile(file) },
                                    )
                                }
                            }
                        }
                    }

                    // Bottom destructive action
                    FilledTonalButton(
                        onClick = onRequestDelete,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("删除任务", maxLines = 1, softWrap = false)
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

@Composable
private fun DetailInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = if (monospace) FontFamily.Monospace else null,
                fontFeatureSettings = "tnum",
            ),
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

@Composable
private fun DetailRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 14.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}
