package dev.koft.veladl.player

import androidx.compose.runtime.Immutable

enum class PlayerAspectMode(val label: String) {
    FIT("适应"),
    ZOOM("裁剪填充"),
    FILL("拉伸"),
}

enum class PlayerOrientationMode(val label: String) {
    AUTO("自动"),
    LANDSCAPE("横屏"),
    PORTRAIT("竖屏"),
}

@Immutable
data class PlayerTrackOption(
    val id: String,
    val label: String,
    val detail: String = "",
    val sourceTag: String = "",
    val selected: Boolean = false,
    val isExternal: Boolean = false,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val subtitleUri: String? = null,
)

@Immutable
data class PlayerStreamTelemetry(
    val isStreaming: Boolean = false,
    val downloadSpeedBytes: Long = 0L,
    val downloadProgress: Float = 0f,
    val isCompleted: Boolean = false,
)

@Immutable
data class OnlineSubtitleUiState(
    val query: String = "",
    val hasSearched: Boolean = false,
    val isSearching: Boolean = false,
    val downloadingId: String? = null,
    val results: List<OnlineSubtitleCandidate> = emptyList(),
    val downloadedIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
)

@Immutable
data class PlayerUiState(
    val title: String = "",
    val fileName: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val longPressDefaultSpeed: Float = 2.0f,
    val aspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    val orientationMode: PlayerOrientationMode = PlayerOrientationMode.AUTO,
    val isLocked: Boolean = false,
    val isInPipMode: Boolean = false,
    val isPipSupported: Boolean = true,
    val errorMessage: String? = null,
    val audioTracks: List<PlayerTrackOption> = emptyList(),
    val subtitleTracks: List<PlayerTrackOption> = emptyList(),
    val selectedExternalSubtitleId: String? = null,
    val subtitlesDisabled: Boolean = false,
    val onlineSubtitles: OnlineSubtitleUiState = OnlineSubtitleUiState(),
    val episodes: List<PlayerEpisodeItem> = emptyList(),
    val currentFileIndex: Int = 0,
    val telemetry: PlayerStreamTelemetry = PlayerStreamTelemetry(),
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val noticeMessage: String? = null,
)

internal sealed interface PlayerOverlaySheet {
    data object Subtitles : PlayerOverlaySheet
    data object Speed : PlayerOverlaySheet
    data object Aspect : PlayerOverlaySheet
    data object Episodes : PlayerOverlaySheet
    data object More : PlayerOverlaySheet
}
