package dev.koft.veladl.ui.screens.search

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

internal fun filterHistoryItems(history: List<String>, rawQuery: String): List<String> {
    val query = rawQuery.trim()
    if (query.isEmpty()) return history
    val matches = history.filter {
        it.contains(query, ignoreCase = true) && !it.equals(query, ignoreCase = true)
    }
    return matches.ifEmpty {
        // If user already typed the exact current query (e.g. tapped search bar again), show all history.
        if (history.any { it.equals(query, ignoreCase = true) }) history else emptyList()
    }
}

@Composable
private fun HistorySectionHeader(
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "最近搜索",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "清空",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClear,
                )
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SearchInlineHistory(
    history: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    val leftFadeAlpha by animateFloatAsState(
        targetValue = if (rowState.canScrollBackward) 1f else 0f,
        label = "history_left_fade",
    )
    val rightFadeAlpha by animateFloatAsState(
        targetValue = if (rowState.canScrollForward) 1f else 0f,
        label = "history_right_fade",
    )
    Column(modifier = modifier.fillMaxWidth()) {
        HistorySectionHeader(onClear = onClear)
        Spacer(modifier = Modifier.height(8.dp))
        LazyRow(
            state = rowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    val fadePx = 28.dp.toPx().coerceAtMost(size.width / 2f)
                    if (size.width > 0f && fadePx > 0f) {
                        val fadeFraction = (fadePx / size.width).coerceIn(0f, 0.5f)
                        val startEdgeColor = Color.Black.copy(alpha = 1f - leftFadeAlpha)
                        val endEdgeColor = Color.Black.copy(alpha = 1f - rightFadeAlpha)
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0f to startEdgeColor,
                                fadeFraction to Color.Black,
                                (1f - fadeFraction) to Color.Black,
                                1f to endEdgeColor,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                },
        ) {
            items(history, key = { it }) { item ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onSelect(item) },
                            onLongClick = { onRemove(item) },
                        ),
                ) {
                    Text(
                        text = item,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SearchFloatingHistoryPanel(
    backdrop: Backdrop,
    items: List<String>,
    onSelect: (String) -> Unit,
    onFillQuery: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val panelShape = RoundedCornerShape(24.dp)
    val panelSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { panelShape },
                effects = {
                    vibrancy()
                    blur(16f.dp.toPx())
                    lens(12f.dp.toPx(), 20f.dp.toPx())
                },
                highlight = { Highlight.Default.copy(alpha = 0.65f) },
                shadow = { Shadow(alpha = 0.22f) },
                onDrawSurface = { drawRect(panelSurfaceColor) },
            )
            .clip(panelShape)
            .padding(vertical = 8.dp),
    ) {
        HistorySectionHeader(
            onClear = onClear,
            modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 4.dp, bottom = 6.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            items.forEachIndexed { index, historyItem ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .combinedClickable(
                            onClick = { onSelect(historyItem) },
                            onLongClick = { onRemove(historyItem) },
                        )
                        .padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = historyItem,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onFillQuery(historyItem) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NorthWest,
                            contentDescription = "填入搜索框",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
