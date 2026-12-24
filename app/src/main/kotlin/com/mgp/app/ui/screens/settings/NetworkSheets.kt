package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
        ) {
            nodes.forEach { node ->
                actionRow(
                    title = node,
                    trailing = {
                        val deleteInteraction = remember { MutableInteractionSource() }
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(34.dp)
                                .clickable(
                                    interactionSource = deleteInteraction,
                                    indication = null,
                                ) { onRemoveNode(node) }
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
        AppBottomSheet(
            onDismissRequest = { showAddDialog = false },
            onLeadingClick = { showAddDialog = false },
            title = "添加 DHT 节点",
            actions = listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Check,
                    description = "添加",
                    enabled = input.isNotBlank(),
                    onClick = {
                        if (input.isNotBlank()) {
                            onAddNodes(input)
                            showAddDialog = false
                        }
                    },
                ),
            ),
        ) {
            PrismSection(title = null, isFirst = true) {
                textFieldRow(
                    title = "节点地址",
                    value = input,
                    placeholder = "host:port，支持逗号分隔",
                    onValueChange = { input = it },
                )
            }
        }
    }
}
