package dev.koft.veladl.player

import android.content.Context
import android.media.AudioManager
import android.view.LayoutInflater
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.koft.veladl.R
import dev.koft.veladl.domain.model.formatSpeed
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class ActiveDragMode {
    NONE,
    IGNORED,
    SEEK,
    BRIGHTNESS,
    VOLUME,
    LONG_PRESS_SPEED,
    PINCH,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    player: Player,
    state: PlayerUiState,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetSpeed: (Float, Boolean) -> Unit,
    onSetTemporarySpeed: (Float) -> Unit,
    onSetLongPressDefaultSpeed: (Float) -> Unit,
    onCycleAspectMode: () -> Unit,
    onSetAspectMode: (PlayerAspectMode) -> Unit,
    onToggleOrientation: () -> Unit,
    onToggleLock: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenExternal: () -> Unit,
    onRetry: () -> Unit,
    onSelectAudioTrack: (PlayerTrackOption) -> Unit,
    onSelectSubtitleTrack: (PlayerTrackOption?) -> Unit,
    onImportLocalSubtitle: () -> Unit,
    onSelectEpisode: (PlayerEpisodeItem) -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onPlayerViewReady: (PlayerView) -> Unit,
    onClearNotice: () -> Unit,
    getCurrentBrightness: () -> Float,
    setCurrentBrightness: (Float) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var activeSheet by remember { mutableStateOf<PlayerOverlaySheet?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    // Live gesture HUD states
    var dragSeekPreviewMs by remember { mutableStateOf<Long?>(null) }
    var dragSeekDeltaMs by remember { mutableLongStateOf(0L) }
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var longPressSpeedActive by remember { mutableStateOf(false) }
    var longPressSpeedValue by remember { mutableFloatStateOf(state.longPressDefaultSpeed) }
    var longPressLockArmed by remember { mutableStateOf(false) }
    var doubleTapFeedback by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var isScrubbingBar by remember { mutableStateOf(false) }
    var scrubBarRatio by remember { mutableFloatStateOf(0f) }

    val latestState by rememberUpdatedState(state)
    val latestOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnSeekBy by rememberUpdatedState(onSeekBy)
    val latestOnSetSpeed by rememberUpdatedState(onSetSpeed)
    val latestOnSetTempSpeed by rememberUpdatedState(onSetTemporarySpeed)
    val latestOnSetAspect by rememberUpdatedState(onSetAspectMode)

    // Hide controls when entering PiP.
    LaunchedEffect(state.isInPipMode) {
        if (state.isInPipMode) {
            controlsVisible = false
            activeSheet = null
        }
    }

    // Auto-hide controls after inactivity while playing.
    LaunchedEffect(controlsVisible, state.isPlaying, activeSheet, isScrubbingBar, state.isLocked) {
        if (controlsVisible && state.isPlaying && activeSheet == null && !isScrubbingBar && !state.isLocked) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    // Auto-dismiss transient feedback pills.
    LaunchedEffect(doubleTapFeedback) {
        if (doubleTapFeedback != null) {
            delay(650L)
            doubleTapFeedback = null
        }
    }
    LaunchedEffect(state.noticeMessage) {
        if (state.noticeMessage != null) {
            delay(2_200L)
            onClearNotice()
        }
    }

    val edgeGuardPx = with(density) { 24.dp.toPx() }
    val speedStepPx = with(density) { 46.dp.toPx() }
    val lockDragThresholdPx = with(density) { 92.dp.toPx() }
    val touchSlopPx = with(density) { 12.dp.toPx() }

    val maxVolume = remember(audioManager) {
        audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }

    var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }
    var brightnessHideJob by remember { mutableStateOf<Job?>(null) }
    var volumeHideJob by remember { mutableStateOf<Job?>(null) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapZone by remember { mutableIntStateOf(Int.MIN_VALUE) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewSize = it },
    ) {
        // Video surface via PlayerView (SurfaceView for HDR10/10-bit HEVC + crisp PiP + SubtitleView).
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.player_view, null, false) as PlayerView).apply {
                    useController = false
                    this.player = player
                    keepScreenOn = state.isPlaying
                    onPlayerViewReady(this)
                }
            },
            update = { playerView ->
                if (playerView.player !== player) {
                    playerView.player = player
                }
                playerView.resizeMode = when (state.aspectMode) {
                    PlayerAspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    PlayerAspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    PlayerAspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
                playerView.keepScreenOn = state.isPlaying
            },
        )

        // Unified gesture layer (disabled in PiP).
        if (!state.isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.isLocked, edgeGuardPx, speedStepPx, lockDragThresholdPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            if (PlayerGestures.isInEdgeGuardZone(down.position.x, w, edgeGuardPx)) {
                                return@awaitEachGesture
                            }

                            if (latestState.isLocked) {
                                // Only handle simple tap to reveal/hide the unlock button while locked.
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        val moved = hypot(
                                            change.position.x - down.position.x,
                                            change.position.y - down.position.y,
                                        )
                                        if (moved < touchSlopPx) {
                                            controlsVisible = !controlsVisible
                                        }
                                        break
                                    }
                                }
                                return@awaitEachGesture
                            }

                            var dragMode = ActiveDragMode.NONE
                            var lastPos = down.position
                            var longPressAnchor = down.position
                            var preBoostSpeed = latestState.playbackSpeed
                            var activeBoostSpeed = latestState.longPressDefaultSpeed
                            var seekStartMs = latestState.positionMs
                            var startBrightness = getCurrentBrightness()
                            var startVolumeNorm = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
                            var pinchStartSpan = 0f
                            var pinchApplied = false
                            var enteredLongPress = false
                            var committedLongPressLock = false
                            var committedNormalRelease = false

                            try {
                                // Phase 1: wait up to 320ms for either long press activation, drag past slop, or tap up.
                                val downTimeMs = System.currentTimeMillis()
                                var pointerEnded = false

                                while (!pointerEnded && dragMode == ActiveDragMode.NONE) {
                                    val elapsed = System.currentTimeMillis() - downTimeMs
                                    if (elapsed >= LONG_PRESS_TIMEOUT_MS) {
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        dragMode = ActiveDragMode.LONG_PRESS_SPEED
                                        enteredLongPress = true
                                        longPressAnchor = lastPos
                                        preBoostSpeed = latestState.playbackSpeed
                                        activeBoostSpeed = latestState.longPressDefaultSpeed
                                        longPressSpeedValue = activeBoostSpeed
                                        longPressLockArmed = false
                                        longPressSpeedActive = true
                                        controlsVisible = false
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        latestOnSetTempSpeed(activeBoostSpeed)
                                        break
                                    }
                                    val remaining = LONG_PRESS_TIMEOUT_MS - elapsed
                                    val ev = withTimeoutOrNull(remaining) {
                                        awaitPointerEvent(PointerEventPass.Main)
                                    }
                                    if (ev == null) {
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        dragMode = ActiveDragMode.LONG_PRESS_SPEED
                                        enteredLongPress = true
                                        longPressAnchor = lastPos
                                        preBoostSpeed = latestState.playbackSpeed
                                        activeBoostSpeed = latestState.longPressDefaultSpeed
                                        longPressSpeedValue = activeBoostSpeed
                                        longPressLockArmed = false
                                        longPressSpeedActive = true
                                        controlsVisible = false
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        latestOnSetTempSpeed(activeBoostSpeed)
                                        break
                                    }

                                    if (ev.changes.count { it.pressed } >= 2) {
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        dragMode = ActiveDragMode.PINCH
                                        pinchStartSpan = ev.calculateCentroidSize(useCurrent = true)
                                        pinchApplied = false
                                        break
                                    }

                                    val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    lastPos = change.position
                                    if (!change.pressed) {
                                        pointerEnded = true
                                        break
                                    }

                                    val dx = change.position.x - down.position.x
                                    val dy = change.position.y - down.position.y
                                    if (hypot(dx, dy) > touchSlopPx) {
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        change.consume()
                                        if (abs(dx) >= abs(dy)) {
                                            if (latestState.durationMs > 0L) {
                                                dragMode = ActiveDragMode.SEEK
                                                seekStartMs = latestState.positionMs
                                                dragSeekPreviewMs = seekStartMs
                                                dragSeekDeltaMs = 0L
                                            } else {
                                                // Prevent falling through into LONG_PRESS_SPEED when swiping a live/unknown-duration stream.
                                                dragMode = ActiveDragMode.IGNORED
                                            }
                                        } else {
                                            if (down.position.x < w * 0.5f) {
                                                dragMode = ActiveDragMode.BRIGHTNESS
                                                brightnessHideJob?.cancel()
                                                brightnessHideJob = null
                                                startBrightness = getCurrentBrightness()
                                                brightnessHud = startBrightness
                                            } else {
                                                dragMode = ActiveDragMode.VOLUME
                                                volumeHideJob?.cancel()
                                                volumeHideJob = null
                                                startVolumeNorm = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
                                                volumeHud = startVolumeNorm
                                            }
                                        }
                                    }
                                }

                                // Handle quick tap (single vs double tap).
                                if (pointerEnded && dragMode == ActiveDragMode.NONE) {
                                    committedNormalRelease = true
                                    val now = System.currentTimeMillis()
                                    val zone = PlayerGestures.resolveDoubleTapZone(down.position.x, w)
                                    if (zone == lastTapZone && (now - lastTapTimeMs) <= DOUBLE_TAP_WINDOW_MS) {
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        lastTapTimeMs = 0L
                                        lastTapZone = Int.MIN_VALUE
                                        when (zone) {
                                            -1 -> {
                                                latestOnSeekBy(-10_000L)
                                                doubleTapFeedback = -1 to now
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            1 -> {
                                                latestOnSeekBy(10_000L)
                                                doubleTapFeedback = 1 to now
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            else -> {
                                                latestOnTogglePlayPause()
                                                doubleTapFeedback = 0 to now
                                            }
                                        }
                                    } else {
                                        lastTapTimeMs = now
                                        lastTapZone = zone
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = scope.launch {
                                            delay(DOUBLE_TAP_WINDOW_MS)
                                            controlsVisible = !controlsVisible
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                // Phase 2: track active drag until pointer release.
                                while (!pointerEnded) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    if (dragMode == ActiveDragMode.PINCH) {
                                        val pressedCount = ev.changes.count { it.pressed }
                                        if (pressedCount >= 2 && pinchStartSpan > 0f && !pinchApplied) {
                                            val span = ev.calculateCentroidSize(useCurrent = true)
                                            val ratio = span / pinchStartSpan
                                            if (ratio > 1.18f) {
                                                latestOnSetAspect(PlayerAspectMode.ZOOM)
                                                pinchApplied = true
                                            } else if (ratio < 0.82f) {
                                                latestOnSetAspect(PlayerAspectMode.FIT)
                                                pinchApplied = true
                                            }
                                            ev.changes.forEach { it.consume() }
                                        }
                                        if (pressedCount == 0) pointerEnded = true
                                        continue
                                    }

                                    val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    val pos = change.position
                                    when (dragMode) {
                                        ActiveDragMode.LONG_PRESS_SPEED -> {
                                            val dx = pos.x - longPressAnchor.x
                                            val dy = pos.y - longPressAnchor.y
                                            val nextSpeed = PlayerGestures.computeLongPressDragSpeed(
                                                anchorSpeed = latestState.longPressDefaultSpeed,
                                                dragDeltaX = dx,
                                                stepPx = speedStepPx,
                                            )
                                            if (nextSpeed != activeBoostSpeed) {
                                                activeBoostSpeed = nextSpeed
                                                longPressSpeedValue = nextSpeed
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                latestOnSetTempSpeed(nextSpeed)
                                            }
                                            val nextLockArmed = PlayerGestures.shouldLockLongPressSpeed(
                                                dragDeltaY = dy,
                                                thresholdPx = lockDragThresholdPx,
                                            )
                                            if (nextLockArmed != longPressLockArmed) {
                                                longPressLockArmed = nextLockArmed
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                        ActiveDragMode.SEEK -> {
                                            val dx = pos.x - down.position.x
                                            val deltaMs = PlayerGestures.computeSeekDeltaMs(
                                                dragDeltaX = dx,
                                                widthPx = w,
                                                durationMs = latestState.durationMs,
                                            )
                                            val targetMs = (seekStartMs + deltaMs).coerceIn(0L, latestState.durationMs)
                                            dragSeekDeltaMs = targetMs - seekStartMs
                                            dragSeekPreviewMs = targetMs
                                        }
                                        ActiveDragMode.BRIGHTNESS -> {
                                            val dy = pos.y - down.position.y
                                            val next = (startBrightness + PlayerGestures.computeVerticalDelta(dy, h))
                                                .coerceIn(0.02f, 1.0f)
                                            setCurrentBrightness(next)
                                            brightnessHud = next
                                        }
                                        ActiveDragMode.VOLUME -> {
                                            val dy = pos.y - down.position.y
                                            val nextNorm = (startVolumeNorm + PlayerGestures.computeVerticalDelta(dy, h))
                                                .coerceIn(0f, 1f)
                                            val targetVol = (nextNorm * maxVolume).roundToInt().coerceIn(0, maxVolume)
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                            volumeHud = nextNorm
                                        }
                                        else -> Unit
                                    }
                                    if (!change.pressed) pointerEnded = true
                                }

                                // Commit / clean up on normal release.
                                committedNormalRelease = true
                                when (dragMode) {
                                    ActiveDragMode.SEEK -> {
                                        val target = dragSeekPreviewMs
                                        dragSeekPreviewMs = null
                                        dragSeekDeltaMs = 0L
                                        if (target != null) {
                                            latestOnSeekTo(target)
                                        }
                                    }
                                    ActiveDragMode.LONG_PRESS_SPEED -> {
                                        val locked = longPressLockArmed
                                        val chosenSpeed = activeBoostSpeed
                                        longPressSpeedActive = false
                                        longPressLockArmed = false
                                        if (locked) {
                                            committedLongPressLock = true
                                            latestOnSetSpeed(chosenSpeed, true)
                                        } else {
                                            latestOnSetTempSpeed(preBoostSpeed)
                                        }
                                    }
                                    ActiveDragMode.BRIGHTNESS -> {
                                        brightnessHideJob?.cancel()
                                        brightnessHideJob = scope.launch {
                                            delay(450L)
                                            brightnessHud = null
                                        }
                                    }
                                    ActiveDragMode.VOLUME -> {
                                        volumeHideJob?.cancel()
                                        volumeHideJob = scope.launch {
                                            delay(450L)
                                            volumeHud = null
                                        }
                                    }
                                    else -> Unit
                                }
                            } finally {
                                if (!committedNormalRelease) {
                                    // Clean up HUDs and temporary speed if cancelled (e.g. entering PiP, locking, rotation).
                                    dragSeekPreviewMs = null
                                    dragSeekDeltaMs = 0L
                                    brightnessHideJob?.cancel()
                                    brightnessHideJob = null
                                    volumeHideJob?.cancel()
                                    volumeHideJob = null
                                    brightnessHud = null
                                    volumeHud = null
                                    longPressSpeedActive = false
                                    longPressLockArmed = false
                                    if (enteredLongPress && !committedLongPressLock) {
                                        latestOnSetTempSpeed(preBoostSpeed)
                                    }
                                }
                            }
                        }
                    },
            )
        }

        // Top & bottom control bars + scrims (hidden in PiP and when locked).
        if (!state.isInPipMode) {
            AnimatedVisibility(
                visible = controlsVisible && !state.isLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                PlayerTopBar(
                    state = state,
                    onBack = onBack,
                    onOpenEpisodes = { activeSheet = PlayerOverlaySheet.Episodes },
                    onOpenExternal = onOpenExternal,
                    onEnterPip = onEnterPip,
                )
            }

            AnimatedVisibility(
                visible = controlsVisible && !state.isLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                PlayerBottomBar(
                    state = state,
                    isScrubbing = isScrubbingBar,
                    scrubRatio = scrubBarRatio,
                    onScrubStart = { ratio ->
                        isScrubbingBar = true
                        scrubBarRatio = ratio
                    },
                    onScrubChange = { ratio ->
                        scrubBarRatio = ratio
                    },
                    onScrubFinish = {
                        val target = (scrubBarRatio * state.durationMs).roundToLong().coerceIn(0L, state.durationMs)
                        isScrubbingBar = false
                        onSeekTo(target)
                    },
                    onTogglePlayPause = onTogglePlayPause,
                    onPreviousEpisode = onPreviousEpisode,
                    onNextEpisode = onNextEpisode,
                    onOpenSpeed = { activeSheet = PlayerOverlaySheet.Speed },
                    onOpenTracks = { activeSheet = PlayerOverlaySheet.Tracks },
                    onCycleAspect = onCycleAspectMode,
                    onToggleOrientation = onToggleOrientation,
                    onToggleLock = onToggleLock,
                )
            }

            // Lock pill (when locked and user taps).
            AnimatedVisibility(
                visible = state.isLocked && controlsVisible,
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(start = 24.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.68f),
                    modifier = Modifier
                        .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleLock),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = "解锁",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "已锁定 · 点击解锁",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Long-press + slide speed HUD capsule.
            AnimatedVisibility(
                visible = longPressSpeedActive,
                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                exit = fadeOut() + scaleOut(targetScale = 0.92f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 36.dp),
            ) {
                LongPressSpeedHud(
                    speed = longPressSpeedValue,
                    lockArmed = longPressLockArmed,
                )
            }

            // Lock target pill shown near bottom while long-pressing to adjust speed.
            AnimatedVisibility(
                visible = longPressSpeedActive,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 44.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (longPressLockArmed) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
                    } else {
                        Color.Black.copy(alpha = 0.66f)
                    },
                    modifier = Modifier.border(
                        1.dp,
                        if (longPressLockArmed) Color.White.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.22f),
                        CircleShape,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (longPressLockArmed) Icons.Rounded.Lock else Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (longPressLockArmed) {
                                "松手锁定 ${PlayerGestures.formatSpeedLabel(longPressSpeedValue)}"
                            } else {
                                "下滑松手锁定倍速"
                            },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Seek preview HUD pill.
            val seekPreview = dragSeekPreviewMs
            AnimatedVisibility(
                visible = seekPreview != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                if (seekPreview != null) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = PlayerGestures.formatSignedDeltaTime(dragSeekDeltaMs),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${PlayerGestures.formatPlayerTime(seekPreview)} / ${PlayerGestures.formatPlayerTime(state.durationMs)}",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // Brightness HUD pill.
            val bVal = brightnessHud
            AnimatedVisibility(
                visible = bVal != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 36.dp),
            ) {
                if (bVal != null) {
                    VerticalValueHud(
                        icon = Icons.Rounded.BrightnessHigh,
                        value = bVal,
                        label = "${(bVal * 100f).roundToInt()}%",
                    )
                }
            }

            // Volume HUD pill.
            val vVal = volumeHud
            AnimatedVisibility(
                visible = vVal != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 36.dp),
            ) {
                if (vVal != null) {
                    val icon = when {
                        vVal <= 0.01f -> Icons.AutoMirrored.Rounded.VolumeMute
                        vVal < 0.5f -> Icons.AutoMirrored.Rounded.VolumeDown
                        else -> Icons.AutoMirrored.Rounded.VolumeUp
                    }
                    VerticalValueHud(
                        icon = icon,
                        value = vVal,
                        label = "${(vVal * 100f).roundToInt()}%",
                    )
                }
            }

            // Double-tap seek / pause pulse indicator.
            val dt = doubleTapFeedback
            AnimatedVisibility(
                visible = dt != null,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut(),
                modifier = Modifier.align(
                    when (dt?.first) {
                        -1 -> Alignment.CenterStart
                        1 -> Alignment.CenterEnd
                        else -> Alignment.Center
                    },
                ),
            ) {
                if (dt != null) {
                    val (icon, text) = when (dt.first) {
                        -1 -> Icons.Rounded.FastRewind to "-10s"
                        1 -> Icons.Rounded.FastForward to "+10s"
                        else -> (if (state.isPlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause) to
                            (if (state.isPlaying) "播放" else "暂停")
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.65f),
                        modifier = Modifier.padding(horizontal = 48.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Buffering indicator (non-blocking, shows real-time BT speed when streaming).
            AnimatedVisibility(
                visible = state.isBuffering && state.errorMessage == null && seekPreview == null && !longPressSpeedActive,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Black.copy(alpha = 0.66f),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.8.dp,
                            color = Color.White,
                        )
                        val bufLabel = if (state.telemetry.isStreaming && state.telemetry.downloadSpeedBytes > 0L) {
                            "正在缓冲 · ↓ ${formatSpeed(state.telemetry.downloadSpeedBytes)}"
                        } else {
                            "正在缓冲…"
                        }
                        Text(
                            text = bufLabel,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            // Notice pill (e.g. speed locked, subtitle imported, aspect changed).
            AnimatedVisibility(
                visible = state.noticeMessage != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 74.dp),
            ) {
                state.noticeMessage?.let { msg ->
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                    ) {
                        Text(
                            text = msg,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            // Playback error overlay with retry + external player fallback.
            if (state.errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xEE181A1E),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp)
                        .widthIn(max = 360.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "无法播放此视频",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = state.errorMessage,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onRetry,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("重试")
                            }
                            Button(onClick = onOpenExternal) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("外置播放器")
                            }
                        }
                    }
                }
            }
        }
    }

    // Bottom sheets.
    when (activeSheet) {
        PlayerOverlaySheet.Speed -> {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = Color(0xFF14161A),
                contentColor = Color.White,
            ) {
                SpeedSheetContent(
                    currentSpeed = state.playbackSpeed,
                    longPressDefault = state.longPressDefaultSpeed,
                    onSelectSpeed = { speed ->
                        onSetSpeed(speed, false)
                    },
                    onSelectLongPressDefault = { speed ->
                        onSetLongPressDefaultSpeed(speed)
                    },
                )
            }
        }
        PlayerOverlaySheet.Tracks -> {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = Color(0xFF14161A),
                contentColor = Color.White,
            ) {
                TracksSheetContent(
                    audioTracks = state.audioTracks,
                    subtitleTracks = state.subtitleTracks,
                    subtitlesDisabled = state.subtitlesDisabled,
                    onSelectAudio = {
                        onSelectAudioTrack(it)
                        activeSheet = null
                    },
                    onSelectSubtitle = {
                        onSelectSubtitleTrack(it)
                        activeSheet = null
                    },
                    onImportSubtitle = {
                        activeSheet = null
                        onImportLocalSubtitle()
                    },
                )
            }
        }
        PlayerOverlaySheet.Episodes -> {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = Color(0xFF14161A),
                contentColor = Color.White,
            ) {
                EpisodesSheetContent(
                    episodes = state.episodes,
                    currentFileIndex = state.currentFileIndex,
                    onSelect = { ep ->
                        activeSheet = null
                        onSelectEpisode(ep)
                    },
                )
            }
        }
        null -> Unit
    }
}

@Composable
private fun PlayerTopBar(
    state: PlayerUiState,
    onBack: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenExternal: () -> Unit,
    onEnterPip: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                ),
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = state.title.ifBlank { state.fileName },
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.telemetry.isStreaming && !state.telemetry.isCompleted) {
                    val pct = (state.telemetry.downloadProgress * 100f).roundToInt().coerceIn(0, 100)
                    val speedText = if (state.telemetry.downloadSpeedBytes > 0L) {
                        " · ↓ ${formatSpeed(state.telemetry.downloadSpeedBytes)}"
                    } else {
                        ""
                    }
                    Text(
                        text = "边下边播 · 已下载 $pct%$speedText",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (state.episodes.size > 1) {
                TopBarPillButton(
                    icon = Icons.Rounded.VideoLibrary,
                    label = "选集",
                    onClick = onOpenEpisodes,
                )
            }

            IconButton(onClick = onOpenExternal) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = "用外置播放器打开",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp),
                )
            }

            if (state.isPipSupported) {
                IconButton(onClick = onEnterPip) {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = "画中画",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerBottomBar(
    state: PlayerUiState,
    isScrubbing: Boolean,
    scrubRatio: Float,
    onScrubStart: (Float) -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubFinish: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenTracks: () -> Unit,
    onCycleAspect: () -> Unit,
    onToggleOrientation: () -> Unit,
    onToggleLock: () -> Unit,
) {
    val duration = state.durationMs.coerceAtLeast(0L)
    val displayRatio = if (isScrubbing) {
        scrubRatio
    } else if (duration > 0L) {
        (state.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedRatio = if (duration > 0L) {
        (state.bufferedPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayPosMs = if (isScrubbing) (scrubRatio * duration).roundToLong() else state.positionMs

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f)),
                ),
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        // Time + progress bar row.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = PlayerGestures.formatPlayerTime(displayPosMs),
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.widthIn(min = 42.dp),
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Background track showing streaming download & buffered progress.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                ) {
                    if (state.telemetry.isStreaming && state.telemetry.downloadProgress > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(state.telemetry.downloadProgress.coerceIn(0f, 1f))
                                .height(3.5.dp)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        )
                    }
                    if (bufferedRatio > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(bufferedRatio)
                                .height(3.5.dp)
                                .background(Color.White.copy(alpha = 0.45f)),
                        )
                    }
                }
                Slider(
                    value = displayRatio,
                    onValueChange = { r ->
                        if (!isScrubbing) onScrubStart(r) else onScrubChange(r)
                    },
                    onValueChangeFinished = onScrubFinish,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                text = PlayerGestures.formatPlayerTime(duration),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 12.sp,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 42.dp),
            )
        }

        // Action buttons row (compact & scrollable on narrow portrait screens so Rotate is never clipped).
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isCompact = maxWidth < 460.dp
            val epIndex = state.episodes.indexOfFirst { it.fileIndex == state.currentFileIndex }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 0.dp else 2.dp),
                ) {
                    if (state.episodes.size > 1) {
                        IconButton(
                            onClick = onPreviousEpisode,
                            enabled = epIndex > 0,
                            modifier = if (isCompact) Modifier.size(36.dp) else Modifier,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = "上一集",
                                tint = if (epIndex > 0) Color.White else Color.White.copy(alpha = 0.3f),
                            )
                        }
                    }
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = if (isCompact) Modifier.size(40.dp) else Modifier,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    if (state.episodes.size > 1) {
                        IconButton(
                            onClick = onNextEpisode,
                            enabled = epIndex in 0 until state.episodes.lastIndex,
                            modifier = if (isCompact) Modifier.size(36.dp) else Modifier,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "下一集",
                                tint = if (epIndex in 0 until state.episodes.lastIndex) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.3f)
                                },
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleLock,
                        modifier = if (isCompact) Modifier.size(36.dp) else Modifier,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = "锁屏",
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 6.dp),
                ) {
                    BottomChipButton(
                        label = PlayerGestures.formatSpeedLabel(state.playbackSpeed),
                        active = abs(state.playbackSpeed - 1.0f) > 0.01f,
                        onClick = onOpenSpeed,
                    )
                    BottomChipButton(
                        icon = Icons.Rounded.Subtitles,
                        label = if (isCompact) "字幕" else "音轨/字幕",
                        active = !state.subtitlesDisabled && state.subtitleTracks.any { it.selected },
                        onClick = onOpenTracks,
                    )
                    BottomChipButton(
                        icon = Icons.Rounded.AspectRatio,
                        label = state.aspectMode.label,
                        active = state.aspectMode != PlayerAspectMode.FIT,
                        onClick = onCycleAspect,
                    )
                }

                IconButton(
                    onClick = onToggleOrientation,
                    modifier = if (isCompact) Modifier.size(36.dp) else Modifier,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ScreenRotation,
                        contentDescription = "切换横竖屏",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LongPressSpeedHud(
    speed: Float,
    lockArmed: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.Black.copy(alpha = 0.78f),
        modifier = Modifier.border(
            1.dp,
            if (lockArmed) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.2f),
            RoundedCornerShape(20.dp),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "倍速播放 ${PlayerGestures.formatSpeedLabel(speed)}",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            // Speed tick scale bar.
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (preset in PlayerGestures.SPEED_PRESETS) {
                    val selected = abs(preset - speed) < 0.01f
                    Text(
                        text = if (preset % 1f == 0f) "${preset.toInt()}x" else "${preset}x",
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.48f),
                        fontSize = if (selected) 12.sp else 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
            Text(
                text = "← 左滑减速 · 右滑加速 →",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun VerticalValueHud(
    icon: ImageVector,
    value: Float,
    label: String,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.Black.copy(alpha = 0.72f),
        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(92.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((92f * value.coerceIn(0f, 1f)).dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            Text(
                text = label,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun TopBarPillButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = Color.White.copy(alpha = 0.14f),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun BottomChipButton(
    label: String,
    active: Boolean,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f),
        modifier = Modifier
            .border(
                width = 1.dp,
                color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.14f),
                shape = CircleShape,
            )
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
            Text(
                text = label,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SpeedSheetContent(
    currentSpeed: Float,
    longPressDefault: Float,
    onSelectSpeed: (Float) -> Unit,
    onSelectLongPressDefault: (Float) -> Unit,
) {
    var sliderVal by remember(currentSpeed) { mutableFloatStateOf(currentSpeed.coerceIn(0.25f, 4.0f)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("播放倍速", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(
                PlayerGestures.formatSpeedLabel(sliderVal),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (preset in PlayerGestures.SPEED_PRESETS) {
                val selected = abs(currentSpeed - preset) < 0.01f
                Surface(
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.1f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            sliderVal = preset
                            onSelectSpeed(preset)
                        },
                ) {
                    Text(
                        text = PlayerGestures.formatSpeedLabel(preset),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        Slider(
            value = sliderVal,
            onValueChange = { raw ->
                val snapped = (raw * 20f).roundToInt() / 20f
                sliderVal = snapped
            },
            onValueChangeFinished = { onSelectSpeed(sliderVal) },
            valueRange = 0.25f..4.0f,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
            ),
        )

        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("长按默认倍速", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
                Text("长按后左右滑动可实时变速，下滑可锁定", fontSize = 11.sp, color = Color.White.copy(alpha = 0.58f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (opt in PlayerGestures.LONG_PRESS_DEFAULT_OPTIONS) {
                    val selected = abs(longPressDefault - opt) < 0.01f
                    Surface(
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.1f),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onSelectLongPressDefault(opt) },
                    ) {
                        Text(
                            text = PlayerGestures.formatSpeedLabel(opt),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TracksSheetContent(
    audioTracks: List<PlayerTrackOption>,
    subtitleTracks: List<PlayerTrackOption>,
    subtitlesDisabled: Boolean,
    onSelectAudio: (PlayerTrackOption) -> Unit,
    onSelectSubtitle: (PlayerTrackOption?) -> Unit,
    onImportSubtitle: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text("字幕", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onImportSubtitle),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Text("本地字幕", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        item {
            TrackOptionRow(
                icon = Icons.Rounded.SubtitlesOff,
                label = "关闭字幕",
                detail = "",
                selected = subtitlesDisabled || subtitleTracks.none { it.selected },
                onClick = { onSelectSubtitle(null) },
            )
        }

        items(subtitleTracks, key = { it.id }) { track ->
            TrackOptionRow(
                icon = Icons.Rounded.ClosedCaption,
                label = track.label,
                detail = track.detail,
                selected = !subtitlesDisabled && track.selected,
                onClick = { onSelectSubtitle(track) },
            )
        }

        if (audioTracks.isNotEmpty()) {
            item {
                HorizontalDivider(
                    color = Color.White.copy(alpha = 0.1f),
                    modifier = Modifier.padding(vertical = 10.dp),
                )
                Row(
                    modifier = Modifier.padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text("音轨", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }

            items(audioTracks, key = { it.id }) { track ->
                TrackOptionRow(
                    icon = Icons.Rounded.GraphicEq,
                    label = track.label,
                    detail = track.detail,
                    selected = track.selected,
                    onClick = { onSelectAudio(track) },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun TrackOptionRow(
    icon: ImageVector,
    label: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    color = Color.White.copy(alpha = 0.56f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "已选中",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EpisodesSheetContent(
    episodes: List<PlayerEpisodeItem>,
    currentFileIndex: Int,
    onSelect: (PlayerEpisodeItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Text(
                text = "选集 (${episodes.size})",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        items(episodes, key = { it.fileIndex }) { ep ->
            val selected = ep.fileIndex == currentFileIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        else Color.White.copy(alpha = 0.06f),
                    )
                    .clickable { onSelect(ep) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.PlayArrow else Icons.Rounded.VideoLibrary,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = ep.title.ifBlank { ep.fileName },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

private const val LONG_PRESS_TIMEOUT_MS = 320L
private const val DOUBLE_TAP_WINDOW_MS = 260L
