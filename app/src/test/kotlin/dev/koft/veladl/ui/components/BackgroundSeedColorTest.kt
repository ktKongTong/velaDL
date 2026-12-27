package dev.koft.veladl.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import dev.koft.veladl.ui.theme.pickSeedColorFromPixels
import dev.koft.veladl.ui.theme.seedColorScheme
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundSeedColorTest {
    private fun solidArgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `pickSeedColorFromPixels extracts dominant colorful color ignoring white background`() {
        val white = solidArgb(248, 248, 248)
        val blue = solidArgb(40, 110, 190)
        // Mostly light background with ~30% strong blue block
        val pixels = IntArray(1000) { if (it < 300) blue else white }
        val seed = pickSeedColorFromPixels(pixels)!!
        val hct = com.materialkolor.hct.Hct.fromInt(seed.toArgb())
        assertTrue("Hue of blue seed should be blue-ish (200..280), got ${hct.hue}", hct.hue in 200.0..280.0)
        assertTrue("Seed chroma should be non-trivial, got ${hct.chroma}", hct.chroma > 25.0)
    }

    @Test
    fun `pickSeedColorFromPixels ignores transparent cutout pixels`() {
        val transparentBlack = 0x00000000
        val orange = solidArgb(210, 110, 75)
        // 80% transparent black + 20% warm terracotta orange (like transparent cutout presets)
        val pixels = IntArray(1000) { if (it < 200) orange else transparentBlack }
        val seed = pickSeedColorFromPixels(pixels)!!
        val hct = com.materialkolor.hct.Hct.fromInt(seed.toArgb())
        assertTrue("Expected orange chroma > 25, got ${hct.chroma}", hct.chroma > 25.0)
        assertTrue("Expected warm hue near 10..65, got ${hct.hue}", hct.hue in 10.0..65.0)
    }

    @Test
    fun `seedColorScheme produces distinct readable light and dark schemes`() {
        val seed = Color(40, 110, 190)
        val light = seedColorScheme(seed, dark = false)
        val dark = seedColorScheme(seed, dark = true)
        assertNotEquals(light.primary, dark.primary)
        // Light surface should be bright and dark surface dark
        assertTrue(light.surface.luminance() > 0.8f)
        assertTrue(dark.surface.luminance() < 0.2f)
    }
}
