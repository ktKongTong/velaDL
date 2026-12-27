package dev.koft.veladl.ui.components

import dev.koft.veladl.domain.plugin.PluginFilterFieldSpec
import dev.koft.veladl.domain.plugin.PluginFilterOption
import dev.koft.veladl.domain.plugin.PluginFilterState
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.ui.screens.search.buildPluginFilterMenuItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginFilterMenuItemsTest {
    private val manifest = PluginManifest(
        id = "demo",
        name = "Demo",
        filters = listOf(
            PluginFilterFieldSpec(
                id = "resolution",
                label = "分辨率",
                type = "segmented_single",
                allLabel = "全部",
                options = listOf(
                    PluginFilterOption(value = "1080p", label = "1080P"),
                    PluginFilterOption(value = "2160p", label = "4K"),
                ),
            ),
            PluginFilterFieldSpec(
                id = "codec",
                label = "编码",
                type = "segmented_multi",
                options = listOf(
                    PluginFilterOption(value = "x265", label = "HEVC"),
                    PluginFilterOption(value = "x264", label = "AVC"),
                ),
            ),
            PluginFilterFieldSpec(
                id = "sub",
                label = "仅中字",
                type = "switch",
            ),
        ),
    )

    @Test
    fun `single choice builds drill-in submenu with all option`() {
        var current = PluginFilterState(singleValues = mapOf("resolution" to "2160p"))
        var selectedValue: String? = "init"
        val items = buildPluginFilterMenuItems(
            manifest = manifest,
            allPluginItems = emptyList(),
            filterStateProvider = { current },
            onSelectSingle = { _, v -> selectedValue = v },
            onToggleMulti = { _, _ -> },
            onToggleSwitch = {},
        )

        val res = items.first()
        assertEquals("分辨率", res.label)
        assertTrue(res.hasSubMenu)
        assertEquals(3, res.subItems.size)
        assertEquals("全部", res.subItems[0].label)
        assertFalse(res.subItems[0].selectedProvider!!.invoke())
        assertTrue(res.subItems[2].selectedProvider!!.invoke())
        assertFalse(res.subItems[1].selectedProvider!!.invoke())

        // Selecting "全部" passes null and keeps state live for checkmark refresh
        res.subItems[0].onClick()
        assertNull(selectedValue)

        // Switching external state flips the selected checkmarks
        current = PluginFilterState()
        assertTrue(res.subItems[0].selectedProvider!!.invoke())
        assertFalse(res.subItems[2].selectedProvider!!.invoke())
    }

    @Test
    fun `multi choice and switch are keepsOpen with live checkmarks`() {
        var current = PluginFilterState(multiValues = mapOf("codec" to setOf("x265")), toggleValues = setOf("sub"))
        var toggledCodec: String? = null
        var switchCount = 0
        val items = buildPluginFilterMenuItems(
            manifest = manifest,
            allPluginItems = emptyList(),
            filterStateProvider = { current },
            onSelectSingle = { _, _ -> },
            onToggleMulti = { _, v -> toggledCodec = v },
            onToggleSwitch = { switchCount++ },
        )

        val codec = items[1]
        assertTrue(codec.hasSubMenu)
        assertTrue(codec.subItems[0].keepsOpen)
        assertTrue(codec.subItems[0].selectedProvider!!.invoke())
        assertFalse(codec.subItems[1].selectedProvider!!.invoke())
        codec.subItems[1].onClick()
        assertEquals("x264", toggledCodec)

        current = current.toggleMulti("codec", "x264")
        assertTrue(codec.subItems[1].selectedProvider!!.invoke())

        val switchItem = items[2]
        assertFalse(switchItem.hasSubMenu)
        assertTrue(switchItem.keepsOpen)
        assertTrue(switchItem.selectedProvider!!.invoke())
        switchItem.onClick()
        assertEquals(1, switchCount)
    }
}
