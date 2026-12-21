package com.mgp.app.torrent

import org.junit.Assert.assertFalse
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

        // Another seek within 350ms cooldown -> throttled
        assertFalse(coord.shouldUpdateSequentialRange(key, firstPiece = 250, maxFilePiece = 500, tailStartPiece = 498, nowMs = 3_100L))
        assertTrue(coord.shouldUpdateSequentialRange(key, firstPiece = 250, maxFilePiece = 500, tailStartPiece = 498, nowMs = 3_400L))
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
}
