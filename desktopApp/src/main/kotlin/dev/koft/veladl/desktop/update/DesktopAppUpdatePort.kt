package dev.koft.veladl.desktop.update

import dev.koft.veladl.data.update.AppUpdateChecker
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.data.update.SharedAppUpdatePort
import dev.koft.veladl.desktop.platform.DesktopOs
import dev.koft.veladl.desktop.platform.DesktopPlatformPaths
import dev.koft.veladl.desktop.platform.DesktopSystemActions
import dev.koft.veladl.ui.platform.AppUpdatePort
import okhttp3.OkHttpClient
import java.awt.Desktop
import java.io.File

/**
 * Desktop [AppUpdatePort] delegating release checks and downloads to [SharedAppUpdatePort],
 * while keeping OS installer launch and browser fallback local to desktopApp.
 */
class DesktopAppUpdatePort(
    checker: AppUpdateChecker,
    okHttpClient: OkHttpClient,
    updatesDir: File,
    urlValidator: (String) -> Boolean = { it.startsWith("https://", ignoreCase = true) },
) : AppUpdatePort by SharedAppUpdatePort(
    checker = checker,
    okHttpClient = okHttpClient,
    updatesDir = updatesDir,
    userAgent = "velaDL-Desktop",
    urlValidator = urlValidator,
    onNoDownloadUrls = { release -> DesktopSystemActions.openUrl(release.htmlUrl) },
    onLaunchInstaller = ::openDesktopInstaller,
)

private fun openDesktopInstaller(file: File, setState: (AppUpdateInstallState) -> Unit): Boolean {
    setState(AppUpdateInstallState.ReadyToInstall(file))
    val opened = runCatching {
        when (DesktopPlatformPaths.detectOs()) {
            DesktopOs.MACOS -> ProcessBuilder("open", file.absolutePath).start()
            DesktopOs.WINDOWS, DesktopOs.LINUX, DesktopOs.OTHER -> {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(file)
                } else {
                    DesktopSystemActions.openInFileManager(file).getOrThrow()
                }
            }
        }
        true
    }.getOrDefault(false)
    if (!opened) {
        setState(AppUpdateInstallState.Failed("未能打开安装包，请前往 ${file.parent}"))
    }
    return opened
}
