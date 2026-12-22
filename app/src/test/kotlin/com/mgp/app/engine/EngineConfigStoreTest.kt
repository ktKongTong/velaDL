package com.mgp.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineConfigStoreTest {

    @Test
    fun `settings remain isolated across engine namespaces`() {
        val store = EngineConfigStore.EMPTY
            .withInt(EngineId.LIBTORRENT, EngineSettingKeys.MAX_CONNECTIONS, 800)
            .withBoolean(EngineId.LIBTORRENT, EngineSettingKeys.PREFER_TCP_SPEED, true)
            .withStringListExample()
            .withInt(EngineId.ANACROLIX, EngineSettingKeys.MAX_CONNECTIONS, 250)
            .withBoolean(EngineId.ANACROLIX, EngineSettingKeys.ENABLE_UTP, true)
            .withValue("external", "token_mode", "cloud")

        // Updating anacrolix must not clobber libtorrent settings
        val afterSwitch = store
            .withInt("ANACROLIX", EngineSettingKeys.MAX_CONNECTIONS, 400)
            .withBoolean("libtorrent", EngineSettingKeys.PREFER_TCP_SPEED, false)

        assertEquals(800, afterSwitch.getInt(EngineId.LIBTORRENT, EngineSettingKeys.MAX_CONNECTIONS))
        assertFalse(afterSwitch.getBoolean(EngineId.LIBTORRENT, EngineSettingKeys.PREFER_TCP_SPEED))
        assertEquals(400, afterSwitch.getInt(EngineId.ANACROLIX, EngineSettingKeys.MAX_CONNECTIONS))
        assertTrue(afterSwitch.getBoolean(EngineId.ANACROLIX, EngineSettingKeys.ENABLE_UTP))
        assertEquals("cloud", afterSwitch.getString("external", "token_mode"))
        assertEquals(
            setOf("libtorrent", "anacrolix", "external"),
            afterSwitch.knownEngineIds(),
        )
    }

    @Test
    fun `json round-trip preserves all engine namespaces and typed values`() {
        val original = EngineConfigStore.EMPTY
            .withInt(EngineId.LIBTORRENT, EngineSettingKeys.MAX_CONNECTIONS, 600)
            .withLong(EngineId.LIBTORRENT, "cache_bytes", 1_048_576_000L)
            .withBoolean(EngineId.LIBTORRENT, EngineSettingKeys.FORCE_ENCRYPTION, true)
            .withList(
                EngineId.LIBTORRENT,
                EngineSettingKeys.DHT_BOOTSTRAP_NODES,
                listOf("router.bittorrent.com:6881", "router.silotis.us:6881"),
            )
            .withValue(EngineId.ANACROLIX, EngineSettingKeys.CLOUD_SEED_BASE_URL, "https://cdn.example.com")

        val json = original.toJson()
        val restored = EngineConfigStore.fromJson(json)

        assertEquals(original, restored)
        assertEquals(600, restored.getInt(EngineId.LIBTORRENT, EngineSettingKeys.MAX_CONNECTIONS))
        assertEquals(1_048_576_000L, restored.getLong(EngineId.LIBTORRENT, "cache_bytes"))
        assertTrue(restored.getBoolean(EngineId.LIBTORRENT, EngineSettingKeys.FORCE_ENCRYPTION))
        assertEquals(
            listOf("router.bittorrent.com:6881", "router.silotis.us:6881"),
            restored.getList(EngineId.LIBTORRENT, EngineSettingKeys.DHT_BOOTSTRAP_NODES),
        )
        assertEquals(
            "https://cdn.example.com",
            restored.getString(EngineId.ANACROLIX, EngineSettingKeys.CLOUD_SEED_BASE_URL),
        )
    }

    @Test
    fun `blank and invalid json fall back safely with fromJsonOrEmpty`() {
        assertEquals(EngineConfigStore.EMPTY, EngineConfigStore.fromJson(""))
        assertEquals(EngineConfigStore.EMPTY, EngineConfigStore.fromJsonOrEmpty("{not valid json"))
    }

    @Test
    fun `removing key or namespace cleans up empty maps without affecting other engines`() {
        val store = EngineConfigStore.EMPTY
            .withValue(EngineId.LIBTORRENT, "a", "1")
            .withValue(EngineId.ANACROLIX, "b", "2")

        val withoutKey = store.withoutKey(EngineId.LIBTORRENT, "a")
        assertEquals(setOf("anacrolix"), withoutKey.knownEngineIds())
        assertEquals("2", withoutKey.getString(EngineId.ANACROLIX, "b"))

        val withoutNs = store.withoutNamespace(EngineId.ANACROLIX)
        assertEquals(setOf("libtorrent"), withoutNs.knownEngineIds())
        assertEquals("1", withoutNs.getString(EngineId.LIBTORRENT, "a"))
    }

    private fun EngineConfigStore.withStringListExample(): EngineConfigStore =
        withList(EngineId.LIBTORRENT, "custom_trackers", listOf("udp://a:80/announce", "http://b/announce"))
}
