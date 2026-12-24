package com.mgp.app.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.mgp.app.data.plugin.LoadedPlugin
import com.mgp.app.domain.plugin.PluginManifest
import com.mgp.app.ui.screens.search.pluginIconVector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private object PluginIconMemoryCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun get(key: String): ImageBitmap? = cache[key]

    fun put(key: String, bitmap: ImageBitmap) {
        if (cache.size > 64) cache.clear()
        cache[key] = bitmap
    }
}

/**
 * Renders a search-source / plugin icon: prefers the plugin's bundled icon image file
 * ([LoadedPlugin.iconFile]), and falls back to the Material icon named by `manifest.icon`.
 */
@Composable
fun PluginSourceIcon(
    plugin: LoadedPlugin?,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color? = null,
    contentDescription: String? = null,
) {
    val file = plugin?.iconFile?.takeIf { it.exists() }
    val iconKey = plugin?.manifest?.icon.orEmpty()
    val fallbackVector = remember(iconKey) {
        val cleaned = iconKey.trim()
        pluginIconVector(if (cleaned.contains(".") || cleaned.contains("/")) "rss" else cleaned)
    }
    val tintColor = tint ?: MaterialTheme.colorScheme.onSurface

    if (file != null) {
        val cacheKey = "${file.absolutePath}@${file.lastModified()}"
        val bitmap by produceState<ImageBitmap?>(initialValue = PluginIconMemoryCache.get(cacheKey), key1 = cacheKey) {
            PluginIconMemoryCache.get(cacheKey)?.let {
                value = it
                return@produceState
            }
            value = withContext(Dispatchers.IO) {
                runCatching {
                    BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
                }.getOrNull()
            }?.also { PluginIconMemoryCache.put(cacheKey, it) }
        }
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription ?: plugin.manifest.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(24.dp)
                    .then(modifier)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)),
            )
            return
        }
    }

    Icon(
        imageVector = fallbackVector,
        contentDescription = contentDescription ?: plugin?.manifest?.name,
        tint = tintColor,
        modifier = modifier,
    )
}

/** Overload taking a bare manifest (e.g. for fallback Material icon display). */
@Composable
fun PluginSourceIcon(
    manifest: PluginManifest?,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color? = null,
    contentDescription: String? = null,
) {
    val iconKey = manifest?.icon.orEmpty()
    val vector = remember(iconKey) {
        val cleaned = iconKey.trim()
        pluginIconVector(if (cleaned.contains(".") || cleaned.contains("/")) "rss" else cleaned)
    }
    Icon(
        imageVector = vector,
        contentDescription = contentDescription ?: manifest?.name,
        tint = tint ?: MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    )
}
