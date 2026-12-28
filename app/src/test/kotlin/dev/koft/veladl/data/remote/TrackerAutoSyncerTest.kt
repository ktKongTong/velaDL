package dev.koft.veladl.data.remote

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.TrackerSubscription
import dev.koft.veladl.domain.model.UpdateChannel
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerAutoSyncerTest {

    private class FakeSettingsRepo(initial: AppSettings) : SettingsRepository {
        private val flow = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = flow

        override suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) {
            flow.update { cur ->
                cur.copy(
                    trackerSubscriptions = cur.trackerSubscriptions.map { sub ->
                        if (sub.id == id) sub.copy(trackers = trackers, lastSyncedAtMs = syncedAtMs) else sub
                    },
                )
            }
        }

        override suspend fun setDynamicColorEnabled(enabled: Boolean) = Unit
        override suspend fun setStorageMode(mode: DownloadStorageMode) = Unit
        override suspend fun setTorrentEngineId(engineId: String) = Unit
        override suspend fun setSequentialStreaming(enabled: Boolean) = Unit
        override suspend fun setWebSeedEnabled(enabled: Boolean) = Unit
        override suspend fun setCloudSeedBaseUrl(url: String) = Unit
        override suspend fun setMaxConcurrentDownloads(count: Int) = Unit
        override suspend fun setMaxConnections(connections: Int) = Unit
        override suspend fun setSpeedLimits(downloadKbps: Int, uploadKbps: Int) = Unit
        override suspend fun setCellularDownloadLimitMb(limitMb: Int) = Unit
        override suspend fun setPreferTcpSpeed(enabled: Boolean) = Unit
        override suspend fun setEnableUtp(enabled: Boolean) = Unit
        override suspend fun setForceEncryption(enabled: Boolean) = Unit
        override suspend fun setIpv6Mode(mode: Ipv6Mode) = Unit
        override suspend fun resetDownloadParameters() = Unit
        override suspend fun setPreferredPlayerPackage(packageName: String) = Unit
        override suspend fun addSearchHistory(query: String) = Unit
        override suspend fun removeSearchHistory(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
        override suspend fun updatePluginSourceOverride(pluginId: String, override: PluginSourceOverride?) = Unit
        override suspend fun setScraperProviderConfig(provider: ScraperProviderKey, baseUrl: String, token: String) = Unit
        override suspend fun setDhtEnabled(enabled: Boolean) = Unit
        override suspend fun setDhtBootstrapNodes(nodes: String) = Unit
        override suspend fun setSearchProxyUrl(url: String) = Unit
        override suspend fun addTrackerSubscription(url: String, label: String): TrackerSubscription? = null
        override suspend fun removeTrackerSubscription(id: String) = Unit
        override suspend fun saveCustomTrackers(trackers: List<String>) = Unit
        override suspend fun setAutoCheckUpdate(enabled: Boolean) = Unit
        override suspend fun setUpdateChannel(channel: UpdateChannel) = Unit
        override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) = Unit
        override suspend fun setIgnoredUpdateTag(tag: String) = Unit
    }

    @Test
    fun syncDueSubscriptions_syncsNeverSyncedOnFirstLaunchAndApplies() = runBlocking {
        val repo = FakeSettingsRepo(AppSettings())
        val fetched = mutableListOf<String>()
        var applied: List<String> = emptyList()
        val syncer = TrackerAutoSyncer(
            settingsRepository = repo,
            fetchTrackerListText = { url ->
                fetched += url
                "udp://tracker.opentrackr.org:1337/announce\n\nhttp://nyaa.tracker.wf:7777/announce\n"
            },
            applyTrackers = { applied = it.effectiveTrackers },
            nowMs = { 1_000_000L },
        )

        val updated = syncer.syncDueSubscriptions()
        assertEquals(1, updated)
        assertEquals(listOf(AppSettings.DEFAULT_TRACKER_LIST_URL), fetched)
        assertEquals(
            listOf(
                "udp://tracker.opentrackr.org:1337/announce",
                "http://nyaa.tracker.wf:7777/announce",
            ),
            applied,
        )
        assertEquals(1_000_000L, repo.settings.first().trackerSubscriptions.first().lastSyncedAtMs)
    }

    @Test
    fun syncDueSubscriptions_skipsFreshSubscriptionAndRefreshesStaleOnes() = runBlocking {
        val now = 100_000_000L
        val repo = FakeSettingsRepo(
            AppSettings(
                trackerSubscriptions = listOf(
                    TrackerSubscription(
                        id = "fresh",
                        url = "https://example.com/fresh.txt",
                        trackers = listOf("udp://fresh.example:6969/announce"),
                        lastSyncedAtMs = now - TrackerAutoSyncer.DEFAULT_SYNC_INTERVAL_MS + 60_000L,
                    ),
                    TrackerSubscription(
                        id = "stale",
                        url = "https://example.com/stale.txt",
                        trackers = listOf("udp://old.example:6969/announce"),
                        lastSyncedAtMs = now - TrackerAutoSyncer.DEFAULT_SYNC_INTERVAL_MS,
                    ),
                ),
            ),
        )
        val fetched = mutableListOf<String>()
        val syncer = TrackerAutoSyncer(
            settingsRepository = repo,
            fetchTrackerListText = { url ->
                fetched += url
                "udp://new.example:6969/announce"
            },
            applyTrackers = {},
            nowMs = { now },
        )

        val updated = syncer.syncDueSubscriptions()
        assertEquals(1, updated)
        assertEquals(listOf("https://example.com/stale.txt"), fetched)
        val subs = repo.settings.first().trackerSubscriptions.associateBy { it.id }
        assertEquals(listOf("udp://fresh.example:6969/announce"), subs["fresh"]?.trackers)
        assertEquals(listOf("udp://new.example:6969/announce"), subs["stale"]?.trackers)
    }

    @Test
    fun syncDueSubscriptions_preservesExistingTrackersOnFetchFailure() = runBlocking {
        val repo = FakeSettingsRepo(
            AppSettings(
                trackerSubscriptions = listOf(
                    TrackerSubscription(
                        id = "stale",
                        url = "https://example.com/fail.txt",
                        trackers = listOf("udp://keep.example:6969/announce"),
                        lastSyncedAtMs = 1_000L,
                    ),
                ),
            ),
        )
        var applyCalled = false
        val syncer = TrackerAutoSyncer(
            settingsRepository = repo,
            fetchTrackerListText = { error("timeout") },
            applyTrackers = { applyCalled = true },
            nowMs = { 1_000L + TrackerAutoSyncer.DEFAULT_SYNC_INTERVAL_MS + 1L },
        )

        val updated = syncer.syncDueSubscriptions()
        assertEquals(0, updated)
        assertTrue(!applyCalled)
        val sub = repo.settings.first().trackerSubscriptions.first()
        assertEquals(listOf("udp://keep.example:6969/announce"), sub.trackers)
        assertEquals(1_000L, sub.lastSyncedAtMs)
    }

    @Test
    fun syncDueSubscriptions_respectsDisabledFlagAndCustomIntervalHours() = runBlocking {
        val now = 100_000_000L
        val sixHoursMs = 6L * 60L * 60L * 1000L
        val disabledRepo = FakeSettingsRepo(
            AppSettings(trackerAutoSyncEnabled = false),
        )
        var disabledFetched = false
        val disabledSyncer = TrackerAutoSyncer(
            settingsRepository = disabledRepo,
            fetchTrackerListText = { disabledFetched = true; "udp://a:6969/announce" },
            applyTrackers = {},
            nowMs = { now },
        )
        assertEquals(0, disabledSyncer.syncDueSubscriptions())
        assertTrue(!disabledFetched)

        val customRepo = FakeSettingsRepo(
            AppSettings(
                trackerAutoSyncEnabled = true,
                trackerAutoSyncIntervalHours = 6,
                trackerSubscriptions = listOf(
                    TrackerSubscription(
                        id = "s1",
                        url = "https://example.com/list.txt",
                        trackers = listOf("udp://old:6969/announce"),
                        lastSyncedAtMs = now - sixHoursMs,
                    ),
                ),
            ),
        )
        val customSyncer = TrackerAutoSyncer(
            settingsRepository = customRepo,
            fetchTrackerListText = { "udp://new:6969/announce" },
            applyTrackers = {},
            nowMs = { now },
        )
        assertEquals(1, customSyncer.syncDueSubscriptions())
        assertEquals(
            listOf("udp://new:6969/announce"),
            customRepo.settings.first().trackerSubscriptions.first().trackers,
        )
    }
}
