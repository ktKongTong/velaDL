package dev.koft.veladl.desktop.engine

import dev.koft.veladl.domain.model.DownloadStorageMode
import dev.koft.veladl.torrent.Ipv6ProbeResult
import dev.koft.veladl.torrent.TorrentPlatformEnv
import java.io.File
import java.net.Inet6Address
import java.net.NetworkInterface
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/**
 * Pure-JVM Desktop implementation of [TorrentPlatformEnv] so Desktop reuses the exact same
 * [dev.koft.veladl.torrent.TorrentEngineManager] as Android.
 */
class DesktopTorrentPlatformEnv(
    private val appDataDir: File,
    private val cacheDir: File,
    private val downloadDirProvider: () -> File,
) : TorrentPlatformEnv {

    init {
        migrateLegacyFastResumeFiles()
    }

    override fun filesDir(): File = appDataDir.apply { mkdirs() }

    override fun cacheDir(): File = cacheDir.apply { mkdirs() }

    override fun resolveDownloadDirectory(storageMode: DownloadStorageMode): File =
        downloadDirProvider().apply { mkdirs() }

    override fun availableFreeSpaceBytes(dir: File): Long =
        dir.apply { mkdirs() }.usableSpace

    override fun probeGlobalIpv6(): Ipv6ProbeResult {
        val globalIpv6 = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet6Address>()
                .firstOrNull { addr ->
                    !addr.isLoopbackAddress &&
                        !addr.isLinkLocalAddress &&
                        !addr.isSiteLocalAddress &&
                        !addr.isMulticastAddress &&
                        !addr.isAnyLocalAddress &&
                        ((addr.address[0].toInt() and 0xfe) != 0xfc)
                }
                ?.hostAddress
                ?.substringBefore('%')
        }.getOrNull()
        val reason = if (globalIpv6 != null) "公网 IPv6 可用" else "未检测到可用公网 IPv6"
        return Ipv6ProbeResult(globalIpv6 = globalIpv6, reason = reason)
    }

    override fun registerNetworkChangeListener(onChange: () -> Unit) = Unit

    override fun unregisterNetworkChangeListener() = Unit

    override fun prepareNativeLibrary(): Result<Unit> = synchronized(nativeLock) {
        runCatching {
            val existingPath = System.getProperty("libtorrent4j.jni.path")
            if (!existingPath.isNullOrBlank() && File(existingPath).isFile) return@runCatching
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            val arch = System.getProperty("os.arch").orEmpty().lowercase()
            val (resourcePath, fileName) = when {
                ("mac" in osName || "darwin" in osName) && (arch == "aarch64" || arch == "arm64") ->
                    "/lib/arm64/libtorrent4j.dylib" to "libtorrent4j.dylib"
                "linux" in osName && (arch == "amd64" || arch == "x86_64") ->
                    "/lib/x86_64/libtorrent4j.so" to "libtorrent4j.so"
                "win" in osName && (arch == "amd64" || arch == "x86_64") ->
                    "/lib/x86_64/libtorrent4j.dll" to "libtorrent4j.dll"
                else -> throw UnsupportedOperationException("No bundled libtorrent4j binary for $osName/$arch")
            }
            val stream = javaClass.getResourceAsStream(resourcePath)
                ?: throw IllegalStateException("Missing bundled native library resource: $resourcePath")
            val nativesDir = File(appDataDir, "natives").apply { mkdirs() }
            val target = File(nativesDir, fileName)
            val bytes = stream.use { it.readBytes() }
            val expectedSha = sha256Hex(bytes)
            val upToDate = target.isFile &&
                target.length() == bytes.size.toLong() &&
                runCatching { sha256Hex(target.readBytes()) == expectedSha }.getOrDefault(false)
            if (!upToDate) {
                val tmp = File(nativesDir, "$fileName.${UUID.randomUUID()}.tmp")
                try {
                    tmp.writeBytes(bytes)
                    try {
                        Files.move(
                            tmp.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            }
            System.setProperty("libtorrent4j.jni.path", target.absolutePath)
        }
    }

    /**
     * One-shot non-destructive copy of legacy `fastresume/<hash>.torrent` / `.fastresume` files
     * created by the removed DesktopTorrentEngine into TorrentEngineManager's `torrents/` layout.
     */
    private fun migrateLegacyFastResumeFiles() {
        val legacyDir = File(appDataDir, "fastresume")
        if (!legacyDir.isDirectory) return
        val targetDir = File(appDataDir, "torrents").apply { mkdirs() }
        legacyDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val destName = when {
                file.name.endsWith(".torrent") -> file.name
                file.name.endsWith(".fastresume") -> file.name.removeSuffix(".fastresume") + ".resume"
                file.name == "session.state" -> file.name
                else -> return@forEach
            }
            val dest = File(targetDir, destName)
            if (!dest.exists()) {
                runCatching { file.copyTo(dest, overwrite = false) }
            }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private val nativeLock = Any()
    }
}
