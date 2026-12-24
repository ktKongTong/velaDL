package com.mgp.app.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeviceHub
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import com.mgp.app.domain.model.AppSettings

@Composable
internal fun TrackerDhtRows(
    settings: AppSettings,
    dhtRunning: Boolean,
    dhtNodes: Long,
    bootstrapCount: Int,
    onToggleDht: (Boolean) -> Unit,
    onOpenDhtBootstrap: () -> Unit,
    onOpenTrackers: () -> Unit,
) {
    SettingsToggleRow(
        title = "启用 DHT",
        icon = Icons.Rounded.DeviceHub,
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
        icon = Icons.Rounded.Dns,
        value = "$bootstrapCount 个",
        enabled = settings.dhtEnabled,
        onClick = onOpenDhtBootstrap,
    )

    SettingsDivider(insetStartDp = 52)

    SettingsValueRow(
        title = "Tracker 管理",
        icon = Icons.Rounded.RssFeed,
        onClick = onOpenTrackers,
    )
}
