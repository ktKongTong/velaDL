package dev.koft.veladl.ui.screens.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.liquid.LiquidMenuController
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.screens.TaskFilter
import dev.koft.veladl.ui.screens.TaskSortOrder

@Composable
internal fun TasksTopBar(
    backdrop: Backdrop,
    isSelectionMode: Boolean,
    selectedTaskCount: Int,
    hasTasks: Boolean,
    canSort: Boolean,
    hasVisibleTasks: Boolean,
    allVisibleSelected: Boolean,
    selectedFilter: TaskFilter,
    filterCounts: Map<TaskFilter, Int>,
    sortOrder: TaskSortOrder,
    hasRunningIncomplete: Boolean,
    hasPausedOrErrorIncomplete: Boolean,
    completedCount: Int,
    hasIncompleteTasks: Boolean,
    liquidMenu: LiquidMenuController?,
    onExitSelectionMode: () -> Unit,
    onToggleSelectAllVisible: () -> Unit,
    onSelectFilter: (TaskFilter) -> Unit,
    onEnterSelectionMode: () -> Unit,
    onSelectSortOrder: (TaskSortOrder) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRequestClearCompleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var filterAnchor by remember { mutableStateOf<Rect?>(null) }
    var sortAnchor by remember { mutableStateOf<Rect?>(null) }
    var overflowAnchor by remember { mutableStateOf<Rect?>(null) }

    if (isSelectionMode) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LiquidButton(
                    backdrop = backdrop,
                    contentDescription = "退出多选",
                    onClick = onExitSelectionMode,
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Text(
                    text = "已选 $selectedTaskCount 项",
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            LiquidButton(
                isCapsule = true,
                backdrop = backdrop,
                enabled = hasVisibleTasks,
                onClick = onToggleSelectAllVisible,
            ) {
                Text(
                    text = if (allVisibleSelected) "取消全选" else "全选",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (hasVisibleTasks) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        return
    }

    val selectedCount = filterCounts[selectedFilter] ?: 0
    val filterChipText = if (selectedCount > 0) {
        "${selectedFilter.label} $selectedCount"
    } else {
        selectedFilter.label
    }
    val isFiltered = selectedFilter != TaskFilter.ALL
    val canOpenOverflow = hasIncompleteTasks || completedCount > 0

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        LiquidButton(
            isCapsule = true,
            backdrop = backdrop,
            onClick = {
                filterAnchor?.let { anchor ->
                    liquidMenu?.show(
                        anchorBoundsInRoot = anchor,
                        alignEnd = false,
                        items = TaskFilter.entries.map { filter ->
                            val count = filterCounts[filter] ?: 0
                            val itemLabel = if (count > 0) "${filter.label} ($count)" else filter.label
                            LiquidMenuItem(
                                label = itemLabel,
                                selected = filter == selectedFilter,
                                onClick = { onSelectFilter(filter) },
                            )
                        },
                    )
                }
            },
            modifier = Modifier.onGloballyPositioned { filterAnchor = it.boundsInRoot() },
        ) {
            Text(
                text = filterChipText,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                color = if (isFiltered) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false,
            )
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "筛选任务状态",
                tint = if (isFiltered) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(18.dp),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton(
                backdrop = backdrop,
                contentDescription = "多选管理",
                enabled = hasTasks,
                onClick = onEnterSelectionMode,
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Icon(
                        imageVector = Icons.Rounded.Checklist,
                        contentDescription = null,
                        tint = if (hasTasks) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            LiquidButton(
                backdrop = backdrop,
                contentDescription = "排序",
                enabled = canSort,
                onClick = {
                    sortAnchor?.let { anchor ->
                        liquidMenu?.show(
                            anchorBoundsInRoot = anchor,
                            alignEnd = true,
                            items = TaskSortOrder.entries.map { order ->
                                LiquidMenuItem(
                                    label = order.label,
                                    selected = order == sortOrder,
                                    onClick = { onSelectSortOrder(order) },
                                )
                            },
                        )
                    }
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { sortAnchor = it.boundsInRoot() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Sort,
                        contentDescription = null,
                        tint = if (canSort) {
                            if (sortOrder != TaskSortOrder.DEFAULT) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            LiquidButton(
                backdrop = backdrop,
                contentDescription = "更多操作",
                enabled = canOpenOverflow,
                onClick = {
                    overflowAnchor?.let { anchor ->
                        val menuItems = buildList {
                            if (hasRunningIncomplete) {
                                add(
                                    LiquidMenuItem(
                                        label = "全部暂停",
                                        icon = Icons.Rounded.Pause,
                                        onClick = onPauseAll,
                                    ),
                                )
                            } else if (hasPausedOrErrorIncomplete) {
                                add(
                                    LiquidMenuItem(
                                        label = "全部继续",
                                        icon = Icons.Rounded.PlayArrow,
                                        onClick = onResumeAll,
                                    ),
                                )
                            }
                            if (completedCount > 0) {
                                add(
                                    LiquidMenuItem(
                                        label = "清理已完成",
                                        icon = Icons.Rounded.DeleteSweep,
                                        isDestructive = true,
                                        onClick = onRequestClearCompleted,
                                    ),
                                )
                            }
                        }
                        if (menuItems.isNotEmpty()) {
                            liquidMenu?.show(
                                anchorBoundsInRoot = anchor,
                                alignEnd = true,
                                items = menuItems,
                            )
                        }
                    }
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { overflowAnchor = it.boundsInRoot() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = null,
                        tint = if (canOpenOverflow) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TasksSelectionBatchBar(
    backdrop: Backdrop,
    hasSelection: Boolean,
    onResumeSelected: () -> Unit,
    onPauseSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val batchBarBg = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f)
    Box(
        modifier = modifier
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
                highlight = { Highlight.Default.copy(alpha = 0.7f) },
                shadow = { Shadow(alpha = 0.22f) },
                onDrawSurface = { drawRect(batchBarBg) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BatchActionItem(
                icon = Icons.Rounded.PlayArrow,
                label = "继续",
                enabled = hasSelection,
                tint = MaterialTheme.colorScheme.primary,
                onClick = onResumeSelected,
                modifier = Modifier.weight(1f),
            )
            BatchActionItem(
                icon = Icons.Rounded.Pause,
                label = "暂停",
                enabled = hasSelection,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onPauseSelected,
                modifier = Modifier.weight(1f),
            )
            BatchActionItem(
                icon = Icons.Rounded.DeleteOutline,
                label = "删除",
                enabled = hasSelection,
                tint = MaterialTheme.colorScheme.error,
                onClick = onDeleteSelected,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BatchActionItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fg = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}
