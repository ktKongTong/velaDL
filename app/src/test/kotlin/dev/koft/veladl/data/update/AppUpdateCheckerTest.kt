package dev.koft.veladl.data.update

import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.domain.model.Ipv6Mode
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
        releaseMirrorBaseUrls: List<String> = emptyList(),
        currentVersionName: String = "0.1.0",
        currentReleaseTag: String = "",
        supportedAbis: List<String> = listOf("arm64-v8a"),
        clockMs: () -> Long = { 1_000_000L },
        cooldownMs: Long = 12L * 60L * 60L * 1000L,
    ): AppUpdateChecker = AppUpdateChecker(
        okHttpClient = client,
        json = json,
        settingsRepository = settingsRepository,
        repo = repo,
        apiBaseUrl = server.url("/").toString(),
        webBaseUrl = server.url("/").toString(),
        releaseMirrorBaseUrls = releaseMirrorBaseUrls,
        currentVersionName = currentVersionName,
        currentReleaseTag = currentReleaseTag,
        supportedAbisProvider = { supportedAbis },
        clockMs = clockMs,
        autoCheckCooldownMs = cooldownMs,
    )

    @Test
    fun semVerComparison_handlesPrefixPatchAndPrereleaseOrder() {
        assertTrue(isNewerVersion("v0.2.0", "0.1.0"))
        assertFalse(isNewerVersion("v0.1.0", "0.1.0"))
        assertFalse(isNewerVersion("v0.1.0-beta.1", "0.1.0"))
        assertTrue(isNewerVersion("v1.0.0", "0.9.9"))
        assertTrue(isNewerVersion("v0.1.0-rc.2", "0.1.0-rc.1"))
        assertTrue(isNewerVersion("v0.2.0-nightly.1+2", "0.2.0-nightly.1+1"))
        assertFalse(isNewerVersion("v0.2.0-nightly.1+9", "0.2.0-nightly.2"))
        assertTrue(isNewerVersion("v0.1.5-nightly.20261228", "v0.1.4"))
        assertTrue(isNewerVersion("v0.1.5-nightly.20261229", "v0.1.5-nightly.20261228"))
        assertTrue(isNewerVersion("v0.1.5-rc.1", "v0.1.5-nightly.20261229"))
        assertTrue(isNewerVersion("v0.1.5", "v0.1.5-nightly.20261229"))
        assertFalse(isNewerVersion("v0.1.4-nightly.20261228", "v0.1.4"))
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
              "assets": [
                {
                  "name": "vela-v0.3.0-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/acme/vela/releases/download/v0.3.0/vela-v0.3.0-arm64-v8a.apk",
                  "size": 1024
                }
              ]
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
    fun checkManually_handlesRateLimit403WithLocationFallbackAndNotFound404() = runBlocking {
        val updateChecker = checker()

        server.enqueue(
            MockResponse.Builder()
                .code(403)
                .addHeader("X-RateLimit-Remaining", "0")
                .body("{}")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://github.com/acme/vela/releases/tag/v0.4.0")
                .build(),
        )
        val fallbackResult = updateChecker.checkManually()
        assertTrue(fallbackResult is UpdateCheckResult.UpdateAvailable)
        assertEquals("v0.4.0", (fallbackResult as UpdateCheckResult.UpdateAvailable).release.tagName)
        assertNull(fallbackResult.release.apkDownloadUrl)

        server.enqueue(
            MockResponse.Builder()
                .code(403)
                .addHeader("X-RateLimit-Remaining", "0")
                .body("{}")
                .build(),
        )
        server.enqueue(MockResponse.Builder().code(500).build())
        val rateLimited = updateChecker.checkManually()
        assertTrue(rateLimited is UpdateCheckResult.Failed)
        assertTrue((rateLimited as UpdateCheckResult.Failed).message.contains("受限"))

        server.enqueue(MockResponse.Builder().code(404).body("{}").build())
        val notFound = updateChecker.checkManually()
        assertTrue(notFound is UpdateCheckResult.Failed)
        assertTrue((notFound as UpdateCheckResult.Failed).message.contains("暂未找到"))
    }

    @Test
    fun nightlyChannel_queriesReleasesListAndPicksPrerelease() = runBlocking {
        val settingsRepo = FakeSettingsRepository(
            AppSettings(updateChannel = dev.koft.veladl.domain.model.UpdateChannel.NIGHTLY),
        )
        val updateChecker = checker(settingsRepository = settingsRepo, currentVersionName = "0.1.0")

        val listJson = """
            [
              {
                "tag_name": "v0.2.0-nightly.1",
                "name": "Nightly 1",
                "body": "Nightly notes",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.2.0-nightly.1",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "velaDL-v0.2.0-nightly.1-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/acme/vela/releases/download/v0.2.0-nightly.1/velaDL-v0.2.0-nightly.1-arm64-v8a.apk",
                    "size": 11111111
                  }
                ]
              },
              {
                "tag_name": "v0.1.0",
                "name": "Stable 0.1.0",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.1.0",
                "draft": false,
                "prerelease": false,
                "assets": []
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(listJson).build())

        val result = updateChecker.checkManually()
        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val rel = (result as UpdateCheckResult.UpdateAvailable).release
        assertEquals("v0.2.0-nightly.1", rel.tagName)
        assertTrue(rel.isPrerelease)
        val req = server.takeRequest()
        assertEquals("/repos/acme/vela/releases", req.url.encodedPath)
        assertEquals("per_page=15", req.url.encodedQuery)
    }

    @Test
    fun nightlyChannel_acceptsRollingNonSemVerTagAndRespectsIgnoredTag() = runBlocking {
        val settingsRepo = FakeSettingsRepository(
            AppSettings(
                updateChannel = dev.koft.veladl.domain.model.UpdateChannel.NIGHTLY,
                autoCheckUpdate = true,
            ),
        )
        val updateChecker = checker(settingsRepository = settingsRepo, currentVersionName = "0.1.0")

        val listJson = """
            [
              {
                "tag_name": "nightly-20261228",
                "name": "Nightly 2026-12-28",
                "html_url": "https://github.com/acme/vela/releases/tag/nightly-20261228",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "velaDL-nightly-20261228-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/acme/vela/releases/download/nightly-20261228/velaDL-nightly-20261228-arm64-v8a.apk",
                    "size": 2048
                  }
                ]
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(listJson).build())
        val first = updateChecker.checkManually()
        assertTrue(first is UpdateCheckResult.UpdateAvailable)
        assertEquals("nightly-20261228", (first as UpdateCheckResult.UpdateAvailable).release.tagName)

        settingsRepo.setIgnoredUpdateTag("nightly-20261228")
        settingsRepo.saveUpdateCheckCache(checkedAtMs = 0L, etag = "", cachedReleaseJson = "")
        server.enqueue(MockResponse.Builder().code(200).body(listJson).build())
        assertEquals(UpdateCheckResult.UpToDate, updateChecker.checkAutomaticallyIfDue())
    }

    @Test
    fun nightlyChannel_picksHighestSemVerEvenIfOlderPrereleasePublishedLater() = runBlocking {
        val settingsRepo = FakeSettingsRepository(
            AppSettings(updateChannel = dev.koft.veladl.domain.model.UpdateChannel.NIGHTLY),
        )
        val updateChecker = checker(
            settingsRepository = settingsRepo,
            currentVersionName = "0.1.4",
            currentReleaseTag = "v0.1.4",
        )

        val listJson = """
            [
              {
                "tag_name": "v0.1.5-nightly.20261228",
                "name": "Older prerelease republished later",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.1.5-nightly.20261228",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "velaDL-v0.1.5-nightly.20261228-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/acme/vela/releases/download/v0.1.5-nightly.20261228/velaDL-v0.1.5-nightly.20261228-arm64-v8a.apk",
                    "size": 1024
                  }
                ]
              },
              {
                "tag_name": "v0.1.5",
                "name": "Stable 0.1.5",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.1.5",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "velaDL-v0.1.5-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/acme/vela/releases/download/v0.1.5/velaDL-v0.1.5-arm64-v8a.apk",
                    "size": 2048
                  }
                ]
              },
              {
                "tag_name": "v0.1.6-nightly.20261229",
                "name": "Newer nightly",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.1.6-nightly.20261229",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "velaDL-v0.1.6-nightly.20261229-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/acme/vela/releases/download/v0.1.6-nightly.20261229/velaDL-v0.1.6-nightly.20261229-arm64-v8a.apk",
                    "size": 3072
                  }
                ]
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(listJson).build())
        val result = updateChecker.checkManually()
        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        assertEquals("v0.1.6-nightly.20261229", (result as UpdateCheckResult.UpdateAvailable).release.tagName)
    }

    @Test
    fun nightlyChannel_skipsIncompleteReleaseAndFallsBackToAtomFeedOn403() = runBlocking {
        val settingsRepo = FakeSettingsRepository(
            AppSettings(updateChannel = dev.koft.veladl.domain.model.UpdateChannel.NIGHTLY),
        )
        val updateChecker = checker(
            settingsRepository = settingsRepo,
            currentVersionName = "0.1.0",
            currentReleaseTag = "v0.2.0-nightly.1",
        )

        val listJson = """
            [
              {
                "tag_name": "v0.2.0-nightly.2",
                "name": "Still building",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.2.0-nightly.2",
                "draft": false,
                "prerelease": true,
                "assets": []
              },
              {
                "tag_name": "v0.2.0-nightly.1",
                "name": "Ready",
                "html_url": "https://github.com/acme/vela/releases/tag/v0.2.0-nightly.1",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "velaDL-v0.2.0-nightly.1-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/acme/vela/releases/download/v0.2.0-nightly.1/velaDL-v0.2.0-nightly.1-arm64-v8a.apk",
                    "size": 1024
                  }
                ]
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(listJson).build())
        assertEquals(UpdateCheckResult.UpToDate, updateChecker.checkManually())

        val atomXml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/123/v0.2.0-nightly.3</id>
                <link rel="alternate" type="text/html" href="https://github.com/acme/vela/releases/tag/v0.2.0-nightly.3"/>
              </entry>
            </feed>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(403).addHeader("X-RateLimit-Remaining", "0").body("{}").build())
        server.enqueue(MockResponse.Builder().code(200).body(atomXml).build())
        val fallback = updateChecker.checkManually()
        assertTrue(fallback is UpdateCheckResult.UpdateAvailable)
        assertEquals("v0.2.0-nightly.3", (fallback as UpdateCheckResult.UpdateAvailable).release.tagName)
    }

    @Test
    fun checkManually_buildsDeduplicatedHttpsMirrorUrlsAndDecodesLegacyCache() = runBlocking {
        val updateChecker = checker(
            releaseMirrorBaseUrls = listOf(
                "https://veladl.koft.dev/releases/",
                "http://insecure.example.com/releases",
                "https://veladl.koft.dev/releases",
                "https://mirror2.example.com/apk",
            ),
        )
        val releaseJson = """
            {
              "tag_name": "v0.2.0",
              "name": "Vela v0.2.0",
              "body": "Notes",
              "html_url": "https://github.com/acme/vela/releases/tag/v0.2.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "velaDL-v0.2.0-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/acme/vela/releases/download/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
                  "size": 1024
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(releaseJson).build())

        val result = updateChecker.checkManually() as UpdateCheckResult.UpdateAvailable
        assertEquals(
            "https://veladl.koft.dev/releases/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
            result.release.apkDownloadUrl,
        )
        assertEquals(
            listOf(
                "https://mirror2.example.com/apk/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
                "https://github.com/acme/vela/releases/download/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
            ),
            result.release.apkMirrorUrls,
        )
        assertEquals(
            listOf(
                "https://veladl.koft.dev/releases/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
                "https://mirror2.example.com/apk/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
                "https://github.com/acme/vela/releases/download/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk",
            ),
            result.release.apkDownloadUrls,
        )

        val legacyCachedJson = """
            {"tagName":"v0.2.0","versionName":"0.2.0","title":"v0.2.0","releaseNotes":"","htmlUrl":"https://github.com/acme/vela/releases/tag/v0.2.0","apkDownloadUrl":"https://github.com/acme/vela/releases/download/v0.2.0/velaDL-v0.2.0-arm64-v8a.apk"}
        """.trimIndent()
        val decoded = json.decodeFromString(AppReleaseInfo.serializer(), legacyCachedJson)
        assertTrue(decoded.apkMirrorUrls.isEmpty())
        assertEquals(1, decoded.apkDownloadUrls.size)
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

        override suspend fun setUpdateChannel(channel: dev.koft.veladl.domain.model.UpdateChannel) {
            state.update {
                it.copy(
                    updateChannel = channel,
                    lastUpdateCheckAtMs = 0L,
                    lastUpdateEtag = "",
                    cachedLatestReleaseJson = "",
                )
            }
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
