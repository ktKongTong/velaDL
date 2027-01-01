package dev.koft.veladl.ui.platform

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import java.io.File

data class PickedFile(
    val name: String,
    val bytes: ByteArray,
    val uriString: String? = null,
)

/**
 * Optional shader hook for the Liquid Glass interactive press highlight.
 * Returns null on platforms/OS versions where runtime shaders are unavailable; callers fall back
 * to the uniform additive white highlight overlay.
 */
interface PlatformHighlightShader {
    fun buildBrush(
        width: Float,
        height: Float,
        color: Color,
        radius: Float,
        positionX: Float,
        positionY: Float,
    ): ShaderBrush
}

/**
 * Cross-platform pending link / torrent input delivered from OS intents or desktop file drops.
 */
sealed interface PlatformIncomingInput {
    data class Magnet(val uri: String, val nonce: Long = System.nanoTime()) : PlatformIncomingInput
    data class TorrentBytes(val name: String, val bytes: ByteArray, val uriString: String? = null, val nonce: Long = System.nanoTime()) : PlatformIncomingInput
    data class RemoteTorrent(val url: String, val nonce: Long = System.nanoTime()) : PlatformIncomingInput
    data class RawLinkInput(val text: String, val nonce: Long = System.nanoTime()) : PlatformIncomingInput
}

/**
 * Lightweight UI-side platform capability flags and interaction hooks (file pickers, clipboard,
 * storage permissions, OS directories). Provided via [LocalPlatformActions].
 */
interface PlatformActions {
    val supportsDynamicColor: Boolean
    val supportsDesktopWallpaperSync: Boolean
    val supportsAppUpdateInstall: Boolean
    val supportsEnginePlugins: Boolean
    val supportsStorageModeSwitch: Boolean
    val supportsBuiltinPlayerToggle: Boolean
    val supportsCellularLimit: Boolean
    val defaultUserAgent: String

    fun appFilesDir(): File
    fun appCacheDir(): File

    fun copyText(text: String, label: String = "velaDL"): Boolean
    fun readClipboardText(): String?
    fun openUrl(url: String): Boolean

    fun hasPublicStorageAccess(): Boolean
    fun requestPublicStorageAccess()

    fun getPreference(namespace: String, key: String): String?
    fun putPreference(namespace: String, key: String, value: String?)

    fun pickTorrentFile(onResult: (PickedFile?) -> Unit)
    fun pickPluginFile(onResult: (PickedFile?) -> Unit)
    fun pickEnginePluginFile(onResult: (PickedFile?) -> Unit)
    fun pickImageFile(onResult: (PickedFile?) -> Unit)
    fun pickBackupForExport(suggestedName: String, onTargetReady: (suspend (String) -> Result<Unit>) -> Unit)
    fun pickBackupForImport(onResult: (Result<String>?) -> Unit)
}

val LocalPlatformActions = staticCompositionLocalOf<PlatformActions> {
    error("LocalPlatformActions must be provided by the host platform")
}

/**
 * Minimal storage bridge used by [dev.koft.veladl.ui.theme.ThemePresetStore] so theme presets,
 * wallpaper dimming, Liquid Glass intensity, and seed-color extraction behave identically on
 * Android and Desktop.
 */
interface PlatformThemeBackend {
    fun loadInitial(): Map<String, Any?>
    fun putString(key: String, value: String?)
    fun putFloat(key: String, value: Float?)
    fun putInt(key: String, value: Int?)
    fun putBoolean(key: String, value: Boolean?)
    fun filesDir(): File
    val supportsDynamicColor: Boolean
    val supportsDesktopWallpaperSync: Boolean
    fun syncDesktopWallpaperIfNeeded(
        force: Boolean,
        lastWallpaperId: Int,
        destFile: File,
        thumbFile: File,
    ): DesktopWallpaperSyncResult?
    fun dynamicColorSchemeOrNull(dark: Boolean): androidx.compose.material3.ColorScheme?
    fun isSystemDark(): Boolean
}

data class DesktopWallpaperSyncResult(
    val wallpaperId: Int,
    val destFile: File,
    val thumbFile: File,
)
