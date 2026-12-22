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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.MediaInfo
import com.mgp.app.domain.model.MediaSource
import com.mgp.app.domain.model.ParsedReleaseTitle
import com.mgp.app.domain.model.SubtitleLanguage
import com.mgp.app.domain.model.formatBytes
import com.mgp.app.domain.model.isEligibleForMediaScraping
import com.mgp.app.ui.components.PosterThumbnail
import java.util.Locale

/**
 * Structured, chip-free filter sheet for Mikan search results.
 * - Quality: fixed 5-segment selector (720p / 1080p / 2160p / 4K / 8K).
 * - Subtitle language: independent multi-select 4-segment selector (简中 / 繁中 / 日 / 英).
 * - Release group: clean drill-in list with checkmarks & counts.
 * - Batch only: switch row.
 */
@Composable
fun MikanFilterSheetContent(
    resultCount: Int,
    facets: MikanFacets,
    filter: MikanFilterState,
    hasActiveMediaFilter: Boolean,
    onSelectReleaseGroup: (String?) -> Unit,
    onSelectQuality: (MikanQuality?) -> Unit,
    onToggleSubtitleLanguage: (SubtitleLanguage) -> Unit,
    onToggleBatchOnly: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pickingGroup by remember { mutableStateOf(false) }
    val anyActive = filter.hasActiveFilter || hasActiveMediaFilter

    if (pickingGroup) {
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
                    onClick = { pickingGroup = false },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "选择字幕组",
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
                SelectableListRow(
                    title = "全部字幕组",
                    trailingCount = null,
                    selected = filter.releaseGroup == null,
                    onClick = {
                        onSelectReleaseGroup(null)
                        pickingGroup = false
                    },
                )
                facets.releaseGroups.forEach { opt ->
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                    SelectableListRow(
                        title = opt.value,
                        trailingCount = opt.count,
                        selected = filter.releaseGroup == opt.value,
                        onClick = {
                            onSelectReleaseGroup(opt.value)
                            pickingGroup = false
                        },
                    )
                }
            }
        }
        return
    }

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
                text = "筛选蜜柑资源",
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

        // Fixed quality segmented selector: 720p / 1080p / 2160p / 4K / 8K
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "画质",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SegmentedSelectorRow(
                options = MikanQuality.entries,
                labelOf = { it.label },
                isSelected = { filter.quality == it },
                onToggle = { quality ->
                    onSelectQuality(if (filter.quality == quality) null else quality)
                },
            )
        }

        // Independent subtitle language multi-select: 简中 / 繁中 / 日 / 英
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "字幕语言",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (filter.subtitleLanguages.size > 1) {
                    Text(
                        text = "同时包含",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
            }
            SegmentedSelectorRow(
                options = SubtitleLanguage.entries,
                labelOf = { it.label },
                isSelected = { it in filter.subtitleLanguages },
                onToggle = onToggleSubtitleLanguage,
            )
        }

        // Drill-in list row for release group & switch row for batch packs
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                if (facets.releaseGroups.isNotEmpty() || filter.releaseGroup != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pickingGroup = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "字幕组",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(start = 12.dp),
                        ) {
                            Text(
                                text = filter.releaseGroup ?: "全部",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (filter.releaseGroup != null) {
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
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleBatchOnly)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "仅合集",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Switch(
                        checked = filter.batchOnly,
                        onCheckedChange = { onToggleBatchOnly() },
                    )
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
private fun <T> SegmentedSelectorRow(
    options: List<T>,
    labelOf: (T) -> String,
    isSelected: (T) -> Boolean,
    onToggle: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { option ->
            val selected = isSelected(option)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            Color.Transparent
                        },
                    )
                    .clickable { onToggle(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(option),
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

@Composable
private fun SelectableListRow(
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
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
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

/**
 * Compact, balanced card designed specifically for Mikan RSS results.
 * - Omits seeder/leecher counts (not supplied by Mikan RSS).
 * - Aligns a crisp 60×84 poster alongside 3 tight content rows with zero dead space.
 * - Keeps the strong accent color strictly for the Download CTA so pills never compete visually.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MikanResultCard(
    item: MagnetResult,
    parsed: ParsedReleaseTitle?,
    media: MediaInfo?,
    isEnqueuing: Boolean,
    isAdded: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onActionClick: () -> Unit,
) {
    val episodeLabel = parsed?.episodeLabel
    val releaseGroup = parsed?.releaseGroup
    val resolution = parsed?.resolution
    val codec = parsed?.codec
    val subtitleTag = parsed?.subtitleTag
    val hasMetaRow = (media == null && episodeLabel != null) ||
        releaseGroup != null ||
        resolution != null ||
        codec != null ||
        subtitleTag != null
    val publishedLabel = remember(item.publishedAtEpochMs) {
        item.publishedAtEpochMs?.let { formatPublishedLabel(it) }
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp),
        ) {
            PosterThumbnail(
                coverUrl = media?.coverUrl,
                contentDescription = media?.title,
                shape = RectangleShape,
                modifier = Modifier
                    .width(104.dp)
                    .fillMaxHeight(),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                // Top content yields softly via weight(1f) so the bottom CTA is never squished.
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Optional compact anime identity line (only when metadata resolved)
                    if (media != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = media.title,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                media.year?.let { year ->
                                    Text(
                                        text = "$year",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                            if (episodeLabel != null) {
                                Spacer(modifier = Modifier.width(6.dp))
                                EpisodeBadge(label = episodeLabel, isBatch = parsed.isBatch)
                            }
                        }
                    }

                    // Release title (clean 2 lines)
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 13.5.sp,
                            lineHeight = 17.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Quiet icon + label metadata row (no dot separators, no tap-to-filter)
                    if (hasMetaRow) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (media == null && episodeLabel != null) {
                                EpisodeBadge(label = episodeLabel, isBatch = parsed.isBatch)
                            }
                            if (releaseGroup != null) {
                                MetaIconLabel(
                                    icon = Icons.Rounded.Groups,
                                    label = releaseGroup,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (resolution != null) {
                                MetaIconLabel(
                                    icon = Icons.Rounded.HighQuality,
                                    label = resolution,
                                )
                            }
                            if (codec != null) {
                                MetaIconLabel(
                                    icon = Icons.Rounded.Code,
                                    label = codec,
                                )
                            }
                            if (subtitleTag != null) {
                                MetaIconLabel(
                                    icon = Icons.Rounded.Subtitles,
                                    label = subtitleTag,
                                )
                            }
                        }
                    }
                }

                // Compact bottom bar: size + date on left, protected CTA on right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (item.sizeBytes > 0L) {
                            Text(
                                text = formatBytes(item.sizeBytes),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum",
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (publishedLabel != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.size(11.dp),
                                )
                                Text(
                                    text = publishedLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    ResultDownloadButton(
                        isEnqueuing = isEnqueuing,
                        isAdded = isAdded,
                        onClick = onActionClick,
                        compact = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetaIconLabel(
    icon: ImageVector,
    label: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
    fontWeight: FontWeight = FontWeight.Normal,
    onClick: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color.copy(alpha = 0.8f),
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = fontWeight),
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EpisodeBadge(
    label: String,
    isBatch: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(5.dp),
        color = if (isBatch) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = if (isBatch) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

/**
 * Default card for non-Mikan sources (YTS, Nyaa, ACG.RIP, Knaben, TorrentsCSV, APIBay, TPB10, etc.).
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun GenericSearchResultCard(
    item: MagnetResult,
    parsed: ParsedReleaseTitle?,
    media: MediaInfo?,
    isActiveMediaFilter: Boolean,
    isEnqueuing: Boolean,
    isAdded: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMediaChipClick: (() -> Unit)?,
    onActionClick: () -> Unit,
) {
    val showPosterSlot = media != null || item.isEligibleForMediaScraping()
    val parsedTags = remember(parsed) {
        if (parsed == null) {
            emptyList()
        } else {
            buildList {
                parsed.releaseGroup?.let(::add)
                addAll(parsed.compactTags)
            }.take(4)
        }
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (showPosterSlot) {
                PosterThumbnail(
                    coverUrl = media?.coverUrl,
                    contentDescription = media?.title,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .width(48.dp)
                        .height(68.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                if (media != null) {
                    MediaIdentityChip(
                        media = media,
                        isActive = isActiveMediaFilter,
                        onClick = onMediaChipClick,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (parsedTags.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        parsedTags.forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (item.sizeBytes > 0L) {
                            Text(
                                text = formatBytes(item.sizeBytes),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Text(
                            text = "${item.seeders} 做种",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = seederHealthColor(item.seeders),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = item.sourceName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    ResultDownloadButton(
                        isEnqueuing = isEnqueuing,
                        isAdded = isAdded,
                        onClick = onActionClick,
                    )
                }
            }
        }
    }
}

@Composable
fun MediaIdentityChip(
    media: MediaInfo,
    isActive: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = if (isActive) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        },
        contentColor = if (isActive) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        },
        modifier = modifier
            .clip(CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = buildString {
                    append(media.title)
                    media.year?.let { append(" · $it") }
                },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            media.rating?.let { r ->
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = String.format(Locale.US, "%.1f", r),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
fun ResultDownloadButton(
    isEnqueuing: Boolean,
    isAdded: Boolean,
    onClick: () -> Unit,
    compact: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = !isEnqueuing,
        shape = CircleShape,
        colors = if (isAdded) {
            ButtonDefaults.filledTonalButtonColors()
        } else {
            ButtonDefaults.buttonColors()
        },
        contentPadding = if (compact) {
            PaddingValues(horizontal = 12.dp, vertical = 0.dp)
        } else {
            PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        },
        modifier = Modifier.height(if (compact) 30.dp else 34.dp),
    ) {
        when {
            isEnqueuing -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("添加中", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
            isAdded -> {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("已添加", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
            else -> {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("下载", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
fun DetailStatPill(
    text: String,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun seederHealthColor(seeders: Int): Color = when {
    seeders >= 20 -> MaterialTheme.colorScheme.primary
    seeders > 0 -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
}

fun mediaSourceLabel(source: MediaSource): String = when (source) {
    MediaSource.BANGUMI -> "Bangumi"
    MediaSource.MIKAN -> "蜜柑"
    MediaSource.YTS -> "YTS"
}
