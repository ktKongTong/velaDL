package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.AppSettings

@Composable
internal fun TrackerDhtSectionHeader(effectiveTrackerCount: Int) {
    SettingsSectionHeader(
        title = "Tracker 与 DHT",
        countBadge = effectiveTrackerCount.takeIf { it > 0 }?.let { "$it 条" },
    )
}

@Composable
internal fun TrackerDhtSectionCard(
    settings: AppSettings,
    dhtRunning: Boolean,
    dhtNodes: Long,
    isSyncingTrackerList: Boolean,
    trackerSyncMessage: String?,
    onToggleDht: (Boolean) -> Unit,
    onEditDhtBootstrap: () -> Unit,
    onEditTrackerList: () -> Unit,
    onSyncTrackerList: () -> Unit,
    onOpenAddManualTracker: () -> Unit,
    onOpenBatchEditTrackers: () -> Unit,
    onRemoveCustomTracker: (String) -> Unit,
) {
    SettingsTonalCard {
        SettingsToggleRow(
            title = "启用 DHT 网络",
            subtitle = when {
                !settings.dhtEnabled -> "已关闭，仅使用 Tracker 或手动节点"
                dhtRunning -> "运行中 · $dhtNodes 节点"
                else -> "无 Tracker 时通过去中心化节点发现连接"
            },
            checked = settings.dhtEnabled,
            onCheckedChange = onToggleDht,
        )

        SettingsClickableRow(
            title = "DHT 引导节点",
            subtitle = settings.dhtBootstrapNodes,
            subtitleMaxLines = 1,
            enabled = settings.dhtEnabled,
            trailingContentDescription = "编辑引导节点",
            onClick = onEditDhtBootstrap,
            modifier = Modifier.padding(vertical = 2.dp),
        )

        SettingsDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onEditTrackerList)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(text = "Tracker List 订阅", style = MaterialTheme.typography.titleSmall)
                    if (settings.syncedTrackers.isNotEmpty()) {
                        SettingsStatusPill(
                            text = "已同步 ${settings.syncedTrackers.size}",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Text(
                    text = settings.trackerListUrl.ifBlank { "未配置，点击选择预设或输入订阅地址" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                trackerSyncMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (msg.startsWith("同步失败") || msg.startsWith("未解析") || msg.startsWith("请输入")) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
            OutlinedButton(
                onClick = onSyncTrackerList,
                enabled = settings.trackerListUrl.isNotBlank() && !isSyncingTrackerList,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) {
                if (isSyncingTrackerList) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(15.dp))
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text("同步", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
        }

        SettingsDivider()

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(text = "手动指定 Tracker", style = MaterialTheme.typography.titleSmall)
                    if (settings.customTrackers.isNotEmpty()) {
                        SettingsStatusPill(
                            text = "${settings.customTrackers.size}",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (settings.customTrackers.isNotEmpty()) {
                        TextButton(
                            onClick = onOpenBatchEditTrackers,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("批量编辑", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                    FilledTonalButton(
                        onClick = onOpenAddManualTracker,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("添加", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
            }

            if (settings.customTrackers.isEmpty()) {
                Text(
                    text = "未手动指定，可添加 udp:// 或 https:// Tracker（支持多行粘贴）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val displayTrackers = settings.customTrackers.take(5)
                displayTrackers.forEach { trackerUrl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = trackerUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onRemoveCustomTracker(trackerUrl) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "移除 Tracker",
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                if (settings.customTrackers.size > 5) {
                    TextButton(
                        onClick = onOpenBatchEditTrackers,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            text = "查看及管理全部 ${settings.customTrackers.size} 条",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}
