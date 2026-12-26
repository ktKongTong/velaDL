package com.mgp.app.ui.screens.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.TorrentFileEntry
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.model.formatSpeed
import com.mgp.app.torrent.WebSeedHelper
import com.mgp.app.ui.components.PosterThumbnail
import com.mgp.app.ui.components.liquid.LiquidMenuItem
import com.mgp.app.ui.components.liquid.LocalLiquidMenuController
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun TaskCard(
    task: DownloadTask,
    engineLabel: String,
    isQueued: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    expanded: Boolean,
    isLaunchingPlay: Boolean,
    pendingPlayFileIndex: Int?,
    modifier: Modifier = Modifier,
    onToggleExpand: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onToggleSelection: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlayFile: (TorrentFileEntry?) -> Unit,
    onCopyLink: () -> Unit,
    supportsCloudMirror: Boolean,
    onEditCloudMirror: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val subtaskFiles = remember(task.files) {
        task.files.filter { it.selected }.ifEmpty { task.files }
    }
    val hasSubtasks = subtaskFiles.size > 1
    val completedSubtaskCount = remember(subtaskFiles) {
        subtaskFiles.count { it.sizeBytes > 0L && it.downloadedBytes >= it.sizeBytes }
    }
    val hasVideo = remember(task.files) { task.files.any { it.isVideo } }
    val liquidMenu = LocalLiquidMenuController.current
    var menuAnchor by remember { mutableStateOf<Rect?>(null) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "expand_chevron_rotation",
    )
    val animatedProgress by animateFloatAsState(
        targetValue = task.progress,
        label = "task_progress",
    )

    val visualState = resolveTaskVisualState(task, isQueued)
    val isPaused = visualState == TaskVisualState.PAUSED
    val isError = visualState == TaskVisualState.ERROR
    val isCompleted = visualState == TaskVisualState.COMPLETED
    val isParsing = visualState == TaskVisualState.PARSING
    val isWaiting = task.status == TaskStatus.WAITING

    val hasAcceleratedSeed = remember(supportsCloudMirror, task.cloudMirrorUrl, task.magnetUri) {
        supportsCloudMirror && (
            !task.cloudMirrorUrl.isNullOrBlank() ||
                WebSeedHelper.extractWebSeedsFromMagnet(task.magnetUri).isNotEmpty()
            )
    }
    val badgeText = if (hasAcceleratedSeed) "$engineLabel·加速" else engineLabel

    val accentColor = when (visualState) {
        TaskVisualState.PAUSED -> MaterialTheme.colorScheme.outline
        TaskVisualState.ERROR -> MaterialTheme.colorScheme.error
        TaskVisualState.COMPLETED -> MaterialTheme.colorScheme.secondary
        TaskVisualState.PARSING -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }

    val mediaInfo = task.mediaInfo
    val displayTitle = mediaInfo?.title?.takeIf { it.isNotBlank() } ?: task.title
    val coverUrl = mediaInfo?.coverUrl?.takeIf { it.isNotBlank() }
    val mediaSubtitle = remember(mediaInfo, task.title) {
        if (mediaInfo == null) {
            null
        } else {
            val parts = buildList {
                mediaInfo.year?.takeIf { it > 0 }?.let { add("$it") }
                mediaInfo.rating?.takeIf { it > 0.0 }?.let {
                    add("★ ${String.format(Locale.US, "%.1f", it)}")
                }
                if (task.title.isNotBlank() && !task.title.equals(mediaInfo.title, ignoreCase = true)) {
                    add(task.title)
                }
            }
            parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }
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
        else -> ""
    }

    val showPlayButton = hasVideo &&
        !isPaused &&
        !isError &&
        (isCompleted || task.isPlayable || task.downloadedBytes > 0L)

    val cardShape = RoundedCornerShape(18.dp)
    val cardContainerColor = when {
        isSelectionMode && isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
        isError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.20f)
        isPaused || isCompleted -> MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.82f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f)
    }
    val cardBorder = when {
        isSelectionMode && isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        isError -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
        visualState == TaskVisualState.PLAYABLE -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
        else -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f))
    }

    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardContainerColor),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .combinedClickable(
                onClick = {
                    when {
                        isSelectionMode -> onToggleSelection()
                        hasSubtasks -> onToggleExpand()
                    }
                },
                onLongClick = {
                    if (!isSelectionMode) onEnterSelectionMode() else onToggleSelection()
                },
            ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (coverUrl != null) {
                    PosterThumbnail(
                        coverUrl = coverUrl,
                        contentDescription = displayTitle,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .size(width = 48.dp, height = 68.dp)
                            .border(
                                width = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                shape = RoundedCornerShape(10.dp),
                            ),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (isPaused) {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (mediaSubtitle != null) {
                        Text(
                            text = mediaSubtitle,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (!isCompleted) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isParsing || (isWaiting && task.totalBytes <= 0L)) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(4.dp)
                                        .clip(CircleShape),
                                    color = accentColor,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    strokeCap = StrokeCap.Round,
                                    gapSize = 0.dp,
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { animatedProgress },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(4.dp)
                                        .clip(CircleShape),
                                    color = accentColor,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    strokeCap = StrokeCap.Round,
                                    gapSize = 0.dp,
                                    drawStopIndicator = {},
                                )
                            }
                            if (task.totalBytes > 0L) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = formatProgressPercent(task.progress),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = if (isPaused) MaterialTheme.colorScheme.onSurfaceVariant else accentColor,
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.widthIn(min = 38.dp),
                                )
                            }
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }

                        when (visualState) {
                            TaskVisualState.PARSING -> {
                                TaskMetaText("解析中…", MaterialTheme.colorScheme.tertiary, FontWeight.Medium)
                                if (task.peers > 0) {
                                    PeerMetric(task.peers)
                                }
                            }
                            TaskVisualState.QUEUED -> {
                                TaskMetaText("排队中", MaterialTheme.colorScheme.onSurfaceVariant, FontWeight.Medium)
                                if (progressBytesText.isNotEmpty()) {
                                    TaskMetaText(progressBytesText, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TaskVisualState.ERROR -> {
                                Text(
                                    text = "失败 · ${task.errorMessage ?: "请重试"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TaskVisualState.PAUSED -> {
                                TaskMetaText("已暂停", MaterialTheme.colorScheme.onSurfaceVariant, FontWeight.Medium)
                                if (progressBytesText.isNotEmpty()) {
                                    TaskMetaText(progressBytesText, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TaskVisualState.COMPLETED -> {
                                TaskMetaText("已完成", MaterialTheme.colorScheme.secondary, FontWeight.Medium)
                                if (progressBytesText.isNotEmpty()) {
                                    TaskMetaText(progressBytesText, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TaskVisualState.PLAYABLE, TaskVisualState.DOWNLOADING -> {
                                if (visualState == TaskVisualState.PLAYABLE) {
                                    TaskMetaText("可播", MaterialTheme.colorScheme.primary, FontWeight.Medium)
                                }
                                if (task.uploadSpeedBytes > 0L) {
                                    TaskMetaText(
                                        "↓ ${formatSpeed(task.downloadSpeedBytes)}",
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TaskMetaText(
                                        "↑ ${formatSpeed(task.uploadSpeedBytes)}",
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    TaskMetaText(
                                        formatSpeed(task.downloadSpeedBytes),
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (task.peers > 0) {
                                    PeerMetric(task.peers)
                                }
                                if (progressBytesText.isNotEmpty()) {
                                    TaskMetaText(progressBytesText, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (etaText != null) {
                                    TaskMetaText(etaText, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    if (hasSubtasks) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onToggleExpand)
                                .padding(horizontal = 2.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = if (isCompleted) {
                                    "${subtaskFiles.size} 个文件"
                                } else {
                                    "$completedSubtaskCount/${subtaskFiles.size} 文件"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "收起子任务" else "展开子任务",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(15.dp)
                                    .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                    }
                }

                if (isSelectionMode) {
                    SelectionCheckBadge(isSelected = isSelected)
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (showPlayButton) {
                            FilledTonalIconButton(
                                onClick = { onPlayFile(null) },
                                enabled = !isLaunchingPlay,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.size(36.dp),
                            ) {
                                if (isLaunchingPlay) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "播放",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        when (visualState) {
                            TaskVisualState.PAUSED -> {
                                FilledTonalIconButton(
                                    onClick = onResume,
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = "继续",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            TaskVisualState.ERROR -> {
                                FilledTonalIconButton(
                                    onClick = onResume,
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "重试",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            TaskVisualState.COMPLETED -> Unit
                            else -> {
                                FilledTonalIconButton(
                                    onClick = onPause,
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Pause,
                                        contentDescription = "暂停",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .onGloballyPositioned { menuAnchor = it.boundsInRoot() }
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    menuAnchor?.let { anchor ->
                                        val menuItems = buildList {
                                            if (supportsCloudMirror) {
                                                add(
                                                    LiquidMenuItem(
                                                        label = "绑定加速源",
                                                        icon = Icons.Rounded.Bolt,
                                                        onClick = onEditCloudMirror,
                                                    ),
                                                )
                                            }
                                            add(
                                                LiquidMenuItem(
                                                    label = "复制链接",
                                                    icon = Icons.Rounded.ContentCopy,
                                                    onClick = onCopyLink,
                                                ),
                                            )
                                            add(
                                                LiquidMenuItem(
                                                    label = "删除任务",
                                                    icon = Icons.Rounded.DeleteOutline,
                                                    isDestructive = true,
                                                    onClick = onRequestDelete,
                                                ),
                                            )
                                        }
                                        liquidMenu?.show(
                                            anchorBoundsInRoot = anchor,
                                            alignEnd = true,
                                            items = menuItems,
                                        )
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "更多操作",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && subtaskFiles.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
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
    }
}

@Composable
private fun SelectionCheckBadge(isSelected: Boolean) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .border(
                width = if (isSelected) 0.dp else 2.dp,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
                shape = RoundedCornerShape(8.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun TaskMetaText(
    text: String,
    color: Color,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = fontWeight,
            fontFeatureSettings = "tnum",
        ),
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun PeerMetric(peers: Int) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Hub,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = "$peers",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}
