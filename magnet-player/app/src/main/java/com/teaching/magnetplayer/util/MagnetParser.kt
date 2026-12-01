package com.teaching.magnetplayer.util

import java.net.URLDecoder
import java.util.Locale

enum class MediaCategory {
    VIDEO,
    AUDIO,
    SUBTITLE,
    OTHER,
}

object MagnetParser {

    private val MAGNET_REGEX = Regex("""magnet:\?[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val THUNDER_REGEX = Regex("""thunder://[A-Za-z0-9+/=_-]+""", RegexOption.IGNORE_CASE)
    private val BTIH_REGEX = Regex("""xt=urn:btih:([A-Za-z0-9]{32,40})""", RegexOption.IGNORE_CASE)
    private val DN_REGEX = Regex("""(?:^|[?&])dn=([^&]+)""", RegexOption.IGNORE_CASE)

    private val VIDEO_EXTS = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "rmvb", "rm",
        "ts", "m2ts", "m4v", "3gp", "mpg", "mpeg", "mpe", "vob", "asf", "divx", "ogv",
    )
    private val AUDIO_EXTS = setOf("mp3", "flac", "aac", "ogg", "wav", "m4a", "opus", "wma")
    private val SUBTITLE_EXTS = setOf("srt", "ass", "ssa", "vtt", "sub")

    fun isMagnet(text: String): Boolean = text.trim().startsWith("magnet:?", ignoreCase = true)

    fun isThunder(text: String): Boolean = text.trim().startsWith("thunder://", ignoreCase = true)

    fun isSupportedLink(text: String): Boolean = isMagnet(text) || isThunder(text)

    /** 从可能包含多余前后缀文字的剪贴板/分享内容中提取第一条可用链接。 */
    fun extractLink(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        MAGNET_REGEX.find(trimmed)?.value?.let { return it }
        THUNDER_REGEX.find(trimmed)?.value?.let { return it }
        return null
    }

    /** 取 xt=urn:btih:<hash> 的 hash（大写规范化，兼容 40 位 Hex 与 32 位 Base32）。 */
    fun infoHash(text: String): String? {
        val trimmed = text.trim()
        if (!isMagnet(trimmed)) return null
        return BTIH_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.uppercase(Locale.US)
    }

    /** 解析 dn= 参数作为显示名。 */
    fun displayName(text: String): String? {
        val trimmed = text.trim()
        if (!isMagnet(trimmed)) return null
        val raw = DN_REGEX.find(trimmed)?.groupValues?.getOrNull(1) ?: return null
        return try {
            URLDecoder.decode(raw, "UTF-8").takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            raw.takeIf { it.isNotBlank() }
        }
    }

    /** 纯 Kotlin 解析迅雷加密链接：Base64 解码并去除首尾 AA / ZZ。 */
    fun decodeThunderUrl(thunderUrl: String): String? {
        if (!isThunder(thunderUrl)) return null
        val payload = thunderUrl.trim().substring("thunder://".length)
        return try {
            val decodedBytes = decodeBase64(payload) ?: return null
            val decoded = String(decodedBytes, Charsets.UTF_8)
            if (decoded.startsWith("AA") && decoded.endsWith("ZZ") && decoded.length >= 4) {
                decoded.substring(2, decoded.length - 2)
            } else {
                decoded
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun mediaCategory(fileName: String): MediaCategory {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            in VIDEO_EXTS -> MediaCategory.VIDEO
            in AUDIO_EXTS -> MediaCategory.AUDIO
            in SUBTITLE_EXTS -> MediaCategory.SUBTITLE
            else -> MediaCategory.OTHER
        }
    }

    fun isPlayableMedia(fileName: String): Boolean {
        val cat = mediaCategory(fileName)
        return cat == MediaCategory.VIDEO || cat == MediaCategory.AUDIO
    }

    /** 不依赖 android.util.Base64，保证纯 JVM 单元测试可直接运行。 */
    private fun decodeBase64(input: String): ByteArray? {
        val clean = input.replace('-', '+').replace('_', '/').filter { !it.isWhitespace() }
        val table = IntArray(128) { -1 }
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        alphabet.forEachIndexed { idx, ch -> table[ch.code] = idx }
        val out = ArrayList<Byte>(clean.length * 3 / 4)
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            val code = ch.code
            if (code >= 128 || table[code] == -1) return null
            buffer = (buffer shl 6) or table[code]
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }
}
