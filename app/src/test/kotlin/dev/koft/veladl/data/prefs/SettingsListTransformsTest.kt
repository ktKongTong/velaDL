package dev.koft.veladl.data.prefs

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.parseTrackerLines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsListTransformsTest {

    @Test
    fun `splitDhtNodes trims filters and deduplicates`() {
        val raw = " router.a:6881 , dht.b:25401,,router.a:6881,\n dht.c:6881 "
        assertEquals(listOf("router.a:6881", "dht.b:25401", "dht.c:6881"), splitDhtNodes(raw))
    }

    @Test
    fun `removeDhtNode removes only target node and never falls back to defaults`() {
        val defaultNodes = splitDhtNodes(AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES)
        assertEquals(5, defaultNodes.size)

        val target = defaultNodes.first()
        val afterFirst = removeDhtNode(defaultNodes.joinToString(","), target)
        assertEquals(defaultNodes.drop(1), splitDhtNodes(afterFirst))

        // Deleting down to an empty list must persist empty string, NOT silently restore defaults.
        val afterLast = removeDhtNode(defaultNodes.last(), defaultNodes.last())
        assertEquals("", afterLast)
    }

    @Test
    fun `removeDhtNode from a different current list does not remove sibling nodes`() {
        // Simulates stale UI snapshot: UI showed [A, B, C], but repo already has [B, C, D] (A removed, D added).
        val currentInRepo = "b:6881,c:6881,d:6881"
        val result = removeDhtNode(currentInRepo, "b:6881")
        assertEquals("c:6881,d:6881", result)
        assertFalse("unrelated node d must not be lost", result.isEmpty())
    }

    @Test
    fun `mergeDhtNodes appends trimmed distinct additions to current repo value`() {
        val current = "a:6881,b:6881"
        val merged = mergeDhtNodes(current, "b:6881, c:6881\n d:6881")
        assertEquals("a:6881,b:6881,c:6881,d:6881", merged)
    }

    @Test
    fun `mergeCustomTrackers and removeCustomTrackers preserve concurrent additions`() {
        val current = listOf("udp://t1:80/announce", "udp://t2:80/announce")
        val added = mergeCustomTrackers(current, parseTrackerLines("udp://t2:80/announce\nudp://t3:80/announce"))
        assertEquals(listOf("udp://t1:80/announce", "udp://t2:80/announce", "udp://t3:80/announce"), added)

        val removed = removeCustomTrackers(added, setOf("udp://t2:80/announce"))
        assertEquals(listOf("udp://t1:80/announce", "udp://t3:80/announce"), removed)
    }

    @Test
    fun `repository atomic update serializes concurrent read-modify-write operations`() = runBlocking {
        val repo = InMemorySettingsRepository("n1,n2,n3,n4,n5,n6,n7,n8,n9,n10")
        val jobs = (1..10).map { i ->
            async(Dispatchers.Default) {
                repo.updateDhtBootstrapNodes { current -> removeDhtNode(current, "n$i") }
            }
        }
        jobs.awaitAll()
        assertEquals("", repo.settings.first().dhtBootstrapNodes)
    }

    private class InMemorySettingsRepository(initialDht: String) :
        dev.koft.veladl.domain.repository.SettingsRepository {
        private val mutex = kotlinx.coroutines.sync.Mutex()
        private val state = kotlinx.coroutines.flow.MutableStateFlow(AppSettings(dhtBootstrapNodes = initialDht))
        override val settings: kotlinx.coroutines.flow.Flow<AppSettings> = state

        override suspend fun updateDhtBootstrapNodes(transform: (String) -> String) {
            mutex.lock()
            try {
                val next = transform(state.value.dhtBootstrapNodes)
                state.value = state.value.copy(dhtBootstrapNodes = next)
            } finally {
                mutex.unlock()
            }
        }

        override suspend fun setDhtBootstrapNodes(nodes: String) {
            state.value = state.value.copy(dhtBootstrapNodes = nodes)
        }

        override suspend fun setDynamicColorEnabled(enabled: Boolean) = Unit
        override suspend fun setStorageMode(mode: dev.koft.veladl.domain.model.DownloadStorageMode) = Unit
        override suspend fun setTorrentEngineId(engineId: String) = Unit
        override suspend fun setSequentialStreaming(enabled: Boolean) = Unit
        override suspend fun setStreamingStrategy(strategy: dev.koft.veladl.domain.model.StreamingStrategy) = Unit
        override suspend fun setWebSeedEnabled(enabled: Boolean) = Unit
        override suspend fun setCloudSeedBaseUrl(url: String) = Unit
        override suspend fun setMaxConcurrentDownloads(count: Int) = Unit
        override suspend fun setMaxConnections(connections: Int) = Unit
        override suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) = Unit
        override suspend fun setCellularDownloadLimitMb(limitMb: Int) = Unit
        override suspend fun setPreferTcpSpeed(enabled: Boolean) = Unit
        override suspend fun setEnableUtp(enabled: Boolean) = Unit
        override suspend fun setForceEncryption(enabled: Boolean) = Unit
        override suspend fun setIpv6Mode(mode: dev.koft.veladl.domain.model.Ipv6Mode) = Unit
        override suspend fun resetDownloadParameters() = Unit
        override suspend fun setPreferredPlayerPackage(packageName: String) = Unit
        override suspend fun addSearchHistory(query: String) = Unit
        override suspend fun removeSearchHistory(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
        override suspend fun updatePluginSourceOverride(
            pluginId: String,
            override: dev.koft.veladl.domain.plugin.PluginSourceOverride?,
        ) = Unit

        override suspend fun setScraperProviderConfig(
            provider: dev.koft.veladl.domain.model.ScraperProviderKey,
            baseUrl: String,
            token: String,
        ) = Unit

        override suspend fun setDhtEnabled(enabled: Boolean) = Unit
        override suspend fun setSearchProxyUrl(url: String) = Unit
        override suspend fun addTrackerSubscription(url: String, label: String): dev.koft.veladl.domain.model.TrackerSubscription? = null
        override suspend fun removeTrackerSubscription(id: String) = Unit
        override suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) = Unit
        override suspend fun saveCustomTrackers(trackers: List<String>) = Unit
        override suspend fun setAutoCheckUpdate(enabled: Boolean) = Unit
        override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) = Unit
        override suspend fun setIgnoredUpdateTag(tag: String) = Unit
    }
}
