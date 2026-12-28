package dev.koft.veladl.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.koft.veladl.data.plugin.LoadedPlugin
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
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

/**
 * Renders a plugin icon in catalog/repository lists: prefers the already-installed local icon file
 * (instant, zero flicker), falls back to downloading [iconUrl] via [PosterImageCache], and shows a
 * crisp monogram badge while loading or if no image is available.
 */
@Composable
fun RemotePluginIcon(
    name: String,
    iconUrl: String,
    localPlugin: LoadedPlugin?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(11.dp),
    httpClient: HttpClient = koinInject(),
) {
    val context = LocalContext.current
    val localFile = localPlugin?.iconFile?.takeIf { it.exists() }
    val localCacheKey = localFile?.let { "${it.absolutePath}@${it.lastModified()}" }

    val localBitmap by produceState<ImageBitmap?>(
        initialValue = localCacheKey?.let { PluginIconMemoryCache.get(it) },
        key1 = localCacheKey,
    ) {
        val f = localFile ?: run {
            value = null
            return@produceState
        }
        val key = localCacheKey ?: return@produceState
        PluginIconMemoryCache.get(key)?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
        }?.also { PluginIconMemoryCache.put(key, it) }
    }

    val cleanUrl = iconUrl.trim()
    val shouldLoadRemote = localBitmap == null &&
        (cleanUrl.startsWith("https://", ignoreCase = true) ||
            cleanUrl.startsWith("http://", ignoreCase = true))

    var remoteBitmap by remember(cleanUrl, shouldLoadRemote) {
        mutableStateOf(
            if (shouldLoadRemote) PosterImageCache.peekMemory(cleanUrl, maxTargetPx = 128)?.asImageBitmap()
            else null,
        )
    }

    LaunchedEffect(cleanUrl, shouldLoadRemote) {
        if (!shouldLoadRemote) {
            remoteBitmap = null
            return@LaunchedEffect
        }
        PosterImageCache.peekMemory(cleanUrl, maxTargetPx = 128)?.let {
            remoteBitmap = it.asImageBitmap()
            return@LaunchedEffect
        }
        remoteBitmap = PosterImageCache.load(
            context = context,
            client = httpClient,
            url = cleanUrl,
            maxTargetPx = 128,
        )?.asImageBitmap()
    }

    val resolved = localBitmap ?: remoteBitmap
    val monogram = remember(name) { name.trim().take(1).uppercase().ifEmpty { "?" } }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (resolved != null) {
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (resolved != null) {
            Image(
                bitmap = resolved,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = monogram,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
            )
        }
    }
}
