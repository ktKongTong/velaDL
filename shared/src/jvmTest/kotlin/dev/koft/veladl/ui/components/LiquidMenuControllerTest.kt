package dev.koft.veladl.ui.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.koft.veladl.ui.components.liquid.LiquidMenuController
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem

class LiquidMenuControllerTest {
    private val anchor = Rect(10f, 20f, 50f, 60f)

    private fun leaf(label: String, onClick: () -> Unit = {}) = LiquidMenuItem(label = label, onClick = onClick)

    @Test
    fun `show resets previous submenu path`() {
        val controller = LiquidMenuController()
        controller.show(anchor, listOf(LiquidMenuItem("A", subItems = listOf(leaf("A1")))))
        controller.pushSubMenu(controller.currentLevelItems.first())
        assertTrue(controller.isShowingSubMenu)

        controller.show(anchor, listOf(leaf("B")))
        assertFalse(controller.isShowingSubMenu)
        assertEquals(listOf("B"), controller.currentLevelItems.map { it.label })
    }

    @Test
    fun `push and pop navigate nested levels`() {
        val controller = LiquidMenuController()
        val deepLeaf = leaf("Deep")
        val level2 = LiquidMenuItem("布局", subItems = listOf(leaf("宽松"), leaf("标准")))
        val level1 = LiquidMenuItem("风格", subItems = listOf(level2, LiquidMenuItem("更多", subItems = listOf(deepLeaf))))
        controller.show(anchor, listOf(level1, leaf("排序")))

        assertEquals(2, controller.currentLevelItems.size)
        assertFalse(controller.popLevel())

        controller.pushSubMenu(level1)
        assertTrue(controller.isShowingSubMenu)
        assertEquals("风格", controller.path.last())

        controller.pushSubMenu(controller.currentLevelItems.last())
        assertEquals("更多", controller.path.last())
        assertEquals(listOf("Deep"), controller.currentLevelItems.map { it.label })

        assertTrue(controller.popLevel())
        assertEquals("风格", controller.path.last())
        assertTrue(controller.popLevel())
        assertFalse(controller.isShowingSubMenu)
        assertFalse(controller.popLevel())
        // Popping root does not dismiss the menu
        assertTrue(controller.activeRequest != null)
    }

    @Test
    fun `handleBack pops sub level first and dismisses on root`() {
        val controller = LiquidMenuController()
        val sub = LiquidMenuItem("排序", subItems = listOf(leaf("大小"), leaf("时间")))
        controller.show(anchor, listOf(sub))
        controller.pushSubMenu(sub)

        assertTrue(controller.handleBack())
        assertFalse(controller.isShowingSubMenu)
        assertTrue(controller.activeRequest != null)

        assertTrue(controller.handleBack())
        assertNull(controller.activeRequest)
        assertTrue(controller.path.isEmpty())
    }

    @Test
    fun `pushSubMenu ignores leaf items`() {
        val controller = LiquidMenuController()
        controller.show(anchor, listOf(leaf("只有叶子")))
        controller.pushSubMenu(leaf("非子菜单"))
        assertFalse(controller.isShowingSubMenu)
    }
}
