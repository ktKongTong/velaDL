package com.mgp.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgp.app.ui.components.liquid.LiquidGlassIntensity
import com.mgp.app.ui.components.liquid.LocalLiquidGlassStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class MgpThemePreset(
    val id: String,
    val label: String,
    val swatchColor: Color,
) {
    DYNAMIC("dynamic", "默认", Color(0xFF4F82A6)),
    BACKGROUND("background", "跟随背景", Color(0xFF4F82A6)),
    OCEAN("ocean", "海蓝", Color(0xFF18638A)),
    INDIGO("indigo", "靛蓝", Color(0xFF4355B9)),
    FOREST("forest", "森绿", Color(0xFF2E6A4E)),
    CORAL("coral", "珊瑚", Color(0xFFA84A3A)),
    VIOLET("violet", "暮紫", Color(0xFF6B4FA0));

    companion object {
        fun fromId(id: String?): MgpThemePreset =
            entries.firstOrNull { it.id == id } ?: DYNAMIC
    }
}

enum class MgpDarkMode(
    val id: String,
    val label: String,
) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun fromId(id: String?): MgpDarkMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

object ThemePresetStore {
    private const val PREFS_NAME = "mgp_theme_prefs"
    private const val KEY_PRESET = "theme_preset"
    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_BG_PATH = "custom_bg_path"
    private const val KEY_BG_DIM = "custom_bg_dim"
    private const val KEY_LIQUID_INTENSITY = "liquid_intensity"
    const val DEFAULT_BG_DIM = 0.72f

    private val _preset = MutableStateFlow(MgpThemePreset.DYNAMIC)
    val preset: StateFlow<MgpThemePreset> = _preset.asStateFlow()

    private val _darkMode = MutableStateFlow(MgpDarkMode.SYSTEM)
    val darkMode: StateFlow<MgpDarkMode> = _darkMode.asStateFlow()

    private val _customBackgroundPath = MutableStateFlow<String?>(null)
    val customBackgroundPath: StateFlow<String?> = _customBackgroundPath.asStateFlow()

    private val _backgroundDim = MutableStateFlow(DEFAULT_BG_DIM)
    val backgroundDim: StateFlow<Float> = _backgroundDim.asStateFlow()

    private val _backgroundSeedColor = MutableStateFlow<Color?>(null)
    val backgroundSeedColor: StateFlow<Color?> = _backgroundSeedColor.asStateFlow()

    private val _liquidIntensity = MutableStateFlow(LiquidGlassIntensity.default)
    val liquidIntensity: StateFlow<LiquidGlassIntensity> = _liquidIntensity.asStateFlow()

    @Volatile
    private var initialized = false

    fun ensureLoaded(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _preset.value = MgpThemePreset.fromId(prefs.getString(KEY_PRESET, null))
            _darkMode.value = MgpDarkMode.fromId(prefs.getString(KEY_DARK_MODE, null))
            val savedPath = prefs.getString(KEY_BG_PATH, null)
            val validBgPath = savedPath?.takeIf { File(it).exists() }
            _customBackgroundPath.value = validBgPath
            _backgroundSeedColor.value = validBgPath?.let { extractDominantSeedColor(it) }
            _backgroundDim.value = prefs.getFloat(KEY_BG_DIM, DEFAULT_BG_DIM).coerceIn(0.25f, 0.92f)
            _liquidIntensity.value = LiquidGlassIntensity.fromId(prefs.getString(KEY_LIQUID_INTENSITY, null))
            initialized = true
        }
    }

    fun select(context: Context, next: MgpThemePreset) {
        ensureLoaded(context)
        if (next == MgpThemePreset.BACKGROUND && _customBackgroundPath.value == null) return
        if (next == MgpThemePreset.BACKGROUND) {
            val path = _customBackgroundPath.value
            if (path != null) _backgroundSeedColor.value = extractDominantSeedColor(path)
        }
        _preset.value = next
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRESET, next.id)
            .apply()
    }

    fun selectDarkMode(context: Context, next: MgpDarkMode) {
        ensureLoaded(context)
        _darkMode.value = next
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DARK_MODE, next.id)
            .apply()
    }

    fun setCustomBackgroundFromUri(context: Context, uri: Uri): Boolean {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val destFile = File(appCtx.filesDir, "custom_background_${System.currentTimeMillis()}.img")
        val ok = runCatching {
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return@runCatching false
            destFile.exists() && destFile.length() > 0L
        }.getOrDefault(false)
        if (!ok) {
            try { destFile.delete() } catch (_: Throwable) {}
            return false
        }
        val oldPath = _customBackgroundPath.value
        _customBackgroundPath.value = destFile.absolutePath
        _backgroundSeedColor.value = extractDominantSeedColor(destFile.absolutePath)
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BG_PATH, destFile.absolutePath)
            .apply()
        if (oldPath != null && oldPath != destFile.absolutePath) {
            try { File(oldPath).delete() } catch (_: Throwable) {}
        }
        return true
    }

    fun clearCustomBackground(context: Context) {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val oldPath = _customBackgroundPath.value
        _customBackgroundPath.value = null
        _backgroundSeedColor.value = null
        if (_preset.value == MgpThemePreset.BACKGROUND) {
            _preset.value = MgpThemePreset.DYNAMIC
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PRESET, MgpThemePreset.DYNAMIC.id)
                .apply()
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_BG_PATH)
            .apply()
        if (oldPath != null) {
            try { File(oldPath).delete() } catch (_: Throwable) {}
        }
    }

    fun setBackgroundDim(context: Context, dim: Float) {
        ensureLoaded(context)
        val clamped = dim.coerceIn(0.25f, 0.92f)
        _backgroundDim.value = clamped
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_BG_DIM, clamped)
            .apply()
    }

    fun selectLiquidIntensity(context: Context, next: LiquidGlassIntensity) {
        ensureLoaded(context)
        _liquidIntensity.value = next
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIQUID_INTENSITY, next.id)
            .apply()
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

val MgpShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val MgpTypography = Typography(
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
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
    val bmp = android.graphics.BitmapFactory.decodeFile(filePath, opts) ?: return null
    val w = bmp.width.coerceAtMost(128)
    val h = bmp.height.coerceAtMost(128)
    val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    bmp.recycle()
    scaled.recycle()
    pickSeedColorFromPixels(pixels)
}.getOrNull()

internal fun pickSeedColorFromPixels(pixels: IntArray): Color? {
    if (pixels.isEmpty()) return null
    val result = com.materialkolor.quantize.QuantizerCelebi.quantize(pixels, 8)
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
            else -> 0.45
        }
        pop * chromaWeight * toneWeight
    }
    val chosen = ranked.firstOrNull()?.key ?: result.keys.first()
    return Color(chosen)
}

private fun presetDarkColorScheme(preset: MgpThemePreset): ColorScheme = when (preset) {
    MgpThemePreset.DYNAMIC, MgpThemePreset.OCEAN, MgpThemePreset.BACKGROUND -> FallbackDarkColorScheme
    MgpThemePreset.INDIGO -> FallbackDarkColorScheme.copy(
        primary = Color(0xFFB4C5FF),
        onPrimary = Color(0xFF0E2978),
        primaryContainer = Color(0xFF283F90),
        onPrimaryContainer = Color(0xFFDBE1FF),
        secondary = Color(0xFFC1C5DD),
        onSecondary = Color(0xFF2A3042),
        secondaryContainer = Color(0xFF404659),
        onSecondaryContainer = Color(0xFFDDE1F9),
    )
    MgpThemePreset.FOREST -> FallbackDarkColorScheme.copy(
        primary = Color(0xFF96D5B0),
        onPrimary = Color(0xFF003822),
        primaryContainer = Color(0xFF135137),
        onPrimaryContainer = Color(0xFFB1F1CA),
        secondary = Color(0xFFB5CCBC),
        onSecondary = Color(0xFF213529),
        secondaryContainer = Color(0xFF374B3F),
        onSecondaryContainer = Color(0xFFD1E8D7),
    )
    MgpThemePreset.CORAL -> FallbackDarkColorScheme.copy(
        primary = Color(0xFFFFB4A3),
        onPrimary = Color(0xFF63140A),
        primaryContainer = Color(0xFF832D1F),
        onPrimaryContainer = Color(0xFFFFDAD2),
        secondary = Color(0xFFE7BDB4),
        onSecondary = Color(0xFF442923),
        secondaryContainer = Color(0xFF5D3F39),
        onSecondaryContainer = Color(0xFFFFDAD2),
    )
    MgpThemePreset.VIOLET -> FallbackDarkColorScheme.copy(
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

private fun presetLightColorScheme(preset: MgpThemePreset): ColorScheme = when (preset) {
    MgpThemePreset.DYNAMIC, MgpThemePreset.OCEAN, MgpThemePreset.BACKGROUND -> FallbackLightColorScheme
    MgpThemePreset.INDIGO -> FallbackLightColorScheme.copy(
        primary = Color(0xFF4355B9),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDBE1FF),
        onPrimaryContainer = Color(0xFF001257),
        secondary = Color(0xFF585E72),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDDE1F9),
        onSecondaryContainer = Color(0xFF151B2C),
    )
    MgpThemePreset.FOREST -> FallbackLightColorScheme.copy(
        primary = Color(0xFF2E6A4E),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB1F1CA),
        onPrimaryContainer = Color(0xFF002112),
        secondary = Color(0xFF4E6356),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD1E8D7),
        onSecondaryContainer = Color(0xFF0B1F15),
    )
    MgpThemePreset.CORAL -> FallbackLightColorScheme.copy(
        primary = Color(0xFFA84A3A),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDAD2),
        onPrimaryContainer = Color(0xFF3F0500),
        secondary = Color(0xFF77564F),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDAD2),
        onSecondaryContainer = Color(0xFF2C1510),
    )
    MgpThemePreset.VIOLET -> FallbackLightColorScheme.copy(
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
fun MgpTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(context) { ThemePresetStore.ensureLoaded(context) }
    val selectedPreset by ThemePresetStore.preset.collectAsStateWithLifecycle()
    val selectedDarkMode by ThemePresetStore.darkMode.collectAsStateWithLifecycle()
    val bgSeedColor by ThemePresetStore.backgroundSeedColor.collectAsStateWithLifecycle()
    val liquidIntensity by ThemePresetStore.liquidIntensity.collectAsStateWithLifecycle()

    val resolvedDark = when (selectedDarkMode) {
        MgpDarkMode.SYSTEM -> darkTheme
        MgpDarkMode.LIGHT -> false
        MgpDarkMode.DARK -> true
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

    val useDynamic = selectedPreset == MgpThemePreset.DYNAMIC &&
        dynamicColor &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = when {
        selectedPreset == MgpThemePreset.BACKGROUND && bgSeedColor != null ->
            seedColorScheme(bgSeedColor!!, resolvedDark)
        selectedPreset == MgpThemePreset.BACKGROUND && !resolvedDark -> FallbackLightColorScheme
        selectedPreset == MgpThemePreset.BACKGROUND -> FallbackDarkColorScheme
        useDynamic && resolvedDark -> dynamicDarkColorScheme(context)
        useDynamic && !resolvedDark -> dynamicLightColorScheme(context)
        resolvedDark -> presetDarkColorScheme(selectedPreset)
        else -> presetLightColorScheme(selectedPreset)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = MgpShapes,
        typography = MgpTypography,
    ) {
        CompositionLocalProvider(
            LocalLiquidGlassStyle provides liquidIntensity.style,
            content = content,
        )
    }
}

/** Builds a full Material 3 [ColorScheme] from a seed color via Material's tonal-spot spec. */
fun seedColorScheme(seed: Color, dark: Boolean): ColorScheme {
    val scheme = com.materialkolor.scheme.SchemeTonalSpot(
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
