package com.mgp.app.ui.screens.search


import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Anchor
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dataset
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Sailing
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.plugin.PluginCardModel
import com.mgp.app.domain.plugin.PluginDetailModel
import com.mgp.app.domain.plugin.PluginFilterState
import com.mgp.app.domain.plugin.PluginGalleryItem
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.domain.plugin.PluginMetaItem
import com.mgp.app.domain.plugin.PluginResourceItem
import com.mgp.app.domain.plugin.PluginSearchItem
import com.mgp.app.domain.plugin.PluginUiAction
import com.mgp.app.domain.plugin.buildDynamicFilterOptions
import java.util.Locale
import com.mgp.app.ui.components.liquid.LiquidMenuItem
import com.mgp.app.ui.components.PosterThumbnail

data class PluginDetailUiState(
    val isLoading: Boolean = false,
    val detail: PluginDetailModel? = null,
    val error: String? = null,
)

fun pluginIconVector(iconKey: String?): ImageVector = when (iconKey?.trim()?.lowercase()) {
    "hd", "high_quality" -> Icons.Rounded.HighQuality
    "subtitle", "subtitles" -> Icons.Rounded.Subtitles
    "groups", "group" -> Icons.Rounded.Groups
    "code", "codec" -> Icons.Rounded.Code
    "schedule", "time", "duration" -> Icons.Rounded.Schedule
    "calendar", "date" -> Icons.Rounded.CalendarToday
    "person", "star_person" -> Icons.Rounded.Person
    "star", "rating" -> Icons.Rounded.Star
    "link" -> Icons.Rounded.Link
    "download" -> Icons.Rounded.Download
    "arrow_upward", "upload", "seeders" -> Icons.Rounded.ArrowUpward
    "tv" -> Icons.Rounded.Tv
    "video_library", "video" -> Icons.Rounded.VideoLibrary
    "movie" -> Icons.Rounded.Movie
    "anchor" -> Icons.Rounded.Anchor
    "sailing" -> Icons.Rounded.Sailing
    "hub" -> Icons.Rounded.Hub
    "dataset" -> Icons.Rounded.Dataset
    "pets" -> Icons.Rounded.Pets
    "fire" -> Icons.Rounded.LocalFireDepartment
    else -> Icons.Rounded.RssFeed
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun PluginResultCard(
    pluginItem: PluginSearchItem,
    media: MediaInfo?,
    isAdded: Boolean,
    isEnqueuing: Boolean,
    onCardClick: () -> Unit,
    onLongClick: () -> Unit,
    onCtaClick: () -> Unit,
) {
    val card = pluginItem.card
    val coverUrl = media?.coverUrl ?: card.coverUrl
    val eyebrow = media?.title?.takeIf { it.isNotBlank() } ?: card.eyebrow
    val isPosterSide = card.layout.equals("poster_side", ignoreCase = true)
    val reservePoster = card.posterPolicy.equals("reserve", ignoreCase = true)
    val showPoster = isPosterSide && (!coverUrl.isNullOrBlank() || reservePoster)
    val clampedAspect = card.posterAspect.coerceIn(0.5f, 1.6f)
    val posterHeight = if (clampedAspect > 1.0f) 118.dp else 154.dp
    val posterWidth = (posterHeight.value * clampedAspect).coerceIn(86f, 162f).dp

    // Borderless, cardless layout: items breathe via vertical whitespace,
    // paired with a crisp framed poster on the left when available.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onCardClick,
                onLongClick = onLongClick,
            ),
    ) {
        if (showPoster) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(posterHeight),
            ) {
                val posterShape = RoundedCornerShape(16.dp)
                PosterThumbnail(
                    coverUrl = coverUrl,
                    contentDescription = eyebrow ?: card.title,
                    shape = posterShape,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(posterWidth)
                        .height(posterHeight)
                        .border(
                            border = BorderStroke(
                                width = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            ),
                            shape = posterShape,
                        ),
                )
                Spacer(modifier = Modifier.width(14.dp))
                PluginResultCardBody(
                    card = card,
                    eyebrow = eyebrow,
                    media = media,
                    isAdded = isAdded,
                    isEnqueuing = isEnqueuing,
                    onCtaClick = onCtaClick,
                    fillHeight = true,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp),
                )
            }
        } else {
            PluginResultCardBody(
                card = card,
                eyebrow = eyebrow,
                media = media,
                isAdded = isAdded,
                isEnqueuing = isEnqueuing,
                onCtaClick = onCtaClick,
                fillHeight = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginResultCardBody(
    card: PluginCardModel,
    eyebrow: String?,
    media: MediaInfo?,
    isAdded: Boolean,
    isEnqueuing: Boolean,
    onCtaClick: () -> Unit,
    fillHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val hasExplicitRating = card.badge?.contains("★") == true ||
        card.footer.any { it.icon == "star" }
    val inlineRating = media?.rating?.takeIf { it > 0.0 && !hasExplicitRating }
    val hasExplicitYear = media?.year?.toString()?.let { y ->
        card.eyebrow?.contains(y) == true || card.footer.any { it.label == y }
    } == true
    val inlineYear = media?.year?.takeIf { !hasExplicitYear && !eyebrow.isNullOrBlank() && media.title == eyebrow }
    val isMonoEyebrow = card.eyebrowStyle.equals("mono", ignoreCase = true)

    Column(modifier = modifier) {
        Column(
            modifier = if (fillHeight) Modifier.weight(1f) else Modifier,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (!eyebrow.isNullOrBlank() || !card.badge.isNullOrBlank() || inlineRating != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!eyebrow.isNullOrBlank()) {
                        Text(
                            text = eyebrow,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = if (isMonoEyebrow) FontFamily.Monospace else FontFamily.Default,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (inlineYear != null) {
                        Text(
                            text = inlineYear.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (inlineRating != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = String.format(Locale.US, "%.1f", inlineRating),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (!card.badge.isNullOrBlank()) {
                        val badgeContainer = when (card.badgeTone) {
                            "tertiary" -> MaterialTheme.colorScheme.tertiaryContainer
                            "secondary" -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.primaryContainer
                        }
                        val badgeContent = when (card.badgeTone) {
                            "tertiary" -> MaterialTheme.colorScheme.onTertiaryContainer
                            "secondary" -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onPrimaryContainer
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeContainer,
                        ) {
                            Text(
                                text = card.badge,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = badgeContent,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }

            Text(
                text = card.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 14.5.sp,
                    lineHeight = 19.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (card.meta.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    card.meta.forEach { meta ->
                        PluginMetaPill(meta)
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (fillHeight) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                card.footer.forEach { footerItem ->
                    PluginMetaBadge(footerItem)
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            PluginCardCtaButton(
                ctaLabel = card.ctaLabel,
                ctaIcon = card.ctaIcon,
                ctaAction = card.ctaAction,
                isAdded = isAdded,
                isEnqueuing = isEnqueuing,
                onClick = onCtaClick,
            )
        }
    }
}

@Composable
private fun PluginCardCtaButton(
    ctaLabel: String?,
    ctaIcon: String?,
    ctaAction: PluginUiAction?,
    isAdded: Boolean,
    isEnqueuing: Boolean,
    onClick: () -> Unit,
) {
    val isDetailCta = ctaAction?.type == "open_detail"
    if (isDetailCta) {
        FilledTonalButton(
            onClick = onClick,
            elevation = ButtonDefaults.elevatedButtonElevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp,
                disabledElevation = 0.dp,
            ),
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            Icon(
                imageVector = pluginIconVector(ctaIcon ?: "link"),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = ctaLabel ?: "详情",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
    } else {
        Button(
            onClick = onClick,
            enabled = !isEnqueuing,
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp,
                disabledElevation = 0.dp,
            ),
            shape = CircleShape,
            colors = if (isAdded) {
                ButtonDefaults.filledTonalButtonColors()
            } else {
                ButtonDefaults.buttonColors()
            },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            when {
                isEnqueuing -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                }
                isAdded -> {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "已添加",
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                else -> {
                    Icon(
                        imageVector = pluginIconVector(ctaIcon ?: "download"),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = ctaLabel ?: "下载",
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginMetaPill(item: PluginMetaItem) {
    val containerColor = when (item.tone) {
        "primary" -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
    }
    val contentColor = when (item.tone) {
        "primary" -> MaterialTheme.colorScheme.onPrimaryContainer
        "muted" -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!item.icon.isNullOrBlank()) {
                Icon(
                    imageVector = pluginIconVector(item.icon),
                    contentDescription = null,
                    tint = contentColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(11.dp),
                )
            }
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PluginMetaBadge(item: PluginMetaItem) {
    val color = when (item.tone) {
        "primary" -> MaterialTheme.colorScheme.primary
        "muted" -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.9f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (!item.icon.isNullOrBlank()) {
            Icon(
                imageVector = pluginIconVector(item.icon),
                contentDescription = null,
                tint = color.copy(alpha = 0.8f),
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PluginDetailSheetContent(
    item: PluginSearchItem,
    detailState: PluginDetailUiState,
    sheetContainerColor: Color,
    existingTaskHashes: Set<String>,
    enqueuingResultIds: Set<String>,
    onRetry: () -> Unit,
    onCopyText: (String, String?) -> Unit,
    onOpenMagnet: (String) -> Unit,
    onDownloadResource: (PluginResourceItem) -> Unit,
    onNavigateToTasks: () -> Unit,
) {
    val detail = detailState.detail
    val coverUrl = detail?.backdropUrl ?: item.card.coverUrl
    val hasCover = !coverUrl.isNullOrBlank()
    val eyebrow = detail?.eyebrow ?: item.card.eyebrow
    val displayTitle = detail?.title ?: item.card.title
    val galleryItems = remember(detail?.gallery, coverUrl) {
        when {
            detail != null && detail.gallery.isNotEmpty() -> detail.gallery
            !coverUrl.isNullOrBlank() -> listOf(
                PluginGalleryItem(id = "cover:$coverUrl", thumbUrl = coverUrl, fullUrl = coverUrl, badge = "封面"),
            )
            else -> emptyList()
        }
    }
    var viewerStartIndex by remember(item.id) { mutableStateOf<Int?>(null) }

    Box(modifier = Modifier.fillMaxWidth()) {
        if (hasCover) {
            PosterThumbnail(
                coverUrl = coverUrl,
                contentDescription = eyebrow ?: displayTitle,
                shape = RectangleShape,
                showPlaceholder = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .align(Alignment.TopCenter),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to sheetContainerColor.copy(alpha = 0.18f),
                            0.28f to sheetContainerColor.copy(alpha = 0.32f),
                            0.55f to sheetContainerColor.copy(alpha = 0.78f),
                            0.78f to sheetContainerColor.copy(alpha = 0.95f),
                            1.0f to sheetContainerColor,
                        ),
                    ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Spacer(modifier = Modifier.height(if (hasCover) 38.dp else 24.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (!eyebrow.isNullOrBlank()) {
                    Text(
                        text = eyebrow,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaList = detail?.meta?.takeIf { it.isNotEmpty() } ?: item.card.footer
                if (metaList.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        metaList.forEach { PluginMetaBadge(it) }
                    }
                }
                detail?.secondaryLines.orEmpty().forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (detail?.tags?.isNotEmpty() == true) {
                    Text(
                        text = detail.tags.joinToString("  "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                detail?.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            if (galleryItems.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(galleryItems, key = { _, g -> g.id }) { index, g ->
                        Box(
                            modifier = Modifier
                                .width(138.dp)
                                .height(92.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { viewerStartIndex = index },
                        ) {
                            PosterThumbnail(
                                coverUrl = g.thumbUrl,
                                contentDescription = g.badge ?: "预览图 ${index + 1}",
                                shape = RectangleShape,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (!g.badge.isNullOrBlank() && galleryItems.size > 1) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.Black.copy(alpha = 0.58f),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(6.dp),
                                ) {
                                    Text(
                                        text = g.badge,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                val resources = detail?.resources.orEmpty()
                Text(
                    text = if (resources.isNotEmpty()) {
                        "${detail?.resourcesTitle ?: "磁力链接"} (${resources.size})"
                    } else {
                        detail?.resourcesTitle ?: "磁力链接"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                when {
                    detailState.isLoading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "正在获取详情与磁力...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    detailState.error != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "加载失败：${detailState.error}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            FilledTonalButton(
                                onClick = onRetry,
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Text("重试", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    resources.isEmpty() -> {
                        Text(
                            text = "暂无可用磁力链接",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            resources.forEach { res ->
                                val isAdded = res.infoHash.isNotBlank() &&
                                    res.infoHash.lowercase() in existingTaskHashes
                                val isEnqueuing = res.id in enqueuingResultIds
                                PluginResourceRow(
                                    resource = res,
                                    isAdded = isAdded,
                                    isEnqueuing = isEnqueuing,
                                    onRowClick = {
                                        if (isAdded) {
                                            onNavigateToTasks()
                                        } else {
                                            val openUri = res.openAction?.uri ?: res.magnetUri
                                            if (openUri.isNotBlank()) onOpenMagnet(openUri)
                                        }
                                    },
                                    onCopyClick = {
                                        val text = res.copyText ?: res.magnetUri
                                        if (text.isNotBlank()) onCopyText(text, "已复制磁力链接")
                                    },
                                    onActionClick = {
                                        if (isAdded) {
                                            onNavigateToTasks()
                                        } else {
                                            onDownloadResource(res)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val startIndex = viewerStartIndex
    if (startIndex != null && galleryItems.isNotEmpty()) {
        PluginGalleryViewerDialog(
            items = galleryItems,
            initialIndex = startIndex.coerceIn(0, galleryItems.lastIndex),
            onDismiss = { viewerStartIndex = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginResourceRow(
    resource: PluginResourceItem,
    isAdded: Boolean,
    isEnqueuing: Boolean,
    onRowClick: () -> Unit,
    onCopyClick: () -> Unit,
    onActionClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onRowClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = resource.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val sizeText = resource.sizeLabel.ifBlank {
                        if (resource.sizeBytes > 0L) formatBytes(resource.sizeBytes) else ""
                    }
                    if (sizeText.isNotBlank()) {
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.Medium,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    resource.shareDate?.let { date ->
                        Text(
                            text = date,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    resource.meta.forEach { PluginMetaBadge(it) }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onCopyClick,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制磁力链接",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Button(
                        onClick = onActionClick,
                        enabled = !isEnqueuing,
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 0.dp,
                            pressedElevation = 0.dp,
                            focusedElevation = 0.dp,
                            hoveredElevation = 0.dp,
                            disabledElevation = 0.dp,
                        ),
                        shape = CircleShape,
                        colors = if (isAdded) {
                            ButtonDefaults.filledTonalButtonColors()
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        when {
                            isEnqueuing -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            isAdded -> {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("已添加", style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), maxLines = 1, softWrap = false)
                            }
                            else -> {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("下载", style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginGalleryViewerDialog(
    items: List<PluginGalleryItem>,
    initialIndex: Int,
    onDismiss: () -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { items.size },
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(onClick = onDismiss),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val galleryItem = items[page]
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = Color.White.copy(alpha = 0.55f),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp),
                    )
                    PosterThumbnail(
                        coverUrl = galleryItem.fullUrl,
                        contentDescription = galleryItem.badge ?: "预览图 ${page + 1}",
                        shape = RectangleShape,
                        showPlaceholder = false,
                        contentScale = ContentScale.Fit,
                        maxTargetPx = 1280,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp, vertical = 48.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${items.size}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭预览",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}


/**
 * Maps plugin filter specs to multi-level Liquid Glass menu items (FLClash style):
 * - single-choice fields become drill-in sub menus (selecting a leaf closes the menu);
 * - multi-choice fields become drill-in sub menus with `keepsOpen` checkmark rows;
 * - switch fields become top-level `keepsOpen` checkmark rows.
 */
fun buildPluginFilterMenuItems(
    manifest: PluginManifest,
    allPluginItems: List<PluginSearchItem>,
    filterStateProvider: () -> PluginFilterState,
    onSelectSingle: (String, String?) -> Unit,
    onToggleMulti: (String, String) -> Unit,
    onToggleSwitch: (String) -> Unit,
): List<LiquidMenuItem> = manifest.filters.map { spec ->
    val options: List<Pair<String, Pair<String, Int>>> = when {
        spec.type == "switch" -> emptyList()
        spec.dynamicOptions -> buildDynamicFilterOptions(allPluginItems, spec).map { opt ->
            opt.value to (opt.label to opt.count)
        }
        else -> spec.options.map { opt ->
            opt.value to (opt.label to -1)
        }
    }

    when (spec.type) {
        "switch" -> {
            LiquidMenuItem(
                label = spec.label,
                selectedProvider = { spec.id in filterStateProvider().toggleValues },
                keepsOpen = true,
                onClick = { onToggleSwitch(spec.id) },
            )
        }
        "segmented_multi" -> {
            val visibleOptions = if (spec.dynamicOptions && options.isEmpty()) {
                listOf("__none__" to ("暂无选项" to -1))
            } else {
                options
            }
            LiquidMenuItem(
                label = spec.label,
                subItems = visibleOptions.map { (value, labelCount) ->
                    val (label, count) = labelCount
                    val isPlaceholder = value == "__none__"
                    LiquidMenuItem(
                        label = if (count >= 0) "$label ($count)" else label,
                        enabled = !isPlaceholder,
                        keepsOpen = !isPlaceholder,
                        selectedProvider = if (isPlaceholder) null else ({ value in filterStateProvider().multiValues[spec.id].orEmpty() }),
                        onClick = { onToggleMulti(spec.id, value) },
                    )
                },
            )
        }
        else -> {
            // segmented_single, drill_in_single
            val subItems = buildList {
                add(
                    LiquidMenuItem(
                        label = spec.allLabel,
                        selectedProvider = { filterStateProvider().singleValues[spec.id] == null },
                        onClick = { onSelectSingle(spec.id, null) },
                    ),
                )
                options.forEach { (value, labelCount) ->
                    val (label, count) = labelCount
                    add(
                        LiquidMenuItem(
                            label = if (count >= 0) "$label ($count)" else label,
                            selectedProvider = { filterStateProvider().singleValues[spec.id] == value },
                            onClick = { onSelectSingle(spec.id, value) },
                        ),
                    )
                }
            }
            LiquidMenuItem(
                label = spec.label,
                subItems = subItems,
            )
        }
    }
}
