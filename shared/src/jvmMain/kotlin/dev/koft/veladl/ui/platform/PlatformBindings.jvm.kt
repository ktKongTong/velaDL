package dev.koft.veladl.ui.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.util.fastCoerceIn
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.koft.veladl.domain.model.ScraperProviderKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Surface
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Window-scoped back-handler stack for Desktop so pressing Escape cleanly closes the topmost
 * sheet, menu, detail pane, or selection mode just like Android's hardware/gesture back.
 */
object DesktopBackDispatcher {
    private val handlers = mutableStateListOf<() -> Unit>()

    fun push(handler: () -> Unit) {
        handlers.add(handler)
    }

    fun remove(handler: () -> Unit) {
        handlers.remove(handler)
    }

    fun dispatch(): Boolean {
        val top = handlers.lastOrNull() ?: return false
        top()
        return true
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val currentOnBack by rememberUpdatedState(onBack)
    val callback = remember { { currentOnBack() } }
    DisposableEffect(enabled) {
        if (enabled) {
            DesktopBackDispatcher.push(callback)
        }
        onDispose {
            DesktopBackDispatcher.remove(callback)
        }
    }
}

@Composable
actual fun PlatformSystemBarsEffect(darkTheme: Boolean) {
    // Desktop windows use native title bar chrome; no mobile status/navigation bars to tint.
}

private val highlightRuntimeEffect: RuntimeEffect? by lazy {
    runCatching {
        RuntimeEffect.makeForShader(
            """
uniform float2 size;
uniform half4 color;
uniform float radius;
uniform float2 position;

half4 main(float2 coord) {
    float dist = distance(coord, position);
    float intensity = smoothstep(radius, radius * 0.5, dist);
    return color * intensity;
}""",
        )
    }.getOrNull()
}

private val sharedHighlightShader: PlatformHighlightShader? by lazy {
    val effect = highlightRuntimeEffect ?: return@lazy null
    val builder = RuntimeShaderBuilder(effect)
    object : PlatformHighlightShader {
        override fun buildBrush(
            width: Float,
            height: Float,
            color: Color,
            radius: Float,
            positionX: Float,
            positionY: Float,
        ): ShaderBrush {
            val safeWidth = width.coerceAtLeast(0f)
            val safeHeight = height.coerceAtLeast(0f)
            val safeRadius = radius.coerceAtLeast(1e-3f)
            builder.uniform("size", safeWidth, safeHeight)
            val ext = color.convert(ColorSpaces.ExtendedSrgb)
            val a = ext.alpha
            builder.uniform("color", ext.red * a, ext.green * a, ext.blue * a, a)
            builder.uniform("radius", safeRadius)
            builder.uniform(
                "position",
                positionX.fastCoerceIn(0f, safeWidth),
                positionY.fastCoerceIn(0f, safeHeight),
            )
            return object : ShaderBrush() {
                override fun createShader(size: Size): androidx.compose.ui.graphics.Shader =
                    builder.makeShader().asComposeShader()
            }
        }
    }
}

actual fun platformCreateHighlightShader(): PlatformHighlightShader? = sharedHighlightShader

actual fun platformDecodeImageBitmap(bytes: ByteArray, maxTargetPx: Int): ImageBitmap? = runCatching {
    if (bytes.isEmpty()) return null
    Image.makeFromEncoded(bytes).use { img ->
        if (maxTargetPx > 0 && maxOf(img.width, img.height) > maxTargetPx * 2) {
            scaleSkiaImage(img, maxTargetPx).use { scaled -> scaled.toComposeImageBitmap() }
        } else {
            img.toComposeImageBitmap()
        }
    }
}.getOrNull()

actual fun platformDecodeImageFile(file: File, maxTargetPx: Int): ImageBitmap? = runCatching {
    if (!file.isFile) return null
    platformDecodeImageBitmap(file.readBytes(), maxTargetPx)
}.getOrNull()

actual fun platformDecodeThumbnailFile(file: File): ImageBitmap? =
    platformDecodeImageFile(file, maxTargetPx = 0)

actual fun platformDecodePixelsForQuantize(file: File, maxDim: Int): IntArray? = runCatching {
    if (!file.isFile) return null
    platformDecodePixelsForQuantize(file.readBytes(), maxDim)
}.getOrNull()

actual fun platformDecodePixelsForQuantize(bytes: ByteArray, maxDim: Int): IntArray? = runCatching {
    if (bytes.isEmpty()) return null
    Image.makeFromEncoded(bytes).use { img ->
        val longest = maxOf(img.width, img.height).coerceAtLeast(1)
        val scale = (maxDim.toFloat() / longest).coerceAtMost(1f)
        val w = (img.width * scale).roundToInt().coerceAtLeast(1)
        val h = (img.height * scale).roundToInt().coerceAtLeast(1)
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        Bitmap().use { bitmap ->
            bitmap.allocPixels(info)
            Surface.makeRaster(info).use { surface ->
                surface.canvas.clear(0)
                surface.canvas.drawImageRect(
                    img,
                    org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()),
                )
                surface.makeImageSnapshot().use { snapshot ->
                    snapshot.readPixels(bitmap, 0, 0)
                }
            }
            val raw = bitmap.readPixels() ?: return null
            val pixels = IntArray(w * h)
            var i = 0
            while (i < pixels.size && i * 4 + 3 < raw.size) {
                val b = raw[i * 4].toInt() and 0xFF
                val g = raw[i * 4 + 1].toInt() and 0xFF
                val r = raw[i * 4 + 2].toInt() and 0xFF
                val a = raw[i * 4 + 3].toInt() and 0xFF
                pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                i++
            }
            pixels
        }
    }
}.getOrNull()

actual fun platformWriteThumbnailPng(sourceFile: File, maxDim: Int, outFile: File): Boolean = runCatching {
    if (!sourceFile.isFile) return false
    Image.makeFromEncoded(sourceFile.readBytes()).use { img ->
        val longest = maxOf(img.width, img.height).coerceAtLeast(1)
        val scale = (maxDim.toFloat() / longest).coerceAtMost(1f)
        val w = (img.width * scale).roundToInt().coerceAtLeast(1)
        val h = (img.height * scale).roundToInt().coerceAtLeast(1)
        val target = if (w == img.width && h == img.height) {
            img.encodeToData(EncodedImageFormat.PNG, 100)
        } else {
            scaleSkiaImage(img, maxDim).use { scaled ->
                scaled.encodeToData(EncodedImageFormat.PNG, 100)
            }
        }
        val encoded = target ?: return false
        encoded.use { data ->
            outFile.parentFile?.mkdirs()
            outFile.writeBytes(data.bytes)
        }
    }
    true
}.getOrDefault(false)

private fun scaleSkiaImage(img: Image, maxDim: Int): Image {
    val longest = maxOf(img.width, img.height).coerceAtLeast(1)
    val scale = (maxDim.toFloat() / longest).coerceAtMost(1f)
    val w = (img.width * scale).roundToInt().coerceAtLeast(1)
    val h = (img.height * scale).roundToInt().coerceAtLeast(1)
    if (w == img.width && h == img.height) return img
    return Surface.makeRaster(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)).use { surface ->
        surface.canvas.drawImageRect(
            img,
            org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()),
        )
        surface.makeImageSnapshot()
    }
}

private val classpathResourceCache = ConcurrentHashMap<String, ImageBitmap>()

private fun readClasspathBytes(path: String): ByteArray? =
    DesktopBackDispatcher::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes() }

@Composable
private fun rememberClasspathPainter(resourcePath: String, maxTargetPx: Int = 0): Painter? {
    val cacheKey = if (maxTargetPx > 0) "$resourcePath@$maxTargetPx" else resourcePath
    val bitmap = remember(cacheKey) {
        classpathResourceCache[cacheKey] ?: readClasspathBytes(resourcePath)?.let { bytes ->
            platformDecodeImageBitmap(bytes, maxTargetPx = maxTargetPx)?.also {
                classpathResourceCache[cacheKey] = it
            }
        }
    }
    return bitmap?.let { remember(it) { BitmapPainter(it) } }
}

private fun presetBackgroundResourcePath(id: String): String? = when (id) {
    "deepseek" -> "bg_preset_deepseek.webp"
    "gemini" -> "bg_preset_gemini.webp"
    "claude" -> "bg_preset_claude.webp"
    "chatgpt" -> "bg_preset_chatgpt.webp"
    "grok" -> "bg_preset_grok.webp"
    "doubao" -> "bg_preset_doubao.webp"
    else -> null
}

@Composable
actual fun platformPresetBackgroundPainter(id: String): Painter? {
    val path = presetBackgroundResourcePath(id) ?: return null
    return rememberClasspathPainter(path, maxTargetPx = 512)
}

actual fun platformReadPresetBackgroundBytes(id: String): ByteArray? {
    val path = presetBackgroundResourcePath(id) ?: return null
    return readClasspathBytes(path)
}

@Composable
actual fun platformScraperProviderPainter(key: ScraperProviderKey): Painter? {
    val path = when (key) {
        ScraperProviderKey.METATUBE -> "provider_metatube.png"
        ScraperProviderKey.BANGUMI -> "provider_bangumi.png"
        ScraperProviderKey.IMDB -> "provider_imdb.png"
        ScraperProviderKey.TMDB -> "provider_tmdb.png"
    }
    return rememberClasspathPainter(path)
}

@Composable
actual fun platformAppIconPainter(): Painter? = rememberClasspathPainter("icons/velaDL.png")

actual fun platformAppIconBackgroundColor(): Color = Color(0xFF1E3A5F)

object DesktopThemeBackendHolder {
    @Volatile
    var backend: DesktopThemeBackend? = null
}

class DesktopThemeBackend(private val dataDir: File) : PlatformThemeBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = scope,
        produceFile = { File(dataDir, "vela_theme_prefs.preferences_pb").apply { parentFile?.mkdirs() } },
    )

    init {
        DesktopThemeBackendHolder.backend = this
    }

    override val supportsDynamicColor: Boolean = false
    override val supportsDesktopWallpaperSync: Boolean = false

    override fun filesDir(): File = File(dataDir, "theme").apply { mkdirs() }

    override fun loadInitial(): Map<String, Any?> {
        val prefs = runBlocking(Dispatchers.IO) { store.data.first() }
        return prefs.asMap().entries.associate { (k, v) -> k.name to v }
    }

    override fun putString(key: String, value: String?) {
        val k = stringPreferencesKey(key)
        scope.launch { store.edit { if (value == null) it.remove(k) else it[k] = value } }
    }

    override fun putFloat(key: String, value: Float?) {
        val k = floatPreferencesKey(key)
        scope.launch { store.edit { if (value == null) it.remove(k) else it[k] = value } }
    }

    override fun putInt(key: String, value: Int?) {
        val k = intPreferencesKey(key)
        scope.launch { store.edit { if (value == null) it.remove(k) else it[k] = value } }
    }

    override fun putBoolean(key: String, value: Boolean?) {
        val k = booleanPreferencesKey(key)
        scope.launch { store.edit { if (value == null) it.remove(k) else it[k] = value } }
    }

    override fun syncDesktopWallpaperIfNeeded(
        force: Boolean,
        lastWallpaperId: Int,
        destFile: File,
        thumbFile: File,
    ): DesktopWallpaperSyncResult? = null

    override fun dynamicColorSchemeOrNull(dark: Boolean): ColorScheme? = null

    override fun isSystemDark(): Boolean = runCatching {
        val os = System.getProperty("os.name").lowercase()
        if ("mac" in os || "darwin" in os) {
            val proc = ProcessBuilder("defaults", "read", "-g", "AppleInterfaceStyle").start()
            proc.inputStream.bufferedReader().readText().trim().equals("Dark", ignoreCase = true)
        } else {
            false
        }
    }.getOrDefault(false)
}

actual fun platformCreateDefaultThemeBackend(): PlatformThemeBackend =
    DesktopThemeBackendHolder.backend
        ?: error("DesktopThemeBackendHolder.backend must be initialized in main()")
