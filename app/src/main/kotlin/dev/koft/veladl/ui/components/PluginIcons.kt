package dev.koft.veladl.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Anchor
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Code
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
import androidx.compose.ui.graphics.vector.ImageVector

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
