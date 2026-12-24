package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mgp.app.data.prefs.TrackerSubscription
import com.mgp.app.ui.screens.isValidHttpUrl
import kotlinx.coroutines.launch
import com.mgp.app.ui.components.AppBottomSheet
import com.mgp.app.ui.components.AppSheetAction
import com.mgp.app.ui.components.PrismSection

@Composable
internal fun DhtBootstrapSheet(
    rawNodes: String,
    onAddNodes: (String) -> Unit,
    onRemoveNode: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val nodes = remember(rawNodes) {
        rawNodes.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    var showAddDialog by remember { mutableStateOf(false) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "DHT 引导节点",
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.Restore,
                description = "恢复默认",
                onClick = onResetDefault,
            ),
            AppSheetAction(
                icon = Icons.Rounded.Add,
                description = "添加节点",
                onClick = { showAddDialog = true },
            ),
        ),
    ) {
        PrismSection(
            title = null,
            isFirst = true,
            footer = "共 ${nodes.size} 个引导节点",
        ) {
            nodes.forEach { node ->
                actionRow(
                    title = node,
                    trailing = {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(34.dp)
                                .clickable { onRemoveNode(node) }
                                .padding(8.dp),
                        )
                    },
                    showChevron = false,
                    onClick = null,
                )
            }
            if (nodes.isEmpty()) {
                actionRow(title = "暂无节点", showChevron = false)
            }
        }
    }

    if (showAddDialog) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加 DHT 节点") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("host:port") },
                    supportingText = { Text("支持逗号或换行分隔") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddNodes(input)
                        showAddDialog = false
                    },
                    enabled = input.isNotBlank(),
                ) {
                    Text("添加", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }
}
