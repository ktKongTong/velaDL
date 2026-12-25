package com.mgp.app.ui.screens.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.MediaSource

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
    MediaSource.IMDB -> "IMDb"
    MediaSource.METATUBE -> "MetaTube"
    MediaSource.TMDB -> "TMDB"
}
