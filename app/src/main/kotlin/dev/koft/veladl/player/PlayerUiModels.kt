package dev.koft.veladl.player

import androidx.compose.runtime.Immutable
import dev.koft.veladl.cast.CastDevice
import dev.koft.veladl.cast.CastSessionState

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

enum class SubtitleStylePreset(val label: String) {
    OUTLINE("描边"),
    SHADOW("阴影"),
    TRANSLUCENT_BOX("半透底"),
    YELLOW_OUTLINE("黄字");

    companion object {
        fun fromName(name: String?): SubtitleStylePreset =
            entries.firstOrNull { it.name == name } ?: OUTLINE
    }
}

@Immutable
data class SubtitleStyleConfig(
    val preset: SubtitleStylePreset = SubtitleStylePreset.OUTLINE,
    val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
    val bottomMarginPercent: Float = DEFAULT_BOTTOM_MARGIN_PERCENT,
    val applyEmbeddedStyles: Boolean = true,
) {
    fun sanitized(): SubtitleStyleConfig = copy(
        fontSizeSp = if (fontSizeSp.isFinite()) {
            fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        } else {
            DEFAULT_FONT_SIZE_SP
        },
        bottomMarginPercent = if (bottomMarginPercent.isFinite()) {
            bottomMarginPercent.coerceIn(MIN_BOTTOM_MARGIN_PERCENT, MAX_BOTTOM_MARGIN_PERCENT)
        } else {
            DEFAULT_BOTTOM_MARGIN_PERCENT
        },
    )

    fun withPreset(nextPreset: SubtitleStylePreset): SubtitleStyleConfig = copy(
        preset = nextPreset,
        // Disable embedded ASS/SSA foreground color spans when selecting yellow so the preset takes visible effect immediately.
        applyEmbeddedStyles = if (nextPreset == SubtitleStylePreset.YELLOW_OUTLINE) {
            false
        } else {
            applyEmbeddedStyles
        },
    )

    fun effectiveTextSizeSp(isLandscape: Boolean): Float {
        val base = sanitized().fontSizeSp
        return if (isLandscape) {
            base
        } else {
            // Keep portrait subtitles compact so narrow screens do not wrap into oversized blocks.
            (base * PORTRAIT_TEXT_SCALE).coerceAtLeast(MIN_FONT_SIZE_SP)
        }
    }

    fun effectivePipTextSizeFraction(): Float {
        val ratio = sanitized().fontSizeSp / DEFAULT_FONT_SIZE_SP
        return (DEFAULT_PIP_TEXT_SIZE_FRACTION * ratio)
            .coerceIn(MIN_PIP_TEXT_SIZE_FRACTION, MAX_PIP_TEXT_SIZE_FRACTION)
    }

    fun effectiveBottomPaddingFraction(
        isInPipMode: Boolean,
        controlsVisible: Boolean,
        isLocked: Boolean,
        panelOpen: Boolean,
        isLandscape: Boolean,
    ): Float {
        val userMargin = sanitized().bottomMarginPercent
        return when {
            isInPipMode -> 0.06f
            controlsVisible && !isLocked && !panelOpen && isLandscape -> maxOf(userMargin, 0.24f)
            controlsVisible && !isLocked && !panelOpen && !isLandscape -> maxOf(userMargin, 0.18f)
            else -> userMargin
        }
    }

    companion object {
        const val MIN_FONT_SIZE_SP = 12f
        const val MAX_FONT_SIZE_SP = 30f
        const val DEFAULT_FONT_SIZE_SP = 19f
        const val PORTRAIT_TEXT_SCALE = 0.84f

        const val DEFAULT_PIP_TEXT_SIZE_FRACTION = 0.0533f
        const val MIN_PIP_TEXT_SIZE_FRACTION = 0.04f
        const val MAX_PIP_TEXT_SIZE_FRACTION = 0.08f

        const val MIN_BOTTOM_MARGIN_PERCENT = 0.02f
        const val MAX_BOTTOM_MARGIN_PERCENT = 0.28f
        const val DEFAULT_BOTTOM_MARGIN_PERCENT = 0.08f
        const val MAX_EFFECTIVE_BOTTOM_PADDING_FRACTION = 0.45f

        fun effectiveBottomPaddingPx(viewHeightPx: Int, bottomPaddingFraction: Float): Int {
            if (viewHeightPx <= 0 || !bottomPaddingFraction.isFinite()) return 0
            val clamped = bottomPaddingFraction.coerceIn(0f, MAX_EFFECTIVE_BOTTOM_PADDING_FRACTION)
            return kotlin.math.round(viewHeightPx * clamped).toInt()
        }
    }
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
    val isPendingDownload: Boolean = false,
    val isFetching: Boolean = false,
    val taskFileIndex: Int = -1,
    val downloadProgress: Float = 0f,
    val canFetchNow: Boolean = false,
)

@Immutable
data class PlayerStreamTelemetry(
    val isStreaming: Boolean = false,
    val downloadSpeedBytes: Long = 0L,
    val downloadProgress: Float = 0f,
    val isCompleted: Boolean = false,
)

@Immutable
data class OnlineSubtitleProviderState(
    val hasSearched: Boolean = false,
    val isSearching: Boolean = false,
    val results: List<OnlineSubtitleCandidate> = emptyList(),
    val errorMessage: String? = null,
)

@Immutable
data class OnlineSubtitleUiState(
    val query: String = "",
    val activeProviderId: OnlineSubtitleProviderId = OnlineSubtitleProviderId.XUNLEI,
    val configuredProviders: Set<OnlineSubtitleProviderId> = setOf(OnlineSubtitleProviderId.XUNLEI),
    val hasSearched: Boolean = false,
    val isSearching: Boolean = false,
    val downloadingId: String? = null,
    val results: List<OnlineSubtitleCandidate> = emptyList(),
    val downloadedIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    val providerStates: Map<OnlineSubtitleProviderId, OnlineSubtitleProviderState> = emptyMap(),
) {
    fun isProviderConfigured(providerId: OnlineSubtitleProviderId): Boolean =
        providerId == OnlineSubtitleProviderId.XUNLEI || providerId in configuredProviders
    fun stateFor(providerId: OnlineSubtitleProviderId): OnlineSubtitleProviderState =
        providerStates[providerId] ?: if (providerId == activeProviderId) {
            OnlineSubtitleProviderState(
                hasSearched = hasSearched,
                isSearching = isSearching,
                results = results,
                errorMessage = errorMessage,
            )
        } else {
            OnlineSubtitleProviderState()
        }

    fun withProviderState(
        providerId: OnlineSubtitleProviderId,
        providerState: OnlineSubtitleProviderState,
    ): OnlineSubtitleUiState {
        val nextMap = providerStates + (providerId to providerState)
        return if (providerId == activeProviderId) {
            copy(
                hasSearched = providerState.hasSearched,
                isSearching = providerState.isSearching,
                results = providerState.results,
                errorMessage = providerState.errorMessage,
                providerStates = nextMap,
            )
        } else {
            copy(providerStates = nextMap)
        }
    }

    fun switchProvider(providerId: OnlineSubtitleProviderId): OnlineSubtitleUiState {
        val currentMap = if (activeProviderId in providerStates) {
            providerStates
        } else {
            providerStates + (activeProviderId to OnlineSubtitleProviderState(
                hasSearched = hasSearched,
                isSearching = isSearching,
                results = results,
                errorMessage = errorMessage,
            ))
        }
        val target = currentMap[providerId] ?: OnlineSubtitleProviderState()
        return copy(
            activeProviderId = providerId,
            hasSearched = target.hasSearched,
            isSearching = target.isSearching,
            results = target.results,
            errorMessage = target.errorMessage,
            providerStates = currentMap,
        )
    }
}

@Immutable
data class CastUiState(
    val session: CastSessionState = CastSessionState(),
    val devices: List<CastDevice> = emptyList(),
    val isScanning: Boolean = false,
    val scanError: String? = null,
) {
    val isConnected: Boolean get() = session.isConnected
}

@Immutable
data class PlayerUiState(
    val title: String = "",
    val fileName: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val bufferingPercent: Int = 0,
    val playerReadSpeedBytes: Long = 0L,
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
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val onlineSubtitles: OnlineSubtitleUiState = OnlineSubtitleUiState(),
    val episodes: List<PlayerEpisodeItem> = emptyList(),
    val currentFileIndex: Int = 0,
    val telemetry: PlayerStreamTelemetry = PlayerStreamTelemetry(),
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val noticeMessage: String? = null,
    val heatmapPoints: List<HeatmapPoint> = emptyList(),
    val cast: CastUiState = CastUiState(),
)

internal sealed interface PlayerOverlaySheet {
    data object Subtitles : PlayerOverlaySheet
    data object Speed : PlayerOverlaySheet
    data object Aspect : PlayerOverlaySheet
    data object Episodes : PlayerOverlaySheet
    data object Cast : PlayerOverlaySheet
    data object More : PlayerOverlaySheet
}
