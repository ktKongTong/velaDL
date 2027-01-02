package dev.koft.veladl.ui.screens.search

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import dev.koft.veladl.data.plugin.LoadedPlugin
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginFilterState
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.PluginSearchItem
import dev.koft.veladl.ui.components.PluginSourceIcon
import dev.koft.veladl.ui.components.pluginIconVector
import dev.koft.veladl.ui.components.liquid.LiquidButton
import dev.koft.veladl.ui.components.liquid.LiquidMenuController
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.components.liquid.LiquidSearchBarSurface
import dev.koft.veladl.ui.screens.SearchSortOrder

@Composable
internal fun SearchFloatingBar(
    backdrop: Backdrop,
    queryState: TextFieldState,
    isSearching: Boolean,
    isRefreshing: Boolean,
    enabledSources: List<SearchSource>,
    activeSearchSource: SearchSource?,
    selectedSearchSourceId: String?,
    loadedPlugins: List<LoadedPlugin>,
    pluginManager: PluginManager,
    activePluginManifest: PluginManifest?,
    activePluginItems: List<PluginSearchItem>,
    pluginFilterState: PluginFilterState,
    liveFilterStateProvider: () -> PluginFilterState,
    sortOrder: SearchSortOrder,
    availableSortOrders: List<SearchSortOrder>,
    hasResults: Boolean,
    liquidMenu: LiquidMenuController?,
    splitLayout: Boolean = false,
    isSearchExpanded: Boolean = true,
    searchFocusRequester: FocusRequester = remember { FocusRequester() },
    onExpandSearch: () -> Unit = {},
    onDismissKeyboard: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onSubmitQuery: (String) -> Unit,
    onCancelSearch: () -> Unit,
    onSelectSource: (String) -> Unit,
    onSelectSortOrder: (SearchSortOrder) -> Unit,
    onSelectSingleFilter: (String, String?) -> Unit,
    onToggleMultiFilter: (String, String) -> Unit,
    onToggleSwitchFilter: (String) -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchSourceAnchor by remember { mutableStateOf<Rect?>(null) }
    var sortAnchor by remember { mutableStateOf<Rect?>(null) }
    var filterAnchor by remember { mutableStateOf<Rect?>(null) }

    val activeLoadedPlugin = remember(activeSearchSource, loadedPlugins) {
        activeSearchSource?.let { pluginManager.resolveForSource(it) }
    }
    val hasPluginFilters = activePluginManifest?.filters?.isNotEmpty() == true
    val activeFilterCount = if (hasPluginFilters) pluginFilterState.activeCount else 0
    val showToolbarButtons = activePluginManifest != null || hasResults

    val showSourceMenu: () -> Unit = {
        onDismissKeyboard()
        searchSourceAnchor?.let { anchor ->
            liquidMenu?.show(
                anchorBoundsInRoot = anchor,
                alignEnd = false,
                items = enabledSources.map { source ->
                    val loadedPlugin = pluginManager.resolveForSource(source)
                    LiquidMenuItem(
                        label = source.name,
                        icon = if (loadedPlugin?.iconFile != null) {
                            null
                        } else {
                            searchSourceIcon(source, pluginManager)
                        },
                        leadingContent = if (loadedPlugin?.iconFile != null) {
                            {
                                PluginSourceIcon(
                                    plugin = loadedPlugin,
                                    modifier = Modifier.size(18.dp),
                                    contentDescription = null,
                                )
                            }
                        } else {
                            null
                        },
                        selected = selectedSearchSourceId == source.id,
                        onClick = { onSelectSource(source.id) },
                    )
                },
            )
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (splitLayout) {
            LiquidSearchBarSurface(backdrop = backdrop) {
                SearchSourceTrigger(
                    enabled = enabledSources.isNotEmpty(),
                    activeSearchSource = activeSearchSource,
                    activeLoadedPlugin = activeLoadedPlugin,
                    pluginManager = pluginManager,
                    showLabel = true,
                    onAnchorChanged = { searchSourceAnchor = it },
                    onClick = showSourceMenu,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(180)) +
                        expandHorizontally(
                            expandFrom = Alignment.End,
                            clip = false,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f),
                        )) togetherWith (fadeOut(animationSpec = tween(130)) +
                        shrinkHorizontally(
                            shrinkTowards = Alignment.End,
                            clip = false,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 400f),
                        )) using SizeTransform(clip = false)
                },
                contentAlignment = Alignment.CenterEnd,
                label = "wide_search_expand",
            ) { expanded ->
                if (expanded) {
                    LiquidSearchBarSurface(
                        backdrop = backdrop,
                        modifier = Modifier
                            .width(WIDE_SEARCH_BAR_WIDTH)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { runCatching { searchFocusRequester.requestFocus() } },
                            ),
                    ) {
                        SearchInputContent(
                            queryState = queryState,
                            activeSearchSource = activeSearchSource,
                            isSearching = isSearching,
                            isRefreshing = isRefreshing,
                            startPaddingDp = 16.dp,
                            focusRequester = searchFocusRequester,
                            onFocusChanged = onFocusChanged,
                            onSubmitQuery = onSubmitQuery,
                            onCancelSearch = onCancelSearch,
                        )
                    }
                } else {
                    LiquidButton(
                        backdrop = backdrop,
                        contentDescription = "搜索",
                        onClick = onExpandSearch,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f)) {
                LiquidSearchBarSurface(
                    backdrop = backdrop,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SearchSourceTrigger(
                        enabled = enabledSources.isNotEmpty(),
                        activeSearchSource = activeSearchSource,
                        activeLoadedPlugin = activeLoadedPlugin,
                        pluginManager = pluginManager,
                        showLabel = false,
                        onAnchorChanged = { searchSourceAnchor = it },
                        onClick = showSourceMenu,
                    )

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    )

                    SearchInputContent(
                        queryState = queryState,
                        activeSearchSource = activeSearchSource,
                        isSearching = isSearching,
                        isRefreshing = isRefreshing,
                        startPaddingDp = 10.dp,
                        focusRequester = searchFocusRequester,
                        onFocusChanged = onFocusChanged,
                        onSubmitQuery = onSubmitQuery,
                        onCancelSearch = onCancelSearch,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showToolbarButtons,
            enter = fadeIn(animationSpec = tween(200)) +
                expandHorizontally(
                    expandFrom = Alignment.End,
                    clip = false,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f),
                ),
            exit = fadeOut(animationSpec = tween(150)) +
                shrinkHorizontally(
                    shrinkTowards = Alignment.End,
                    clip = false,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f),
                ),
        ) {
            Row(
                modifier = Modifier.padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidButton(
                    backdrop = backdrop,
                    contentDescription = "排序：${sortOrder.label}",
                    onClick = {
                        onDismissKeyboard()
                        sortAnchor?.let { anchor ->
                            liquidMenu?.show(
                                anchorBoundsInRoot = anchor,
                                alignEnd = true,
                                items = availableSortOrders.map { order ->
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
                            tint = if (sortOrder != SearchSortOrder.DEFAULT) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(20.dp),
                        )
                        if (sortOrder != SearchSortOrder.DEFAULT) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 8.dp, end = 8.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = hasPluginFilters,
                    enter = fadeIn(animationSpec = tween(220)) +
                        scaleIn(
                            initialScale = 0.86f,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                        ) +
                        expandHorizontally(
                            expandFrom = Alignment.End,
                            clip = false,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 400f),
                        ),
                    exit = fadeOut(animationSpec = tween(150)) +
                        scaleOut(
                            targetScale = 0.86f,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 400f),
                        ) +
                        shrinkHorizontally(
                            shrinkTowards = Alignment.End,
                            clip = false,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 400f),
                        ),
                ) {
                    val filterManifest = activePluginManifest ?: return@AnimatedVisibility
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidButton(
                            backdrop = backdrop,
                            contentDescription = "筛选 ${filterManifest.name}",
                            onClick = {
                                onDismissKeyboard()
                                filterAnchor?.let { anchor ->
                                    fun buildItems(filterState: PluginFilterState): List<LiquidMenuItem> {
                                        val base = buildPluginFilterMenuItems(
                                            manifest = filterManifest,
                                            allPluginItems = activePluginItems,
                                            filterStateProvider = { filterState },
                                            onSelectSingle = onSelectSingleFilter,
                                            onToggleMulti = onToggleMultiFilter,
                                            onToggleSwitch = onToggleSwitchFilter,
                                        )
                                        if (!filterState.hasActiveFilter) return base
                                        return base + LiquidMenuItem(
                                            label = "重置筛选",
                                            icon = Icons.Rounded.RestartAlt,
                                            dividerBefore = true,
                                            onClick = onClearFilters,
                                        )
                                    }
                                    liquidMenu?.show(
                                        anchorBoundsInRoot = anchor,
                                        alignEnd = true,
                                        items = buildItems(liveFilterStateProvider()),
                                        itemsProvider = { buildItems(liveFilterStateProvider()) },
                                    )
                                }
                            },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { filterAnchor = it.boundsInRoot() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FilterAlt,
                                    contentDescription = null,
                                    tint = if (activeFilterCount > 0) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.size(20.dp),
                                )
                                if (activeFilterCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 7.dp, end = 7.dp)
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = activeFilterCount.toString(),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 9.sp,
                                                lineHeight = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            maxLines = 1,
                                            softWrap = false,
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

internal val WIDE_SEARCH_BAR_WIDTH = 340.dp

@Composable
private fun SearchSourceTrigger(
    enabled: Boolean,
    activeSearchSource: SearchSource?,
    activeLoadedPlugin: LoadedPlugin?,
    pluginManager: PluginManager,
    showLabel: Boolean,
    onAnchorChanged: (Rect) -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .onGloballyPositioned { onAnchorChanged(it.boundsInRoot()) }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(
                start = 14.dp,
                end = if (showLabel) 12.dp else 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (showLabel) 6.dp else 2.dp),
    ) {
        if (activeLoadedPlugin?.iconFile != null) {
            PluginSourceIcon(
                plugin = activeLoadedPlugin,
                contentDescription = "搜索源：${activeSearchSource?.name}",
                modifier = Modifier.size(20.dp),
            )
        } else {
            Icon(
                imageVector = searchSourceIcon(activeSearchSource, pluginManager),
                contentDescription = activeSearchSource?.let { "搜索源：${it.name}" } ?: "切换搜索源：全部",
                tint = if (activeSearchSource != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(19.dp),
            )
        }
        if (showLabel) {
            Text(
                text = activeSearchSource?.name ?: "全部搜索源",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
        }
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = if (showLabel) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else if (activeSearchSource != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(if (showLabel) 18.dp else 14.dp),
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SearchInputContent(
    queryState: TextFieldState,
    activeSearchSource: SearchSource?,
    isSearching: Boolean,
    isRefreshing: Boolean,
    startPaddingDp: androidx.compose.ui.unit.Dp,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onSubmitQuery: (String) -> Unit,
    onCancelSearch: () -> Unit,
) {
    BasicTextField(
        state = queryState,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = KeyboardActionHandler {
            onSubmitQuery(queryState.text.toString())
        },
        decorator = TextFieldDecorator { innerTextField ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (queryState.text.isEmpty()) {
                    Text(
                        text = if (activeSearchSource != null) {
                            "在 ${activeSearchSource.name} 中搜索"
                        } else {
                            "输入关键词或粘贴磁力链接"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .focusRequester(focusRequester)
            .padding(
                start = startPaddingDp,
                end = if (isSearching || queryState.text.isNotEmpty()) 4.dp else 16.dp,
            )
            .onFocusChanged { onFocusChanged(it.isFocused) },
    )

    // Keyword search shows a cancellable loading button; pull-to-refresh uses only the pull indicator below.
    if (isSearching && !isRefreshing) {
        Box(
            modifier = Modifier
                .padding(end = 4.dp)
                .size(40.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onCancelSearch,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = Icons.Rounded.Stop,
                contentDescription = "停止搜索",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(12.dp),
            )
        }
    } else if (queryState.text.isNotEmpty()) {
        Box(
            modifier = Modifier
                .padding(end = 4.dp)
                .size(40.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { queryState.clearText() },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Clear,
                contentDescription = "清除",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    } else {
        Spacer(modifier = Modifier.width(8.dp))
    }
}

internal fun searchSourceIcon(source: SearchSource?, manager: PluginManager? = null): ImageVector {
    if (source == null) return Icons.Rounded.TravelExplore
    val manifest = manager?.resolveForSource(source)?.manifest
    return if (manifest != null) {
        pluginIconVector(manifest.icon)
    } else {
        Icons.Rounded.RssFeed
    }
}
