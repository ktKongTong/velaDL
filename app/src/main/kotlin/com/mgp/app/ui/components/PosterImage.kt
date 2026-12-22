package com.mgp.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.compose.koinInject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Lightweight, dependency-free async poster image loader backed by the app's shared [OkHttpClient].
 *
 * Features:
 * - Bounded in-memory [LruCache] (~12 MB).
 * - Disk cache under `cacheDir/media_posters` capped to ~24 MB.
 * - Singleflight request coalescing per URL so duplicate posters download only once.
 * - Subsampled decoding to keep thumbnail memory minimal.
 */
object PosterImageCache {
    private const val MAX_MEMORY_BYTES = 12 * 1024 * 1024
    private const val MAX_DISK_BYTES = 24L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    private const val TARGET_PX = 280
    private const val CACHE_DIR_NAME = "media_posters"
    private const val USER_AGENT = "mgp/0.1 (Android; https://github.com/mgp-app/mgp)"

    private val memoryCache = object : LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val inFlightMutex = Mutex()
    private val inFlight = HashMap<String, CompletableDeferred<Bitmap?>>()

    fun peekMemory(url: String): Bitmap? = memoryCache.get(url)

    suspend fun load(
        context: Context,
        client: OkHttpClient,
        url: String,
    ): Bitmap? {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://", ignoreCase = true) &&
            !cleanUrl.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }

        memoryCache.get(cleanUrl)?.let { return it }

        repeat(3) {
            val (deferred, isOwner) = inFlightMutex.withLock {
                memoryCache.get(cleanUrl)?.let { return it }
                val existing = inFlight[cleanUrl]
                if (existing != null && existing.isActive) {
                    existing to false
                } else {
                    val created = CompletableDeferred<Bitmap?>()
                    inFlight[cleanUrl] = created
                    created to true
                }
            }

            if (!isOwner) {
                try {
                    return deferred.await()
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    if (!currentCoroutineContext().isActive) throw ce
                    // Owner card scrolled away and was cancelled; retry so this visible card loads it.
                    return@repeat
                }
            }

            return try {
                val bitmap = withContext(Dispatchers.IO) {
                    val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
                    val cacheFile = File(dir, "${sha256Key(cleanUrl)}.img")

                    if (cacheFile.exists() && cacheFile.length() > 0L) {
                        decodeSampled(cacheFile)?.let {
                            cacheFile.setLastModified(System.currentTimeMillis())
                            return@withContext it
                        }
                        cacheFile.delete()
                    }

                    val bytes = downloadBytes(client, cleanUrl) ?: return@withContext null
                    if (!dir.exists()) dir.mkdirs()
                    try {
                        val tmp = File(dir, "${cacheFile.name}.tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(cacheFile)) {
                            tmp.copyTo(cacheFile, overwrite = true)
                            tmp.delete()
                        }
                        trimDiskCacheIfNeeded(dir)
                    } catch (_: Throwable) {
                        // Best-effort disk cache write; keep decoded bitmap in memory.
                    }
                    decodeSampled(bytes)
                }
                if (bitmap != null) {
                    memoryCache.put(cleanUrl, bitmap)
                } else {
                    Log.w("MediaScrape", "poster decoded null for $cleanUrl")
                }
                deferred.complete(bitmap)
                bitmap
            } catch (ce: kotlinx.coroutines.CancellationException) {
                deferred.cancel(ce)
                throw ce
            } catch (t: Throwable) {
                Log.w("MediaScrape", "poster load failed for $cleanUrl: ${t::class.simpleName}: ${t.message}")
                deferred.complete(null)
                null
            } finally {
                withContext(NonCancellable) {
                    inFlightMutex.withLock {
                        if (inFlight[cleanUrl] === deferred) {
                            inFlight.remove(cleanUrl)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun downloadBytes(client: OkHttpClient, url: String): ByteArray? {
        val posterClient = client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            posterClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w("MediaScrape", "poster HTTP ${response.code} for $url")
                    return@use null
                }
                val contentLength = response.body.contentLength()
                if (contentLength > MAX_IMAGE_BYTES) {
                    Log.w("MediaScrape", "poster too large ($contentLength bytes) for $url")
                    return@use null
                }
                val bytes = response.body.bytes()
                if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) null else bytes
            }
        } catch (t: Throwable) {
            Log.w("MediaScrape", "poster download error for $url: ${t::class.simpleName}: ${t.message}")
            null
        }
    }

    private fun decodeSampled(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_PX)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()

    private fun decodeSampled(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_PX)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    private fun computeInSampleSize(width: Int, height: Int, targetPx: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while ((width / sample) > targetPx * 2 && (height / sample) > targetPx * 2) {
            sample *= 2
        }
        return sample
    }

    private fun trimDiskCacheIfNeeded(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        files.sortedBy { it.lastModified() }.forEach { f ->
            if (total <= MAX_DISK_BYTES * 3 / 4) return
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    private fun sha256Key(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}

@Composable
fun PosterThumbnail(
    coverUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    showPlaceholder: Boolean = true,
    okHttpClient: OkHttpClient = koinInject(),
) {
    val context = LocalContext.current
    var bitmap by remember(coverUrl) {
        mutableStateOf(coverUrl?.let(PosterImageCache::peekMemory))
    }

    LaunchedEffect(coverUrl) {
        if (coverUrl.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        PosterImageCache.peekMemory(coverUrl)?.let {
            bitmap = it
            return@LaunchedEffect
        }
        bitmap = PosterImageCache.load(context, okHttpClient, coverUrl)
    }

    val imageAlpha by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "posterFade",
    )

    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (showPlaceholder) {
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (showPlaceholder) {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp),
            )
        }
        bitmap?.let { loaded ->
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(imageAlpha),
            )
        }
    }
}
