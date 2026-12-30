package dev.koft.veladl.data.plugin

import dev.koft.veladl.domain.model.SearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginSourceOrderingTest {

    @Test
    fun `sortSources applies preferred order, ignores stale ids, deduplicates, and appends new plugins`() {
        val sources = listOf(
            SearchSource(id = "a", name = "A", enabled = true),
            SearchSource(id = "b", name = "B", enabled = true),
            SearchSource(id = "c", name = "C", enabled = false),
            SearchSource(id = "d", name = "D", enabled = true),
        )

        val sorted = PluginRegistry.sortSources(
            sources = sources,
            preferredOrder = listOf("c", "removed", "c", "a"),
        )
        assertEquals(listOf("c", "a", "b", "d"), sorted.map { it.id })

        // Empty preferred order preserves original sequence.
        assertEquals(
            listOf("a", "b", "c", "d"),
            PluginRegistry.sortSources(sources, emptyList()).map { it.id },
        )
    }

    @Test
    fun `reorderItems moves element cleanly and ignores invalid or noop indices`() {
        val ids = listOf("a", "b", "c", "d")

        assertEquals(listOf("b", "c", "a", "d"), PluginRegistry.reorderItems(ids, 0, 2))
        assertEquals(listOf("c", "a", "b", "d"), PluginRegistry.reorderItems(ids, 2, 0))
        assertEquals(listOf("a", "c", "b", "d"), PluginRegistry.reorderItems(ids, 1, 2))
        assertEquals(ids, PluginRegistry.reorderItems(ids, 1, 1))
        assertEquals(ids, PluginRegistry.reorderItems(ids, -1, 2))
        assertEquals(ids, PluginRegistry.reorderItems(ids, 1, 10))
    }

    @Test
    fun `resolveEffectiveSearchSourceId prefers session then saved then first enabled source`() {
        val enabled = listOf("nyaa", "mikan", "torznab::1")

        assertNull(PluginRegistry.resolveEffectiveSearchSourceId(emptyList(), "nyaa", "mikan"))
        assertEquals("mikan", PluginRegistry.resolveEffectiveSearchSourceId(enabled, "mikan", "nyaa"))
        assertEquals("torznab::1", PluginRegistry.resolveEffectiveSearchSourceId(enabled, null, "torznab::1"))
        assertEquals("torznab::1", PluginRegistry.resolveEffectiveSearchSourceId(enabled, "disabled", "torznab::1"))
        assertEquals("nyaa", PluginRegistry.resolveEffectiveSearchSourceId(enabled, "disabled", "removed"))
        assertEquals("nyaa", PluginRegistry.resolveEffectiveSearchSourceId(enabled, null, ""))
    }
}
