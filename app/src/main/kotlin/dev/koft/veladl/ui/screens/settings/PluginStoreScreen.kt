package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.PlatformActions
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.data.plugin.LoadedPlugin
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.plugin.PluginIndexDocument
import dev.koft.veladl.data.plugin.PluginIndexEntry
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismSurfaceLevel
import dev.koft.veladl.ui.components.RemotePluginIcon
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.prismSurfaceColor
import kotlinx.coroutines.launch

private const val PLUGIN_STORE_PREFS = "vela_plugin_store"
private const val KEY_INDEX_URL = "index_url"

private enum class PluginStoreFilter(val label: String) {
    ALL("全部"),
    UPDATES("可更新"),
    AVAILABLE("未安装"),
    INSTALLED("已安装"),
}

private enum class PluginInstallStatus {
    NOT_INSTALLED,
    UPDATE_AVAILABLE,
    UP_TO_DATE,
    LOCAL_NEWER,
}

private data class PluginStoreRowItem(
    val entry: PluginIndexEntry,
    val localPlugin: LoadedPlugin?,
    val localManifest: PluginManifest?,
    val status: PluginInstallStatus,
)

private fun loadSavedIndexUrl(actions: PlatformActions): String {
    val defaultUrl = VelaAppBuildInfo.current.pluginIndexUrl
    return actions.getPreference(PLUGIN_STORE_PREFS, KEY_INDEX_URL)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: defaultUrl
}

private fun saveIndexUrl(actions: PlatformActions, url: String) {
    val defaultUrl = VelaAppBuildInfo.current.pluginIndexUrl
    val cleaned = url.trim()
    if (cleaned.isEmpty() || cleaned == defaultUrl) {
        actions.putPreference(PLUGIN_STORE_PREFS, KEY_INDEX_URL, null)
    } else {
        actions.putPreference(PLUGIN_STORE_PREFS, KEY_INDEX_URL, cleaned)
    }
}

/**
 * Full-page Prism plugin catalog backed by a static `plugins-index.json`.
 * Designed to scale gracefully across dozens/hundreds of plugins via virtualized scrolling,
 * search, status filters, grouped sections, remote icons, and responsive 2-column cards on wide screens.
 */
@Composable
internal fun PluginStoreDetailScreen(
    loadedPlugins: List<LoadedPlugin>,
    manifestsById: Map<String, PluginManifest>,
    onFetchIndex: suspend (String) -> Result<PluginIndexDocument>,
    onInstallEntry: suspend (PluginIndexEntry) -> Result<String>,
    onRemovePlugin: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalPlatformActions.current
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current

    var indexUrl by remember { mutableStateOf(loadSavedIndexUrl(context)) }
    var loading by remember { mutableStateOf(false) }
    var batchUpdating by remember { mutableStateOf(false) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var document by remember { mutableStateOf<PluginIndexDocument?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(PluginStoreFilter.ALL) }
    var showSubscriptionSheet by remember { mutableStateOf(false) }
    var inspectingItem by remember { mutableStateOf<PluginStoreRowItem?>(null) }
    var pendingRemove by remember { mutableStateOf<PluginStoreRowItem?>(null) }

    fun refresh(targetUrl: String = indexUrl) {
        if (loading) return
        loading = true
        errorText = null
        scope.launch {
            onFetchIndex(targetUrl)
                .onSuccess { doc ->
                    document = doc
                    errorText = null
                }
                .onFailure { err ->
                    // Clear stale results so failed fetches never leave clickable outdated entries.
                    document = null
                    errorText = err.message ?: "获取插件索引失败"
                }
            loading = false
        }
    }

    LaunchedEffect(indexUrl) {
        refresh(indexUrl)
    }

    val pluginsById = remember(loadedPlugins) { loadedPlugins.associateBy { it.id } }

    val allItems = remember(document, pluginsById, manifestsById) {
        document?.plugins.orEmpty()
            .sortedBy { it.name.lowercase() }
            .map { entry ->
                val localPlugin = pluginsById[entry.id]
                val localManifest = manifestsById[entry.id] ?: localPlugin?.manifest
                val status = when {
                    localManifest == null -> PluginInstallStatus.NOT_INSTALLED
                    else -> {
                        val cmp = PluginIndexClient.comparePluginVersions(entry.version, localManifest.version)
                        when {
                            cmp > 0 -> PluginInstallStatus.UPDATE_AVAILABLE
                            cmp < 0 -> PluginInstallStatus.LOCAL_NEWER
                            else -> PluginInstallStatus.UP_TO_DATE
                        }
                    }
                }
                PluginStoreRowItem(
                    entry = entry,
                    localPlugin = localPlugin,
                    localManifest = localManifest,
                    status = status,
                )
            }
    }

    val updateItems = remember(allItems) {
        allItems.filter { it.status == PluginInstallStatus.UPDATE_AVAILABLE }
    }
    val availableItems = remember(allItems) {
        allItems.filter { it.status == PluginInstallStatus.NOT_INSTALLED }
    }
    val installedItems = remember(allItems) {
        allItems.filter {
            it.status == PluginInstallStatus.UP_TO_DATE || it.status == PluginInstallStatus.LOCAL_NEWER
        }
    }

    val trimmedQuery = searchQuery.trim().lowercase()
    val filteredItems = remember(allItems, selectedFilter, trimmedQuery) {
        val byFilter = when (selectedFilter) {
            PluginStoreFilter.ALL -> allItems
            PluginStoreFilter.UPDATES -> updateItems
            PluginStoreFilter.AVAILABLE -> availableItems
            PluginStoreFilter.INSTALLED -> allItems.filter { it.localManifest != null }
        }
        if (trimmedQuery.isEmpty()) {
            byFilter
        } else {
            byFilter.filter { item ->
                item.entry.name.lowercase().contains(trimmedQuery) ||
                    item.entry.id.lowercase().contains(trimmedQuery) ||
                    item.entry.description.lowercase().contains(trimmedQuery)
            }
        }
    }

    fun installSingle(item: PluginStoreRowItem) {
        if (installingId != null || batchUpdating) return
        val isUpdate = item.status == PluginInstallStatus.UPDATE_AVAILABLE
        installingId = item.entry.id
        scope.launch {
            onInstallEntry(item.entry)
                .onSuccess { name ->
                    toast?.show("已${if (isUpdate) "更新" else "安装"}：$name")
                }
                .onFailure { err ->
                    toast?.show(err.message ?: "安装失败")
                }
            installingId = null
        }
    }

    fun updateAll() {
        if (batchUpdating || installingId != null || updateItems.isEmpty()) return
        batchUpdating = true
        scope.launch {
            var okCount = 0
            var failCount = 0
            for (item in updateItems) {
                installingId = item.entry.id
                onInstallEntry(item.entry)
                    .onSuccess { okCount += 1 }
                    .onFailure { failCount += 1 }
            }
            installingId = null
            batchUpdating = false
            toast?.show(
                when {
                    failCount == 0 -> "已更新 $okCount 个插件"
                    okCount == 0 -> "更新失败（$failCount 个）"
                    else -> "已更新 $okCount 个，$failCount 个失败"
                },
            )
        }
    }

    val isBusy = loading || batchUpdating

    AppDetailScaffold(
        title = "插件仓库",
        onBack = onBack,
        actions = { backdrop ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidButton(
                    backdrop = backdrop,
                    enabled = !loading && indexUrl.isNotBlank(),
                    contentDescription = "刷新",
                    onClick = { refresh(indexUrl) },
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
                    contentDescription = "订阅源",
                    onClick = { showSubscriptionSheet = true },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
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
                contentPadding = PaddingValues(
                    top = topContentPadding + 4.dp,
                    bottom = 48.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "search_bar") {
                    PluginStoreSearchBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                    )
                }

                if (allItems.isNotEmpty()) {
                    item(key = "filter_pills") {
                        PluginStoreFilterRow(
                            selected = selectedFilter,
                            totalCount = allItems.size,
                            updatesCount = updateItems.size,
                            availableCount = availableItems.size,
                            installedCount = allItems.count { it.localManifest != null },
                            onSelect = { selectedFilter = it },
                        )
                    }
                }

                when {
                    loading && allItems.isEmpty() -> {
                        item(key = "loading_state") {
                            PluginStoreStatusCard(
                                modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp,
                                )
                                Text(
                                    text = "正在拉取插件仓库…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    errorText != null -> {
                        item(key = "error_state") {
                            PluginStoreStatusCard(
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
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { refresh(indexUrl) },
                                        shape = CircleShape,
                                    ) {
                                        Text("重试", maxLines = 1)
                                    }
                                    TextButton(
                                        onClick = { showSubscriptionSheet = true },
                                        shape = CircleShape,
                                    ) {
                                        Text("更改订阅地址", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    allItems.isEmpty() -> {
                        item(key = "empty_index") {
                            PluginStoreStatusCard(
                                modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                            ) {
                                Text(
                                    text = "当前索引暂无可用插件",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(
                                    onClick = { showSubscriptionSheet = true },
                                    shape = CircleShape,
                                ) {
                                    Text("检查订阅地址", maxLines = 1)
                                }
                            }
                        }
                    }

                    selectedFilter == PluginStoreFilter.ALL && trimmedQuery.isEmpty() -> {
                        if (updateItems.isNotEmpty()) {
                            pluginSectionItems(
                                keyPrefix = "updates",
                                title = "可更新（${updateItems.size}）",
                                items = updateItems,
                                useTwoColumns = useTwoColumns,
                                installingId = installingId,
                                busy = isBusy,
                                headerTrailing = if (updateItems.size > 1) {
                                    {
                                        Text(
                                            text = if (batchUpdating) "更新中…" else "全部更新",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isBusy) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable(enabled = !isBusy) { updateAll() }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                onRowClick = { inspectingItem = it },
                                onActionClick = { installSingle(it) },
                            )
                        }

                        if (availableItems.isNotEmpty()) {
                            pluginSectionItems(
                                keyPrefix = "available",
                                title = "可安装（${availableItems.size}）",
                                items = availableItems,
                                useTwoColumns = useTwoColumns,
                                installingId = installingId,
                                busy = isBusy,
                                onRowClick = { inspectingItem = it },
                                onActionClick = { installSingle(it) },
                            )
                        }

                        if (installedItems.isNotEmpty()) {
                            pluginSectionItems(
                                keyPrefix = "installed",
                                title = "已安装（${installedItems.size}）",
                                items = installedItems,
                                useTwoColumns = useTwoColumns,
                                installingId = installingId,
                                busy = isBusy,
                                onRowClick = { inspectingItem = it },
                                onActionClick = { installSingle(it) },
                            )
                        }
                    }

                    filteredItems.isEmpty() -> {
                        item(key = "empty_filter") {
                            PluginStoreStatusCard(
                                modifier = Modifier.padding(horizontal = PrismSpacing.pageMargin),
                            ) {
                                Text(
                                    text = if (trimmedQuery.isNotEmpty()) "未找到匹配「$searchQuery」的插件" else "当前分类暂无插件",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    else -> {
                        pluginSectionItems(
                            keyPrefix = "filtered",
                            title = null,
                            items = filteredItems,
                            useTwoColumns = useTwoColumns,
                            installingId = installingId,
                            busy = isBusy,
                            onRowClick = { inspectingItem = it },
                            onActionClick = { installSingle(it) },
                        )
                    }
                }
            }
        }
    }

    if (showSubscriptionSheet) {
        PluginStoreSubscriptionSheet(
            currentUrl = indexUrl,
            onApply = { nextUrl ->
                val cleaned = nextUrl.trim()
                saveIndexUrl(context, cleaned)
                showSubscriptionSheet = false
                if (cleaned == indexUrl) {
                    refresh(cleaned)
                } else {
                    indexUrl = cleaned
                }
            },
            onDismiss = { showSubscriptionSheet = false },
        )
    }

    inspectingItem?.let { current ->
        // Keep detail sheet reactive when install/remove changes localPlugin state.
        val liveItem = allItems.firstOrNull { it.entry.id == current.entry.id } ?: current
        PluginDetailSheet(
            item = liveItem,
            isInstalling = installingId == liveItem.entry.id,
            busy = isBusy,
            onInstallOrUpdate = { installSingle(liveItem) },
            onRequestRemove = {
                inspectingItem = null
                pendingRemove = liveItem
            },
            onDismiss = { inspectingItem = null },
        )
    }

    pendingRemove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("移除 ${target.entry.name}") },
            text = { Text("将从搜索源列表中移除该插件并清除其配置，确认继续？") },
            confirmButton = {
                Button(
                    onClick = {
                        onRemovePlugin(target.entry.id)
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

private fun LazyListScope.pluginSectionItems(
    keyPrefix: String,
    title: String?,
    items: List<PluginStoreRowItem>,
    useTwoColumns: Boolean,
    installingId: String?,
    busy: Boolean,
    headerTrailing: (@Composable () -> Unit)? = null,
    onRowClick: (PluginStoreRowItem) -> Unit,
    onActionClick: (PluginStoreRowItem) -> Unit,
) {
    if (title != null) {
        item(key = "${keyPrefix}_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PrismSpacing.pageMargin)
                    .padding(top = 6.dp, bottom = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
                headerTrailing?.invoke()
            }
        }
    }

    if (useTwoColumns) {
        val pairs = items.chunked(2)
        items(
            items = pairs,
            key = { row -> "${keyPrefix}_pair_${row.first().entry.id}" },
        ) { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PrismSpacing.pageMargin),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { item ->
                    PluginStoreGridCard(
                        item = item,
                        isInstalling = installingId == item.entry.id,
                        busy = busy,
                        onClick = { onRowClick(item) },
                        onActionClick = { onActionClick(item) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    } else {
        items(
            items = items,
            key = { item -> "${keyPrefix}_${item.entry.id}" },
        ) { item ->
            PluginStoreGridCard(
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
private fun PluginStoreSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardColor = prismSurfaceColor(PrismSurfaceLevel.card)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(CircleShape)
            .background(cardColor)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(19.dp),
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = "搜索插件名称、ID 或描述",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "清空搜索",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onQueryChange("") },
            )
        }
    }
}

@Composable
private fun PluginStoreFilterRow(
    selected: PluginStoreFilter,
    totalCount: Int,
    updatesCount: Int,
    availableCount: Int,
    installedCount: Int,
    onSelect: (PluginStoreFilter) -> Unit,
) {
    val chips = buildList {
        add(PluginStoreFilter.ALL to totalCount)
        if (updatesCount > 0 || selected == PluginStoreFilter.UPDATES) {
            add(PluginStoreFilter.UPDATES to updatesCount)
        }
        add(PluginStoreFilter.AVAILABLE to availableCount)
        add(PluginStoreFilter.INSTALLED to installedCount)
    }

    LazyRow(
        contentPadding = PaddingValues(horizontal = PrismSpacing.pageMargin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(chips, key = { it.first.name }) { (filter, count) ->
            val isSelected = selected == filter
            val bg = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                prismSurfaceColor(PrismSurfaceLevel.card)
            }
            val fg = if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { onSelect(filter) }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = filter.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                )
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = fg.copy(alpha = 0.78f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PluginStoreGridCard(
    item: PluginStoreRowItem,
    isInstalling: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardColor = prismSurfaceColor(PrismSurfaceLevel.card)
    val entry = item.entry
    val versionLabel = if (
        item.status == PluginInstallStatus.UPDATE_AVAILABLE && item.localManifest != null
    ) {
        "v${item.localManifest.version} → v${entry.version}"
    } else {
        "v${entry.version}"
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = cardColor,
        tonalElevation = 0.dp,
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
                localPlugin = item.localPlugin,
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
                        color = if (item.status == PluginInstallStatus.UPDATE_AVAILABLE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        },
                        maxLines = 1,
                    )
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

            PluginStoreActionPill(
                status = item.status,
                isInstalling = isInstalling,
                enabled = !busy && !isInstalling,
                onClick = onActionClick,
            )
        }
    }
}

@Composable
private fun PluginStoreActionPill(
    status: PluginInstallStatus,
    isInstalling: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    when {
        isInstalling -> Box(
            modifier = Modifier.size(width = 62.dp, height = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
        }

        status == PluginInstallStatus.UPDATE_AVAILABLE -> Button(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            Text("更新", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
        }

        status == PluginInstallStatus.NOT_INSTALLED -> FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            Text("安装", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
        }

        status == PluginInstallStatus.LOCAL_NEWER -> Text(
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

@Composable
private fun PluginStoreStatusCard(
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
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun PluginDetailSheet(
    item: PluginStoreRowItem,
    isInstalling: Boolean,
    busy: Boolean,
    onInstallOrUpdate: () -> Unit,
    onRequestRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val toast = LocalAppToastController.current
    val entry = item.entry
    val safeDocsUrl = entry.docsUrl.trim().takeIf {
        it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = entry.name,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RemotePluginIcon(
                    name = entry.name,
                    iconUrl = entry.iconUrl,
                    localPlugin = item.localPlugin,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(56.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${entry.id} · ${if (entry.builtin) "官方内置" else "扩展插件"}",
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
            actionRow(
                title = "仓库版本",
                value = "v${entry.version}",
                showChevron = false,
            )
            if (item.localManifest != null) {
                actionRow(
                    title = "本地版本",
                    value = "v${item.localManifest.version}",
                    showChevron = false,
                )
            }
            if (entry.size > 0L) {
                actionRow(
                    title = "包体积",
                    value = formatBytes(entry.size),
                    showChevron = false,
                )
            }
            if (entry.sha256.isNotBlank()) {
                actionRow(
                    title = "SHA-256",
                    value = entry.sha256.take(12),
                    showChevron = false,
                )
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

        Spacer(modifier = Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.status == PluginInstallStatus.NOT_INSTALLED ||
                item.status == PluginInstallStatus.UPDATE_AVAILABLE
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
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(if (item.status == PluginInstallStatus.UPDATE_AVAILABLE) "更新到 v${entry.version}" else "安装插件")
                }
            }
            if (item.localManifest != null) {
                TextButton(
                    onClick = onRequestRemove,
                    enabled = !busy && !isInstalling,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("移除插件")
                }
            }
        }
    }
}

@Composable
private fun PluginStoreSubscriptionSheet(
    currentUrl: String,
    onApply: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentUrl) { mutableStateOf(currentUrl) }
    val trimmed = draft.trim()
    val valid = trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)
    val showError = trimmed.isNotEmpty() && !valid

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "订阅源",
    ) {
        PrismSection(
            title = "订阅地址",
            isFirst = true,
            footer = if (showError) "请输入 http:// 或 https:// 开头的地址" else null,
            footerColor = if (showError) MaterialTheme.colorScheme.error else null,
        ) {
            textFieldRow(
                title = "索引地址",
                value = draft,
                placeholder = VelaAppBuildInfo.current.pluginIndexUrl,
                isUrl = true,
                isError = showError,
                showClearButton = draft.isNotEmpty(),
                onImeAction = { if (valid) onApply(draft) },
                onValueChange = { draft = it },
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { draft = VelaAppBuildInfo.current.pluginIndexUrl },
                shape = CircleShape,
            ) {
                Text("恢复官方默认")
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = { onApply(draft) },
                enabled = valid,
                shape = CircleShape,
            ) {
                Text("保存并刷新")
            }
        }
    }
}
