package dev.koft.veladl.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import dev.koft.veladl.data.plugin.ImageRequestPolicy
import dev.koft.veladl.data.remote.ResponseTooLargeException
import dev.koft.veladl.data.remote.readBytesBounded
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.url
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.io.File
import java.security.MessageDigest

/**
 * Lightweight, dependency-free async poster image loader backed by the app's shared [HttpClient].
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
    const val DEFAULT_TARGET_PX = 280
    private const val CACHE_DIR_NAME = "media_posters"
    private const val USER_AGENT = "velaDL/0.1 (Android)"
    private const val POSTER_CONNECT_TIMEOUT_MS = 6_000L
    private const val POSTER_SOCKET_TIMEOUT_MS = 8_000L
    private const val POSTER_REQUEST_TIMEOUT_MS = 10_000L

    private val memoryCache = object : LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val inFlightMutex = Mutex()
    private val inFlight = HashMap<String, CompletableDeferred<Bitmap?>>()
    private val downloadInFlight = HashMap<String, CompletableDeferred<File?>>()

    private fun memoryKey(url: String, maxTargetPx: Int): String =
        if (maxTargetPx == DEFAULT_TARGET_PX) url else "$url@$maxTargetPx"

    fun peekMemory(url: String, maxTargetPx: Int = DEFAULT_TARGET_PX): Bitmap? =
        memoryCache.get(memoryKey(url.trim(), maxTargetPx))

    suspend fun load(
        context: Context,
        client: HttpClient,
        url: String,
        maxTargetPx: Int = DEFAULT_TARGET_PX,
        imagePolicy: ImageRequestPolicy = ImageRequestPolicy.EMPTY,
    ): Bitmap? {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://", ignoreCase = true) &&
            !cleanUrl.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }

        val memKey = memoryKey(cleanUrl, maxTargetPx)
        memoryCache.get(memKey)?.let { return it }

        repeat(3) {
            val (deferred, isOwner) = inFlightMutex.withLock {
                memoryCache.get(memKey)?.let { return it }
                val existing = inFlight[memKey]
                if (existing != null && existing.isActive) {
                    existing to false
                } else {
                    val created = CompletableDeferred<Bitmap?>()
                    inFlight[memKey] = created
                    created to true
                }
            }

            if (!isOwner) {
                try {
                    return deferred.await()
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    if (!currentCoroutineContext().isActive) throw ce
                    return@repeat
                }
            }

            return try {
                val bitmap = withContext(Dispatchers.IO) {
                    val cacheFile = fetchOrGetCachedFile(context, client, cleanUrl, imagePolicy)
                        ?: return@withContext null
                    decodeSampled(cacheFile, maxTargetPx)?.also {
                        cacheFile.setLastModified(System.currentTimeMillis())
                    } ?: run {
                        cacheFile.delete()
                        null
                    }
                }
                if (bitmap != null) {
                    memoryCache.put(memKey, bitmap)
                }
                deferred.complete(bitmap)
                bitmap
            } catch (ce: kotlinx.coroutines.CancellationException) {
                deferred.cancel(ce)
                throw ce
            } catch (t: Throwable) {
                deferred.complete(null)
                null
            } finally {
                withContext(NonCancellable) {
                    inFlightMutex.withLock {
                        if (inFlight[memKey] === deferred) {
                            inFlight.remove(memKey)
                        }
                    }
                }
            }
        }
        return null
    }

    private suspend fun fetchOrGetCachedFile(
        context: Context,
        client: HttpClient,
        cleanUrl: String,
        imagePolicy: ImageRequestPolicy,
    ): File? {
        val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        val cacheFile = File(dir, "${sha256Key(cleanUrl)}.img")
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            return cacheFile
        }

        val (deferred, isOwner) = inFlightMutex.withLock {
            if (cacheFile.exists() && cacheFile.length() > 0L) {
                return cacheFile
            }
            val existing = downloadInFlight[cleanUrl]
            if (existing != null && existing.isActive) {
                existing to false
            } else {
                val created = CompletableDeferred<File?>()
                downloadInFlight[cleanUrl] = created
                created to true
            }
        }
        if (!isOwner) {
            return deferred.await()
        }

        return try {
            val bytes = downloadBytes(client, cleanUrl, imagePolicy)
            val resultFile = if (bytes != null && bytes.isNotEmpty()) {
                if (!dir.exists()) dir.mkdirs()
                val tmp = File(dir, "${cacheFile.name}.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(cacheFile)) {
                    tmp.copyTo(cacheFile, overwrite = true)
                    tmp.delete()
                }
                trimDiskCacheIfNeeded(dir)
                cacheFile
            } else {
                null
            }
            deferred.complete(resultFile)
            resultFile
        } catch (ce: kotlinx.coroutines.CancellationException) {
            deferred.cancel(ce)
            throw ce
        } catch (_: Throwable) {
            deferred.complete(null)
            null
        } finally {
            withContext(NonCancellable) {
                inFlightMutex.withLock {
                    if (downloadInFlight[cleanUrl] === deferred) {
                        downloadInFlight.remove(cleanUrl)
                    }
                }
            }
        }
    }

    private suspend fun downloadBytes(
        client: HttpClient,
        url: String,
        imagePolicy: ImageRequestPolicy,
    ): ByteArray? {
        return try {
            val bytes = client.prepareRequest {
                url(url)
                header(HttpHeaders.UserAgent, USER_AGENT)
                imagePolicy.headersFor(url).forEach { (k, v) ->
                    if (k.isNotBlank()) headers[k] = v
                }
                timeout {
                    connectTimeoutMillis = POSTER_CONNECT_TIMEOUT_MS
                    socketTimeoutMillis = POSTER_SOCKET_TIMEOUT_MS
                    requestTimeoutMillis = POSTER_REQUEST_TIMEOUT_MS
                }
            }.execute { response ->
                if (!response.status.isSuccess()) return@execute null
                response.readBytesBounded(MAX_IMAGE_BYTES)
            }
            bytes?.takeIf { it.isNotEmpty() }
        } catch (_: ResponseTooLargeException) {
            null
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeSampled(file: File, targetPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()

    private fun decodeSampled(bytes: ByteArray, targetPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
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
    contentScale: ContentScale = ContentScale.Crop,
    maxTargetPx: Int = PosterImageCache.DEFAULT_TARGET_PX,
    httpClient: HttpClient = koinInject(),
    imagePolicy: ImageRequestPolicy = koinInject(),
) {
    val context = LocalContext.current
    var bitmap by remember(coverUrl, maxTargetPx) {
        mutableStateOf(coverUrl?.let { PosterImageCache.peekMemory(it, maxTargetPx) })
    }

    LaunchedEffect(coverUrl, maxTargetPx) {
        if (coverUrl.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        PosterImageCache.peekMemory(coverUrl, maxTargetPx)?.let {
            bitmap = it
            return@LaunchedEffect
        }
        bitmap = PosterImageCache.load(context, httpClient, coverUrl, maxTargetPx, imagePolicy)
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
                contentScale = contentScale,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(imageAlpha),
            )
        }
    }
}
