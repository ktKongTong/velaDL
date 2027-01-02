package dev.koft.veladl.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetVariant
import dev.koft.veladl.ui.components.InlinePaneHost
import dev.koft.veladl.ui.components.LocalInlinePaneHost
import dev.koft.veladl.ui.components.LocalRightSideSheetHost
import dev.koft.veladl.ui.components.RightSideSheetHost
import dev.koft.veladl.ui.components.RightSideSheetOverlay
import dev.koft.veladl.ui.components.liquid.computeLiquidMenuOffset
import dev.koft.veladl.ui.components.liquid.computeLiquidMenuWidthDp
import dev.koft.veladl.ui.platform.DesktopThemeBackend
import dev.koft.veladl.ui.platform.DesktopThemeBackendHolder
import dev.koft.veladl.ui.platform.LocalVelaWindowSizeClass
import dev.koft.veladl.ui.platform.VelaWindowSizeClass
import dev.koft.veladl.ui.platform.platformCreateHighlightShader
import dev.koft.veladl.ui.platform.platformDecodeImageBitmap
import dev.koft.veladl.ui.platform.platformDecodePixelsForQuantize
import dev.koft.veladl.ui.platform.platformReadPresetBackgroundBytes
import dev.koft.veladl.ui.screens.search.SearchResultsList
import dev.koft.veladl.ui.screens.settings.CustomBackgroundDialog
import dev.koft.veladl.ui.screens.settings.DOWNLOAD_RATE_STEPS
import dev.koft.veladl.ui.screens.settings.RateLimitSliderSheet
import dev.koft.veladl.ui.screens.settings.UPLOAD_RATE_STEPS
import dev.koft.veladl.ui.theme.LiquidGlassIntensity
import dev.koft.veladl.ui.theme.ThemePresetStore
import dev.koft.veladl.ui.theme.VelaPresetBackground
import dev.koft.veladl.ui.theme.VelaTheme
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopUiAndShaderTest {
    private val snapshotDir = File("build/reports/ui-snapshots").apply { mkdirs() }

    private fun withDesktopTheme(block: (File) -> Unit) {
        val tempDir = Files.createTempDirectory("vela-ui-test-").toFile()
        val prev = DesktopThemeBackendHolder.backend
        try {
            DesktopThemeBackend(tempDir)
            block(tempDir)
        } finally {
            DesktopThemeBackendHolder.backend = prev
            tempDir.deleteRecursively()
        }
    }

    private fun savePng(image: Image, name: String) {
        val encoded = image.encodeToData(EncodedImageFormat.PNG, 100)
        assertNotNull("Failed to encode PNG for $name", encoded)
        encoded!!.use { data ->
            File(snapshotDir, name).writeBytes(data.bytes)
        }
    }

    @Test
    fun highlightShaderCompilesRendersPixelsAndHandlesEdgeCases() {
        val shader = platformCreateHighlightShader()
        assertNotNull("Skiko RuntimeEffect highlight shader must compile on Desktop", shader)

        val scene = ImageComposeScene(width = 240, height = 100, density = Density(1f)) {
            Canvas(modifier = Modifier.fillMaxSize().background(Color(0xFF101218))) {
                val brush = shader!!.buildBrush(
                    width = size.width,
                    height = size.height,
                    color = Color.White.copy(alpha = 0.6f),
                    radius = size.minDimension * 1.2f,
                    positionX = size.width * 0.5f,
                    positionY = size.height * 0.5f,
                )
                drawRect(brush = brush, blendMode = BlendMode.Plus)
            }
        }
        try {
            val img = scene.render(nanoTime = 0L)
            try {
                savePng(img, "highlight-shader.png")
                val bytes = img.encodeToData(EncodedImageFormat.PNG, 100)!!.use { it.bytes }
                val pixels = platformDecodePixelsForQuantize(bytes, maxDim = 240)
                assertNotNull(pixels)
                val center = pixels!![(img.height / 2) * img.width + (img.width / 2)]
                val corner = pixels[0]
                val centerRed = (center shr 16) and 0xFF
                val cornerRed = (corner shr 16) and 0xFF
                assertTrue(
                    "Highlight center brightness ($centerRed) should exceed corner ($cornerRed)",
                    centerRed > cornerRed + 20,
                )
            } finally {
                img.close()
            }

            // Edge-case stress: draw zero size, zero radius, out-of-bounds position, and repeated frames.
            val edgeScene = ImageComposeScene(width = 120, height = 60, density = Density(1f)) {
                Canvas(modifier = Modifier.fillMaxSize().background(Color(0xFF101218))) {
                    drawRect(
                        brush = shader!!.buildBrush(0f, 0f, Color.White, 0f, 0f, 0f),
                        blendMode = BlendMode.Plus,
                    )
                    drawRect(
                        brush = shader.buildBrush(size.width, size.height, Color.Cyan, 10f, -50f, 999f),
                        blendMode = BlendMode.Plus,
                    )
                }
            }
            try {
                repeat(20) { i ->
                    scene.render(nanoTime = i * 16_000_000L).close()
                    edgeScene.render(nanoTime = i * 16_000_000L).close()
                }
            } finally {
                edgeScene.close()
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun allPresetBackgroundsDecodeAndQuantize() {
        VelaPresetBackground.entries.forEach { preset ->
            val bytes = platformReadPresetBackgroundBytes(preset.id)
            assertNotNull("Missing preset background resource: ${preset.id}", bytes)
            val bmp = platformDecodeImageBitmap(bytes!!, maxTargetPx = 512)
            assertNotNull("Failed to decode preset image: ${preset.id}", bmp)
            val pixels = platformDecodePixelsForQuantize(bytes, maxDim = 128)
            assertNotNull("Failed to quantize preset image: ${preset.id}", pixels)
            assertTrue("Preset ${preset.id} returned empty pixels", pixels!!.isNotEmpty())
        }
    }

    @Test
    fun applyPresetBackgroundUpdatesStoreAndThumbnail() = withDesktopTheme {
        val preset = VelaPresetBackground.entries.first()
        val ok = kotlinx.coroutines.runBlocking {
            ThemePresetStore.applyPresetBackground(preset)
        }
        assertTrue("Expected applyPresetBackground(${preset.id}) to succeed", ok)
        assertEquals(preset.id, ThemePresetStore.selectedPresetBackgroundId.value)
        assertNotNull("Expected wallpaperBitmap after applying preset", ThemePresetStore.wallpaperBitmap.value)
        assertNotNull("Expected extracted seed color after applying preset", ThemePresetStore.backgroundSeedColor.value)
    }

    @Test
    fun customBackgroundDialogRendersInRightSideSheetOnExpandedWindow() = withDesktopTheme {
        ThemePresetStore.selectLiquidIntensity(LiquidGlassIntensity.STRONG)
        val scene = ImageComposeScene(width = 1200, height = 800, density = Density(1f)) {
            VelaTheme(darkTheme = false, dynamicColor = false) {
                val host = remember { RightSideSheetHost() }
                CompositionLocalProvider(
                    LocalVelaWindowSizeClass provides VelaWindowSizeClass.Expanded,
                    LocalRightSideSheetHost provides host,
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF2F4F8))) {
                        CustomBackgroundDialog(
                            hasBackground = false,
                            followDesktop = false,
                            selectedPresetId = VelaPresetBackground.entries.first().id,
                            dim = 0.5f,
                            onPickImage = {},
                            onSelectPreset = {},
                            onFollowDesktopChange = {},
                            onDimChange = {},
                            onClear = {},
                            onDismiss = {},
                        )
                        RightSideSheetOverlay(host = host, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            // Render multiple frames so enter animation + preset WebP decode settle.
            var last: Image? = null
            for (i in 0..8) {
                last?.close()
                last = scene.render(nanoTime = i * 60_000_000L)
            }
            assertNotNull(last)
            savePng(last!!, "right-side-sheet-background.png")
            assertEquals(1200, last.width)
            assertEquals(800, last.height)
            last.close()
        } finally {
            scene.close()
        }
    }

    @Test
    fun searchResultsListErrorStateRendersWithoutCrashing() = withDesktopTheme {
        val scene = ImageComposeScene(width = 1000, height = 720, density = Density(1f)) {
            VelaTheme(darkTheme = true, dynamicColor = false) {
                val listState = rememberLazyListState()
                CompositionLocalProvider(
                    LocalVelaWindowSizeClass provides VelaWindowSizeClass.Expanded,
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF121318))) {
                        SearchResultsList(
                            listState = listState,
                            topPadding = 72.dp,
                            bottomPadding = 24.dp,
                            needsStoragePermChip = false,
                            showInlineHistory = false,
                            history = emptyList(),
                            hasSearched = true,
                            sourceErrors = listOf("javbus_api: HTTP 502 Bad Gateway"),
                            results = emptyList(),
                            resolvedMedia = emptyMap(),
                            enqueuingResultIds = emptySet(),
                            isLoadingMore = false,
                            hasMore = false,
                            loadMoreError = null,
                            isResultInTasks = { false },
                            onNavigateToSettings = {},
                            onSelectHistory = {},
                            onRemoveHistory = {},
                            onClearHistory = {},
                            onCardClick = { _, _ -> },
                            onCardLongClick = { _, _ -> },
                            onCtaClick = { _, _, _ -> },
                            onRetryLoadMore = {},
                        )
                    }
                }
            }
        }
        try {
            // Advance past PrismEmptyState's 480ms entrance animation so the illustration is visible.
            var last: Image? = null
            for (i in 0..10) {
                last?.close()
                last = scene.render(nanoTime = i * 60_000_000L)
            }
            savePng(last!!, "search-error-state.png")
            last.close()
        } finally {
            scene.close()
        }
    }

    @Test
    fun appBottomSheetImmersiveDetailVariantRendersInHost() = withDesktopTheme {
        var hostCount = 0
        val scene = ImageComposeScene(width = 1200, height = 800, density = Density(1f)) {
            VelaTheme(darkTheme = false, dynamicColor = false) {
                val host = remember { RightSideSheetHost() }
                hostCount = host.entries.size
                CompositionLocalProvider(
                    LocalVelaWindowSizeClass provides VelaWindowSizeClass.Expanded,
                    LocalRightSideSheetHost provides host,
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFFECEFF4))) {
                        AppBottomSheet(
                            onDismissRequest = {},
                            variant = AppSheetVariant.ImmersiveDetail,
                            title = "详情预览",
                        ) {
                            Box(modifier = Modifier.fillMaxSize())
                        }
                        RightSideSheetOverlay(host = host, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            scene.render(nanoTime = 0L).close()
            scene.render(nanoTime = 16_000_000L).close()
            assertEquals("Expected one RightSideSheet entry mounted in host", 1, hostCount)
        } finally {
            scene.close()
        }
    }

    @Test
    fun rightSideSheetAnimatesEnterAndExitBeforeRemoval() = withDesktopTheme {
        val host = RightSideSheetHost()
        val show = androidx.compose.runtime.mutableStateOf(true)
        val scene = ImageComposeScene(width = 1200, height = 800, density = Density(1f)) {
            VelaTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalVelaWindowSizeClass provides VelaWindowSizeClass.Medium,
                    LocalRightSideSheetHost provides host,
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF2F4F8))) {
                        if (show.value) {
                            AppBottomSheet(
                                onDismissRequest = { show.value = false },
                                title = "动画验证",
                            ) {
                                Box(modifier = Modifier.fillMaxSize().background(Color(0xFF2255AA)))
                            }
                        }
                        RightSideSheetOverlay(host = host, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            val frame0 = scene.render(nanoTime = 0L)
            assertEquals(1, host.entries.size)
            assertTrue("Entry should start animating from hidden", host.entries.first().visibleState.targetState)
            frame0.close()

            for (i in 1..10) {
                scene.render(nanoTime = i * 40_000_000L).close()
            }
            assertTrue("Entry should settle visible after enter animation", host.entries.first().visibleState.currentState)

            // Trigger dismiss: entry must stay mounted during exit transition before final removal.
            show.value = false
            scene.render(nanoTime = 450_000_000L).close()
            assertEquals("Entry must remain in host while exit animation runs", 1, host.entries.size)
            assertTrue("Entry targetState must become false on dismiss", !host.entries.first().visibleState.targetState)

            for (i in 1..12) {
                scene.render(nanoTime = 450_000_000L + i * 40_000_000L).close()
            }
            assertEquals("Entry must be removed after exit animation settles", 0, host.entries.size)
        } finally {
            scene.close()
        }
    }

    @Test
    fun settingsPanelUsesInlinePaneHostInsteadOfRightSideSheetOnExpanded() = withDesktopTheme {
        val sideHost = RightSideSheetHost()
        val inlineHost = InlinePaneHost()
        val scene = ImageComposeScene(width = 1200, height = 800, density = Density(1f)) {
            VelaTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalVelaWindowSizeClass provides VelaWindowSizeClass.Expanded,
                    LocalRightSideSheetHost provides sideHost,
                    LocalInlinePaneHost provides inlineHost,
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF2F4F8))) {
                        CustomBackgroundDialog(
                            hasBackground = false,
                            followDesktop = false,
                            selectedPresetId = VelaPresetBackground.entries.first().id,
                            dim = 0.5f,
                            onPickImage = {},
                            onSelectPreset = {},
                            onFollowDesktopChange = {},
                            onDimChange = {},
                            onClear = {},
                            onDismiss = {},
                        )
                        inlineHost.current?.renderer?.invoke()
                    }
                }
            }
        }
        try {
            scene.render(nanoTime = 0L).close()
            val img = scene.render(nanoTime = 16_000_000L)
            assertNotNull("Inline pane must hold active settings panel", inlineHost.current)
            assertEquals("RightSideSheetHost must stay empty when inline pane is active", 0, sideHost.entries.size)
            savePng(img, "inline-pane-background.png")
            img.close()
        } finally {
            scene.close()
        }
    }

    @Test
    fun discreteLimitSliderSheetHandlesShrinkingLabelsWithoutIndexOutOfBounds() = withDesktopTheme {
        val useShortList = androidx.compose.runtime.mutableStateOf(false)
        val scene = ImageComposeScene(width = 1200, height = 800, density = Density(1f)) {
            VelaTheme(darkTheme = false, dynamicColor = false) {
                val sideHost = remember { RightSideSheetHost() }
                CompositionLocalProvider(
                    LocalVelaWindowSizeClass provides VelaWindowSizeClass.Expanded,
                    LocalRightSideSheetHost provides sideHost,
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF2F4F8))) {
                        if (!useShortList.value) {
                            RateLimitSliderSheet(
                                title = "下载限速",
                                currentKbps = DOWNLOAD_RATE_STEPS.last().kbps,
                                steps = DOWNLOAD_RATE_STEPS,
                                onSelect = {},
                                onDismiss = {},
                            )
                        } else {
                            RateLimitSliderSheet(
                                title = "上传限速",
                                currentKbps = UPLOAD_RATE_STEPS.last().kbps,
                                steps = UPLOAD_RATE_STEPS,
                                onSelect = {},
                                onDismiss = {},
                            )
                        }
                        RightSideSheetOverlay(host = sideHost, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            for (i in 0..4) {
                scene.render(nanoTime = i * 40_000_000L).close()
            }
            useShortList.value = true
            for (i in 5..12) {
                scene.render(nanoTime = i * 40_000_000L).close()
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun liquidMenuMatchAnchorWidthConvertsPixelsToDpOnHighDensityDisplays() {
        // A 360dp row is 720px on 2x macOS Retina and 1080px on 3x Android phones.
        val retinaWidth = computeLiquidMenuWidthDp(anchorWidthPx = 720f, maxWidthPx = 2360, density = 2f)
        val phoneWidth = computeLiquidMenuWidthDp(anchorWidthPx = 1080f, maxWidthPx = 1200, density = 3f)
        assertEquals(360f * 0.86f, retinaWidth.value, 0.5f)
        assertEquals(360f * 0.86f, phoneWidth.value, 0.5f)

        // Narrow viewport must not throw from coerceIn when 92% width < 180dp.
        val narrowWidth = computeLiquidMenuWidthDp(anchorWidthPx = 100f, maxWidthPx = 150, density = 1f)
        assertEquals(180f, narrowWidth.value, 0.1f)
    }

    @Test
    fun liquidMenuOffsetTranslatesProperlyInsideOffsetSideSheet() {
        // RightSideSheet starts at x = 1480px (width 880px); anchor in root is [1520..2240, 120..200].
        val rootAnchor = Rect(left = 1520f, top = 120f, right = 2240f, bottom = 200f)
        val localAnchor = rootAnchor.translate(-1480f, 0f)
        val offset = computeLiquidMenuOffset(
            anchor = localAnchor,
            menuWidthPx = 440,
            menuHeightPx = 260,
            maxWidthPx = 880,
            maxHeightPx = 1560,
            marginPx = 32,
            gapPx = 12,
            bottomGuardPx = 0,
            alignEnd = true,
        )
        // Expected: local right (760) - menuWidth (440) = 320, y = local bottom (200) + gap (12) = 212.
        assertEquals(IntOffset(320, 212), offset)
    }
}
