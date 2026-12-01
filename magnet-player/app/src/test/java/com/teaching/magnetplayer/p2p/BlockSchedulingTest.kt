package com.teaching.magnetplayer.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class BlockSchedulingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sha1(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(b)

    private fun planFor(payload: ByteArray, pieceLen: Int): TorrentPlan {
        val pieceCount = (payload.size + pieceLen - 1) / pieceLen
        val pieces = ByteArray(pieceCount * 20)
        for (i in 0 until pieceCount) {
            val from = i * pieceLen
            val to = minOf(payload.size, from + pieceLen)
            val h = sha1(payload.copyOfRange(from, to))
            System.arraycopy(h, 0, pieces, i * 20, 20)
        }
        return TorrentPlan(
            infoHash = ByteArray(20),
            name = "movie.bin",
            pieceLength = pieceLen,
            pieces = pieces,
            files = listOf(PlanFile(0, "movie.bin", "movie.bin", payload.size.toLong(), 0L)),
            raw = ByteArray(0),
        )
    }

    @Test
    fun splitsPieceIntoEqualBlocks() {
        val payload = ByteArray(65536) { it.toByte() }
        val plan = planFor(payload, 65536)
        val downloader = PieceDownloader(plan, tmp.newFolder("d"), setOf(0), peers = { emptyList() })
        try {
            val blocks = downloader.splitBlocks(65536)
            assertEquals(4, blocks.size)
            assertEquals(listOf(0, 16384, 32768, 49152), blocks)
            assertTrue(downloader.splitBlocks(1000).size == 1)
            assertTrue(downloader.splitBlocks(0).isEmpty())
        } finally {
            downloader.stop()
        }
    }

    @Test
    fun assemblesBlocksOnlyWhenAllPresent() {
        val payload = ByteArray(65536) { it.toByte() }
        val plan = planFor(payload, 65536)
        val downloader = PieceDownloader(plan, tmp.newFolder("d2"), setOf(0), peers = { emptyList() })
        try {
            val blocks = downloader.splitBlocks(65536)
            val map = blocks.associateWith { off -> payload.copyOfRange(off, minOf(payload.size, off + 16384)) }
            val assembled = downloader.assembleBlocks(65536, map)
            assertTrue(assembled != null && assembled.contentEquals(payload))
            val partial = map - 49152
            assertNull(downloader.assembleBlocks(65536, partial))
        } finally {
            downloader.stop()
        }
    }
}
