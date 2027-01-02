package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginArtifact
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginIndexEntry
import dev.koft.veladl.data.engineplugin.EnginePluginInstallResult
import dev.koft.veladl.data.engineplugin.EnginePluginVersionEntry
import dev.koft.veladl.data.engineplugin.InstalledEnginePlugin
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.engine.plugin.ENGINE_PLUGIN_API_VERSION
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismSurfaceLevel
import dev.koft.veladl.ui.components.RemotePluginIcon
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.prismSurfaceColor
import dev.koft.veladl.ui.screens.isValidHttpUrl
import kotlinx.coroutines.launch

private enum class EngineIndexStatus {
    NOT_INSTALLED,
    UPDATE_AVAILABLE,
    PENDING_RESTART,
    UP_TO_DATE,
    LOCAL_NEWER,
    INCOMPATIBLE_API,
    UNSUPPORTED_PLATFORM,
}

private data class EngineIndexRowItem(
    val entry: EnginePluginIndexEntry,
    val targetVersion: EnginePluginVersionEntry,
    val targetArtifact: EnginePluginArtifact?,
    val versions: List<EnginePluginVersionEntry>,
    val installed: InstalledEnginePlugin?,
    val status: EngineIndexStatus,
)

/**
 * Full-page Prism engine plugin manager backed by the built-in permanent index URL
 * for one-click install/update.
 */
@Composable
internal fun EnginePluginsDetailScreen(
    plugins: List<InstalledEnginePlugin>,
    restartRequired: Boolean,
    hostTarget: EngineHostTarget,
    onFetchIndex: suspend (String) -> Result<EnginePluginIndexDocument>,
    onInstallFromIndex: suspend (EnginePluginIndexEntry, EnginePluginVersionEntry?) -> Result<EnginePluginInstallResult>,
    onInstallFromUrl: suspend (String) -> Result<EnginePluginInstallResult>,
    onInstallFromBytes: suspend (ByteArray, String) -> Result<EnginePluginInstallResult>,
    onRemove: (String) -> Unit,
    onRestartApp: () -> Unit,
    onBack: () -> Unit,
) {
    val actions = LocalPlatformActions.current
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    val indexUrl = VelaAppBuildInfo.current.enginePluginIndexUrl

    var loading by remember { mutableStateOf(false) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var installingVersion by remember { mutableStateOf<String?>(null) }
    var isRestarting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var document by remember { mutableStateOf<EnginePluginIndexDocument?>(null) }

    var showAddSheet by remember { mutableStateOf(false) }
    var inspectingItem by remember { mutableStateOf<EngineIndexRowItem?>(null) }
    var pendingRemove by remember { mutableStateOf<InstalledEnginePlugin?>(null) }
    var inspectingError by remember { mutableStateOf<InstalledEnginePlugin?>(null) }
    var pendingSwitch by remember { mutableStateOf<Pair<EngineIndexRowItem, EnginePluginVersionEntry>?>(null) }

    fun refresh() {
        if (loading) return
        loading = true
        errorText = null
        scope.launch {
            onFetchIndex(indexUrl)
                .onSuccess { doc ->
                    document = doc
                    errorText = null
                }
                .onFailure { err ->
                    document = null
                    errorText = err.message ?: "获取插件列表失败"
                }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        refresh()
    }

    val installedById = remember(plugins) { plugins.associateBy { it.id } }

    val indexItems = remember(document, installedById, hostTarget) {
        val hostVersionCode = VelaAppBuildInfo.current.versionCode
        document?.plugins.orEmpty()
            .sortedBy { it.name.lowercase() }
            .mapNotNull { entry ->
                val versions = entry.effectiveVersions()
                val recommended = entry.recommendedVersion(
                    hostApiVersion = ENGINE_PLUGIN_API_VERSION,
                    hostVersionCode = hostVersionCode,
                    hostTarget = hostTarget,
                )
                val targetVersion = recommended ?: versions.firstOrNull() ?: return@mapNotNull null
                val targetArtifact = targetVersion.resolveArtifact(hostTarget)
                val apiOk = entry.isApiAndAppCompatible(targetVersion, ENGINE_PLUGIN_API_VERSION, hostVersionCode)
                val local = installedById[entry.id]
                val localVersion = local?.pendingVersion ?: local?.version
                val status = when {
                    recommended == null && !apiOk -> EngineIndexStatus.INCOMPATIBLE_API
                    recommended == null && targetArtifact == null -> EngineIndexStatus.UNSUPPORTED_PLATFORM
                    recommended == null -> EngineIndexStatus.INCOMPATIBLE_API
                    local == null || local.pendingRemoval -> EngineIndexStatus.NOT_INSTALLED
                    else -> {
                        val cmp = PluginIndexClient.comparePluginVersions(targetVersion.version, localVersion.orEmpty())
                        when {
                            cmp > 0 -> EngineIndexStatus.UPDATE_AVAILABLE
                            cmp == 0 && (local.pendingUpdate || local.pendingVersion != null) ->
                                EngineIndexStatus.PENDING_RESTART
                            cmp < 0 -> EngineIndexStatus.LOCAL_NEWER
                            else -> EngineIndexStatus.UP_TO_DATE
                        }
                    }
                }
                EngineIndexRowItem(
                    entry = entry,
                    targetVersion = targetVersion,
                    targetArtifact = targetArtifact,
                    versions = versions,
                    installed = local,
                    status = status,
                )
            }
    }

    fun installVersionFromIndex(item: EngineIndexRowItem, targetVersion: EnginePluginVersionEntry) {
        if (installingId != null) return
        val localVer = item.installed?.takeIf { !it.pendingRemoval }?.let { it.pendingVersion ?: it.version }
        val actionLabel = when {
            localVer == null -> "安装"
            PluginIndexClient.comparePluginVersions(targetVersion.version, localVer) > 0 -> "更新"
            PluginIndexClient.comparePluginVersions(targetVersion.version, localVer) < 0 -> "切换"
            else -> "重装"
        }
        installingId = item.entry.id
        installingVersion = targetVersion.version
        scope.launch {
            onInstallFromIndex(item.entry, targetVersion)
                .onSuccess { res ->
                    toast?.show("已${actionLabel} ${res.name} v${res.version}，重启后生效")
                }
                .onFailure { err ->
                    toast?.show(err.message ?: "安装失败")
                }
            installingId = null
            installingVersion = null
        }
    }

    fun installFromIndex(item: EngineIndexRowItem) = installVersionFromIndex(item, item.targetVersion)

    AppDetailScaffold(
        title = "引擎插件",
        onBack = onBack,
        actions = { backdrop ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidButton(
                    backdrop = backdrop,
                    enabled = !loading,
                    contentDescription = "刷新",
                    onClick = { refresh() },
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                LiquidButton(
                    backdrop = backdrop,
                    contentDescription = "手动添加",
                    onClick = { showAddSheet = true },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
    ) { topContentPadding, _ ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useTwoColumns = maxWidth >= 600.dp

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(top = topContentPadding + 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (restartRequired) {
                    item(key = "restart_banner") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = PrismSpacing.pageMargin),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "引擎插件变更将在重启应用后生效",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                FilledTonalButton(
                                    onClick = {
                                        if (!isRestarting) {
                                            isRestarting = true
                                            onRestartApp()
                                        }
                                    },
                                    enabled = !isRestarting,
                                    shape = CircleShape,
                                ) {
                                    if (isRestarting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Rounded.RestartAlt,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isRestarting) "重启中…" else "立即重启", maxLines = 1)
                                }
                            }
                        }
                    }
                }

                item(key = "installed_section") {
                    PrismSection(
                        title = "已安装",
                        isFirst = !restartRequired,
                        footer = if (plugins.isEmpty()) "默认使用内置 libtorrent4j 引擎。" else null,
                    ) {
                        if (plugins.isEmpty()) {
                            actionRow(
                                title = "尚未安装外部引擎插件",
                                showChevron = false,
                                leading = {
                                    Icon(
                                        imageVector = Icons.Rounded.Extension,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                            )
                        } else {
                            plugins.forEach { plugin ->
                                val statusText = when {
                                    plugin.pendingRemoval -> "重启后移除"
                                    plugin.loadError != null -> "加载失败：${plugin.loadError}（请更新至兼容包）"
                                    plugin.pendingUpdate -> "v${plugin.version} · 待重启生效"
                                    plugin.pendingVersion != null -> "v${plugin.pendingVersion} · 重启后生效"
                                    plugin.loaded -> "v${plugin.activeVersion ?: plugin.version} · 已生效"
                                    else -> "v${plugin.version}"
                                }
                                actionRow(
                                    title = plugin.name,
                                    subtitle = statusText,
                                    showChevron = plugin.loadError != null,
                                    onClick = if (plugin.loadError != null) {
                                        { inspectingError = plugin }
                                    } else {
                                        null
                                    },
                                    leading = {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (plugin.loadError != null) {
                                                        MaterialTheme.colorScheme.errorContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Extension,
                                                contentDescription = null,
                                                tint = if (plugin.loadError != null) {
                                                    MaterialTheme.colorScheme.onErrorContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                },
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    },
                                    trailing = if (!plugin.pendingRemoval) {
                                        {
                                            IconButton(onClick = { pendingRemove = plugin }) {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = "移除插件",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "index_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PrismSpacing.pageMargin)
                            .padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (indexItems.isNotEmpty()) "插件列表 (${indexItems.size})" else "插件列表",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }

                when {
                    loading && indexItems.isEmpty() -> {
                        item(key = "index_loading") {
                            EngineIndexStatusCard(
                                modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp,
                                )
                                Text(
                                    text = "正在加载插件列表…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    errorText != null -> {
                        item(key = "index_error") {
                            EngineIndexStatusCard(
                                modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(28.dp),
                                )
                                Text(
                                    text = errorText.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                FilledTonalButton(
                                    onClick = { refresh() },
                                    shape = CircleShape,
                                ) { Text("重试", maxLines = 1) }
                            }
                        }
                    }

                    indexItems.isEmpty() -> {
                        item(key = "index_empty") {
                            EngineIndexStatusCard(
                                modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                            ) {
                                Text(
                                    text = "暂无可用引擎插件",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    else -> {
                        engineIndexCards(
                            items = indexItems,
                            useTwoColumns = useTwoColumns,
                            installingId = installingId,
                            onRowClick = { inspectingItem = it },
                            onActionClick = { installFromIndex(it) },
                        )
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddEnginePluginSheet(
            onPickLocalFile = {
                showAddSheet = false
                actions.pickEnginePluginFile { picked ->
                    if (picked != null && installingId == null) {
                        scope.launch {
                            installingId = "__local__"
                            onInstallFromBytes(picked.bytes, picked.name)
                                .onSuccess { res ->
                                    toast?.show("已安装 ${res.name} v${res.version}，重启应用后生效")
                                }
                                .onFailure { err ->
                                    toast?.show(err.message ?: "安装失败")
                                }
                            installingId = null
                        }
                    }
                }
            },
            onInstallUrl = { url, onDone ->
                scope.launch {
                    installingId = "__url__"
                    onInstallFromUrl(url)
                        .onSuccess { res ->
                            toast?.show("已安装 ${res.name} v${res.version}，重启应用后生效")
                            onDone(true, null)
                        }
                        .onFailure { err ->
                            onDone(false, err.message ?: "下载或安装失败")
                        }
                    installingId = null
                }
            },
            onDismiss = { showAddSheet = false },
        )
    }

    inspectingItem?.let { current ->
        val liveItem = indexItems.firstOrNull { it.entry.id == current.entry.id } ?: current
        EnginePluginIndexDetailSheet(
            item = liveItem,
            hostTarget = hostTarget,
            isInstalling = installingId == liveItem.entry.id,
            installingVersion = if (installingId == liveItem.entry.id) installingVersion else null,
            busy = installingId != null,
            onInstallOrUpdate = { installFromIndex(liveItem) },
            onSelectVersion = { versionEntry ->
                val localVer = liveItem.installed
                    ?.takeIf { !it.pendingRemoval }
                    ?.let { it.pendingVersion ?: it.version }
                if (localVer != null && PluginIndexClient.comparePluginVersions(versionEntry.version, localVer) < 0) {
                    pendingSwitch = liveItem to versionEntry
                } else {
                    installVersionFromIndex(liveItem, versionEntry)
                }
            },
            onRequestRemove = {
                liveItem.installed?.let { installed ->
                    inspectingItem = null
                    pendingRemove = installed
                }
            },
            onDismiss = { inspectingItem = null },
        )
    }

    pendingSwitch?.let { (item, targetVersion) ->
        AlertDialog(
            onDismissRequest = { pendingSwitch = null },
            title = { Text("切换到 v${targetVersion.version}") },
            text = { Text("将从当前版本切换到旧版本 v${targetVersion.version}，重启应用后生效，插件配置将保留。") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingSwitch = null
                        installVersionFromIndex(item, targetVersion)
                    },
                ) { Text("确认切换") }
            },
            dismissButton = {
                TextButton(onClick = { pendingSwitch = null }) { Text("取消") }
            },
        )
    }

    inspectingError?.let { plugin ->
        val errMessage = plugin.loadError.orEmpty()
        AlertDialog(
            onDismissRequest = { inspectingError = null },
            title = { Text("${plugin.name} 加载失败") },
            text = {
                Text(
                    text = errMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.copyText(text = errMessage, label = "${plugin.id} error")
                        toast?.show("已复制错误信息")
                        inspectingError = null
                    },
                ) { Text("复制错误") }
            },
            dismissButton = {
                TextButton(onClick = { inspectingError = null }) { Text("关闭") }
            },
        )
    }

    pendingRemove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("移除 ${target.name}") },
            text = { Text("移除操作将在重启应用后生效，确认继续？") },
            confirmButton = {
                Button(
                    onClick = {
                        onRemove(target.id)
                        pendingRemove = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("移除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("取消") }
            },
        )
    }
}

private fun LazyListScope.engineIndexCards(
    items: List<EngineIndexRowItem>,
    useTwoColumns: Boolean,
    installingId: String?,
    onRowClick: (EngineIndexRowItem) -> Unit,
    onActionClick: (EngineIndexRowItem) -> Unit,
) {
    val busy = installingId != null
    if (useTwoColumns) {
        val pairs = items.chunked(2)
        items(items = pairs, key = { row -> "eng_pair_${row.first().entry.id}" }) { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PrismSpacing.pageMargin),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { item ->
                    EngineIndexCard(
                        item = item,
                        isInstalling = installingId == item.entry.id,
                        busy = busy,
                        onClick = { onRowClick(item) },
                        onActionClick = { onActionClick(item) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    } else {
        items(items = items, key = { item -> "eng_${item.entry.id}" }) { item ->
            EngineIndexCard(
                item = item,
                isInstalling = installingId == item.entry.id,
                busy = busy,
                onClick = { onRowClick(item) },
                onActionClick = { onActionClick(item) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PrismSpacing.pageMargin),
            )
        }
    }
}

@Composable
private fun EngineIndexCard(
    item: EngineIndexRowItem,
    isInstalling: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = item.entry
    val targetVersion = item.targetVersion
    val localVer = item.installed?.pendingVersion ?: item.installed?.version
    val versionLabel = if (item.status == EngineIndexStatus.UPDATE_AVAILABLE && localVer != null) {
        "v$localVer → v${targetVersion.version}"
    } else {
        "v${targetVersion.version}"
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = prismSurfaceColor(PrismSurfaceLevel.card),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RemotePluginIcon(
                name = entry.name,
                iconUrl = entry.iconUrl,
                localPlugin = null,
                modifier = Modifier.size(40.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = versionLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = when (item.status) {
                            EngineIndexStatus.UPDATE_AVAILABLE -> MaterialTheme.colorScheme.primary
                            EngineIndexStatus.INCOMPATIBLE_API -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        },
                        maxLines = 1,
                        softWrap = false,
                    )
                    val displaySize = item.targetArtifact?.size ?: targetVersion.size
                    if (displaySize > 0L) {
                        Text(
                            text = formatBytes(displaySize),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (entry.description.isNotBlank()) {
                    Text(
                        text = entry.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when {
                isInstalling -> Box(
                    modifier = Modifier.size(width = 62.dp, height = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }

                item.status == EngineIndexStatus.UPDATE_AVAILABLE -> Button(
                    onClick = onActionClick,
                    enabled = !busy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("更新", style = MaterialTheme.typography.labelMedium, maxLines = 1) }

                item.status == EngineIndexStatus.NOT_INSTALLED -> FilledTonalButton(
                    onClick = onActionClick,
                    enabled = !busy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("安装", style = MaterialTheme.typography.labelMedium, maxLines = 1) }

                item.status == EngineIndexStatus.PENDING_RESTART -> Text(
                    text = "待重启",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )

                item.status == EngineIndexStatus.INCOMPATIBLE_API -> Text(
                    text = "不兼容",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )

                item.status == EngineIndexStatus.UNSUPPORTED_PLATFORM -> Text(
                    text = "未适配",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )

                item.status == EngineIndexStatus.LOCAL_NEWER -> Text(
                    text = "较新",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )

                else -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(horizontal = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "已安装",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun EngineIndexStatusCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = prismSurfaceColor(PrismSurfaceLevel.card),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun AddEnginePluginSheet(
    onPickLocalFile: () -> Unit,
    onInstallUrl: (String, (Boolean, String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var installing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val trimmedUrl = url.trim()
    val urlValid = isValidHttpUrl(trimmedUrl)
    val showFormatError = trimmedUrl.isNotEmpty() && !urlValid

    fun submitUrl() {
        if (installing || !urlValid) return
        installing = true
        errorText = null
        onInstallUrl(trimmedUrl) { ok, err ->
            installing = false
            if (ok) onDismiss() else errorText = err
        }
    }

    AppBottomSheet(
        onDismissRequest = { if (!installing) onDismiss() },
        onLeadingClick = { if (!installing) onDismiss() },
        title = "手动添加引擎插件",
    ) {
        PrismSection(title = "本地导入", isFirst = true) {
            actionRow(
                title = "从本地文件导入",
                subtitle = "选择 .zip 引擎插件包",
                showChevron = true,
                enabled = !installing,
                leading = {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
                onClick = onPickLocalFile,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        PrismSection(
            title = "从链接安装",
            footer = when {
                errorText != null -> errorText
                showFormatError -> "请输入 http:// 或 https:// 开头的插件包链接"
                else -> "支持最大 64 MB 的 .zip 引擎插件包，安装后需重启应用生效"
            },
            footerColor = if (errorText != null || showFormatError) {
                MaterialTheme.colorScheme.error
            } else {
                null
            },
        ) {
            textFieldRow(
                title = "下载链接",
                value = url,
                placeholder = "https://…/engine-plugin.zip",
                isUrl = true,
                isError = errorText != null || showFormatError,
                showClearButton = !installing && url.isNotEmpty(),
                onImeAction = ::submitUrl,
                onValueChange = {
                    if (!installing) {
                        url = it
                        errorText = null
                    }
                },
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Button(
            onClick = ::submitUrl,
            enabled = !installing && urlValid,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin)
                .height(46.dp),
        ) {
            if (installing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("正在下载并校验…", maxLines = 1, softWrap = false)
            } else {
                Text("安装插件", maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun EnginePluginIndexDetailSheet(
    item: EngineIndexRowItem,
    hostTarget: EngineHostTarget,
    isInstalling: Boolean,
    installingVersion: String?,
    busy: Boolean,
    onInstallOrUpdate: () -> Unit,
    onSelectVersion: (EnginePluginVersionEntry) -> Unit,
    onRequestRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val toast = LocalAppToastController.current
    val entry = item.entry
    val target = item.targetVersion
    val targetArtifact = item.targetArtifact
    val localVersion = item.installed?.takeIf { !it.pendingRemoval }?.let { it.pendingVersion ?: it.version }
    val safeDocsUrl = entry.docsUrl.trim().takeIf { isValidHttpUrl(it) }
    val hostVersionCode = VelaAppBuildInfo.current.versionCode
    val showVersionsSection = item.versions.size > 1 ||
        item.versions.any { it.changelog.isNotBlank() || it.minAppVersionCode != null }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = entry.name,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RemotePluginIcon(
                    name = entry.name,
                    iconUrl = entry.iconUrl,
                    localPlugin = null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(56.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = entry.id,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (entry.description.isNotBlank()) {
                Text(
                    text = entry.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        PrismSection(title = "信息", isFirst = false) {
            actionRow(title = "仓库版本", value = "v${target.version}", showChevron = false)
            item.installed?.let { local ->
                actionRow(
                    title = "本地版本",
                    value = "v${local.pendingVersion ?: local.version}",
                    showChevron = false,
                )
            }
            actionRow(title = "目标平台", value = hostTarget.primaryTarget, showChevron = false)
            val artifactSize = targetArtifact?.size ?: target.size
            if (artifactSize > 0L) {
                actionRow(title = "包体积", value = formatBytes(artifactSize), showChevron = false)
            }
            val artifactSha = (targetArtifact?.sha256 ?: target.sha256).trim()
            if (artifactSha.isNotBlank()) {
                actionRow(title = "SHA-256", value = artifactSha.take(12), showChevron = false)
            }
            if (safeDocsUrl != null) {
                actionRow(
                    title = entry.docsLabel.trim().ifBlank { "查看文档" },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    onClick = {
                        runCatching { uriHandler.openUri(safeDocsUrl) }
                            .onFailure { toast?.show("无法打开文档链接") }
                    },
                )
            }
        }

        if (showVersionsSection) {
            Spacer(modifier = Modifier.height(14.dp))
            PrismSection(title = "历史版本", isFirst = false) {
                item.versions.forEach { ver ->
                    val verArtifact = ver.resolveArtifact(hostTarget)
                    val apiOk = entry.isApiAndAppCompatible(
                        target = ver,
                        hostApiVersion = ENGINE_PLUGIN_API_VERSION,
                        hostVersionCode = hostVersionCode,
                    )
                    val compatible = apiOk && verArtifact != null
                    val isCurrent = localVersion == ver.version &&
                        item.installed.pendingUpdate != true &&
                        item.installed.pendingVersion == null
                    val isPending = localVersion == ver.version &&
                        (item.installed.pendingUpdate == true || item.installed.pendingVersion != null)
                    val isRecommended = ver.version == target.version && compatible
                    val isThisInstalling = isInstalling && installingVersion == ver.version
                    val metaParts = buildList {
                        if (isCurrent) add("当前")
                        if (isPending) add("待重启")
                        if (isRecommended && !isCurrent && !isPending) add("推荐")
                        if (!compatible) {
                            val minCode = ver.minAppVersionCode ?: entry.minAppVersionCode
                            val effApi = ver.apiVersion ?: entry.apiVersion
                            if (effApi != null && effApi != ENGINE_PLUGIN_API_VERSION) {
                                add("API 不兼容")
                            } else if (minCode != null && hostVersionCode < minCode) {
                                add("需更高版本 ($minCode)")
                            } else if (verArtifact == null) {
                                add("不支持当前平台")
                            } else {
                                add("不兼容")
                            }
                        }
                        val verSize = verArtifact?.size ?: ver.size
                        if (verSize > 0L) add(formatBytes(verSize))
                        if (ver.releasedAt.isNotBlank()) add(ver.releasedAt.take(10))
                    }
                    val subtitle = buildList {
                        if (metaParts.isNotEmpty()) add(metaParts.joinToString(" · "))
                        if (ver.changelog.isNotBlank()) add(ver.changelog.trim())
                    }.joinToString("\n").ifBlank { null }
                    val isDowngrade = localVersion != null &&
                        PluginIndexClient.comparePluginVersions(ver.version, localVersion) < 0
                    val actionText = when {
                        localVersion == null -> "安装"
                        isDowngrade -> "回滚"
                        else -> "更新"
                    }

                    actionRow(
                        title = "v${ver.version}",
                        subtitle = subtitle,
                        showChevron = false,
                        enabled = compatible,
                        trailing = when {
                            isThisInstalling -> {
                                {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }

                            isCurrent -> {
                                {
                                    Text(
                                        text = "当前",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                        maxLines = 1,
                                    )
                                }
                            }

                            isPending -> {
                                {
                                    Text(
                                        text = "待重启",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                }
                            }

                            !compatible -> {
                                {
                                    Text(
                                        text = if (!apiOk) "不兼容" else "未适配",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (!apiOk) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }

                            else -> {
                                {
                                    FilledTonalButton(
                                        onClick = { onSelectVersion(ver) },
                                        enabled = !busy && !isInstalling,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text(
                                            text = actionText,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.status == EngineIndexStatus.NOT_INSTALLED ||
                item.status == EngineIndexStatus.UPDATE_AVAILABLE
            ) {
                Button(
                    onClick = onInstallOrUpdate,
                    enabled = !busy && !isInstalling,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    if (isInstalling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (item.status == EngineIndexStatus.UPDATE_AVAILABLE) "更新到 v${target.version}" else "安装插件",
                    )
                }
            }
            if (item.installed != null && !item.installed.pendingRemoval) {
                TextButton(
                    onClick = onRequestRemove,
                    enabled = !busy && !isInstalling,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("移除插件")
                }
            }
        }
    }
}
