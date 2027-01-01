package dev.koft.veladl.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.koft.veladl.ui.platform.PlatformSystemBarsEffect
import dev.koft.veladl.ui.platform.PlatformThemeBackend
import dev.koft.veladl.ui.platform.platformCreateDefaultThemeBackend
import dev.koft.veladl.ui.platform.platformDecodeImageFile
import dev.koft.veladl.ui.platform.platformDecodePixelsForQuantize
import dev.koft.veladl.ui.platform.platformDecodeThumbnailFile
import dev.koft.veladl.ui.platform.platformReadPresetBackgroundBytes
import dev.koft.veladl.ui.platform.platformWriteThumbnailPng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
) {
    DEEPSEEK("deepseek", "大白饭"),
    GEMINI("gemini", "极其敏锐，令人惊叹"),
    CLAUDE("claude", "Absolutely"),
    CHATGPT("chatgpt", "不代表，不等于"),
    GROK("grok", "is this true?"),
    DOUBAO("doubao", "不绕弯子");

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

object ThemePresetStore {
    private const val KEY_PRESET = "theme_preset"
    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_BG_PATH = "custom_bg_path"
    private const val KEY_BG_USER_PATH = "custom_user_bg_path"
    private const val KEY_BG_DIM = "custom_bg_dim"
    private const val KEY_LIQUID_INTENSITY = "liquid_intensity"
    private const val KEY_BG_SEED_ARGB = "custom_bg_seed_argb"
    private const val KEY_BG_THUMB_PATH = "custom_bg_thumb_path"
    private const val KEY_DYNAMIC_COLOR_ENABLED = "mirror_dynamic_color_enabled"
    private const val KEY_BG_FOLLOW_DESKTOP = "bg_follow_desktop"
    private const val KEY_DESKTOP_WALLPAPER_ID = "desktop_wallpaper_id"
    private const val KEY_BG_PRESET_ID = "custom_bg_preset_id"
    private const val KEY_THEME_PRESET_BG_ID = "theme_preset_bg_id"
    private const val KEY_CUSTOM_THEME_SEED_ARGB = "custom_theme_seed_argb"
    private const val THUMB_MAX_DIM = 240
    private const val WALLPAPER_MAX_DIM = 4096
    const val DEFAULT_BG_DIM = 0.72f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var backendInstance: PlatformThemeBackend? = null

    fun installBackend(backend: PlatformThemeBackend) {
        synchronized(this) {
            if (backendInstance === backend) return
            backendInstance = backend
            initialized = false
            completedFullPath = null
            fullResJob?.cancel()
            fullResJob = null
        }
    }

    private fun backend(): PlatformThemeBackend {
        backendInstance?.let { return it }
        synchronized(this) {
            backendInstance?.let { return it }
            return platformCreateDefaultThemeBackend().also { backendInstance = it }
        }
    }

    @Volatile
    private var cachedUserBgPath: String? = null

    @Volatile
    private var cachedDesktopWallpaperId: Int = Int.MIN_VALUE

    @Volatile
    private var cachedDynamicColorEnabled: Boolean = true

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

    @Volatile
    private var completedFullPath: String? = null

    fun ensureLoaded() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val b = backend()
            val prefs = b.loadInitial()
            _preset.value = VelaThemePreset.fromId(prefs[KEY_PRESET] as? String)
            _darkMode.value = VelaDarkMode.fromId(prefs[KEY_DARK_MODE] as? String)
            val savedPath = prefs[KEY_BG_PATH] as? String
            val validBgPath = savedPath?.takeIf { File(it).exists() }
            _customBackgroundPath.value = validBgPath
            _backgroundDim.value = ((prefs[KEY_BG_DIM] as? Number)?.toFloat() ?: DEFAULT_BG_DIM).coerceIn(0.25f, 0.92f)
            _liquidIntensity.value = LiquidGlassIntensity.fromId(prefs[KEY_LIQUID_INTENSITY] as? String)
            _followDesktopBackground.value = b.supportsDesktopWallpaperSync && ((prefs[KEY_BG_FOLLOW_DESKTOP] as? Boolean) ?: false)
            _selectedPresetBackgroundId.value = if (_followDesktopBackground.value || validBgPath == null) {
                null
            } else {
                (prefs[KEY_BG_PRESET_ID] as? String)?.takeIf { VelaPresetBackground.fromId(it) != null }
            }
            _selectedThemePresetBackgroundId.value = (prefs[KEY_THEME_PRESET_BG_ID] as? String)
                ?.takeIf { VelaPresetBackground.fromId(it) != null }
            _customThemeSeedColor.value = (prefs[KEY_CUSTOM_THEME_SEED_ARGB] as? Number)?.toInt()?.let { Color(it) }
            cachedUserBgPath = prefs[KEY_BG_USER_PATH] as? String
            cachedDesktopWallpaperId = (prefs[KEY_DESKTOP_WALLPAPER_ID] as? Number)?.toInt() ?: Int.MIN_VALUE
            cachedDynamicColorEnabled = (prefs[KEY_DYNAMIC_COLOR_ENABLED] as? Boolean) ?: true
            if (cachedUserBgPath == null && !_followDesktopBackground.value && validBgPath != null) {
                cachedUserBgPath = validBgPath
                b.putString(KEY_BG_USER_PATH, validBgPath)
            }

            if (validBgPath != null) {
                val thumbPath = (prefs[KEY_BG_THUMB_PATH] as? String) ?: defaultThumbFile(b).absolutePath
                val thumbFile = File(thumbPath)
                val storedSeed = (prefs[KEY_BG_SEED_ARGB] as? Number)?.toInt()
                if (!thumbFile.exists() || storedSeed == null) {
                    platformWriteThumbnailPng(File(validBgPath), THUMB_MAX_DIM, thumbFile)
                    val seed = extractDominantSeedColor(validBgPath)
                    if (seed != null) {
                        _backgroundSeedColor.value = seed
                    }
                    b.putString(KEY_BG_THUMB_PATH, thumbFile.absolutePath)
                    if (seed != null) b.putInt(KEY_BG_SEED_ARGB, seed.toArgb())
                }
                if (thumbFile.exists()) {
                    platformDecodeThumbnailFile(thumbFile)?.let {
                        _wallpaperBitmap.value = it
                    }
                }
                if (storedSeed != null && _backgroundSeedColor.value == null) {
                    _backgroundSeedColor.value = Color(storedSeed)
                }
            }
            initialized = true
            if (_followDesktopBackground.value) {
                syncDesktopBackgroundIfNeeded(force = false)
            } else if (validBgPath != null) {
                startFullResolutionLoad(validBgPath)
            }
        }
    }

    fun setFollowDesktopBackground(follow: Boolean) {
        ensureLoaded()
        val b = backend()
        if (!b.supportsDesktopWallpaperSync) return
        _followDesktopBackground.value = follow
        if (follow) {
            _selectedPresetBackgroundId.value = null
            b.putBoolean(KEY_BG_FOLLOW_DESKTOP, true)
            b.putString(KEY_BG_PRESET_ID, null)
            syncDesktopBackgroundIfNeeded(force = true)
        } else {
            b.putBoolean(KEY_BG_FOLLOW_DESKTOP, false)
            val savedCustom = cachedUserBgPath
            fullResJob?.cancel()
            completedFullPath = null
            val validCustom = savedCustom?.takeIf { File(it).exists() }
            if (validCustom != null) {
                val thumbFile = defaultThumbFile(b)
                if (!thumbFile.exists()) platformWriteThumbnailPng(File(validCustom), THUMB_MAX_DIM, thumbFile)
                _customBackgroundPath.value = validCustom
                b.putString(KEY_BG_PATH, validCustom)
                _wallpaperBitmap.value = platformDecodeThumbnailFile(thumbFile)
                startFullResolutionLoad(validCustom)
                scope.launch {
                    extractDominantSeedColor(validCustom)?.let { seed ->
                        if (_customBackgroundPath.value == validCustom) {
                            _backgroundSeedColor.value = seed
                            b.putInt(KEY_BG_SEED_ARGB, seed.toArgb())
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
                b.putString(KEY_BG_PATH, null)
                b.putString(KEY_BG_THUMB_PATH, null)
                b.putInt(KEY_BG_SEED_ARGB, null)
                b.putString(KEY_PRESET, _preset.value.id)
                try { defaultThumbFile(b).delete() } catch (_: Throwable) {}
            }
        }
    }

    fun syncDesktopBackgroundIfNeeded(force: Boolean) {
        ensureLoaded()
        val b = backend()
        if (!b.supportsDesktopWallpaperSync) return
        if (!_followDesktopBackground.value && !force) return
        scope.launch {
            val destFile = desktopCacheFile(b)
            val thumbFile = desktopThumbFile(b)
            val synced = withContext(Dispatchers.IO) {
                b.syncDesktopWallpaperIfNeeded(
                    force = force,
                    lastWallpaperId = cachedDesktopWallpaperId,
                    destFile = destFile,
                    thumbFile = thumbFile,
                )
            } ?: return@launch
            val seed = withContext(Dispatchers.IO) {
                extractDominantSeedColor(synced.destFile.absolutePath)
            }
            if (!_followDesktopBackground.value) return@launch
            val newPath = synced.destFile.absolutePath
            fullResJob?.cancel()
            completedFullPath = null
            _customBackgroundPath.value = newPath
            _backgroundSeedColor.value = seed
            _wallpaperBitmap.value = platformDecodeThumbnailFile(synced.thumbFile)
            startFullResolutionLoad(newPath)

            cachedDesktopWallpaperId = synced.wallpaperId
            b.putString(KEY_BG_PATH, newPath)
            b.putString(KEY_BG_THUMB_PATH, synced.thumbFile.absolutePath)
            b.putInt(KEY_DESKTOP_WALLPAPER_ID, synced.wallpaperId)
            b.putInt(KEY_BG_SEED_ARGB, seed?.toArgb())
        }
    }

    private fun desktopThumbFile(b: PlatformThemeBackend): File =
        File(b.filesDir(), "desktop_wallpaper_thumb.jpg")

    private fun desktopCacheFile(b: PlatformThemeBackend): File =
        File(b.filesDir(), "desktop_wallpaper_cache.jpg")

    private fun defaultThumbFile(b: PlatformThemeBackend): File =
        File(b.filesDir(), "custom_background_thumb.png")

    fun preloadWallpaperAsync() {
        ensureLoaded()
        val path = _customBackgroundPath.value ?: return
        startFullResolutionLoad(path)
    }

    private fun startFullResolutionLoad(path: String) {
        if (completedFullPath == path && _wallpaperBitmap.value != null) return
        fullResJob?.cancel()
        fullResJob = scope.launch {
            val bitmap = platformDecodeImageFile(File(path), WALLPAPER_MAX_DIM) ?: return@launch
            if (_customBackgroundPath.value == path) {
                _wallpaperBitmap.value = bitmap
                completedFullPath = path
            }
        }
    }

    fun select(next: VelaThemePreset) {
        ensureLoaded()
        val b = backend()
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
                        b.putInt(KEY_BG_SEED_ARGB, seed.toArgb())
                    }
                }
            }
        }
        _preset.value = next
        if (next != VelaThemePreset.CUSTOM) {
            _selectedThemePresetBackgroundId.value = null
            _customThemeSeedColor.value = null
        }
        b.putString(KEY_PRESET, next.id)
        if (next != VelaThemePreset.CUSTOM) {
            b.putString(KEY_THEME_PRESET_BG_ID, null)
            b.putInt(KEY_CUSTOM_THEME_SEED_ARGB, null)
        }
    }

    suspend fun selectPresetThemeColor(preset: VelaPresetBackground): Color? {
        ensureLoaded()
        val b = backend()
        val seed = withContext(Dispatchers.IO) {
            val bytes = platformReadPresetBackgroundBytes(preset.id) ?: return@withContext null
            val pixels = platformDecodePixelsForQuantize(bytes, 128) ?: return@withContext null
            pickSeedColorFromPixels(pixels)
        } ?: return null
        _selectedThemePresetBackgroundId.value = preset.id
        _customThemeSeedColor.value = seed
        _preset.value = VelaThemePreset.CUSTOM
        b.putString(KEY_PRESET, VelaThemePreset.CUSTOM.id)
        b.putString(KEY_THEME_PRESET_BG_ID, preset.id)
        b.putInt(KEY_CUSTOM_THEME_SEED_ARGB, seed.toArgb())
        return seed
    }

    fun selectCustomSeedColor(seed: Color) {
        ensureLoaded()
        val b = backend()
        _selectedThemePresetBackgroundId.value = null
        _customThemeSeedColor.value = seed
        _preset.value = VelaThemePreset.CUSTOM
        b.putString(KEY_PRESET, VelaThemePreset.CUSTOM.id)
        b.putString(KEY_THEME_PRESET_BG_ID, null)
        b.putInt(KEY_CUSTOM_THEME_SEED_ARGB, seed.toArgb())
    }

    fun selectDarkMode(next: VelaDarkMode) {
        ensureLoaded()
        _darkMode.value = next
        backend().putString(KEY_DARK_MODE, next.id)
    }

    suspend fun setCustomBackgroundFromBytes(bytes: ByteArray, fileExtension: String = "img"): Boolean =
        applyBackgroundStream(presetId = null, fileExtension = fileExtension) { destFile ->
            destFile.parentFile?.mkdirs()
            destFile.writeBytes(bytes)
            true
        }

    suspend fun applyPresetBackground(preset: VelaPresetBackground): Boolean =
        applyBackgroundStream(presetId = preset.id, fileExtension = "webp") { destFile ->
            val bytes = platformReadPresetBackgroundBytes(preset.id) ?: return@applyBackgroundStream false
            destFile.parentFile?.mkdirs()
            destFile.writeBytes(bytes)
            true
        }

    private suspend fun applyBackgroundStream(
        presetId: String?,
        fileExtension: String,
        writer: (File) -> Boolean,
    ): Boolean {
        ensureLoaded()
        val b = backend()
        _followDesktopBackground.value = false
        val filesDir = b.filesDir().apply { mkdirs() }
        val destFile = File(filesDir, "custom_background_${System.currentTimeMillis()}.$fileExtension")
        val prepared = withContext(Dispatchers.IO) {
            val ok = runCatching {
                writer(destFile) && destFile.exists() && destFile.length() > 0L
            }.getOrDefault(false)
            if (!ok) {
                try { destFile.delete() } catch (_: Throwable) {}
                return@withContext null
            }

            val thumbFile = defaultThumbFile(b)
            platformWriteThumbnailPng(destFile, THUMB_MAX_DIM, thumbFile)
            val seed = extractDominantSeedColor(destFile.absolutePath)
            val fullBitmap = platformDecodeImageFile(destFile, WALLPAPER_MAX_DIM)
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
            platformDecodeImageFile(File(thumbPath), THUMB_MAX_DIM)?.let { _wallpaperBitmap.value = it }
        }

        cachedUserBgPath = destFile.absolutePath
        b.putString(KEY_BG_PATH, destFile.absolutePath)
        b.putString(KEY_BG_USER_PATH, destFile.absolutePath)
        b.putBoolean(KEY_BG_FOLLOW_DESKTOP, false)
        b.putString(KEY_BG_THUMB_PATH, thumbPath)
        if (presetId != null) {
            b.putString(KEY_BG_PRESET_ID, presetId)
            b.putString(KEY_PRESET, VelaThemePreset.BACKGROUND.id)
        } else {
            b.putString(KEY_BG_PRESET_ID, null)
        }
        b.putInt(KEY_BG_SEED_ARGB, seed?.toArgb())
        if (oldPath != null && oldPath != destFile.absolutePath) {
            try { File(oldPath).delete() } catch (_: Throwable) {}
        }
        return true
    }

    fun clearCustomBackground() {
        ensureLoaded()
        val b = backend()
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
        b.putString(KEY_BG_PATH, null)
        b.putString(KEY_BG_USER_PATH, null)
        b.putString(KEY_BG_THUMB_PATH, null)
        b.putInt(KEY_BG_SEED_ARGB, null)
        b.putString(KEY_BG_PRESET_ID, null)
        b.putBoolean(KEY_BG_FOLLOW_DESKTOP, false)
        b.putString(KEY_PRESET, _preset.value.id)
        listOfNotNull(userPath, currentPath, desktopCacheFile(b).absolutePath).distinct().forEach { p ->
            try { File(p).delete() } catch (_: Throwable) {}
        }
        try { defaultThumbFile(b).delete() } catch (_: Throwable) {}
        try { desktopThumbFile(b).delete() } catch (_: Throwable) {}
    }

    fun setBackgroundDim(dim: Float) {
        ensureLoaded()
        val clamped = dim.coerceIn(0.25f, 0.92f)
        _backgroundDim.value = clamped
        backend().putFloat(KEY_BG_DIM, clamped)
    }

    fun selectLiquidIntensity(next: LiquidGlassIntensity) {
        ensureLoaded()
        _liquidIntensity.value = next
        backend().putString(KEY_LIQUID_INTENSITY, next.id)
    }

    fun exportSnapshot(): dev.koft.veladl.data.backup.BackupTheme {
        ensureLoaded()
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

    suspend fun restoreSnapshot(snapshot: dev.koft.veladl.data.backup.BackupTheme) {
        ensureLoaded()
        val b = backend()
        selectDarkMode(VelaDarkMode.fromId(snapshot.darkModeId))
        snapshot.liquidIntensityId?.let {
            selectLiquidIntensity(LiquidGlassIntensity.fromId(it))
        }
        setBackgroundDim(snapshot.backgroundDim)

        if (snapshot.followDesktopBackground && b.supportsDesktopWallpaperSync) {
            setFollowDesktopBackground(true)
        } else {
            val presetBg = VelaPresetBackground.fromId(snapshot.selectedPresetBackgroundId)
            if (presetBg != null) {
                applyPresetBackground(presetBg)
            }
        }

        val targetPreset = VelaThemePreset.fromId(snapshot.presetId)
        val themePresetBg = VelaPresetBackground.fromId(snapshot.selectedThemePresetBackgroundId)
        when {
            targetPreset == VelaThemePreset.CUSTOM && themePresetBg != null -> {
                selectPresetThemeColor(themePresetBg)
            }
            targetPreset == VelaThemePreset.CUSTOM && snapshot.customThemeSeedArgb != null -> {
                selectCustomSeedColor(Color(snapshot.customThemeSeedArgb))
            }
            targetPreset == VelaThemePreset.BACKGROUND && _customBackgroundPath.value == null -> {
                _preset.value = VelaThemePreset.DYNAMIC
                b.putString(KEY_PRESET, VelaThemePreset.DYNAMIC.id)
            }
            else -> {
                _preset.value = targetPreset
                b.putString(KEY_PRESET, targetPreset.id)
            }
        }
    }

    fun readDynamicColorEnabledSync(): Boolean {
        ensureLoaded()
        return cachedDynamicColorEnabled
    }

    fun mirrorDynamicColorEnabled(enabled: Boolean) {
        cachedDynamicColorEnabled = enabled
        backend().putBoolean(KEY_DYNAMIC_COLOR_ENABLED, enabled)
    }

    fun resolveWindowBackgroundColor(): Int {
        ensureLoaded()
        val b = backend()
        val systemDark = b.isSystemDark()
        val dark = when (_darkMode.value) {
            VelaDarkMode.SYSTEM -> systemDark
            VelaDarkMode.LIGHT -> false
            VelaDarkMode.DARK -> true
        }
        val scheme = resolveColorScheme(
            preset = _preset.value,
            dynamicColor = readDynamicColorEnabledSync(),
            dark = dark,
            bgSeedColor = _backgroundSeedColor.value,
            customSeedColor = _customThemeSeedColor.value,
        )
        return scheme.background.toArgb()
    }

    internal fun resolveDynamicColorScheme(dark: Boolean): ColorScheme? =
        backend().dynamicColorSchemeOrNull(dark)

    internal fun supportsDynamicColor(): Boolean = backend().supportsDynamicColor
}

/** Computes the exact primary color for a preset, matching [VelaTheme]'s color scheme resolution. */
fun resolvePresetPrimaryForSwatch(
    preset: VelaThemePreset,
    dynamicColorEnabled: Boolean,
    dark: Boolean,
    bgSeedColor: Color?,
    customSeedColor: Color? = null,
): Color = resolveColorScheme(preset, dynamicColorEnabled, dark, bgSeedColor, customSeedColor).primary

private fun resolveColorScheme(
    preset: VelaThemePreset,
    dynamicColor: Boolean,
    dark: Boolean,
    bgSeedColor: Color?,
    customSeedColor: Color? = null,
): ColorScheme {
    val useMonet = preset == VelaThemePreset.DYNAMIC &&
        dynamicColor &&
        ThemePresetStore.supportsDynamicColor()
    val dynamicScheme = if (useMonet) ThemePresetStore.resolveDynamicColorScheme(dark) else null
    return when {
        preset == VelaThemePreset.CUSTOM && customSeedColor != null -> seedColorScheme(customSeedColor, dark)
        preset == VelaThemePreset.BACKGROUND && bgSeedColor != null -> seedColorScheme(bgSeedColor, dark)
        preset == VelaThemePreset.BACKGROUND && dark -> FallbackDarkColorScheme
        preset == VelaThemePreset.BACKGROUND -> FallbackLightColorScheme
        dynamicScheme != null -> dynamicScheme
        dark -> presetDarkColorScheme(preset)
        else -> presetLightColorScheme(preset)
    }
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

private fun extractDominantSeedColor(filePath: String): Color? = runCatching {
    val pixels = platformDecodePixelsForQuantize(File(filePath), 128) ?: return null
    pickSeedColorFromPixels(pixels)
}.getOrNull()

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
    ThemePresetStore.ensureLoaded()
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

    PlatformSystemBarsEffect(darkTheme = resolvedDark)

    val colorScheme = resolveColorScheme(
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
