package com.teaching.magnetplayer.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {

    @Test
    fun formatsBytesAndSpeed() {
        assertEquals("0 B", Format.size(0))
        assertEquals("512 B", Format.size(512))
        assertEquals("1.0 KB", Format.size(1024))
        assertEquals("1.5 MB/s", Format.speed(1_572_864L))
    }

    @Test
    fun calculatesEtaAndDuration() {
        assertEquals("--", Format.eta(1000L, 0L))
        assertEquals("45s", Format.eta(45_000L, 1_000L))
        assertEquals("02:00", Format.eta(120_000L, 1_000L))
        assertEquals("05:30", Format.duration(330_000L))
        assertEquals("1:01:01", Format.duration(3_661_000L))
    }
}
