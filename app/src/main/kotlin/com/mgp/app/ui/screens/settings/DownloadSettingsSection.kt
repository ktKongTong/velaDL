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
    SettingsTonalCard {
        SettingsClickableRow(
            title = "BT 下载引擎",
            subtitle = settings.torrentEngine.label,
            subtitleColor = MaterialTheme.colorScheme.primary,
            subtitleMaxLines = 1,
            extraCaption = settings.torrentEngine.description,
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
                    text = "超出上限的任务自动排队，避免连接数过载",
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
            title = "顺序下载（优先边下边播）",
            subtitle = "默认关闭以启用稀缺分片极速下载；点播时仍自动切回顺序优先",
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
    val engineDescriptor = BuiltinEngineDescriptors.descriptorFor(settings.torrentEngine)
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
            subtitle = "当前上限 ${settings.maxConnections} 个 Peer 连接",
            trailingContentDescription = "配置最大连接数",
            onClick = onEditMaxConnections,
        )

        SettingsDivider()

        SettingsClickableRow(
            title = "流媒体读取策略",
            subtitle = "${settings.streamingStrategy.label} · ${settings.streamingStrategy.description}",
            subtitleMaxLines = 2,
            scopeBadge = if (!supportsStreamingStrategy) SettingsScope.ENGINE_IGNORED else null,
            extraCaption = if (!supportsStreamingStrategy) {
                "当前引擎 (${engineDescriptor.shortLabel}) 会忽略此策略，切换至支持该能力的引擎后生效"
            } else {
                null
            },
            extraCaptionColor = MaterialTheme.colorScheme.onSurfaceVariant,
            trailingContentDescription = "配置流媒体读取策略",
            onClick = onEditStreamingStrategy,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "启用 WebSeed / HTTP 加速源",
            subtitle = "自动注入磁力 ws= 镜像并启用云端 HTTP Range 极速 Seek",
            checked = settings.webSeedEnabled,
            onCheckedChange = onToggleWebSeed,
        )

        SettingsDivider()

        SettingsClickableRow(
            title = "全局云端 / WebSeed 根地址",
            subtitle = settings.cloudSeedBaseUrl.ifBlank { "未配置（可绑定自建 NAS / AList / WebDAV 镜像根地址）" },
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
            title = "TCP 优先并发调度",
            subtitle = "关闭 uTP 丢包对 TCP 下载速率的连带限流（推荐开启）",
            checked = settings.preferTcpSpeed,
            onCheckedChange = onTogglePreferTcpSpeed,
            scopeBadge = if (!supportsTcpPriority) SettingsScope.ENGINE_IGNORED else null,
            caption = if (!supportsTcpPriority) {
                "当前引擎 (${engineDescriptor.shortLabel}) 会忽略此开关，切换至支持该能力的引擎后生效"
            } else {
                null
            },
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "启用 uTP 协议",
            subtitle = "默认关闭以走纯 TCP 极速（对齐 aria2）；NAT 穿透困难时可开启",
            checked = settings.enableUtp,
            onCheckedChange = onToggleEnableUtp,
        )

        SettingsDivider()

        SettingsToggleRow(
            title = "强制协议加密（抗限速）",
            subtitle = "部分运营商对明文 BT 限速时开启；默认自动协商兼容更多节点",
            checked = settings.forceEncryption,
            onCheckedChange = onToggleForceEncryption,
        )

        SettingsDivider()

        val statusDetail = buildString {
            append(settings.ipv6Mode.label)
            append(" · ")
            append(networkDiagnostics.detectedGlobalIpv6 ?: networkDiagnostics.ipv6ProbeReason)
        }
        val ipv6ExtraCaption = buildList {
            networkDiagnostics.listenInterfaces.takeIf { it.isNotBlank() }?.let { add("监听 $it") }
            if (!supportsFullIpv6Policy) {
                add("当前引擎 (${engineDescriptor.shortLabel}) 仅区分「仅 IPv4」与开启，无双栈探测与监听接口控制")
            }
        }.joinToString("\n").ifEmpty { null }
        SettingsClickableRow(
            title = "IPv6 网络策略",
            subtitle = statusDetail,
            subtitleMaxLines = 2,
            scopeBadge = if (!supportsFullIpv6Policy) SettingsScope.ENGINE_IGNORED else null,
            scopeLabel = if (!supportsFullIpv6Policy) "部分支持" else null,
            extraCaption = ipv6ExtraCaption,
            extraCaptionColor = if (supportsFullIpv6Policy) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            extraCaptionMaxLines = 3,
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
                    text = "恢复高速默认",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
