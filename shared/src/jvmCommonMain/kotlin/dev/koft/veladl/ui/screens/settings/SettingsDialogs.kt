package dev.koft.veladl.ui.screens.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.koft.veladl.ui.platform.platformDecodePixelsForQuantize
import dev.koft.veladl.ui.platform.platformPresetBackgroundPainter
import dev.koft.veladl.ui.platform.platformReadPresetBackgroundBytes
import dev.koft.veladl.ui.theme.pickSeedColorFromPixels
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.theme.ThemePresetStore
import dev.koft.veladl.ui.theme.VelaPresetBackground
import dev.koft.veladl.ui.theme.VelaThemePreset
import dev.koft.veladl.ui.theme.resolvePresetPrimaryForSwatch

private enum class BackgroundSourceTab {
    PRESET,
    CUSTOM,
    DESKTOP,
}

@Composable
internal fun CustomBackgroundDialog(
    hasBackground: Boolean,
    followDesktop: Boolean,
    selectedPresetId: String?,
    dim: Float,
    onPickImage: () -> Unit,
    onSelectPreset: (VelaPresetBackground) -> Unit,
    onFollowDesktopChange: (Boolean) -> Unit,
    onDimChange: (Float) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.background
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val previewBitmap by ThemePresetStore.wallpaperBitmap.collectAsStateWithLifecycle()
    val selectedPreset = if (followDesktop) null else VelaPresetBackground.fromId(selectedPresetId)
    val dimEnabled = hasBackground || followDesktop

    var selectedTab by remember {
        mutableStateOf(
            when {
                followDesktop -> BackgroundSourceTab.DESKTOP
                selectedPreset != null -> BackgroundSourceTab.PRESET
                else -> BackgroundSourceTab.CUSTOM
            },
        )
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = "背景",
        actions = if (dimEnabled) {
            listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Restore,
                    description = "恢复默认",
                    onClick = onClear,
                ),
            )
        } else {
            emptyList()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Source selector: three equal segmented tabs (预设 / 自定义 / 跟随桌面)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceOption(
                    icon = Icons.Rounded.AutoAwesome,
                    label = "预设",
                    selected = selectedTab == BackgroundSourceTab.PRESET,
                    onClick = {
                        selectedTab = BackgroundSourceTab.PRESET
                        if (followDesktop) onFollowDesktopChange(false)
                    },
                    modifier = Modifier.weight(1f),
                )
                SourceOption(
                    icon = Icons.Rounded.Image,
                    label = "自定义",
                    selected = selectedTab == BackgroundSourceTab.CUSTOM,
                    onClick = {
                        selectedTab = BackgroundSourceTab.CUSTOM
                        if (followDesktop) onFollowDesktopChange(false)
                    },
                    modifier = Modifier.weight(1f),
                )
                SourceOption(
                    icon = Icons.Rounded.Home,
                    label = "跟随桌面",
                    selected = selectedTab == BackgroundSourceTab.DESKTOP,
                    onClick = {
                        selectedTab = BackgroundSourceTab.DESKTOP
                        onFollowDesktopChange(true)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // Fixed-height middle area so switching between 预设 / 自定义 / 跟随桌面 never jumps sheet height.
            val contentShape = RoundedCornerShape(22.dp)
            val contentHeight = 280.dp
            if (selectedTab == BackgroundSourceTab.PRESET) {
                PresetPortraitGrid(
                    selectedPreset = selectedPreset,
                    onSelectPreset = onSelectPreset,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(contentHeight)
                        .clip(contentShape)
                        .background(cardColor),
                )
            } else {
                val isCustomTab = selectedTab == BackgroundSourceTab.CUSTOM
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(contentHeight)
                        .clip(contentShape)
                        .background(cardColor)
                        .then(
                            if (isCustomTab) {
                                Modifier.clickable(onClick = onPickImage)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(backgroundColor.copy(alpha = dim)),
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wallpaper,
                                contentDescription = null,
                                tint = onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }

                    if (isCustomTab) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(CircleShape)
                                .background(backgroundColor.copy(alpha = 0.88f))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "更换图片",
                                style = MaterialTheme.typography.labelLarge,
                                color = onSurface,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp)
                            .clip(CircleShape)
                            .background(backgroundColor.copy(alpha = 0.82f))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (isCustomTab) Icons.Rounded.Image else Icons.Rounded.Home,
                            contentDescription = null,
                            tint = onSurface,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = when {
                                !isCustomTab -> "当前桌面壁纸"
                                selectedPreset != null -> selectedPreset.label
                                hasBackground -> "自定义"
                                else -> "默认纯色背景"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Dim slider card is ALWAYS visible across all 3 tabs; disabled when no background image is active.
            val labelColor = if (dimEnabled) onSurface else onSurface.copy(alpha = 0.38f)
            val secondaryLabelColor = if (dimEnabled) onSurfaceVariant else onSurfaceVariant.copy(alpha = 0.38f)
            val valueColor = if (dimEnabled) primary else primary.copy(alpha = 0.38f)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardColor)
                    .padding(bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "遮罩",
                        style = MaterialTheme.typography.bodyLarge,
                        color = labelColor,
                    )
                    Text(
                        text = "${(dim * 100).toInt()}%",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = valueColor,
                    )
                }
                Slider(
                    value = dim,
                    onValueChange = onDimChange,
                    enabled = dimEnabled,
                    valueRange = 0.25f..0.92f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "更通透",
                        style = MaterialTheme.typography.labelSmall,
                        color = secondaryLabelColor,
                    )
                    Text(
                        text = "更柔和",
                        style = MaterialTheme.typography.labelSmall,
                        color = secondaryLabelColor,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

private enum class ThemeColorTab {
    PRESET,
    CUSTOM,
    FOLLOW_BACKGROUND,
}

private val CLASSIC_THEME_PRESETS = listOf(
    VelaThemePreset.DYNAMIC,
    VelaThemePreset.OCEAN,
    VelaThemePreset.INDIGO,
    VelaThemePreset.FOREST,
    VelaThemePreset.CORAL,
    VelaThemePreset.VIOLET,
)

@Composable
internal fun ThemeColorSheet(
    selectedPreset: VelaThemePreset,
    selectedPresetBgId: String?,
    customSeedColor: Color?,
    dynamicColorEnabled: Boolean,
    darkTheme: Boolean,
    hasBackground: Boolean,
    bgDim: Float,
    onSelectPresetTheme: (VelaPresetBackground) -> Unit,
    onSelectClassicPreset: (VelaThemePreset) -> Unit,
    onSelectCustomSeed: (Color) -> Unit,
    onSelectFollowBackground: () -> Unit,
    onDismiss: () -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.background
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val previewBitmap by ThemePresetStore.wallpaperBitmap.collectAsStateWithLifecycle()
    val bgSeedColor by ThemePresetStore.backgroundSeedColor.collectAsStateWithLifecycle()

    val selectedPresetBg = if (selectedPreset == VelaThemePreset.CUSTOM) {
        VelaPresetBackground.fromId(selectedPresetBgId)
    } else {
        null
    }

    var selectedTab by remember {
        mutableStateOf(
            when {
                selectedPreset == VelaThemePreset.BACKGROUND -> ThemeColorTab.FOLLOW_BACKGROUND
                selectedPresetBg != null -> ThemeColorTab.PRESET
                else -> ThemeColorTab.CUSTOM
            },
        )
    }

    var hueSlider by remember {
        val initialSeed = customSeedColor ?: primary
        val h = com.materialkolor.hct.Hct.fromInt(initialSeed.toArgb()).hue.toFloat()
        mutableStateOf(h.coerceIn(0f, 360f))
    }

    val contentHeight = 280.dp
    val contentShape = RoundedCornerShape(22.dp)

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = "主题配色",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceOption(
                    icon = Icons.Rounded.AutoAwesome,
                    label = "预设",
                    selected = selectedTab == ThemeColorTab.PRESET,
                    onClick = { selectedTab = ThemeColorTab.PRESET },
                    modifier = Modifier.weight(1f),
                )
                SourceOption(
                    icon = Icons.Rounded.Palette,
                    label = "自定义",
                    selected = selectedTab == ThemeColorTab.CUSTOM,
                    onClick = { selectedTab = ThemeColorTab.CUSTOM },
                    modifier = Modifier.weight(1f),
                )
                SourceOption(
                    icon = Icons.Rounded.Wallpaper,
                    label = "跟随背景",
                    selected = selectedTab == ThemeColorTab.FOLLOW_BACKGROUND,
                    onClick = {
                        selectedTab = ThemeColorTab.FOLLOW_BACKGROUND
                        if (hasBackground) onSelectFollowBackground()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            when (selectedTab) {
                ThemeColorTab.PRESET -> {
                    PresetPortraitGrid(
                        selectedPreset = selectedPresetBg,
                        onSelectPreset = onSelectPresetTheme,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(contentHeight)
                            .clip(contentShape)
                            .background(cardColor),
                    )
                }

                ThemeColorTab.CUSTOM -> {
                    val hueLut = remember {
                        Array(361) { i ->
                            Color(com.materialkolor.hct.Hct.from(i.toDouble(), 56.0, 52.0).toInt())
                        }
                    }
                    val huePreviewColor = hueLut[hueSlider.toInt().coerceIn(0, 360)]
                    var hueChangeSeq by remember { mutableStateOf(0) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(contentHeight)
                            .clip(contentShape)
                            .background(cardColor)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CLASSIC_THEME_PRESETS.chunked(3).forEach { rowPresets ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    rowPresets.forEach { preset ->
                                        val isSelected = selectedPreset == preset
                                        val swatch = resolvePresetPrimaryForSwatch(
                                            preset, dynamicColorEnabled, darkTheme, bgSeedColor, customSeedColor,
                                        )
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(44.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(
                                                    if (isSelected) primary.copy(alpha = 0.12f)
                                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                                )
                                                .border(
                                                    width = if (isSelected) 1.5.dp else 1.dp,
                                                    color = if (isSelected) primary
                                                    else Color.Transparent,
                                                    shape = RoundedCornerShape(14.dp),
                                                )
                                                .clickable {
                                                    onSelectClassicPreset(preset)
                                                    hueSlider = com.materialkolor.hct.Hct
                                                        .fromInt(swatch.toArgb())
                                                        .hue
                                                        .toFloat()
                                                        .coerceIn(0f, 360f)
                                                    hueChangeSeq += 1
                                                }
                                                .padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clip(CircleShape)
                                                    .background(swatch)
                                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimary,
                                                        modifier = Modifier.size(11.dp),
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = preset.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isSelected) primary else onSurface,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val hctStops = remember(hueLut) {
                            List(13) { i -> hueLut[i * 30] }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "色相",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onSurface,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "${hueSlider.toInt()}°",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = onSurfaceVariant,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(huePreviewColor)
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                                    )
                                }
                            }
                            HctHueSlider(
                                hue = hueSlider,
                                externalChangeKey = hueChangeSeq,
                                previewColor = huePreviewColor,
                                gradientStops = hctStops,
                                onHueChange = { hue -> hueSlider = hue },
                                onHueChangeFinished = {
                                    val seed = hueLut[hueSlider.toInt().coerceIn(0, 360)]
                                    onSelectCustomSeed(seed)
                                },
                            )
                        }
                    }
                }

                ThemeColorTab.FOLLOW_BACKGROUND -> {
                    val isApplied = selectedPreset == VelaThemePreset.BACKGROUND && hasBackground
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(contentHeight)
                            .clip(contentShape)
                            .background(cardColor)
                            .then(
                                if (hasBackground) Modifier.clickable(onClick = onSelectFollowBackground)
                                else Modifier,
                            ),
                    ) {
                        val bmp = previewBitmap
                        if (hasBackground && bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(backgroundColor.copy(alpha = bgDim)),
                            )
                        } else {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Wallpaper,
                                    contentDescription = null,
                                    tint = onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(40.dp),
                                )
                                Text(
                                    text = "需先设置背景",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onSurfaceVariant,
                                )
                            }
                        }

                        if (hasBackground) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(12.dp)
                                    .clip(CircleShape)
                                    .background(backgroundColor.copy(alpha = 0.85f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(bgSeedColor ?: primary),
                                )
                                Text(
                                    text = if (isApplied) "已跟随背景配色" else "点击应用背景配色",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HctHueSlider(
    hue: Float,
    externalChangeKey: Int,
    previewColor: Color,
    gradientStops: List<Color>,
    onHueChange: (Float) -> Unit,
    onHueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sliderState = remember { SliderState(value = (hue / 360f).coerceIn(0f, 1f)) }
    val interactionSource = remember { MutableInteractionSource() }
    val isDragged by interactionSource.collectIsDraggedAsState()
    val snapAnim = remember { Animatable((hue / 360f).coerceIn(0f, 1f)) }
    val animScope = rememberCoroutineScope()
    var animJob by remember { mutableStateOf<Job?>(null) }
    var tapAnimating by remember { mutableStateOf(false) }

    fun animateToFraction(target: Float, commitOnEnd: Boolean) {
        animJob?.cancel()
        val start = sliderState.value
        val clamped = target.coerceIn(0f, 1f)
        tapAnimating = true
        animJob = animScope.launch {
            try {
                snapAnim.snapTo(start)
                snapAnim.animateTo(
                    targetValue = clamped,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                ) {
                    sliderState.value = value
                    onHueChange((value * 360f).coerceIn(0f, 360f))
                }
                sliderState.value = clamped
                onHueChange((clamped * 360f).coerceIn(0f, 360f))
                if (commitOnEnd) {
                    onHueChangeFinished()
                }
            } finally {
                tapAnimating = false
            }
        }
    }

    // Smooth spring glide when changed externally (e.g. tapping a classic preset chip).
    androidx.compose.runtime.LaunchedEffect(externalChangeKey) {
        if (externalChangeKey == 0) return@LaunchedEffect
        animateToFraction((hue / 360f).coerceIn(0f, 1f), commitOnEnd = false)
    }

    val sliderColors = SliderDefaults.colors(
        thumbColor = previewColor,
        activeTrackColor = previewColor,
    )
    val outlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Slider(
        state = sliderState,
        onValueChange = { next ->
            val clamped = next.coerceIn(0f, 1f)
            val delta = kotlin.math.abs(clamped - sliderState.value)
            if (!isDragged && delta > 0.03f) {
                // Tap jump on the track: spring-glide thumb to target, then commit once settled.
                animateToFraction(clamped, commitOnEnd = true)
            } else {
                // Continuous drag: cancel any running glide and stay 100% finger-locked.
                animJob?.cancel()
                tapAnimating = false
                sliderState.value = clamped
                onHueChange((clamped * 360f).coerceIn(0f, 360f))
            }
        },
        onValueChangeFinished = {
            if (!tapAnimating) {
                onHueChangeFinished()
            }
        },
        interactionSource = interactionSource,
        colors = sliderColors,
        modifier = modifier.fillMaxWidth(),
        thumb = {
            SliderDefaults.Thumb(
                interactionSource = interactionSource,
                colors = sliderColors,
            )
        },
        track = { state ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .drawWithCache {
                        val trackH = size.height
                        val outerR = CornerRadius(trackH / 2f, trackH / 2f)
                        val innerR = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        val gapHalf = 6.dp.toPx()
                        val minSeg = 2.dp.toPx()
                        val strokeStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.5.dp.toPx())
                        val fullBrush = Brush.horizontalGradient(
                            colors = gradientStops,
                            startX = 0f,
                            endX = size.width,
                        )
                        val leftPath = Path()
                        val rightPath = Path()

                        onDrawBehind {
                            val fraction = state.value.coerceIn(0f, 1f)
                            val thumbX = size.width * fraction

                            val leftRight = (thumbX - gapHalf).coerceIn(0f, size.width)
                            if (leftRight > minSeg) {
                                leftPath.reset()
                                leftPath.addRoundRect(
                                    RoundRect(
                                        left = 0f,
                                        top = 0f,
                                        right = leftRight,
                                        bottom = trackH,
                                        topLeftCornerRadius = outerR,
                                        bottomLeftCornerRadius = outerR,
                                        topRightCornerRadius = innerR,
                                        bottomRightCornerRadius = innerR,
                                    ),
                                )
                                clipPath(leftPath) {
                                    drawRect(brush = fullBrush, topLeft = Offset.Zero, size = Size(size.width, trackH))
                                }
                                drawPath(path = leftPath, color = outlineColor, style = strokeStyle)
                            }

                            val rightLeft = (thumbX + gapHalf).coerceIn(0f, size.width)
                            if (size.width - rightLeft > minSeg) {
                                rightPath.reset()
                                rightPath.addRoundRect(
                                    RoundRect(
                                        left = rightLeft,
                                        top = 0f,
                                        right = size.width,
                                        bottom = trackH,
                                        topLeftCornerRadius = innerR,
                                        bottomLeftCornerRadius = innerR,
                                        topRightCornerRadius = outerR,
                                        bottomRightCornerRadius = outerR,
                                    ),
                                )
                                clipPath(rightPath) {
                                    drawRect(brush = fullBrush, topLeft = Offset.Zero, size = Size(size.width, trackH))
                                }
                                drawPath(path = rightPath, color = outlineColor, style = strokeStyle)
                            }
                        }
                    },
            )
        },
    )
}

@Composable
private fun PresetPortraitGrid(
    selectedPreset: VelaPresetBackground?,
    onSelectPreset: (VelaPresetBackground) -> Unit,
    modifier: Modifier = Modifier,
) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val rows = VelaPresetBackground.entries.chunked(3)
    Column(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        rows.forEach { rowPresets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                rowPresets.forEach { preset ->
                    val isSelected = selectedPreset == preset
                    val tileShape = RoundedCornerShape(12.dp)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectPreset(preset) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .height(102.dp)
                                .aspectRatio(9f / 14f)
                                .clip(tileShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) {
                                        primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    },
                                    shape = tileShape,
                                ),
                        ) {
                            val swatchColor by produceState<Color?>(initialValue = null, preset) {
                                value = withContext(Dispatchers.IO) {
                                    val bytes = platformReadPresetBackgroundBytes(preset.id) ?: return@withContext null
                                    val pixels = platformDecodePixelsForQuantize(bytes, 128) ?: return@withContext null
                                    pickSeedColorFromPixels(pixels)
                                }
                            }
                            platformPresetBackgroundPainter(preset.id)?.let { painter ->
                                Image(
                                    painter = painter,
                                    contentDescription = preset.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            swatchColor?.let { color ->
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                        .border(1.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                                )
                            }
                        }
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = if (isSelected) primary else onSurfaceVariant,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceOption(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val bg = if (selected) primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLowest
    val borderColor = if (selected) primary else Color.Transparent
    val contentColor = if (selected) primary else onSurfaceVariant

    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) primary else onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
