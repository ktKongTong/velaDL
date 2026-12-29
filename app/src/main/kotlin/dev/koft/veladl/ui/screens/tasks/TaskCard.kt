package dev.koft.veladl.ui.screens.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.koft.veladl.data.media.TaskReleaseTagExtractor
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.domain.model.formatSpeed
import dev.koft.veladl.domain.model.isArchiveFileName
import dev.koft.veladl.ui.components.PosterThumbnail
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController

@OptIn(ExperimentalFoundationApi::class)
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
    onOpenDetail: () -> Unit,
    onToggleExpand: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onToggleSelection: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlayFile: (TorrentFileEntry?) -> Unit,
    onPlayExternal: (() -> Unit)? = null,
    onCopyLink: () -> Unit,
    onEditFiles: () -> Unit,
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
    val hasArchive = remember(task.files, task.title) {
        task.files.any { isArchiveFileName(it.path) } || isArchiveFileName(task.title)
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
    val secondaryRawTitle = task.title
        .takeIf { mediaInfo != null && it.isNotBlank() && !it.equals(mediaInfo.title, ignoreCase = true) }
    val releaseTags = remember(mediaInfo?.tags, task.title, task.files) {
        mediaInfo?.tags?.takeIf { it.isNotEmpty() }
            ?: TaskReleaseTagExtractor.extractForTask(task).toOrderedList()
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

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val errorColor = MaterialTheme.colorScheme.error

    val auxAnnotatedText = remember(
        visualState,
        task.peers,
        task.errorMessage,
        task.downloadSpeedBytes,
        task.uploadSpeedBytes,
        etaText,
        hasVideo,
        hasArchive,
        primaryColor,
        onSurfaceVariant,
        secondaryColor,
        tertiaryColor,
        errorColor,
    ) {
        buildAnnotatedString {
            when (visualState) {
                TaskVisualState.PARSING -> {
                    withStyle(SpanStyle(color = tertiaryColor, fontWeight = FontWeight.Medium)) {
                        append("解析元数据…")
                    }
                    if (task.peers > 0) {
                        withStyle(SpanStyle(color = onSurfaceVariant)) {
                            append(" · ${task.peers} 节点")
                        }
                    }
                }
                TaskVisualState.QUEUED -> {
                    withStyle(SpanStyle(color = onSurfaceVariant, fontWeight = FontWeight.Medium)) {
                        append("排队中")
                    }
                }
                TaskVisualState.ERROR -> {
                    withStyle(SpanStyle(color = errorColor, fontWeight = FontWeight.Medium)) {
                        append("失败 · ${task.errorMessage ?: "请重试"}")
                    }
                }
                TaskVisualState.PAUSED -> {
                    withStyle(SpanStyle(color = onSurfaceVariant, fontWeight = FontWeight.Medium)) {
                        append("已暂停")
                    }
                    if (!hasVideo && hasArchive) {
                        withStyle(SpanStyle(color = onSurfaceVariant)) {
                            append(" · 压缩包")
                        }
                    }
                }
                TaskVisualState.COMPLETED -> {
                    withStyle(SpanStyle(color = secondaryColor, fontWeight = FontWeight.Medium)) {
                        append("已完成")
                    }
                    if (!hasVideo && hasArchive) {
                        withStyle(SpanStyle(color = onSurfaceVariant)) {
                            append(" · 压缩包")
                        }
                    }
                }
                TaskVisualState.PLAYABLE, TaskVisualState.DOWNLOADING -> {
                    if (visualState == TaskVisualState.PLAYABLE) {
                        withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Medium)) {
                            append("可播 · ")
                        }
                    }
                    withStyle(SpanStyle(color = onSurfaceVariant)) {
                        if (task.uploadSpeedBytes > 0L) {
                            append("↓ ${formatSpeed(task.downloadSpeedBytes)} · ↑ ${formatSpeed(task.uploadSpeedBytes)}")
                        } else {
                            append(formatSpeed(task.downloadSpeedBytes))
                        }
                        if (task.peers > 0) {
                            append(" · ${task.peers} 节点")
                        }
                        if (etaText != null) {
                            append(" · $etaText")
                        }
                    }
                }
            }
        }
    }

    val itemShape = RoundedCornerShape(14.dp)
    val itemBgColor = if (isSelectionMode && isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.20f)
    } else {
        Color.Transparent
    }

    val coverShape = RoundedCornerShape(14.dp)
    val coverBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val placeholderIcon = when {
        hasVideo -> Icons.Rounded.Movie
        hasArchive -> Icons.Rounded.FolderZip
        hasSubtasks -> Icons.Rounded.Folder
        else -> Icons.Rounded.Description
    }
    val placeholderTint = if (isPaused) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    } else {
        accentColor.copy(alpha = 0.72f)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        PosterAlignedRow(
            posterWidth = 82.dp,
            gap = 14.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(itemShape)
                .background(itemBgColor)
                .combinedClickable(
                    onClick = {
                        if (isSelectionMode) onToggleSelection() else onOpenDetail()
                    },
                    onLongClick = {
                        if (!isSelectionMode) onEnterSelectionMode() else onToggleSelection()
                    },
                ),
            poster = {
                if (coverUrl != null) {
                    PosterThumbnail(
                        coverUrl = coverUrl,
                        contentDescription = displayTitle,
                        shape = coverShape,
                        modifier = Modifier
                            .fillMaxSize()
                            .border(width = 0.5.dp, color = coverBorderColor, shape = coverShape),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(coverShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f))
                            .border(width = 0.5.dp, color = coverBorderColor, shape = coverShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = placeholderIcon,
                            contentDescription = null,
                            tint = placeholderTint,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            },
            content = {
                // Right column: upper info + lower actions
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 112.dp)
                        .padding(top = 6.dp, bottom = 6.dp, end = 12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (releaseTags.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                releaseTags.take(4).forEach { tag ->
                                    val highlight = TaskReleaseTagExtractor.isHighlightTag(tag)
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (highlight) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
                                        },
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = if (highlight) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .widthIn(max = 92.dp)
                                                .padding(horizontal = 5.dp, vertical = 1.5.dp),
                                        )
                                    }
                                }
                            }
                        } else if (secondaryRawTitle != null) {
                            Text(
                                text = secondaryRawTitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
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
                                            .height(5.dp)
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
                                            .height(5.dp)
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = auxAnnotatedText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (progressBytesText.isNotEmpty()) {
                                Text(
                                    text = progressBytesText,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Medium,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(36.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasSubtasks) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onToggleExpand),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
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
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        if (isSelectionMode) {
                            SelectionCheckBadge(isSelected = isSelected)
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (showPlayButton) {
                                    CompactTaskActionButton(
                                        onClick = { onPlayFile(null) },
                                        enabled = !isLaunchingPlay,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ) {
                                        if (isLaunchingPlay) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(15.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "播放",
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                    }
                                }

                                when (visualState) {
                                    TaskVisualState.PAUSED -> {
                                        CompactTaskActionButton(
                                            onClick = onResume,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Download,
                                                contentDescription = "继续",
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                    TaskVisualState.ERROR -> {
                                        CompactTaskActionButton(
                                            onClick = onResume,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = "重试",
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                    TaskVisualState.COMPLETED -> Unit
                                    else -> {
                                        CompactTaskActionButton(
                                            onClick = onPause,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Pause,
                                                contentDescription = "暂停",
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }

                                CompactTaskActionButton(
                                    onClick = {
                                        menuAnchor?.let { anchor ->
                                            val menuItems = buildList {
                                                add(
                                                    LiquidMenuItem(
                                                        label = "任务详情",
                                                        icon = Icons.Rounded.Info,
                                                        onClick = onOpenDetail,
                                                    ),
                                                )
                                                if (showPlayButton && onPlayExternal != null) {
                                                    add(
                                                        LiquidMenuItem(
                                                            label = "用外置播放器打开",
                                                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                                            onClick = onPlayExternal,
                                                        ),
                                                    )
                                                }
                                                if (task.files.size > 1) {
                                                    add(
                                                        LiquidMenuItem(
                                                            label = "修改下载文件",
                                                            icon = Icons.Rounded.Checklist,
                                                            onClick = onEditFiles,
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
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.onGloballyPositioned { menuAnchor = it.boundsInRoot() },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "更多操作",
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )

            AnimatedVisibility(
                visible = expanded && hasSubtasks,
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

@Composable
private fun PosterAlignedRow(
    posterWidth: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
    poster: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box { poster() }
            Box { content() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val posterWidthPx = posterWidth.roundToPx().coerceAtMost(constraints.maxWidth)
        val gapPx = gap.roundToPx()
        val contentWidthPx = (constraints.maxWidth - posterWidthPx - gapPx).coerceAtLeast(0)
        val contentPlaceable = measurables[1].measure(
            Constraints(
                minWidth = contentWidthPx,
                maxWidth = contentWidthPx,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            ),
        )
        val rowHeight = contentPlaceable.height
        val posterPlaceable = measurables[0].measure(
            Constraints.fixed(width = posterWidthPx, height = rowHeight),
        )
        layout(width = constraints.maxWidth, height = rowHeight) {
            posterPlaceable.placeRelative(0, 0)
            contentPlaceable.placeRelative(posterWidthPx + gapPx, 0)
        }
    }
}

@Composable
private fun CompactTaskActionButton(
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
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
