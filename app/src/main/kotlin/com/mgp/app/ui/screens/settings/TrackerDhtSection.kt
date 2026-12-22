package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.AppSettings

@Composable
internal fun TrackerDhtRows(
    settings: AppSettings,
    dhtRunning: Boolean,
    dhtNodes: Long,
    bootstrapCount: Int,
    isSyncingTrackerList: Boolean,
    trackerSyncMessage: String?,
    onToggleDht: (Boolean) -> Unit,
    onOpenDhtBootstrap: () -> Unit,
    onEditTrackerList: () -> Unit,
    onSyncTrackerList: () -> Unit,
    onOpenTrackersSheet: () -> Unit,
) {
    SettingsToggleRow(
        title = "启用 DHT",
        subtitle = when {
            !settings.dhtEnabled -> "已关闭"
            dhtRunning -> "运行中 · $dhtNodes 节点"
            else -> "无 Tracker 时寻找节点"
        },
        checked = settings.dhtEnabled,
        onCheckedChange = onToggleDht,
    )

    SettingsDivider()

    SettingsValueRow(
        title = "DHT 引导节点",
        value = "$bootstrapCount 个节点",
        enabled = settings.dhtEnabled,
        onClick = onOpenDhtBootstrap,
    )

    SettingsDivider()

    val trackerSubtitle = trackerSyncMessage ?: settings.trackerListUrl.takeIf { it.isNotBlank() }
    val trackerSubtitleColor = when {
        trackerSyncMessage != null && (
            trackerSyncMessage.startsWith("同步失败") ||
                trackerSyncMessage.startsWith("未解析") ||
                trackerSyncMessage.startsWith("请输入")
            ) -> MaterialTheme.colorScheme.error
        trackerSyncMessage != null -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    SettingsValueRow(
        title = "Tracker 订阅",
        subtitle = trackerSubtitle ?: "未配置",
        subtitleColor = trackerSubtitleColor,
        subtitleMaxLines = 1,
        showChevron = false,
        onClick = onEditTrackerList,
        leadingTrailingContent = {
            if (settings.trackerListUrl.isNotBlank()) {
                OutlinedButton(
                    onClick = onSyncTrackerList,
                    enabled = !isSyncingTrackerList,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    if (isSyncingTrackerList) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                    } else {
                        Text("同步", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            }
        },
    )

    SettingsDivider()

    val totalTrackers = settings.effectiveTrackers.size
    SettingsValueRow(
        title = "Tracker",
        value = if (totalTrackers > 0) "$totalTrackers 条" else "未添加",
        onClick = onOpenTrackersSheet,
    )
}
