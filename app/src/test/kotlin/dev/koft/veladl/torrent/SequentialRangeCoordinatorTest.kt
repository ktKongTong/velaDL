package dev.koft.veladl.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SequentialRangeCoordinatorTest {

    @Test
    fun sequentialPlaybackWithinWindowDoesNotResetRange() {
        val coord = SequentialRangeCoordinator(
            seqWindowAdvancePieces = 4,
            seqThrottleMs = 350L,
            prefetchThrottleMs = 400L,
        )
        val key = "hash1:0"

        assertTrue(coord.shouldUpdateSequentialRange(key, firstPiece = 0, maxFilePiece = 500, tailStartPiece = 498, nowMs = 1_000L))
        // Sequential advance inside window 0..4 should NOT reset sequential range
        assertFalse(coord.shouldUpdateSequentialRange(key, firstPiece = 1, maxFilePiece = 500, tailStartPiece = 498, nowMs = 2_000L))
        assertFalse(coord.shouldUpdateSequentialRange(key, firstPiece = 4, maxFilePiece = 500, tailStartPiece = 498, nowMs = 2_500L))

        // Seek beyond window after cooldown -> updates sequential range
        assertTrue(coord.shouldUpdateSequentialRange(key, firstPiece = 120, maxFilePiece = 500, tailStartPiece = 498, nowMs = 3_000L))

        // Small incremental advance right past window (<= jump threshold) within 350ms cooldown -> throttled
        assertFalse(coord.shouldUpdateSequentialRange(key, firstPiece = 125, maxFilePiece = 500, tailStartPiece = 498, nowMs = 3_100L))
        assertTrue(coord.shouldUpdateSequentialRange(key, firstPiece = 125, maxFilePiece = 500, tailStartPiece = 498, nowMs = 3_400L))
    }

    @Test
    fun concurrentTailProbeDoesNotOverwriteHeadSequentialCursor() {
        val coord = SequentialRangeCoordinator()
        val key = "hash2:0"

        coord.recordBoost(key, headStartPiece = 0, nowMs = 1_000L)

        // Tail probe at piece 998..1000 must NOT overwrite head sequential cursor even after cooldown
        assertFalse(coord.shouldUpdateSequentialRange(key, firstPiece = 998, maxFilePiece = 1000, tailStartPiece = 998, nowMs = 5_000L))
        assertFalse(coord.shouldPrefetch(key, nextPiece = 999, tailStartPiece = 998, maxFilePiece = 1000, nowMs = 5_000L))
    }

    @Test
    fun seekJumpBypassesThrottleAndSupportsBackwardAndTailSeeks() {
        val coord = SequentialRangeCoordinator(
            seqWindowAdvancePieces = 4,
            seqThrottleMs = 350L,
            prefetchThrottleMs = 400L,
            seekJumpThresholdPieces = 8,
        )
        val key = "hash3:0"

        val init = coord.evaluateRangeUpdate(key, firstPiece = 10, maxFilePiece = 1000, tailStartPiece = 995, nowMs = 1_000L)
        assertTrue(init.updateSequential)
        assertFalse(init.isSeekJump)

        // Rapid forward jump (even within 50ms) triggers immediate seek jump
        val fwdJump = coord.evaluateRangeUpdate(key, firstPiece = 500, maxFilePiece = 1000, tailStartPiece = 995, nowMs = 1_050L)
        assertTrue(fwdJump.updateSequential)
        assertTrue(fwdJump.isSeekJump)

        // Immediate backward jump triggers seek jump without throttle delay
        val backJump = coord.evaluateRangeUpdate(key, firstPiece = 120, maxFilePiece = 1000, tailStartPiece = 995, nowMs = 1_100L)
        assertTrue(backJump.updateSequential)
        assertTrue(backJump.isSeekJump)

        // Large main stream seek into tail range updates cursor when allowTailSeek = true
        val tailSeek = coord.evaluateRangeUpdate(
            key,
            firstPiece = 996,
            maxFilePiece = 1000,
            tailStartPiece = 995,
            nowMs = 1_200L,
            allowTailSeek = true,
        )
        assertTrue(tailSeek.updateSequential)
        assertTrue(tailSeek.isSeekJump)
    }

    @Test
    fun urgentWindowTracksAndReturnsPreviousRangeOnUpdate() {
        val coord = SequentialRangeCoordinator()
        val key = "hash:0"

        assertNull(coord.getAndUpdateUrgentWindow(key, 10, 12))
        assertEquals(10..12, coord.getAndUpdateUrgentWindow(key, 500, 502))
        assertEquals(500..502, coord.getAndUpdateUrgentWindow(key, 800, 803))
    }

    @Test
    fun backgroundPriorityCapsPreserveActiveDownloadsWithoutStarvingOrOverAllocation() {
        assertEquals(48, TorrentEngineManager.computeBackgroundConnectionCap(500, backgroundCount = 1))
        assertEquals(48, TorrentEngineManager.computeBackgroundConnectionCap(500, backgroundCount = 6))
        assertEquals(12, TorrentEngineManager.computeBackgroundConnectionCap(60, backgroundCount = 5))

        assertEquals(128 * 1024, TorrentEngineManager.computeBackgroundBurstLimitBytes(0))
        assertEquals(128 * 1024, TorrentEngineManager.computeBackgroundBurstLimitBytes(2000))
        assertEquals(100 * 1024, TorrentEngineManager.computeBackgroundBurstLimitBytes(500))
        assertEquals(32 * 1024, TorrentEngineManager.computeBackgroundBurstLimitBytes(100))
    }
}
