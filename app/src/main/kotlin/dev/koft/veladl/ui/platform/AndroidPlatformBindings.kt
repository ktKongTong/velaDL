package dev.koft.veladl.ui.platform

import android.app.Activity
import android.app.WallpaperManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RuntimeShader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.R
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.download.DownloadTaskManager
import kotlinx.coroutines.Dispatchers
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

private val Context.velaThemeDataStore: DataStore<Preferences> by preferencesDataStore(name = "vela_theme_prefs")

fun buildAndroidAppBuildInfo(): AppBuildInfo = AppBuildInfo(
    versionName = BuildConfig.VERSION_NAME,
    versionCode = BuildConfig.VERSION_CODE,
    buildType = BuildConfig.BUILD_TYPE,
    releaseTag = BuildConfig.RELEASE_TAG,
    githubUpdateRepo = BuildConfig.GITHUB_UPDATE_REPO,
    pluginIndexUrl = BuildConfig.PLUGIN_INDEX_URL,
    enginePluginIndexUrl = BuildConfig.ENGINE_PLUGIN_INDEX_URL,
    releaseR2BaseUrl = BuildConfig.RELEASE_R2_BASE_URL,
    platformSummary = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
)

@Composable
fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
fun PlatformSystemBarsEffect(darkTheme: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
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

fun platformCreateHighlightShader(): PlatformHighlightShader? {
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

fun platformDecodeImageBitmap(bytes: ByteArray, maxTargetPx: Int = 0): ImageBitmap? = runCatching {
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

fun platformDecodeImageFile(file: File, maxTargetPx: Int = 0): ImageBitmap? = runCatching {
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

fun platformDecodeThumbnailFile(file: File): ImageBitmap? = runCatching {
    if (!file.isFile) return null
    BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 },
    )?.asImageBitmap()
}.getOrNull()

fun platformDecodePixelsForQuantize(file: File, maxDim: Int = 128): IntArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return null
    var sample = 1
    while (maxSide / sample > maxDim * 2) sample *= 2
    val bmp = BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    extractPixels(bmp, maxDim)
}.getOrNull()

fun platformDecodePixelsForQuantize(bytes: ByteArray, maxDim: Int = 128): IntArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return null
    var sample = 1
    while (maxSide / sample > maxDim * 2) sample *= 2
    val bmp = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    extractPixels(bmp, maxDim)
}.getOrNull()

private fun extractPixels(bmp: Bitmap, maxDim: Int): IntArray {
    val w = bmp.width.coerceAtMost(maxDim).coerceAtLeast(1)
    val h = bmp.height.coerceAtMost(maxDim).coerceAtLeast(1)
    val scaled = if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    if (scaled !== bmp) scaled.recycle()
    bmp.recycle()
    return pixels
}

fun platformWriteThumbnailPng(sourceFile: File, maxDim: Int, outFile: File): Boolean = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return false
    var sample = 1
    while (maxSide / sample > maxDim * 2) sample *= 2
    val src = BitmapFactory.decodeFile(
        sourceFile.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return false
    try {
        val longest = maxOf(src.width, src.height).coerceAtLeast(1)
        val scale = (maxDim.toFloat() / longest).coerceAtMost(1f)
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
        outFile.parentFile?.mkdirs()
        SystemFileSystem.sink(Path(outFile.path)).buffered().asOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (scaled !== src) scaled.recycle()
        true
    } finally {
        src.recycle()
    }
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
fun platformPresetBackgroundPainter(id: String): Painter? {
    val resId = presetBackgroundDrawableRes(id) ?: return null
    return painterResource(resId)
}

fun platformReadPresetBackgroundBytes(id: String): ByteArray? {
    val ctx = AndroidThemeContextHolder.appContext ?: return null
    val resId = presetBackgroundDrawableRes(id) ?: return null
    return runCatching {
        ctx.resources.openRawResource(resId).use { it.readBytes() }
    }.getOrNull()
}

@Composable
fun platformScraperProviderPainter(key: ScraperProviderKey): Painter? {
    val resId = when (key) {
        ScraperProviderKey.METATUBE -> R.drawable.provider_metatube
        ScraperProviderKey.BANGUMI -> R.drawable.provider_bangumi
        ScraperProviderKey.IMDB -> R.drawable.provider_imdb
        ScraperProviderKey.TMDB -> R.drawable.provider_tmdb
    }
    return painterResource(resId)
}

@Composable
fun platformAppIconPainter(): Painter? = painterResource(R.drawable.ic_launcher_foreground)

fun platformAppIconBackgroundColor(): Color = Color(0xFF1E3A5F)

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

    private fun runEdit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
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

fun platformCreateDefaultThemeBackend(): PlatformThemeBackend {
    val ctx = AndroidThemeContextHolder.appContext
        ?: error("AndroidThemeContextHolder.appContext must be initialized in Application/Activity")
    return AndroidThemeBackend(ctx)
}

@Composable
fun rememberAndroidPlatformActions(): PlatformActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingTorrentCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingPluginCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingEnginePluginCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingImageCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingBackupExportCallback by remember { mutableStateOf<((suspend (String) -> Result<Unit>) -> Unit)?>(null) }
    var pendingBackupImportCallback by remember { mutableStateOf<((Result<String>?) -> Unit)?>(null) }

    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    fun readPickedFile(uri: Uri, maxBytes: Int = 20 * 1024 * 1024): PickedFile? = runCatching {
        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment.orEmpty().ifBlank { "file" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                require(total <= maxBytes) { "文件过大" }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: return null
        PickedFile(name = name, bytes = bytes, uriString = uri.toString())
    }.getOrNull()

    val torrentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingTorrentCallback
        pendingTorrentCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri, 10 * 1024 * 1024) }) }
        }
    }

    val pluginPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingPluginCallback
        pendingPluginCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri) }) }
        }
    }

    val enginePluginPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingEnginePluginCallback
        pendingEnginePluginCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri, 128 * 1024 * 1024) }) }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val cb = pendingImageCallback
        pendingImageCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri, 32 * 1024 * 1024) }) }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val cb = pendingBackupExportCallback
        pendingBackupExportCallback = null
        if (cb != null && uri != null) {
            cb { jsonContent ->
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(jsonContent.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: error("无法写入所选文件")
                    }
                }
            }
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingBackupImportCallback
        pendingBackupImportCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            input.readBytes().toString(Charsets.UTF_8)
                        } ?: error("无法读取所选文件")
                    }
                }
                cb(res)
            }
        }
    }

    return remember(context) {
        object : PlatformActions {
            override val supportsDynamicColor: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            override val supportsDesktopWallpaperSync: Boolean = true
            override val supportsAppUpdateInstall: Boolean = true
            override val supportsEnginePlugins: Boolean = true
            override val supportsStorageModeSwitch: Boolean = true
            override val supportsBuiltinPlayerToggle: Boolean = true
            override val supportsCellularLimit: Boolean = true
            override val defaultUserAgent: String = "velaDL/0.1 (Android)"

            override fun appFilesDir(): File = context.applicationContext.filesDir
            override fun appCacheDir(): File = context.applicationContext.cacheDir

            override fun copyText(text: String, label: String): Boolean {
                if (text.isBlank()) return false
                val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
                clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
                return true
            }

            override fun readClipboardText(): String? {
                val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
                return cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }

            override fun openUrl(url: String): Boolean = runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)

            override fun hasPublicStorageAccess(): Boolean =
                DownloadTaskManager.hasPublicStorageAccess(context)

            override fun requestPublicStorageAccess() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else if (!hasPublicStorageAccess()) {
                    legacyStorageLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ),
                    )
                } else {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                }
            }

            override fun getPreference(namespace: String, key: String): String? =
                context.getSharedPreferences(namespace, Context.MODE_PRIVATE).getString(key, null)

            override fun putPreference(namespace: String, key: String, value: String?) {
                val editor = context.getSharedPreferences(namespace, Context.MODE_PRIVATE).edit()
                if (value == null) editor.remove(key) else editor.putString(key, value)
                editor.apply()
            }

            override fun pickTorrentFile(onResult: (PickedFile?) -> Unit) {
                pendingTorrentCallback = onResult
                torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*"))
            }

            override fun pickPluginFile(onResult: (PickedFile?) -> Unit) {
                pendingPluginCallback = onResult
                pluginPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }

            override fun pickEnginePluginFile(onResult: (PickedFile?) -> Unit) {
                pendingEnginePluginCallback = onResult
                enginePluginPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }

            override fun pickImageFile(onResult: (PickedFile?) -> Unit) {
                pendingImageCallback = onResult
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }

            override fun pickBackupForExport(
                suggestedName: String,
                onTargetReady: (suspend (String) -> Result<Unit>) -> Unit,
            ) {
                pendingBackupExportCallback = onTargetReady
                backupExportLauncher.launch(suggestedName)
            }

            override fun pickBackupForImport(onResult: (Result<String>?) -> Unit) {
                pendingBackupImportCallback = onResult
                backupImportLauncher.launch(arrayOf("application/json", "*/*"))
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
