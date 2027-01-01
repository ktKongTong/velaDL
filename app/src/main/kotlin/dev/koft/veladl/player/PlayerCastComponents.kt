package dev.koft.veladl.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.koft.veladl.cast.CastDevice
import dev.koft.veladl.cast.CastTransportState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun CastPanelContent(
    cast: CastUiState,
    hasActiveLocalSubtitle: Boolean,
    isSideDrawer: Boolean,
    onRefreshDevices: () -> Unit,
    onSelectDevice: (CastDevice) -> Unit,
    onStopCast: () -> Unit,
    onToggleIncludeSubtitle: (Boolean) -> Unit,
    onCopyLanLink: () -> Unit,
    onShareLanLink: () -> Unit,
    onCloseLanShare: () -> Unit,
) {
    val session = cast.session
    Column(
        modifier = if (isSideDrawer) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .navigationBarsPadding()
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "投屏 (DLNA)",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            if (session.isConnected) {
                Text(
                    text = "断开",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onStopCast)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (cast.isScanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                IconButton(
                    onClick = onRefreshDevices,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重新搜索设备",
                        tint = Color.White.copy(alpha = 0.86f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

        LazyColumn(
            modifier = if (isSideDrawer) {
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
            },
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val activeError = session.errorMessage ?: cast.scanError
            if (!activeError.isNullOrBlank()) {
                item(key = "cast_error") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                0.5.dp,
                                MaterialTheme.colorScheme.error.copy(alpha = 0.36f),
                                RoundedCornerShape(12.dp),
                            ),
                    ) {
                        Text(
                            text = activeError,
                            color = Color(0xFFFFB4AB),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
            }

            if (hasActiveLocalSubtitle) {
                item(key = "cast_subtitle_toggle") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "携带当前字幕",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "需电视/播放器支持 DLNA 外挂字幕",
                                color = Color.White.copy(alpha = 0.58f),
                                fontSize = 11.sp,
                            )
                        }
                        Switch(
                            checked = session.includeSubtitle,
                            onCheckedChange = onToggleIncludeSubtitle,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }

            if (cast.devices.isEmpty()) {
                item(key = "cast_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(horizontal = 16.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tv,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.42f),
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            text = if (cast.isScanning) {
                                "正在搜索同一 Wi-Fi 下的 DLNA 设备…"
                            } else {
                                "未发现 DLNA 投屏设备"
                            },
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "请确保电视、盒子或 Kodi 与手机处于同一局域网，也可使用下方局域网链接手动播放。",
                            color = Color.White.copy(alpha = 0.54f),
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                items(cast.devices, key = { it.id }) { device ->
                    val isSelected = session.device?.id == device.id && (session.isConnected || session.isConnecting)
                    val subtitleParts = buildList {
                        if (device.host.isNotBlank()) add(device.host)
                        device.modelName?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                else Color.White.copy(alpha = 0.06f),
                            )
                            .border(
                                width = if (isSelected) 1.dp else 0.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelectDevice(device) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (isSelected && session.isConnected) Icons.Rounded.CastConnected else Icons.Rounded.Tv,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(21.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.friendlyName,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitleParts.isNotEmpty()) {
                                Text(
                                    text = subtitleParts.joinToString(" · "),
                                    color = Color.White.copy(alpha = 0.56f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        when {
                            isSelected && session.isConnecting -> CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            isSelected && session.isConnected -> Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已连接",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            item(key = "cast_lan_fallback") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "局域网播放链接",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (!session.isConnected && !session.lanShareUrl.isNullOrBlank()) {
                            Text(
                                text = "关闭链接",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onCloseLanShare)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = session.lanShareUrl?.takeIf { it.isNotBlank() }
                            ?: "开启后生成一次性局域网地址，可供 VLC / Kodi / 电视浏览器直接播放，断开投屏即失效。",
                        color = Color.White.copy(alpha = 0.58f),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onCopyLanLink,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("复制链接", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onShareLanLink,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("分享", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private data class CastDoubleTapFeedback(
    val zone: Int,
    val timestampMs: Long,
    val targetPlaying: Boolean,
)

internal enum class CastDragGestureMode {
    NONE,
    IGNORED,
    SEEK,
    VOLUME,
}

internal object CastRemoteGestures {
    /**
     * Treats `ScrollState.maxValue`'s initial pre-measure sentinel (`Int.MAX_VALUE`) as non-scrollable
     * so vertical volume drag works immediately on screens where content fits without overflow.
     */
    fun isVerticallyScrollable(maxValue: Int): Boolean = maxValue in 1 until Int.MAX_VALUE

    fun resolveDragMode(
        dragDeltaX: Float,
        dragDeltaY: Float,
        durationMs: Long,
        supportsVolume: Boolean,
        canScrollVertically: Boolean,
    ): CastDragGestureMode {
        return if (abs(dragDeltaX) >= abs(dragDeltaY)) {
            if (durationMs > 0L) CastDragGestureMode.SEEK else CastDragGestureMode.IGNORED
        } else {
            if (supportsVolume && !canScrollVertically) {
                CastDragGestureMode.VOLUME
            } else {
                CastDragGestureMode.IGNORED
            }
        }
    }

    fun computeSeekTargetAndDelta(
        startPositionMs: Long,
        dragDeltaX: Float,
        widthPx: Float,
        durationMs: Long,
    ): Pair<Long, Long>? {
        if (widthPx <= 0f || durationMs <= 0L) return null
        val safeStart = startPositionMs.coerceIn(0L, durationMs)
        val rawDelta = PlayerGestures.computeSeekDeltaMs(
            dragDeltaX = dragDeltaX,
            widthPx = widthPx,
            durationMs = durationMs,
        )
        val target = (safeStart + rawDelta).coerceIn(0L, durationMs)
        return target to (target - safeStart)
    }

    fun computeVolumeNorm(
        startVolumePercent: Int,
        dragDeltaY: Float,
        heightPx: Float,
    ): Float {
        val startNorm = startVolumePercent.coerceIn(0, 100) / 100f
        return (startNorm + PlayerGestures.computeVerticalDelta(dragDeltaY, heightPx))
            .coerceIn(0f, 1f)
    }

    fun computeVolumePercent(
        startVolumePercent: Int,
        dragDeltaY: Float,
        heightPx: Float,
    ): Int = (computeVolumeNorm(startVolumePercent, dragDeltaY, heightPx) * 100f)
        .roundToInt()
        .coerceIn(0, 100)

    fun buildGestureHint(
        durationMs: Long,
        supportsVolume: Boolean,
        canScrollVertically: Boolean = false,
    ): String {
        val canSeek = durationMs > 0L
        val canAdjustVolume = supportsVolume && !canScrollVertically
        return when {
            canSeek && canAdjustVolume -> "左右滑动调进度 · 上下滑动调音量 · 双击快进/快退"
            canSeek -> "左右滑动调进度 · 双击快进/快退"
            canAdjustVolume -> "上下滑动调音量 · 双击快进/快退"
            else -> "双击左/中/右侧可快退、播停或快进"
        }
    }
}

@Composable
internal fun CastRemoteOverlay(
    state: PlayerUiState,
    gesturesEnabled: Boolean = true,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetVolume: (Int) -> Unit,
    onOpenDevices: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onCopyLanLink: () -> Unit,
    onStopCast: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val session = state.cast.session
    val deviceName = session.device?.friendlyName.orEmpty().ifBlank { "投屏设备" }
    val statusLabel = when {
        session.isBuffering || session.transportState == CastTransportState.TRANSITIONING -> "正在缓冲…"
        session.isPlaying -> "正在投屏播放"
        session.transportState == CastTransportState.STOPPED -> "已停止"
        else -> "已暂停"
    }

    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderValue by remember { mutableFloatStateOf(0f) }

    // Live gesture HUD states
    var dragSeekPreviewMs by remember { mutableStateOf<Long?>(null) }
    var dragSeekDeltaMs by remember { mutableLongStateOf(0L) }
    var dragSeekDurationMs by remember { mutableLongStateOf(0L) }
    var dragVolumePercent by remember { mutableStateOf<Int?>(null) }
    var volumeHudNorm by remember { mutableStateOf<Float?>(null) }
    var volumeHideJob by remember { mutableStateOf<Job?>(null) }
    var doubleTapFeedback by remember { mutableStateOf<CastDoubleTapFeedback?>(null) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapZone by remember { mutableIntStateOf(Int.MIN_VALUE) }

    LaunchedEffect(doubleTapFeedback) {
        if (doubleTapFeedback != null) {
            delay(650L)
            doubleTapFeedback = null
        }
    }

    val edgeGuardPx = with(density) { 24.dp.toPx() }
    val touchSlopPx = with(density) { 12.dp.toPx() }

    val portraitScrollState = rememberScrollState()
    val landscapeScrollState = rememberScrollState()
    val canScrollPortrait by remember(portraitScrollState) {
        derivedStateOf { CastRemoteGestures.isVerticallyScrollable(portraitScrollState.maxValue) }
    }
    val canScrollLandscape by remember(landscapeScrollState) {
        derivedStateOf { CastRemoteGestures.isVerticallyScrollable(landscapeScrollState.maxValue) }
    }

    val latestSession by rememberUpdatedState(session)
    val latestOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnSeekBy by rememberUpdatedState(onSeekBy)
    val latestOnSetVolume by rememberUpdatedState(onSetVolume)

    val durationMs = session.durationMs.coerceAtLeast(0L)
    val activeGestureSeekMs = dragSeekPreviewMs
    val effectiveDurationMs = if (activeGestureSeekMs != null && dragSeekDurationMs > 0L) {
        dragSeekDurationMs
    } else {
        durationMs
    }
    val effectivePositionMs = when {
        activeGestureSeekMs != null -> activeGestureSeekMs
        isSeeking && durationMs > 0L -> (seekSliderValue * durationMs).roundToLong()
        else -> session.positionMs.coerceAtLeast(0L)
    }
    val sliderFraction = if (effectiveDurationMs > 0L) {
        when {
            activeGestureSeekMs != null -> (activeGestureSeekMs.toFloat() / effectiveDurationMs.toFloat())
            isSeeking -> seekSliderValue
            else -> (session.positionMs.toFloat() / effectiveDurationMs.toFloat())
        }.coerceIn(0f, 1f)
    } else {
        0f
    }

    val mediaTitle = state.title.ifBlank { state.fileName }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF50B0D11))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .navigationBarsPadding(),
    ) {
        val isCompactLandscape = maxHeight < 520.dp && maxWidth >= 520.dp
        val canScrollVertically = if (isCompactLandscape) canScrollLandscape else canScrollPortrait
        val latestCanScrollVertically by rememberUpdatedState(canScrollVertically)
        val gestureHint = remember(durationMs > 0L, session.supportsVolume, canScrollVertically) {
            CastRemoteGestures.buildGestureHint(
                durationMs = durationMs,
                supportsVolume = session.supportsVolume,
                canScrollVertically = canScrollVertically,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(
                    gesturesEnabled,
                    session.device?.id,
                    session.media?.taskId,
                    session.media?.fileIndex,
                    edgeGuardPx,
                    touchSlopPx,
                ) {
                    if (!gesturesEnabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        if (PlayerGestures.isInEdgeGuardZone(down.position.x, w, edgeGuardPx)) {
                            return@awaitEachGesture
                        }

                        var dragMode = CastDragGestureMode.NONE
                        var seekStartMs = latestSession.positionMs.coerceAtLeast(0L)
                        var seekDurationMs = latestSession.durationMs.coerceAtLeast(0L)
                        var startVolumePercent = latestSession.volumePercent.coerceIn(0, 100)
                        var lastVolumeNorm = startVolumePercent / 100f
                        var pointerEnded = false
                        var childConsumed = false
                        var committedNormalRelease = false

                        try {
                            while (!pointerEnded) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                if (ev.changes.count { it.pressed } >= 2) {
                                    // Abort cleanly on multi-touch without committing seek/volume.
                                    lastTapTimeMs = 0L
                                    lastTapZone = Int.MIN_VALUE
                                    break
                                }
                                val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) {
                                    childConsumed = true
                                    lastTapTimeMs = 0L
                                    lastTapZone = Int.MIN_VALUE
                                    break
                                }

                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y

                                if (dragMode == CastDragGestureMode.NONE) {
                                    if (!change.pressed) {
                                        pointerEnded = true
                                        break
                                    }
                                    if (hypot(dx, dy) > touchSlopPx) {
                                        lastTapTimeMs = 0L
                                        lastTapZone = Int.MIN_VALUE
                                        val nextMode = CastRemoteGestures.resolveDragMode(
                                            dragDeltaX = dx,
                                            dragDeltaY = dy,
                                            durationMs = latestSession.durationMs.coerceAtLeast(0L),
                                            supportsVolume = latestSession.supportsVolume,
                                            canScrollVertically = latestCanScrollVertically,
                                        )
                                        dragMode = nextMode
                                        if (nextMode != CastDragGestureMode.IGNORED) {
                                            change.consume()
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        when (nextMode) {
                                            CastDragGestureMode.SEEK -> {
                                                seekStartMs = latestSession.positionMs.coerceAtLeast(0L)
                                                seekDurationMs = latestSession.durationMs.coerceAtLeast(0L)
                                                dragSeekDurationMs = seekDurationMs
                                                val initialResult = CastRemoteGestures.computeSeekTargetAndDelta(
                                                    startPositionMs = seekStartMs,
                                                    dragDeltaX = dx,
                                                    widthPx = w,
                                                    durationMs = seekDurationMs,
                                                )
                                                dragSeekPreviewMs = initialResult?.first ?: seekStartMs
                                                dragSeekDeltaMs = initialResult?.second ?: 0L
                                            }
                                            CastDragGestureMode.VOLUME -> {
                                                volumeHideJob?.cancel()
                                                volumeHideJob = null
                                                startVolumePercent = latestSession.volumePercent.coerceIn(0, 100)
                                                val initialNorm = CastRemoteGestures.computeVolumeNorm(
                                                    startVolumePercent = startVolumePercent,
                                                    dragDeltaY = dy,
                                                    heightPx = h,
                                                )
                                                lastVolumeNorm = initialNorm
                                                dragVolumePercent = (initialNorm * 100f).roundToInt().coerceIn(0, 100)
                                                volumeHudNorm = initialNorm
                                            }
                                            else -> Unit
                                        }
                                    }
                                } else {
                                    if (dragMode != CastDragGestureMode.IGNORED) {
                                        change.consume()
                                    }
                                    when (dragMode) {
                                        CastDragGestureMode.SEEK -> {
                                            val result = CastRemoteGestures.computeSeekTargetAndDelta(
                                                startPositionMs = seekStartMs,
                                                dragDeltaX = dx,
                                                widthPx = w,
                                                durationMs = seekDurationMs,
                                            )
                                            if (result != null) {
                                                dragSeekPreviewMs = result.first
                                                dragSeekDeltaMs = result.second
                                            }
                                        }
                                        CastDragGestureMode.VOLUME -> {
                                            val nextNorm = CastRemoteGestures.computeVolumeNorm(
                                                startVolumePercent = startVolumePercent,
                                                dragDeltaY = dy,
                                                heightPx = h,
                                            )
                                            lastVolumeNorm = nextNorm
                                            dragVolumePercent = (nextNorm * 100f).roundToInt().coerceIn(0, 100)
                                            volumeHudNorm = nextNorm
                                        }
                                        else -> Unit
                                    }
                                    if (!change.pressed) {
                                        pointerEnded = true
                                    }
                                }
                            }

                            if (!pointerEnded || childConsumed) {
                                return@awaitEachGesture
                            }

                            committedNormalRelease = true
                            when (dragMode) {
                                CastDragGestureMode.NONE -> {
                                    val now = System.currentTimeMillis()
                                    val zone = PlayerGestures.resolveDoubleTapZone(down.position.x, w)
                                    if (zone == lastTapZone && (now - lastTapTimeMs) <= DOUBLE_TAP_WINDOW_MS) {
                                        lastTapTimeMs = 0L
                                        lastTapZone = Int.MIN_VALUE
                                        when (zone) {
                                            -1 -> {
                                                latestOnSeekBy(-10_000L)
                                                doubleTapFeedback = CastDoubleTapFeedback(-1, now, latestSession.isPlaying)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            1 -> {
                                                latestOnSeekBy(10_000L)
                                                doubleTapFeedback = CastDoubleTapFeedback(1, now, latestSession.isPlaying)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            else -> {
                                                val targetPlaying = !latestSession.isPlaying
                                                latestOnTogglePlayPause()
                                                doubleTapFeedback = CastDoubleTapFeedback(0, now, targetPlaying)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    } else {
                                        lastTapTimeMs = now
                                        lastTapZone = zone
                                    }
                                }
                                CastDragGestureMode.SEEK -> {
                                    val target = dragSeekPreviewMs
                                    dragSeekPreviewMs = null
                                    dragSeekDeltaMs = 0L
                                    dragSeekDurationMs = 0L
                                    if (target != null) {
                                        latestOnSeekTo(target)
                                    }
                                }
                                CastDragGestureMode.VOLUME -> {
                                    val targetVol = (lastVolumeNorm * 100f).roundToInt().coerceIn(0, 100)
                                    latestOnSetVolume(targetVol)
                                    dragVolumePercent = null
                                    volumeHideJob?.cancel()
                                    volumeHideJob = scope.launch {
                                        delay(450L)
                                        volumeHudNorm = null
                                    }
                                }
                                CastDragGestureMode.IGNORED -> Unit
                            }
                        } finally {
                            if (!committedNormalRelease) {
                                dragSeekPreviewMs = null
                                dragSeekDeltaMs = 0L
                                dragSeekDurationMs = 0L
                                dragVolumePercent = null
                                volumeHideJob?.cancel()
                                volumeHideJob = null
                                volumeHudNorm = null
                            }
                        }
                    }
                },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Minimal top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = if (isCompactLandscape) 4.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(if (isCompactLandscape) 36.dp else 40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White,
                        )
                    }
                    Text(
                        text = "投屏遥控",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = onOpenDevices,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("切换设备", fontSize = 12.sp)
                    }
                }

                if (isCompactLandscape) {
                    // Two-column landscape layout so every control fits cleanly without scrolling.
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Left: device badge + media info
                        Column(
                            modifier = Modifier.weight(0.9f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CastConnected,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Text(
                                text = deviceName,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = mediaTitle,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = statusLabel,
                                color = Color.White.copy(alpha = 0.64f),
                                fontSize = 12.sp,
                            )
                            Text(
                                text = gestureHint,
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center,
                            )
                            if (!session.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = session.errorMessage,
                                    color = Color(0xFFFFB4AB),
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Right: seek, transport, volume, quick actions
                        Column(
                            modifier = Modifier
                                .weight(1.1f)
                                .verticalScroll(landscapeScrollState, enabled = canScrollLandscape),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CastSeekSection(
                                sliderFraction = sliderFraction,
                                durationMs = effectiveDurationMs,
                                effectivePositionMs = effectivePositionMs,
                                compact = true,
                                onSeekChange = { ratio ->
                                    isSeeking = true
                                    seekSliderValue = ratio
                                },
                                onSeekFinish = {
                                    val target = (seekSliderValue * durationMs).roundToLong()
                                    isSeeking = false
                                    onSeekTo(target)
                                },
                            )
                            CastTransportRow(
                                isPlaying = session.isPlaying,
                                isBuffering = session.isBuffering,
                                compact = true,
                                onSeekBy = onSeekBy,
                                onTogglePlayPause = onTogglePlayPause,
                            )
                            if (session.supportsVolume) {
                                CastVolumeRow(
                                    volumePercent = session.volumePercent,
                                    overrideVolumePercent = dragVolumePercent,
                                    compact = true,
                                    onSetVolume = onSetVolume,
                                )
                            }
                            CastQuickActionsRow(
                                showEpisodes = state.episodes.size > 1,
                                compact = true,
                                onOpenEpisodes = onOpenEpisodes,
                                onCopyLanLink = onCopyLanLink,
                                onStopCast = onStopCast,
                            )
                        }
                    }
                } else {
                    // Portrait layout
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(portraitScrollState, enabled = canScrollPortrait),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 460.dp)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CastConnected,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = deviceName,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = mediaTitle,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = statusLabel,
                                    color = Color.White.copy(alpha = 0.64f),
                                    fontSize = 12.sp,
                                )
                            }
                            if (!session.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = session.errorMessage,
                                    color = Color(0xFFFFB4AB),
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            CastSeekSection(
                                sliderFraction = sliderFraction,
                                durationMs = effectiveDurationMs,
                                effectivePositionMs = effectivePositionMs,
                                compact = false,
                                onSeekChange = { ratio ->
                                    isSeeking = true
                                    seekSliderValue = ratio
                                },
                                onSeekFinish = {
                                    val target = (seekSliderValue * durationMs).roundToLong()
                                    isSeeking = false
                                    onSeekTo(target)
                                },
                            )
                            CastTransportRow(
                                isPlaying = session.isPlaying,
                                isBuffering = session.isBuffering,
                                compact = false,
                                onSeekBy = onSeekBy,
                                onTogglePlayPause = onTogglePlayPause,
                            )
                            if (session.supportsVolume) {
                                CastVolumeRow(
                                    volumePercent = session.volumePercent,
                                    overrideVolumePercent = dragVolumePercent,
                                    compact = false,
                                    onSetVolume = onSetVolume,
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            CastQuickActionsRow(
                                showEpisodes = state.episodes.size > 1,
                                compact = false,
                                onOpenEpisodes = onOpenEpisodes,
                                onCopyLanLink = onCopyLanLink,
                                onStopCast = onStopCast,
                            )
                            Text(
                                text = gestureHint,
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Seek preview HUD pill for horizontal drag gesture.
            val seekPreview = dragSeekPreviewMs
            AnimatedVisibility(
                visible = seekPreview != null,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                if (seekPreview != null && effectiveDurationMs > 0L) {
                    val progress = (seekPreview.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Black.copy(alpha = 0.78f),
                        modifier = Modifier.border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)),
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(min = 164.dp)
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = PlayerGestures.formatSignedDeltaTime(dragSeekDeltaMs),
                                color = MaterialTheme.colorScheme.primary,
                                style = TextStyle(
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                            Text(
                                text = "${PlayerGestures.formatPlayerTime(seekPreview)} / ${PlayerGestures.formatPlayerTime(effectiveDurationMs)}",
                                color = Color.White,
                                style = TextStyle(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                            Box(
                                modifier = Modifier
                                    .width(124.dp)
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.22f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(progress)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                    }
                }
            }

            // Cast volume HUD pill for vertical drag gesture.
            val vVal = volumeHudNorm
            AnimatedVisibility(
                visible = vVal != null,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(160)),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 32.dp),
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

            // Double-tap seek / play-pause pulse indicator.
            val dt = doubleTapFeedback
            AnimatedVisibility(
                visible = dt != null,
                enter = fadeIn(tween(100)) + scaleIn(initialScale = 0.85f),
                exit = fadeOut(tween(150)),
                modifier = Modifier.align(
                    when (dt?.zone) {
                        -1 -> Alignment.CenterStart
                        1 -> Alignment.CenterEnd
                        else -> Alignment.Center
                    },
                ),
            ) {
                if (dt != null) {
                    val (icon, text) = when (dt.zone) {
                        -1 -> Icons.Rounded.FastRewind to "-10s"
                        1 -> Icons.Rounded.FastForward to "+10s"
                        else -> (if (dt.targetPlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause) to
                            (if (dt.targetPlaying) "播放" else "暂停")
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier
                            .padding(horizontal = 40.dp)
                            .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape),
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
        }
    }
}

@Composable
private fun CastSeekSection(
    sliderFraction: Float,
    durationMs: Long,
    effectivePositionMs: Long,
    compact: Boolean,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = sliderFraction,
            enabled = durationMs > 0L,
            onValueChange = onSeekChange,
            onValueChangeFinished = onSeekFinish,
            modifier = if (compact) Modifier.height(30.dp) else Modifier,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
            ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = PlayerGestures.formatPlayerTime(effectivePositionMs),
                color = Color.White.copy(alpha = 0.78f),
                style = TextStyle(fontSize = if (compact) 11.sp else 12.sp, fontFeatureSettings = "tnum"),
            )
            Text(
                text = if (durationMs > 0L) PlayerGestures.formatPlayerTime(durationMs) else "--:--",
                color = Color.White.copy(alpha = 0.54f),
                style = TextStyle(fontSize = if (compact) 11.sp else 12.sp, fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun CastTransportRow(
    isPlaying: Boolean,
    isBuffering: Boolean,
    compact: Boolean,
    onSeekBy: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
) {
    val sideBtnSize = if (compact) 42.dp else 48.dp
    val mainBtnSize = if (compact) 54.dp else 64.dp
    Row(
        horizontalArrangement = Arrangement.spacedBy(if (compact) 18.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { onSeekBy(-10_000L) },
            modifier = Modifier
                .size(sideBtnSize)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            Icon(
                imageVector = Icons.Rounded.FastRewind,
                contentDescription = "快退 10 秒",
                tint = Color.White,
                modifier = Modifier.size(if (compact) 22.dp else 24.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(mainBtnSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(onClick = onTogglePlayPause),
            contentAlignment = Alignment.Center,
        ) {
            if (isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(if (compact) 22.dp else 26.dp),
                    strokeWidth = 2.5.dp,
                    color = Color.White,
                )
            } else {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(if (compact) 28.dp else 34.dp),
                )
            }
        }
        IconButton(
            onClick = { onSeekBy(10_000L) },
            modifier = Modifier
                .size(sideBtnSize)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            Icon(
                imageVector = Icons.Rounded.FastForward,
                contentDescription = "快进 10 秒",
                tint = Color.White,
                modifier = Modifier.size(if (compact) 22.dp else 24.dp),
            )
        }
    }
}

@Composable
private fun CastVolumeRow(
    volumePercent: Int,
    overrideVolumePercent: Int? = null,
    compact: Boolean,
    onSetVolume: (Int) -> Unit,
) {
    var volSlider by remember(volumePercent) {
        mutableFloatStateOf(volumePercent.toFloat())
    }
    val displayedVolume = overrideVolumePercent?.toFloat() ?: volSlider
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = "音量",
            tint = Color.White.copy(alpha = 0.72f),
            modifier = Modifier.size(if (compact) 18.dp else 20.dp),
        )
        Slider(
            value = displayedVolume,
            valueRange = 0f..100f,
            onValueChange = { volSlider = it },
            onValueChangeFinished = { onSetVolume(volSlider.roundToInt()) },
            modifier = Modifier
                .weight(1f)
                .then(if (compact) Modifier.height(30.dp) else Modifier),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White.copy(alpha = 0.85f),
                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
            ),
        )
        Text(
            text = "${displayedVolume.roundToInt()}%",
            color = Color.White.copy(alpha = 0.72f),
            style = TextStyle(fontSize = if (compact) 11.sp else 12.sp, fontFeatureSettings = "tnum"),
            modifier = Modifier.width(34.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun CastQuickActionsRow(
    showEpisodes: Boolean,
    compact: Boolean,
    onOpenEpisodes: () -> Unit,
    onCopyLanLink: () -> Unit,
    onStopCast: () -> Unit,
) {
    val btnHeight = if (compact) 34.dp else 40.dp
    val hPad = if (compact) 11.dp else 14.dp
    val fontSize = if (compact) 12.sp else 13.sp
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showEpisodes) {
            OutlinedButton(
                onClick = onOpenEpisodes,
                modifier = Modifier.height(btnHeight),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = hPad, vertical = 4.dp),
            ) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("选集", fontSize = fontSize)
            }
        }
        OutlinedButton(
            onClick = onCopyLanLink,
            modifier = Modifier.height(btnHeight),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = hPad, vertical = 4.dp),
        ) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text("复制链接", fontSize = fontSize)
        }
        Button(
            onClick = onStopCast,
            modifier = Modifier.height(btnHeight),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White.copy(alpha = 0.14f),
                contentColor = Color.White,
            ),
            contentPadding = PaddingValues(horizontal = hPad + 2.dp, vertical = 4.dp),
        ) {
            Text("退出投屏", fontSize = fontSize, fontWeight = FontWeight.Medium)
        }
    }
}
