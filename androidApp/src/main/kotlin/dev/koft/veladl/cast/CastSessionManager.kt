package dev.koft.veladl.cast

import dev.koft.veladl.domain.model.guessVideoMimeType
import dev.koft.veladl.server.LanStreamServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates on-demand [LanStreamServer] lifecycle, SSDP device discovery, and
 * active [CastController] playback polling across PlayerActivity and ForegroundService.
 */
class CastSessionManager(
    private val lanStreamServer: LanStreamServer,
    private val ssdpDiscovery: SsdpDiscovery,
    private val castController: CastController = DlnaCastController(),
    private val deviceDiscoverer: suspend (onDeviceFound: (CastDevice) -> Unit) -> List<CastDevice> = { cb ->
        ssdpDiscovery.discover(onDeviceFound = cb)
    },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(CastSessionState())
    val state: StateFlow<CastSessionState> = _state.asStateFlow()

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    private val scanSeq = AtomicLong(0L)
    private val castSeq = AtomicLong(0L)

    @Volatile
    private var scanJob: Job? = null

    @Volatile
    private var castJob: Job? = null

    @Volatile
    private var pollJob: Job? = null

    private var lastSeekAtMs: Long = 0L

    val isActiveForService: Boolean
        get() = _state.value.isLanActive || lanStreamServer.status.value.running

    fun startDiscovery() {
        val mySeq = scanSeq.incrementAndGet()
        scanJob?.cancel()
        _isScanning.value = true
        _scanError.value = null
        val collected = ConcurrentHashMap<String, CastDevice>()
        scanJob = scope.launch {
            try {
                val result = deviceDiscoverer { device ->
                    if (scanSeq.get() != mySeq) return@deviceDiscoverer
                    collected[device.id] = device
                    _devices.value = collected.values.sortedBy { it.friendlyName.lowercase() }
                }
                if (scanSeq.get() == mySeq) {
                    _devices.value = result
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (scanSeq.get() == mySeq) {
                    _scanError.value = err.message ?: "搜索投屏设备失败"
                }
            } finally {
                if (scanSeq.get() == mySeq) {
                    _isScanning.value = false
                }
            }
        }
    }

    fun setIncludeSubtitle(include: Boolean) {
        _state.update { it.copy(includeSubtitle = include) }
    }

    /**
     * Generates an on-demand LAN streaming URL for copy/share fallback without requiring a DLNA device.
     */
    fun prepareLanShareUrl(
        taskId: String,
        fileIndex: Int,
        fileName: String,
        completedLocalFile: File?,
    ): Result<String> {
        val normalizedTaskId = taskId.lowercase()
        val urlResult = if (completedLocalFile != null && completedLocalFile.isFile) {
            lanStreamServer.registerLocalFileUrl(completedLocalFile, fileName)
        } else {
            lanStreamServer.registerTaskStreamUrl(normalizedTaskId, fileIndex, fileName)
        }
        return urlResult.onSuccess { url ->
            _state.update {
                it.copy(
                    lanShareUrl = url,
                    lanShareTaskId = normalizedTaskId,
                    lanShareFileIndex = fileIndex,
                    errorMessage = null,
                )
            }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "生成局域网链接失败") }
        }
    }

    /**
     * Closes the standalone LAN sharing server when no DLNA device is connected.
     */
    fun closeLanShare() {
        if (_state.value.isConnected || _state.value.isConnecting) return
        lanStreamServer.stop()
        _state.update {
            it.copy(
                lanShareUrl = null,
                lanShareTaskId = null,
                lanShareFileIndex = null,
                errorMessage = null,
            )
        }
    }

    fun castToDevice(
        device: CastDevice,
        taskId: String,
        fileIndex: Int,
        title: String,
        fileName: String,
        completedLocalFile: File?,
        sizeBytes: Long,
        initialPositionMs: Long,
        subtitleFile: File? = null,
        subtitleMimeType: String? = null,
        subtitleExtension: String? = null,
        subtitleLanguage: String? = null,
        subtitleLabel: String? = null,
    ) {
        val normalizedTaskId = taskId.lowercase()
        val previous = _state.value
        val hadActiveLanForSameItem = previous.isLanActive &&
            previous.lanShareTaskId.equals(normalizedTaskId, ignoreCase = true) &&
            previous.lanShareFileIndex == fileIndex

        val myCastSeq = castSeq.incrementAndGet()
        castJob?.cancel()
        pollJob?.cancel()
        pollJob = null

        _state.update {
            it.copy(
                isConnecting = true,
                device = device,
                supportsVolume = device.supportsVolume,
                errorMessage = null,
            )
        }
        castJob = scope.launch {
            try {
                val mediaResult = buildCastMediaItem(
                    taskId = normalizedTaskId,
                    fileIndex = fileIndex,
                    title = title,
                    fileName = fileName,
                    completedLocalFile = completedLocalFile,
                    sizeBytes = sizeBytes,
                    initialPositionMs = initialPositionMs,
                    subtitleFile = subtitleFile,
                    subtitleMimeType = subtitleMimeType,
                    subtitleExtension = subtitleExtension,
                    subtitleLanguage = subtitleLanguage,
                    subtitleLabel = subtitleLabel,
                )
                if (castSeq.get() != myCastSeq) return@launch

                val media = mediaResult.getOrElse { err ->
                    if (!hadActiveLanForSameItem) {
                        lanStreamServer.stop()
                    }
                    _state.update {
                        it.copy(
                            isConnecting = false,
                            isConnected = false,
                            lanShareUrl = if (hadActiveLanForSameItem) it.lanShareUrl else null,
                            lanShareTaskId = if (hadActiveLanForSameItem) it.lanShareTaskId else null,
                            lanShareFileIndex = if (hadActiveLanForSameItem) it.lanShareFileIndex else null,
                            errorMessage = err.message ?: "无法创建局域网投屏地址",
                        )
                    }
                    return@launch
                }

                _state.update {
                    it.copy(
                        lanShareUrl = media.mediaUrl,
                        lanShareTaskId = normalizedTaskId,
                        lanShareFileIndex = fileIndex,
                        media = media,
                    )
                }

                val castResult = castController.cast(device, media)
                if (castSeq.get() != myCastSeq) return@launch

                castResult
                    .onSuccess {
                        val initialVolume = if (device.supportsVolume) {
                            castController.getVolume(device).getOrDefault(50)
                        } else {
                            50
                        }
                        if (castSeq.get() != myCastSeq) return@onSuccess
                        _state.update {
                            it.copy(
                                isConnecting = false,
                                isConnected = true,
                                isPlaying = true,
                                isBuffering = true,
                                device = device,
                                media = media,
                                positionMs = initialPositionMs,
                                volumePercent = initialVolume,
                                supportsVolume = device.supportsVolume,
                                transportState = CastTransportState.TRANSITIONING,
                                errorMessage = null,
                            )
                        }
                        startPolling(device, myCastSeq)
                    }
                    .onFailure { err ->
                        if (castSeq.get() != myCastSeq) return@onFailure
                        if (!hadActiveLanForSameItem) {
                            lanStreamServer.stop()
                        }
                        _state.update {
                            it.copy(
                                isConnecting = false,
                                isConnected = false,
                                isPlaying = false,
                                isBuffering = false,
                                lanShareUrl = if (hadActiveLanForSameItem) it.lanShareUrl else null,
                                lanShareTaskId = if (hadActiveLanForSameItem) it.lanShareTaskId else null,
                                lanShareFileIndex = if (hadActiveLanForSameItem) it.lanShareFileIndex else null,
                                errorMessage = err.message ?: "投屏连接失败",
                            )
                        }
                    }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun togglePlayPause() {
        val snapshot = _state.value
        val device = snapshot.device ?: return
        if (!snapshot.isConnected) return
        scope.launch {
            val action = if (snapshot.isPlaying) castController.pause(device) else castController.play(device)
            action.onSuccess {
                _state.update {
                    it.copy(
                        isPlaying = !snapshot.isPlaying,
                        transportState = if (!snapshot.isPlaying) CastTransportState.PLAYING else CastTransportState.PAUSED,
                        errorMessage = null,
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val snapshot = _state.value
        val device = snapshot.device ?: return
        if (!snapshot.isConnected) return
        val clamped = if (snapshot.durationMs > 0L) {
            positionMs.coerceIn(0L, snapshot.durationMs)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        lastSeekAtMs = System.currentTimeMillis()
        _state.update { it.copy(positionMs = clamped) }
        scope.launch {
            castController.seekTo(device, clamped).onFailure { err ->
                _state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        seekTo(_state.value.positionMs + deltaMs)
    }

    fun setVolume(volumePercent: Int) {
        val snapshot = _state.value
        val device = snapshot.device ?: return
        if (!snapshot.isConnected || !device.supportsVolume) return
        val clamped = volumePercent.coerceIn(0, 100)
        _state.update { it.copy(volumePercent = clamped) }
        scope.launch {
            castController.setVolume(device, clamped).onFailure { err ->
                _state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    /**
     * Stops remote playback (best-effort), cancels in-flight connect/poll jobs, closes the LAN socket,
     * revokes the session token, and returns the last known position so local ExoPlayer can resume.
     */
    fun stopCast(closeLanServer: Boolean = true): Long {
        val snapshot = _state.value
        val lastPositionMs = snapshot.positionMs
        val device = snapshot.device
        castSeq.incrementAndGet()
        castJob?.cancel()
        castJob = null
        pollJob?.cancel()
        pollJob = null
        if (device != null && snapshot.isConnected) {
            scope.launch {
                withTimeoutOrNull(2_000L) {
                    castController.stop(device)
                }
            }
        }
        if (closeLanServer) {
            lanStreamServer.stop()
        }
        _state.update {
            CastSessionState(includeSubtitle = it.includeSubtitle)
        }
        return lastPositionMs
    }

    fun stopAll() {
        scanSeq.incrementAndGet()
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        stopCast(closeLanServer = true)
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun buildCastMediaItem(
        taskId: String,
        fileIndex: Int,
        title: String,
        fileName: String,
        completedLocalFile: File?,
        sizeBytes: Long,
        initialPositionMs: Long,
        subtitleFile: File?,
        subtitleMimeType: String?,
        subtitleExtension: String?,
        subtitleLanguage: String?,
        subtitleLabel: String?,
    ): Result<CastMediaItem> {
        lanStreamServer.clearRegisteredRoutes()
        val mediaUrl = if (completedLocalFile != null && completedLocalFile.isFile) {
            lanStreamServer.registerLocalFileUrl(completedLocalFile, fileName)
        } else {
            lanStreamServer.registerTaskStreamUrl(taskId, fileIndex, fileName)
        }.getOrElse { return Result.failure(it) }

        val castSub = if (_state.value.includeSubtitle && subtitleFile != null && subtitleFile.isFile) {
            val mime = subtitleMimeType?.takeIf { it.isNotBlank() } ?: "text/srt"
            val ext = subtitleExtension?.takeIf { it.isNotBlank() } ?: subtitleFile.extension.ifBlank { "srt" }
            val subUrl = lanStreamServer.registerSubtitleUrl(subtitleFile, mime, subtitleFile.name).getOrNull()
            subUrl?.let {
                CastSubtitle(
                    url = it,
                    mimeType = mime,
                    extension = ext,
                    language = subtitleLanguage,
                    label = subtitleLabel,
                )
            }
        } else {
            null
        }

        return Result.success(
            CastMediaItem(
                taskId = taskId,
                fileIndex = fileIndex,
                title = title,
                fileName = fileName,
                mediaUrl = mediaUrl,
                mimeType = guessVideoMimeType(fileName),
                sizeBytes = sizeBytes.takeIf { it > 0L } ?: (completedLocalFile?.length() ?: 0L),
                initialPositionMs = initialPositionMs,
                subtitle = castSub,
            ),
        )
    }

    private fun startPolling(device: CastDevice, myCastSeq: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive &&
                castSeq.get() == myCastSeq &&
                _state.value.isConnected &&
                _state.value.device?.id == device.id
            ) {
                val transport = castController.getTransportState(device).getOrNull()
                val pos = castController.getPositionInfo(device).getOrNull()
                val vol = if (device.supportsVolume) {
                    castController.getVolume(device).getOrNull()
                } else {
                    null
                }
                if (castSeq.get() != myCastSeq) break
                val skipPos = (System.currentTimeMillis() - lastSeekAtMs) < 1_800L
                _state.update { current ->
                    val nextTransport = transport ?: current.transportState
                    val nextPos = if (!skipPos && pos != null && pos.positionMs >= 0L) pos.positionMs else current.positionMs
                    val nextDur = if (pos != null && pos.durationMs > 0L) pos.durationMs else current.durationMs
                    current.copy(
                        transportState = nextTransport,
                        isPlaying = nextTransport == CastTransportState.PLAYING || nextTransport == CastTransportState.TRANSITIONING,
                        isBuffering = nextTransport == CastTransportState.TRANSITIONING,
                        positionMs = nextPos,
                        durationMs = nextDur,
                        volumePercent = vol ?: current.volumePercent,
                    )
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 1_500L
    }
}
