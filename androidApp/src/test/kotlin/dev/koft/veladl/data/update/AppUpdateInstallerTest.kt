package dev.koft.veladl.data.update

import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class AppUpdateInstallerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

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

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun parseSha256Sums_matchesTargetFileAndValidatesHex() {
        val hash = "a".repeat(64)
        val text = """
            # comment line
            $hash  velaDL-v0.2.0-arm64-v8a.apk
            ${"b".repeat(64)} *dist/other.zip
            notahash velaDL-bad.apk
        """.trimIndent()

        assertEquals(hash, AppUpdateChecker.parseSha256Sums(text, "velaDL-v0.2.0-arm64-v8a.apk"))
        assertEquals("b".repeat(64), AppUpdateChecker.parseSha256Sums(text, "other.zip"))
        assertNull(AppUpdateChecker.parseSha256Sums(text, "velaDL-bad.apk"))
        assertNull(AppUpdateChecker.parseSha256Sums(text, "missing.apk"))
    }

    @Test
    fun sanitizeApkFileName_stripsPathsAndInvalidChars() {
        assertEquals("velaDL-v0.2.0.apk", SharedAppUpdatePort.sanitizeApkFileName("../evil/velaDL-v0.2.0.apk"))
        assertEquals("my_app_1.apk", SharedAppUpdatePort.sanitizeApkFileName("my app:1"))
    }

    @Test
    fun collectCandidateUrls_deduplicatesAndFiltersInvalidSchemes() {
        val release = AppReleaseInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            title = "v0.2.0",
            releaseNotes = "",
            htmlUrl = "https://github.com/acme/vela/releases/tag/v0.2.0",
            apkDownloadUrl = "https://github.com/acme/vela/releases/download/v0.2.0/app.apk",
            apkMirrorUrls = listOf(
                "http://insecure.example.com/app.apk",
                "https://github.com/acme/vela/releases/download/v0.2.0/app.apk",
                "https://mirror.example.com/releases/v0.2.0/app.apk",
            ),
        )
        assertEquals(
            listOf(
                "https://github.com/acme/vela/releases/download/v0.2.0/app.apk",
                "https://mirror.example.com/releases/v0.2.0/app.apk",
            ),
            SharedAppUpdatePort.collectCandidateUrls(release),
        )
    }

    @Test
    fun downloadApkFromCandidates_fallsBackWhenPrimaryFailsWithHttpError() = runBlocking {
        val payload = "valid-apk-content".toByteArray()
        server.enqueue(MockResponse.Builder().code(502).body("bad gateway").build())
        server.enqueue(MockResponse.Builder().code(200).body(String(payload)).build())

        val release = AppReleaseInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            title = "v0.2.0",
            releaseNotes = "",
            htmlUrl = "https://github.com/acme/vela/releases/tag/v0.2.0",
            apkDownloadUrl = server.url("/primary.apk").toString(),
            apkMirrorUrls = listOf(server.url("/mirror.apk").toString()),
            apkFileName = "velaDL-v0.2.0-arm64-v8a.apk",
            apkSha256 = sha256(payload),
        )
        val states = mutableListOf<AppUpdateInstallState>()
        val updatesDir = File(tempFolder.root, "updates")

        val file = SharedAppUpdatePort.downloadFromCandidates(
            okHttpClient = client,
            release = release,
            updatesDir = updatesDir,
            urlValidator = { it.startsWith("http://") || it.startsWith("https://") },
            fileNameSanitizer = AppUpdateInstaller::apkFileName,
            onState = states::add,
        )

        assertTrue(file.isFile)
        assertArrayEquals(payload, file.readBytes())
        assertEquals(2, server.requestCount)
        assertEquals("/primary.apk", server.takeRequest().url.encodedPath)
        assertEquals("/mirror.apk", server.takeRequest().url.encodedPath)
        assertTrue(states.filterIsInstance<AppUpdateInstallState.Downloading>().any { it.sourceIndex == 2 && it.sourceCount == 2 })
    }

    @Test
    fun downloadApkFromCandidates_fallsBackWhenPrimarySha256Mismatches() = runBlocking {
        val goodPayload = "good-apk-bytes".toByteArray()
        server.enqueue(MockResponse.Builder().code(200).body("corrupt-bytes").build())
        server.enqueue(MockResponse.Builder().code(200).body(String(goodPayload)).build())

        val release = AppReleaseInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            title = "v0.2.0",
            releaseNotes = "",
            htmlUrl = "https://github.com/acme/vela/releases/tag/v0.2.0",
            apkDownloadUrl = server.url("/bad.apk").toString(),
            apkMirrorUrls = listOf(server.url("/good.apk").toString()),
            apkFileName = "velaDL-v0.2.0-arm64-v8a.apk",
            apkSha256 = sha256(goodPayload),
        )
        val updatesDir = File(tempFolder.root, "updates")

        val file = SharedAppUpdatePort.downloadFromCandidates(
            okHttpClient = client,
            release = release,
            updatesDir = updatesDir,
            urlValidator = { it.startsWith("http://") || it.startsWith("https://") },
            fileNameSanitizer = AppUpdateInstaller::apkFileName,
            onState = {},
        )

        assertArrayEquals(goodPayload, file.readBytes())
        assertFalse(File(updatesDir, "velaDL-v0.2.0-arm64-v8a.apk.part").exists())
    }

    @Test
    fun downloadApkFromCandidates_throwsCombinedMessageWhenAllSourcesFail() = runBlocking {
        server.enqueue(MockResponse.Builder().code(503).body("down").build())
        server.enqueue(MockResponse.Builder().code(404).body("missing").build())

        val release = AppReleaseInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            title = "v0.2.0",
            releaseNotes = "",
            htmlUrl = "https://github.com/acme/vela/releases/tag/v0.2.0",
            apkDownloadUrl = server.url("/a.apk").toString(),
            apkMirrorUrls = listOf(server.url("/b.apk").toString()),
            apkFileName = "velaDL-v0.2.0-arm64-v8a.apk",
        )
        val updatesDir = File(tempFolder.root, "updates")

        var caught: Exception? = null
        try {
            SharedAppUpdatePort.downloadFromCandidates(
                okHttpClient = client,
                release = release,
                updatesDir = updatesDir,
                urlValidator = { it.startsWith("http://") || it.startsWith("https://") },
                fileNameSanitizer = AppUpdateInstaller::apkFileName,
                onState = {},
            )
        } catch (e: IOException) {
            caught = e
        }

        assertTrue(caught != null)
        assertTrue(caught!!.message!!.contains("HTTP 503"))
        assertTrue(caught.message!!.contains("HTTP 404"))
        assertFalse(File(updatesDir, "velaDL-v0.2.0-arm64-v8a.apk.part").exists())
    }
}
