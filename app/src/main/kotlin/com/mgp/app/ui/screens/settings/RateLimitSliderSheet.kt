package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mgp.app.ui.components.AppBottomSheet
import com.mgp.app.ui.components.AppSheetAction
import com.mgp.app.ui.components.LocalPrismSurfaceLevel
import com.mgp.app.ui.components.PrismSpacing
import com.mgp.app.ui.components.prismSurfaceColor

data class RateLimitStep(val kbps: Int, val label: String)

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
    var selectedIndex by remember(currentKbps) { mutableIntStateOf(initialIndex) }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val currentLabel = steps[selectedIndex.coerceIn(0, steps.lastIndex)].label

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = title,
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "确定",
                onClick = {
                    onSelect(steps[selectedIndex.coerceIn(0, steps.lastIndex)].kbps)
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
                text = "限速档位",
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
                        text = "当前档位",
                        style = MaterialTheme.typography.bodyLarge,
                        color = onSurface,
                    )
                    Text(
                        text = currentLabel,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                    )
                }
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Slider(
                        value = selectedIndex.toFloat(),
                        onValueChange = { selectedIndex = it.toInt().coerceIn(0, steps.lastIndex) },
                        valueRange = 0f..(steps.lastIndex).toFloat(),
                        steps = (steps.size - 2).coerceAtLeast(0),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = steps.first().label,
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant,
                    )
                    Text(
                        text = steps.last().label,
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant,
                    )
                }
            }
        }
    }
}
