package com.teaching.magnetplayer.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

class ResumeVerifyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sha1(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(b)

    /** 构造带真实 piece 哈希（原始 20 字节）的 info 字典。 */
    private fun infoWithRealHashes(pieceLen: Int, payload: ByteArray, name: String): ByteArray {
        val pieceCount = (payload.size + pieceLen - 1) / pieceLen
        val bos = ByteArrayOutputStream()
        bos.write("d6:lengthi".toByteArray())
        bos.write(payload.size.toString().toByteArray())
        bos.write("e4:name".toByteArray())
        bos.write(name.length.toString().toByteArray())
        bos.write(":".toByteArray())
        bos.write(name.toByteArray())
        bos.write("12:piece lengthi".toByteArray())
        bos.write(pieceLen.toString().toByteArray())
        bos.write("e6:pieces".toByteArray())
        bos.write((pieceCount * 20).toString().toByteArray())
        bos.write(":".toByteArray())
        for (i in 0 until pieceCount) {
            val from = i * pieceLen
            val to = minOf(payload.size, from + pieceLen)
            bos.write(sha1(payload.copyOfRange(from, to)))
        }
        bos.write("e".toByteArray())
        return bos.toByteArray()
    }

    @Test
    fun buildsAndReadsBackTorrentWithTrackers() {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val info = infoWithRealHashes(4, payload, "movie.bin")
        val trackers = listOf("http://tr.example.com/announce", "udp://tr2.example.com:1337")
        val torrent = PlanParser.buildTorrent(info, trackers)
        val file = File(tmp.newFolder("torrent"), "meta.torrent")
        file.writeBytes(torrent)

        val plan = PlanParser.fromFile(file)
        assertTrue(plan != null)
        assertEquals(8, plan!!.totalLength.toInt())
        assertEquals(2, plan.pieceCount)
        assertEquals(trackers, PlanParser.trackersFrom(file))
    }

    @Test
    fun marksCompletePiecesAsVerifiedFromDisk() {
        val saveDir = tmp.newFolder("data")
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        File(saveDir, "movie.bin").writeBytes(payload)

        val plan = PlanParser.fromInfoBytes(infoWithRealHashes(4, payload, "movie.bin"))!!
        assertEquals(8, plan.totalLength.toInt())
        assertEquals(2, plan.pieceCount)

        val downloader = PieceDownloader(plan, saveDir, setOf(0, 1), peers = { emptyList() })
        try {
            downloader.verifyFromDisk()
            assertTrue(downloader.isPieceVerified(0))
            assertTrue(downloader.isPieceVerified(1))
            assertEquals(8L, downloader.downloadedBytes)
            assertTrue(downloader.finished)
        } finally {
            downloader.stop()
        }
    }

    @Test
    fun detectsCorruptedPieceOnDisk() {
        val saveDir = tmp.newFolder("bad")
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val corrupted = payload.copyOf().also { it[2] = 99.toByte() }
        File(saveDir, "movie.bin").writeBytes(corrupted)

        val plan = PlanParser.fromInfoBytes(infoWithRealHashes(4, payload, "movie.bin"))!!
        val downloader = PieceDownloader(plan, saveDir, setOf(0, 1), peers = { emptyList() })
        try {
            downloader.verifyFromDisk()
            assertFalse(downloader.isPieceVerified(0))
            assertTrue(downloader.isPieceVerified(1))
        } finally {
            downloader.stop()
        }
    }
}
