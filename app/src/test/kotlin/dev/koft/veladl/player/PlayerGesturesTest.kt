package dev.koft.veladl.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGesturesTest {

    @Test
    fun `long press drag adjusts speed across presets and clamps bounds`() {
        val stepPx = 50f
        assertEquals(2.0f, PlayerGestures.computeLongPressDragSpeed(2.0f, 0f, stepPx), 0.001f)
        assertEquals(2.5f, PlayerGestures.computeLongPressDragSpeed(2.0f, 50f, stepPx), 0.001f)
        assertEquals(3.0f, PlayerGestures.computeLongPressDragSpeed(2.0f, 100f, stepPx), 0.001f)
        assertEquals(4.0f, PlayerGestures.computeLongPressDragSpeed(2.0f, 500f, stepPx), 0.001f)

        assertEquals(1.5f, PlayerGestures.computeLongPressDragSpeed(2.0f, -50f, stepPx), 0.001f)
        assertEquals(1.0f, PlayerGestures.computeLongPressDragSpeed(2.0f, -150f, stepPx), 0.001f)
        assertEquals(0.5f, PlayerGestures.computeLongPressDragSpeed(2.0f, -600f, stepPx), 0.001f)
    }

    @Test
    fun `shouldLockLongPressSpeed triggers past downward threshold`() {
        assertFalse(PlayerGestures.shouldLockLongPressSpeed(0f, 90f))
        assertFalse(PlayerGestures.shouldLockLongPressSpeed(-120f, 90f))
        assertFalse(PlayerGestures.shouldLockLongPressSpeed(89.9f, 90f))
        assertTrue(PlayerGestures.shouldLockLongPressSpeed(90f, 90f))
        assertTrue(PlayerGestures.shouldLockLongPressSpeed(140f, 90f))
    }

    @Test
    fun `resolveLongPressAnchorSpeed prefers remembered temporary speed and defaults to 2x`() {
        assertEquals(2.0f, PlayerGestures.resolveLongPressAnchorSpeed(2.0f, null), 0.001f)
        assertEquals(3.0f, PlayerGestures.resolveLongPressAnchorSpeed(2.0f, 3.0f), 0.001f)
        assertEquals(1.5f, PlayerGestures.resolveLongPressAnchorSpeed(2.0f, 1.5f), 0.001f)
        assertEquals(4.0f, PlayerGestures.resolveLongPressAnchorSpeed(2.0f, 9.0f), 0.001f)
        assertEquals(0.5f, PlayerGestures.resolveLongPressAnchorSpeed(2.0f, 0.1f), 0.001f)
    }

    @Test
    fun `computeSeekDeltaMs scales with video duration and clamps safely`() {
        assertEquals(0L, PlayerGestures.computeSeekDeltaMs(200f, 0f, 100_000L))
        assertEquals(0L, PlayerGestures.computeSeekDeltaMs(200f, 1000f, 0L))

        // Short 60s video -> full width window clamped to minimum 30s
        assertEquals(15_000L, PlayerGestures.computeSeekDeltaMs(500f, 1000f, 60_000L))
        assertEquals(-15_000L, PlayerGestures.computeSeekDeltaMs(-500f, 1000f, 60_000L))

        // Long 2h video -> full width window clamped to maximum 180s
        assertEquals(90_000L, PlayerGestures.computeSeekDeltaMs(500f, 1000f, 7_200_000L))
    }

    @Test
    fun `computeVerticalDelta maps drag up positive and clamps unit interval`() {
        assertTrue(PlayerGestures.computeVerticalDelta(-100f, 1000f) > 0f)
        assertTrue(PlayerGestures.computeVerticalDelta(100f, 1000f) < 0f)
        assertEquals(1f, PlayerGestures.computeVerticalDelta(-2000f, 1000f), 0.001f)
        assertEquals(-1f, PlayerGestures.computeVerticalDelta(2000f, 1000f), 0.001f)
    }

    @Test
    fun `clampPipAspectRatio stays strictly inside android pip bounds`() {
        val wide = PlayerGestures.clampPipAspectRatioFloat(4000, 1000)
        assertEquals(2.39f, wide, 0.005f)

        val tall = PlayerGestures.clampPipAspectRatioFloat(1000, 4000)
        assertEquals(0.418f, tall, 0.005f)

        val hd = PlayerGestures.clampPipAspectRatioFloat(1920, 1080)
        assertEquals(16f / 9f, hd, 0.01f)

        val fallback = PlayerGestures.clampPipAspectRatioFloat(0, 0)
        assertEquals(16f / 9f, fallback, 0.001f)
    }

    @Test
    fun `edge guard and double tap zones behave accurately`() {
        assertTrue(PlayerGestures.isInEdgeGuardZone(10f, 1000f, 24f))
        assertTrue(PlayerGestures.isInEdgeGuardZone(980f, 1000f, 24f))
        assertFalse(PlayerGestures.isInEdgeGuardZone(500f, 1000f, 24f))

        assertEquals(-1, PlayerGestures.resolveDoubleTapZone(100f, 1000f))
        assertEquals(0, PlayerGestures.resolveDoubleTapZone(500f, 1000f))
        assertEquals(1, PlayerGestures.resolveDoubleTapZone(900f, 1000f))
    }

    @Test
    fun `formatting helpers output clean readable strings`() {
        assertEquals("00:00", PlayerGestures.formatPlayerTime(0L))
        assertEquals("01:05", PlayerGestures.formatPlayerTime(65_000L))
        assertEquals("1:02:03", PlayerGestures.formatPlayerTime(3_723_000L))
        assertEquals("+00:15", PlayerGestures.formatSignedDeltaTime(15_000L))
        assertEquals("-01:00", PlayerGestures.formatSignedDeltaTime(-60_000L))
        assertEquals("2.0x", PlayerGestures.formatSpeedLabel(2.0f))
        assertEquals("1.5x", PlayerGestures.formatSpeedLabel(1.5f))
        assertEquals("1.25x", PlayerGestures.formatSpeedLabel(1.25f))
    }

    @Test
    fun `computeBufferingPercent tracks ahead buffer monotonically and caps at 99`() {
        val seekTarget = PlayerGestures.BUFFER_TARGET_INITIAL_OR_SEEK_MS
        assertEquals(0, PlayerGestures.computeBufferingPercent(10_000L, 10_000L, seekTarget, 0))
        assertEquals(0, PlayerGestures.computeBufferingPercent(9_000L, 10_000L, seekTarget, 0))
        assertEquals(40, PlayerGestures.computeBufferingPercent(11_000L, 10_000L, seekTarget, 0))
        // Monotonic: never drops back during the same buffering session.
        assertEquals(40, PlayerGestures.computeBufferingPercent(10_500L, 10_000L, seekTarget, 40))
        // Caps at 99% until ExoPlayer exits STATE_BUFFERING.
        assertEquals(99, PlayerGestures.computeBufferingPercent(20_000L, 10_000L, seekTarget, 40))

        // Mid-playback rebuffer uses longer 5s target.
        val rebufferTarget = PlayerGestures.BUFFER_TARGET_REBUFFER_MS
        assertEquals(50, PlayerGestures.computeBufferingPercent(12_500L, 10_000L, rebufferTarget, 0))

        // Byte-level progress advances smoothly even when bufferedPosition has not moved yet.
        assertEquals(
            25,
            PlayerGestures.computeBufferingPercent(
                bufferedPositionMs = 10_000L,
                positionMs = 10_000L,
                targetBufferMs = seekTarget,
                previousPercent = 0,
                bytesTransferred = 500_000L,
                targetBufferBytes = 2_000_000L,
            ),
        )
    }

    @Test
    fun `estimateTargetBufferBytes prefers bitrate, falls back to file ratio, and clamps range`() {
        // 8 Mbps video + 128 kbps audio for 2.5s ≈ 2.54 MB
        val fromBitrate = PlayerGestures.estimateTargetBufferBytes(
            targetBufferMs = 2_500L,
            videoBitrateBps = 8_000_000,
            audioBitrateBps = 128_000,
            fileSizeBytes = 0L,
            durationMs = 0L,
        )
        assertEquals(2_540_000L, fromBitrate)

        // 10 GB over 2 hours (7,200s) for 2.5s ≈ 3.47 MB
        val fromRatio = PlayerGestures.estimateTargetBufferBytes(
            targetBufferMs = 2_500L,
            videoBitrateBps = -1,
            audioBitrateBps = -1,
            fileSizeBytes = 10_000_000_000L,
            durationMs = 7_200_000L,
        )
        assertEquals(3_472_222L, fromRatio)

        // Default fallback and min/max clamping.
        assertEquals(1_500_000L, PlayerGestures.estimateTargetBufferBytes(2_500L, -1, -1, 0L, 0L))
        assertEquals(256L * 1024L, PlayerGestures.estimateTargetBufferBytes(2_500L, 10_000, 0, 0L, 0L))
        assertEquals(8L * 1024L * 1024L, PlayerGestures.estimateTargetBufferBytes(5_000L, 100_000_000, 0, 0L, 0L))
    }
}
