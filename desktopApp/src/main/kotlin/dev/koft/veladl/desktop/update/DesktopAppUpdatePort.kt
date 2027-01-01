package dev.koft.veladl.desktop.update

import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.data.update.UpdateCheckResult
import dev.koft.veladl.desktop.platform.DesktopOs
import dev.koft.veladl.desktop.platform.DesktopPlatformPaths
import dev.koft.veladl.desktop.platform.DesktopSystemActions
import dev.koft.veladl.ui.platform.AppUpdatePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Desktop [AppUpdatePort] reusing [AppUpdateChecker] for release discovery, ETag caching,
 * and quota-free fallbacks, while downloading desktop installers (.dmg/.msi/.deb) with
 * SHA-256 verification and delegating installation to the OS handler.
 */
class DesktopAppUpdatePort(
    private val checker: AppUpdateChecker,
    private val okHttpClient: OkHttpClient,
    private val updatesDir: File,
) : AppUpdatePort {

    override val isChecking: StateFlow<Boolean> = checker.isChecking
    override val availableUpdate: StateFlow<AppReleaseInfo?> = checker.availableUpdate
    override val pendingAutoPrompt: StateFlow<AppReleaseInfo?> = checker.pendingAutoPrompt

    private val _installState = MutableStateFlow<AppUpdateInstallState>(AppUpdateInstallState.Idle)
    override val installState: StateFlow<AppUpdateInstallState> = _installState.asStateFlow()

    override fun onChannelChanged() {
        checker.onChannelChanged()
        _installState.value = AppUpdateInstallState.Idle
    }

    override suspend fun checkManually(): UpdateCheckResult = checker.checkManually()

    override fun dismissAutoPrompt() = checker.dismissAutoPrompt()

    override suspend fun ignoreUpdate(tagName: String) = checker.ignoreUpdate(tagName)

    override suspend fun downloadAndInstall(release: AppReleaseInfo) {
        val urls = release.apkDownloadUrls
        if (urls.isEmpty()) {
            DesktopSystemActions.openUrl(release.htmlUrl)
            _installState.value = AppUpdateInstallState.Idle
            return
        }
        val safeName = (release.apkFileName?.takeIf { it.isNotBlank() }
            ?: urls.first().substringAfterLast('/').substringBefore('?').ifBlank { "velaDL-update" })
            .replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
        val destFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")
        val expectedSha = release.apkSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        withContext(Dispatchers.IO) {
            updatesDir.mkdirs()
            var lastError: String? = null
            for ((index, url) in urls.withIndex()) {
                val host = runCatching { URI(url).host }.getOrNull()
                try {
                    _installState.value = AppUpdateInstallState.Downloading(
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes ?: 0L,
                        sourceHost = host,
                        sourceIndex = index + 1,
                        sourceCount = urls.size,
                    )
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "velaDL-Desktop")
                        .get()
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("HTTP ${resp.code}")
                        }
                        val body = resp.body
                        val total = body.contentLength().takeIf { it > 0L } ?: (release.apkSizeBytes ?: 0L)
                        var downloaded = 0L
                        var lastEmitMs = 0L
                        val buf = ByteArray(64 * 1024)
                        partFile.outputStream().use { out ->
                            body.byteStream().use { input ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    downloaded += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitMs >= 100L || (total > 0L && downloaded >= total)) {
                                        lastEmitMs = now
                                        _installState.value = AppUpdateInstallState.Downloading(
                                            downloadedBytes = downloaded,
                                            totalBytes = total,
                                            sourceHost = host,
                                            sourceIndex = index + 1,
                                            sourceCount = urls.size,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (expectedSha != null) {
                        _installState.value = AppUpdateInstallState.Verifying
                        val actual = sha256Hex(partFile)
                        if (actual != expectedSha) {
                            partFile.delete()
                            throw IllegalStateException("安装包 SHA-256 校验失败")
                        }
                    }

                    try {
                        Files.move(
                            partFile.toPath(),
                            destFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(
                            partFile.toPath(),
                            destFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    }
                    _installState.value = AppUpdateInstallState.ReadyToInstall(destFile)
                    launchInstaller(destFile)
                    return@withContext
                } catch (ce: CancellationException) {
                    partFile.delete()
                    throw ce
                } catch (t: Throwable) {
                    partFile.delete()
                    lastError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                }
            }
            _installState.value = AppUpdateInstallState.Failed(lastError ?: "下载更新失败")
        }
    }

    override fun launchInstaller(apkFile: File) {
        if (!apkFile.isFile) {
            _installState.value = AppUpdateInstallState.Failed("安装包不存在：${apkFile.name}")
            return
        }
        val opened = runCatching {
            when (DesktopPlatformPaths.detectOs()) {
                DesktopOs.MACOS -> ProcessBuilder("open", apkFile.absolutePath).start()
                DesktopOs.WINDOWS, DesktopOs.LINUX, DesktopOs.OTHER -> {
                    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                        Desktop.getDesktop().open(apkFile)
                    } else {
                        DesktopSystemActions.openInFileManager(apkFile).getOrThrow()
                    }
                }
            }
            true
        }.getOrDefault(false)
        if (!opened) {
            _installState.value = AppUpdateInstallState.Failed("未能打开安装包，请前往 ${apkFile.parent}")
        }
    }

    override fun openInstallPermissionSettings() = Unit

    override fun resetInstallState() {
        _installState.value = AppUpdateInstallState.Idle
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
