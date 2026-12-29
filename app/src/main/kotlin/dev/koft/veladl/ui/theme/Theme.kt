package dev.koft.veladl.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import dev.koft.veladl.R
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.io.asOutputStream
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import kotlin.math.roundToInt

enum class VelaThemePreset(
    val id: String,
    val label: String,
    val swatchColor: Color,
) {
    DYNAMIC("dynamic", "默认", Color(0xFF4F82A6)),
    BACKGROUND("background", "跟随背景", Color(0xFF4F82A6)),
    CUSTOM("custom", "自定义", Color(0xFF4F82A6)),
    OCEAN("ocean", "海蓝", Color(0xFF18638A)),
    INDIGO("indigo", "靛蓝", Color(0xFF4355B9)),
    FOREST("forest", "森绿", Color(0xFF2E6A4E)),
    CORAL("coral", "珊瑚", Color(0xFFA84A3A)),
    VIOLET("violet", "暮紫", Color(0xFF6B4FA0));

    companion object {
        fun fromId(id: String?): VelaThemePreset =
            entries.firstOrNull { it.id == id } ?: DYNAMIC
    }
}

enum class VelaPresetBackground(
    val id: String,
    val label: String,
    @DrawableRes val drawableRes: Int,
) {
    DEEPSEEK("deepseek", "大白饭", R.drawable.bg_preset_deepseek),
    GEMINI("gemini", "极其敏锐，令人惊叹", R.drawable.bg_preset_gemini),
    CLAUDE("claude", "Absolutely", R.drawable.bg_preset_claude),
    CHATGPT("chatgpt", "不代表，不等于", R.drawable.bg_preset_chatgpt),
    GROK("grok", "is this true?", R.drawable.bg_preset_grok),
    DOUBAO("doubao", "不绕弯子", R.drawable.bg_preset_doubao);

    companion object {
        fun fromId(id: String?): VelaPresetBackground? =
            entries.firstOrNull { it.id == id }
    }
}

enum class VelaDarkMode(
    val id: String,
    val label: String,
) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun fromId(id: String?): VelaDarkMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

private val Context.themeDataStore: DataStore<Preferences> by preferencesDataStore(name = "vela_theme_prefs")

object ThemePresetStore {
    private val KEY_PRESET = stringPreferencesKey("theme_preset")
    private val KEY_DARK_MODE = stringPreferencesKey("dark_mode")
    private val KEY_BG_PATH = stringPreferencesKey("custom_bg_path")
    private val KEY_BG_USER_PATH = stringPreferencesKey("custom_user_bg_path")
    private val KEY_BG_DIM = floatPreferencesKey("custom_bg_dim")
    private val KEY_LIQUID_INTENSITY = stringPreferencesKey("liquid_intensity")
    private val KEY_BG_SEED_ARGB = intPreferencesKey("custom_bg_seed_argb")
    private val KEY_BG_THUMB_PATH = stringPreferencesKey("custom_bg_thumb_path")
    private val KEY_DYNAMIC_COLOR_ENABLED = booleanPreferencesKey("mirror_dynamic_color_enabled")
    private val KEY_BG_FOLLOW_DESKTOP = booleanPreferencesKey("bg_follow_desktop")
    private val KEY_DESKTOP_WALLPAPER_ID = intPreferencesKey("desktop_wallpaper_id")
    private val KEY_BG_PRESET_ID = stringPreferencesKey("custom_bg_preset_id")
    private val KEY_THEME_PRESET_BG_ID = stringPreferencesKey("theme_preset_bg_id")
    private val KEY_CUSTOM_THEME_SEED_ARGB = intPreferencesKey("custom_theme_seed_argb")
    private const val THUMB_MAX_DIM = 240
    private const val WALLPAPER_MAX_DIM = 4096
    const val DEFAULT_BG_DIM = 0.72f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var cachedUserBgPath: String? = null

    @Volatile
    private var cachedDesktopWallpaperId: Int = Int.MIN_VALUE

    @Volatile
    private var cachedDynamicColorEnabled: Boolean = true

    private fun persist(context: Context, block: (MutablePreferences) -> Unit) {
        val store = context.applicationContext.themeDataStore
        scope.launch(Dispatchers.IO) {
            store.edit(block)
        }
    }

    private val _preset = MutableStateFlow(VelaThemePreset.DYNAMIC)
    val preset: StateFlow<VelaThemePreset> = _preset.asStateFlow()

    private val _darkMode = MutableStateFlow(VelaDarkMode.SYSTEM)
    val darkMode: StateFlow<VelaDarkMode> = _darkMode.asStateFlow()

    private val _customBackgroundPath = MutableStateFlow<String?>(null)
    val customBackgroundPath: StateFlow<String?> = _customBackgroundPath.asStateFlow()

    private val _followDesktopBackground = MutableStateFlow(false)
    val followDesktopBackground: StateFlow<Boolean> = _followDesktopBackground.asStateFlow()

    private val _selectedPresetBackgroundId = MutableStateFlow<String?>(null)
    val selectedPresetBackgroundId: StateFlow<String?> = _selectedPresetBackgroundId.asStateFlow()

    private val _selectedThemePresetBackgroundId = MutableStateFlow<String?>(null)
    val selectedThemePresetBackgroundId: StateFlow<String?> = _selectedThemePresetBackgroundId.asStateFlow()

    private val _customThemeSeedColor = MutableStateFlow<Color?>(null)
    val customThemeSeedColor: StateFlow<Color?> = _customThemeSeedColor.asStateFlow()

    private val _backgroundDim = MutableStateFlow(DEFAULT_BG_DIM)
    val backgroundDim: StateFlow<Float> = _backgroundDim.asStateFlow()

    private val _backgroundSeedColor = MutableStateFlow<Color?>(null)
    val backgroundSeedColor: StateFlow<Color?> = _backgroundSeedColor.asStateFlow()

    private val _liquidIntensity = MutableStateFlow(LiquidGlassIntensity.default)
    val liquidIntensity: StateFlow<LiquidGlassIntensity> = _liquidIntensity.asStateFlow()

    /** Decoded wallpaper ready to draw on frame 1 (thumbnail first, replaced by full-res once decoded). */
    private val _wallpaperBitmap = MutableStateFlow<ImageBitmap?>(null)
    val wallpaperBitmap: StateFlow<ImageBitmap?> = _wallpaperBitmap.asStateFlow()

    @Volatile
    private var initialized = false

    @Volatile
    private var fullResJob: Job? = null

    /**
     * Loads lightweight preferences once from DataStore into memory so the first Compose frame
     * already has the saved theme and background without flashing. Subsequent reads stay in memory.
     */
    fun ensureLoaded(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val prefs = runBlocking(Dispatchers.IO) { appCtx.themeDataStore.data.first() }
            _preset.value = VelaThemePreset.fromId(prefs[KEY_PRESET])
            _darkMode.value = VelaDarkMode.fromId(prefs[KEY_DARK_MODE])
            val savedPath = prefs[KEY_BG_PATH]
            val validBgPath = savedPath?.takeIf { File(it).exists() }
            _customBackgroundPath.value = validBgPath
            _backgroundDim.value = (prefs[KEY_BG_DIM] ?: DEFAULT_BG_DIM).coerceIn(0.25f, 0.92f)
            _liquidIntensity.value = LiquidGlassIntensity.fromId(prefs[KEY_LIQUID_INTENSITY])
            _followDesktopBackground.value = prefs[KEY_BG_FOLLOW_DESKTOP] ?: false
            _selectedPresetBackgroundId.value = if (_followDesktopBackground.value || validBgPath == null) {
                null
            } else {
                prefs[KEY_BG_PRESET_ID]?.takeIf { VelaPresetBackground.fromId(it) != null }
            }
            _selectedThemePresetBackgroundId.value = prefs[KEY_THEME_PRESET_BG_ID]
                ?.takeIf { VelaPresetBackground.fromId(it) != null }
            _customThemeSeedColor.value = prefs[KEY_CUSTOM_THEME_SEED_ARGB]?.let { Color(it) }
            cachedUserBgPath = prefs[KEY_BG_USER_PATH]
            cachedDesktopWallpaperId = prefs[KEY_DESKTOP_WALLPAPER_ID] ?: Int.MIN_VALUE
            cachedDynamicColorEnabled = prefs[KEY_DYNAMIC_COLOR_ENABLED] ?: true
            if (cachedUserBgPath == null && !_followDesktopBackground.value && validBgPath != null) {
                cachedUserBgPath = validBgPath
                persist(appCtx) { it[KEY_BG_USER_PATH] = validBgPath }
            }

            if (validBgPath != null) {
                val thumbPath = prefs[KEY_BG_THUMB_PATH] ?: defaultThumbFile(appCtx).absolutePath
                val thumbFile = File(thumbPath)
                val storedSeed = prefs[KEY_BG_SEED_ARGB]
                if (!thumbFile.exists() || storedSeed == null) {
                    ensureThumbnailCache(validBgPath, thumbFile)
                    val seed = extractDominantSeedColor(validBgPath)
                    if (seed != null) {
                        _backgroundSeedColor.value = seed
                    }
                    persist(appCtx) {
                        it[KEY_BG_THUMB_PATH] = thumbFile.absolutePath
                        if (seed != null) it[KEY_BG_SEED_ARGB] = seed.toArgb()
                    }
                }
                if (thumbFile.exists()) {
                    decodeTinyThumbnail(thumbFile.absolutePath)?.let {
                        _wallpaperBitmap.value = it.asImageBitmap()
                    }
                }
                if (storedSeed != null && _backgroundSeedColor.value == null) {
                    _backgroundSeedColor.value = Color(storedSeed)
                }
            }
            initialized = true
            if (_followDesktopBackground.value) {
                // Sync in background if the system desktop wallpaper changed; otherwise refresh cached file.
                syncDesktopBackgroundIfNeeded(context.applicationContext, force = false)
            } else if (validBgPath != null) {
                startFullResolutionLoad(validBgPath)
            }
        }
    }

    /** Enables or disables following the system desktop wallpaper as the custom background. */
    fun setFollowDesktopBackground(context: Context, follow: Boolean) {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        _followDesktopBackground.value = follow
        if (follow) {
            _selectedPresetBackgroundId.value = null
            persist(appCtx) {
                it[KEY_BG_FOLLOW_DESKTOP] = true
                it.remove(KEY_BG_PRESET_ID)
            }
        } else {
            persist(appCtx) { it[KEY_BG_FOLLOW_DESKTOP] = false }
        }
        if (follow) {
            // Make desktop wallpaper eligible for the "follow background" color preset.
            syncDesktopBackgroundIfNeeded(appCtx, force = true)
        } else {
            // Revert to the user's picked custom image (or clear if none existed).
            val savedCustom = cachedUserBgPath
            fullResJob?.cancel()
            completedFullPath = null
            val validCustom = savedCustom?.takeIf { File(it).exists() }
            if (validCustom != null) {
                val thumbFile = defaultThumbFile(appCtx)
                if (!thumbFile.exists()) ensureThumbnailCache(validCustom, thumbFile)
                _customBackgroundPath.value = validCustom
                persist(appCtx) { it[KEY_BG_PATH] = validCustom }
                _wallpaperBitmap.value = decodeTinyThumbnail(thumbFile.absolutePath)?.asImageBitmap()
                startFullResolutionLoad(validCustom)
                scope.launch {
                    extractDominantSeedColor(validCustom)?.let { seed ->
                        if (_customBackgroundPath.value == validCustom) {
                            _backgroundSeedColor.value = seed
                            persist(appCtx) { it[KEY_BG_SEED_ARGB] = seed.toArgb() }
                        }
                    }
                }
            } else {
                _customBackgroundPath.value = null
                _backgroundSeedColor.value = null
                _wallpaperBitmap.value = null
                if (_preset.value == VelaThemePreset.BACKGROUND) {
                    _preset.value = VelaThemePreset.DYNAMIC
                }
                val presetId = _preset.value.id
                persist(appCtx) {
                    it.remove(KEY_BG_PATH)
                    it.remove(KEY_BG_THUMB_PATH)
                    it.remove(KEY_BG_SEED_ARGB)
                    it[KEY_PRESET] = presetId
                }
                try { defaultThumbFile(appCtx).delete() } catch (_: Throwable) {}
            }
        }
    }

    /**
     * Checks the system desktop wallpaper id; if changed (or forced), caches its image into a
     * dedicated desktop cache file and reuses the background bitmap and seed-color pipeline.
     */
    fun syncDesktopBackgroundIfNeeded(context: Context, force: Boolean) {
        ensureLoaded(context)
        if (!_followDesktopBackground.value && !force) return
        val appCtx = context.applicationContext
        scope.launch {
            val wm = android.app.WallpaperManager.getInstance(appCtx)
            val wallpaperId = runCatching {
                wm.getWallpaperId(android.app.WallpaperManager.FLAG_SYSTEM)
            }.getOrDefault(-1)
            val lastId = cachedDesktopWallpaperId
            val destFile = desktopCacheFile(appCtx)
            val thumbFile = desktopThumbFile(appCtx)
            if (!force && wallpaperId == lastId && destFile.exists() && _wallpaperBitmap.value != null) {
                return@launch
            }

            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val drawable = wm.drawable ?: return@runCatching null
                    val bmp = drawableToBitmap(drawable) ?: return@runCatching null
                    try {
                        writeScaledJpeg(bmp, destFile, 4096, quality = 95)
                        writeThumbnail(destFile.absolutePath, thumbFile)
                        val seed = extractDominantSeedColor(destFile.absolutePath)
                        true to seed
                    } finally {
                        bmp.recycle()
                    }
                }.getOrNull()
            } ?: return@launch

            if (!_followDesktopBackground.value) return@launch
            val (_, resultSeed) = prepared
            val newPath = destFile.absolutePath
            fullResJob?.cancel()
            completedFullPath = null
            _customBackgroundPath.value = newPath
            _backgroundSeedColor.value = resultSeed
            _wallpaperBitmap.value = decodeTinyThumbnail(thumbFile.absolutePath)?.asImageBitmap()
            // Decode full-resolution wallpaper from disk and replace the thumbnail in place.
            startFullResolutionLoad(newPath)

            cachedDesktopWallpaperId = wallpaperId
            persist(appCtx) {
                it[KEY_BG_PATH] = newPath
                it[KEY_BG_THUMB_PATH] = thumbFile.absolutePath
                it[KEY_DESKTOP_WALLPAPER_ID] = wallpaperId
                if (resultSeed != null) it[KEY_BG_SEED_ARGB] = resultSeed.toArgb() else it.remove(KEY_BG_SEED_ARGB)
            }
        }
    }

    private fun desktopThumbFile(context: Context): File =
        File(context.applicationContext.filesDir, "desktop_wallpaper_thumb.jpg")

    private fun desktopCacheFile(context: Context): File =
        File(context.applicationContext.filesDir, "desktop_wallpaper_cache.jpg")

    private fun drawableToBitmap(drawable: android.graphics.drawable.Drawable): Bitmap? {
        if (drawable is android.graphics.drawable.BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            // Keep original resolution (desktop wallpaper is typically 3200x3200 for horizontal panning);
            // only scale down if absurdly large (> 4096) to protect memory.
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
        val canvas = android.graphics.Canvas(bmp)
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
    fun preloadWallpaperAsync(context: Context) {
        ensureLoaded(context)
        val path = _customBackgroundPath.value ?: return
        startFullResolutionLoad(path)
    }

    private fun startFullResolutionLoad(path: String) {
        if (completedFullPath == path && _wallpaperBitmap.value != null) return
        fullResJob?.cancel()
        fullResJob = scope.launch {
            val bitmap = decodeSampledBitmap(path, WALLPAPER_MAX_DIM) ?: return@launch
            if (_customBackgroundPath.value == path) {
                _wallpaperBitmap.value = bitmap.asImageBitmap()
                completedFullPath = path
            }
        }
    }

    @Volatile
    private var completedFullPath: String? = null

    fun select(context: Context, next: VelaThemePreset) {
        ensureLoaded(context)
        if (next == VelaThemePreset.BACKGROUND && _customBackgroundPath.value == null) return
        if (next == VelaThemePreset.BACKGROUND) {
            val cached = _backgroundSeedColor.value
            val path = _customBackgroundPath.value
            if (cached != null) {
                _backgroundSeedColor.value = cached
            } else if (path != null) {
                scope.launch {
                    val seed = extractDominantSeedColor(path)
                    if (seed != null && _customBackgroundPath.value == path) {
                        _backgroundSeedColor.value = seed
                        persist(context) { it[KEY_BG_SEED_ARGB] = seed.toArgb() }
                    }
                }
            }
        }
        _preset.value = next
        if (next != VelaThemePreset.CUSTOM) {
            _selectedThemePresetBackgroundId.value = null
            _customThemeSeedColor.value = null
        }
        persist(context) {
            it[KEY_PRESET] = next.id
            if (next != VelaThemePreset.CUSTOM) {
                it.remove(KEY_THEME_PRESET_BG_ID)
                it.remove(KEY_CUSTOM_THEME_SEED_ARGB)
            }
        }
    }

    /**
     * Extracts the dominant color from a [VelaPresetBackground] cutout drawable and applies it
     * strictly as the app's theme seed color **without modifying the background wallpaper**.
     */
    suspend fun selectPresetThemeColor(context: Context, preset: VelaPresetBackground): Color? {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val seed = withContext(Dispatchers.IO) {
            extractDrawableSeedColor(appCtx, preset.drawableRes)
        } ?: return null
        _selectedThemePresetBackgroundId.value = preset.id
        _customThemeSeedColor.value = seed
        _preset.value = VelaThemePreset.CUSTOM
        persist(appCtx) {
            it[KEY_PRESET] = VelaThemePreset.CUSTOM.id
            it[KEY_THEME_PRESET_BG_ID] = preset.id
            it[KEY_CUSTOM_THEME_SEED_ARGB] = seed.toArgb()
        }
        return seed
    }

    fun selectCustomSeedColor(context: Context, seed: Color) {
        ensureLoaded(context)
        _selectedThemePresetBackgroundId.value = null
        _customThemeSeedColor.value = seed
        _preset.value = VelaThemePreset.CUSTOM
        persist(context) {
            it[KEY_PRESET] = VelaThemePreset.CUSTOM.id
            it.remove(KEY_THEME_PRESET_BG_ID)
            it[KEY_CUSTOM_THEME_SEED_ARGB] = seed.toArgb()
        }
    }

    fun selectDarkMode(context: Context, next: VelaDarkMode) {
        ensureLoaded(context)
        _darkMode.value = next
        persist(context) { it[KEY_DARK_MODE] = next.id }
    }

    suspend fun setCustomBackgroundFromUri(context: Context, uri: Uri): Boolean =
        applyBackgroundStream(context, presetId = null, fileExtension = "img") { destFile ->
            context.applicationContext.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            } != null
        }

    /**
     * Applies one of the bundled [VelaPresetBackground] portraits using the exact same background
     * bitmap + `extractDominantSeedColor` pipeline, and switches theme preset to
     * [VelaThemePreset.BACKGROUND] so the derived Material palette applies immediately.
     */
    suspend fun applyPresetBackground(context: Context, preset: VelaPresetBackground): Boolean =
        applyBackgroundStream(context, presetId = preset.id, fileExtension = "webp") { destFile ->
            context.applicationContext.resources.openRawResource(preset.drawableRes).use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            }
            true
        }

    private suspend fun applyBackgroundStream(
        context: Context,
        presetId: String?,
        fileExtension: String,
        writer: (File) -> Boolean,
    ): Boolean {
        ensureLoaded(context)
        _followDesktopBackground.value = false
        val appCtx = context.applicationContext
        val destFile = File(appCtx.filesDir, "custom_background_${System.currentTimeMillis()}.$fileExtension")
        val prepared = withContext(Dispatchers.IO) {
            val ok = runCatching {
                writer(destFile) && destFile.exists() && destFile.length() > 0L
            }.getOrDefault(false)
            if (!ok) {
                try { destFile.delete() } catch (_: Throwable) {}
                return@withContext null
            }

            val thumbFile = defaultThumbFile(appCtx)
            writeThumbnail(destFile.absolutePath, thumbFile)
            val seed = extractDominantSeedColor(destFile.absolutePath)
            val fullBitmap = decodeSampledBitmap(destFile.absolutePath, WALLPAPER_MAX_DIM)?.asImageBitmap()
            Triple(thumbFile.absolutePath, seed, fullBitmap)
        } ?: return false

        val (thumbPath, seed, fullBitmap) = prepared
        fullResJob?.cancel()
        completedFullPath = destFile.absolutePath
        val oldPath = _customBackgroundPath.value
        _customBackgroundPath.value = destFile.absolutePath
        _backgroundSeedColor.value = seed
        _selectedPresetBackgroundId.value = presetId
        if (presetId != null) {
            _preset.value = VelaThemePreset.BACKGROUND
        }
        if (fullBitmap != null) {
            _wallpaperBitmap.value = fullBitmap
        } else {
            decodeSampledBitmap(thumbPath, THUMB_MAX_DIM)?.let { _wallpaperBitmap.value = it.asImageBitmap() }
        }

        cachedUserBgPath = destFile.absolutePath
        persist(appCtx) {
            it[KEY_BG_PATH] = destFile.absolutePath
            it[KEY_BG_USER_PATH] = destFile.absolutePath
            it[KEY_BG_FOLLOW_DESKTOP] = false
            it[KEY_BG_THUMB_PATH] = thumbPath
            if (presetId != null) {
                it[KEY_BG_PRESET_ID] = presetId
                it[KEY_PRESET] = VelaThemePreset.BACKGROUND.id
            } else {
                it.remove(KEY_BG_PRESET_ID)
            }
            if (seed != null) it[KEY_BG_SEED_ARGB] = seed.toArgb() else it.remove(KEY_BG_SEED_ARGB)
        }
        if (oldPath != null && oldPath != destFile.absolutePath) {
            try { File(oldPath).delete() } catch (_: Throwable) {}
        }
        return true
    }

    fun clearCustomBackground(context: Context) {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val userPath = cachedUserBgPath
        cachedUserBgPath = null
        val currentPath = _customBackgroundPath.value
        fullResJob?.cancel()
        completedFullPath = null
        _followDesktopBackground.value = false
        _selectedPresetBackgroundId.value = null
        _customBackgroundPath.value = null
        _backgroundSeedColor.value = null
        _wallpaperBitmap.value = null
        if (_preset.value == VelaThemePreset.BACKGROUND) {
            _preset.value = VelaThemePreset.DYNAMIC
        }
        val presetId = _preset.value.id
        persist(appCtx) {
            it.remove(KEY_BG_PATH)
            it.remove(KEY_BG_USER_PATH)
            it.remove(KEY_BG_THUMB_PATH)
            it.remove(KEY_BG_SEED_ARGB)
            it.remove(KEY_BG_PRESET_ID)
            it[KEY_BG_FOLLOW_DESKTOP] = false
            it[KEY_PRESET] = presetId
        }
        listOfNotNull(userPath, currentPath, desktopCacheFile(appCtx).absolutePath).distinct().forEach { p ->
            try { File(p).delete() } catch (_: Throwable) {}
        }
        try { defaultThumbFile(appCtx).delete() } catch (_: Throwable) {}
        try { desktopThumbFile(appCtx).delete() } catch (_: Throwable) {}
    }

    private fun defaultThumbFile(context: Context): File =
        File(context.applicationContext.filesDir, "custom_background_thumb.png")

    /** Decodes the pre-shrunk thumbnail PNG preserving transparency (~1ms). */
    private fun decodeTinyThumbnail(path: String): Bitmap? = runCatching {
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    }.getOrNull()

    private fun ensureThumbnailCache(sourcePath: String, thumbFile: File) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourcePath, bounds)
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxSide <= 0) return
            var sample = 1
            while (maxSide / sample > THUMB_MAX_DIM * 2) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val src = BitmapFactory.decodeFile(sourcePath, opts) ?: return
            try {
                val longest = maxOf(src.width, src.height).coerceAtLeast(1)
                val scale = (THUMB_MAX_DIM.toFloat() / longest).coerceAtMost(1f)
                val w = (src.width * scale).roundToInt().coerceAtLeast(1)
                val h = (src.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
                SystemFileSystem.sink(Path(thumbFile.path)).buffered().asOutputStream().use { out ->
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                if (scaled !== src) scaled.recycle()
            } finally {
                src.recycle()
            }
        }
    }

    private fun decodeSampledBitmap(path: String, maxDim: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxSide <= 0) return null
        var sample = 1
        while (maxSide / sample > maxDim * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(path, opts)
    }.getOrNull()

    private fun writeThumbnail(sourcePath: String, thumbFile: File) {
        val src = decodeSampledBitmap(sourcePath, THUMB_MAX_DIM) ?: return
        try {
            val longest = maxOf(src.width, src.height).coerceAtLeast(1)
            val scale = (THUMB_MAX_DIM.toFloat() / longest).coerceAtMost(1f)
            val w = (src.width * scale).roundToInt().coerceAtLeast(1)
            val h = (src.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
            SystemFileSystem.sink(Path(thumbFile.path)).buffered().asOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (scaled !== src) scaled.recycle()
        } catch (_: Throwable) {
        } finally {
            src.recycle()
        }
    }

    fun setBackgroundDim(context: Context, dim: Float) {
        ensureLoaded(context)
        val clamped = dim.coerceIn(0.25f, 0.92f)
        _backgroundDim.value = clamped
        persist(context) { it[KEY_BG_DIM] = clamped }
    }

    fun selectLiquidIntensity(context: Context, next: LiquidGlassIntensity) {
        ensureLoaded(context)
        _liquidIntensity.value = next
        persist(context) { it[KEY_LIQUID_INTENSITY] = next.id }
    }

    fun exportSnapshot(context: Context): dev.koft.veladl.data.backup.BackupTheme {
        ensureLoaded(context)
        return dev.koft.veladl.data.backup.BackupTheme(
            presetId = _preset.value.id,
            darkModeId = _darkMode.value.id,
            liquidIntensityId = _liquidIntensity.value.id,
            backgroundDim = _backgroundDim.value,
            followDesktopBackground = _followDesktopBackground.value,
            selectedPresetBackgroundId = _selectedPresetBackgroundId.value,
            selectedThemePresetBackgroundId = _selectedThemePresetBackgroundId.value,
            customThemeSeedArgb = _customThemeSeedColor.value?.toArgb(),
        )
    }

    suspend fun restoreSnapshot(
        context: Context,
        snapshot: dev.koft.veladl.data.backup.BackupTheme,
    ) {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        selectDarkMode(appCtx, VelaDarkMode.fromId(snapshot.darkModeId))
        snapshot.liquidIntensityId?.let {
            selectLiquidIntensity(appCtx, LiquidGlassIntensity.fromId(it))
        }
        setBackgroundDim(appCtx, snapshot.backgroundDim)

        if (snapshot.followDesktopBackground) {
            setFollowDesktopBackground(appCtx, true)
        } else {
            val presetBg = VelaPresetBackground.fromId(snapshot.selectedPresetBackgroundId)
            if (presetBg != null) {
                applyPresetBackground(appCtx, presetBg)
            }
        }

        val targetPreset = VelaThemePreset.fromId(snapshot.presetId)
        val themePresetBg = VelaPresetBackground.fromId(snapshot.selectedThemePresetBackgroundId)
        when {
            targetPreset == VelaThemePreset.CUSTOM && themePresetBg != null -> {
                selectPresetThemeColor(appCtx, themePresetBg)
            }
            targetPreset == VelaThemePreset.CUSTOM && snapshot.customThemeSeedArgb != null -> {
                selectCustomSeedColor(appCtx, Color(snapshot.customThemeSeedArgb))
            }
            targetPreset == VelaThemePreset.BACKGROUND && _customBackgroundPath.value == null -> {
                _preset.value = VelaThemePreset.DYNAMIC
                persist(appCtx) { it[KEY_PRESET] = VelaThemePreset.DYNAMIC.id }
            }
            else -> {
                _preset.value = targetPreset
                persist(appCtx) { it[KEY_PRESET] = targetPreset.id }
            }
        }
    }

    /** Synchronous cached mirror of DataStore's dynamicColorEnabled so frame 1 never flashes. */
    fun readDynamicColorEnabledSync(context: Context): Boolean {
        ensureLoaded(context)
        return cachedDynamicColorEnabled
    }

    fun mirrorDynamicColorEnabled(context: Context, enabled: Boolean) {
        cachedDynamicColorEnabled = enabled
        persist(context) { it[KEY_DYNAMIC_COLOR_ENABLED] = enabled }
    }

    /** Resolves the window background color synchronously so the cold-start splash matches the first frame. */
    fun resolveWindowBackgroundColor(context: Context): Int {
        ensureLoaded(context)
        val nightMask = context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val systemDark = nightMask == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val dark = when (_darkMode.value) {
            VelaDarkMode.SYSTEM -> systemDark
            VelaDarkMode.LIGHT -> false
            VelaDarkMode.DARK -> true
        }
        val preset = _preset.value
        val seed = _backgroundSeedColor.value
        val scheme = resolveColorScheme(
            context = context,
            preset = preset,
            dynamicColor = readDynamicColorEnabledSync(context),
            dark = dark,
            bgSeedColor = seed,
            customSeedColor = _customThemeSeedColor.value,
        )
        return scheme.background.toArgb()
    }
}

/** Computes the exact primary color for a preset, matching [VelaTheme]'s color scheme resolution. */
fun resolvePresetPrimaryForSwatch(
    context: Context,
    preset: VelaThemePreset,
    dynamicColorEnabled: Boolean,
    dark: Boolean,
    bgSeedColor: Color?,
    customSeedColor: Color? = null,
): Color = resolveColorScheme(context, preset, dynamicColorEnabled, dark, bgSeedColor, customSeedColor).primary

private fun resolveColorScheme(
    context: Context,
    preset: VelaThemePreset,
    dynamicColor: Boolean,
    dark: Boolean,
    bgSeedColor: Color?,
    customSeedColor: Color? = null,
): ColorScheme {
    val useMonet = preset == VelaThemePreset.DYNAMIC &&
        dynamicColor &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    return when {
        preset == VelaThemePreset.CUSTOM && customSeedColor != null -> seedColorScheme(customSeedColor, dark)
        preset == VelaThemePreset.BACKGROUND && bgSeedColor != null -> seedColorScheme(bgSeedColor, dark)
        preset == VelaThemePreset.BACKGROUND && dark -> FallbackDarkColorScheme
        preset == VelaThemePreset.BACKGROUND -> FallbackLightColorScheme
        useMonet && dark -> dynamicDarkColorScheme(context)
        useMonet -> dynamicLightColorScheme(context)
        dark -> presetDarkColorScheme(preset)
        else -> presetLightColorScheme(preset)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val FallbackDarkColorScheme = darkColorScheme(
    primary = Color(0xFF8DD0F8),
    onPrimary = Color(0xFF00344B),
    primaryContainer = Color(0xFF004C6B),
    onPrimaryContainer = Color(0xFFC2E8FF),
    secondary = Color(0xFFB4CAD8),
    onSecondary = Color(0xFF1F333E),
    secondaryContainer = Color(0xFF364A55),
    onSecondaryContainer = Color(0xFFD0E6F4),
    tertiary = Color(0xFFCAC2EA),
    onTertiary = Color(0xFF322C4C),
    tertiaryContainer = Color(0xFF494364),
    onTertiaryContainer = Color(0xFFE6DEFF),
    background = Color(0xFF101417),
    onBackground = Color(0xFFE0E2E8),
    surface = Color(0xFF101417),
    onSurface = Color(0xFFE0E2E8),
    surfaceContainerLow = Color(0xFF181C20),
    surfaceContainer = Color(0xFF1C2024),
    surfaceContainerHigh = Color(0xFF272A2F),
    surfaceContainerHighest = Color(0xFF31353A),
    onSurfaceVariant = Color(0xFFC1C7CE),
    outline = Color(0xFF8B9198),
    outlineVariant = Color(0xFF41484D),
)

private val FallbackLightColorScheme = lightColorScheme(
    primary = Color(0xFF18638A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC2E8FF),
    onPrimaryContainer = Color(0xFF001E2E),
    secondary = Color(0xFF4D616D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD0E6F4),
    onSecondaryContainer = Color(0xFF091E28),
    tertiary = Color(0xFF605A7D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE6DEFF),
    onTertiaryContainer = Color(0xFF1D1736),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF181C20),
    surface = Color(0xFFF7F9FC),
    onSurface = Color(0xFF181C20),
    surfaceContainerLow = Color(0xFFF1F4F9),
    surfaceContainer = Color(0xFFEBEEF3),
    surfaceContainerHigh = Color(0xFFE6E8ED),
    surfaceContainerHighest = Color(0xFFE0E3E8),
    onSurfaceVariant = Color(0xFF41484D),
    outline = Color(0xFF71787E),
    outlineVariant = Color(0xFFC1C7CE),
)

val VelaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val VelaTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.25).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

/**
 * Extracts a representative seed color from a background image file using Material's CIE/quantizer
 * (`QuantizerCelebi`) and picks the highest-ranked colorful pixel cluster (preferring moderate chroma
 * and mid-tone over near-black or near-white pixels).
 */
private fun extractDominantSeedColor(filePath: String): Color? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(filePath, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return null
    // Decode directly near 128px with ARGB_8888 so transparent cutouts retain their alpha channel.
    var sample = 1
    while (maxSide / sample > 256) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bmp = BitmapFactory.decodeFile(filePath, opts) ?: return null
    extractSeedFromBitmap(bmp)
}.getOrNull()

internal fun extractDrawableSeedColor(context: Context, @DrawableRes resId: Int): Color? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeResource(context.resources, resId, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return null
    var sample = 1
    while (maxSide / sample > 256) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bmp = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return null
    extractSeedFromBitmap(bmp)
}.getOrNull()

private fun extractSeedFromBitmap(bmp: Bitmap): Color? {
    val w = bmp.width.coerceAtMost(128).coerceAtLeast(1)
    val h = bmp.height.coerceAtMost(128).coerceAtLeast(1)
    val scaled = if (w == bmp.width && h == bmp.height) {
        bmp
    } else {
        Bitmap.createScaledBitmap(bmp, w, h, true)
    }
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    if (scaled !== bmp) scaled.recycle()
    bmp.recycle()
    return pickSeedColorFromPixels(pixels)
}

internal fun pickSeedColorFromPixels(pixels: IntArray): Color? {
    if (pixels.isEmpty()) return null
    // Exclude transparent cutout pixels so only actual foreground colors participate in quantization.
    val opaquePixels = pixels.filter { (it ushr 24) >= 128 }.toIntArray()
    val sample = if (opaquePixels.isNotEmpty()) opaquePixels else pixels
    val result = com.materialkolor.quantize.QuantizerCelebi.quantize(sample, 8)
    if (result.isEmpty()) return null
    val total = result.values.sum().coerceAtLeast(1).toDouble()
    val ranked = result.entries.sortedByDescending { entry ->
        val hct = com.materialkolor.hct.Hct.fromInt(entry.key)
        val pop = entry.value / total
        // Weight frequency plus prefer colors that have perceptual chroma and readable mid-tone
        val chromaWeight = when {
            hct.chroma < 8.0 -> 0.15
            else -> (hct.chroma / 48.0).coerceAtMost(1.2)
        }
        val toneWeight = when {
            hct.tone in 30.0..75.0 -> 1.0
            hct.tone in 15.0..30.0 && hct.chroma >= 28.0 -> 1.0
            else -> 0.45
        }
        pop * chromaWeight * toneWeight
    }
    val chosen = ranked.firstOrNull()?.key ?: result.keys.first()
    return Color(chosen)
}

private fun presetDarkColorScheme(preset: VelaThemePreset): ColorScheme = when (preset) {
    VelaThemePreset.DYNAMIC, VelaThemePreset.OCEAN, VelaThemePreset.BACKGROUND, VelaThemePreset.CUSTOM -> FallbackDarkColorScheme
    VelaThemePreset.INDIGO -> FallbackDarkColorScheme.copy(
        primary = Color(0xFFB4C5FF),
        onPrimary = Color(0xFF0E2978),
        primaryContainer = Color(0xFF283F90),
        onPrimaryContainer = Color(0xFFDBE1FF),
        secondary = Color(0xFFC1C5DD),
        onSecondary = Color(0xFF2A3042),
        secondaryContainer = Color(0xFF404659),
        onSecondaryContainer = Color(0xFFDDE1F9),
    )
    VelaThemePreset.FOREST -> FallbackDarkColorScheme.copy(
        primary = Color(0xFF96D5B0),
        onPrimary = Color(0xFF003822),
        primaryContainer = Color(0xFF135137),
        onPrimaryContainer = Color(0xFFB1F1CA),
        secondary = Color(0xFFB5CCBC),
        onSecondary = Color(0xFF213529),
        secondaryContainer = Color(0xFF374B3F),
        onSecondaryContainer = Color(0xFFD1E8D7),
    )
    VelaThemePreset.CORAL -> FallbackDarkColorScheme.copy(
        primary = Color(0xFFFFB4A3),
        onPrimary = Color(0xFF63140A),
        primaryContainer = Color(0xFF832D1F),
        onPrimaryContainer = Color(0xFFFFDAD2),
        secondary = Color(0xFFE7BDB4),
        onSecondary = Color(0xFF442923),
        secondaryContainer = Color(0xFF5D3F39),
        onSecondaryContainer = Color(0xFFFFDAD2),
    )
    VelaThemePreset.VIOLET -> FallbackDarkColorScheme.copy(
        primary = Color(0xFFD2BCFF),
        onPrimary = Color(0xFF3B1E6E),
        primaryContainer = Color(0xFF523786),
        onPrimaryContainer = Color(0xFFEADDFF),
        secondary = Color(0xFFCCC2DB),
        onSecondary = Color(0xFF332D41),
        secondaryContainer = Color(0xFF4A4458),
        onSecondaryContainer = Color(0xFFE8DEF8),
    )
}

private fun presetLightColorScheme(preset: VelaThemePreset): ColorScheme = when (preset) {
    VelaThemePreset.DYNAMIC, VelaThemePreset.OCEAN, VelaThemePreset.BACKGROUND, VelaThemePreset.CUSTOM -> FallbackLightColorScheme
    VelaThemePreset.INDIGO -> FallbackLightColorScheme.copy(
        primary = Color(0xFF4355B9),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDBE1FF),
        onPrimaryContainer = Color(0xFF001257),
        secondary = Color(0xFF585E72),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDDE1F9),
        onSecondaryContainer = Color(0xFF151B2C),
    )
    VelaThemePreset.FOREST -> FallbackLightColorScheme.copy(
        primary = Color(0xFF2E6A4E),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB1F1CA),
        onPrimaryContainer = Color(0xFF002112),
        secondary = Color(0xFF4E6356),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD1E8D7),
        onSecondaryContainer = Color(0xFF0B1F15),
    )
    VelaThemePreset.CORAL -> FallbackLightColorScheme.copy(
        primary = Color(0xFFA84A3A),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDAD2),
        onPrimaryContainer = Color(0xFF3F0500),
        secondary = Color(0xFF77564F),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDAD2),
        onSecondaryContainer = Color(0xFF2C1510),
    )
    VelaThemePreset.VIOLET -> FallbackLightColorScheme.copy(
        primary = Color(0xFF6B4FA0),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFEADDFF),
        onPrimaryContainer = Color(0xFF240457),
        secondary = Color(0xFF625B71),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE8DEF8),
        onSecondaryContainer = Color(0xFF1D192B),
    )
}

@Composable
fun VelaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    // Synchronous lightweight load so the first frame uses the persisted theme and seed color.
    ThemePresetStore.ensureLoaded(context)
    val selectedPreset by ThemePresetStore.preset.collectAsStateWithLifecycle()
    val selectedDarkMode by ThemePresetStore.darkMode.collectAsStateWithLifecycle()
    val bgSeedColor by ThemePresetStore.backgroundSeedColor.collectAsStateWithLifecycle()
    val customSeedColor by ThemePresetStore.customThemeSeedColor.collectAsStateWithLifecycle()
    val liquidIntensity by ThemePresetStore.liquidIntensity.collectAsStateWithLifecycle()

    val resolvedDark = when (selectedDarkMode) {
        VelaDarkMode.SYSTEM -> darkTheme
        VelaDarkMode.LIGHT -> false
        VelaDarkMode.DARK -> true
    }

    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !resolvedDark
            controller.isAppearanceLightNavigationBars = !resolvedDark
        }
    }

    val colorScheme = resolveColorScheme(
        context = context,
        preset = selectedPreset,
        dynamicColor = dynamicColor,
        dark = resolvedDark,
        bgSeedColor = bgSeedColor,
        customSeedColor = customSeedColor,
    )

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = VelaShapes,
        typography = VelaTypography,
    ) {
        CompositionLocalProvider(
            LocalLiquidGlassStyle provides liquidIntensity.style,
            content = content,
        )
    }
}

/**
 * Builds a full Material 3 [ColorScheme] from a seed color via Material's fidelity spec so
 * desaturated/cool seeds (e.g. silver-white) remain distinct from vibrant seeds of a similar hue.
 */
fun seedColorScheme(seed: Color, dark: Boolean): ColorScheme {
    val scheme = com.materialkolor.scheme.SchemeFidelity(
        com.materialkolor.hct.Hct.fromInt(seed.toArgb()),
        dark,
        0.0,
        com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2021,
        com.materialkolor.dynamiccolor.DynamicScheme.Platform.PHONE,
    )
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Color(scheme.primary),
        onPrimary = Color(scheme.onPrimary),
        primaryContainer = Color(scheme.primaryContainer),
        onPrimaryContainer = Color(scheme.onPrimaryContainer),
        inversePrimary = Color(scheme.inversePrimary),
        secondary = Color(scheme.secondary),
        onSecondary = Color(scheme.onSecondary),
        secondaryContainer = Color(scheme.secondaryContainer),
        onSecondaryContainer = Color(scheme.onSecondaryContainer),
        tertiary = Color(scheme.tertiary),
        onTertiary = Color(scheme.onTertiary),
        tertiaryContainer = Color(scheme.tertiaryContainer),
        onTertiaryContainer = Color(scheme.onTertiaryContainer),
        background = Color(scheme.background),
        onBackground = Color(scheme.onBackground),
        surface = Color(scheme.surface),
        onSurface = Color(scheme.onSurface),
        surfaceVariant = Color(scheme.surfaceVariant),
        onSurfaceVariant = Color(scheme.onSurfaceVariant),
        surfaceDim = Color(scheme.surfaceDim),
        surfaceBright = Color(scheme.surfaceBright),
        surfaceContainerLowest = Color(scheme.surfaceContainerLowest),
        surfaceContainerLow = Color(scheme.surfaceContainerLow),
        surfaceContainer = Color(scheme.surfaceContainer),
        surfaceContainerHigh = Color(scheme.surfaceContainerHigh),
        surfaceContainerHighest = Color(scheme.surfaceContainerHighest),
        inverseSurface = Color(scheme.inverseSurface),
        inverseOnSurface = Color(scheme.inverseOnSurface),
        outline = Color(scheme.outline),
        outlineVariant = Color(scheme.outlineVariant),
        surfaceTint = Color(scheme.surfaceTint),
        error = Color(scheme.error),
        onError = Color(scheme.onError),
        errorContainer = Color(scheme.errorContainer),
        onErrorContainer = Color(scheme.onErrorContainer),
    )
}
