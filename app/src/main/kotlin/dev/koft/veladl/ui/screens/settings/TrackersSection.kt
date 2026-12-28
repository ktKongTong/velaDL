package dev.koft.veladl.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import com.kyant.shapes.Capsule
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.kyant.backdrop.shadow.Shadow
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.ui.screens.isValidHttpUrl
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismSection

private sealed interface TrackerEditorState {
    data object AddSubscription : TrackerEditorState
    data class CustomBatch(val initialText: String) : TrackerEditorState
}

@Composable
internal fun TrackersDetailScreen(
    subscriptions: List<TrackerSubscription>,
    customTrackers: List<String>,
    isSyncing: Boolean,
    syncMessage: String?,
    autoSyncEnabled: Boolean = true,
    autoSyncIntervalHours: Int = 24,
    onUpdateAutoSync: (enabled: Boolean, intervalHours: Int) -> Unit = { _, _ -> },
    onConsumeSyncMessage: () -> Unit,
    onSyncAll: () -> Unit,
    onSyncOne: (TrackerSubscription) -> Unit,
    onAddSubscription: (url: String, label: String) -> Unit,
    onRemoveSubscription: (String) -> Unit,
    onAddCustomTrackers: (String) -> Unit,
    onReplaceCustomTrackers: (String) -> Unit,
    onRemoveCustomTracker: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalAppToastController.current
    val liquidMenu = LocalLiquidMenuController.current

    val pageBg = MaterialTheme.colorScheme.surface
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val prismCardBg = if (isLight) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surfaceContainer
    val primaryAccent = MaterialTheme.colorScheme.primary

    LaunchedEffect(syncMessage) {
        val msg = syncMessage ?: return@LaunchedEffect
        toast?.show(msg)
        onConsumeSyncMessage()
    }

    var editor by remember { mutableStateOf<TrackerEditorState?>(null) }
    var showAutoSyncSheet by remember { mutableStateOf(false) }
    var removeSub by remember { mutableStateOf<TrackerSubscription?>(null) }
    var isMultiSelect by remember { mutableStateOf(false) }
    var showOnlyCustom by remember { mutableStateOf(false) }
    var selectedCustomUrls by remember { mutableStateOf<Set<String>>(emptySet()) }
    var addMenuAnchor by remember { mutableStateOf(Rect.Zero) }

    fun openSubscriptionMenu(sub: TrackerSubscription, anchor: Rect) {
        if (anchor == Rect.Zero) return
        liquidMenu?.show(
            anchorBoundsInRoot = anchor,
            alignEnd = false,
            items = listOf(
                LiquidMenuItem(
                    label = "同步此订阅",
                    icon = Icons.Rounded.Sync,
                    onClick = { onSyncOne(sub) },
                ),
                LiquidMenuItem(
                    label = "复制订阅地址",
                    icon = Icons.Rounded.ContentCopy,
                    onClick = {
                        copyText(context, sub.url)
                        toast?.show("已复制订阅地址")
                    },
                ),
                LiquidMenuItem(
                    label = "移除订阅",
                    icon = Icons.Rounded.DeleteOutline,
                    isDestructive = true,
                    dividerBefore = true,
                    onClick = { removeSub = sub },
                ),
            ),
        )
    }

    val allTrackers = remember(subscriptions, customTrackers) {
        val subTrackers = subscriptions.flatMap { it.trackers }
        // Custom trackers come first by default, followed by subscription trackers.
        (customTrackers + subTrackers)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    val displayedTrackers = remember(allTrackers, customTrackers, showOnlyCustom) {
        if (showOnlyCustom) allTrackers.filter { it in customTrackers } else allTrackers
    }

    androidx.activity.compose.BackHandler(enabled = isMultiSelect) {
        isMultiSelect = false
        selectedCustomUrls = emptySet()
    }

    AppDetailScaffold(
        title = "Tracker",
        onBack = onBack,
        actions = { backdrop ->
            LiquidButton(
                backdrop = backdrop,
                contentDescription = "自动同步",
                onClick = { showAutoSyncSheet = true },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = if (autoSyncEnabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            LiquidButton(
                backdrop = backdrop,
                enabled = subscriptions.isNotEmpty() && !isSyncing,
                contentDescription = "全部同步",
                onClick = { if (!isSyncing) onSyncAll() },
            ) {
                if (isSyncing) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        tint = if (subscriptions.isNotEmpty()) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Box(modifier = Modifier.onGloballyPositioned { addMenuAnchor = it.boundsInRoot() }) {
                LiquidButton(
                    backdrop = backdrop,
                    contentDescription = "添加",
                    onClick = {
                        if (addMenuAnchor != Rect.Zero) {
                            liquidMenu?.show(
                                anchorBoundsInRoot = addMenuAnchor,
                                alignEnd = true,
                                items = listOf(
                                    LiquidMenuItem(
                                        label = "添加订阅",
                                        icon = Icons.Rounded.RssFeed,
                                        onClick = { editor = TrackerEditorState.AddSubscription },
                                    ),
                                    LiquidMenuItem(
                                        label = "添加自定义 Tracker",
                                        icon = Icons.Rounded.Tune,
                                        onClick = { editor = TrackerEditorState.CustomBatch("") },
                                    ),
                                ),
                            )
                        }
                    },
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
    ) { topContentPadding, backdrop ->
        // Box wrapper for full-size positioning of floating multi-select bar
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface),
            ) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topContentPadding, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "subs_section") {
            val subValueColor = MaterialTheme.colorScheme.onSurfaceVariant
            PrismSection(
                title = "订阅",
                isFirst = true,
                footer = null,
            ) {
                if (subscriptions.isEmpty()) {
                    actionRow(title = "暂无订阅", showChevron = false)
                } else {
                    subscriptions.forEach { sub ->
                        var rowBounds = Rect.Zero
                        actionRow(
                            title = sub.label.ifBlank { "订阅地址" },
                            subtitle = sub.url,
                            value = "${sub.trackers.size} 条",
                            valueColor = subValueColor,
                            showChevron = false,
                            modifier = Modifier.onGloballyPositioned { rowBounds = it.boundsInRoot() },
                            onLongClick = { openSubscriptionMenu(sub, rowBounds) },
                            onClick = { openSubscriptionMenu(sub, rowBounds) },
                        )
                    }
                }
            }
        }

        item(key = "tracker_list_" + (if (showOnlyCustom) "custom" else "all")) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (showOnlyCustom) "自定义 Tracker（${customTrackers.size}）" else "Tracker List（${allTrackers.size}）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Explicit pill button with generous touch area (never inside DSL slots)
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(
                                if (showOnlyCustom) {
                                    primaryAccent.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                showOnlyCustom = !showOnlyCustom
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FilterAlt,
                            contentDescription = if (showOnlyCustom) "显示全部 Tracker" else "仅显示自定义 Tracker",
                            tint = if (showOnlyCustom) primaryAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(5.dp))
                        Text(
                            text = if (showOnlyCustom) "仅自定义" else "全部",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (showOnlyCustom) primaryAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val groupItems = remember(displayedTrackers) { displayedTrackers }
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                        .background(prismCardBg),
                ) {
                    Column {
                        if (groupItems.isEmpty()) {
                            PlainTrackerRow(
                                title = if (showOnlyCustom) "暂无自定义 Tracker" else "暂无生效 Tracker",
                                onClick = null,
                            )
                        } else {
                            groupItems.forEachIndexed { idx, url ->
                                val isCustom = url in customTrackers
                                val isChecked = isCustom && url in selectedCustomUrls
                                PlainTrackerRow(
                                    title = url,
                                    value = when {
                                        isMultiSelect -> null
                                        isCustom -> "自定义"
                                        else -> null
                                    },
                                    showCheckbox = isMultiSelect && isCustom,
                                    checked = isChecked,
                                    dimmed = false,
                                    onLongClick = {
                                        if (isCustom && !isMultiSelect) {
                                            isMultiSelect = true
                                            selectedCustomUrls = setOf(url)
                                        }
                                    },
                                    onClick = {
                                        when {
                                            isMultiSelect && isCustom -> {
                                                val next = if (isChecked) selectedCustomUrls - url else selectedCustomUrls + url
                                                selectedCustomUrls = next
                                            }
                                            isMultiSelect -> Unit
                                            isCustom -> copyText(context, url).also { toast?.show("已复制自定义 Tracker") }
                                            else -> {
                                                copyText(context, url)
                                                toast?.show("已复制 Tracker")
                                            }
                                        }
                                    },
                                )
                                if (idx < groupItems.lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 20.dp, end = 20.dp)
                                            .height(0.5.dp)
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

            }

        // Floating bottom multi-select bar (keeps header untouched)
        androidx.compose.animation.AnimatedVisibility(
            visible = isMultiSelect,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            val barBg = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { Capsule() },
                        effects = {
                            vibrancy()
                            blur(14f.dp.toPx())
                            lens(16f.dp.toPx(), 24f.dp.toPx())
                        },
                        shadow = { com.kyant.backdrop.shadow.Shadow(alpha = 0.22f) },
                        onDrawSurface = { drawRect(barBg) },
                    )
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "已选 ${selectedCustomUrls.size} 项",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = {
                            selectedCustomUrls = if (selectedCustomUrls.size == customTrackers.size) emptySet() else customTrackers.toSet()
                        },
                    ) {
                        Text(
                            text = if (selectedCustomUrls.size == customTrackers.size && customTrackers.isNotEmpty()) "取消全选" else "全选",
                            color = primaryAccent,
                        )
                    }
                    TextButton(
                        enabled = selectedCustomUrls.isNotEmpty(),
                        onClick = {
                            val remaining = customTrackers.filterNot { it in selectedCustomUrls }
                            onReplaceCustomTrackers(remaining.joinToString("\n"))
                            selectedCustomUrls = emptySet()
                            isMultiSelect = false
                        },
                    ) {
                        Text(
                            text = "删除",
                            color = if (selectedCustomUrls.isEmpty()) {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                    TextButton(
                        onClick = {
                            isMultiSelect = false
                            selectedCustomUrls = emptySet()
                        },
                    ) {
                        Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    // Add Subscription bottom sheet (single modal form over the detail page)
    if (editor == TrackerEditorState.AddSubscription) {
        var urlInput by remember { mutableStateOf("") }
        var labelInput by remember { mutableStateOf("") }
        val valid = isValidHttpUrl(urlInput.trim())
        AppBottomSheet(
            onDismissRequest = { editor = null },
            onLeadingClick = { editor = null },
            title = "添加订阅",
            actions = listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Check,
                    description = "添加并同步",
                    enabled = valid,
                    onClick = {
                        onAddSubscription(urlInput.trim(), labelInput.trim())
                        editor = null
                    },
                ),
            ),
        ) {
            PrismSection(title = "订阅信息", isFirst = true, footer = "保存后会立即同步一次该订阅") {
                textFieldRow(
                    title = "名称",
                    value = labelInput,
                    placeholder = "可选",
                    onValueChange = { labelInput = it },
                )
                textFieldRow(
                    title = "订阅地址",
                    value = urlInput,
                    placeholder = "https://.../best.txt",
                    isUrl = true,
                    isError = urlInput.isNotBlank() && !valid,
                    onValueChange = { urlInput = it },
                )
            }
            PrismSection(title = "常用预设", isFirst = false) {
                listOf(
                    "TrackersList Best" to "https://cf.trackerslist.com/best.txt",
                    "TrackersList All" to "https://cf.trackerslist.com/all.txt",
                    "animeTrackerList Best" to "https://raw.githubusercontent.com/DeSireFire/animeTrackerList/master/AT_best.txt",
                    "newTrackon Stable" to "https://newtrackon.com/api/stable",
                    "ngosang Best" to "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best.txt",
                    "XIU2 Best" to "https://raw.githubusercontent.com/XIU2/TrackersListCollection/master/best.txt",
                ).forEach { (label, url) ->
                    actionRow(
                        title = label,
                        subtitle = url,
                        showChevron = true,
                        onClick = {
                            onAddSubscription(url, label)
                            editor = null
                        },
                    )
                }
            }
        }
    }

    if (showAutoSyncSheet) {
        TrackerAutoSyncSheet(
            initialEnabled = autoSyncEnabled,
            initialIntervalHours = autoSyncIntervalHours,
            onSave = { enabled, hours ->
                onUpdateAutoSync(enabled, hours)
                showAutoSyncSheet = false
                toast?.show(
                    if (enabled) "已开启自动同步（每 ${formatSyncInterval(hours)}）" else "已关闭自动同步",
                )
            },
            onDismiss = { showAutoSyncSheet = false },
        )
    }

    // Custom trackers editor (add or batch edit) in a bottom sheet
    (editor as? TrackerEditorState.CustomBatch)?.let { state ->
        var text by remember(state.initialText) { mutableStateOf(state.initialText) }
        val isBatch = state.initialText.isNotBlank()
        AppBottomSheet(
            onDismissRequest = { editor = null },
            onLeadingClick = { editor = null },
            title = if (isBatch) "批量编辑自定义 Tracker" else "添加自定义 Tracker",
            actions = listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Check,
                    description = "保存",
                    enabled = text.lines().any { it.trim().isNotBlank() } || isBatch,
                    onClick = {
                        if (isBatch) onReplaceCustomTrackers(text) else onAddCustomTrackers(text)
                        editor = null
                    },
                ),
            ),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Text(
                    text = "每行输入一个 Tracker 地址（udp://、http://、https:// 或 wss://），以 # 开头为注释。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 5,
                    maxLines = 12,
                    placeholder = { Text("udp://tracker.opentrackr.org:1337/announce\nhttps://.../announce") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    // Confirm removal of a subscription
    removeSub?.let { sub ->
        AlertDialog(
            onDismissRequest = { removeSub = null },
            title = { Text("移除订阅") },
            text = { Text("确认移除订阅「${sub.label.ifBlank { sub.url }}」？移除后其包含的 Tracker 将从生效列表中去掉。") },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveSubscription(sub.id)
                        removeSub = null
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text("移除") }
            },
            dismissButton = {
                TextButton(onClick = { removeSub = null }) { Text("取消") }
            },
        )
    }
}

private fun copyText(context: android.content.Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("vela_tracker", text))
}


@Composable
private fun PlainTrackerRow(
    title: String,
    value: String? = null,
    showCheckbox: Boolean = false,
    checked: Boolean = false,
    dimmed: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = onLongClick,
                onClick = onClick ?: {},
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (dimmed) {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Spacer(modifier = Modifier.size(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showCheckbox) {
            Spacer(modifier = Modifier.size(10.dp))
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                    .background(
                        if (checked) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                    )
                    .padding(2.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (!checked) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                androidx.compose.foundation.shape.RoundedCornerShape(5.dp),
                            ),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private val TRACKER_SYNC_INTERVAL_PRESETS = listOf(
    6 to "6 小时",
    12 to "12 小时",
    24 to "24 小时",
    72 to "3 天",
    168 to "7 天",
)

private fun formatSyncInterval(hours: Int): String =
    TRACKER_SYNC_INTERVAL_PRESETS.firstOrNull { it.first == hours }?.second ?: "${hours} 小时"

@Composable
private fun TrackerAutoSyncSheet(
    initialEnabled: Boolean,
    initialIntervalHours: Int,
    onSave: (enabled: Boolean, intervalHours: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var enabled by remember(initialEnabled) { mutableStateOf(initialEnabled) }
    var selectedHours by remember(initialIntervalHours) { mutableStateOf(initialIntervalHours) }
    var customHoursText by remember(initialIntervalHours) { mutableStateOf(initialIntervalHours.toString()) }
    val parsedHours = customHoursText.trim().toIntOrNull()?.coerceIn(1, 720) ?: selectedHours
    val primaryColor = MaterialTheme.colorScheme.primary

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = "自动同步",
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                highlighted = true,
                onClick = { onSave(enabled, parsedHours) },
            ),
        ),
    ) {
        PrismSection(title = "同步设置", isFirst = true) {
            switchRow(
                key = "auto_sync_toggle",
                title = "自动同步订阅",
                checked = enabled,
                onCheckedChange = { enabled = it },
            )
            textFieldRow(
                title = "间隔（小时）",
                value = customHoursText,
                placeholder = "24",
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                onValueChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(3)
                    customHoursText = digits
                    digits.toIntOrNull()?.takeIf { it in 1..720 }?.let { selectedHours = it }
                },
            )
        }
        PrismSection(title = "常用间隔", isFirst = false) {
            TRACKER_SYNC_INTERVAL_PRESETS.forEach { (hours, label) ->
                val isSelected = parsedHours == hours
                actionRow(
                    key = "preset_$hours",
                    title = label,
                    value = if (isSelected) "已选" else null,
                    valueColor = primaryColor,
                    showChevron = false,
                    enabled = enabled,
                    onClick = {
                        selectedHours = hours
                        customHoursText = hours.toString()
                    },
                )
            }
        }
    }
}
