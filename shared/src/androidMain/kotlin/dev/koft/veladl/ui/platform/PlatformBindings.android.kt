package dev.koft.veladl.ui.platform

import android.app.Activity
import android.app.WallpaperManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RuntimeShader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.util.fastCoerceIn
import androidx.core.view.WindowCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.shared.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.asOutputStream
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import kotlin.math.roundToInt

private val Context.velaThemeDataStore: DataStore<Preferences> by preferencesDataStore(name = "vela_theme_prefs")

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
actual fun PlatformSystemBarsEffect(darkTheme: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

actual fun platformCreateHighlightShader(): PlatformHighlightShader? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val shader = RuntimeShader(
        """
uniform float2 size;
layout(color) uniform half4 color;
uniform float radius;
uniform float2 position;

half4 main(float2 coord) {
    float dist = distance(coord, position);
    float intensity = smoothstep(radius, radius * 0.5, dist);
    return color * intensity;
}""",
    )
    return object : PlatformHighlightShader {
        override fun buildBrush(
            width: Float,
            height: Float,
            color: Color,
            radius: Float,
            positionX: Float,
            positionY: Float,
        ): ShaderBrush {
            shader.setFloatUniform("size", width, height)
            shader.setColorUniform("color", color.toArgb())
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform(
                "position",
                positionX.fastCoerceIn(0f, width),
                positionY.fastCoerceIn(0f, height),
            )
            return ShaderBrush(shader)
        }
    }
}

actual fun platformDecodeImageBitmap(bytes: ByteArray, maxTargetPx: Int): ImageBitmap? = runCatching {
    if (bytes.isEmpty()) return null
    if (maxTargetPx > 0) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxTargetPx)
        BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )?.asImageBitmap()
    } else {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
}.getOrNull()

actual fun platformDecodeImageFile(file: File, maxTargetPx: Int): ImageBitmap? = runCatching {
    if (!file.isFile) return null
    if (maxTargetPx > 0) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxTargetPx)
        BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )?.asImageBitmap()
    } else {
        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    }
}.getOrNull()

actual fun platformDecodeThumbnailFile(file: File): ImageBitmap? =
    platformDecodeImageFile(file, maxTargetPx = 0)

actual fun platformDecodePixelsForQuantize(file: File, maxDim: Int): IntArray? = runCatching {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
    val bmp = BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null
    try {
        extractPixelsScaled(bmp, maxDim)
    } finally {
        bmp.recycle()
    }
}.getOrNull()

actual fun platformDecodePixelsForQuantize(bytes: ByteArray, maxDim: Int): IntArray? = runCatching {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
    val bmp = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null
    try {
        extractPixelsScaled(bmp, maxDim)
    } finally {
        bmp.recycle()
    }
}.getOrNull()

private fun extractPixelsScaled(bmp: Bitmap, maxDim: Int): IntArray {
    val longest = maxOf(bmp.width, bmp.height).coerceAtLeast(1)
    val scale = (maxDim.toFloat() / longest).coerceAtMost(1f)
    val w = (bmp.width * scale).roundToInt().coerceAtLeast(1)
    val h = (bmp.height * scale).roundToInt().coerceAtLeast(1)
    val scaled = if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
    return try {
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        pixels
    } finally {
        if (scaled !== bmp) scaled.recycle()
    }
}

actual fun platformWriteThumbnailPng(sourceFile: File, maxDim: Int, outFile: File): Boolean = runCatching {
    if (!sourceFile.isFile) return false
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
    val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
    val bmp = BitmapFactory.decodeFile(
        sourceFile.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return false
    try {
        val longest = maxOf(bmp.width, bmp.height).coerceAtLeast(1)
        val scale = (maxDim.toFloat() / longest).coerceAtMost(1f)
        val w = (bmp.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bmp.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
        try {
            outFile.parentFile?.mkdirs()
            SystemFileSystem.sink(Path(outFile.path)).buffered().asOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            if (scaled !== bmp) scaled.recycle()
        }
    } finally {
        bmp.recycle()
    }
    true
}.getOrDefault(false)

private fun computeInSampleSize(width: Int, height: Int, targetPx: Int): Int {
    if (width <= 0 || height <= 0) return 1
    var sample = 1
    while ((width / sample) > targetPx * 2 && (height / sample) > targetPx * 2) {
        sample *= 2
    }
    return sample
}

@DrawableRes
private fun presetBackgroundDrawableRes(id: String): Int? = when (id) {
    "deepseek" -> R.drawable.bg_preset_deepseek
    "gemini" -> R.drawable.bg_preset_gemini
    "claude" -> R.drawable.bg_preset_claude
    "chatgpt" -> R.drawable.bg_preset_chatgpt
    "grok" -> R.drawable.bg_preset_grok
    "doubao" -> R.drawable.bg_preset_doubao
    else -> null
}

@Composable
actual fun platformPresetBackgroundPainter(id: String): Painter? {
    val resId = presetBackgroundDrawableRes(id) ?: return null
    return painterResource(resId)
}

actual fun platformReadPresetBackgroundBytes(id: String): ByteArray? {
    val ctx = AndroidThemeContextHolder.appContext ?: return null
    val resId = presetBackgroundDrawableRes(id) ?: return null
    return runCatching {
        ctx.resources.openRawResource(resId).use { it.readBytes() }
    }.getOrNull()
}

@Composable
actual fun platformScraperProviderPainter(key: ScraperProviderKey): Painter? {
    val resId = when (key) {
        ScraperProviderKey.METATUBE -> R.drawable.provider_metatube
        ScraperProviderKey.BANGUMI -> R.drawable.provider_bangumi
        ScraperProviderKey.IMDB -> R.drawable.provider_imdb
        ScraperProviderKey.TMDB -> R.drawable.provider_tmdb
    }
    return painterResource(resId)
}

@Composable
actual fun platformAppIconPainter(): Painter? = painterResource(R.drawable.ic_launcher_foreground)

actual fun platformAppIconBackgroundColor(): Color = Color(0xFF1E3A5F)

object AndroidThemeContextHolder {
    @Volatile
    var appContext: Context? = null
}

class AndroidThemeBackend(private val context: Context) : PlatformThemeBackend {
    private val appCtx = context.applicationContext

    init {
        AndroidThemeContextHolder.appContext = appCtx
    }

    override val supportsDynamicColor: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    override val supportsDesktopWallpaperSync: Boolean = true

    override fun filesDir(): File = appCtx.filesDir

    override fun loadInitial(): Map<String, Any?> {
        val prefs = runBlocking(Dispatchers.IO) { appCtx.velaThemeDataStore.data.first() }
        return prefs.asMap().entries.associate { (k, v) -> k.name to v }
    }

    override fun putString(key: String, value: String?) {
        val k = stringPreferencesKey(key)
        runEdit { if (value == null) it.remove(k) else it[k] = value }
    }

    override fun putFloat(key: String, value: Float?) {
        val k = floatPreferencesKey(key)
        runEdit { if (value == null) it.remove(k) else it[k] = value }
    }

    override fun putInt(key: String, value: Int?) {
        val k = intPreferencesKey(key)
        runEdit { if (value == null) it.remove(k) else it[k] = value }
    }

    override fun putBoolean(key: String, value: Boolean?) {
        val k = booleanPreferencesKey(key)
        runEdit { if (value == null) it.remove(k) else it[k] = value }
    }

    private fun runEdit(block: (MutablePreferences) -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            appCtx.velaThemeDataStore.edit(block)
        }
    }

    override fun syncDesktopWallpaperIfNeeded(
        force: Boolean,
        lastWallpaperId: Int,
        destFile: File,
        thumbFile: File,
    ): DesktopWallpaperSyncResult? {
        val wm = WallpaperManager.getInstance(appCtx)
        val wallpaperId = runCatching {
            wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        }.getOrDefault(-1)
        if (!force && wallpaperId == lastWallpaperId && destFile.exists() && thumbFile.exists()) {
            return null
        }
        val ok = runCatching {
            val drawable = wm.drawable ?: return@runCatching false
            val bmp = drawableToBitmap(drawable) ?: return@runCatching false
            try {
                destFile.parentFile?.mkdirs()
                writeScaledJpeg(bmp, destFile, 4096, quality = 95)
                platformWriteThumbnailPng(destFile, 240, thumbFile)
                true
            } finally {
                bmp.recycle()
            }
        }.getOrDefault(false)
        return if (ok) DesktopWallpaperSyncResult(wallpaperId, destFile, thumbFile) else null
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            if (maxOf(src.width, src.height) <= 4096) {
                return src.copy(src.config ?: Bitmap.Config.ARGB_8888, false)
            }
            val scale = 4096f / maxOf(src.width, src.height)
            val w = (src.width * scale).roundToInt().coerceAtLeast(1)
            val h = (src.height * scale).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(src, w, h, true)
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 1440
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 3200
        val scale = minOf(1f, 4096f / maxOf(w, h))
        val bw = (w * scale).roundToInt().coerceAtLeast(1)
        val bh = (h * scale).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, bw, bh)
        drawable.draw(canvas)
        return bmp
    }

    private fun writeScaledJpeg(bmp: Bitmap, dest: File, maxDim: Int, quality: Int) {
        val longest = maxOf(bmp.width, bmp.height)
        val scale = (maxDim.toFloat() / longest.coerceAtLeast(1)).coerceAtMost(1f)
        val w = (bmp.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bmp.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
        SystemFileSystem.sink(Path(dest.path)).buffered().asOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
        if (scaled !== bmp) scaled.recycle()
    }

    override fun dynamicColorSchemeOrNull(dark: Boolean): ColorScheme? {
        if (!supportsDynamicColor) return null
        return if (dark) dynamicDarkColorScheme(appCtx) else dynamicLightColorScheme(appCtx)
    }

    override fun isSystemDark(): Boolean {
        val nightMask = appCtx.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return nightMask == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
}

actual fun platformCreateDefaultThemeBackend(): PlatformThemeBackend {
    val ctx = AndroidThemeContextHolder.appContext
        ?: error("AndroidThemeContextHolder.appContext must be initialized in Application/Activity")
    return AndroidThemeBackend(ctx)
}
