package com.teaching.magnetplayer.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {

    fun size(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var idx = 0
        while (value >= 1024 && idx < units.lastIndex) {
            value /= 1024
            idx++
        }
        return String.format(Locale.US, if (idx == 0) "%.0f %s" else "%.1f %s", value, units[idx])
    }

    fun speed(bytesPerSec: Long): String = if (bytesPerSec <= 0) "0 B/s" else size(bytesPerSec) + "/s"

    fun percent(done: Long, total: Long): Int =
        if (total <= 0) 0 else ((done * 100L) / total).toInt().coerceIn(0, 100)

    fun eta(remainingBytes: Long, bytesPerSec: Long): String {
        if (remainingBytes <= 0 || bytesPerSec <= 0) return "--"
        val secs = remainingBytes / bytesPerSec
        return when {
            secs < 60 -> "${secs}s"
            secs < 3600 -> String.format(Locale.US, "%02d:%02d", secs / 60, secs % 60)
            secs < 86400 -> String.format(Locale.US, "%dh %02dm", secs / 3600, (secs % 3600) / 60)
            else -> ">1d"
        }
    }

    fun duration(ms: Long): String {
        if (ms <= 0) return "00:00"
        val totalSecs = ms / 1000
        val h = totalSecs / 3600
        val m = (totalSecs % 3600) / 60
        val s = totalSecs % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun relativeTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diff = (nowMs - epochMs).coerceAtLeast(0L)
        return when {
            diff < 60_000 -> "刚刚"
            diff < 3_600_000 -> "${diff / 60_000} 分钟前"
            diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
            else -> SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(epochMs))
        }
    }
}
