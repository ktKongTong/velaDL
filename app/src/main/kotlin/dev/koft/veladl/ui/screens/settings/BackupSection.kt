package dev.koft.veladl.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.data.backup.BackupPassphraseRequiredException
import dev.koft.veladl.data.backup.BackupRestoreReport
import dev.koft.veladl.data.backup.BackupWrongPassphraseException
import dev.koft.veladl.data.backup.WebDavBackupFile
import dev.koft.veladl.data.backup.WebDavConfig
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismSurfaceLevel
import dev.koft.veladl.ui.components.prismSurfaceColor
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface PassphraseDialogState {
    data class ExportLocal(val targetUri: Uri) : PassphraseDialogState
    data object BackupWebDav : PassphraseDialogState
    data class RestoreJson(
        val rawJson: String,
        val sourceLabel: String,
        val errorMessage: String? = null,
    ) : PassphraseDialogState
}

@Composable
internal fun BackupDetailScreen(
    webDavConfig: WebDavConfig,
    defaultFileName: () -> String,
    isEncryptedBackup: (String) -> Boolean,
    onExportToUri: suspend (Uri, String?) -> Result<Unit>,
    onReadFromUri: suspend (Uri) -> Result<String>,
    onRestoreFromJson: suspend (String, String?) -> Result<BackupRestoreReport>,
    onSaveWebDavConfig: suspend (WebDavConfig) -> Unit,
    onTestWebDav: suspend (WebDavConfig) -> Result<Unit>,
    onListWebDavBackups: suspend (WebDavConfig) -> Result<List<WebDavBackupFile>>,
    onBackupToWebDav: suspend (WebDavConfig, String?) -> Result<WebDavBackupFile>,
    onDownloadWebDavBackup: suspend (WebDavConfig, WebDavBackupFile) -> Result<String>,
    onDeleteWebDavBackup: suspend (WebDavConfig, WebDavBackupFile) -> Result<Unit>,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    val liquidMenu = LocalLiquidMenuController.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var showWebDavSheet by remember { mutableStateOf(false) }
    var passphraseDialog by remember { mutableStateOf<PassphraseDialogState?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var isLoadingRemote by remember { mutableStateOf(false) }
    var remoteBackups by remember { mutableStateOf<List<WebDavBackupFile>>(emptyList()) }
    var remoteError by remember { mutableStateOf<String?>(null) }
    var pendingDeleteFile by remember { mutableStateOf<WebDavBackupFile?>(null) }

    fun refreshRemoteList(cfg: WebDavConfig = webDavConfig) {
        if (!cfg.isConfigured) {
            remoteBackups = emptyList()
            remoteError = null
            return
        }
        scope.launch {
            isLoadingRemote = true
            remoteError = null
            onListWebDavBackups(cfg)
                .onSuccess { remoteBackups = it }
                .onFailure { remoteError = it.message ?: "获取列表失败" }
            isLoadingRemote = false
        }
    }

    LaunchedEffect(webDavConfig.url, webDavConfig.username, webDavConfig.remotePath) {
        if (webDavConfig.isConfigured) {
            refreshRemoteList(webDavConfig)
        }
    }

    fun showRestoreSuccess(report: BackupRestoreReport) {
        val msg = if (report.skippedPluginIds.isEmpty()) {
            "恢复成功（已应用 ${report.restoredOverridesCount} 项插件配置）"
        } else {
            "恢复成功；${report.skippedPluginIds.size} 个未安装插件的配置已跳过"
        }
        toast?.show(msg)
    }

    fun attemptRestore(rawJson: String, sourceLabel: String, passphrase: String?) {
        scope.launch {
            isBusy = true
            val result = onRestoreFromJson(rawJson, passphrase)
            isBusy = false
            result.onSuccess { report ->
                passphraseDialog = null
                showRestoreSuccess(report)
            }.onFailure { err ->
                when (err) {
                    is BackupPassphraseRequiredException -> {
                        passphraseDialog = PassphraseDialogState.RestoreJson(
                            rawJson = rawJson,
                            sourceLabel = sourceLabel,
                            errorMessage = null,
                        )
                    }
                    is BackupWrongPassphraseException -> {
                        passphraseDialog = PassphraseDialogState.RestoreJson(
                            rawJson = rawJson,
                            sourceLabel = sourceLabel,
                            errorMessage = err.message ?: "口令错误",
                        )
                    }
                    else -> {
                        passphraseDialog = null
                        toast?.show("恢复失败：${err.message ?: "未知错误"}")
                    }
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            passphraseDialog = PassphraseDialogState.ExportLocal(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                val rawResult = onReadFromUri(uri)
                isBusy = false
                rawResult.onSuccess { raw ->
                    val encrypted = runCatching { isEncryptedBackup(raw) }.getOrDefault(false)
                    if (encrypted) {
                        passphraseDialog = PassphraseDialogState.RestoreJson(
                            rawJson = raw,
                            sourceLabel = "本地文件",
                        )
                    } else {
                        attemptRestore(raw, "本地文件", null)
                    }
                }.onFailure { err ->
                    toast?.show("读取失败：${err.message ?: "未知错误"}")
                }
            }
        }
    }

    AppDetailScaffold(
        title = "备份与恢复",
        onBack = onBack,
        actions = {
            if (isBusy) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(20.dp),
                )
            }
        },
    ) { topInset, _ ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = topInset + 8.dp,
                bottom = navBarBottom + 32.dp,
            ),
        ) {
            item {
                PrismSection(
                    title = "本地备份",
                    isFirst = true,
                    footer = "备份包含设置项、刮削配置、Tracker/DHT、外观主题及插件配置；不包含下载任务和插件二进制文件。",
                ) {
                    actionRow(
                        key = "local_export",
                        title = "导出配置到文件",
                        leading = {
                            BackupLeadingIcon(Icons.Rounded.Upload)
                        },
                        enabled = !isBusy,
                        showChevron = true,
                        onClick = { exportLauncher.launch(defaultFileName()) },
                    )
                    actionRow(
                        key = "local_import",
                        title = "从文件恢复配置",
                        leading = {
                            BackupLeadingIcon(Icons.Rounded.Download)
                        },
                        enabled = !isBusy,
                        showChevron = true,
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    )
                }
            }

            item {
                val lastBackupLabel = if (webDavConfig.lastBackupAtMs > 0L) {
                    "上次备份：${formatBackupTime(webDavConfig.lastBackupAtMs)}"
                } else {
                    null
                }
                val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
                PrismSection(
                    title = "WebDAV",
                ) {
                    actionRow(
                        key = "webdav_config",
                        title = "WebDAV 服务器",
                        value = if (webDavConfig.isConfigured) "已配置" else "去配置",
                        valueColor = onSurfaceVariant,
                        leading = {
                            BackupLeadingIcon(
                                icon = if (webDavConfig.isConfigured) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                active = webDavConfig.isConfigured,
                            )
                        },
                        showChevron = true,
                        onClick = { showWebDavSheet = true },
                    )
                    actionRow(
                        key = "webdav_backup_now",
                        title = "立即备份",
                        subtitle = lastBackupLabel,
                        leading = {
                            BackupLeadingIcon(Icons.Rounded.CloudUpload)
                        },
                        enabled = webDavConfig.isConfigured && !isBusy,
                        showChevron = false,
                        onClick = { passphraseDialog = PassphraseDialogState.BackupWebDav },
                    )
                    actionRow(
                        key = "webdav_refresh",
                        title = "刷新",
                        subtitle = when {
                            !webDavConfig.isConfigured -> null
                            isLoadingRemote -> "正在读取目录..."
                            remoteError != null -> remoteError
                            else -> "共 ${remoteBackups.size} 份快照"
                        },
                        leading = {
                            BackupLeadingIcon(Icons.Rounded.Refresh)
                        },
                        enabled = webDavConfig.isConfigured && !isLoadingRemote,
                        showChevron = false,
                        trailing = if (isLoadingRemote) {
                            {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else null,
                        onClick = { refreshRemoteList() },
                    )
                }
            }

            if (webDavConfig.isConfigured && remoteBackups.isNotEmpty()) {
                item {
                    PrismSection(
                        title = "云端快照 (${remoteBackups.size})",
                    ) {
                        remoteBackups.forEach { file ->
                            val primaryTitle = if (file.lastModifiedMs > 0L) {
                                formatBackupTime(file.lastModifiedMs)
                            } else {
                                file.name
                            }
                            val subtitle = buildString {
                                if (file.lastModifiedMs > 0L) {
                                    append(file.name)
                                }
                                if (file.sizeBytes > 0L) {
                                    if (isNotEmpty()) append(" · ")
                                    append(formatBytes(file.sizeBytes))
                                }
                            }.takeIf { it.isNotEmpty() }
                            var rowBounds = Rect.Zero
                            actionRow(
                                key = file.remoteUrl,
                                title = primaryTitle,
                                subtitle = subtitle,
                                leading = {
                                    BackupLeadingIcon(Icons.Rounded.Restore)
                                },
                                modifier = Modifier.onGloballyPositioned { rowBounds = it.boundsInRoot() },
                                showChevron = false,
                                enabled = !isBusy,
                                trailing = {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                isBusy = true
                                                val downloaded = onDownloadWebDavBackup(webDavConfig, file)
                                                isBusy = false
                                                downloaded.onSuccess { raw ->
                                                    val encrypted = runCatching { isEncryptedBackup(raw) }.getOrDefault(false)
                                                    if (encrypted) {
                                                        passphraseDialog = PassphraseDialogState.RestoreJson(
                                                            rawJson = raw,
                                                            sourceLabel = file.name,
                                                        )
                                                    } else {
                                                        attemptRestore(raw, file.name, null)
                                                    }
                                                }.onFailure { err ->
                                                    toast?.show("下载失败：${err.message ?: "未知错误"}")
                                                }
                                            }
                                        },
                                        enabled = !isBusy,
                                    ) {
                                        Text("恢复")
                                    }
                                },
                                onLongClick = {
                                    if (rowBounds != Rect.Zero) {
                                        liquidMenu?.show(
                                            anchorBoundsInRoot = rowBounds,
                                            alignEnd = true,
                                            items = listOf(
                                                LiquidMenuItem(
                                                    label = "删除快照",
                                                    icon = Icons.Rounded.DeleteOutline,
                                                    isDestructive = true,
                                                    onClick = { pendingDeleteFile = file },
                                                ),
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    passphraseDialog?.let { dialog ->
        var passphrase by remember(dialog) { mutableStateOf("") }
        val isRestore = dialog is PassphraseDialogState.RestoreJson
        val title = when (dialog) {
            is PassphraseDialogState.ExportLocal -> "导出备份口令（可选）"
            PassphraseDialogState.BackupWebDav -> "云端备份口令（可选）"
            is PassphraseDialogState.RestoreJson -> "输入解密口令"
        }
        val description = when (dialog) {
            is PassphraseDialogState.ExportLocal ->
                "留空将导出为明文 JSON；填写口令后使用 AES-256-GCM 加密保存。"
            PassphraseDialogState.BackupWebDav ->
                "留空将上传明文 JSON；填写口令后在本地加密再上传至 WebDAV。"
            is PassphraseDialogState.RestoreJson ->
                dialog.errorMessage ?: "备份「${dialog.sourceLabel}」已加密，请输入口令恢复。"
        }
        AlertDialog(
            onDismissRequest = { if (!isBusy) passphraseDialog = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (dialog is PassphraseDialogState.RestoreJson && dialog.errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        singleLine = true,
                        label = { Text(if (isRestore) "解密口令" else "加密口令（可留空）") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Lock, contentDescription = null)
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isBusy && (!isRestore || passphrase.isNotEmpty()),
                    onClick = {
                        when (dialog) {
                            is PassphraseDialogState.ExportLocal -> {
                                val pass = passphrase.ifEmpty { null }
                                passphraseDialog = null
                                scope.launch {
                                    isBusy = true
                                    val result = onExportToUri(dialog.targetUri, pass)
                                    isBusy = false
                                    result.onSuccess {
                                        toast?.show(if (pass == null) "已导出备份文件" else "已导出加密备份文件")
                                    }.onFailure { err ->
                                        toast?.show("导出失败：${err.message ?: "未知错误"}")
                                    }
                                }
                            }
                            PassphraseDialogState.BackupWebDav -> {
                                val pass = passphrase.ifEmpty { null }
                                passphraseDialog = null
                                scope.launch {
                                    isBusy = true
                                    val result = onBackupToWebDav(webDavConfig, pass)
                                    isBusy = false
                                    result.onSuccess { file ->
                                        toast?.show("已备份：${file.name}")
                                        refreshRemoteList()
                                    }.onFailure { err ->
                                        toast?.show("备份失败：${err.message ?: "未知错误"}")
                                    }
                                }
                            }
                            is PassphraseDialogState.RestoreJson -> {
                                attemptRestore(dialog.rawJson, dialog.sourceLabel, passphrase)
                            }
                        }
                    },
                ) {
                    Text(if (isRestore) "解密并恢复" else "继续")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = { passphraseDialog = null },
                ) {
                    Text("取消")
                }
            },
        )
    }

    pendingDeleteFile?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFile = null },
            title = { Text("删除云端快照") },
            text = { Text("确定要从 WebDAV 删除「${file.name}」吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteFile = null
                        scope.launch {
                            isBusy = true
                            val result = onDeleteWebDavBackup(webDavConfig, file)
                            isBusy = false
                            result.onSuccess {
                                toast?.show("已删除快照")
                                refreshRemoteList()
                            }.onFailure { err ->
                                toast?.show("删除失败：${err.message ?: "未知错误"}")
                            }
                        }
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFile = null }) {
                    Text("取消")
                }
            },
        )
    }

    if (showWebDavSheet) {
        WebDavConfigSheet(
            initial = webDavConfig,
            onTest = onTestWebDav,
            onSave = { updated ->
                scope.launch {
                    onSaveWebDavConfig(updated)
                    showWebDavSheet = false
                    toast?.show("已保存 WebDAV 配置")
                    if (updated.isConfigured) {
                        refreshRemoteList(updated)
                    } else {
                        remoteBackups = emptyList()
                    }
                }
            },
            onDismiss = { showWebDavSheet = false },
        )
    }
}

@Composable
private fun WebDavConfigSheet(
    initial: WebDavConfig,
    onTest: suspend (WebDavConfig) -> Result<Unit>,
    onSave: (WebDavConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current

    var url by remember(initial) { mutableStateOf(initial.url) }
    var username by remember(initial) { mutableStateOf(initial.username) }
    var password by remember(initial) { mutableStateOf(initial.password) }
    var remotePath by remember(initial) { mutableStateOf(initial.remotePath) }
    var retainText by remember(initial) { mutableStateOf(initial.retainCount.toString()) }
    var isTesting by remember { mutableStateOf(false) }

    fun buildConfig(): WebDavConfig {
        val retain = retainText.trim().toIntOrNull()
            ?.coerceIn(WebDavConfig.MIN_RETAIN_COUNT, WebDavConfig.MAX_RETAIN_COUNT)
            ?: WebDavConfig.DEFAULT_RETAIN_COUNT
        return initial.copy(
            url = url.trim().trimEnd('/'),
            username = username.trim(),
            password = password,
            remotePath = remotePath.trim().ifBlank { WebDavConfig.DEFAULT_REMOTE_PATH },
            retainCount = retain,
        )
    }

    AppBottomSheet(
        title = "WebDAV 服务器",
        onDismissRequest = onDismiss,
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.NetworkCheck,
                description = "测试连接",
                isLoading = isTesting,
                enabled = !isTesting && url.trim().isNotEmpty(),
                onClick = {
                    val candidate = buildConfig()
                    scope.launch {
                        isTesting = true
                        val result = onTest(candidate)
                        isTesting = false
                        result.onSuccess {
                            toast?.show("WebDAV 连接正常")
                        }.onFailure { err ->
                            toast?.show("连接失败：${err.message ?: "未知错误"}")
                        }
                    }
                },
            ),
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                highlighted = true,
                enabled = !isTesting,
                onClick = { onSave(buildConfig()) },
            ),
        ),
    ) {
        PrismSection(
            title = "连接设置",
            isFirst = true,
        ) {
            textFieldRow(
                title = "服务器地址",
                value = url,
                placeholder = "https://dav.jianguoyun.com/dav",
                isUrl = true,
                showClearButton = true,
                onValueChange = { url = it },
            )
            textFieldRow(
                title = "用户名",
                value = username,
                placeholder = "可选",
                showClearButton = true,
                onValueChange = { username = it },
            )
            textFieldRow(
                title = "密码",
                value = password,
                placeholder = "可选",
                isSecret = true,
                onValueChange = { password = it },
            )
            textFieldRow(
                title = "远程目录",
                value = remotePath,
                placeholder = WebDavConfig.DEFAULT_REMOTE_PATH,
                onValueChange = { remotePath = it },
            )
            textFieldRow(
                title = "保留份数",
                value = retainText,
                placeholder = WebDavConfig.DEFAULT_RETAIN_COUNT.toString(),
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                onValueChange = { raw -> retainText = raw.filter { it.isDigit() }.take(2) },
            )
        }
    }
}

@Composable
private fun BackupLeadingIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean = false,
) {
    val bgColor = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        prismSurfaceColor(PrismSurfaceLevel.inset)
    }
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(19.dp),
        )
    }
}

private fun formatBackupTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMs))
}
