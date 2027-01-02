package dev.koft.veladl.player

import android.util.Rational
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object PlayerGestures {
    val SPEED_PRESETS: List<Float> = listOf(
        0.5f,
        0.75f,
        1.0f,
        1.25f,
        1.5f,
        2.0f,
        2.5f,
        3.0f,
        4.0f,
    )

    val LONG_PRESS_DEFAULT_OPTIONS: List<Float> = listOf(1.5f, 2.0f, 3.0f)

    const val MIN_PIP_ASPECT_RATIO = 0.41841f
    const val MAX_PIP_ASPECT_RATIO = 2.39f
    const val DEFAULT_PIP_ASPECT_RATIO = 16f / 9f

    /**
     * Returns true when a touch starting at [startX] sits inside the left/right edge zone reserved
     * for Android system back gestures.
     */
    fun isInEdgeGuardZone(startX: Float, widthPx: Float, edgeGuardPx: Float): Boolean {
        if (widthPx <= 0f || edgeGuardPx <= 0f) return false
        return startX <= edgeGuardPx || startX >= (widthPx - edgeGuardPx)
    }

    /**
     * Maps horizontal drag distance during a long press onto discrete [SPEED_PRESETS] steps,
     * starting from [anchorSpeed]. Dragging right speeds up; dragging left slows down.
     */
    fun computeLongPressDragSpeed(
        anchorSpeed: Float,
        dragDeltaX: Float,
        stepPx: Float,
    ): Float {
        if (SPEED_PRESETS.isEmpty()) return anchorSpeed
        val safeStep = stepPx.coerceAtLeast(1f)
        val anchorIdx = nearestSpeedPresetIndex(anchorSpeed)
        val stepDelta = (dragDeltaX / safeStep).roundToInt()
        val targetIdx = (anchorIdx + stepDelta).coerceIn(0, SPEED_PRESETS.lastIndex)
        return SPEED_PRESETS[targetIdx]
    }

    fun nearestSpeedPresetIndex(speed: Float): Int =
        SPEED_PRESETS.indices.minByOrNull { abs(SPEED_PRESETS[it] - speed) } ?: 2

    /**
     * Resolves the starting temporary speed when a long press begins: prefers the last cancelled
     * temporary speed in the current session, falling back to [defaultSpeed] (2.0x by default).
     */
    fun resolveLongPressAnchorSpeed(defaultSpeed: Float, lastTemporarySpeed: Float?): Float {
        val candidate = lastTemporarySpeed ?: defaultSpeed
        return candidate.coerceIn(SPEED_PRESETS.first(), SPEED_PRESETS.last())
    }

    /**
     * Returns true when the user drags downward past [thresholdPx] during a long-press speed
     * boost, signaling "release here to lock the chosen speed".
     */
    fun shouldLockLongPressSpeed(dragDeltaY: Float, thresholdPx: Float): Boolean {
        if (thresholdPx <= 0f) return false
        return dragDeltaY >= thresholdPx
    }

    /**
     * Converts a horizontal seek swipe delta to milliseconds. Full-screen width maps to a
     * bounded window (at most 180s, scaled gently for shorter videos) so scrubbing feels precise.
     */
    fun computeSeekDeltaMs(
        dragDeltaX: Float,
        widthPx: Float,
        durationMs: Long,
    ): Long {
        if (widthPx <= 0f || durationMs <= 0L) return 0L
        val fullWidthWindowMs = (durationMs * 0.25f).roundToLong().coerceIn(30_000L, 180_000L)
        return ((dragDeltaX / widthPx) * fullWidthWindowMs).roundToLong()
    }

    /**
     * Converts a vertical drag delta (positive = up, negative = down) to a normalized `[0, 1]`
     * brightness/volume delta where dragging ~70% of the view height covers the full range.
     */
    fun computeVerticalDelta(dragDeltaY: Float, heightPx: Float): Float {
        if (heightPx <= 0f) return 0f
        return (-dragDeltaY / (heightPx * 0.7f)).coerceIn(-1f, 1f)
    }

    /**
     * Clamps video dimensions into Android PiP's required aspect ratio interval `[0.41841, 2.39]`,
     * preventing [IllegalArgumentException] on ultra-wide or tall vertical videos.
     */
    fun clampPipAspectRatioFloat(videoWidth: Int, videoHeight: Int): Float {
        if (videoWidth <= 0 || videoHeight <= 0) {
            return DEFAULT_PIP_ASPECT_RATIO
        }
        val raw = videoWidth.toFloat() / videoHeight.toFloat()
        return raw.coerceIn(MIN_PIP_ASPECT_RATIO, MAX_PIP_ASPECT_RATIO)
    }

    fun clampPipAspectRatio(videoWidth: Int, videoHeight: Int): Rational {
        val clamped = clampPipAspectRatioFloat(videoWidth, videoHeight)
        return Rational((clamped * 1000f).roundToInt(), 1000)
    }

    /**
     * Resolves a double-tap zone: `-1` = left (rewind), `0` = center (play/pause), `1` = right (forward).
     */
    fun resolveDoubleTapZone(tapX: Float, widthPx: Float): Int {
        if (widthPx <= 0f) return 0
        val ratio = tapX / widthPx
        return when {
            ratio < 0.30f -> -1
            ratio > 0.70f -> 1
            else -> 0
        }
    }

    fun formatSpeedLabel(speed: Float): String {
        val rounded = (speed * 100f).roundToInt() / 100f
        return when {
            abs(rounded - rounded.roundToInt()) < 0.001f -> "${rounded.roundToInt()}.0x"
            abs(rounded * 10f - (rounded * 10f).roundToInt()) < 0.001f -> "${rounded}x"
            else -> "${"%.2f".format(Locale.US, rounded)}x"
        }
    }

    fun formatPlayerTime(positionMs: Long): String {
        val totalSeconds = (positionMs.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
        } else {
            "%02d:%02d".format(Locale.US, minutes, seconds)
        }
    }

    fun formatSignedDeltaTime(deltaMs: Long): String {
        val sign = if (deltaMs >= 0L) "+" else "-"
        return "$sign${formatPlayerTime(abs(deltaMs))}"
    }

    const val BUFFER_TARGET_INITIAL_OR_SEEK_MS = 2_500L
    const val BUFFER_TARGET_REBUFFER_MS = 5_000L
    private const val MIN_TARGET_BUFFER_BYTES = 256L * 1024L
    private const val MAX_TARGET_BUFFER_BYTES = 8L * 1024L * 1024L
    private const val DEFAULT_TARGET_BUFFER_BYTES = 1_500_000L

    /**
     * Estimates how many bytes are needed to satisfy [targetBufferMs] using stream bitrate first,
     * then `fileSizeBytes / durationMs`, and finally a conservative default.
     */
    fun estimateTargetBufferBytes(
        targetBufferMs: Long,
        videoBitrateBps: Int,
        audioBitrateBps: Int,
        fileSizeBytes: Long,
        durationMs: Long,
    ): Long {
        val safeTargetMs = targetBufferMs.coerceAtLeast(1L)
        val totalBps = (if (videoBitrateBps > 0) videoBitrateBps.toLong() else 0L) +
            (if (audioBitrateBps > 0) audioBitrateBps.toLong() else 0L)
        val estimated = when {
            totalBps > 0L -> ((totalBps / 8.0) * (safeTargetMs / 1000.0)).toLong()
            fileSizeBytes > 0L && durationMs > 0L -> (fileSizeBytes.toDouble() * safeTargetMs / durationMs).toLong()
            else -> DEFAULT_TARGET_BUFFER_BYTES
        }
        return estimated.coerceIn(MIN_TARGET_BUFFER_BYTES, MAX_TARGET_BUFFER_BYTES)
    }

    /**
     * Computes monotonic buffering percentage from both ahead-buffered duration and real bytes
     * transferred during the active buffering session (never file total download progress).
     */
    fun computeBufferingPercent(
        bufferedPositionMs: Long,
        positionMs: Long,
        targetBufferMs: Long,
        previousPercent: Int,
        bytesTransferred: Long = 0L,
        targetBufferBytes: Long = 0L,
    ): Int {
        val queuedMs = (bufferedPositionMs - positionMs).coerceAtLeast(0L)
        val safeTarget = targetBufferMs.coerceAtLeast(1L)
        val timeRaw = ((queuedMs * 100L) / safeTarget).toInt().coerceIn(0, 99)
        val byteRaw = if (targetBufferBytes > 0L && bytesTransferred > 0L) {
            ((bytesTransferred * 100L) / targetBufferBytes).toInt().coerceIn(0, 99)
        } else {
            0
        }
        return maxOf(previousPercent.coerceIn(0, 99), timeRaw, byteRaw)
    }
}
