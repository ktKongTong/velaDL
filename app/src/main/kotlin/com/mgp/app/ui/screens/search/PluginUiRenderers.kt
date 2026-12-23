package com.mgp.app.ui.screens.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.plugin.PluginCardModel
import com.mgp.app.domain.plugin.PluginDetailModel
import com.mgp.app.domain.plugin.PluginDynamicOption
import com.mgp.app.domain.plugin.PluginFilterFieldSpec
import com.mgp.app.domain.plugin.PluginFilterState
import com.mgp.app.domain.plugin.PluginGalleryItem
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.domain.plugin.PluginMetaItem
import com.mgp.app.domain.plugin.PluginResourceItem
import com.mgp.app.domain.plugin.PluginSearchItem
import com.mgp.app.domain.plugin.PluginUiAction
import com.mgp.app.domain.plugin.buildDynamicFilterOptions
import com.mgp.app.ui.components.PosterThumbnail
import java.util.Locale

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
    val posterHeight = if (clampedAspect > 1.0f) 116.dp else 152.dp
    val posterWidth = (posterHeight.value * clampedAspect).coerceIn(84f, 160f).dp

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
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
                PosterThumbnail(
                    coverUrl = coverUrl,
                    contentDescription = eyebrow ?: card.title,
                    shape = RectangleShape,
                    modifier = Modifier
                        .width(posterWidth)
                        .fillMaxHeight(),
                )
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
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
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
                    fontSize = 13.5.sp,
                    lineHeight = 17.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (card.meta.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    card.meta.forEach { meta ->
                        PluginMetaBadge(meta)
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (fillHeight) 6.dp else 8.dp),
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
            Spacer(modifier = Modifier.width(6.dp))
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
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(30.dp),
        ) {
            Icon(
                imageVector = pluginIconVector(ctaIcon ?: "link"),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = ctaLabel ?: "详情",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
            )
        }
    } else {
        Button(
            onClick = onClick,
            enabled = !isEnqueuing,
            shape = CircleShape,
            colors = if (isAdded) {
                ButtonDefaults.filledTonalButtonColors()
            } else {
                ButtonDefaults.buttonColors()
            },
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
            modifier = Modifier.height(30.dp),
        ) {
            when {
                isEnqueuing -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 2.dp,
                    )
                }
                isAdded -> {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("已添加", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
                else -> {
                    Icon(
                        imageVector = pluginIconVector(ctaIcon ?: "download"),
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = ctaLabel ?: "下载",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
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

@Composable
fun PluginFilterSheetContent(
    manifest: PluginManifest,
    allPluginItems: List<PluginSearchItem>,
    resultCount: Int,
    filterState: PluginFilterState,
    onSelectSingle: (String, String?) -> Unit,
    onToggleMulti: (String, String) -> Unit,
    onToggleSwitch: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pickingSpec by remember { mutableStateOf<PluginFilterFieldSpec?>(null) }
    val activePick = pickingSpec
    if (activePick != null) {
        val dynamicOptions = remember(allPluginItems, activePick) {
            if (activePick.dynamicOptions) {
                buildDynamicFilterOptions(allPluginItems, activePick)
            } else {
                activePick.options.map { PluginDynamicOption(it.value, it.label, count = -1) }
            }
        }
        val selected = filterState.singleValues[activePick.id]
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { pickingSpec = null },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "选择${activePick.label}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                PluginSelectableRow(
                    title = activePick.allLabel,
                    trailingCount = null,
                    selected = selected == null,
                    onClick = {
                        onSelectSingle(activePick.id, null)
                        pickingSpec = null
                    },
                )
                dynamicOptions.forEach { opt ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    PluginSelectableRow(
                        title = opt.label,
                        trailingCount = opt.count.takeIf { it >= 0 },
                        selected = selected == opt.value,
                        onClick = {
                            onSelectSingle(activePick.id, opt.value)
                            pickingSpec = null
                        },
                    )
                }
            }
        }
        return
    }

    val segmentedSpecs = manifest.filters.filter {
        it.type == "segmented_single" || it.type == "segmented_multi"
    }
    val rowSpecs = manifest.filters.filter {
        it.type == "drill_in_single" || it.type == "switch"
    }
    val anyActive = filterState.hasActiveFilter

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "筛选 ${manifest.name}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (anyActive) {
                TextButton(
                    onClick = onClearAll,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("重置")
                }
            }
        }

        segmentedSpecs.forEach { spec ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val multiSelected = filterState.multiValues[spec.id].orEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = spec.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (spec.type == "segmented_multi" && multiSelected.size > 1) {
                        Text(
                            text = if (spec.matchMode == "any") "任一包含" else "同时包含",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    spec.options.forEach { option ->
                        val selected = if (spec.type == "segmented_single") {
                            filterState.singleValues[spec.id] == option.value
                        } else {
                            option.value in multiSelected
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                )
                                .clickable {
                                    if (spec.type == "segmented_single") {
                                        onSelectSingle(spec.id, if (selected) null else option.value)
                                    } else {
                                        onToggleMulti(spec.id, option.value)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        if (rowSpecs.isNotEmpty()) {
            val visibleRowSpecs = rowSpecs.filter { spec ->
                if (spec.type == "drill_in_single" && spec.dynamicOptions) {
                    buildDynamicFilterOptions(allPluginItems, spec).isNotEmpty() ||
                        filterState.singleValues[spec.id] != null
                } else {
                    true
                }
            }
            if (visibleRowSpecs.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        visibleRowSpecs.forEachIndexed { idx, spec ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                )
                            }
                            if (spec.type == "drill_in_single") {
                                val currentVal = filterState.singleValues[spec.id]
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { pickingSpec = spec }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = spec.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(start = 12.dp),
                                    ) {
                                        Text(
                                            text = currentVal ?: "全部",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (currentVal != null) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            } else {
                                val checked = spec.id in filterState.toggleValues
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleSwitch(spec.id) }
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = spec.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Switch(
                                        checked = checked,
                                        onCheckedChange = { onToggleSwitch(spec.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = onDismiss,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("显示 $resultCount 条结果", maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun PluginSelectableRow(
    title: String,
    trailingCount: Int?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 12.dp),
        ) {
            if (trailingCount != null) {
                Text(
                    text = "$trailingCount",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "已选中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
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
                            0f to sheetContainerColor.copy(alpha = 0.25f),
                            0.42f to sheetContainerColor.copy(alpha = 0.68f),
                            0.78f to sheetContainerColor.copy(alpha = 0.94f),
                            1f to sheetContainerColor,
                        ),
                    ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = if (hasCover) 36.dp else 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(
                            if (hasCover) {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            },
                        ),
                )
            }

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
                                        val openUri = res.openAction?.uri ?: res.magnetUri
                                        if (openUri.isNotBlank()) onOpenMagnet(openUri)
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
                        shape = CircleShape,
                        colors = if (isAdded) {
                            ButtonDefaults.filledTonalButtonColors()
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        when {
                            isEnqueuing -> CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                            isAdded -> {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("已添加", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                            else -> {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("下载", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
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
