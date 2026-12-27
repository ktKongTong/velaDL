package dev.koft.veladl.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.PrismSurfaceLevel
import dev.koft.veladl.ui.components.prismSurfaceColor
import kotlinx.coroutines.launch

@Composable
internal fun EnginePluginsSheet(
    plugins: List<InstalledEnginePlugin>,
    restartRequired: Boolean,
    onInstallFromUrl: suspend (String) -> Result<EnginePluginInstallResult>,
    onInstallFromUri: suspend (Uri) -> Result<EnginePluginInstallResult>,
    onRemove: (String) -> Unit,
    onRestartApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var urlText by remember { mutableStateOf("") }
    var isInstalling by remember { mutableStateOf(false) }
    var isRestarting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && !isInstalling) {
            scope.launch {
                isInstalling = true
                statusMessage = null
                isError = false
                onInstallFromUri(uri)
                    .onSuccess { res ->
                        statusMessage = "已安装 ${res.name} v${res.version}，重启应用后生效"
                        isError = false
                    }
                    .onFailure { err ->
                        statusMessage = err.message ?: "安装失败"
                        isError = true
                    }
                isInstalling = false
            }
        }
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "引擎插件",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = urlText,
                onValueChange = { urlText = it },
                label = { Text("引擎插件包 URL (.zip)") },
                placeholder = { Text("https://…/engine-plugin.zip") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        val trimmed = urlText.trim()
                        if (trimmed.isEmpty() || isInstalling) return@Button
                        scope.launch {
                            isInstalling = true
                            statusMessage = null
                            isError = false
                            onInstallFromUrl(trimmed)
                                .onSuccess { res ->
                                    statusMessage = "已安装 ${res.name} v${res.version}，重启应用后生效"
                                    isError = false
                                    urlText = ""
                                }
                                .onFailure { err ->
                                    statusMessage = err.message ?: "下载或安装失败"
                                    isError = true
                                }
                            isInstalling = false
                        }
                    },
                    enabled = !isInstalling && urlText.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    if (isInstalling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.size(6.dp))
                    Text("下载安装", maxLines = 1)
                }

                FilledTonalButton(
                    onClick = {
                        filePicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    enabled = !isInstalling,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("选择 .zip", maxLines = 1)
                }
            }

            if (statusMessage != null) {
                Text(
                    text = statusMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }

            if (restartRequired) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "引擎插件变更将在重启后生效",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                if (!isRestarting) {
                                    isRestarting = true
                                    onRestartApp()
                                }
                            },
                            enabled = !isRestarting,
                        ) {
                            if (isRestarting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.size(4.dp))
                            Text(if (isRestarting) "重启中…" else "立即重启", maxLines = 1)
                        }
                    }
                }
            }

            if (plugins.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "已安装插件",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                plugins.forEach { plugin ->
                    val statusText = when {
                        plugin.pendingRemoval -> "重启后移除"
                        plugin.loadError != null -> "加载失败：${plugin.loadError}（请更新至兼容的插件包）"
                        plugin.pendingUpdate -> "v${plugin.version} · 待重启生效"
                        plugin.pendingVersion != null -> "v${plugin.pendingVersion} · 重启后生效"
                        plugin.loaded -> "v${plugin.activeVersion ?: plugin.version} · 已生效"
                        else -> "v${plugin.version}"
                    }
                    val statusColor = when {
                        plugin.loadError != null -> MaterialTheme.colorScheme.error
                        plugin.pendingUpdate || plugin.pendingVersion != null -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = prismSurfaceColor(PrismSurfaceLevel.block),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = plugin.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = statusColor,
                                )
                            }
                            if (!plugin.pendingRemoval) {
                                IconButton(onClick = { onRemove(plugin.id) }) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "移除插件",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "尚未安装外部引擎插件。默认使用内置 libtorrent4j 引擎。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
