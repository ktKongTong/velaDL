package dev.koft.veladl.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastRemoteGesturesTest {

    @Test
    fun `isVerticallyScrollable ignores zero and pre-measure Int MAX_VALUE sentinel`() {
        assertFalse(CastRemoteGestures.isVerticallyScrollable(-1))
        assertFalse(CastRemoteGestures.isVerticallyScrollable(0))
        assertFalse(CastRemoteGestures.isVerticallyScrollable(Int.MAX_VALUE))
        assertTrue(CastRemoteGestures.isVerticallyScrollable(1))
        assertTrue(CastRemoteGestures.isVerticallyScrollable(240))
        assertTrue(CastRemoteGestures.isVerticallyScrollable(Int.MAX_VALUE - 1))
    }

    @Test
    fun `resolveDragMode picks seek on horizontal drag when duration is known`() {
        assertEquals(
            CastDragGestureMode.SEEK,
            CastRemoteGestures.resolveDragMode(
                dragDeltaX = 80f,
                dragDeltaY = 12f,
                durationMs = 120_000L,
                supportsVolume = true,
                canScrollVertically = false,
            ),
        )
        // Horizontal drag still seeks even when vertical scroll is available.
        assertEquals(
            CastDragGestureMode.SEEK,
            CastRemoteGestures.resolveDragMode(
                dragDeltaX = -60f,
                dragDeltaY = 20f,
                durationMs = 120_000L,
                supportsVolume = true,
                canScrollVertically = true,
            ),
        )
        assertEquals(
            CastDragGestureMode.IGNORED,
            CastRemoteGestures.resolveDragMode(
                dragDeltaX = 80f,
                dragDeltaY = 10f,
                durationMs = 0L,
                supportsVolume = true,
                canScrollVertically = false,
            ),
        )
    }

    @Test
    fun `resolveDragMode picks volume on vertical drag only when supported and not scrollable`() {
        assertEquals(
            CastDragGestureMode.VOLUME,
            CastRemoteGestures.resolveDragMode(
                dragDeltaX = 8f,
                dragDeltaY = -90f,
                durationMs = 0L,
                supportsVolume = true,
                canScrollVertically = false,
            ),
        )
        assertEquals(
            CastDragGestureMode.IGNORED,
            CastRemoteGestures.resolveDragMode(
                dragDeltaX = 8f,
                dragDeltaY = -90f,
                durationMs = 120_000L,
                supportsVolume = false,
                canScrollVertically = false,
            ),
        )
        assertEquals(
            CastDragGestureMode.IGNORED,
            CastRemoteGestures.resolveDragMode(
                dragDeltaX = 8f,
                dragDeltaY = -90f,
                durationMs = 120_000L,
                supportsVolume = true,
                canScrollVertically = true,
            ),
        )
    }

    @Test
    fun `computeSeekTargetAndDelta clamps safely within media bounds`() {
        assertNull(CastRemoteGestures.computeSeekTargetAndDelta(10_000L, 100f, 0f, 120_000L))
        assertNull(CastRemoteGestures.computeSeekTargetAndDelta(10_000L, 100f, 1000f, 0L))

        // 120s video -> full width window = 30s (min clamp).
        val forward = CastRemoteGestures.computeSeekTargetAndDelta(
            startPositionMs = 20_000L,
            dragDeltaX = 500f,
            widthPx = 1000f,
            durationMs = 120_000L,
        )
        assertEquals(35_000L to 15_000L, forward)

        // Clamps to 0 when rewinding past the start.
        val rewindClamped = CastRemoteGestures.computeSeekTargetAndDelta(
            startPositionMs = 5_000L,
            dragDeltaX = -500f,
            widthPx = 1000f,
            durationMs = 120_000L,
        )
        assertEquals(0L to -5_000L, rewindClamped)

        // Clamps to duration when seeking past the end.
        val endClamped = CastRemoteGestures.computeSeekTargetAndDelta(
            startPositionMs = 115_000L,
            dragDeltaX = 500f,
            widthPx = 1000f,
            durationMs = 120_000L,
        )
        assertEquals(120_000L to 5_000L, endClamped)
    }

    @Test
    fun `computeVolumePercent maps upward drag positive and clamps 0 to 100`() {
        assertEquals(50, CastRemoteGestures.computeVolumePercent(50, 0f, 1000f))
        assertEquals(100, CastRemoteGestures.computeVolumePercent(50, -1000f, 1000f))
        assertEquals(0, CastRemoteGestures.computeVolumePercent(50, 1000f, 1000f))
        // Dragging up by 35% of height moves by +50% (since full range is 70% of height).
        assertEquals(70, CastRemoteGestures.computeVolumePercent(20, -350f, 1000f))
    }

    @Test
    fun `buildGestureHint reflects available cast capabilities and scrollability`() {
        assertEquals(
            "左右滑动调进度 · 上下滑动调音量 · 双击快进/快退",
            CastRemoteGestures.buildGestureHint(durationMs = 60_000L, supportsVolume = true),
        )
        assertEquals(
            "左右滑动调进度 · 双击快进/快退",
            CastRemoteGestures.buildGestureHint(durationMs = 60_000L, supportsVolume = false),
        )
        assertEquals(
            "左右滑动调进度 · 双击快进/快退",
            CastRemoteGestures.buildGestureHint(
                durationMs = 60_000L,
                supportsVolume = true,
                canScrollVertically = true,
            ),
        )
        assertEquals(
            "上下滑动调音量 · 双击快进/快退",
            CastRemoteGestures.buildGestureHint(durationMs = 0L, supportsVolume = true),
        )
        assertEquals(
            "双击左/中/右侧可快退、播停或快进",
            CastRemoteGestures.buildGestureHint(
                durationMs = 0L,
                supportsVolume = true,
                canScrollVertically = true,
            ),
        )
        assertEquals(
            "双击左/中/右侧可快退、播停或快进",
            CastRemoteGestures.buildGestureHint(durationMs = 0L, supportsVolume = false),
        )
    }
}
