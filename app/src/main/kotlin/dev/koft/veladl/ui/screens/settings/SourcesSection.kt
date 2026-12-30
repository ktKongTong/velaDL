package dev.koft.veladl.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginConfigFieldSpec
import dev.koft.veladl.domain.plugin.PluginInstanceConfig
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.ui.screens.SourceProbeState
import dev.koft.veladl.ui.screens.isValidHttpUrl
import java.util.UUID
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
import dev.koft.veladl.ui.components.LocalPrismSurfaceLevel
import dev.koft.veladl.ui.components.PluginSourceIcon
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismText
import dev.koft.veladl.ui.components.prismGroupItemShape
import dev.koft.veladl.ui.components.prismSurfaceColor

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
    onSaveSourceOrder: (List<String>) -> Unit = {},
    onProbeMirror: suspend (SearchSource) -> SourceProbeState,
    onSaveConfig: (sourceId: String, config: Map<String, String>) -> Unit,
    onRemovePlugin: (pluginId: String) -> Unit,
    onInstallFromUri: suspend (android.net.Uri) -> Result<String>,
    onInstallFromUrl: suspend (String) -> Result<String>,
    onOpenPluginStore: () -> Unit,
    onBack: () -> Unit,
) {
    val toast = LocalAppToastController.current
    val scope = rememberCoroutineScope()
    val liquidMenu = LocalLiquidMenuController.current
    val haptic = LocalHapticFeedback.current

    var editingSourceId by remember { mutableStateOf<String?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<SearchSource?>(null) }
    var isSorting by remember { mutableStateOf(false) }
    var orderedSources by remember { mutableStateOf(sources) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<String, Float>() }

    LaunchedEffect(sources, draggingId) {
        if (draggingId == null) {
            orderedSources = sources
        }
        if (sources.size <= 1 && isSorting) {
            isSorting = false
        }
    }

    BackHandler(enabled = isSorting) {
        draggingId = null
        dragOffsetY = 0f
        isSorting = false
    }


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
        title = if (isSorting) "排序搜索源" else "搜索源",
        onBack = {
            if (isSorting) {
                draggingId = null
                dragOffsetY = 0f
                isSorting = false
            } else {
                onBack()
            }
        },
        actions = { backdrop ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isSorting) {
                    LiquidButton(
                        backdrop = backdrop,
                        contentDescription = "完成排序",
                        onClick = {
                            draggingId = null
                            dragOffsetY = 0f
                            isSorting = false
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                } else {
                    if (sources.size > 1) {
                        LiquidButton(
                            backdrop = backdrop,
                            contentDescription = "排序搜索源",
                            onClick = {
                                orderedSources = sources
                                isSorting = true
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapVert,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                    LiquidButton(
                        backdrop = backdrop,
                        contentDescription = "插件仓库",
                        onClick = onOpenPluginStore,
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
            }
        },
    ) { topContentPadding, _ ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topContentPadding, bottom = 24.dp),
        ) {
            item(key = "source_list") {
                if (isSorting) {
                    val containerColor = prismSurfaceColor(LocalPrismSurfaceLevel.current.next)
                    val onSurface = MaterialTheme.colorScheme.onSurface
                    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
                    val separatorColor = onSurface.copy(alpha = 0.14f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PrismSpacing.pageMargin),
                    ) {
                        orderedSources.forEachIndexed { index, source ->
                            key(source.id) {
                                val loadedPlugin = loadedPlugins.firstOrNull { it.id == source.id }
                                val shape = prismGroupItemShape(index, orderedSources.size).shape()
                                val isDragging = draggingId == source.id
                                val subtitleText = source.config["baseUrl"]?.trim()
                                    ?.removePrefix("https://")
                                    ?.removePrefix("http://")
                                    ?.removeSuffix("/")
                                Surface(
                                    shape = shape,
                                    color = if (isDragging) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        containerColor
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .zIndex(if (isDragging) 1f else 0f)
                                        .graphicsLayer {
                                            translationY = if (isDragging) dragOffsetY else 0f
                                            shadowElevation = if (isDragging) 14f else 0f
                                            scaleX = if (isDragging) 1.02f else 1f
                                            scaleY = if (isDragging) 1.02f else 1f
                                        }
                                        .onSizeChanged { rowHeights[source.id] = it.height.toFloat() },
                                ) {
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            PluginSourceIcon(
                                                plugin = loadedPlugin,
                                                modifier = Modifier.size(28.dp),
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = source.name,
                                                    style = PrismText.body,
                                                    color = if (source.enabled) {
                                                        onSurface
                                                    } else {
                                                        onSurfaceVariant.copy(alpha = 0.72f)
                                                    },
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (!subtitleText.isNullOrBlank()) {
                                                    Text(
                                                        text = subtitleText,
                                                        style = PrismText.subheadline,
                                                        color = onSurfaceVariant.copy(alpha = 0.8f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .pointerInput(source.id) {
                                                        detectDragGestures(
                                                            onDragStart = {
                                                                draggingId = source.id
                                                                dragOffsetY = 0f
                                                                haptic.performHapticFeedback(
                                                                    HapticFeedbackType.TextHandleMove,
                                                                )
                                                            },
                                                            onDrag = { change, dragAmount ->
                                                                change.consume()
                                                                if (draggingId != source.id) return@detectDragGestures
                                                                dragOffsetY += dragAmount.y
                                                                val currentIndex = orderedSources.indexOfFirst {
                                                                    it.id == source.id
                                                                }
                                                                if (currentIndex < 0) return@detectDragGestures
                                                                if (dragOffsetY > 0f &&
                                                                    currentIndex < orderedSources.lastIndex
                                                                ) {
                                                                    val nextHeight =
                                                                        rowHeights[orderedSources[currentIndex + 1].id]
                                                                            ?: 0f
                                                                    if (nextHeight > 0f &&
                                                                        dragOffsetY > nextHeight / 2f
                                                                    ) {
                                                                        orderedSources = PluginRegistry.reorderItems(
                                                                            orderedSources,
                                                                            currentIndex,
                                                                            currentIndex + 1,
                                                                        )
                                                                        dragOffsetY -= nextHeight
                                                                        haptic.performHapticFeedback(
                                                                            HapticFeedbackType.TextHandleMove,
                                                                        )
                                                                    }
                                                                } else if (dragOffsetY < 0f && currentIndex > 0) {
                                                                    val prevHeight =
                                                                        rowHeights[orderedSources[currentIndex - 1].id]
                                                                            ?: 0f
                                                                    if (prevHeight > 0f &&
                                                                        -dragOffsetY > prevHeight / 2f
                                                                    ) {
                                                                        orderedSources = PluginRegistry.reorderItems(
                                                                            orderedSources,
                                                                            currentIndex,
                                                                            currentIndex - 1,
                                                                        )
                                                                        dragOffsetY += prevHeight
                                                                        haptic.performHapticFeedback(
                                                                            HapticFeedbackType.TextHandleMove,
                                                                        )
                                                                    }
                                                                }
                                                            },
                                                            onDragEnd = {
                                                                if (draggingId == source.id) {
                                                                    val finalIds = orderedSources.map { it.id }
                                                                    draggingId = null
                                                                    dragOffsetY = 0f
                                                                    onSaveSourceOrder(finalIds)
                                                                }
                                                            },
                                                            onDragCancel = {
                                                                if (draggingId == source.id) {
                                                                    val finalIds = orderedSources.map { it.id }
                                                                    draggingId = null
                                                                    dragOffsetY = 0f
                                                                    onSaveSourceOrder(finalIds)
                                                                }
                                                            },
                                                        )
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DragHandle,
                                                    contentDescription = "拖动排序",
                                                    tint = if (isDragging) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        onSurfaceVariant.copy(alpha = 0.72f)
                                                    },
                                                    modifier = Modifier.size(22.dp),
                                                )
                                            }
                                        }
                                        if (index < orderedSources.lastIndex && !isDragging) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(start = 56.dp),
                                                thickness = 0.5.dp,
                                                color = separatorColor,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Text(
                            text = "按住右侧手柄上下拖动即可调整搜索源顺序，退出排序或松手后自动保存。",
                            style = PrismText.footnote,
                            color = onSurfaceVariant.copy(alpha = 0.85f),
                            modifier = Modifier.padding(top = PrismSpacing.footerTopGap),
                        )
                    }
                } else {
                    val primaryValueColor = MaterialTheme.colorScheme.primary
                    PrismSection(title = null, isFirst = true) {
                        sources.forEach { source ->
                            val manifest = manifestsById[source.id]
                            val loadedPlugin = loadedPlugins.firstOrNull { it.id == source.id }
                            val needsConfig = manifest?.isConfigured(source.config) == false
                            val subtitleText = if (manifest?.multiInstance == true) {
                                val count = PluginManifest.parseInstances(source.config).size
                                if (count == 0) "待配置实例" else "已配置 $count 个实例"
                            } else if (needsConfig) {
                                "待配置接口地址"
                            } else {
                                source.config["baseUrl"]?.trim()?.removePrefix("https://")
                                    ?.removePrefix("http://")?.removeSuffix("/")
                            }
                            var rowBounds = Rect.Zero
                            actionRow(
                                key = source.id,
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
    }

    if (showAddDialog) {
        AddPluginSheet(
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

    editingSourceId?.let { id ->
        val src = sources.firstOrNull { it.id == id }
        val manifest = manifestsById[id]
        if (src != null && manifest != null) {
            if (manifest.multiInstance) {
                MultiInstanceConfigSheet(
                    source = src,
                    manifest = manifest,
                    onProbeMirror = onProbeMirror,
                    onSaveInstances = { instances ->
                        onSaveConfig(
                            src.id,
                            mapOf(PluginManifest.INSTANCES_CONFIG_KEY to PluginManifest.encodeInstances(instances)),
                        )
                    },
                    onDismiss = { editingSourceId = null },
                )
            } else {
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
            }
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
private fun AddPluginSheet(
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
        title = "添加插件",
    ) {
        PrismSection(title = "本地导入", isFirst = true) {
            actionRow(
                title = "从本地文件导入",
                subtitle = "选择 .zip 插件包",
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
                else -> "支持包含 manifest.json、main.js 与可选图标的 .zip 插件包"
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
                placeholder = "https://…/plugin.zip",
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

private sealed interface MultiInstanceSubPage {
    data object List : MultiInstanceSubPage
    data class Edit(val instance: PluginInstanceConfig?) : MultiInstanceSubPage
}

@Composable
private fun MultiInstanceConfigSheet(
    source: SearchSource,
    manifest: PluginManifest,
    onProbeMirror: suspend (SearchSource) -> SourceProbeState,
    onSaveInstances: (List<PluginInstanceConfig>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    var instances by remember(source.id, source.config) {
        mutableStateOf(PluginManifest.parseInstances(source.config))
    }
    var subPage by remember { mutableStateOf<MultiInstanceSubPage>(MultiInstanceSubPage.List) }
    var draftName by remember { mutableStateOf("") }
    var draftUrl by remember { mutableStateOf("") }
    var draftApiKey by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showFormError by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }

    fun openEditor(target: PluginInstanceConfig?) {
        editingId = target?.id
        draftName = target?.name.orEmpty()
        draftUrl = target?.baseUrl.orEmpty()
        draftApiKey = target?.apiKey.orEmpty()
        showFormError = false
        probing = false
        subPage = MultiInstanceSubPage.Edit(target)
    }

    val urlValid = isValidHttpUrl(draftUrl.trim())
    val handleBack: () -> Unit = {
        if (subPage is MultiInstanceSubPage.Edit) {
            subPage = MultiInstanceSubPage.List
        } else {
            onDismiss()
        }
    }

    val barActions = when (subPage) {
        MultiInstanceSubPage.List -> listOf(
            AppSheetAction(
                icon = Icons.Rounded.Add,
                description = "添加实例",
                onClick = { openEditor(null) },
            ),
        )
        is MultiInstanceSubPage.Edit -> listOf(
            AppSheetAction(
                icon = Icons.Rounded.NetworkCheck,
                description = "测试连接",
                isLoading = probing,
                enabled = !probing,
                onClick = {
                    if (!urlValid) {
                        showFormError = true
                    } else {
                        val trimmedUrl = draftUrl.trim()
                        val trimmedKey = draftApiKey.trim()
                        val probeSource = SearchSource(
                            id = "${source.id}${PluginManifest.INSTANCE_ID_SEPARATOR}${editingId ?: "probe"}",
                            name = draftName.trim().ifEmpty { manifest.name },
                            enabled = true,
                            config = buildMap {
                                put("baseUrl", trimmedUrl)
                                if (trimmedKey.isNotEmpty()) put("apiKey", trimmedKey)
                            },
                        )
                        scope.launch(Dispatchers.IO) {
                            probing = true
                            val result = onProbeMirror(probeSource)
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
                enabled = urlValid,
                onClick = {
                    if (!urlValid) {
                        showFormError = true
                        return@AppSheetAction
                    }
                    val trimmedUrl = draftUrl.trim()
                    val cleanName = draftName.trim().ifEmpty {
                        trimmedUrl.removePrefix("https://")
                            .removePrefix("http://")
                            .substringBefore('/')
                            .substringBefore('?')
                    }
                    val id = editingId ?: UUID.randomUUID().toString().take(8)
                    val saved = PluginInstanceConfig(
                        id = id,
                        name = cleanName,
                        baseUrl = trimmedUrl,
                        apiKey = draftApiKey.trim(),
                    )
                    val next = if (editingId != null && instances.any { it.id == editingId }) {
                        instances.map { if (it.id == editingId) saved else it }
                    } else {
                        instances + saved
                    }
                    instances = next
                    onSaveInstances(next)
                    subPage = MultiInstanceSubPage.List
                },
            ),
        )
    }

    AppBottomSheet(
        onDismissRequest = handleBack,
        title = when (subPage) {
            MultiInstanceSubPage.List -> "${manifest.name} 实例"
            is MultiInstanceSubPage.Edit -> if (editingId == null) "添加实例" else "编辑实例"
        },
        onLeadingClick = handleBack,
        pageKey = subPage.toString(),
        leadingIcon = if (subPage == MultiInstanceSubPage.List) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
        leadingDescription = if (subPage == MultiInstanceSubPage.List) "关闭" else "返回",
        actions = barActions,
    ) {
        when (subPage) {
            MultiInstanceSubPage.List -> {
                PrismSection(
                    title = "实例列表",
                    isFirst = true,
                    footer = "每个已添加的实例会在搜索源下拉菜单中单独出现，可选择单个实例进行搜索。",
                ) {
                    instances.forEach { inst ->
                        val hostSubtitle = inst.baseUrl.removePrefix("https://")
                            .removePrefix("http://")
                            .removeSuffix("/")
                        actionRow(
                            key = inst.id,
                            title = inst.name,
                            subtitle = hostSubtitle,
                            showChevron = true,
                            onClick = { openEditor(inst) },
                        )
                    }
                    actionRow(
                        title = "添加实例",
                        subtitle = if (instances.isEmpty()) "支持添加多个 Jackett / Prowlarr 地址" else null,
                        showChevron = false,
                        leading = {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = { openEditor(null) },
                    )
                }
            }

            is MultiInstanceSubPage.Edit -> {
                PrismSection(title = "实例配置", isFirst = true) {
                    textFieldRow(
                        title = "名称",
                        value = draftName,
                        placeholder = "留空默认使用域名（如 Jackett / Prowlarr）",
                        onValueChange = { draftName = it },
                    )
                    textFieldRow(
                        title = "接口地址",
                        value = draftUrl,
                        placeholder = "https://jackett.example/api/v2.0/indexers/all/results/torznab/api",
                        isUrl = true,
                        isError = showFormError && !urlValid,
                        onValueChange = {
                            draftUrl = it
                            showFormError = false
                        },
                    )
                    textFieldRow(
                        title = "API Key（可选）",
                        value = draftApiKey,
                        placeholder = "未设置",
                        isSecret = true,
                        onValueChange = { draftApiKey = it },
                    )
                }
                if (editingId != null) {
                    val errorColor = MaterialTheme.colorScheme.error
                    Spacer(modifier = Modifier.height(16.dp))
                    PrismSection(title = null) {
                        actionRow(
                            title = "删除此实例",
                            value = "移除",
                            valueColor = errorColor,
                            showChevron = false,
                            leading = {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = errorColor,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            onClick = {
                                val next = instances.filterNot { it.id == editingId }
                                instances = next
                                onSaveInstances(next)
                                subPage = MultiInstanceSubPage.List
                            },
                        )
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
