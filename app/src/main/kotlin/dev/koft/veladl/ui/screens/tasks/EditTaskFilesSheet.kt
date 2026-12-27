package dev.koft.veladl.ui.screens.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.fileKindLabel
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.AppSheetVariant
import dev.koft.veladl.ui.components.PrismCorner
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismSurfaceLevel
import dev.koft.veladl.ui.components.PrismText
import dev.koft.veladl.ui.components.prismSurfaceColor

@Composable
internal fun EditTaskFilesSheet(
    task: DownloadTask,
    onDismiss: () -> Unit,
    onSave: (List<Int>) -> Unit,
) {
    val initialSelection = remember(task.infoHash) {
        task.files.filter { it.selected }.map { it.index }.toSet()
            .ifEmpty { task.selectedFileIndices.toSet() }
    }
    var selectedIndices by remember(task.infoHash) { mutableStateOf(initialSelection) }
    var videoOnlyFilter by remember(task.infoHash) { mutableStateOf(false) }

    val hasChanges = selectedIndices.isNotEmpty() && selectedIndices != initialSelection
    val displayedFiles = remember(task.files, videoOnlyFilter) {
        if (videoOnlyFilter) task.files.filter { it.isVideo } else task.files
    }
    val selectedBytes = remember(task.files, selectedIndices) {
        task.files.filter { it.index in selectedIndices }.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }
    val allDisplayedSelected = displayedFiles.isNotEmpty() &&
        displayedFiles.all { it.index in selectedIndices }
    val deselectingDownloaded = remember(task.files, initialSelection, selectedIndices) {
        task.files.any {
            it.index in initialSelection && it.index !in selectedIndices && it.downloadedBytes > 0L
        }
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        variant = AppSheetVariant.Form,
        title = "修改下载文件",
        pageKey = "edit_files_${task.infoHash}",
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                enabled = hasChanges,
                highlighted = hasChanges,
                onClick = { onSave(selectedIndices.sorted()) },
            ),
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            PrismSection(
                title = "文件列表",
                isFirst = true,
                headerTrailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                selectedIndices = selectedIndices + displayedFiles.map { it.index }
                            },
                            enabled = displayedFiles.isNotEmpty() && !allDisplayedSelected,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("全选", style = MaterialTheme.typography.labelLarge)
                        }
                        TextButton(
                            onClick = { selectedIndices = emptySet() },
                            enabled = selectedIndices.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("清空", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                },
            ) {
                switchRow(
                    title = "仅看可播放视频",
                    checked = videoOnlyFilter,
                    onCheckedChange = { videoOnlyFilter = it },
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PrismSpacing.pageMargin),
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                val cardColor = prismSurfaceColor(PrismSurfaceLevel.card)
                val onSurface = MaterialTheme.colorScheme.onSurface
                val separatorColor = onSurface.copy(alpha = 0.1f)
                if (displayedFiles.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(PrismCorner.listGroup))
                            .background(cardColor)
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "当前筛选下没有视频文件",
                            style = PrismText.body,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .clip(RoundedCornerShape(PrismCorner.listGroup))
                            .background(cardColor),
                    ) {
                        items(displayedFiles.size, key = { idx -> displayedFiles[idx].index }) { pos ->
                            val file = displayedFiles[pos]
                            if (pos > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 56.dp, end = PrismSpacing.rowHorizontalPadding)
                                        .height(0.5.dp)
                                        .background(separatorColor),
                                )
                            }
                            val checked = file.index in selectedIndices
                            val kind = fileKindLabel(file.path)
                            val isDone = file.sizeBytes > 0L && file.downloadedBytes >= file.sizeBytes
                            val subtitle = when {
                                isDone -> "${formatBytes(file.sizeBytes)} · $kind · 已完成"
                                file.downloadedBytes > 0L ->
                                    "${formatBytes(file.downloadedBytes)} / ${formatBytes(file.sizeBytes)} · $kind"
                                else -> "${formatBytes(file.sizeBytes)} · $kind"
                            }
                            val toggle = {
                                selectedIndices = if (checked) {
                                    selectedIndices - file.index
                                } else {
                                    selectedIndices + file.index
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { toggle() }
                                    .padding(
                                        horizontal = PrismSpacing.rowHorizontalPadding,
                                        vertical = PrismSpacing.rowTwoLineVPadding,
                                    )
                                    .heightIn(min = PrismSpacing.rowMinHeight),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { toggle() },
                                    modifier = Modifier.size(24.dp),
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = MaterialTheme.colorScheme.primary,
                                        uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Icon(
                                    imageVector = when (kind) {
                                        "视频" -> Icons.Rounded.Movie
                                        "压缩包" -> Icons.Rounded.FolderZip
                                        "字幕" -> Icons.Rounded.Subtitles
                                        else -> Icons.Rounded.Description
                                    },
                                    contentDescription = null,
                                    tint = if (file.isVideo) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.name,
                                        style = PrismText.body,
                                        color = onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitle,
                                        style = PrismText.footnote,
                                        color = if (isDone) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "已选 ${selectedIndices.size}/${task.files.size} 个文件 · 共 ${formatBytes(selectedBytes)}",
                    style = PrismText.subheadline,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (deselectingDownloaded) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "取消勾选不会删除已下载的本地文件",
                        style = PrismText.footnote,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
