package com.teaching.magnetplayer.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class RangeStreamServerTest {

    private fun payload(): ByteArray = ByteArray(4096) { ('a'.code + it % 26).toByte() }

    private fun source(bytes: ByteArray) = object : RangeStreamServer.StreamSource {
        override val length: Long = bytes.size.toLong()
        override fun read(offset: Long, length: Int): ByteArray? {
            val from = offset.toInt()
            if (from >= bytes.size) return null
            val to = minOf(bytes.size, from + length)
            return bytes.copyOfRange(from, to)
        }
        override fun seek(offset: Long) = Unit
    }

    @Test
    fun servesPartialContentWithRange() {
        val bytes = payload()
        val server = RangeStreamServer { _, _ -> source(bytes) }
        try {
            val url = server.streamUrl(1L, 0)
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.setRequestProperty("Range", "bytes=100-199")
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            assertEquals(206, conn.responseCode)
            assertEquals("bytes 100-199/${bytes.size}", conn.getHeaderField("Content-Range"))
            val body = conn.inputStream.readBytes()
            assertEquals(100, body.size)
            assertTrue(body.contentEquals(bytes.copyOfRange(100, 200)))
        } finally {
            server.stop()
        }
    }

    @Test
    fun servesFullContentWithoutRange() {
        val bytes = payload()
        val server = RangeStreamServer { _, _ -> source(bytes) }
        try {
            val conn = URL(server.streamUrl(2L, 0)).openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            assertEquals(200, conn.responseCode)
            assertEquals("bytes", conn.getHeaderField("Accept-Ranges"))
            assertEquals(bytes.size, conn.inputStream.readBytes().size)
        } finally {
            server.stop()
        }
    }
}
