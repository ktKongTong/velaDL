package dev.koft.veladl.data.update

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
import dev.koft.veladl.domain.model.StreamingStrategy
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppUpdateCheckerTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder().build()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun checker(
        repo: String = "acme/vela",
        settingsRepository: FakeSettingsRepository = FakeSettingsRepository(),
        currentVersionName: String = "0.1.0",
        supportedAbis: List<String> = listOf("arm64-v8a"),
        clockMs: () -> Long = { 1_000_000L },
        cooldownMs: Long = 12L * 60L * 60L * 1000L,
    ): AppUpdateChecker = AppUpdateChecker(
        okHttpClient = client,
        json = json,
        settingsRepository = settingsRepository,
        repo = repo,
        apiBaseUrl = server.url("/").toString(),
        currentVersionName = currentVersionName,
        supportedAbisProvider = { supportedAbis },
        clockMs = clockMs,
        autoCheckCooldownMs = cooldownMs,
    )

    @Test
    fun placeholderRepo_returnsRepoNotConfiguredAndSkipsAutoCheck() = runBlocking {
        val repo = FakeSettingsRepository()
        val updateChecker = checker(repo = "owner/veladl", settingsRepository = repo)

        assertEquals(UpdateCheckResult.RepoNotConfigured, updateChecker.checkManually())
        assertNull(updateChecker.checkAutomaticallyIfDue())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun semVerComparison_handlesPrefixPatchAndPrereleaseOrder() {
        assertTrue(isNewerVersion("v0.2.0", "0.1.0"))
        assertFalse(isNewerVersion("v0.1.0", "0.1.0"))
        assertFalse(isNewerVersion("v0.1.0-beta.1", "0.1.0"))
        assertTrue(isNewerVersion("v1.0.0", "0.9.9"))
        assertTrue(isNewerVersion("v0.1.0-rc.2", "0.1.0-rc.1"))
        assertFalse(isNewerVersion("not-a-version", "0.1.0"))
    }

    @Test
    fun checkManually_parsesLatestReleaseSelectsArm64ApkAndUsesEtag304Cache() = runBlocking {
        val settingsRepo = FakeSettingsRepository()
        val updateChecker = checker(settingsRepository = settingsRepo)

        val releaseJson = """
            {
              "tag_name": "v0.2.0",
              "name": "Vela v0.2.0",
              "body": "Bug fixes and improvements",
              "html_url": "https://github.com/acme/vela/releases/tag/v0.2.0",
              "published_at": "2026-12-26T08:00:00Z",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "vela-v0.2.0-x86_64.apk",
                  "browser_download_url": "https://github.com/acme/vela/releases/download/v0.2.0/vela-v0.2.0-x86_64.apk",
                  "size": 10000000
                },
                {
                  "name": "vela-v0.2.0-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/acme/vela/releases/download/v0.2.0/vela-v0.2.0-arm64-v8a.apk",
                  "size": 12345678
                }
              ]
            }
        """.trimIndent()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("ETag", "\"etag-v020\"")
                .body(releaseJson)
                .build(),
        )

        val firstResult = updateChecker.checkManually()
        assertTrue(firstResult is UpdateCheckResult.UpdateAvailable)
        val firstRelease = (firstResult as UpdateCheckResult.UpdateAvailable).release
        assertEquals("v0.2.0", firstRelease.tagName)
        assertEquals("vela-v0.2.0-arm64-v8a.apk", firstRelease.apkFileName)
        assertEquals(12345678L, firstRelease.apkSizeBytes)
        assertEquals("\"etag-v020\"", settingsRepo.state.value.lastUpdateEtag)
        val firstRequest = server.takeRequest()
        assertEquals("/repos/acme/vela/releases/latest", firstRequest.url.encodedPath)
        assertNull(firstRequest.headers["If-None-Match"])

        server.enqueue(MockResponse.Builder().code(304).build())
        val secondResult = updateChecker.checkManually()
        assertTrue(secondResult is UpdateCheckResult.UpdateAvailable)
        assertEquals("v0.2.0", (secondResult as UpdateCheckResult.UpdateAvailable).release.tagName)
        val secondRequest = server.takeRequest()
        assertEquals("\"etag-v020\"", secondRequest.headers["If-None-Match"])
    }

    @Test
    fun checkAutomatically_respectsToggleCooldownAndIgnoredTag() = runBlocking {
        val now = 2_000_000L
        val settingsRepo = FakeSettingsRepository(
            AppSettings(autoCheckUpdate = false),
        )
        val updateChecker = checker(
            settingsRepository = settingsRepo,
            clockMs = { now },
            cooldownMs = 10_000L,
        )

        assertNull(updateChecker.checkAutomaticallyIfDue())
        assertEquals(0, server.requestCount)

        settingsRepo.setAutoCheckUpdate(true)
        settingsRepo.saveUpdateCheckCache(
            checkedAtMs = now - 5_000L,
            etag = "",
            cachedReleaseJson = "",
        )
        assertNull(updateChecker.checkAutomaticallyIfDue())
        assertEquals(0, server.requestCount)

        val releaseJson = """
            {
              "tag_name": "v0.3.0",
              "name": "Vela v0.3.0",
              "body": "Notes",
              "html_url": "https://github.com/acme/vela/releases/tag/v0.3.0",
              "draft": false,
              "prerelease": false,
              "assets": []
            }
        """.trimIndent()
        settingsRepo.saveUpdateCheckCache(
            checkedAtMs = now - 20_000L,
            etag = "",
            cachedReleaseJson = "",
        )
        settingsRepo.setIgnoredUpdateTag("v0.3.0")

        server.enqueue(MockResponse.Builder().code(200).body(releaseJson).build())
        val autoResult = updateChecker.checkAutomaticallyIfDue()
        assertEquals(UpdateCheckResult.UpToDate, autoResult)
        assertNull(updateChecker.pendingAutoPrompt.value)
        assertNull(updateChecker.availableUpdate.value)

        server.enqueue(MockResponse.Builder().code(200).body(releaseJson).build())
        val manualResult = updateChecker.checkManually()
        assertTrue(manualResult is UpdateCheckResult.UpdateAvailable)
        assertNotNull(updateChecker.availableUpdate.value)
    }

    @Test
    fun checkManually_handlesRateLimit403AndNotFound404Gracefully() = runBlocking {
        val updateChecker = checker()

        server.enqueue(
            MockResponse.Builder()
                .code(403)
                .addHeader("X-RateLimit-Remaining", "0")
                .body("{}")
                .build(),
        )
        val rateLimited = updateChecker.checkManually()
        assertTrue(rateLimited is UpdateCheckResult.Failed)
        assertTrue((rateLimited as UpdateCheckResult.Failed).message.contains("受限"))

        server.enqueue(MockResponse.Builder().code(404).body("{}").build())
        val notFound = updateChecker.checkManually()
        assertTrue(notFound is UpdateCheckResult.Failed)
        assertTrue((notFound as UpdateCheckResult.Failed).message.contains("暂未找到"))
    }

    private class FakeSettingsRepository(
        initial: AppSettings = AppSettings(),
    ) : SettingsRepository {
        val state = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = state

        override suspend fun setDynamicColorEnabled(enabled: Boolean) = Unit
        override suspend fun setStorageMode(mode: DownloadStorageMode) = Unit
        override suspend fun setTorrentEngineId(engineId: String) = Unit
        override suspend fun setSequentialStreaming(enabled: Boolean) = Unit
        override suspend fun setStreamingStrategy(strategy: StreamingStrategy) = Unit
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
        override suspend fun setScraperProviderConfig(provider: dev.koft.veladl.domain.model.ScraperProviderKey, baseUrl: String, token: String) = Unit
        override suspend fun setDhtEnabled(enabled: Boolean) = Unit
        override suspend fun setDhtBootstrapNodes(nodes: String) = Unit
        override suspend fun setSearchProxyUrl(url: String) = Unit
        override suspend fun addTrackerSubscription(url: String, label: String): dev.koft.veladl.domain.model.TrackerSubscription? = null
        override suspend fun removeTrackerSubscription(id: String) = Unit
        override suspend fun updateTrackerSubscription(id: String, trackers: List<String>, syncedAtMs: Long) = Unit
        override suspend fun saveCustomTrackers(trackers: List<String>) = Unit

        override suspend fun setAutoCheckUpdate(enabled: Boolean) {
            state.update { it.copy(autoCheckUpdate = enabled) }
        }

        override suspend fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, cachedReleaseJson: String) {
            state.update {
                it.copy(
                    lastUpdateCheckAtMs = checkedAtMs,
                    lastUpdateEtag = etag,
                    cachedLatestReleaseJson = cachedReleaseJson,
                )
            }
        }

        override suspend fun setIgnoredUpdateTag(tag: String) {
            state.update { it.copy(ignoredUpdateTag = tag) }
        }
    }
}
