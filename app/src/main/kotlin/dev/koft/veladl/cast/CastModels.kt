package dev.koft.veladl.cast

import androidx.compose.runtime.Immutable

enum class CastTransportState {
    STOPPED,
    PLAYING,
    PAUSED,
    TRANSITIONING,
    NO_MEDIA_PRESENT,
    UNKNOWN;

    companion object {
        fun fromDlna(raw: String?): CastTransportState = when (raw?.trim()?.uppercase()) {
            "PLAYING" -> PLAYING
            "PAUSED_PLAYBACK", "PAUSED_RECORDING", "PAUSED" -> PAUSED
            "TRANSITIONING" -> TRANSITIONING
            "STOPPED" -> STOPPED
            "NO_MEDIA_PRESENT" -> NO_MEDIA_PRESENT
            else -> UNKNOWN
        }
    }
}

@Immutable
data class CastDevice(
    val id: String,
    val friendlyName: String,
    val host: String,
    val location: String,
    val avTransportControlUrl: String,
    val avTransportServiceType: String = "urn:schemas-upnp-org:service:AVTransport:1",
    val renderingControlUrl: String? = null,
    val renderingControlServiceType: String = "urn:schemas-upnp-org:service:RenderingControl:1",
    val manufacturer: String? = null,
    val modelName: String? = null,
) {
    val supportsVolume: Boolean
        get() = !renderingControlUrl.isNullOrBlank()
}

@Immutable
data class CastSubtitle(
    val url: String,
    val mimeType: String,
    val extension: String,
    val language: String? = null,
    val label: String? = null,
)

@Immutable
data class CastMediaItem(
    val taskId: String,
    val fileIndex: Int,
    val title: String,
    val fileName: String,
    val mediaUrl: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val initialPositionMs: Long = 0L,
    val subtitle: CastSubtitle? = null,
)

data class CastPositionInfo(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

@Immutable
data class CastSessionState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val device: CastDevice? = null,
    val media: CastMediaItem? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int = 50,
    val supportsVolume: Boolean = false,
    val lanShareUrl: String? = null,
    val lanShareTaskId: String? = null,
    val lanShareFileIndex: Int? = null,
    val transportState: CastTransportState = CastTransportState.STOPPED,
    val errorMessage: String? = null,
    val includeSubtitle: Boolean = true,
) {
    val isLanActive: Boolean
        get() = isConnected || !lanShareUrl.isNullOrBlank()
}
