package dev.koft.veladl.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.data.plugin.PluginIndexClient
import dev.koft.veladl.data.plugin.PluginIndexDocument
import dev.koft.veladl.data.plugin.PluginIndexEntry
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginConfigFieldSpec
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.ui.screens.SourceProbeState
import dev.koft.veladl.ui.screens.isValidHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.components.liquid.LiquidSwitch
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PluginSourceIcon
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismText

/**
 * Source plugin management detail page (full page inside rootBackdrop layer, not a sheet).
 */
@Composable
internal fun SourcesDetailScreen(
    sources: List<SearchSource>,
    loadedPlugins: List<dev.koft.veladl.data.plugin.LoadedPlugin>,
    manifestsById: Map<String, PluginManifest>,
    userPluginIds: Set<String>,
    onToggleSource: (String, Boolean) -> Unit,
    onProbeMirror: suspend (SearchSource) -> SourceProbeState,
    onSaveConfig: (sourceId: String, config: Map<String, String>) -> Unit,
    onRemovePlugin: (pluginId: String) -> Unit,
    onInstallFromUri: suspend (android.net.Uri) -> Result<String>,
    onInstallFromUrl: suspend (String) -> Result<String>,
    onFetchPluginIndex: suspend (String) -> Result<PluginIndexDocument>,
    onInstallPluginFromIndex: suspend (PluginIndexEntry) -> Result<String>,
    onBack: () -> Unit,
) {
    val toast = LocalAppToastController.current
    val scope = rememberCoroutineScope()
    val liquidMenu = LocalLiquidMenuController.current

    var editingSourceId by remember { mutableStateOf<String?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showIndexSheet by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<SearchSource?>(null) }


    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                onInstallFromUri(uri)
                    .onSuccess { name -> toast?.show("已安装插件：$name") }
                    .onFailure { err -> toast?.show(err.message ?: "安装失败") }
            }
        }
    }

    AppDetailScaffold(
        title = "搜索源",
        onBack = onBack,
        actions = { backdrop ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidButton(
                    backdrop = backdrop,
                    contentDescription = "插件仓库",
                    onClick = { showIndexSheet = true },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDownload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
                LiquidButton(
                    backdrop = backdrop,
                    contentDescription = "添加插件",
                    onClick = { showAddDialog = true },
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
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topContentPadding, bottom = 24.dp),
        ) {
            item(key = "source_list") {
                val primaryValueColor = MaterialTheme.colorScheme.primary
                PrismSection(title = null, isFirst = true) {
                    sources.forEach { source ->
                        val manifest = manifestsById[source.id]
                        val loadedPlugin = loadedPlugins.firstOrNull { it.id == source.id }
                        val needsConfig = manifest?.isConfigured(source.config) == false
                        val statusNote = source.config["baseUrl"]?.trim()?.removePrefix("https://")
                            ?.removePrefix("http://")?.removeSuffix("/")
                        val subtitleText = when {
                            source.id in userPluginIds && needsConfig -> "自定义插件 · 待配置接口地址"
                            source.id in userPluginIds -> "自定义插件" + (statusNote?.let { " · $it" } ?: "")
                            needsConfig -> "待配置接口地址"
                            else -> statusNote
                        }
                        var rowBounds = Rect.Zero
                        actionRow(
                            title = source.name,
                            subtitle = subtitleText,
                            value = if (needsConfig) "待配置" else null,
                            valueColor = primaryValueColor,
                            showChevron = false,
                            leading = {
                                PluginSourceIcon(
                                    plugin = loadedPlugin,
                                    modifier = Modifier.size(28.dp),
                                )
                            },
                            modifier = Modifier.onGloballyPositioned { rowBounds = it.boundsInRoot() },
                            trailing = {
                                LiquidSwitch(
                                    checked = source.enabled,
                                    onCheckedChange = { checked ->
                                        if (checked && needsConfig) editingSourceId = source.id
                                        else onToggleSource(source.id, checked)
                                    },
                                )
                            },
                            onLongClick = {
                                if (rowBounds != Rect.Zero) {
                                    liquidMenu?.show(
                                        anchorBoundsInRoot = rowBounds,
                                        alignEnd = true,
                                        items = listOf(
                                            LiquidMenuItem(
                                                label = "移除插件",
                                                icon = Icons.Rounded.DeleteOutline,
                                                isDestructive = true,
                                                onClick = { pendingRemove = source },
                                            ),
                                        ),
                                    )
                                }
                            },
                            onClick = { editingSourceId = source.id },
                        )
                    }
                    if (sources.isEmpty()) {
                        actionRow(
                            title = "尚未安装搜索源插件",
                            value = "点击右上角 + 添加",
                            showChevron = false,
                            onClick = { showAddDialog = true },
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddPluginDialog(
            onPickLocalFile = {
                showAddDialog = false
                filePicker.launch(
                    arrayOf(
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/octet-stream",
                    ),
                )
            },
            onInstallUrl = { url, onDone ->
                scope.launch {
                    onInstallFromUrl(url)
                        .onSuccess { name ->
                            toast?.show("已安装插件：$name")
                            onDone(true, null)
                        }
                        .onFailure { err ->
                            onDone(false, err.message ?: "下载或解析失败")
                        }
                }
            },
            onDismiss = { showAddDialog = false },
        )
    }

    if (showIndexSheet) {
        PluginIndexSheet(
            installedManifests = manifestsById,
            onFetchIndex = onFetchPluginIndex,
            onInstallEntry = onInstallPluginFromIndex,
            onDismiss = { showIndexSheet = false },
        )
    }

    editingSourceId?.let { id ->
        val src = sources.firstOrNull { it.id == id }
        val manifest = manifestsById[id]
        if (src != null && manifest != null) {
            SourceConfigFormSheet(
                source = src,
                manifest = manifest,
                onProbeMirror = onProbeMirror,
                onSave = { cfg ->
                    onSaveConfig(src.id, cfg)
                    editingSourceId = null
                },
                onDismiss = { editingSourceId = null },
            )
        } else {
            editingSourceId = null
        }
    }

    pendingRemove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("移除 ${target.name}") },
            text = { Text("将从搜索源列表中移除该插件并清除其配置，确认继续？") },
            confirmButton = {
                Button(
                    onClick = {
                        onRemovePlugin(target.id)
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

@Composable
private fun AddPluginDialog(
    onPickLocalFile: () -> Unit,
    onInstallUrl: (String, (Boolean, String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var installing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!installing) onDismiss() },
        title = { Text("添加搜索源插件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "支持 .zip 插件包（含 manifest.json、main.js 与可选图标）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onPickLocalFile,
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape,
                    enabled = !installing,
                ) {
                    Text("从本地文件导入", maxLines = 1, softWrap = false)
                }
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; errorText = null },
                    label = { Text("或通过下载链接安装") },
                    placeholder = { Text("https://…/plugin.zip") },
                    singleLine = true,
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (installing) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("正在下载并校验插件…", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !installing && url.isNotBlank(),
                onClick = {
                    installing = true
                    onInstallUrl(url) { ok, err ->
                        installing = false
                        if (ok) onDismiss() else errorText = err
                    }
                },
            ) { Text("安装", maxLines = 1, softWrap = false) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !installing) {
                Text("取消", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
private fun PluginIndexSheet(
    installedManifests: Map<String, PluginManifest>,
    onFetchIndex: suspend (String) -> Result<PluginIndexDocument>,
    onInstallEntry: suspend (PluginIndexEntry) -> Result<String>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    var indexUrl by remember { mutableStateOf(BuildConfig.PLUGIN_INDEX_URL) }
    var loading by remember { mutableStateOf(false) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var document by remember { mutableStateOf<PluginIndexDocument?>(null) }

    fun refresh() {
        if (loading) return
        loading = true
        errorText = null
        scope.launch {
            onFetchIndex(indexUrl)
                .onSuccess { doc -> document = doc }
                .onFailure { err -> errorText = err.message ?: "获取插件索引失败" }
            loading = false
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        refresh()
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "插件仓库",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = indexUrl,
                    onValueChange = { indexUrl = it },
                    label = { Text("索引订阅地址") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { refresh() },
                    enabled = !loading && indexUrl.isNotBlank(),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", modifier = Modifier.size(18.dp))
                }
            }

            if (loading) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("正在拉取插件索引…", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (errorText != null) {
                Text(
                    text = errorText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val entries = document?.plugins.orEmpty()
            if (!loading && errorText == null && entries.isEmpty()) {
                Text(
                    text = "索引中暂无可用插件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            entries.forEach { entry ->
                val localManifest = installedManifests[entry.id]
                val hasUpdate = localManifest != null &&
                    PluginIndexClient.isNewerPluginVersion(entry.version, localManifest.version)
                val upToDate = localManifest != null && !hasUpdate
                val isInstalling = installingId == entry.id

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${entry.name}  v${entry.version}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (entry.description.isNotBlank()) {
                            Text(
                                text = entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                    when {
                        isInstalling -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        upToDate -> Text(
                            text = "已最新",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> Button(
                            onClick = {
                                if (installingId != null) return@Button
                                installingId = entry.id
                                scope.launch {
                                    onInstallEntry(entry)
                                        .onSuccess { name -> toast?.show("已${if (hasUpdate) "更新" else "安装"}：$name") }
                                        .onFailure { err -> toast?.show(err.message ?: "安装失败") }
                                    installingId = null
                                }
                            },
                            shape = CircleShape,
                        ) {
                            Text(if (hasUpdate) "更新" else "安装", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private sealed interface ConfigSubPage {
    data object Form : ConfigSubPage
    data class Options(val fieldKey: String) : ConfigSubPage
}

@Composable
private fun SourceConfigFormSheet(
    source: SearchSource,
    manifest: PluginManifest,
    onProbeMirror: suspend (SearchSource) -> SourceProbeState,
    onSave: (config: Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    val uriHandler = LocalUriHandler.current
    val defaultConfig = remember(manifest.id) { manifest.defaultConfig() }
    var draft by remember(source.id) {
        mutableStateOf(LinkedHashMap<String, String>().apply {
            putAll(defaultConfig)
            putAll(source.config)
        }.toMap())
    }
    var customKeys by remember(source.id) {
        mutableStateOf(
            manifest.configSchema.mapNotNull { f ->
                if (f.presets.isEmpty()) return@mapNotNull null
                val v = (source.config[f.key] ?: defaultConfig[f.key]).orEmpty().trim()
                if (f.presets.none { it.value.trim().equals(v, ignoreCase = true) }) f.key else null
            }.toSet(),
        )
    }
    var subPage by remember { mutableStateOf<ConfigSubPage>(ConfigSubPage.Form) }
    var probing by remember { mutableStateOf(false) }
    // Tracks validation error state for field highlight; probe results are reported via toast.
    var showFormError by remember { mutableStateOf(false) }

    val isValid = manifest.configSchema.all { field ->
        isFieldValid(field, draft[field.key].orEmpty())
    }

    val handleBack: () -> Unit = {
        if (subPage is ConfigSubPage.Options) {
            subPage = ConfigSubPage.Form
        } else {
            onDismiss()
        }
    }

    val barActions = if (subPage == ConfigSubPage.Form) {
        listOf(
            AppSheetAction(
                icon = Icons.Rounded.NetworkCheck,
                description = "测试连接",
                isLoading = probing,
                enabled = !probing,
                onClick = {
                    if (!isValid) {
                        showFormError = true
                    } else {
                        scope.launch(Dispatchers.IO) {
                            probing = true
                            val result = onProbeMirror(source.copy(config = draft.mapValues { it.value.trim() }))
                            probing = false
                            when (result) {
                                is SourceProbeState.Ok -> toast?.show(
                                    message = if (result.hitCount > 0) "连接正常 · ${result.latencyMs}ms（${result.hitCount} 条）" else "连接成功 · ${result.latencyMs}ms",
                                    autoDismissMs = 3_000L,
                                )
                                is SourceProbeState.Failed -> toast?.show(
                                    message = "测速失败：${result.message}",
                                    autoDismissMs = 4_000L,
                                )
                            }
                        }
                    }
                },
            ),
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                enabled = isValid,
                onClick = {
                    if (isValid) onSave(draft.mapValues { it.value.trim() }) else showFormError = true
                },
            ),
        )
    } else {
        emptyList()
    }

    AppBottomSheet(
        onDismissRequest = handleBack,
        title = when (val p = subPage) {
            ConfigSubPage.Form -> manifest.name
            is ConfigSubPage.Options -> {
                val f = manifest.configSchema.firstOrNull { it.key == p.fieldKey }
                if (f != null && f.type == "url") "选择节点" else f?.label ?: "选择"
            }
        },
        onLeadingClick = handleBack,
        pageKey = subPage.toString(),
        leadingIcon = if (subPage == ConfigSubPage.Form) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
        leadingDescription = if (subPage == ConfigSubPage.Form) "关闭" else "返回",
        actions = barActions,
    ) {
        when (val p = subPage) {
            ConfigSubPage.Form -> {
                PrismSection(title = "常规", isFirst = true) {
                    manifest.configSchema.forEach { field ->
                        val value = draft[field.key].orEmpty()
                        val hasOptions = field.presets.isNotEmpty()
                        val inCustom = field.key in customKeys
                        val matched = field.presets.firstOrNull {
                            it.value.trim().equals(value.trim(), ignoreCase = true)
                        }

                        when {
                            field.type == "boolean" -> switchRow(
                                title = fieldLabel(field),
                                checked = value == "true",
                                onCheckedChange = { next ->
                                    draft = draft + (field.key to if (next) "true" else "false")
                                },
                            )
                            hasOptions -> {
                                actionRow(
                                    title = fieldLabel(field),
                                    value = if (inCustom) {
                                        "自定义"
                                    } else {
                                        matched?.label ?: value.ifBlank { "选择" }
                                    },
                                    showChevron = true,
                                    onClick = { subPage = ConfigSubPage.Options(field.key) },
                                )
                                if (inCustom) {
                                    textFieldRow(
                                        title = if (field.type == "url") "自定义地址" else "自定义值",
                                        value = value,
                                        placeholder = fieldHint(field, hasOptions = true),
                                        isSecret = field.type == "secret",
                                        isUrl = field.type == "url",
                                        isError = showFormError && !isFieldValid(field, value),
                                        onValueChange = { next ->
                                            draft = draft + (field.key to next)
                                        },
                                    )
                                }
                            }
                            else -> textFieldRow(
                                title = fieldLabel(field),
                                value = value,
                                placeholder = fieldHint(field, hasOptions = false),
                                isSecret = field.type == "secret",
                                isUrl = field.type == "url",
                                isError = showFormError && !isFieldValid(field, value),
                                onValueChange = { next ->
                                    draft = draft + (field.key to next)
                                },
                            )
                        }
                    }
                    if (manifest.configSchema.isEmpty()) {
                        actionRow(
                            title = "默认配置",
                            value = "无需设置",
                            showChevron = false,
                        )
                    }
                }
                val docsUrl = manifest.safeDocsUrl
                if (docsUrl != null) {
                    val docsLabel = manifest.docsLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "查看官方文档"
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(horizontal = PrismSpacing.pageMargin)
                            .padding(top = PrismSpacing.footerTopGap)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                runCatching { uriHandler.openUri(docsUrl) }
                                    .onFailure { toast?.show("无法打开文档链接") }
                            },
                    ) {
                        Text(
                            text = docsLabel,
                            style = PrismText.footnote,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            is ConfigSubPage.Options -> {
                val field = manifest.configSchema.firstOrNull { it.key == p.fieldKey }
                if (field != null) {
                    val current = draft[field.key].orEmpty().trim()
                    val inCustom = field.key in customKeys
                    val optionPrimaryColor = MaterialTheme.colorScheme.primary
                    PrismSection(title = null, isFirst = true) {
                        field.presets.forEach { preset ->
                            val selected = !inCustom && current.equals(preset.value.trim(), ignoreCase = true)
                            actionRow(
                                title = preset.label,
                                subtitle = preset.value,
                                value = if (selected) "✓" else "",
                                valueColor = optionPrimaryColor,
                                showChevron = false,
                                onClick = {
                                    draft = draft + (field.key to preset.value)
                                    customKeys = customKeys - field.key
                                    subPage = ConfigSubPage.Form
                                },
                            )
                        }
                        actionRow(
                            title = "自定义…",
                            value = if (inCustom) "✓" else "",
                            valueColor = optionPrimaryColor,
                            showChevron = false,
                            onClick = {
                                customKeys = customKeys + field.key
                                if (field.presets.any { it.value.trim().equals(current, ignoreCase = true) }) {
                                    draft = draft + (field.key to "")
                                }
                                subPage = ConfigSubPage.Form
                            },
                        )
                    }
                }
            }
        }
    }

}

private fun fieldLabel(field: PluginConfigFieldSpec): String = when {
    field.type == "url" && field.presets.isNotEmpty() -> "节点"
    field.type == "url" -> "接口地址"
    else -> field.label
}

private fun fieldHint(field: PluginConfigFieldSpec, hasOptions: Boolean): String = when {
    field.type == "secret" -> "未设置"
    hasOptions -> "输入 https:// 地址"
    field.type == "url" -> "https://…"
    else -> field.placeholder.ifBlank { if (field.required) "必填" else "可选" }
}

private fun isFieldValid(field: PluginConfigFieldSpec, raw: String): Boolean {
    val v = raw.trim()
    return when {
        field.required && v.isEmpty() -> false
        field.type == "url" && v.isNotEmpty() -> isValidHttpUrl(v)
        else -> true
    }
}
