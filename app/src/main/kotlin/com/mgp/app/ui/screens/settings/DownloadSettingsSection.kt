package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.TorrentEngineType
import com.mgp.app.engine.BuiltinEngineDescriptors
import com.mgp.app.engine.EngineCapability
import com.mgp.app.torrent.EngineNetworkDiagnostics

@Composable
internal fun DownloadSettingsSectionHeader() {
    SettingsSectionHeader(
        title = "下载参数",
        scopeBadge = SettingsScope.UNIVERSAL,
    )
}

@Composable
internal fun UniversalDownloadSettingsCard(
    settings: AppSettings,
    onEditTorrentEngine: () -> Unit,
    onChangeMaxConcurrent: (Int) -> Unit,
    onEditSpeedLimits: () -> Unit,
    onToggleSequentialStreaming: (Boolean) -> Unit,
) {
    val activeDescriptor = BuiltinEngineDescriptors.descriptorFor(settings.torrentEngine)
    SettingsTonalCard {
        SettingsClickableRow(
            title = "BT 下载引擎",
            subtitle = activeDescriptor.displayName,
            subtitleColor = MaterialTheme.colorScheme.primary,
            subtitleMaxLines = 1,
            extraCaption = activeDescriptor.description,
            extraCaptionColor = MaterialTheme.colorScheme.onSurfaceVariant,
            trailingContentDescription = "切换 BT 引擎",
            onClick = onEditTorrentEngine,
        )

        SettingsDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(text = "最大同时下载数", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "超出后自动排队",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilledTonalButton(
                    onClick = { onChangeMaxConcurrent(settings.maxConcurrentDownloads - 1) },
                    enabled = settings.maxConcurrentDownloads > AppSettings.MIN_CONCURRENT_DOWNLOADS,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "减少", modifier = Modifier.size(16.dp))
                }
                Text(
                    text = "${settings.maxConcurrentDownloads}",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                FilledTonalButton(
                    onClick = { onChangeMaxConcurrent(settings.maxConcurrentDownloads + 1) },
                    enabled = settings.maxConcurrentDownloads < AppSettings.MAX_CONCURRENT_DOWNLOADS,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "增加", modifier = Modifier.size(16.dp))
                }
            }
        }

        SettingsDivider()

        SettingsClickableRow(
            title = "速率限制",
            subtitle = "下载 ${formatRateLimitLabel(settings.downloadLimitKbps)} · 上传 ${formatRateLimitLabel(settings.uploadLimitKbps)}",
            trailingContentDescription = "配置限速",
            onClick = onEditSpeedLimits,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "顺序下载",
            subtitle = "默认关闭；播放时自动优先",
            checked = settings.sequentialStreaming,
            onCheckedChange = onToggleSequentialStreaming,
        )
    }
}

@Composable
internal fun EngineParametersSectionHeader(activeEngine: TorrentEngineType) {
    val engineShortLabel = BuiltinEngineDescriptors.descriptorFor(activeEngine).shortLabel
    SettingsSectionHeader(
        title = "引擎专属参数",
        scopeBadge = SettingsScope.ENGINE,
        scopeLabel = engineShortLabel,
    )
}

@Composable
internal fun EngineParametersCard(
    settings: AppSettings,
    networkDiagnostics: EngineNetworkDiagnostics,
    onEditMaxConnections: () -> Unit,
    onEditStreamingStrategy: () -> Unit,
    onToggleWebSeed: (Boolean) -> Unit,
    onEditCloudSeed: () -> Unit,
    onTogglePreferTcpSpeed: (Boolean) -> Unit,
    onToggleEnableUtp: (Boolean) -> Unit,
    onToggleForceEncryption: (Boolean) -> Unit,
    onEditIpv6Mode: () -> Unit,
    onRefreshAndEditIpv6: () -> Unit,
    onResetDefaults: () -> Unit,
) {
    val supportsStreamingStrategy = BuiltinEngineDescriptors.isCapabilitySupported(
        settings.torrentEngine,
        EngineCapability.STREAMING_STRATEGY,
    )
    val supportsTcpPriority = BuiltinEngineDescriptors.isCapabilitySupported(
        settings.torrentEngine,
        EngineCapability.TCP_PRIORITY,
    )
    val supportsFullIpv6Policy = BuiltinEngineDescriptors.isCapabilitySupported(
        settings.torrentEngine,
        EngineCapability.IPV6_POLICY,
    )

    SettingsTonalCard {
        SettingsClickableRow(
            title = "全局最大连接数",
            subtitle = "最多 ${settings.maxConnections} 个连接",
            trailingContentDescription = "配置最大连接数",
            onClick = onEditMaxConnections,
        )

        SettingsDivider()

        SettingsClickableRow(
            title = "流媒体读取策略",
            subtitle = streamingStrategyShortLabel(settings.streamingStrategy),
            subtitleMaxLines = 1,
            scopeBadge = if (!supportsStreamingStrategy) SettingsScope.ENGINE_IGNORED else null,
            extraCaption = if (!supportsStreamingStrategy) "当前引擎暂不支持" else null,
            extraCaptionColor = MaterialTheme.colorScheme.onSurfaceVariant,
            trailingContentDescription = "配置流媒体读取策略",
            onClick = onEditStreamingStrategy,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "WebSeed 加速",
            subtitle = "使用 HTTP 镜像辅助加速",
            checked = settings.webSeedEnabled,
            onCheckedChange = onToggleWebSeed,
        )

        SettingsDivider()

        SettingsClickableRow(
            title = "云端加速根地址",
            subtitle = settings.cloudSeedBaseUrl.ifBlank { "未配置" },
            subtitleColor = if (settings.cloudSeedBaseUrl.isNotBlank()) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            subtitleMaxLines = 1,
            trailingContentDescription = "配置云端加速源",
            onClick = onEditCloudSeed,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "TCP 优先",
            subtitle = "减少弱网波动",
            checked = settings.preferTcpSpeed,
            onCheckedChange = onTogglePreferTcpSpeed,
            scopeBadge = if (!supportsTcpPriority) SettingsScope.ENGINE_IGNORED else null,
            caption = if (!supportsTcpPriority) "当前引擎暂不支持" else null,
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
            title = "强制协议加密",
            subtitle = "仅接受加密连接",
            checked = settings.forceEncryption,
            onCheckedChange = onToggleForceEncryption,
        )

        SettingsDivider()

        val statusDetail = if (supportsFullIpv6Policy) {
            buildString {
                append(ipv6ModeShortLabel(settings.ipv6Mode))
                append(" · ")
                append(networkDiagnostics.detectedGlobalIpv6 ?: networkDiagnostics.ipv6ProbeReason)
            }
        } else {
            ipv6ModeShortLabel(settings.ipv6Mode)
        }
        val ipv6ExtraCaption = if (supportsFullIpv6Policy) {
            networkDiagnostics.listenInterfaces.takeIf { it.isNotBlank() }?.let { "监听 $it" }
        } else {
            "仅支持「仅 IPv4」开关"
        }
        SettingsClickableRow(
            title = "IPv6 网络策略",
            subtitle = statusDetail,
            subtitleMaxLines = 1,
            scopeBadge = if (!supportsFullIpv6Policy) SettingsScope.ENGINE_IGNORED else null,
            scopeLabel = if (!supportsFullIpv6Policy) "部分支持" else null,
            extraCaption = ipv6ExtraCaption,
            extraCaptionColor = if (supportsFullIpv6Policy) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            extraCaptionMaxLines = 1,
            trailingContentDescription = "配置 IPv6 策略",
            onClick = onEditIpv6Mode,
            onTrailingClick = onRefreshAndEditIpv6,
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

internal fun streamingStrategyShortLabel(strategy: com.mgp.app.domain.model.StreamingStrategy): String =
    when (strategy) {
        com.mgp.app.domain.model.StreamingStrategy.FAST_SUBPIECE -> "极速（推荐）"
        com.mgp.app.domain.model.StreamingStrategy.STRICT_PIECE -> "严格校验"
    }

internal fun streamingStrategyShortDesc(strategy: com.mgp.app.domain.model.StreamingStrategy): String =
    when (strategy) {
        com.mgp.app.domain.model.StreamingStrategy.FAST_SUBPIECE -> "边下边播响应更快"
        com.mgp.app.domain.model.StreamingStrategy.STRICT_PIECE -> "校验完成后再播放，更稳"
    }

internal fun ipv6ModeShortLabel(mode: com.mgp.app.domain.model.Ipv6Mode): String =
    when (mode) {
        com.mgp.app.domain.model.Ipv6Mode.AUTO -> "智能（推荐）"
        com.mgp.app.domain.model.Ipv6Mode.DUAL_STACK -> "强制双栈"
        com.mgp.app.domain.model.Ipv6Mode.IPV4_ONLY -> "仅 IPv4"
        com.mgp.app.domain.model.Ipv6Mode.IPV6_ONLY -> "仅 IPv6"
    }

internal fun ipv6ModeShortDesc(mode: com.mgp.app.domain.model.Ipv6Mode): String =
    when (mode) {
        com.mgp.app.domain.model.Ipv6Mode.AUTO -> "有可用 IPv6 时自动启用"
        com.mgp.app.domain.model.Ipv6Mode.DUAL_STACK -> "同时使用 IPv4 与 IPv6"
        com.mgp.app.domain.model.Ipv6Mode.IPV4_ONLY -> "IPv6 网络不稳时选择"
        com.mgp.app.domain.model.Ipv6Mode.IPV6_ONLY -> "仅连接 IPv6 节点"
    }
