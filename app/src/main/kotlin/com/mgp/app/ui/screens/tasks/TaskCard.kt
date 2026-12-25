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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.mgp.app.engine.ProtocolFamily
import com.mgp.app.torrent.WebSeedHelper
import com.mgp.app.ui.components.liquid.LiquidMenuItem
import com.mgp.app.ui.components.liquid.LocalLiquidMenuController

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun TaskCard(
    task: DownloadTask,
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
    val hasAcceleratedSeed = remember(task.cloudMirrorUrl, task.magnetUri) {
        !task.cloudMirrorUrl.isNullOrBlank() ||
            WebSeedHelper.extractWebSeedsFromMagnet(task.magnetUri).isNotEmpty()
    }
    val protocolTag = when {
        task.protocolFamily == ProtocolFamily.HTTP -> "HTTPS"
        hasAcceleratedSeed -> "BT·加速"
        else -> "BT"
    }
    val statusDotColor: Color? = when (visualState) {
        TaskVisualState.PLAYABLE -> MaterialTheme.colorScheme.primary
        TaskVisualState.COMPLETED -> MaterialTheme.colorScheme.secondary
        TaskVisualState.ERROR -> MaterialTheme.colorScheme.error
        TaskVisualState.PARSING, TaskVisualState.QUEUED -> MaterialTheme.colorScheme.tertiary
        else -> null
    }
    val accentColor = when (visualState) {
        TaskVisualState.PAUSED -> MaterialTheme.colorScheme.outline
        TaskVisualState.ERROR -> MaterialTheme.colorScheme.error
        TaskVisualState.COMPLETED -> MaterialTheme.colorScheme.secondary
        TaskVisualState.PARSING -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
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

    val cardShape = RoundedCornerShape(20.dp)
    val cardContainerColor = when {
        isSelectionMode && isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
        visualState == TaskVisualState.ERROR -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.20f)
        visualState == TaskVisualState.PAUSED -> MaterialTheme.colorScheme.surfaceContainerLow
        visualState == TaskVisualState.COMPLETED -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val cardBorder: BorderStroke? = when {
        isSelectionMode && isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        visualState == TaskVisualState.ERROR -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.36f))
        visualState == TaskVisualState.PAUSED -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        visualState == TaskVisualState.COMPLETED -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f))
        visualState == TaskVisualState.PLAYABLE -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f))
        else -> null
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
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            // Layer 1: Title + compact protocol/state pill + selection checkbox or overflow menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (isPaused) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.74f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (statusDotColor != null) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(statusDotColor),
                                )
                            }
                            Text(
                                text = protocolTag,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (isSelectionMode) {
                        SelectionCheckBadge(isSelected = isSelected)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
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

            // Layer 2: Smooth rounded progress bar + right-aligned tabular percentage
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isParsing || (isWaiting && task.totalBytes <= 0L)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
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
                            .height(6.dp)
                            .clip(CircleShape),
                        color = accentColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
                if (task.totalBytes > 0L) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = formatProgressPercent(task.progress),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (isPaused) MaterialTheme.colorScheme.onSurfaceVariant else accentColor,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.widthIn(min = 42.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    when (visualState) {
                        TaskVisualState.PARSING -> {
                            if (task.peers > 0) {
                                TaskMetricItem(
                                    icon = Icons.Rounded.Hub,
                                    label = "${task.peers}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TaskStateText("解析元数据中", MaterialTheme.colorScheme.tertiary)
                        }
                        TaskVisualState.QUEUED -> {
                            TaskMetricItem(
                                icon = Icons.Rounded.Schedule,
                                label = "排队中",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
                            TaskStateText("已暂停", MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TaskVisualState.COMPLETED -> {
                            TaskStateText("已完成", MaterialTheme.colorScheme.secondary)
                        }
                        TaskVisualState.PLAYABLE, TaskVisualState.DOWNLOADING -> {
                            if (visualState == TaskVisualState.PLAYABLE) {
                                TaskStateText("可边下边播", MaterialTheme.colorScheme.primary)
                            }
                            if (task.protocolFamily == ProtocolFamily.TORRENT) {
                                TaskMetricItem(
                                    icon = Icons.Rounded.Hub,
                                    label = "${task.peers}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = if (task.protocolFamily == ProtocolFamily.TORRENT || task.uploadSpeedBytes > 0L) {
                                    "↓ ${formatSpeed(task.downloadSpeedBytes)}"
                                } else {
                                    formatSpeed(task.downloadSpeedBytes)
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                            if (task.protocolFamily == ProtocolFamily.TORRENT || task.uploadSpeedBytes > 0L) {
                                Text(
                                    text = "↑ ${formatSpeed(task.uploadSpeedBytes)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (etaText != null) {
                                TaskMetricItem(
                                    icon = Icons.Rounded.Schedule,
                                    label = etaText,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (progressBytesText.isNotEmpty()) {
                    Text(
                        text = progressBytesText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // Layer 3: Expandable file-count pill (left) + balanced tonal control & primary play CTA (right)
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (hasSubtasks) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onToggleExpand),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (isCompleted) {
                                    "${subtaskFiles.size} 个文件"
                                } else {
                                    "$completedSubtaskCount/${subtaskFiles.size} 文件"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "收起子任务" else "展开子任务",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                if (!isSelectionMode) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (visualState) {
                            TaskVisualState.PAUSED -> {
                                FilledTonalIconButton(
                                    onClick = onResume,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Download,
                                        contentDescription = "继续",
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                            TaskVisualState.ERROR -> {
                                FilledTonalIconButton(
                                    onClick = onResume,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "重试",
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                            TaskVisualState.COMPLETED -> Unit
                            else -> {
                                FilledTonalIconButton(
                                    onClick = onPause,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Pause,
                                        contentDescription = "暂停",
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                        }

                        if (task.files.any { it.isVideo }) {
                            Button(
                                onClick = { onPlayFile(null) },
                                enabled = !isPaused && !isLaunchingPlay && (task.isPlayable || task.downloadedBytes > 0L),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                modifier = Modifier.height(40.dp),
                            ) {
                                if (isLaunchingPlay) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Icon(
                                        Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "播放",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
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
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
private fun TaskStateText(label: String, color: Color) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun TaskMetricItem(
    icon: ImageVector,
    label: String,
    tint: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}
