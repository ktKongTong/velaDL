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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.domain.model.parseTrackerLines
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.engine.BuiltinEngineDescriptors
import com.mgp.app.engine.EngineCapability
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
    manifest: PluginManifest,
    onProbeMirror: suspend (SearchSource) -> SourceProbeState,
    onSave: (name: String, config: Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultConfig = remember(manifest.id) { manifest.defaultConfig() }
    var nameInput by remember(source.id) { mutableStateOf(source.name) }
    var fieldValues by remember(source.id) {
        mutableStateOf(
            LinkedHashMap<String, String>().apply {
                putAll(defaultConfig)
                putAll(source.config)
            }.toMap(),
        )
    }
    var localProbe by remember(source.id) { mutableStateOf<SourceProbeState?>(null) }
    val coroutineScope = rememberCoroutineScope()

    val isValid = manifest.configSchema.all { field ->
        val value = fieldValues[field.key].orEmpty().trim()
        when {
            field.required && value.isEmpty() -> false
            field.type == "url" && value.isNotEmpty() -> isValidHttpUrl(value)
            else -> true
        }
    }
    val hasChangesFromDefault = manifest.configSchema.any { field ->
        fieldValues[field.key].orEmpty().trim() != defaultConfig[field.key].orEmpty().trim()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置 ${manifest.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                manifest.configSchema.forEachIndexed { idx, field ->
                    val currentVal = fieldValues[field.key].orEmpty()
                    val isUrl = field.type == "url"
                    val isSecret = field.type == "secret"
                    val isLast = idx == manifest.configSchema.lastIndex
                    val hasUrlError = isUrl && currentVal.isNotBlank() && !isValidHttpUrl(currentVal)

                    OutlinedTextField(
                        value = currentVal,
                        onValueChange = { next ->
                            fieldValues = fieldValues + (field.key to next)
                            localProbe = null
                        },
                        label = { Text(field.label) },
                        placeholder = if (field.placeholder.isNotBlank()) {
                            { Text(field.placeholder) }
                        } else {
                            null
                        },
                        singleLine = true,
                        isError = hasUrlError,
                        supportingText = if (hasUrlError) {
                            { Text("请输入以 http:// 或 https:// 开头的地址") }
                        } else {
                            null
                        },
                        trailingIcon = if (!isSecret && currentVal.isNotEmpty()) {
                            {
                                IconButton(onClick = {
                                    fieldValues = fieldValues + (field.key to "")
                                    localProbe = null
                                }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "清除")
                                }
                            }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (isUrl) KeyboardType.Uri else KeyboardType.Text,
                            imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (isValid) {
                                    onSave(nameInput, fieldValues)
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (field.presets.size > 1) {
                        Text(
                            text = "快捷预设",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            field.presets.forEach { preset ->
                                FilterChip(
                                    selected = currentVal.trim().equals(preset.value, ignoreCase = true),
                                    onClick = {
                                        fieldValues = fieldValues + (field.key to preset.value)
                                        localProbe = null
                                    },
                                    shape = CircleShape,
                                    label = { Text(preset.label, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                    }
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
                                    source.copy(config = fieldValues.mapValues { it.value.trim() }),
                                )
                            }
                        },
                        enabled = isValid && localProbe !is SourceProbeState.Probing,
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
                        Text("测试插件", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                    if (hasChangesFromDefault) {
                        TextButton(
                            onClick = {
                                fieldValues = defaultConfig
                                nameInput = manifest.name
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
                onClick = { onSave(nameInput, fieldValues) },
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
internal fun ResetSourcesDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("恢复默认插件配置") },
        text = { Text("将清除所有搜索源插件的用户覆盖配置，恢复各插件 manifest 声明的默认值，确认继续？") },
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
    val presets = listOf(100, 300, 500, 800)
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DownloadStorageMode.entries.forEach { mode ->
                    val selected = currentMode == mode
                    val title = storageModeShortLabel(mode)
                    val subtitle = if (mode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess) {
                        "需要文件访问权限"
                    } else {
                        null
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(mode) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(mode) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = title, style = MaterialTheme.typography.titleSmall)
                            if (subtitle != null) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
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
    val max = com.mgp.app.data.prefs.SettingsDataStore.MAX_CONCURRENT_DOWNLOADS_LIMIT
    val isValid = parsed != null && parsed in min..max
    val presets = listOf(1, 3, 5, 8, 10)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同时下载数") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { s -> input = s.filter { it.isDigit() } },
                    label = { Text("任务上限") },
                    supportingText = { Text("最大 $max") },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RateLimitDialog(
    title: String,
    initialKbps: Int,
    presets: List<Pair<Int, String>>,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember(initialKbps) { mutableStateOf(initialKbps.toString()) }
    val parsed = input.trim().toIntOrNull()
    val valid = parsed != null && parsed >= 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { s -> input = s.filter(Char::isDigit) },
                    label = { Text("限速") },
                    suffix = { Text("KB/s", style = MaterialTheme.typography.labelSmall) },
                    supportingText = { Text("0 表示不限速") },
                    singleLine = true,
                    isError = input.isNotBlank() && !valid,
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
                    presets.forEach { (kbps, label) ->
                        FilterChip(
                            selected = parsed == kbps,
                            onClick = { input = kbps.toString() },
                            shape = CircleShape,
                            label = { Text(label, maxLines = 1, softWrap = false) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { parsed?.let(onSave) },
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
internal fun CustomBackgroundDialog(
    hasBackground: Boolean,
    dim: Float,
    onPickImage: () -> Unit,
    onDimChange: (Float) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义背景") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButtonCompat(
                    label = if (hasBackground) "更换图片" else "从相册选择",
                    onClick = onPickImage,
                )
                if (hasBackground) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "遮罩浓度 ${(dim * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Slider(
                            value = dim,
                            onValueChange = onDimChange,
                            valueRange = 0.25f..0.92f,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = if (hasBackground) {
            {
                TextButton(onClick = onClear) {
                    Text("恢复默认", maxLines = 1, softWrap = false)
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun FilledTonalButtonCompat(
    label: String,
    onClick: () -> Unit,
) {
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label, maxLines = 1, softWrap = false)
    }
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
        title = { Text("边下边播") },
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
internal fun MetaTubeDialog(
    initialBaseUrl: String,
    initialToken: String,
    onProbe: suspend (String, String) -> Result<Int>,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var baseUrl by remember(initialBaseUrl) { mutableStateOf(initialBaseUrl) }
    var token by remember(initialToken) { mutableStateOf(initialToken) }
    var showToken by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }
    var probeMessage by remember { mutableStateOf<String?>(null) }
    var probeOk by remember { mutableStateOf<Boolean?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("MetaTube 元数据") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "配置自建 metatube-server 地址，用于刮削成人资源（番号识别、封面代理、评分与演员）。留空则跳过刮削。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        probeMessage = null
                        probeOk = null
                    },
                    label = { Text("服务地址") },
                    placeholder = { Text("https://example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = {
                        token = it
                        probeMessage = null
                        probeOk = null
                    },
                    label = { Text("Bearer Token（可选）") },
                    singleLine = true,
                    visualTransformation = if (showToken) {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    } else {
                        androidx.compose.ui.text.input.PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        TextButton(onClick = { showToken = !showToken }) {
                            Text(if (showToken) "隐藏" else "显示", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        enabled = !probing && baseUrl.isNotBlank(),
                        onClick = {
                            probing = true
                            probeMessage = null
                            probeOk = null
                            scope.launch {
                                val res = onProbe(baseUrl.trim(), token.trim())
                                probing = false
                                res.onSuccess { count ->
                                    probeOk = true
                                    probeMessage = "连接成功（$count 个电影 Provider）"
                                }.onFailure { err ->
                                    probeOk = false
                                    probeMessage = err.message?.takeIf { it.isNotBlank() } ?: "连接失败"
                                }
                            }
                        },
                    ) {
                        if (probing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("测试连接", maxLines = 1, softWrap = false)
                    }
                    if (!probeMessage.isNullOrBlank()) {
                        Text(
                            text = probeMessage.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (probeOk == true) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            maxLines = 2,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(baseUrl.trim(), token.trim()) },
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (initialBaseUrl.isNotBlank() || initialToken.isNotBlank()) {
                    TextButton(onClick = { onSave("", "") }) {
                        Text("清除", maxLines = 1, softWrap = false)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            }
        },
    )
}
