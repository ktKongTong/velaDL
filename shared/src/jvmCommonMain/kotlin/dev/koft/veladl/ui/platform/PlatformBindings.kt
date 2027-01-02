package dev.koft.veladl.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import dev.koft.veladl.domain.model.ScraperProviderKey
import java.io.File

@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)

@Composable
expect fun PlatformSystemBarsEffect(darkTheme: Boolean)

expect fun platformCreateHighlightShader(): PlatformHighlightShader?

expect fun platformDecodeImageBitmap(bytes: ByteArray, maxTargetPx: Int = 0): ImageBitmap?

expect fun platformDecodeImageFile(file: File, maxTargetPx: Int = 0): ImageBitmap?

expect fun platformDecodeThumbnailFile(file: File): ImageBitmap?

expect fun platformDecodePixelsForQuantize(file: File, maxDim: Int = 128): IntArray?

expect fun platformDecodePixelsForQuantize(bytes: ByteArray, maxDim: Int = 128): IntArray?

expect fun platformWriteThumbnailPng(sourceFile: File, maxDim: Int, outFile: File): Boolean

@Composable
expect fun platformPresetBackgroundPainter(id: String): Painter?

expect fun platformReadPresetBackgroundBytes(id: String): ByteArray?

@Composable
expect fun platformScraperProviderPainter(key: ScraperProviderKey): Painter?

@Composable
expect fun platformAppIconPainter(): Painter?

expect fun platformAppIconBackgroundColor(): Color

expect fun platformCreateDefaultThemeBackend(): PlatformThemeBackend
