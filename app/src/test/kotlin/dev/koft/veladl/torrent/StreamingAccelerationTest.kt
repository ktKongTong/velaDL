package dev.koft.veladl.torrent

import dev.koft.veladl.engine.WebSeedHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingAccelerationTest {

    @Test
    fun subpieceBlockTracker_mapsOffsetsAcrossPieceBoundariesAndUnlocksSubpieceRange() {
        // 64 KB pieces -> 4 blocks (16 KB each) per piece
        val ranges = SubpieceBlockTracker.mapOffsetsToPieceBlocks(
            startPiece = 2,
            startInPiece = 20_000, // block 1 (16384..32767)
            endPiece = 3,
            endInPieceInclusive = 17_000, // piece 3 block 1
            pieceSizeFn = { 65_536 },
        )
        assertEquals(
            listOf(
                PieceBlockRange(piece = 2, firstBlock = 1, lastBlock = 3),
                PieceBlockRange(piece = 3, firstBlock = 0, lastBlock = 1),
            ),
            ranges,
        )

        val tracker = SubpieceBlockTracker()
        val hash = "abcdef0123456789abcdef0123456789abcdef01"
        // Piece 2 has blocks 1, 2, 3 finished (block 0 missing -> whole piece not complete!)
        tracker.markBlockFinished(hash, pieceIndex = 2, blockIndex = 1)
        tracker.markBlockFinished(hash, pieceIndex = 2, blockIndex = 2)
        tracker.markBlockFinished(hash, pieceIndex = 2, blockIndex = 3)
        // Piece 3 is already a verified complete piece (via pieceHaveFn)
        assertTrue(tracker.isRangeReady(hash, ranges) { piece -> piece == 3 })

        // Clearing piece 2 on hash failure invalidates readiness immediately
        tracker.clearPiece(hash, pieceIndex = 2)
        assertFalse(tracker.isRangeReady(hash, ranges) { piece -> piece == 3 })
    }

    @Test
    fun webSeedHelper_extractsMagnetWebSeedsAndResolvesDirectMirrorUrls() {
        val magnet =
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567" +
                "&dn=Movie&ws=https%3A%2F%2Fcdn.example.com%2Ffiles%2F&as=http%3A%2F%2Fmirror.local%2Fmovie.mp4"

        assertEquals(
            listOf("https://cdn.example.com/files/", "http://mirror.local/movie.mp4"),
            WebSeedHelper.extractWebSeedsFromMagnet(magnet),
        )

        val seeds = WebSeedHelper.buildCandidateWebSeeds(
            magnetUri = magnet,
            taskCloudMirrorUrl = "https://nas.local/custom.mp4",
            globalCloudBaseUrl = "https://alist.local/d/bt",
            webSeedEnabled = true,
        )
        assertEquals(
            listOf(
                "https://nas.local/custom.mp4",
                "https://cdn.example.com/files/",
                "http://mirror.local/movie.mp4",
                "https://alist.local/d/bt/",
            ),
            seeds,
        )

        // When explicit per-task directory mirror is bound, relative file path is encoded cleanly
        val directFromDir = WebSeedHelper.resolveDirectMirrorUrls(
            magnetUri = magnet,
            taskCloudMirrorUrl = "https://nas.local/share/",
            globalCloudBaseUrl = "",
            webSeedEnabled = false,
            filePath = "Season 1/ep 01.mkv",
        )
        assertEquals(
            listOf("https://nas.local/share/Season%201/ep%2001.mkv"),
            directFromDir,
        )
    }
}
