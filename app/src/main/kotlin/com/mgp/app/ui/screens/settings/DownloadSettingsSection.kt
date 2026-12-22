package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.engine.BuiltinEngineDescriptors
import com.mgp.app.engine.EngineCapability
import com.mgp.app.torrent.EngineNetworkDiagnostics

@Composable
internal fun DownloadSectionCard(
    settings: AppSettings,
    hasAllFilesAccess: Boolean,
    onEditTorrentEngine: () -> Unit,
    onEditStorageLocation: () -> Unit,
    onRequestStoragePermission: () -> Unit,
    onEditMaxConcurrent: () -> Unit,
    onEditSpeedLimits: () -> Unit,
    onToggleSequentialStreaming: (Boolean) -> Unit,
) {
    val activeDescriptor = BuiltinEngineDescriptors.descriptorFor(settings.torrentEngine)
    val needsPermissionBanner =
        settings.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess

    SettingsTonalCard(verticalSpacing = 2, contentPaddingVertical = 6) {
        SettingsValueRow(
            title = "下载引擎",
            value = activeDescriptor.displayName,
            onClick = onEditTorrentEngine,
        )

        SettingsDivider()

        SettingsValueRow(
            title = "保存位置",
            value = storageModeShortLabel(settings.storageMode),
            subtitle = if (needsPermissionBanner) "未授权，暂存私有目录 · 点此授权" else null,
            subtitleColor = MaterialTheme.colorScheme.error,
            onClick = if (needsPermissionBanner) onRequestStoragePermission else onEditStorageLocation,
        )

        SettingsDivider()

        SettingsValueRow(
            title = "同时下载数",
            value = "${settings.maxConcurrentDownloads}",
            onClick = onEditMaxConcurrent,
        )

        SettingsDivider()

        SettingsValueRow(
            title = "速率限制",
            value = formatSpeedSummary(settings.downloadLimitKbps, settings.uploadLimitKbps),
            onClick = onEditSpeedLimits,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "顺序下载",
            subtitle = "播放时自动优先",
            checked = settings.sequentialStreaming,
            onCheckedChange = onToggleSequentialStreaming,
        )
    }
}

@Composable
internal fun StreamingSectionCard(
    settings: AppSettings,
    onEditStreamingStrategy: () -> Unit,
    onToggleWebSeed: (Boolean) -> Unit,
    onEditCloudSeed: () -> Unit,
) {
    val supportsStreamingStrategy = BuiltinEngineDescriptors.isCapabilitySupported(
        settings.torrentEngine,
        EngineCapability.STREAMING_STRATEGY,
    )

    SettingsTonalCard(verticalSpacing = 2, contentPaddingVertical = 6) {
        SettingsValueRow(
            title = "流媒体策略",
            value = if (supportsStreamingStrategy) {
                streamingStrategyShortLabel(settings.streamingStrategy)
            } else {
                "暂不支持"
            },
            enabled = supportsStreamingStrategy,
            onClick = onEditStreamingStrategy,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "WebSeed 加速",
            subtitle = "HTTP 镜像辅助下载",
            checked = settings.webSeedEnabled,
            onCheckedChange = onToggleWebSeed,
        )

        SettingsDivider()

        SettingsValueRow(
            title = "云端加速地址",
            value = if (settings.cloudSeedBaseUrl.isBlank()) "未配置" else "已配置",
            subtitle = settings.cloudSeedBaseUrl.takeIf { it.isNotBlank() },
            valueColor = if (settings.cloudSeedBaseUrl.isNotBlank()) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onClick = onEditCloudSeed,
        )
    }
}

@Composable
internal fun NetworkDiscoverySectionCard(
    settings: AppSettings,
    networkDiagnostics: EngineNetworkDiagnostics,
    dhtRunning: Boolean,
    dhtNodes: Long,
    isSyncingTrackerList: Boolean,
    trackerSyncMessage: String?,
    onEditMaxConnections: () -> Unit,
    onToggleIpv6: (Boolean) -> Unit,
    onTogglePreferTcpSpeed: (Boolean) -> Unit,
    onToggleEnableUtp: (Boolean) -> Unit,
    onToggleForceEncryption: (Boolean) -> Unit,
    onToggleDht: (Boolean) -> Unit,
    onEditDhtBootstrap: () -> Unit,
    onEditTrackerList: () -> Unit,
    onSyncTrackerList: () -> Unit,
    onOpenManualTrackers: () -> Unit,
    onResetDefaults: () -> Unit,
) {
    val supportsTcpPriority = BuiltinEngineDescriptors.isCapabilitySupported(
        settings.torrentEngine,
        EngineCapability.TCP_PRIORITY,
    )
    val supportsFullIpv6Policy = BuiltinEngineDescriptors.isCapabilitySupported(
        settings.torrentEngine,
        EngineCapability.IPV6_POLICY,
    )
    val ipv6Enabled = settings.ipv6Mode != Ipv6Mode.IPV4_ONLY
    val ipv6Subtitle = when {
        !supportsFullIpv6Policy -> "当前引擎仅支持开关"
        !ipv6Enabled -> "已关闭，仅使用 IPv4"
        !networkDiagnostics.detectedGlobalIpv6.isNullOrBlank() -> networkDiagnostics.detectedGlobalIpv6
        else -> null
    }
    val bootstrapCount = settings.dhtBootstrapNodes
        .split(',')
        .count { it.trim().isNotEmpty() }

    SettingsTonalCard(verticalSpacing = 2, contentPaddingVertical = 6) {
        SettingsValueRow(
            title = "最大连接数",
            value = "${settings.maxConnections}",
            onClick = onEditMaxConnections,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "启用 IPv6",
            subtitle = ipv6Subtitle,
            checked = ipv6Enabled,
            onCheckedChange = onToggleIpv6,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "TCP 优先",
            subtitle = if (supportsTcpPriority) "减少弱网波动" else "当前引擎暂不支持",
            checked = settings.preferTcpSpeed,
            onCheckedChange = onTogglePreferTcpSpeed,
            enabled = supportsTcpPriority,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "启用 uTP",
            subtitle = "NAT 穿透困难时开启",
            checked = settings.enableUtp,
            onCheckedChange = onToggleEnableUtp,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "强制加密",
            subtitle = "仅接受加密连接",
            checked = settings.forceEncryption,
            onCheckedChange = onToggleForceEncryption,
        )

        SettingsDivider()

        TrackerDhtRows(
            settings = settings,
            dhtRunning = dhtRunning,
            dhtNodes = dhtNodes,
            bootstrapCount = bootstrapCount,
            isSyncingTrackerList = isSyncingTrackerList,
            trackerSyncMessage = trackerSyncMessage,
            onToggleDht = onToggleDht,
            onEditDhtBootstrap = onEditDhtBootstrap,
            onEditTrackerList = onEditTrackerList,
            onSyncTrackerList = onSyncTrackerList,
            onOpenManualTrackers = onOpenManualTrackers,
        )

        SettingsDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = onResetDefaults,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "恢复默认",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

internal fun storageModeShortLabel(mode: DownloadStorageMode): String = when (mode) {
    DownloadStorageMode.PRIVATE -> "应用私有目录"
    DownloadStorageMode.PUBLIC_DOWNLOAD -> "Download/mgp"
}

internal fun streamingStrategyShortLabel(strategy: StreamingStrategy): String = when (strategy) {
    StreamingStrategy.FAST_SUBPIECE -> "极速"
    StreamingStrategy.STRICT_PIECE -> "严格校验"
}

internal fun streamingStrategyShortDesc(strategy: StreamingStrategy): String = when (strategy) {
    StreamingStrategy.FAST_SUBPIECE -> "边下边播响应更快"
    StreamingStrategy.STRICT_PIECE -> "校验完成后再播放，更稳"
}
