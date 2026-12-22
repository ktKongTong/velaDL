package com.mgp.app.ui.screens.settings

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.domain.model.parseTrackerLines
import com.mgp.app.engine.BuiltinEngineDescriptors
import com.mgp.app.engine.EngineCapability
import com.mgp.app.ui.screens.ADDABLE_SOURCE_TYPES
import com.mgp.app.ui.screens.MIRROR_PRESETS
import com.mgp.app.ui.screens.SourceProbeState
import com.mgp.app.ui.screens.TRACKER_LIST_PRESETS
import com.mgp.app.ui.screens.isValidHttpUrl
import com.mgp.app.ui.theme.MgpDarkMode
import com.mgp.app.ui.theme.MgpThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditSourceDialog(
    source: SearchSource,
    defaultSource: SearchSource?,
    onProbeMirror: suspend (SearchSource) -> SourceProbeState,
    onSave: (name: String, baseUrl: String, apiKey: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val presets = MIRROR_PRESETS[source.id].orEmpty()
    var nameInput by remember(source.id) { mutableStateOf(source.name) }
    var urlInput by remember(source.id) { mutableStateOf(source.baseUrl) }
    var keyInput by remember(source.id) { mutableStateOf(source.apiKey) }
    var localProbe by remember(source.id) { mutableStateOf<SourceProbeState?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val urlValid = isValidHttpUrl(urlInput)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置 ${source.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (defaultSource == null) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        localProbe = null
                    },
                    label = { Text("Base URL / 镜像地址") },
                    singleLine = true,
                    isError = urlInput.isNotBlank() && !urlValid,
                    supportingText = if (urlInput.isNotBlank() && !urlValid) {
                        { Text("请输入以 http:// 或 https:// 开头的地址") }
                    } else {
                        null
                    },
                    trailingIcon = if (urlInput.isNotEmpty()) {
                        {
                            IconButton(onClick = {
                                urlInput = ""
                                localProbe = null
                            }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除")
                            }
                        }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (source.type == SearchSourceType.TORZNAB_RSS) ImeAction.Next else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (urlValid) {
                                onSave(nameInput, urlInput, keyInput)
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (presets.size > 1) {
                    Text(
                        text = "快捷镜像预设",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.forEach { (label, presetUrl) ->
                            FilterChip(
                                selected = urlInput.trim().equals(presetUrl, ignoreCase = true),
                                onClick = {
                                    urlInput = presetUrl
                                    localProbe = null
                                },
                                shape = CircleShape,
                                label = { Text(label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                if (source.type == SearchSourceType.TORZNAB_RSS) {
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("API Key（可选）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (urlValid) {
                                    onSave(nameInput, urlInput, keyInput)
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            coroutineScope.launch(Dispatchers.IO) {
                                localProbe = SourceProbeState.Probing
                                localProbe = onProbeMirror(
                                    source.copy(
                                        baseUrl = urlInput.trim(),
                                        apiKey = keyInput.trim(),
                                    ),
                                )
                            }
                        },
                        enabled = urlValid && localProbe !is SourceProbeState.Probing,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        if (localProbe is SourceProbeState.Probing) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("测试地址", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                    if (defaultSource != null && urlInput.trim() != defaultSource.baseUrl) {
                        TextButton(
                            onClick = {
                                urlInput = defaultSource.baseUrl
                                localProbe = null
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("恢复默认", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
                when (val result = localProbe) {
                    is SourceProbeState.Ok -> Text(
                        text = "连接正常 · ${result.latencyMs}ms · 返回 ${result.hitCount} 条结果",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    is SourceProbeState.Failed -> Text(
                        text = "连接异常：${result.message}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> Unit
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(nameInput, urlInput, keyInput) },
                enabled = urlValid,
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun ResetSourcesDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("恢复默认搜索源") },
        text = { Text("将重置内置搜索源的默认镜像与开关状态，并移除自定义源，确认继续？") },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("恢复", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddSourceDialog(
    onAdd: (name: String, type: SearchSourceType, baseUrl: String, apiKey: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var keyInput by remember { mutableStateOf("") }
    var selectedOption by remember { mutableStateOf(ADDABLE_SOURCE_TYPES.first()) }
    val urlValid = isValidHttpUrl(urlInput)
    val canSubmit = nameInput.isNotBlank() && urlValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加自定义源 / 镜像") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ADDABLE_SOURCE_TYPES.forEach { option ->
                        FilterChip(
                            selected = selectedOption.type == option.type,
                            onClick = { selectedOption = option },
                            shape = CircleShape,
                            label = { Text(option.label, maxLines = 1, softWrap = false) },
                        )
                    }
                }
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("名称（如 Jackett / Nyaa 镜像）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("接口或镜像地址") },
                    placeholder = { Text(selectedOption.urlHint) },
                    singleLine = true,
                    isError = urlInput.isNotBlank() && !urlValid,
                    supportingText = if (urlInput.isNotBlank() && !urlValid) {
                        { Text("请输入以 http:// 或 https:// 开头的地址") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (selectedOption.type == SearchSourceType.TORZNAB_RSS) ImeAction.Next else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (canSubmit) {
                                onAdd(nameInput, selectedOption.type, urlInput, keyInput)
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                AnimatedVisibility(
                    visible = selectedOption.type == SearchSourceType.TORZNAB_RSS,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("API Key（可选）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (canSubmit) {
                                    onAdd(nameInput, selectedOption.type, urlInput, keyInput)
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(nameInput, selectedOption.type, urlInput, keyInput) },
                enabled = canSubmit,
            ) {
                Text("添加", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun DhtBootstrapDialog(
    initialNodes: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var nodesInput by remember(initialNodes) { mutableStateOf(initialNodes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置 DHT 引导节点") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = nodesInput,
                    onValueChange = { nodesInput = it },
                    label = { Text("引导节点（逗号或换行分隔 host:port）") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (nodesInput.trim() != AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES) {
                    TextButton(
                        onClick = { nodesInput = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) {
                        Text("恢复默认节点", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(nodesInput) },
                enabled = nodesInput.isNotBlank(),
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackerListDialog(
    initialUrl: String,
    syncedTrackerCount: Int,
    onSaveAndSync: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    val urlValid = isValidHttpUrl(urlInput)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置 Tracker List 订阅") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Tracker List URL") },
                    placeholder = { Text("https://cf.trackerslist.com/best.txt") },
                    singleLine = true,
                    isError = urlInput.isNotBlank() && !urlValid,
                    supportingText = if (urlInput.isNotBlank() && !urlValid) {
                        { Text("请输入以 http:// 或 https:// 开头的列表地址") }
                    } else {
                        null
                    },
                    trailingIcon = if (urlInput.isNotEmpty()) {
                        {
                            IconButton(onClick = { urlInput = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除")
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "快捷订阅预设",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TRACKER_LIST_PRESETS.forEach { (label, presetUrl) ->
                        FilterChip(
                            selected = urlInput.trim().equals(presetUrl, ignoreCase = true),
                            onClick = { urlInput = presetUrl },
                            shape = CircleShape,
                            label = { Text(label, maxLines = 1, softWrap = false) },
                        )
                    }
                }
                if (syncedTrackerCount > 0 || initialUrl.isNotBlank()) {
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) {
                        Text(
                            text = "清空已同步订阅 ($syncedTrackerCount)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSaveAndSync(urlInput) },
                enabled = urlValid,
            ) {
                Text("保存并同步", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun AddManualTrackerDialog(
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var rawInput by remember { mutableStateOf("") }
    val parsed = remember(rawInput) { parseTrackerLines(rawInput) }
    val invalidLineExists = rawInput.isNotBlank() && parsed.isEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动添加 Tracker") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = { rawInput = it },
                    label = { Text("Tracker 地址（每行一条）") },
                    placeholder = { Text("udp://tracker.opentrackr.org:1337/announce\nhttps://...") },
                    minLines = 3,
                    maxLines = 6,
                    isError = invalidLineExists,
                    supportingText = {
                        Text(
                            text = when {
                                invalidLineExists -> "请填写有效的 udp://、http(s):// 或 ws(s):// 地址"
                                parsed.isNotEmpty() -> "已识别 ${parsed.size} 条有效 Tracker"
                                else -> "支持 udp://、http://、https://、ws://、wss://"
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(rawInput) },
                enabled = parsed.isNotEmpty(),
            ) {
                Text("添加", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun BatchEditTrackersDialog(
    customTrackers: List<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var rawInput by remember(customTrackers) {
        mutableStateOf(customTrackers.joinToString("\n"))
    }
    val parsed = remember(rawInput) { parseTrackerLines(rawInput) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量编辑手动 Tracker") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = { rawInput = it },
                    label = { Text("每行一条（清空即删除全部手动项）") },
                    minLines = 5,
                    maxLines = 10,
                    supportingText = {
                        Text("当前识别 ${parsed.size} 条有效 Tracker")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(rawInput) }) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaxConnectionsDialog(
    initialConnections: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember(initialConnections) { mutableStateOf(initialConnections.toString()) }
    val parsed = input.trim().toIntOrNull()
    val isValid = parsed != null && parsed in 50..2000
    val presets = listOf(200, 350, 500, 800, 1200)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("全局最大连接数") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { ch -> input = ch.filter { it.isDigit() } },
                    label = { Text("Peer 连接数上限 (50 - 2000)") },
                    singleLine = true,
                    isError = input.isNotBlank() && !isValid,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = parsed == preset,
                            onClick = { input = preset.toString() },
                            shape = CircleShape,
                            label = {
                                Text(
                                    text = if (preset == AppSettings.DEFAULT_MAX_CONNECTIONS) "$preset (推荐)" else "$preset",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { parsed?.let(onSave) },
                enabled = isValid,
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeedLimitsDialog(
    initialDownloadKbps: Int,
    initialUploadKbps: Int,
    onSave: (downloadKbps: Int, uploadKbps: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var dlInput by remember(initialDownloadKbps) { mutableStateOf(initialDownloadKbps.toString()) }
    var ulInput by remember(initialUploadKbps) { mutableStateOf(initialUploadKbps.toString()) }
    val dlKbps = dlInput.trim().toIntOrNull()
    val ulKbps = ulInput.trim().toIntOrNull()
    val valid = dlKbps != null && dlKbps >= 0 && ulKbps != null && ulKbps >= 0
    val dlPresets = listOf(0 to "不限速", 2048 to "2 MB/s", 5120 to "5 MB/s", 10240 to "10 MB/s")
    val ulPresets = listOf(0 to "不限速", 256 to "256 KB/s", 512 to "512 KB/s", 2048 to "2 MB/s")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("速率限制 (KB/s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("下载限速（0 表示不限速）", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = dlInput,
                    onValueChange = { s -> dlInput = s.filter { it.isDigit() } },
                    label = { Text("下载上限 (KB/s)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    dlPresets.forEach { (kbps, label) ->
                        FilterChip(
                            selected = dlKbps == kbps,
                            onClick = { dlInput = kbps.toString() },
                            shape = CircleShape,
                            label = { Text(label, maxLines = 1, softWrap = false) },
                        )
                    }
                }

                SettingsDivider()

                Text("上传限速（0 表示不限速）", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = ulInput,
                    onValueChange = { s -> ulInput = s.filter { it.isDigit() } },
                    label = { Text("上传上限 (KB/s)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ulPresets.forEach { (kbps, label) ->
                        FilterChip(
                            selected = ulKbps == kbps,
                            onClick = { ulInput = kbps.toString() },
                            shape = CircleShape,
                            label = { Text(label, maxLines = 1, softWrap = false) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (dlKbps != null && ulKbps != null) {
                        onSave(dlKbps, ulKbps)
                    }
                },
                enabled = valid,
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun StorageLocationDialog(
    currentMode: DownloadStorageMode,
    hasAllFilesAccess: Boolean,
    onSelect: (DownloadStorageMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存位置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DownloadStorageMode.entries.forEach { mode ->
                    val selected = currentMode == mode
                    val title = storageModeShortLabel(mode)
                    val subtitle = when (mode) {
                        DownloadStorageMode.PRIVATE -> "无需权限，读写更快"
                        DownloadStorageMode.PUBLIC_DOWNLOAD -> if (hasAllFilesAccess) {
                            "可在文件管理器查看"
                        } else {
                            "选择后需要授予文件访问权限"
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(mode) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(text = title, style = MaterialTheme.typography.titleSmall)
                                if (mode == DownloadStorageMode.PRIVATE) {
                                    SettingsStatusPill(
                                        text = "推荐",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", maxLines = 1, softWrap = false)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaxConcurrentDialog(
    initialCount: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember(initialCount) { mutableStateOf(initialCount.toString()) }
    val parsed = input.trim().toIntOrNull()
    val min = AppSettings.MIN_CONCURRENT_DOWNLOADS
    val max = AppSettings.MAX_CONCURRENT_DOWNLOADS
    val isValid = parsed != null && parsed in min..max
    val presets = listOf(1, 2, 3, 5, 8)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同时下载数") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { s -> input = s.filter { it.isDigit() } },
                    label = { Text("任务上限（$min - $max）") },
                    singleLine = true,
                    isError = input.isNotBlank() && !isValid,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = parsed == preset,
                            onClick = { input = preset.toString() },
                            shape = CircleShape,
                            label = {
                                Text(
                                    text = "$preset",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { parsed?.let(onSave) },
                enabled = isValid,
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun DarkModeDialog(
    selectedMode: MgpDarkMode,
    onSelect: (MgpDarkMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("深色模式") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MgpDarkMode.entries.forEach { mode ->
                    val selected = selectedMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(mode) },
                        )
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun ThemePresetDialog(
    selectedPreset: MgpThemePreset,
    onSelect: (MgpThemePreset) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("主题配色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MgpThemePreset.entries.forEach { preset ->
                    val selected = selectedPreset == preset
                    val swatchColor = if (preset == MgpThemePreset.DYNAMIC) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        preset.swatchColor
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(preset) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(preset) },
                        )
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                        )
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun TorrentEngineDialog(
    currentEngine: TorrentEngineType,
    onSelect: (TorrentEngineType) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载引擎") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "切换会重启引擎，进行中任务将重新连接。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TorrentEngineType.entries.forEach { engine ->
                    val descriptor = BuiltinEngineDescriptors.descriptorFor(engine)
                    val selected = currentEngine == engine
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(engine) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(engine) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(text = descriptor.displayName, style = MaterialTheme.typography.titleSmall)
                                descriptor.badge?.let { badge ->
                                    SettingsStatusPill(
                                        text = badge,
                                        containerColor = if (descriptor.isExperimental) {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        },
                                        contentColor = if (descriptor.isExperimental) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        },
                                    )
                                }
                            }
                            Text(
                                text = descriptor.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun StreamingStrategyDialog(
    currentStrategy: StreamingStrategy,
    activeEngine: TorrentEngineType,
    onSelect: (StreamingStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("流媒体读取策略") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!BuiltinEngineDescriptors.isCapabilitySupported(activeEngine, EngineCapability.STREAMING_STRATEGY)) {
                    Text(
                        text = "当前引擎暂不支持。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StreamingStrategy.entries.forEach { strategy ->
                    val selected = currentStrategy == strategy
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(strategy) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(strategy) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = streamingStrategyShortLabel(strategy),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = streamingStrategyShortDesc(strategy),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
internal fun CloudSeedDialog(
    initialUrl: String,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var baseInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    val trimmed = baseInput.trim()
    val valid = trimmed.isEmpty() || isValidHttpUrl(trimmed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("云端加速根地址") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "自建 NAS / AList 等 HTTP 镜像根地址（可选）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = baseInput,
                    onValueChange = { baseInput = it },
                    label = { Text("根地址（http:// 或 https://）") },
                    placeholder = { Text("https://nas.example.com/bt/") },
                    singleLine = true,
                    isError = !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(trimmed) },
                enabled = valid,
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (initialUrl.isNotBlank()) {
                    TextButton(onClick = onClear) {
                        Text("清空", maxLines = 1, softWrap = false)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            }
        },
    )
}
