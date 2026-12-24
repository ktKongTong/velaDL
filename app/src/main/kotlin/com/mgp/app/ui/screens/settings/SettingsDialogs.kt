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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.engine.BuiltinEngineDescriptors
import com.mgp.app.engine.EngineCapability
import com.mgp.app.ui.theme.MgpDarkMode
import com.mgp.app.ui.theme.MgpThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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

