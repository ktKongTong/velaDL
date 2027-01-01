package dev.koft.veladl.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.util.TypedValue
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import dev.koft.veladl.R
import dev.koft.veladl.domain.model.formatSpeed
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

private data class SystemStatus(
    val clockText: String = "",
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    player: Player,
    state: PlayerUiState,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetTemporarySpeed: (Float) -> Unit,
    onSetLongPressDefaultSpeed: (Float) -> Unit,
    onSetAspectMode: (PlayerAspectMode) -> Unit,
    onToggleOrientation: () -> Unit,
    onSetOrientationMode: (PlayerOrientationMode) -> Unit,
    onToggleLock: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenCast: () -> Unit,
    onRefreshCastDevices: () -> Unit,
    onSelectCastDevice: (dev.koft.veladl.cast.CastDevice) -> Unit,
    onStopCast: () -> Unit,
    onCastTogglePlayPause: () -> Unit,
    onCastSeekTo: (Long) -> Unit,
    onCastSeekBy: (Long) -> Unit,
    onCastSetVolume: (Int) -> Unit,
    onCastToggleIncludeSubtitle: (Boolean) -> Unit,
    onCopyLanLink: () -> Unit,
    onShareLanLink: () -> Unit,
    onCloseLanShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onRetry: () -> Unit,
    onSelectAudioTrack: (PlayerTrackOption) -> Unit,
    onSelectSubtitleTrack: (PlayerTrackOption?) -> Unit,
    onSetSubtitlesEnabled: (Boolean) -> Unit,
    onUpdateSubtitleStyle: (SubtitleStyleConfig, Boolean) -> Unit,
    onImportLocalSubtitle: () -> Unit,
    onSearchOnlineSubtitles: (String) -> Unit,
    onSelectOnlineSubtitleProvider: (OnlineSubtitleProviderId) -> Unit,
    onSelectOnlineSubtitle: (OnlineSubtitleCandidate) -> Unit,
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
    val systemStatus = rememberSystemStatus()

    // Live gesture HUD states
    var dragSeekPreviewMs by remember { mutableStateOf<Long?>(null) }
    var dragSeekDeltaMs by remember { mutableLongStateOf(0L) }
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var longPressSpeedActive by remember { mutableStateOf(false) }
    var longPressSpeedValue by remember { mutableFloatStateOf(state.longPressDefaultSpeed) }
    var longPressLockArmed by remember { mutableStateOf(false) }
    var lastTemporarySpeed by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(state.longPressDefaultSpeed, state.fileName, state.currentFileIndex) {
        lastTemporarySpeed = null
    }
    var transientNotice by remember { mutableStateOf<String?>(null) }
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
    val handleSetLongPressDefaultSpeed: (Float) -> Unit = { speed ->
        lastTemporarySpeed = null
        onSetLongPressDefaultSpeed(speed)
    }

    // Hide controls and reset active scrubbing when entering PiP.
    LaunchedEffect(state.isInPipMode) {
        if (state.isInPipMode) {
            controlsVisible = false
            activeSheet = null
            isScrubbingBar = false
        }
    }

    // Cancel any in-progress bar scrub when locking the screen.
    LaunchedEffect(state.isLocked) {
        if (state.isLocked) {
            isScrubbingBar = false
        }
    }

    // Auto-hide controls after inactivity (also auto-hides the compact unlock button while locked
    // so it never lingers over the video frame).
    LaunchedEffect(controlsVisible, state.isPlaying, activeSheet, isScrubbingBar, state.isLocked) {
        if (!controlsVisible || activeSheet != null || isScrubbingBar) return@LaunchedEffect
        if (state.isLocked) {
            delay(2_200L)
            controlsVisible = false
        } else if (state.isPlaying) {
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
            delay(1_900L)
            onClearNotice()
        }
    }
    LaunchedEffect(transientNotice) {
        if (transientNotice != null) {
            delay(1_600L)
            transientNotice = null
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val isLandscape = maxWidth > maxHeight
        val isCompactScreen = maxWidth < 460.dp
        val drawerWidth = (maxWidth * 0.39f).coerceIn(300.dp, 380.dp)

        // Intercept system back button/gesture while the landscape side drawer is open.
        BackHandler(enabled = isLandscape && activeSheet != null) {
            activeSheet = null
        }

        val targetSubtitlePaddingFraction = state.subtitleStyle.effectiveBottomPaddingFraction(
            isInPipMode = state.isInPipMode,
            controlsVisible = controlsVisible,
            isLocked = state.isLocked,
            panelOpen = activeSheet != null,
            isLandscape = isLandscape,
        )
        val subtitleBottomPaddingFraction by animateFloatAsState(
            targetValue = targetSubtitlePaddingFraction,
            animationSpec = tween(durationMillis = 180),
            label = "subtitleBottomPadding",
        )
        val subtitleCaptionStyle = remember(state.subtitleStyle.preset) {
            SubtitleSupport.toCaptionStyleCompat(state.subtitleStyle.preset)
        }
        val subtitleStyleTag = remember(
            state.subtitleStyle.preset,
            state.subtitleStyle.fontSizeSp,
            state.subtitleStyle.applyEmbeddedStyles,
            state.isInPipMode,
            isLandscape,
        ) {
            val sizeValue = if (state.isInPipMode) {
                state.subtitleStyle.effectivePipTextSizeFraction()
            } else {
                state.subtitleStyle.effectiveTextSizeSp(isLandscape)
            }
            AppliedSubtitleStyleTag(
                preset = state.subtitleStyle.preset,
                sizeValue = sizeValue,
                isInPipMode = state.isInPipMode,
                applyEmbeddedStyles = state.subtitleStyle.applyEmbeddedStyles,
            )
        }

        // Video surface via PlayerView (SurfaceView for HDR10/10-bit HEVC + crisp PiP + SubtitleView).
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.player_view, null, false) as PlayerView).apply {
                    useController = false
                    this.player = player
                    keepScreenOn = state.isPlaying
                    subtitleView?.let { view ->
                        view.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
                            if (bottom - top != oldBottom - oldTop) {
                                val applyState = v.tag as? SubtitleViewApplyState ?: return@addOnLayoutChangeListener
                                applySubtitleBottomPadding(v, applyState)
                            }
                        }
                        applySubtitleStyleToView(
                            subtitleView = view,
                            styleTag = subtitleStyleTag,
                            captionStyle = subtitleCaptionStyle,
                            bottomPaddingFraction = subtitleBottomPaddingFraction,
                        )
                    }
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
                playerView.subtitleView?.let { view ->
                    applySubtitleStyleToView(
                        subtitleView = view,
                        styleTag = subtitleStyleTag,
                        captionStyle = subtitleCaptionStyle,
                        bottomPaddingFraction = subtitleBottomPaddingFraction,
                    )
                }
            },
        )

        // Unified gesture layer (disabled in PiP, cast remote mode, and while any overlay panel is open).
        if (!state.isInPipMode && activeSheet == null && !state.cast.isConnected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.isLocked, edgeGuardPx, speedStepPx, lockDragThresholdPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            if (PlayerGestures.isInEdgeGuardZone(down.position.x, w, edgeGuardPx)) {
                                return@awaitEachGesture
                            }

                            if (latestState.isLocked) {
                                // Only handle simple tap to briefly reveal/hide the compact unlock icon while locked.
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
                            var longPressAnchorSpeed = latestState.longPressDefaultSpeed
                            var activeBoostSpeed = longPressAnchorSpeed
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
                                        longPressAnchorSpeed = PlayerGestures.resolveLongPressAnchorSpeed(
                                            defaultSpeed = latestState.longPressDefaultSpeed,
                                            lastTemporarySpeed = lastTemporarySpeed,
                                        )
                                        activeBoostSpeed = longPressAnchorSpeed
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
                                        longPressAnchorSpeed = PlayerGestures.resolveLongPressAnchorSpeed(
                                            defaultSpeed = latestState.longPressDefaultSpeed,
                                            lastTemporarySpeed = lastTemporarySpeed,
                                        )
                                        activeBoostSpeed = longPressAnchorSpeed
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
                                                anchorSpeed = longPressAnchorSpeed,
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
                                            lastTemporarySpeed = null
                                            latestOnSetSpeed(chosenSpeed)
                                            transientNotice = "已锁定 ${PlayerGestures.formatSpeedLabel(chosenSpeed)}"
                                        } else {
                                            lastTemporarySpeed = chosenSpeed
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
                                        lastTemporarySpeed = activeBoostSpeed
                                        latestOnSetTempSpeed(preBoostSpeed)
                                    }
                                }
                            }
                        }
                    },
            )
        }

        // Top & bottom control bars + left-center floating lock button (hidden in PiP).
        if (!state.isInPipMode) {
            AnimatedVisibility(
                visible = controlsVisible && !state.isLocked && activeSheet == null,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                PlayerTopBar(
                    state = state,
                    showSystemStatus = isLandscape,
                    systemStatus = systemStatus,
                    onBack = onBack,
                    onOpenSubtitles = { activeSheet = PlayerOverlaySheet.Subtitles },
                    onEnterPip = onEnterPip,
                    onOpenCast = {
                        onOpenCast()
                        activeSheet = PlayerOverlaySheet.Cast
                    },
                    onOpenExternal = onOpenExternal,
                    onOpenMore = { activeSheet = PlayerOverlaySheet.More },
                )
            }

            AnimatedVisibility(
                visible = controlsVisible && !state.isLocked && activeSheet == null,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                PlayerBottomBar(
                    state = state,
                    isCompact = isCompactScreen,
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
                    onScrubCancel = {
                        isScrubbingBar = false
                    },
                    onTogglePlayPause = onTogglePlayPause,
                    onPreviousEpisode = onPreviousEpisode,
                    onNextEpisode = onNextEpisode,
                    onOpenSpeed = { activeSheet = PlayerOverlaySheet.Speed },
                    onOpenAspect = { activeSheet = PlayerOverlaySheet.Aspect },
                    onOpenEpisodes = { activeSheet = PlayerOverlaySheet.Episodes },
                    onOpenMore = { activeSheet = PlayerOverlaySheet.More },
                    onToggleOrientation = onToggleOrientation,
                )
            }

            // Compact circular lock / unlock button anchored at the exact same left-center spot in
            // both states so toggling lock never shifts position or blocks the video with a wide pill.
            AnimatedVisibility(
                visible = controlsVisible && activeSheet == null,
                enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.9f),
                exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.9f),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(start = 20.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.48f),
                    modifier = Modifier
                        .size(42.dp)
                        .border(0.5.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleLock),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (state.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            contentDescription = if (state.isLocked) "解锁屏幕" else "锁定屏幕",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Long-press + slide temporary speed HUD capsule.
            AnimatedVisibility(
                visible = longPressSpeedActive,
                enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.94f),
                exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.94f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 32.dp),
            ) {
                LongPressSpeedHud(speed = longPressSpeedValue)
            }

            // Minimal downward lock target shown while long-pressing to adjust speed.
            AnimatedVisibility(
                visible = longPressSpeedActive,
                enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.92f),
                exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.92f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 40.dp),
            ) {
                LongPressLockTarget(
                    speed = longPressSpeedValue,
                    lockArmed = longPressLockArmed,
                )
            }

            // Seek preview HUD pill.
            val seekPreview = dragSeekPreviewMs
            AnimatedVisibility(
                visible = seekPreview != null,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                if (seekPreview != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Black.copy(alpha = 0.68f),
                        modifier = Modifier.border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = PlayerGestures.formatSignedDeltaTime(dragSeekDeltaMs),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${PlayerGestures.formatPlayerTime(seekPreview)} / ${PlayerGestures.formatPlayerTime(state.durationMs)}",
                                color = Color.White,
                                fontSize = 13.sp,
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
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(160)),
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
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(160)),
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
                enter = fadeIn(tween(100)) + scaleIn(initialScale = 0.85f),
                exit = fadeOut(tween(150)),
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
                        color = Color.Black.copy(alpha = 0.6f),
                        modifier = Modifier.padding(horizontal = 48.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Buffering indicator (non-blocking, shows real-time BT speed when streaming).
            AnimatedVisibility(
                visible = state.isBuffering && state.errorMessage == null && seekPreview == null && !longPressSpeedActive,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.62f),
                    modifier = Modifier.border(0.5.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp)),
                ) {
                    Column(
                        modifier = Modifier
                            .width(136.dp)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.6.dp,
                            color = Color.White,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val effectiveSpeed = state.telemetry.downloadSpeedBytes.takeIf { it > 0L }
                            ?: state.playerReadSpeedBytes
                        Text(
                            text = "正在缓冲 ${state.bufferingPercent}%",
                            color = Color.White.copy(alpha = 0.92f),
                            style = TextStyle(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (state.telemetry.isStreaming || effectiveSpeed > 0L) {
                            Text(
                                text = if (effectiveSpeed > 0L) "↓ ${formatSpeed(effectiveSpeed)}" else "↓ --",
                                color = Color.White.copy(alpha = 0.68f),
                                style = TextStyle(
                                    fontSize = 11.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // Playback error overlay with retry + external player fallback.
            if (state.errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xEC16181D),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp)
                        .widthIn(max = 360.dp)
                        .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp)),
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
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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

            // Active DLNA cast remote overlay replaces local video controls while casting.
            if (state.cast.isConnected) {
                CastRemoteOverlay(
                    state = state,
                    gesturesEnabled = !state.isInPipMode && activeSheet == null,
                    onBack = onBack,
                    onTogglePlayPause = onCastTogglePlayPause,
                    onSeekTo = onCastSeekTo,
                    onSeekBy = onCastSeekBy,
                    onSetVolume = onCastSetVolume,
                    onOpenDevices = {
                        onOpenCast()
                        activeSheet = PlayerOverlaySheet.Cast
                    },
                    onOpenEpisodes = { activeSheet = PlayerOverlaySheet.Episodes },
                    onCopyLanLink = onCopyLanLink,
                    onStopCast = onStopCast,
                )
            }

            // Notice pill (e.g. subtitle imported, aspect changed, speed locked, resumed position).
            val activeNotice = transientNotice ?: state.noticeMessage
            AnimatedVisibility(
                visible = activeNotice != null && !longPressSpeedActive,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(180)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
                    .padding(top = if (controlsVisible && !state.isLocked) 58.dp else 28.dp),
            ) {
                activeNotice?.let { msg ->
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.64f),
                        modifier = Modifier.border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape),
                    ) {
                        Text(
                            text = msg,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Responsive overlay container: right-side translucent drawer in landscape,
            // ModalBottomSheet in portrait.
            if (isLandscape) {
                PlayerSideDrawerHost(
                    activeSheet = activeSheet,
                    drawerWidth = drawerWidth,
                    onDismiss = { activeSheet = null },
                ) { sheet ->
                    PlayerOverlayPanelContent(
                        sheet = sheet,
                        isSideDrawer = true,
                        showAspectInMore = isCompactScreen,
                        state = state,
                        onSetSpeed = onSetSpeed,
                        onSetLongPressDefaultSpeed = handleSetLongPressDefaultSpeed,
                        onSetAspectMode = onSetAspectMode,
                        onSetOrientationMode = onSetOrientationMode,
                        onSelectAudioTrack = onSelectAudioTrack,
                        onSelectSubtitleTrack = onSelectSubtitleTrack,
                        onSetSubtitlesEnabled = onSetSubtitlesEnabled,
                        onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                        onImportLocalSubtitle = {
                            activeSheet = null
                            onImportLocalSubtitle()
                        },
                        onSearchOnlineSubtitles = onSearchOnlineSubtitles,
                        onSelectOnlineSubtitleProvider = onSelectOnlineSubtitleProvider,
                        onSelectOnlineSubtitle = onSelectOnlineSubtitle,
                        onSelectEpisode = { ep ->
                            activeSheet = null
                            onSelectEpisode(ep)
                        },
                        onRefreshCastDevices = onRefreshCastDevices,
                        onSelectCastDevice = { device ->
                            onSelectCastDevice(device)
                            activeSheet = null
                        },
                        onStopCast = {
                            activeSheet = null
                            onStopCast()
                        },
                        onCastToggleIncludeSubtitle = onCastToggleIncludeSubtitle,
                        onCopyLanLink = onCopyLanLink,
                        onShareLanLink = onShareLanLink,
                        onCloseLanShare = onCloseLanShare,
                        onClosePanel = { activeSheet = null },
                    )
                }
            } else if (activeSheet != null) {
                val sheet = activeSheet!!
                ModalBottomSheet(
                    onDismissRequest = { activeSheet = null },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = Color(0xFF14161A),
                    contentColor = Color.White,
                ) {
                    PlayerOverlayPanelContent(
                        sheet = sheet,
                        isSideDrawer = false,
                        showAspectInMore = isCompactScreen,
                        state = state,
                        onSetSpeed = onSetSpeed,
                        onSetLongPressDefaultSpeed = handleSetLongPressDefaultSpeed,
                        onSetAspectMode = onSetAspectMode,
                        onSetOrientationMode = onSetOrientationMode,
                        onSelectAudioTrack = onSelectAudioTrack,
                        onSelectSubtitleTrack = onSelectSubtitleTrack,
                        onSetSubtitlesEnabled = onSetSubtitlesEnabled,
                        onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                        onImportLocalSubtitle = {
                            activeSheet = null
                            onImportLocalSubtitle()
                        },
                        onSearchOnlineSubtitles = onSearchOnlineSubtitles,
                        onSelectOnlineSubtitleProvider = onSelectOnlineSubtitleProvider,
                        onSelectOnlineSubtitle = onSelectOnlineSubtitle,
                        onSelectEpisode = { ep ->
                            activeSheet = null
                            onSelectEpisode(ep)
                        },
                        onRefreshCastDevices = onRefreshCastDevices,
                        onSelectCastDevice = { device ->
                            onSelectCastDevice(device)
                            activeSheet = null
                        },
                        onStopCast = {
                            activeSheet = null
                            onStopCast()
                        },
                        onCastToggleIncludeSubtitle = onCastToggleIncludeSubtitle,
                        onCopyLanLink = onCopyLanLink,
                        onShareLanLink = onShareLanLink,
                        onCloseLanShare = onCloseLanShare,
                        onClosePanel = { activeSheet = null },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerSideDrawerHost(
    activeSheet: PlayerOverlaySheet?,
    drawerWidth: Dp,
    onDismiss: () -> Unit,
    content: @Composable (PlayerOverlaySheet) -> Unit,
) {
    // Remember last sheet so exit slide animation keeps rendering its content smoothly.
    var lastSheet by remember { mutableStateOf<PlayerOverlaySheet?>(null) }
    if (activeSheet != null) {
        lastSheet = activeSheet
    }
    val visible = activeSheet != null

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(220)) { it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(180)) { it } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val shownSheet = activeSheet ?: lastSheet ?: return@AnimatedVisibility
            // Deep translucent panel without RenderEffect blur so SurfaceView HDR/10-bit stays crisp.
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(drawerWidth)
                    .background(Color(0xDC0E1014))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                // Subtle hairline divider along left edge.
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .width(0.5.dp)
                        .background(Color.White.copy(alpha = 0.14f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                        .navigationBarsPadding(),
                ) {
                    content(shownSheet)
                }
            }
        }
    }
}

@Composable
private fun PlayerOverlayPanelContent(
    sheet: PlayerOverlaySheet,
    isSideDrawer: Boolean,
    showAspectInMore: Boolean,
    state: PlayerUiState,
    onSetSpeed: (Float) -> Unit,
    onSetLongPressDefaultSpeed: (Float) -> Unit,
    onSetAspectMode: (PlayerAspectMode) -> Unit,
    onSetOrientationMode: (PlayerOrientationMode) -> Unit,
    onSelectAudioTrack: (PlayerTrackOption) -> Unit,
    onSelectSubtitleTrack: (PlayerTrackOption?) -> Unit,
    onSetSubtitlesEnabled: (Boolean) -> Unit,
    onUpdateSubtitleStyle: (SubtitleStyleConfig, Boolean) -> Unit,
    onImportLocalSubtitle: () -> Unit,
    onSearchOnlineSubtitles: (String) -> Unit,
    onSelectOnlineSubtitleProvider: (OnlineSubtitleProviderId) -> Unit,
    onSelectOnlineSubtitle: (OnlineSubtitleCandidate) -> Unit,
    onSelectEpisode: (PlayerEpisodeItem) -> Unit,
    onRefreshCastDevices: () -> Unit,
    onSelectCastDevice: (dev.koft.veladl.cast.CastDevice) -> Unit,
    onStopCast: () -> Unit,
    onCastToggleIncludeSubtitle: (Boolean) -> Unit,
    onCopyLanLink: () -> Unit,
    onShareLanLink: () -> Unit,
    onCloseLanShare: () -> Unit,
    onClosePanel: () -> Unit,
) {
    when (sheet) {
        PlayerOverlaySheet.Subtitles -> {
            SubtitlesPanelContent(
                sessionKey = "${state.fileName}:${state.currentFileIndex}",
                subtitleTracks = state.subtitleTracks,
                subtitlesDisabled = state.subtitlesDisabled,
                subtitleStyle = state.subtitleStyle,
                onlineSubtitles = state.onlineSubtitles,
                isSideDrawer = isSideDrawer,
                onToggleEnabled = onSetSubtitlesEnabled,
                onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                onSelectSubtitle = { track ->
                    onSelectSubtitleTrack(track)
                    if (!isSideDrawer && !track.isPendingDownload) onClosePanel()
                },
                onImportSubtitle = onImportLocalSubtitle,
                onSearchOnlineSubtitles = onSearchOnlineSubtitles,
                onSelectOnlineSubtitleProvider = onSelectOnlineSubtitleProvider,
                onSelectOnlineSubtitle = onSelectOnlineSubtitle,
            )
        }
        PlayerOverlaySheet.Speed -> {
            SpeedPanelContent(
                currentSpeed = state.playbackSpeed,
                longPressDefault = state.longPressDefaultSpeed,
                isSideDrawer = isSideDrawer,
                onSelectSpeed = onSetSpeed,
                onSelectLongPressDefault = onSetLongPressDefaultSpeed,
            )
        }
        PlayerOverlaySheet.Aspect -> {
            AspectPanelContent(
                aspectMode = state.aspectMode,
                isSideDrawer = isSideDrawer,
                onSelectAspectMode = { mode ->
                    onSetAspectMode(mode)
                    if (!isSideDrawer) onClosePanel()
                },
            )
        }
        PlayerOverlaySheet.Episodes -> {
            EpisodesPanelContent(
                episodes = state.episodes,
                currentFileIndex = state.currentFileIndex,
                isSideDrawer = isSideDrawer,
                onSelect = onSelectEpisode,
            )
        }
        PlayerOverlaySheet.Cast -> {
            CastPanelContent(
                cast = state.cast,
                hasActiveLocalSubtitle = !state.subtitlesDisabled && !state.selectedExternalSubtitleId.isNullOrBlank(),
                isSideDrawer = isSideDrawer,
                onRefreshDevices = onRefreshCastDevices,
                onSelectDevice = onSelectCastDevice,
                onStopCast = onStopCast,
                onToggleIncludeSubtitle = onCastToggleIncludeSubtitle,
                onCopyLanLink = onCopyLanLink,
                onShareLanLink = onShareLanLink,
                onCloseLanShare = onCloseLanShare,
            )
        }
        PlayerOverlaySheet.More -> {
            MorePanelContent(
                audioTracks = state.audioTracks,
                aspectMode = state.aspectMode,
                orientationMode = state.orientationMode,
                longPressDefaultSpeed = state.longPressDefaultSpeed,
                showAspectSection = showAspectInMore,
                isSideDrawer = isSideDrawer,
                onSelectAspectMode = onSetAspectMode,
                onSelectOrientationMode = onSetOrientationMode,
                onSelectLongPressDefaultSpeed = onSetLongPressDefaultSpeed,
                onSelectAudioTrack = { track ->
                    onSelectAudioTrack(track)
                    if (!isSideDrawer) onClosePanel()
                },
            )
        }
    }
}

@Composable
private fun PlayerTopBar(
    state: PlayerUiState,
    showSystemStatus: Boolean,
    systemStatus: SystemStatus,
    onBack: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenExternal: () -> Unit,
    onOpenMore: () -> Unit,
) {
    val subtitleActive = !state.subtitlesDisabled && state.subtitleTracks.any { it.selected }
    val subtitleCount = state.subtitleTracks.size

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.Black.copy(alpha = 0.68f),
                        0.55f to Color.Black.copy(alpha = 0.28f),
                        1f to Color.Transparent,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }

            Text(
                text = state.title.ifBlank { state.fileName },
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )

            // Subtitle icon with compact count badge.
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenSubtitles),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Subtitles,
                    contentDescription = "字幕",
                    tint = if (subtitleActive) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier.size(21.dp),
                )
                if (subtitleCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 5.dp, end = 3.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f))
                            .padding(horizontal = 4.dp, vertical = 0.5.dp),
                    ) {
                        Text(
                            text = if (subtitleCount > 99) "99+" else subtitleCount.toString(),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 10.sp,
                        )
                    }
                }
            }

            IconButton(
                onClick = onOpenCast,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = if (state.cast.isConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                    contentDescription = "投屏",
                    tint = if (state.cast.isConnected) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (state.isPipSupported) {
                IconButton(
                    onClick = onEnterPip,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = "画中画",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            IconButton(
                onClick = onOpenExternal,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = "用外置播放器打开",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp),
                )
            }

            IconButton(
                onClick = onOpenMore,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "更多",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp),
                )
            }

            if (showSystemStatus && (systemStatus.batteryPercent != null || systemStatus.clockText.isNotBlank())) {
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(end = 6.dp),
                ) {
                    systemStatus.batteryPercent?.let { pct ->
                        BatteryIndicator(percent = pct, isCharging = systemStatus.isCharging)
                    }
                    if (systemStatus.clockText.isNotBlank()) {
                        Text(
                            text = systemStatus.clockText,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BatteryIndicator(percent: Int, isCharging: Boolean) {
    val clamped = percent.coerceIn(0, 100)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Canvas(modifier = Modifier.size(width = 18.dp, height = 10.dp)) {
            val bodyW = size.width - 2.5.dp.toPx()
            val bodyH = size.height
            val stroke = 1.dp.toPx()
            drawRoundRect(
                color = Color.White.copy(alpha = 0.72f),
                topLeft = Offset(0f, 0f),
                size = Size(bodyW, bodyH),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                style = Stroke(width = stroke),
            )
            // Positive terminal cap.
            drawRoundRect(
                color = Color.White.copy(alpha = 0.72f),
                topLeft = Offset(bodyW + 0.8.dp.toPx(), bodyH * 0.28f),
                size = Size(1.6.dp.toPx(), bodyH * 0.44f),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
            val fillPad = 1.8.dp.toPx()
            val maxFillW = (bodyW - fillPad * 2f).coerceAtLeast(0f)
            val fillW = maxFillW * (clamped / 100f)
            val fillColor = when {
                isCharging -> Color(0xFF4ADE80)
                clamped <= 20 -> Color(0xFFF87171)
                else -> Color.White.copy(alpha = 0.9f)
            }
            if (fillW > 0f) {
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(fillPad, fillPad),
                    size = Size(fillW, bodyH - fillPad * 2f),
                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                )
            }
            if (isCharging) {
                val bolt = Path().apply {
                    moveTo(bodyW * 0.56f, bodyH * 0.14f)
                    lineTo(bodyW * 0.34f, bodyH * 0.54f)
                    lineTo(bodyW * 0.50f, bodyH * 0.54f)
                    lineTo(bodyW * 0.42f, bodyH * 0.86f)
                    lineTo(bodyW * 0.66f, bodyH * 0.46f)
                    lineTo(bodyW * 0.50f, bodyH * 0.46f)
                    close()
                }
                drawPath(bolt, color = Color.Black.copy(alpha = 0.78f))
            }
        }
    }
}

@Composable
private fun rememberSystemStatus(): SystemStatus {
    val context = LocalContext.current
    var status by remember { mutableStateOf(SystemStatus()) }

    DisposableEffect(context) {
        val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
        fun readBattery(intent: Intent?): Pair<Int?, Boolean> {
            if (intent == null) return null to false
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else null
            val bStatus = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = bStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
                bStatus == BatteryManager.BATTERY_STATUS_FULL
            return pct to charging
        }

        val initialBattery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val (pct0, chg0) = readBattery(initialBattery)
        status = SystemStatus(clockText = formatter.format(Date()), batteryPercent = pct0, isCharging = chg0)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val (pct, chg) = readBattery(intent)
                status = status.copy(batteryPercent = pct, isCharging = chg)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    LaunchedEffect(Unit) {
        val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (isActive) {
            val now = System.currentTimeMillis()
            status = status.copy(clockText = formatter.format(Date(now)))
            val delayMs = (60_000L - (now % 60_000L)).coerceAtLeast(1_000L)
            delay(delayMs)
        }
    }

    return status
}

@Composable
private fun PlayerBottomBar(
    state: PlayerUiState,
    isCompact: Boolean,
    isScrubbing: Boolean,
    scrubRatio: Float,
    onScrubStart: (Float) -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubFinish: () -> Unit,
    onScrubCancel: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenAspect: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenMore: () -> Unit,
    onToggleOrientation: () -> Unit,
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
                    colorStops = arrayOf(
                        0f to Color.Transparent,
                        0.45f to Color.Black.copy(alpha = 0.30f),
                        1f to Color.Black.copy(alpha = 0.72f),
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Slim unified progress bar with optional heatmap crest and snug timestamps aligned to the track.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = PlayerGestures.formatPlayerTime(displayPosMs),
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .widthIn(min = 38.dp)
                    .height(28.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
            )

            PlayerProgressBar(
                progressRatio = displayRatio,
                bufferedRatio = bufferedRatio,
                downloadRatio = if (state.telemetry.isStreaming && !state.telemetry.isCompleted) {
                    state.telemetry.downloadProgress.coerceIn(0f, 1f)
                } else {
                    0f
                },
                heatmapPoints = if (!state.isLocked && !state.isInPipMode) {
                    state.heatmapPoints
                } else {
                    emptyList()
                },
                isScrubbing = isScrubbing,
                durationMs = duration,
                enabled = duration > 0L,
                onScrubStart = onScrubStart,
                onScrubChange = onScrubChange,
                onScrubFinish = onScrubFinish,
                onScrubCancel = onScrubCancel,
                modifier = Modifier.weight(1f),
            )

            Text(
                text = PlayerGestures.formatPlayerTime(duration),
                color = Color.White.copy(alpha = 0.76f),
                fontSize = 11.sp,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .widthIn(min = 38.dp)
                    .height(28.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
            )
        }

        // Action row: left transport + lightweight streaming rate; right borderless text actions + rotate.
        Box(modifier = Modifier.fillMaxWidth()) {
            val epIndex = state.episodes.indexOfFirst { it.fileIndex == state.currentFileIndex }
            val speedModified = abs(state.playbackSpeed - 1.0f) > 0.01f
            val speedLabel = if (speedModified) PlayerGestures.formatSpeedLabel(state.playbackSpeed) else "倍速"

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 0.dp else 2.dp),
                ) {
                    if (state.episodes.size > 1) {
                        IconButton(
                            onClick = onPreviousEpisode,
                            enabled = epIndex > 0,
                            modifier = Modifier.size(if (isCompact) 36.dp else 40.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = "上一集",
                                tint = if (epIndex > 0) Color.White else Color.White.copy(alpha = 0.3f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier.size(if (isCompact) 38.dp else 42.dp),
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
                            modifier = Modifier.size(if (isCompact) 36.dp else 40.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "下一集",
                                tint = if (epIndex in 0 until state.episodes.lastIndex) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.3f)
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    // Lightweight live streaming speed / progress text placed cleanly beside transport controls.
                    if (state.telemetry.isStreaming && !state.telemetry.isCompleted && !isCompact) {
                        val pct = (state.telemetry.downloadProgress * 100f).roundToInt().coerceIn(0, 100)
                        val text = if (state.telemetry.downloadSpeedBytes > 0L) {
                            "↓ ${formatSpeed(state.telemetry.downloadSpeedBytes)} · $pct%"
                        } else {
                            "已下载 $pct%"
                        }
                        Text(
                            text = text,
                            color = Color.White.copy(alpha = 0.68f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 2.dp else 4.dp),
                    ) {
                        BottomTextAction(
                            label = speedLabel,
                            active = speedModified,
                            onClick = onOpenSpeed,
                        )
                        if (state.episodes.size > 1) {
                            BottomTextAction(
                                label = "选集",
                                active = false,
                                onClick = onOpenEpisodes,
                            )
                        }
                        if (state.audioTracks.size > 1) {
                            BottomTextAction(
                                label = "音轨",
                                active = false,
                                onClick = onOpenMore,
                            )
                        }
                        if (!isCompact) {
                            BottomTextAction(
                                label = state.aspectMode.label,
                                active = state.aspectMode != PlayerAspectMode.FIT,
                                onClick = onOpenAspect,
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onToggleOrientation,
                    modifier = Modifier.size(if (isCompact) 36.dp else 40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ScreenRotation,
                        contentDescription = "切换横竖屏",
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerProgressBar(
    progressRatio: Float,
    bufferedRatio: Float,
    downloadRatio: Float,
    heatmapPoints: List<HeatmapPoint>,
    isScrubbing: Boolean,
    durationMs: Long,
    enabled: Boolean,
    onScrubStart: (Float) -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubFinish: () -> Unit,
    onScrubCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val downloadColor = activeColor.copy(alpha = 0.34f)
    val bufferedColor = Color.White.copy(alpha = 0.44f)
    val trackBgColor = Color.White.copy(alpha = 0.22f)
    val thumbHaloColor = Color.White.copy(alpha = 0.28f)
    val hasHeatmap = heatmapPoints.isNotEmpty()
    val heatmapHeight by animateDpAsState(
        targetValue = if (hasHeatmap) 20.dp else 0.dp,
        animationSpec = tween(durationMillis = 220),
        label = "heatmapHeight",
    )
    var barWidthPx by remember { mutableFloatStateOf(0f) }

    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnChange by rememberUpdatedState(onScrubChange)
    val latestOnFinish by rememberUpdatedState(onScrubFinish)
    val latestOnCancel by rememberUpdatedState(onScrubCancel)

    Box(
        modifier = modifier
            .height(28.dp + heatmapHeight)
            .onSizeChanged { barWidthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestEnabled || barWidthPx <= 0f) return@awaitEachGesture
                    var completed = false
                    var released = false
                    try {
                        down.consume()
                        var currentRatio = (down.position.x / barWidthPx).coerceIn(0f, 1f)
                        latestOnStart(currentRatio)
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            currentRatio = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                            latestOnChange(currentRatio)
                            if (!change.pressed) {
                                released = true
                                break
                            }
                        }
                        if (released) {
                            completed = true
                            latestOnFinish()
                        }
                    } finally {
                        if (!completed) {
                            latestOnCancel()
                        }
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp + heatmapHeight),
        ) {
            val trackH = if (isScrubbing) 4.dp.toPx() else 2.8.dp.toPx()
            val centerY = size.height - 14.dp.toPx()
            val left = 0f
            val right = size.width
            val capRadius = trackH / 2f
            val ratio = progressRatio.coerceIn(0f, 1f)
            val playedX = right * ratio

            // Smooth anonymous playback heatmap directly above the track line.
            if (hasHeatmap && heatmapHeight > 0.dp && right > 0f) {
                val baselineY = centerY - trackH / 2f - 1.5.dp.toPx()
                val maxH = (heatmapHeight.toPx() - 2.dp.toPx()).coerceAtLeast(0f)
                val geometry = HeatmapCurveMath.buildCurveGeometry(
                    points = heatmapPoints,
                    width = right,
                    baselineY = baselineY,
                    maxHeight = maxH,
                )
                if (geometry.segments.isNotEmpty()) {
                    val first = geometry.coordinates.first()
                    val last = geometry.coordinates.last()
                    val curvePath = Path().apply {
                        moveTo(first.first, first.second)
                        for (seg in geometry.segments) {
                            cubicTo(seg.x1, seg.y1, seg.x2, seg.y2, seg.x3, seg.y3)
                        }
                    }
                    val areaPath = Path().apply {
                        moveTo(first.first, baselineY)
                        lineTo(first.first, first.second)
                        for (seg in geometry.segments) {
                            cubicTo(seg.x1, seg.y1, seg.x2, seg.y2, seg.x3, seg.y3)
                        }
                        lineTo(last.first, baselineY)
                        close()
                    }
                    val curveStroke = Stroke(
                        width = 1.15.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    val topY = baselineY - maxH
                    val unplayedFill = Brush.verticalGradient(
                        colors = listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.02f)),
                        startY = topY,
                        endY = baselineY,
                    )
                    drawPath(path = areaPath, brush = unplayedFill)
                    drawPath(
                        path = curvePath,
                        color = Color.White.copy(alpha = 0.42f),
                        style = curveStroke,
                    )

                    if (playedX > 0f) {
                        val playedFill = Brush.verticalGradient(
                            colors = listOf(activeColor.copy(alpha = 0.36f), activeColor.copy(alpha = 0.04f)),
                            startY = topY,
                            endY = baselineY,
                        )
                        clipRect(left = 0f, top = 0f, right = playedX, bottom = size.height) {
                            drawPath(path = areaPath, brush = playedFill)
                            drawPath(
                                path = curvePath,
                                color = activeColor.copy(alpha = 0.85f),
                                style = curveStroke,
                            )
                        }
                    }
                } else if (geometry.coordinates.size == 1) {
                    val (px, py) = geometry.coordinates.first()
                    val dotColor = if (px <= playedX) activeColor else Color.White.copy(alpha = 0.65f)
                    drawCircle(
                        color = dotColor,
                        radius = 2.dp.toPx(),
                        center = Offset(px, py),
                    )
                }

                // Subtle crest markers on prominent local peaks.
                for (peakIdx in geometry.peakIndices) {
                    val (px, py) = geometry.coordinates[peakIdx]
                    val isPlayedPeak = px <= playedX
                    val peakColor = if (isPlayedPeak) activeColor else Color.White.copy(alpha = 0.82f)
                    drawCircle(
                        color = peakColor.copy(alpha = 0.24f),
                        radius = 3.4.dp.toPx(),
                        center = Offset(px, py),
                    )
                    drawCircle(
                        color = peakColor,
                        radius = 1.7.dp.toPx(),
                        center = Offset(px, py),
                    )
                }
            }

            // Base track.
            drawLine(
                color = trackBgColor,
                start = Offset(left, centerY),
                end = Offset(right, centerY),
                strokeWidth = trackH,
                cap = StrokeCap.Round,
            )

            // Streaming BT download progress segment.
            if (downloadRatio > 0f) {
                val dlEnd = (right * downloadRatio.coerceIn(0f, 1f)).coerceAtLeast(capRadius)
                drawLine(
                    color = downloadColor,
                    start = Offset(left, centerY),
                    end = Offset(dlEnd, centerY),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
            }

            // Media3 buffered progress segment.
            if (bufferedRatio > 0f) {
                val bufEnd = (right * bufferedRatio.coerceIn(0f, 1f)).coerceAtLeast(capRadius)
                drawLine(
                    color = bufferedColor,
                    start = Offset(left, centerY),
                    end = Offset(bufEnd, centerY),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
            }

            // Played progress segment.
            if (ratio > 0f) {
                drawLine(
                    color = activeColor,
                    start = Offset(left, centerY),
                    end = Offset(playedX, centerY),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
            }

            // Compact solid white thumb.
            val thumbRadius = if (isScrubbing) 6.5.dp.toPx() else 4.8.dp.toPx()
            val thumbX = playedX.coerceIn(thumbRadius, (right - thumbRadius).coerceAtLeast(thumbRadius))
            if (isScrubbing) {
                drawCircle(
                    color = thumbHaloColor,
                    radius = thumbRadius + 4.dp.toPx(),
                    center = Offset(thumbX, centerY),
                )
            }
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
        }

        // Floating scrub time preview bubble directly above thumb and heatmap crest.
        if (isScrubbing && durationMs > 0L && barWidthPx > 0f) {
            val previewMs = (progressRatio.coerceIn(0f, 1f) * durationMs).roundToLong()
            val bubbleOffsetX = ((progressRatio.coerceIn(0f, 1f) - 0.5f) * (barWidthPx - 64f)).roundToInt()
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.78f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(bubbleOffsetX, -28.dp.roundToPx()) }
                    .border(0.5.dp, Color.White.copy(alpha = 0.16f), CircleShape),
            ) {
                Text(
                    text = PlayerGestures.formatPlayerTime(previewMs),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun BottomTextAction(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.92f),
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun LongPressSpeedHud(speed: Float) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color.Black.copy(alpha = 0.7f),
        modifier = Modifier.border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = PlayerGestures.formatSpeedLabel(speed),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (preset in PlayerGestures.SPEED_PRESETS) {
                    val selected = abs(preset - speed) < 0.01f
                    Text(
                        text = if (preset % 1f == 0f) "${preset.toInt()}x" else "${preset}x",
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.42f),
                        fontSize = if (selected) 11.sp else 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun LongPressLockTarget(
    speed: Float,
    lockArmed: Boolean,
) {
    Surface(
        shape = CircleShape,
        color = if (lockArmed) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
        } else {
            Color.Black.copy(alpha = 0.56f)
        },
        modifier = Modifier.border(
            width = 0.5.dp,
            color = if (lockArmed) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.18f),
            shape = CircleShape,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!lockArmed) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp),
                )
            }
            Icon(
                imageVector = if (lockArmed) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = if (lockArmed) PlayerGestures.formatSpeedLabel(speed) else "锁定",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = if (lockArmed) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun VerticalValueHud(
    icon: ImageVector,
    value: Float,
    label: String,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color.Black.copy(alpha = 0.68f),
        modifier = Modifier.border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(84.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((84f * value.coerceIn(0f, 1f)).dp)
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

private data class AppliedSubtitleStyleTag(
    val preset: SubtitleStylePreset,
    val sizeValue: Float,
    val isInPipMode: Boolean,
    val applyEmbeddedStyles: Boolean,
)

private class SubtitleViewApplyState(
    var styleTag: AppliedSubtitleStyleTag? = null,
    var bottomPaddingFraction: Float = 0f,
    var lastHeightPx: Int = -1,
)

@androidx.annotation.OptIn(UnstableApi::class)
private fun applySubtitleStyleToView(
    subtitleView: SubtitleView,
    styleTag: AppliedSubtitleStyleTag,
    captionStyle: androidx.media3.ui.CaptionStyleCompat,
    bottomPaddingFraction: Float,
) {
    val applyState = (subtitleView.tag as? SubtitleViewApplyState)
        ?: SubtitleViewApplyState().also { subtitleView.tag = it }

    if (applyState.styleTag != styleTag) {
        subtitleView.setViewType(SubtitleView.VIEW_TYPE_CANVAS)
        subtitleView.setStyle(captionStyle)
        subtitleView.setApplyEmbeddedStyles(styleTag.applyEmbeddedStyles)
        // Always apply user-configured text size instead of inconsistent ASS PlayResY sizes.
        subtitleView.setApplyEmbeddedFontSizes(false)
        if (styleTag.isInPipMode) {
            // Scale proportionally to PiP window height and ignore bottom padding.
            subtitleView.setFractionalTextSize(styleTag.sizeValue, true)
        } else {
            subtitleView.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, styleTag.sizeValue)
        }
        // Zero Media3's cue-line-conditional bottomPaddingFraction so view paddingBottom
        // applies uniformly to plain SRT, {\an} SRT, and ASS/SSA cues without double padding.
        subtitleView.setBottomPaddingFraction(0f)
        applyState.styleTag = styleTag
    }

    if (applyState.bottomPaddingFraction != bottomPaddingFraction || applyState.lastHeightPx != subtitleView.height) {
        applyState.bottomPaddingFraction = bottomPaddingFraction
        applySubtitleBottomPadding(subtitleView, applyState)
    }
}

private fun applySubtitleBottomPadding(
    subtitleView: android.view.View,
    applyState: SubtitleViewApplyState,
) {
    val height = subtitleView.height
    val targetPaddingPx = SubtitleStyleConfig.effectiveBottomPaddingPx(
        viewHeightPx = height,
        bottomPaddingFraction = applyState.bottomPaddingFraction,
    )
    applyState.lastHeightPx = height
    if (targetPaddingPx != subtitleView.paddingBottom) {
        subtitleView.setPadding(0, 0, 0, targetPaddingPx)
    }
}

private enum class SubtitlePanelTab {
    LOCAL,
    ONLINE,
    STYLE,
}

@Composable
private fun SubtitlesPanelContent(
    sessionKey: String,
    subtitleTracks: List<PlayerTrackOption>,
    subtitlesDisabled: Boolean,
    subtitleStyle: SubtitleStyleConfig,
    onlineSubtitles: OnlineSubtitleUiState,
    isSideDrawer: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onUpdateSubtitleStyle: (SubtitleStyleConfig, Boolean) -> Unit,
    onSelectSubtitle: (PlayerTrackOption) -> Unit,
    onImportSubtitle: () -> Unit,
    onSearchOnlineSubtitles: (String) -> Unit,
    onSelectOnlineSubtitleProvider: (OnlineSubtitleProviderId) -> Unit,
    onSelectOnlineSubtitle: (OnlineSubtitleCandidate) -> Unit,
) {
    val enabled = !subtitlesDisabled
    var activeTab by remember(sessionKey) { mutableStateOf(SubtitlePanelTab.LOCAL) }
    var searchQuery by remember(sessionKey) { mutableStateOf(onlineSubtitles.query) }

    LaunchedEffect(onlineSubtitles.query) {
        if (searchQuery.isBlank() && onlineSubtitles.query.isNotBlank()) {
            searchQuery = onlineSubtitles.query
        }
    }

    val openOnlineTab = {
        activeTab = SubtitlePanelTab.ONLINE
        if (!onlineSubtitles.hasSearched && !onlineSubtitles.isSearching) {
            onSearchOnlineSubtitles(searchQuery)
        }
    }

    Column(
        modifier = if (isSideDrawer) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 500.dp)
                .navigationBarsPadding()
        },
    ) {
        // Header with subtitle enable toggle switch.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "显示字幕",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (subtitleTracks.isNotEmpty()) {
                    Text(
                        text = "(${subtitleTracks.size})",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 12.sp,
                    )
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
                    uncheckedBorderColor = Color.Transparent,
                ),
            )
        }

        // Compact segmented tab switcher: Loaded vs Online (Xunlei API).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SubtitleTabChip(
                label = "已加载",
                selected = activeTab == SubtitlePanelTab.LOCAL,
                onClick = { activeTab = SubtitlePanelTab.LOCAL },
                modifier = Modifier.weight(1f),
            )
            SubtitleTabChip(
                label = "在线字幕",
                selected = activeTab == SubtitlePanelTab.ONLINE,
                onClick = openOnlineTab,
                modifier = Modifier.weight(1f),
            )
            SubtitleTabChip(
                label = "样式",
                selected = activeTab == SubtitlePanelTab.STYLE,
                onClick = { activeTab = SubtitlePanelTab.STYLE },
                modifier = Modifier.weight(1f),
            )
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

        when (activeTab) {
            SubtitlePanelTab.LOCAL -> {
                if (subtitleTracks.isEmpty()) {
                    Box(
                        modifier = if (isSideDrawer) {
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 32.dp)
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无可用字幕\n可搜索在线字幕或导入本地文件",
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = if (isSideDrawer) {
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 290.dp)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            items = subtitleTracks,
                            key = { "${it.id}:${it.groupIndex}:${it.trackIndex}" },
                        ) { track ->
                            val selected = enabled && track.selected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (enabled) 1f else 0.55f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                        else Color.Transparent,
                                    )
                                    .clickable { onSelectSubtitle(track) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (track.sourceTag.isNotBlank()) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(Color.White.copy(alpha = 0.12f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                            ) {
                                                Text(
                                                    text = track.sourceTag,
                                                    color = Color.White.copy(alpha = 0.8f),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                        Text(
                                            text = track.label,
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (track.detail.isNotBlank()) {
                                        Text(
                                            text = track.detail,
                                            color = Color.White.copy(alpha = 0.52f),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (track.isFetching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已选中",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(17.dp),
                                    )
                                } else if (track.isPendingDownload && track.canFetchNow) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = "拉取字幕",
                                        tint = Color.White.copy(alpha = 0.6f),
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SubtitlePanelTab.ONLINE -> {
                val activeProvider = onlineSubtitles.activeProviderId
                val providerNeedsKey = !onlineSubtitles.isProviderConfigured(activeProvider)
                // Provider switcher chips: Xunlei / OpenSubtitles / ASSRT.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OnlineSubtitleProviderId.entries.forEach { provider ->
                        val selected = provider == activeProvider
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                                    else Color.White.copy(alpha = 0.08f),
                                )
                                .clickable {
                                    onSelectOnlineSubtitleProvider(provider)
                                    val targetState = onlineSubtitles.stateFor(provider)
                                    if (onlineSubtitles.isProviderConfigured(provider) &&
                                        !targetState.hasSearched &&
                                        !targetState.isSearching
                                    ) {
                                        onSearchOnlineSubtitles(searchQuery)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = provider.displayName,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                // Search bar for active subtitle provider.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(16.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "片名 / 关键词",
                                    color = Color.White.copy(alpha = 0.4f),
                                    fontSize = 12.sp,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = { onSearchOnlineSubtitles(searchQuery) },
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清空",
                                tint = Color.White.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { searchQuery = "" },
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
                            .clickable(enabled = !onlineSubtitles.isSearching) {
                                onSearchOnlineSubtitles(searchQuery)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "搜索",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                when {
                    providerNeedsKey -> {
                        Box(
                            modifier = if (isSideDrawer) {
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "未配置 ${activeProvider.displayName}\n请前往 设置 → 播放 → 字幕 配置",
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    onlineSubtitles.isSearching -> {
                        Box(
                            modifier = if (isSideDrawer) {
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .height(180.dp)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.2.dp,
                                color = Color.White,
                            )
                        }
                    }
                    onlineSubtitles.errorMessage != null -> {
                        Box(
                            modifier = if (isSideDrawer) {
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = onlineSubtitles.errorMessage,
                                    color = Color.White.copy(alpha = 0.65f),
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.12f))
                                        .clickable { onSearchOnlineSubtitles(searchQuery) }
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                ) {
                                    Text("重试", color = Color.White, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    onlineSubtitles.results.isEmpty() -> {
                        Box(
                            modifier = if (isSideDrawer) {
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (onlineSubtitles.hasSearched) {
                                    "未找到匹配字幕"
                                } else {
                                    "输入关键词搜索${activeProvider.displayName}字幕"
                                },
                                color = Color.White.copy(alpha = 0.52f),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = if (isSideDrawer) {
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(
                                items = onlineSubtitles.results,
                                key = { it.id },
                            ) { candidate ->
                                val isDownloading = onlineSubtitles.downloadingId == candidate.id
                                val isDownloaded = candidate.id in onlineSubtitles.downloadedIds
                                val isSelected = enabled && subtitleTracks.any { it.id == candidate.id && it.selected }
                                val detail = candidate.displayDetail()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                            else Color.Transparent,
                                        )
                                        .clickable(enabled = onlineSubtitles.downloadingId == null) {
                                            onSelectOnlineSubtitle(candidate)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = candidate.name,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (detail.isNotBlank()) {
                                            Text(
                                                text = detail,
                                                color = if (candidate.isExactMatch) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                                                } else {
                                                    Color.White.copy(alpha = 0.52f)
                                                },
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    when {
                                        isDownloading -> {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        isSelected -> {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "已选中",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                        isDownloaded -> {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "已下载",
                                                tint = Color.White.copy(alpha = 0.55f),
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        else -> {
                                            Icon(
                                                imageVector = Icons.Rounded.Download,
                                                contentDescription = "下载并挂载",
                                                tint = Color.White.copy(alpha = 0.6f),
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            SubtitlePanelTab.STYLE -> {
                SubtitleStyleTabContent(
                    style = subtitleStyle,
                    onUpdateStyle = onUpdateSubtitleStyle,
                    modifier = if (isSideDrawer) {
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth()
                    },
                )
            }
        }

        // Sticky bottom action bar for local subtitle import and online subtitle search.
        if (activeTab != SubtitlePanelTab.STYLE) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.1f))
                        .clickable(onClick = onImportSubtitle)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "本地字幕",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                if (activeTab == SubtitlePanelTab.LOCAL) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                            .clickable(onClick = openOnlineTab)
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "在线字幕",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleStyleTabContent(
    style: SubtitleStyleConfig,
    onUpdateStyle: (SubtitleStyleConfig, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaultStyle = remember { SubtitleStyleConfig() }
    val isDefault = style == defaultStyle
    val marginPercentInt = (style.bottomMarginPercent * 100f).roundToInt()
    // Track latest dragged value across frames so onValueChangeFinished never persists a stale snapshot.
    var latestStyle by remember { mutableStateOf(style) }
    latestStyle = style

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SubtitleStylePreviewBox(style = style)

        // Preset selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "样式",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                )
                if (!isDefault) {
                    Text(
                        text = "恢复默认",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onUpdateStyle(defaultStyle, true) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SubtitleStylePreset.entries.forEach { preset ->
                    val selected = style.preset == preset
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                                else Color.White.copy(alpha = 0.08f),
                            )
                            .border(
                                width = 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable { onUpdateStyle(style.withPreset(preset), true) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = preset.label,
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.78f),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Font size slider
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "字号",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                )
                Text(
                    text = "${style.fontSizeSp.roundToInt()}sp",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Slider(
                value = style.fontSizeSp,
                onValueChange = { raw ->
                    val snapped = raw.roundToInt().toFloat()
                    if (snapped != latestStyle.fontSizeSp) {
                        val next = latestStyle.copy(fontSizeSp = snapped)
                        latestStyle = next
                        onUpdateStyle(next, false)
                    }
                },
                onValueChangeFinished = {
                    onUpdateStyle(latestStyle, true)
                },
                valueRange = SubtitleStyleConfig.MIN_FONT_SIZE_SP..SubtitleStyleConfig.MAX_FONT_SIZE_SP,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                ),
            )
        }

        // Bottom margin slider
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "底部位置",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                )
                Text(
                    text = "$marginPercentInt%",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Slider(
                value = style.bottomMarginPercent,
                onValueChange = { raw ->
                    val snapped = (raw * 100f).roundToInt() / 100f
                    if (snapped != latestStyle.bottomMarginPercent) {
                        val next = latestStyle.copy(bottomMarginPercent = snapped)
                        latestStyle = next
                        onUpdateStyle(next, false)
                    }
                },
                onValueChangeFinished = {
                    onUpdateStyle(latestStyle, true)
                },
                valueRange = SubtitleStyleConfig.MIN_BOTTOM_MARGIN_PERCENT..SubtitleStyleConfig.MAX_BOTTOM_MARGIN_PERCENT,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                ),
            )
        }

        // Embedded ASS/SSA color style toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .clickable { onUpdateStyle(style.copy(applyEmbeddedStyles = !style.applyEmbeddedStyles), true) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "保留内嵌颜色样式",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 12.sp,
                )
                Text(
                    text = "开启后 ASS/SSA 原色优先于预设字色",
                    color = Color.White.copy(alpha = 0.48f),
                    fontSize = 10.sp,
                )
            }
            Switch(
                checked = style.applyEmbeddedStyles,
                onCheckedChange = { onUpdateStyle(style.copy(applyEmbeddedStyles = it), true) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
                    uncheckedBorderColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
private fun SubtitleStylePreviewBox(style: SubtitleStyleConfig) {
    val density = LocalDensity.current
    val sampleText = "字幕预览 · Subtitle"
    val previewFontSize = (style.fontSizeSp * 0.78f).coerceIn(11f, 22f).sp
    val textColor = if (style.preset == SubtitleStylePreset.YELLOW_OUTLINE) {
        Color(0xFFFFE082)
    } else {
        Color.White
    }
    val strokeWidthPx = with(density) { 2.8.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xFF2B3540), Color(0xFF53606E), Color(0xFF2B3540)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (style.preset) {
            SubtitleStylePreset.OUTLINE, SubtitleStylePreset.YELLOW_OUTLINE -> {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = sampleText,
                        fontSize = previewFontSize,
                        fontWeight = FontWeight.Medium,
                        color = Color.Black,
                        style = TextStyle(
                            drawStyle = Stroke(
                                width = strokeWidthPx,
                                join = StrokeJoin.Round,
                            ),
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = sampleText,
                        fontSize = previewFontSize,
                        fontWeight = FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                    )
                }
            }
            SubtitleStylePreset.SHADOW -> {
                Text(
                    text = sampleText,
                    fontSize = previewFontSize,
                    fontWeight = FontWeight.Medium,
                    color = textColor,
                    style = TextStyle(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.85f),
                            offset = Offset(2f, 2f),
                            blurRadius = 4f,
                        ),
                    ),
                    maxLines = 1,
                )
            }
            SubtitleStylePreset.TRANSLUCENT_BOX -> {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = sampleText,
                        fontSize = previewFontSize,
                        fontWeight = FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubtitleTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.58f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun SpeedPanelContent(
    currentSpeed: Float,
    longPressDefault: Float,
    isSideDrawer: Boolean,
    onSelectSpeed: (Float) -> Unit,
    onSelectLongPressDefault: (Float) -> Unit,
) {
    var sliderVal by remember(currentSpeed) { mutableFloatStateOf(currentSpeed.coerceIn(0.25f, 4.0f)) }
    Column(
        modifier = (if (isSideDrawer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().navigationBarsPadding())
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("播放倍速", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(
                PlayerGestures.formatSpeedLabel(sliderVal),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // Preset chips laid out in a clean 3-column grid so side drawer shows all speeds without scrolling.
        val rows = PlayerGestures.SPEED_PRESETS.chunked(3)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (preset in row) {
                        val selected = abs(currentSpeed - preset) < 0.01f
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.08f),
                                )
                                .clickable {
                                    sliderVal = preset
                                    onSelectSpeed(preset)
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = PlayerGestures.formatSpeedLabel(preset),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }

        Slider(
            value = sliderVal,
            onValueChange = { raw ->
                sliderVal = (raw * 20f).roundToInt() / 20f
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

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("长按默认倍速", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Text(
                text = "长按调速 · 下滑锁定",
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.56f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (opt in PlayerGestures.LONG_PRESS_DEFAULT_OPTIONS) {
                    val selected = abs(longPressDefault - opt) < 0.01f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.08f),
                            )
                            .clickable { onSelectLongPressDefault(opt) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = PlayerGestures.formatSpeedLabel(opt),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodesPanelContent(
    episodes: List<PlayerEpisodeItem>,
    currentFileIndex: Int,
    isSideDrawer: Boolean,
    onSelect: (PlayerEpisodeItem) -> Unit,
) {
    Column(
        modifier = if (isSideDrawer) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .navigationBarsPadding()
        },
    ) {
        Text(
            text = "选集 (${episodes.size})",
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
        )
        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
        LazyColumn(
            modifier = if (isSideDrawer) {
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
            },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(episodes, key = { it.fileIndex }) { ep ->
                val selected = ep.fileIndex == currentFileIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            else Color.White.copy(alpha = 0.05f),
                        )
                        .clickable { onSelect(ep) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (selected) Icons.Rounded.PlayArrow else Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.56f),
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = ep.title.ifBlank { ep.fileName },
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AspectPanelContent(
    aspectMode: PlayerAspectMode,
    isSideDrawer: Boolean,
    onSelectAspectMode: (PlayerAspectMode) -> Unit,
) {
    Column(
        modifier = (if (isSideDrawer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().navigationBarsPadding())
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AspectRatio,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text("画面比例", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mode in PlayerAspectMode.entries) {
                val selected = mode == aspectMode
                val desc = when (mode) {
                    PlayerAspectMode.FIT -> "保持原始比例完整显示"
                    PlayerAspectMode.ZOOM -> "等比放大填满屏幕"
                    PlayerAspectMode.FILL -> "拉伸铺满整个画面"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            else Color.White.copy(alpha = 0.06f),
                        )
                        .clickable { onSelectAspectMode(mode) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = mode.label,
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                        Text(
                            text = desc,
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.sp,
                        )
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
        }
    }
}

@Composable
private fun MorePanelContent(
    audioTracks: List<PlayerTrackOption>,
    aspectMode: PlayerAspectMode,
    orientationMode: PlayerOrientationMode,
    longPressDefaultSpeed: Float,
    showAspectSection: Boolean,
    isSideDrawer: Boolean,
    onSelectAspectMode: (PlayerAspectMode) -> Unit,
    onSelectOrientationMode: (PlayerOrientationMode) -> Unit,
    onSelectLongPressDefaultSpeed: (Float) -> Unit,
    onSelectAudioTrack: (PlayerTrackOption) -> Unit,
) {
    Column(
        modifier = (if (isSideDrawer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().navigationBarsPadding())
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("更多设置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)

        // Screen orientation mode.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("屏幕方向", fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (mode in PlayerOrientationMode.entries) {
                    val selected = mode == orientationMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.08f),
                            )
                            .clickable { onSelectOrientationMode(mode) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.label,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Compact portrait screens hide the bottom aspect button, so expose it here as a fallback.
        if (showAspectSection) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("画面比例", fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (mode in PlayerAspectMode.entries) {
                        val selected = mode == aspectMode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.08f),
                                )
                                .clickable { onSelectAspectMode(mode) }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = mode.label,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Long-press temporary speed default.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("长按默认倍速", fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (opt in PlayerGestures.LONG_PRESS_DEFAULT_OPTIONS) {
                    val selected = abs(longPressDefaultSpeed - opt) < 0.01f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.08f),
                            )
                            .clickable { onSelectLongPressDefaultSpeed(opt) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = PlayerGestures.formatSpeedLabel(opt),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        // Audio tracks.
        if (audioTracks.isNotEmpty()) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(17.dp),
                    )
                    Text("音轨", fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f))
                }
                for (track in audioTracks) {
                    val selected = track.selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                else Color.White.copy(alpha = 0.04f),
                            )
                            .clickable { onSelectAudioTrack(track) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.label,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (track.detail.isNotBlank()) {
                                Text(
                                    text = track.detail,
                                    color = Color.White.copy(alpha = 0.52f),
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
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val LONG_PRESS_TIMEOUT_MS = 320L
internal const val DOUBLE_TAP_WINDOW_MS = 260L
