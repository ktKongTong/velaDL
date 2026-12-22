package com.mgp.app.ui.components

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mgp.app.data.remote.extractInfoHash
import com.mgp.app.domain.model.fileKindLabel
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.torrent.ParsedTorrentMetadata
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface MagnetSheetState {
    data object Hidden : MagnetSheetState
    data class InputMagnet(val initialText: String = "") : MagnetSheetState
    data class Loading(val magnetUri: String, val isTorrentFile: Boolean = false) : MagnetSheetState
    data class Error(val magnetUri: String, val message: String) : MagnetSheetState
    data class Ready(
        val metadata: ParsedTorrentMetadata,
        val selectedIndices: Set<Int>,
        val freeSpaceBytes: Long,
        val videoOnlyFilter: Boolean = false,
        val isSubmitting: Boolean = false,
    ) : MagnetSheetState
}

internal fun isValidHttpLink(raw: String): Boolean {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("http://", ignoreCase = true) &&
        !trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return false
    }
    return trimmed.toHttpUrlOrNull() != null
}

internal fun isValidMagnetLink(raw: String): Boolean {
    val trimmed = raw.trim()
    return trimmed.startsWith("magnet:", ignoreCase = true) && extractInfoHash(trimmed) != null
}

private fun isStillTypingSupportedPrefix(trimmed: String): Boolean =
    "magnet:".startsWith(trimmed, ignoreCase = true) ||
        "http://".startsWith(trimmed, ignoreCase = true) ||
        "https://".startsWith(trimmed, ignoreCase = true)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MagnetPickerSheet(
    state: MagnetSheetState,
    onDismiss: () -> Unit,
    onParseMagnet: (String) -> Unit,
    onPickTorrentFile: () -> Unit,
    onDirectDownloadMagnet: (String) -> Unit,
    onToggleFile: (Int) -> Unit,
    onToggleVideoOnlyFilter: () -> Unit,
    onSelectIndices: (Collection<Int>) -> Unit,
    onClearAll: () -> Unit,
    onConfirmDownload: (ParsedTorrentMetadata, List<Int>, Boolean) -> Unit,
) {
    if (state is MagnetSheetState.Hidden) return

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            when (state) {
                is MagnetSheetState.InputMagnet -> {
                    val context = LocalContext.current
                    var input by rememberSaveable(state.initialText) { mutableStateOf(state.initialText) }
                    val trimmed = input.trim()
                    val isMagnet = isValidMagnetLink(trimmed)
                    val isHttp = isValidHttpLink(trimmed)
                    val looksLikeIncompleteMagnet = trimmed.startsWith("magnet:", ignoreCase = true) &&
                        !isMagnet &&
                        trimmed.length > 18
                    val hasInvalidInput = trimmed.isNotEmpty() &&
                        !isMagnet &&
                        !isHttp &&
                        (!isStillTypingSupportedPrefix(trimmed) || looksLikeIncompleteMagnet)

                    fun submitInput() {
                        if (isHttp) onDirectDownloadMagnet(trimmed)
                        else if (isMagnet) onParseMagnet(trimmed)
                    }

                    Text(
                        text = "添加下载链接",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "支持 magnet:? 磁力链接、HTTPS/HTTP 直链，或导入本地 .torrent 文件。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("magnet:?xt=urn:btih:... 或 https://...") },
                        singleLine = false,
                        maxLines = 3,
                        isError = hasInvalidInput,
                        supportingText = if (hasInvalidInput) {
                            {
                                Text(
                                    text = if (trimmed.startsWith("magnet:", ignoreCase = true)) {
                                        "磁力链接缺少有效的 btih hash"
                                    } else {
                                        "请输入以 magnet:、http:// 或 https:// 开头的有效链接"
                                    },
                                )
                            }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitInput() }),
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            if (input.isNotEmpty()) {
                                IconButton(onClick = { input = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "清除")
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                        if (clip.isNotBlank()) input = clip
                                    },
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "粘贴剪贴板")
                                }
                            }
                        },
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onPickTorrentFile,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导入种子", maxLines = 1, softWrap = false)
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(onClick = onDismiss) {
                            Text("取消", maxLines = 1, softWrap = false)
                        }
                        Button(
                            onClick = ::submitInput,
                            enabled = isMagnet || isHttp,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        ) {
                            Text(if (isHttp) "下载" else "解析", maxLines = 1, softWrap = false)
                        }
                    }
                }

                is MagnetSheetState.Loading -> {
                    Text(
                        text = if (state.isTorrentFile) "正在解析种子文件" else "正在解析磁力元数据",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                        Text(
                            text = if (state.isTorrentFile) {
                                "正在读取并校验种子文件列表..."
                            } else {
                                "正在从 DHT 与 Tracker 拉取文件列表..."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text("取消", maxLines = 1, softWrap = false)
                        }
                        if (!state.isTorrentFile && state.magnetUri.isNotBlank()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = { onDirectDownloadMagnet(state.magnetUri) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text("后台下载", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                is MagnetSheetState.Error -> {
                    Text(
                        text = "解析未完成",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text("关闭", maxLines = 1, softWrap = false)
                        }
                        if (state.magnetUri.isNotBlank()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = { onParseMagnet(state.magnetUri) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Text("重试", maxLines = 1, softWrap = false)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { onDirectDownloadMagnet(state.magnetUri) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text("后台下载", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                is MagnetSheetState.Ready -> {
                    val displayedFiles = if (state.videoOnlyFilter) {
                        state.metadata.files.filter { it.isVideo }
                    } else {
                        state.metadata.files
                    }
                    val selectedBytes = state.metadata.files
                        .filter { it.index in state.selectedIndices }
                        .sumOf { it.sizeBytes }
                    val allDisplayedSelected = displayedFiles.isNotEmpty() &&
                        displayedFiles.all { it.index in state.selectedIndices }

                    Text(
                        text = "解析种子内容",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.metadata.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${state.metadata.files.size} 个文件 · 共 ${formatBytes(state.metadata.totalBytes)} · 已选 ${state.selectedIndices.size} 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = state.videoOnlyFilter,
                            onClick = onToggleVideoOnlyFilter,
                            shape = CircleShape,
                            label = { Text("仅看视频", maxLines = 1, softWrap = false) },
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = { onSelectIndices(displayedFiles.map { it.index }) },
                            enabled = displayedFiles.isNotEmpty() && !allDisplayedSelected,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("全选", maxLines = 1, softWrap = false)
                        }
                        TextButton(
                            onClick = onClearAll,
                            enabled = state.selectedIndices.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("清空", maxLines = 1, softWrap = false)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    if (displayedFiles.isEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "当前筛选下没有视频文件",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = onToggleVideoOnlyFilter) {
                                    Text("显示全部", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            items(displayedFiles, key = { it.index }) { file ->
                                val checked = file.index in state.selectedIndices
                                val kind = fileKindLabel(file.path)
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleFile(file.index) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { onToggleFile(file.index) },
                                        )
                                        Icon(
                                            imageVector = when (kind) {
                                                "视频" -> Icons.Rounded.Movie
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
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = file.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${formatBytes(file.sizeBytes)} · $kind",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "保存至 Download/mgp/",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "可用 ${formatBytes(state.freeSpaceBytes)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text("取消", maxLines = 1, softWrap = false)
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = {
                                onConfirmDownload(
                                    state.metadata,
                                    state.selectedIndices.sorted(),
                                    true,
                                )
                            },
                            enabled = state.selectedIndices.isNotEmpty() && !state.isSubmitting,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("边下边播", maxLines = 1, softWrap = false)
                        }
                        Button(
                            onClick = {
                                onConfirmDownload(
                                    state.metadata,
                                    state.selectedIndices.sorted(),
                                    false,
                                )
                            },
                            enabled = state.selectedIndices.isNotEmpty() && !state.isSubmitting,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "下载 ${formatBytes(selectedBytes)}",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                MagnetSheetState.Hidden -> Unit
            }
        }
    }
}
