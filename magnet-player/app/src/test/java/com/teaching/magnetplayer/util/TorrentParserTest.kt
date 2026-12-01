package com.teaching.magnetplayer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentParserTest {

    /** 用户反馈无法识别的真实磁力链接（40 位 Hex）。 */
    private val realMagnet = "magnet:?xt=urn:btih:7306cee4e4145438a5523fbdea309b241ad1a3df"

    @Test
    fun parsesReportedMagnetLink() {
        assertTrue(TorrentParser.isMagnet(realMagnet))
        val info = TorrentParser.parseMagnet(realMagnet)
        assertNotNull(info)
        assertEquals("7306CEE4E4145438A5523FBDEA309B241AD1A3DF", info!!.infoHash)
        assertNull(info.displayName)
        assertEquals("7306CEE4E4145438A5523FBDEA309B241AD1A3DF", TorrentParser.infoHash(realMagnet))
    }

    @Test
    fun parsesMagnetWithDisplayNameAndTrackers() {
        val link = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c" +
            "&dn=Big%20Buck%20Bunny&tr=udp%3A%2F%2Ftracker.example.com%3A6969"
        val info = TorrentParser.parseMagnet(link)!!
        assertEquals("DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C", info.infoHash)
        assertEquals("Big Buck Bunny", info.displayName)
        assertTrue(info.trackers.isNotEmpty())
    }

    @Test
    fun convertsBase32InfoHashToHex() {
        val link = "magnet:?xt=urn:btih:ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val hash = TorrentParser.infoHash(link)
        assertNotNull(hash)
        assertEquals(40, hash!!.length)
    }

    @Test
    fun rejectsInvalidMagnet() {
        assertNull(TorrentParser.parseMagnet("magnet:?dn=no-hash")?.infoHash)
        assertNotNull(TorrentParser.extractLink(realMagnet))
        assertNull(TorrentParser.extractLink("普通文本没有链接"))
        assertFalse(TorrentParser.isSupportedLink("http://example.com"))
    }

    @Test
    fun parsesBencodedTorrentStructure() {
        val torrent = "d8:announce23:http://tr.example.com/a4:infod" +
            "5:filesld6:lengthi100e4:pathl5:a.mkveee" +
            "4:name6:MyShow" +
            "ee"
        val meta = TorrentParser.parseTorrentBytes(torrent.toByteArray())
        assertNotNull(meta)
        assertEquals("MyShow", meta!!.name)
        assertEquals(1, meta.files.size)
        assertEquals("a.mkv", meta.files[0].name)
        assertEquals(100L, meta.files[0].size)
        assertFalse(meta.multiFile.not())
        // infoHash 必须只覆盖 info 字典字节（不含根字典收尾 'e'）
        assertEquals("3AF49649C0E43ACE9680040637716A3ECD79A32F", meta.infoHashHex)
    }

    @Test
    fun classifiesMediaExtensions() {
        assertTrue(TorrentParser.isPlayableMedia("video.mkv"))
        assertTrue(TorrentParser.isPlayableMedia("AUDIO.FLAC"))
        assertFalse(TorrentParser.isPlayableMedia("readme.txt"))
        assertEquals(MediaCategory.SUBTITLE, TorrentParser.mediaCategory("sub.ass"))
        assertEquals(MediaCategory.VIDEO, TorrentParser.mediaCategory("show.S01E01.MP4"))
    }
}
