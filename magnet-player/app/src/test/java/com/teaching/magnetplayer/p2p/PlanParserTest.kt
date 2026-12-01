package com.teaching.magnetplayer.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanParserTest {

    private fun singleFileInfo(name: String, length: Long, pieceLen: Int, pieceCount: Int): String {
        val pieces = "A".repeat(20 * pieceCount)
        return "d6:lengthi" + length + "e4:name" + name.length + ":" + name +
            "12:piece lengthi" + pieceLen + "e6:pieces" + pieces.length + ":" + pieces + "e"
    }

    @Test
    fun parsesSingleFileInfoDict() {
        val plan = PlanParser.fromInfoBytes(singleFileInfo("test", 100L, 16384, 1).toByteArray())
        assertNotNull(plan)
        assertEquals("test", plan!!.name)
        assertEquals(1, plan.files.size)
        assertEquals(100L, plan.files[0].length)
        assertEquals(16384, plan.pieceLength)
        assertEquals(1, plan.pieceCount)
        assertEquals(100, plan.pieceSize(0))
        assertEquals(20, plan.infoHash.size)
    }

    @Test
    fun rejectsInvalidInfo() {
        assertNull(PlanParser.fromInfoBytes("d4:name4:teste".toByteArray()))
        assertNull(PlanParser.fromInfoBytes(ByteArray(0)))
    }

    @Test
    fun computesPieceCoverageForMultiFile() {
        val plan = TorrentPlan(
            infoHash = ByteArray(20),
            name = "show",
            pieceLength = 64,
            pieces = ByteArray(40),
            files = listOf(
                PlanFile(0, "a.mkv", "a.mkv", 100L, 0L),
                PlanFile(1, "b.srt", "b.srt", 20L, 100L),
            ),
            raw = ByteArray(0),
        )
        assertEquals(120L, plan.totalLength)
        assertEquals(2, plan.pieceCount)
        assertEquals(64, plan.pieceSize(0))
        assertEquals(56, plan.pieceSize(1))
        assertTrue(plan.filesCovering(0).isNotEmpty())
    }
}
