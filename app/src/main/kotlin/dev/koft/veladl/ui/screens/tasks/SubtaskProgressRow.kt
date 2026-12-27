package dev.koft.veladl.ui.screens.tasks

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.domain.model.TorrentFileEntry
import dev.koft.veladl.domain.model.fileKindLabel
import dev.koft.veladl.domain.model.formatBytes

@Composable
internal fun SubtaskProgressRow(
    file: TorrentFileEntry,
    isParentPaused: Boolean,
    isParentError: Boolean,
    isParentCompleted: Boolean,
    isLaunchingPlay: Boolean,
    onPlay: () -> Unit,
) {
    val isFileDone = isParentCompleted || (file.sizeBytes > 0L && file.downloadedBytes >= file.sizeBytes)
    val animatedFileProgress by animateFloatAsState(
        targetValue = if (isFileDone) 1f else file.progress,
        label = "subtask_progress_${file.index}",
    )

    val kind = remember(file.path) { fileKindLabel(file.path) }
    val leadingIcon = when {
        file.isVideo -> Icons.Rounded.Movie
        kind == "压缩包" -> Icons.Rounded.FolderZip
        kind == "字幕" -> Icons.Rounded.Subtitles
        else -> Icons.Rounded.Description
    }

    val statusText: String
    val statusColor: Color
    when {
        isFileDone -> {
            statusText = "已完成"
            statusColor = MaterialTheme.colorScheme.secondary
        }
        isParentError -> {
            statusText = "失败"
            statusColor = MaterialTheme.colorScheme.error
        }
        isParentPaused -> {
            statusText = "已暂停"
            statusColor = MaterialTheme.colorScheme.onSurfaceVariant
        }
        file.downloadedBytes > 0L -> {
            statusText = "下载中"
            statusColor = MaterialTheme.colorScheme.primary
        }
        else -> {
            statusText = "等待中"
            statusColor = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    val canTapToPlay = file.isVideo && !isParentPaused && !isLaunchingPlay
    val innerShape = RoundedCornerShape(12.dp)

    Surface(
        shape = innerShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.60f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(innerShape)
            .then(if (canTapToPlay) Modifier.clickable(onClick = onPlay) else Modifier),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                when {
                    isLaunchingPlay -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    file.isVideo && !isParentPaused -> {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "播放",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    !file.isVideo -> {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = kind,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            if (!isFileDone) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LinearProgressIndicator(
                        progress = { animatedFileProgress },
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(CircleShape),
                        color = when {
                            isParentError -> MaterialTheme.colorScheme.error
                            isParentPaused -> MaterialTheme.colorScheme.outline
                            else -> MaterialTheme.colorScheme.primary
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = formatProgressPercent(file.progress),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = statusColor,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.widthIn(min = 38.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = buildString {
                    append(statusText)
                    append(" · ")
                    if (isFileDone && file.sizeBytes > 0L) {
                        append(formatBytes(file.sizeBytes))
                    } else if (file.sizeBytes > 0L) {
                        append("${formatBytes(file.downloadedBytes)} / ${formatBytes(file.sizeBytes)}")
                    } else {
                        append(formatBytes(file.downloadedBytes))
                    }
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
