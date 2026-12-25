package com.mgp.app.ui.components

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmptyIllustrationTest {

    @Test
    fun `all empty illustrations build valid non-empty vectors`() {
        for (kind in EmptyIllustrationKind.entries) {
            val vector = emptyIllustrationImageVector(kind, lightColorScheme())
            assertTrue("$kind has finite size", vector.viewportWidth > 0f && vector.viewportHeight > 0f)
            val paths = collectPaths(vector.root)
            assertTrue("$kind has paths", paths.size >= 8)
        }
    }

    @Test
    fun `illustration colors follow colorScheme changes instead of fixed hex values`() {
        val warmLight = lightColorScheme(
            primary = Color(0xFFB3261E),
            primaryContainer = Color(0xFFF9DEDC),
            tertiary = Color(0xFF7D5260),
        )
        val coolLight = lightColorScheme(
            primary = Color(0xFF0057B8),
            primaryContainer = Color(0xFFD6E4FF),
            tertiary = Color(0xFF6750A4),
        )
        val dark = darkColorScheme(
            primary = Color(0xFFFFB4AB),
            primaryContainer = Color(0xFF8C1D18),
            tertiary = Color(0xFFEFB8C8),
        )

        for (kind in EmptyIllustrationKind.entries) {
            val warmColors = collectSolidColors(emptyIllustrationImageVector(kind, warmLight).root)
            val coolColors = collectSolidColors(emptyIllustrationImageVector(kind, coolLight).root)
            val darkColors = collectSolidColors(emptyIllustrationImageVector(kind, dark).root)

            assertTrue("$kind uses warm primary", warmColors.contains(Color(0xFFB3261E)))
            assertTrue("$kind uses cool primary", coolColors.contains(Color(0xFF0057B8)))
            assertTrue("$kind uses dark primary", darkColors.contains(Color(0xFFFFB4AB)))
            assertNotEquals(warmColors, coolColors)
            assertNotEquals(warmColors, darkColors)
        }
    }

    @Test
    fun `rebuilding with identical colorScheme produces identical path colors`() {
        val scheme = lightColorScheme(primary = Color(0xFF006A60))
        val a = collectSolidColors(emptyIllustrationImageVector(EmptyIllustrationKind.Download, scheme).root)
        val b = collectSolidColors(emptyIllustrationImageVector(EmptyIllustrationKind.Download, scheme).root)
        assertEquals(a, b)
    }

    private fun collectPaths(group: VectorGroup): List<VectorPath> {
        val out = mutableListOf<VectorPath>()
        fun walk(node: VectorNode) {
            when (node) {
                is VectorPath -> out.add(node)
                is VectorGroup -> node.forEach(::walk)
                else -> Unit
            }
        }
        group.forEach(::walk)
        return out
    }

    private fun collectSolidColors(group: VectorGroup): List<Color> {
        val out = mutableListOf<Color>()
        for (path in collectPaths(group)) {
            (path.fill as? SolidColor)?.let { out.add(it.value) }
            (path.stroke as? SolidColor)?.let { out.add(it.value) }
        }
        return out
    }
}
