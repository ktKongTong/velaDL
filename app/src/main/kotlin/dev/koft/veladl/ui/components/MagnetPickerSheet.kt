package dev.koft.veladl.ui.components

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.koft.veladl.domain.model.extractInfoHash
import dev.koft.veladl.domain.model.fileKindLabel
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.domain.model.ParsedTorrentMetadata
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

private val LinkInputTextStyle = TextStyle(fontSize = 18.sp, lineHeight = 26.sp)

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

    val context = LocalContext.current
    val initialText = (state as? MagnetSheetState.InputMagnet)?.initialText.orEmpty()
    var input by rememberSaveable(initialText) { mutableStateOf(initialText) }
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

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        if (clip.isNotBlank()) input = clip
    }

    val sheetTitle = when (state) {
        MagnetSheetState.Hidden -> ""
        is MagnetSheetState.InputMagnet -> "添加下载"
        is MagnetSheetState.Loading -> if (state.isTorrentFile) "解析种子文件" else "解析磁力链接"
        is MagnetSheetState.Error -> "解析未完成"
        is MagnetSheetState.Ready -> "选择下载文件"
    }

    val sheetActions: List<AppSheetAction> = when (state) {
        is MagnetSheetState.InputMagnet -> listOf(
            AppSheetAction(
                icon = Icons.Rounded.Download,
                description = "下载",
                label = "下载",
                enabled = isMagnet || isHttp,
                highlighted = isMagnet || isHttp,
                onClick = ::submitInput,
            ),
        )
        is MagnetSheetState.Loading -> {
            if (!state.isTorrentFile && state.magnetUri.isNotBlank()) {
                listOf(
                    AppSheetAction(
                        icon = Icons.Rounded.Download,
                        description = "后台下载",
                        onClick = { onDirectDownloadMagnet(state.magnetUri) },
                    ),
                )
            } else {
                emptyList()
            }
        }
        is MagnetSheetState.Error -> {
            if (state.magnetUri.isNotBlank()) {
                listOf(
                    AppSheetAction(
                        icon = Icons.Rounded.Refresh,
                        description = "重试",
                        onClick = { onParseMagnet(state.magnetUri) },
                    ),
                    AppSheetAction(
                        icon = Icons.Rounded.Download,
                        description = "后台下载",
                        onClick = { onDirectDownloadMagnet(state.magnetUri) },
                    ),
                )
            } else {
                emptyList()
            }
        }
        is MagnetSheetState.Ready -> {
            val canSubmit = state.selectedIndices.isNotEmpty() && !state.isSubmitting
            listOf(
                AppSheetAction(
                    icon = Icons.Rounded.PlayArrow,
                    description = "边下边播",
                    enabled = canSubmit,
                    onClick = {
                        onConfirmDownload(state.metadata, state.selectedIndices.sorted(), true)
                    },
                ),
                AppSheetAction(
                    icon = Icons.Rounded.Download,
                    description = "下载",
                    enabled = canSubmit,
                    isLoading = state.isSubmitting,
                    highlighted = canSubmit,
                    onClick = {
                        onConfirmDownload(state.metadata, state.selectedIndices.sorted(), false)
                    },
                ),
            )
        }
        MagnetSheetState.Hidden -> emptyList()
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = sheetTitle,
        actions = sheetActions,
        pageKey = when (state) {
            is MagnetSheetState.InputMagnet -> "input"
            is MagnetSheetState.Loading -> "loading"
            is MagnetSheetState.Error -> "error"
            is MagnetSheetState.Ready -> "ready"
            MagnetSheetState.Hidden -> "hidden"
        },
        contentScrollable = state !is MagnetSheetState.Ready,
    ) {
        when (state) {
            is MagnetSheetState.InputMagnet -> {
                LinkInputCard(
                    input = input,
                    onInputChange = { input = it },
                    isError = hasInvalidInput,
                    onPickTorrentFile = onPickTorrentFile,
                    onClear = { input = "" },
                    onPaste = ::pasteFromClipboard,
                    footerText = if (trimmed.startsWith("magnet:", ignoreCase = true)) {
                        "磁力链接缺少有效的 btih hash"
                    } else {
                        "请输入有效的 magnet:、http:// 或 https:// 链接"
                    },
                )
            }

            is MagnetSheetState.Loading -> {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = PrismSpacing.pageMargin)) {
                    PrismGroup {
                        actionRow(
                            title = if (state.isTorrentFile) {
                                "正在读取并校验种子文件列表..."
                            } else {
                                "正在从 DHT 与 Tracker 拉取文件列表..."
                            },
                            subtitle = state.magnetUri.takeIf { it.isNotBlank() },
                            leading = {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.5.dp,
                                )
                            },
                            showChevron = false,
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            is MagnetSheetState.Error -> {
                val errorColor = MaterialTheme.colorScheme.error
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = PrismSpacing.pageMargin)) {
                    PrismGroup {
                        actionRow(
                            title = state.message,
                            subtitle = state.magnetUri.takeIf { it.isNotBlank() },
                            valueColor = errorColor,
                            showChevron = false,
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            is MagnetSheetState.Ready -> {
                ReadyFilePickerContent(
                    state = state,
                    onToggleFile = onToggleFile,
                    onToggleVideoOnlyFilter = onToggleVideoOnlyFilter,
                    onSelectIndices = onSelectIndices,
                    onClearAll = onClearAll,
                )
            }

            MagnetSheetState.Hidden -> Unit
        }
    }
}

@Composable
private fun LinkInputCard(
    input: String,
    onInputChange: (String) -> Unit,
    isError: Boolean,
    onPickTorrentFile: () -> Unit,
    onClear: () -> Unit,
    onPaste: () -> Unit,
    footerText: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PrismSpacing.pageMargin),
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 132.dp),
            placeholder = {
                Text(
                    text = "粘贴 magnet:?xt=urn:btih:... 或 https:// 链接",
                    style = LinkInputTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            },
            textStyle = LinkInputTextStyle,
            singleLine = false,
            minLines = 5,
            maxLines = 8,
            isError = isError,
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.None,
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                unfocusedContainerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                cursorColor = MaterialTheme.colorScheme.primary,
            ),
        )
        if (isError) {
            Text(
                text = footerText,
                style = PrismText.footnote,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = PrismSpacing.footerTopGap, start = 4.dp, end = 4.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onPickTorrentFile,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(
                    Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("导入种子", style = MaterialTheme.typography.labelLarge)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (input.isNotEmpty()) {
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("清空", style = MaterialTheme.typography.labelLarge)
                    }
                }
                TextButton(
                    onClick = onPaste,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("粘贴", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun ReadyFilePickerContent(
    state: MagnetSheetState.Ready,
    onToggleFile: (Int) -> Unit,
    onToggleVideoOnlyFilter: () -> Unit,
    onSelectIndices: (Collection<Int>) -> Unit,
    onClearAll: () -> Unit,
) {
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

    Column(modifier = Modifier.fillMaxWidth()) {
        val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
        PrismSection(
            title = "资源信息",
            isFirst = true,
            footer = "${state.metadata.files.size} 个文件 · 总大小 ${formatBytes(state.metadata.totalBytes)}",
        ) {
            actionRow(
                title = state.metadata.title,
                showChevron = false,
            )
            actionRow(
                title = "保存位置",
                value = "Download/velaDL/",
                valueColor = onSurfaceVariantColor,
                showChevron = false,
            )
            actionRow(
                title = "可用空间",
                value = formatBytes(state.freeSpaceBytes),
                valueColor = onSurfaceVariantColor,
                showChevron = false,
            )
        }

        PrismSection(
            title = "文件列表",
            headerTrailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { onSelectIndices(displayedFiles.map { it.index }) },
                        enabled = displayedFiles.isNotEmpty() && !allDisplayedSelected,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("全选", style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(
                        onClick = onClearAll,
                        enabled = state.selectedIndices.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("清空", style = MaterialTheme.typography.labelLarge)
                    }
                }
            },
        ) {
            switchRow(
                title = "仅看可播放视频",
                checked = state.videoOnlyFilter,
                onCheckedChange = { onToggleVideoOnlyFilter() },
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
                        .heightIn(max = 280.dp)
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
                        val checked = file.index in state.selectedIndices
                        val kind = fileKindLabel(file.path)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleFile(file.index) }
                                .padding(
                                    horizontal = PrismSpacing.rowHorizontalPadding,
                                    vertical = PrismSpacing.rowTwoLineVPadding,
                                )
                                .heightIn(min = PrismSpacing.rowMinHeight),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleFile(file.index) },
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
                                    text = "${formatBytes(file.sizeBytes)} · $kind",
                                    style = PrismText.footnote,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "已选 ${state.selectedIndices.size} 个文件 · 共 ${formatBytes(selectedBytes)}",
                style = PrismText.subheadline,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
