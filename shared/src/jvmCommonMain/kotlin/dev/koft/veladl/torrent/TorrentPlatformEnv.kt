package dev.koft.veladl.torrent

import dev.koft.veladl.domain.model.DownloadStorageMode
import java.io.File

data class Ipv6ProbeResult(
    val globalIpv6: String?,
    val reason: String,
)

/**
 * Minimal platform environment abstraction allowing [TorrentEngineManager] to run identically
 * on Android and Desktop with zero duplicated BitTorrent logic.
 */
interface TorrentPlatformEnv {
    fun filesDir(): File
    fun cacheDir(): File
    fun resolveDownloadDirectory(storageMode: DownloadStorageMode): File
    fun availableFreeSpaceBytes(dir: File): Long
    fun probeGlobalIpv6(): Ipv6ProbeResult
    fun registerNetworkChangeListener(onChange: () -> Unit)
    fun unregisterNetworkChangeListener()
    fun prepareNativeLibrary(): Result<Unit> = Result.success(Unit)
}
