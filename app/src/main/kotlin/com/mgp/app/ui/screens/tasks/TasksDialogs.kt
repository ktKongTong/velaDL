package com.mgp.app.ui.screens.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.mgp.app.domain.model.DownloadTask
import com.mgp.app.torrent.WebSeedHelper

@Composable
internal fun DeleteTasksConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    deleteLocalFiles: Boolean,
    onDeleteLocalFilesChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onDeleteLocalFilesChange(!deleteLocalFiles) }
                        .padding(vertical = 4.dp),
                ) {
                    Checkbox(
                        checked = deleteLocalFiles,
                        onCheckedChange = onDeleteLocalFilesChange,
                    )
                    Text(
                        text = "同时删除 Download/mgp/ 下的本地文件",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(confirmLabel, maxLines = 1, softWrap = false)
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
internal fun CloudMirrorDialog(
    target: DownloadTask,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var mirrorInput by remember(target.infoHash, target.cloudMirrorUrl) {
        mutableStateOf(target.cloudMirrorUrl.orEmpty())
    }
    val trimmed = mirrorInput.trim()
    val valid = trimmed.isEmpty() ||
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    val embeddedWs = remember(target.magnetUri) {
        WebSeedHelper.extractWebSeedsFromMagnet(target.magnetUri)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("绑定加速源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "可粘贴该视频的 HTTP/HTTPS 直链（支持 AList / NAS / WebDAV / 网盘直链）或以 / 结尾的 BEP 19 WebSeed 目录地址。Seek 时未缓存片段将直接走 HTTP Range 秒开。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (embeddedWs.isNotEmpty()) {
                    Text(
                        text = "磁力链接已自带 ${embeddedWs.size} 个 WebSeed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = mirrorInput,
                    onValueChange = { mirrorInput = it },
                    label = { Text("HTTP/HTTPS 加速直链或 WebSeed") },
                    placeholder = { Text("https://example.com/video.mp4") },
                    singleLine = true,
                    isError = !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(trimmed.ifBlank { null }) },
                enabled = valid,
            ) {
                Text("保存", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!target.cloudMirrorUrl.isNullOrBlank()) {
                    TextButton(onClick = { onSave(null) }) {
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
