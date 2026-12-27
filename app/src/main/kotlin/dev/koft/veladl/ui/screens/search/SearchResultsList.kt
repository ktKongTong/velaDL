package dev.koft.veladl.ui.screens.search

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.plugin.PluginCardModel
import dev.koft.veladl.domain.plugin.PluginSearchItem
import dev.koft.veladl.ui.components.EmptyIllustrationKind
import dev.koft.veladl.ui.components.PrismEmptyState

@Composable
internal fun SearchInitialLoadingState(
    sourceName: String?,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(top = topPadding),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(30.dp),
                strokeWidth = 2.5.dp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = if (sourceName != null) "正在搜索 $sourceName..." else "请先启用搜索源...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SearchResultsList(
    listState: LazyListState,
    topPadding: Dp,
    bottomPadding: Dp,
    needsStoragePermChip: Boolean,
    showInlineHistory: Boolean,
    history: List<String>,
    hasSearched: Boolean,
    sourceErrors: List<String>,
    results: List<MagnetResult>,
    resolvedMedia: Map<String, MediaInfo>,
    enqueuingResultIds: Set<String>,
    isLoadingMore: Boolean,
    hasMore: Boolean,
    loadMoreError: String?,
    isResultInTasks: (MagnetResult) -> Boolean,
    onNavigateToSettings: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onCardClick: (MagnetResult, PluginSearchItem) -> Unit,
    onCardLongClick: (MagnetResult, PluginSearchItem) -> Unit,
    onCtaClick: (MagnetResult, PluginSearchItem, Boolean) -> Unit,
    onRetryLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = topPadding + 8.dp,
            bottom = bottomPadding,
        ),
    ) {
        if (needsStoragePermChip) {
            item(key = "storage_perm_chip") {
                StoragePermissionNoticeChip(onClick = onNavigateToSettings)
            }
        }

        if (showInlineHistory) {
            item(key = "recent_history") {
                SearchInlineHistory(
                    history = history,
                    onSelect = onSelectHistory,
                    onRemove = onRemoveHistory,
                    onClear = onClearHistory,
                )
            }
        }

        if (results.isEmpty()) {
            item(key = "empty_state") {
                val hasSourceErrors = hasSearched && sourceErrors.isNotEmpty()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(440.dp),
                ) {
                    PrismEmptyState(
                        kind = if (hasSearched) EmptyIllustrationKind.SearchNone else EmptyIllustrationKind.SearchReady,
                        label = when {
                            hasSourceErrors -> "搜索源连接异常"
                            hasSearched -> "未找到相关资源"
                            else -> "开始搜索"
                        },
                        action = if (hasSourceErrors) {
                            {
                                FilledTonalButton(
                                    onClick = onNavigateToSettings,
                                    shape = CircleShape,
                                ) {
                                    Text("检查搜索源设置", maxLines = 1, softWrap = false)
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        } else {
            items(results, key = { it.id }) { item ->
                val isAdded = isResultInTasks(item)
                val media = resolvedMedia[item.id] ?: item.inlineMedia
                val pluginItem = item.pluginItem ?: PluginSearchItem(
                    id = item.id,
                    title = item.title,
                    card = PluginCardModel(title = item.title),
                    torrentUrl = item.torrentUrl,
                    magnetUri = item.magnetUri,
                    infoHash = item.infoHash,
                )
                PluginResultCard(
                    pluginItem = pluginItem,
                    media = media,
                    isAdded = isAdded,
                    isEnqueuing = item.id in enqueuingResultIds,
                    onCardClick = { onCardClick(item, pluginItem) },
                    onLongClick = { onCardLongClick(item, pluginItem) },
                    onCtaClick = { onCtaClick(item, pluginItem, isAdded) },
                )
            }

            item(key = "pagination_footer") {
                SearchPaginationFooter(
                    isLoadingMore = isLoadingMore,
                    hasMore = hasMore,
                    loadMoreError = loadMoreError,
                    resultCount = results.size,
                    onRetry = onRetryLoadMore,
                )
            }
        }
    }
}

@Composable
private fun StoragePermissionNoticeChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "需授权存储权限以保存至公共目录",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SearchPaginationFooter(
    isLoadingMore: Boolean,
    hasMore: Boolean,
    loadMoreError: String?,
    resultCount: Int,
    onRetry: () -> Unit,
) {
    when {
        isLoadingMore -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "正在加载更多...",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        loadMoreError != null -> {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = loadMoreError,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("重试", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        !hasMore -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "已加载全部结果 · 共 $resultCount 条",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                )
            }
        }
    }
}
