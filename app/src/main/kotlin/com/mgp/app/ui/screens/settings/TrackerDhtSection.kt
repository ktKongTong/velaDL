package com.mgp.app.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeviceHub
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import com.mgp.app.domain.model.AppSettings

@Composable
internal fun TrackerDhtRows(
    settings: AppSettings,
    dhtRunning: Boolean,
    dhtNodes: Long,
    bootstrapCount: Int,
    subscriptionCount: Int,
    onToggleDht: (Boolean) -> Unit,
    onOpenDhtBootstrap: () -> Unit,
    onOpenTrackerSubscriptions: () -> Unit,
    onOpenCustomTrackers: () -> Unit,
) {
    SettingsToggleRow(
        title = "启用 DHT",
        icon = Icons.Outlined.DeviceHub,
        subtitle = when {
            !settings.dhtEnabled -> null
            dhtRunning -> "运行中 · $dhtNodes 节点"
            else -> null
        },
        checked = settings.dhtEnabled,
        onCheckedChange = onToggleDht,
    )

    SettingsDivider(insetStartDp = 52)

    SettingsValueRow(
        title = "DHT 引导节点",
        icon = Icons.Outlined.Dns,
        value = "$bootstrapCount 个",
        enabled = settings.dhtEnabled,
        onClick = onOpenDhtBootstrap,
    )

    SettingsDivider(insetStartDp = 52)

    SettingsValueRow(
        title = "Tracker 订阅",
        icon = Icons.Outlined.RssFeed,
        value = if (subscriptionCount > 0) "$subscriptionCount 个" else "未添加",
        onClick = onOpenTrackerSubscriptions,
    )

    SettingsDivider(insetStartDp = 52)

    val customCount = settings.customTrackers.size
    SettingsValueRow(
        title = "自定义 Tracker",
        icon = Icons.Outlined.Tune,
        value = if (customCount > 0) "$customCount 条" else "未添加",
        onClick = onOpenCustomTrackers,
    )
}
