package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Upload
import dev.koft.veladl.data.remote.AppProxyConfig
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.engine.EngineCapability
import dev.koft.veladl.engine.EngineDescriptor
import dev.koft.veladl.player.InstalledVideoPlayer
import dev.koft.veladl.ui.components.AppBottomSheet
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow

@Composable
internal fun GeneralSectionCard(
    settings: AppSettings,
    onOpenSources: () -> Unit,
    onEditSearchProxy: () -> Unit,
) {
    val proxySummary = remember(settings.searchProxyUrl) {
        (AppProxyConfig.parse(settings.searchProxyUrl) ?: AppProxyConfig.DIRECT).toSummaryLabel()
    }

    SettingsTonalCard {
        SettingsValueRow(
            title = "搜索源",
            icon = Icons.Rounded.TravelExplore,
            value = if (settings.sources.size == 1) settings.sources.first().name else "${settings.sources.size} 个插件",
            onClick = onOpenSources,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "代理",
            icon = Icons.Rounded.Public,
            value = proxySummary,
            onClick = onEditSearchProxy,
        )
    }
}

@Composable
internal fun PlaybackSectionCard(
    settings: AppSettings,
    preferredPlayerLabel: String,
    showBuiltinPlayerToggle: Boolean = true,
    onToggleUseBuiltinPlayer: (Boolean) -> Unit,
    onEditPreferredPlayer: () -> Unit,
    onOpenSubtitles: () -> Unit,
) {
    SettingsTonalCard {
        if (showBuiltinPlayerToggle) {
            SettingsToggleRow(
                title = "内置播放器",
                icon = Icons.Rounded.SmartDisplay,
                subtitle = "支持长按倍速、滑动变速、画中画与外挂字幕",
                checked = settings.useBuiltinPlayer,
                onCheckedChange = onToggleUseBuiltinPlayer,
            )

            SettingsDivider(insetStartDp = 52)

            SettingsValueRow(
                title = "字幕",
                icon = Icons.Rounded.Subtitles,
                onClick = onOpenSubtitles,
            )

            SettingsDivider(insetStartDp = 52)
        }

        SettingsValueRow(
            title = "默认外置播放器",
            icon = Icons.Rounded.PlayCircle,
            value = preferredPlayerLabel,
            onClick = onEditPreferredPlayer,
        )
    }
}

@Composable
internal fun PreferredPlayerSheet(
    currentPackage: String,
    installedPlayers: List<InstalledVideoPlayer>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "默认外置播放器",
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
        ) {
            item {
                PreferredPlayerOptionRow(
                    title = "每次询问",
                    subtitle = "由系统选择器决定播放应用",
                    selected = currentPackage.isBlank(),
                    onClick = { onSelect("") },
                )
            }
            itemsIndexed(installedPlayers, key = { _, item -> item.packageName }) { _, info ->
                SettingsDivider(insetStartDp = 12)
                PreferredPlayerOptionRow(
                    title = info.label,
                    subtitle = info.packageName,
                    selected = currentPackage == info.packageName,
                    onClick = { onSelect(info.packageName) },
                )
            }
        }
    }
}

@Composable
private fun PreferredPlayerOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "已选中",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun DownloadSectionCard(
    settings: AppSettings,
    activeEngineDescriptor: EngineDescriptor?,
    installedEnginePluginCount: Int,
    engineRestartRequired: Boolean,
    engineHasLoadError: Boolean = false,
    hasAllFilesAccess: Boolean,
    showStorageModeSwitch: Boolean = true,
    showCellularLimit: Boolean = true,
    onEditTorrentEngine: (Rect) -> Unit,
    onOpenEnginePlugins: () -> Unit,
    onEditStorageLocation: (Rect) -> Unit,
    onRequestStoragePermission: () -> Unit,
    onEditMaxConcurrent: () -> Unit,
    onEditDownloadLimit: () -> Unit,
    onEditUploadLimit: () -> Unit,
    onEditCellularDownloadLimit: () -> Unit,
) {
    val needsPermissionBanner =
        settings.storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess

    var engineAnchor by remember { mutableStateOf(Rect.Zero) }
    var storageAnchor by remember { mutableStateOf(Rect.Zero) }
    SettingsTonalCard {
        SettingsValueRow(
            title = "下载引擎",
            icon = Icons.Rounded.Memory,
            value = activeEngineDescriptor?.displayName ?: settings.torrentEngineId,
            modifier = Modifier.onGloballyPositioned { engineAnchor = it.boundsInRoot() },
            onClick = { onEditTorrentEngine(engineAnchor) },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "引擎插件",
            icon = Icons.Rounded.Extension,
            value = when {
                engineRestartRequired -> "待重启生效"
                engineHasLoadError -> "加载失败"
                installedEnginePluginCount > 0 -> "$installedEnginePluginCount 个已安装"
                else -> "导入 .zip"
            },
            valueColor = when {
                engineRestartRequired -> MaterialTheme.colorScheme.primary
                engineHasLoadError -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            onClick = onOpenEnginePlugins,
        )

        if (showStorageModeSwitch) {
            SettingsDivider(insetStartDp = 52)

            SettingsValueRow(
                title = "保存位置",
                icon = Icons.Rounded.FolderOpen,
                value = storageModeShortLabel(settings.storageMode),
                subtitle = if (needsPermissionBanner) "未授权，暂存私有目录 · 点此授权" else null,
                subtitleColor = MaterialTheme.colorScheme.error,
                modifier = Modifier.onGloballyPositioned { storageAnchor = it.boundsInRoot() },
                onClick = if (needsPermissionBanner) onRequestStoragePermission else ({ onEditStorageLocation(storageAnchor) }),
            )
        }

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "同时下载数",
            icon = Icons.Rounded.Layers,
            value = "${settings.maxConcurrentDownloads}",
            onClick = onEditMaxConcurrent,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "下载限速",
            icon = Icons.Rounded.Download,
            value = formatRateLimitLabel(settings.downloadLimitKbps),
            onClick = onEditDownloadLimit,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "上传限速",
            icon = Icons.Rounded.Upload,
            value = formatRateLimitLabel(settings.uploadLimitKbps),
            onClick = onEditUploadLimit,
        )

        if (showCellularLimit) {
            SettingsDivider(insetStartDp = 52)

            SettingsValueRow(
                title = "移动网络下载限制",
                icon = Icons.Rounded.SignalCellularAlt,
                value = formatCellularLimitLabel(settings.cellularDownloadLimitMb),
                onClick = onEditCellularDownloadLimit,
            )
        }
    }
}

@Composable
internal fun NetworkDiscoverySectionCard(
    settings: AppSettings,
    activeEngineDescriptor: EngineDescriptor?,
    dhtRunning: Boolean,
    dhtNodes: Long,
    onEditMaxConnections: () -> Unit,
    onToggleIpv6: (Boolean) -> Unit,
    onTogglePreferTcpSpeed: (Boolean) -> Unit,
    onToggleEnableUtp: (Boolean) -> Unit,
    onToggleForceEncryption: (Boolean) -> Unit,
    onToggleDht: (Boolean) -> Unit,
    onOpenDhtBootstrap: () -> Unit,
    onOpenTrackers: () -> Unit,
    onResetDefaults: () -> Unit,
) {
    val supportsTcpPriority = activeEngineDescriptor?.supports(
        EngineCapability.TCP_PRIORITY,
    ) ?: false
    val ipv6Enabled = settings.ipv6Mode != Ipv6Mode.IPV4_ONLY
    val bootstrapCount = settings.dhtBootstrapNodes
        .split(',')
        .count { it.trim().isNotEmpty() }

    SettingsTonalCard {
        SettingsValueRow(
            title = "最大连接数",
            icon = Icons.Rounded.Hub,
            value = "${settings.maxConnections}",
            onClick = onEditMaxConnections,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsToggleRow(
            title = "启用 IPv6",
            icon = Icons.Rounded.Public,
            checked = ipv6Enabled,
            onCheckedChange = onToggleIpv6,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsToggleRow(
            title = "TCP 优先",
            icon = Icons.Rounded.Speed,
            subtitle = if (supportsTcpPriority) null else "当前引擎暂不支持",
            checked = settings.preferTcpSpeed,
            onCheckedChange = onTogglePreferTcpSpeed,
            enabled = supportsTcpPriority,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsToggleRow(
            title = "启用 uTP",
            icon = Icons.Rounded.SwapHoriz,
            checked = settings.enableUtp,
            onCheckedChange = onToggleEnableUtp,
        )

        SettingsDivider(insetStartDp = 52)

        SettingsToggleRow(
            title = "强制加密",
            icon = Icons.Rounded.Lock,
            checked = settings.forceEncryption,
            onCheckedChange = onToggleForceEncryption,
        )

        SettingsDivider(insetStartDp = 52)

        TrackerDhtRows(
            settings = settings,
            dhtRunning = dhtRunning,
            dhtNodes = dhtNodes,
            bootstrapCount = bootstrapCount,
            onToggleDht = onToggleDht,
            onOpenDhtBootstrap = onOpenDhtBootstrap,
            onOpenTrackers = onOpenTrackers,
        )

        SettingsDivider(insetStartDp = 52)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = onResetDefaults,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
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
    DownloadStorageMode.PUBLIC_DOWNLOAD -> "Download/velaDL"
}
