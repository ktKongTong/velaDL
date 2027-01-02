package dev.koft.veladl.desktop

import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.data.update.GithubReleaseAssetDto
import dev.koft.veladl.data.update.UpdateCheckResult
import dev.koft.veladl.data.update.selectPreferredDesktopAsset
import dev.koft.veladl.data.repository.SettingsRepositoryImpl
import dev.koft.veladl.desktop.data.createDesktopSettingsDataStore
import dev.koft.veladl.desktop.update.DesktopAppUpdatePort
import dev.koft.veladl.data.plugin.PluginRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopAppUpdateTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun selectsMatchingDesktopInstallerAssetAndIgnoresApk() {
        val assets = listOf(
            GithubReleaseAssetDto("velaDL-arm64.apk", "https://example.com/a.apk", 10L),
            GithubReleaseAssetDto("velaDL-macos-x64.dmg", "https://example.com/x64.dmg", 20L),
            GithubReleaseAssetDto("velaDL-macos-arm64.dmg", "https://example.com/arm64.dmg", 30L),
            GithubReleaseAssetDto("velaDL-windows-x64.msi", "https://example.com/win.msi", 40L),
            GithubReleaseAssetDto("velaDL-linux-amd64.deb", "https://example.com/linux.deb", 50L),
        )
        assertEquals(
            "velaDL-macos-arm64.dmg",
            selectPreferredDesktopAsset(assets, osName = "Mac OS X", arch = "aarch64")?.name,
        )
        assertEquals(
            "velaDL-macos-x64.dmg",
            selectPreferredDesktopAsset(assets, osName = "Mac OS X", arch = "x86_64")?.name,
        )
        assertEquals(
            "velaDL-windows-x64.msi",
            selectPreferredDesktopAsset(assets, osName = "Windows 11", arch = "amd64")?.name,
        )
        assertEquals(
            "velaDL-linux-amd64.deb",
            selectPreferredDesktopAsset(assets, osName = "Linux", arch = "amd64")?.name,
        )
        assertNull(
            selectPreferredDesktopAsset(
                listOf(GithubReleaseAssetDto("velaDL-arm64.apk", "https://example.com/a.apk", 10L)),
                osName = "Mac OS X",
                arch = "aarch64",
            ),
        )
    }

    @Test
    fun surfacesReleaseWithoutDesktopAssetWhenAllowed() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = Files.createTempDirectory("vela-update-check-").toFile()
        val client = OkHttpClient()
        try {
            server.enqueue(
                MockResponse(
                    code = 200,
                    body = """
                        {
                          "tag_name": "v0.4.0",
                          "name": "velaDL 0.4.0",
                          "body": "Notes",
                          "html_url": "https://github.com/ktKongTong/velaDL/releases/tag/v0.4.0",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            { "name": "velaDL-arm64.apk", "browser_download_url": "https://example.com/a.apk", "size": 100 }
                          ]
                        }
                    """.trimIndent(),
                ),
            )
            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = PluginRegistry(),
                ),
            )
            val checker = AppUpdateChecker(
                okHttpClient = client,
                json = json,
                settingsRepository = store,
                apiBaseUrl = server.url("/").toString().trimEnd('/'),
                releaseMirrorBaseUrls = emptyList(),
                currentVersionName = "0.3.0",
                currentReleaseTag = "v0.3.0-desktop",
                assetSelector = { selectPreferredDesktopAsset(it, osName = "Mac OS X", arch = "aarch64") },
                allowReleaseWithoutAsset = true,
            )
            val result = checker.checkManually()
            assertTrue("Expected UpdateAvailable, got $result", result is UpdateCheckResult.UpdateAvailable)
            val release = (result as UpdateCheckResult.UpdateAvailable).release
            assertEquals("v0.4.0", release.tagName)
            assertNull(release.apkDownloadUrl)
            assertEquals("https://github.com/ktKongTong/velaDL/releases/tag/v0.4.0", release.preferredDownloadUrl)
        } finally {
            server.close()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun desktopUpdatePortRejectsBadSha256AndCleansPartFile() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = Files.createTempDirectory("vela-update-dl-").toFile()
        val client = OkHttpClient()
        try {
            val payload = "bad-installer-bytes".toByteArray()
            server.enqueue(MockResponse(code = 200, body = String(payload)))
            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = PluginRegistry(),
                ),
            )
            val checker = AppUpdateChecker(
                okHttpClient = client,
                json = json,
                settingsRepository = store,
                apiBaseUrl = server.url("/").toString().trimEnd('/'),
                currentVersionName = "0.3.0",
            )
            val updatesDir = File(tempDir, "updates")
            val port = DesktopAppUpdatePort(
                checker = checker,
                okHttpClient = client,
                updatesDir = updatesDir,
                urlValidator = { it.startsWith("http://") || it.startsWith("https://") },
            )
            port.launchInstaller(File(tempDir, "missing.dmg"))
            assertTrue(port.installState.value is AppUpdateInstallState.Failed)

            val badRelease = AppReleaseInfo(
                tagName = "v0.4.0",
                versionName = "0.4.0",
                title = "0.4.0",
                releaseNotes = "",
                htmlUrl = "https://github.com/ktKongTong/velaDL/releases/tag/v0.4.0",
                apkDownloadUrl = server.url("/velaDL-macos-arm64.dmg").toString(),
                apkFileName = "velaDL-macos-arm64.dmg",
                apkSha256 = "0".repeat(64),
            )
            port.downloadAndInstall(badRelease)
            assertTrue(
                "Expected Failed state on SHA-256 mismatch, got ${port.installState.value}",
                port.installState.value is AppUpdateInstallState.Failed,
            )
            assertTrue((port.installState.value as AppUpdateInstallState.Failed).message.contains("SHA-256"))
            assertTrue(!File(updatesDir, "velaDL-macos-arm64.dmg").exists())
            assertTrue(!File(updatesDir, "velaDL-macos-arm64.dmg.part").exists())
        } finally {
            server.close()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            tempDir.deleteRecursively()
        }
    }
}
