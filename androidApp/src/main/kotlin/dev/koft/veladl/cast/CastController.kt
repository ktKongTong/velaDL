package dev.koft.veladl.cast

/**
 * Protocol-agnostic remote playback controller. DLNA/UPnP AV is the built-in default;
 * alternative protocols (e.g. Google Cast) can implement this interface later without
 * coupling PlayerActivity or CastSessionManager to SOAP details.
 */
interface CastController {
    suspend fun cast(device: CastDevice, media: CastMediaItem): Result<Unit>
    suspend fun play(device: CastDevice): Result<Unit>
    suspend fun pause(device: CastDevice): Result<Unit>
    suspend fun stop(device: CastDevice): Result<Unit>
    suspend fun seekTo(device: CastDevice, positionMs: Long): Result<Unit>
    suspend fun getTransportState(device: CastDevice): Result<CastTransportState>
    suspend fun getPositionInfo(device: CastDevice): Result<CastPositionInfo>
    suspend fun getVolume(device: CastDevice): Result<Int>
    suspend fun setVolume(device: CastDevice, volumePercent: Int): Result<Unit>
}
