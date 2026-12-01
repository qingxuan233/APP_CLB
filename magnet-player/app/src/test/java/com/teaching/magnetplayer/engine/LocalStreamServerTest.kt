package com.teaching.magnetplayer.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class LocalStreamServerTest {

    @Test
    fun servesFullAndPartialRangeRequests() {
        val temp = File.createTempFile("stream_test", ".mp4")
        val payload = ByteArray(1024) { (it % 251).toByte() }
        temp.writeBytes(payload)

        val server = LocalStreamServer { temp }
        try {
            val urlStr = server.streamUrl("demo.mp4")!!
            // Full GET 200
            val fullConn = URL(urlStr).openConnection() as HttpURLConnection
            assertEquals(200, fullConn.responseCode)
            assertEquals("bytes", fullConn.getHeaderField("Accept-Ranges"))
            assertArrayEquals(payload, fullConn.inputStream.readBytes())
            fullConn.disconnect()

            // Range GET 206
            val rangeConn = URL(urlStr).openConnection() as HttpURLConnection
            rangeConn.setRequestProperty("Range", "bytes=100-199")
            assertEquals(206, rangeConn.responseCode)
            assertEquals("bytes 100-199/1024", rangeConn.getHeaderField("Content-Range"))
            assertArrayEquals(payload.copyOfRange(100, 200), rangeConn.inputStream.readBytes())
            rangeConn.disconnect()
        } finally {
            server.stop()
            temp.delete()
        }
    }
}
