package com.mgp.app.ui.screens.search

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.MediaSource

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
    MediaSource.IMDB -> "IMDb"
    MediaSource.METATUBE -> "MetaTube"
    MediaSource.TMDB -> "TMDB"
    MediaSource.PLUGIN -> "插件"
}
