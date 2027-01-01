package dev.koft.veladl.ui.screens.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.koft.veladl.network.NetworkSnapshot
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalPrismSurfaceLevel
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.prismSurfaceColor
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class RateLimitStep(val kbps: Int, val label: String)

data class CellularLimitStep(val limitMb: Int, val label: String)

data class ConcurrentDownloadsStep(val count: Int, val label: String)

data class MaxConnectionsStep(val count: Int, val label: String)

/** Download rate-limit presets in ascending order; unlimited (0) is placed last on the far right of the slider. */
val DOWNLOAD_RATE_STEPS: List<RateLimitStep> = listOf(
    RateLimitStep(512, "512KB"),
    RateLimitStep(1024, "1MB"),
    RateLimitStep(2048, "2MB"),
    RateLimitStep(5120, "5MB"),
    RateLimitStep(10240, "10MB"),
    RateLimitStep(20480, "20MB"),
    RateLimitStep(51200, "50MB"),
    RateLimitStep(0, "无限制"),
)

/** Upload rate-limit presets in ascending order; unlimited (0) is placed last on the far right of the slider. */
val UPLOAD_RATE_STEPS: List<RateLimitStep> = listOf(
    RateLimitStep(256, "256KB"),
    RateLimitStep(512, "512KB"),
    RateLimitStep(1024, "1MB"),
    RateLimitStep(2048, "2MB"),
    RateLimitStep(4096, "4MB"),
    RateLimitStep(8192, "8MB"),
    RateLimitStep(0, "无限制"),
)

/** Cellular download size limit presets in ascending order; unlimited (0) is placed last on the far right. */
val CELLULAR_DOWNLOAD_LIMIT_STEPS: List<CellularLimitStep> = listOf(
    CellularLimitStep(1, "1MB"),
    CellularLimitStep(10, "10MB"),
    CellularLimitStep(100, "100MB"),
    CellularLimitStep(300, "300MB"),
    CellularLimitStep(1024, "1GB"),
    CellularLimitStep(0, "无限制"),
)

val MAX_CONCURRENT_DOWNLOAD_STEPS: List<ConcurrentDownloadsStep> = listOf(
    ConcurrentDownloadsStep(1, "1"),
    ConcurrentDownloadsStep(3, "3"),
    ConcurrentDownloadsStep(5, "5"),
    ConcurrentDownloadsStep(8, "8"),
    ConcurrentDownloadsStep(10, "10"),
    ConcurrentDownloadsStep(20, "20"),
)

val MAX_CONNECTIONS_STEPS: List<MaxConnectionsStep> = listOf(
    MaxConnectionsStep(100, "100"),
    MaxConnectionsStep(200, "200"),
    MaxConnectionsStep(300, "300"),
    MaxConnectionsStep(500, "500"),
    MaxConnectionsStep(800, "800"),
    MaxConnectionsStep(1200, "1200"),
    MaxConnectionsStep(2000, "2000"),
)

/**
 * Discrete rate-limit selector rendered as a slider over preset steps.
 * - Left end = slowest preset (512KB / 256KB), right end = unlimited.
 * - Dragging previews the label locally; committing to the engine happens on release (or on confirm).
 */
@Composable
internal fun RateLimitSliderSheet(
    title: String,
    currentKbps: Int,
    steps: List<RateLimitStep>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialIndex = steps.indexOfFirst { it.kbps == currentKbps }.let { if (it >= 0) it else steps.lastIndex }
    DiscreteLimitSliderSheet(
        title = title,
        sectionLabel = "限速档位",
        labels = steps.map { it.label },
        initialIndex = initialIndex,
        onConfirmIndex = { idx -> onSelect(steps[idx].kbps) },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun CellularDownloadLimitSheet(
    currentLimitMb: Int,
    networkSnapshot: NetworkSnapshot,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val steps = CELLULAR_DOWNLOAD_LIMIT_STEPS
    val initialIndex = steps.indexOfFirst { it.limitMb == currentLimitMb }.let { if (it >= 0) it else steps.lastIndex }
    DiscreteLimitSliderSheet(
        title = "移动网络下载限制",
        sectionLabel = "流量上限档位",
        labels = steps.map { it.label },
        initialIndex = initialIndex,
        onConfirmIndex = { idx -> onSelect(steps[idx].limitMb) },
        onDismiss = onDismiss,
        footerContent = {
            val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "当前网络：${networkSnapshot.displayLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "切换到移动网络时，剩余待下载量超过上限的任务将自动暂停，切回 Wi-Fi 后不会自动恢复。",
                style = MaterialTheme.typography.bodySmall,
                color = onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        },
    )
}

@Composable
internal fun MaxConcurrentDownloadsSheet(
    currentCount: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val steps = MAX_CONCURRENT_DOWNLOAD_STEPS
    val initialIndex = steps.indexOfFirst { it.count == currentCount }
        .takeIf { it >= 0 }
        ?: (steps.indices.minByOrNull { abs(steps[it].count - currentCount) } ?: 0)
    DiscreteLimitSliderSheet(
        title = "同时下载数",
        sectionLabel = "并发上限",
        valueLabel = "当前上限",
        labels = steps.map { it.label },
        initialIndex = initialIndex,
        onConfirmIndex = { idx -> onSelect(steps[idx].count) },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun MaxConnectionsSheet(
    currentConnections: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val steps = MAX_CONNECTIONS_STEPS
    val initialIndex = steps.indexOfFirst { it.count == currentConnections }
        .takeIf { it >= 0 }
        ?: (steps.indices.minByOrNull { abs(steps[it].count - currentConnections) } ?: 0)
    DiscreteLimitSliderSheet(
        title = "最大连接数",
        sectionLabel = "全局连接上限",
        valueLabel = "当前上限",
        labels = steps.map { it.label },
        initialIndex = initialIndex,
        onConfirmIndex = { idx -> onSelect(steps[idx].count) },
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscreteLimitSliderSheet(
    title: String,
    sectionLabel: String,
    labels: List<String>,
    initialIndex: Int,
    onConfirmIndex: (Int) -> Unit,
    onDismiss: () -> Unit,
    valueLabel: String = "当前档位",
    footerContent: (@Composable () -> Unit)? = null,
) {
    val safeLastIndex = labels.lastIndex.coerceAtLeast(0)
    val clampedInitial = initialIndex.coerceIn(0, safeLastIndex)
    var selectedIndex by remember(title, clampedInitial, labels) { mutableIntStateOf(clampedInitial) }
    val sliderState = remember(title, clampedInitial, safeLastIndex) {
        SliderState(
            clampedInitial.toFloat(),
            0,
            0f..safeLastIndex.toFloat(),
        )
    }
    val sliderAnim = remember(title, clampedInitial, labels) { Animatable(clampedInitial.toFloat()) }
    var animJob by remember { mutableStateOf<Job?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val springSpec = remember { spring<Float>(dampingRatio = 0.75f, stiffness = 460f) }

    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    fun springTo(target: Float) {
        animJob?.cancel()
        animJob = coroutineScope.launch {
            sliderAnim.snapTo(sliderState.value)
            sliderAnim.animateTo(target, springSpec) {
                sliderState.value = value
            }
        }
    }

    fun animateToStep(targetIndex: Int) {
        val clampedTarget = targetIndex.coerceIn(0, safeLastIndex)
        if (clampedTarget != selectedIndex) {
            selectedIndex = clampedTarget
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        springTo(clampedTarget.toFloat())
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = title,
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "确定",
                onClick = {
                    onConfirmIndex(selectedIndex.coerceIn(0, safeLastIndex))
                },
            ),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin),
        ) {
            Text(
                text = sectionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        prismSurfaceColor(LocalPrismSurfaceLevel.current.next),
                        RoundedCornerShape(24.dp),
                    )
                    .padding(bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = valueLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = onSurface,
                    )
                    AnimatedContent(
                        targetState = selectedIndex.coerceIn(0, safeLastIndex),
                        transitionSpec = {
                            val direction = if (targetState > initialState) 1 else -1
                            (slideInVertically(tween(180)) { it / 2 * direction } + fadeIn(tween(160)))
                                .togetherWith(
                                    slideOutVertically(tween(150)) { -it / 2 * direction } + fadeOut(tween(120)),
                                )
                                .using(SizeTransform(clip = false))
                        },
                        label = "slider_step_label",
                    ) { idx ->
                        Text(
                            text = labels.getOrElse(idx.coerceIn(0, safeLastIndex)) { "" },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Slider(
                        state = sliderState,
                        onValueChange = { raw ->
                            val clamped = raw.coerceIn(0f, safeLastIndex.toFloat())
                            val nextIndex = clamped.roundToInt().coerceIn(0, safeLastIndex)
                            if (nextIndex != selectedIndex) {
                                selectedIndex = nextIndex
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            if (!isDragging && abs(clamped - sliderState.value) > 0.35f) {
                                springTo(nextIndex.toFloat())
                            } else {
                                isDragging = true
                                animJob?.cancel()
                                sliderState.value = clamped
                            }
                        },
                        onValueChangeFinished = {
                            isDragging = false
                            springTo(selectedIndex.toFloat())
                        },
                        track = { state ->
                            val activeDotColor = onPrimary.copy(alpha = 0.55f)
                            val inactiveDotColor = onSurfaceVariant.copy(alpha = 0.35f)
                            val currentValue = state.value
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                SliderDefaults.Track(
                                    sliderState = state,
                                    drawStopIndicator = null,
                                )
                                if (safeLastIndex > 1) {
                                    Canvas(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(16.dp),
                                    ) {
                                        val dotRadiusPx = 2.dp.toPx()
                                        val trackInsetPx = dotRadiusPx + 6.dp.toPx()
                                        val usableWidth = (size.width - trackInsetPx * 2f).coerceAtLeast(0f)
                                        val centerY = size.height / 2f
                                        for (step in 1 until safeLastIndex) {
                                            val fraction = step.toFloat() / safeLastIndex.toFloat()
                                            val x = trackInsetPx + usableWidth * fraction
                                            drawCircle(
                                                color = if (step.toFloat() <= currentValue) {
                                                    activeDotColor
                                                } else {
                                                    inactiveDotColor
                                                },
                                                radius = dotRadiusPx,
                                                center = Offset(x, centerY),
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = labels.first(),
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { animateToStep(0) },
                    )
                    Text(
                        text = labels.last(),
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { animateToStep(safeLastIndex) },
                    )
                }
            }
            footerContent?.invoke()
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
