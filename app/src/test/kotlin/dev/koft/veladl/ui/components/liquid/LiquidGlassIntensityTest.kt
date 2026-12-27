package dev.koft.veladl.ui.components.liquid

import androidx.compose.ui.unit.dp
import dev.koft.veladl.ui.theme.LiquidGlassIntensity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassIntensityTest {

    @Test
    fun `presets increase monotonically from weak to strong for both top and bottom glass`() {
        val w = LiquidGlassIntensity.WEAK.style
        val m = LiquidGlassIntensity.MEDIUM.style
        val s = LiquidGlassIntensity.STRONG.style

        assertTrue(w.blurRadius < m.blurRadius && m.blurRadius < s.blurRadius)
        assertTrue(w.refractionHeight < m.refractionHeight && m.refractionHeight < s.refractionHeight)
        assertTrue(w.refractionAmount < m.refractionAmount && m.refractionAmount < s.refractionAmount)
        assertTrue(w.highlightAlpha <= m.highlightAlpha && m.highlightAlpha <= s.highlightAlpha)
        assertTrue(w.shadowAlpha <= m.shadowAlpha && m.shadowAlpha <= s.shadowAlpha)
        assertTrue(w.surfaceOverlayAlpha <= m.surfaceOverlayAlpha && m.surfaceOverlayAlpha < s.surfaceOverlayAlpha)
        assertTrue(w.toggleLensScale < m.toggleLensScale && m.toggleLensScale < s.toggleLensScale)

        assertTrue(w.tabBlurRadius < m.tabBlurRadius && m.tabBlurRadius < s.tabBlurRadius)
        assertTrue(w.tabScrimAlpha < m.tabScrimAlpha && m.tabScrimAlpha < s.tabScrimAlpha)
        assertTrue(w.tabHighlightAlpha < m.tabHighlightAlpha && m.tabHighlightAlpha < s.tabHighlightAlpha)
        assertTrue(w.tabShadowAlpha < m.tabShadowAlpha && m.tabShadowAlpha < s.tabShadowAlpha)
    }

    @Test
    fun `MEDIUM preset matches original top liquid glass parameters`() {
        val m = LiquidGlassIntensity.MEDIUM.style
        assertEquals(2.dp, m.blurRadius)
        assertEquals(12.dp, m.refractionHeight)
        assertEquals(24.dp, m.refractionAmount)
        assertEquals(1f, m.highlightAlpha)
        assertEquals(1f, m.shadowAlpha)
        assertEquals(0f, m.surfaceOverlayAlpha)
        assertEquals(1f, m.toggleLensScale)
    }

    @Test
    fun `fromId resolves persisted ids and falls back to MEDIUM for unknown or null`() {
        assertEquals(LiquidGlassIntensity.WEAK, LiquidGlassIntensity.fromId("weak"))
        assertEquals(LiquidGlassIntensity.MEDIUM, LiquidGlassIntensity.fromId("medium"))
        assertEquals(LiquidGlassIntensity.STRONG, LiquidGlassIntensity.fromId("strong"))
        assertEquals(LiquidGlassIntensity.MEDIUM, LiquidGlassIntensity.fromId(null))
        assertEquals(LiquidGlassIntensity.MEDIUM, LiquidGlassIntensity.fromId("bogus"))
    }

    @Test
    fun `default style exposed by store matches MEDIUM preset`() {
        assertEquals(LiquidGlassIntensity.MEDIUM, LiquidGlassIntensity.default)
    }
}
