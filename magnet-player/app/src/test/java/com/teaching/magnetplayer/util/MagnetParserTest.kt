package com.teaching.magnetplayer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MagnetParserTest {

    @Test
    fun parsesMagnetHashAndDisplayName() {
        val link = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny"
        assertTrue(MagnetParser.isMagnet(link))
        assertTrue(MagnetParser.isSupportedLink(link))
        assertEquals("DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C", MagnetParser.infoHash(link))
        assertEquals("Big Buck Bunny", MagnetParser.displayName(link))
    }

    @Test
    fun extractsLinkFromNoisyClipboardText() {
        val noisy = "复制这段磁力： magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678&dn=Test 谢谢"
        assertEquals(
            "magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678&dn=Test",
            MagnetParser.extractLink(noisy),
        )
        assertNull(MagnetParser.extractLink("nothing useful here"))
    }

    @Test
    fun decodesThunderUrl() {
        val thunder = "thunder://QUFodHRwczovL2V4YW1wbGUuY29tL21vdmllLm1wNFpa"
        assertTrue(MagnetParser.isThunder(thunder))
        assertEquals("https://example.com/movie.mp4", MagnetParser.decodeThunderUrl(thunder))
    }

    @Test
    fun classifiesMediaExtensions() {
        assertTrue(MagnetParser.isPlayableMedia("video.mkv"))
        assertTrue(MagnetParser.isPlayableMedia("AUDIO.FLAC"))
        assertFalse(MagnetParser.isPlayableMedia("readme.txt"))
        assertEquals(MediaCategory.SUBTITLE, MagnetParser.mediaCategory("sub.ass"))
    }
}
