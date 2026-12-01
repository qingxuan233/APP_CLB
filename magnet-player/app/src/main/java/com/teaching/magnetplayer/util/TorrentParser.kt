package com.teaching.magnetplayer.util

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

/**
 * 纯 Kotlin 实现（无第三方依赖）：
 * 1. Magnet 链接解析（xt / dn / tr / ws，兼容 40 位 Hex 与 32 位 Base32 infohash）；
 * 2. Bencode 解析与 .torrent 元数据解析（多文件 / 单文件 / 子路径）。
 *
 * 目标：即使迅雷内核不可用或未联网，App 自身也能识别磁力链接与种子文件结构，
 * 从而支持“先识别种子 → 选择文件 → 再下载/边下边播”。
 */
enum class MediaCategory {
    VIDEO, AUDIO, SUBTITLE, IMAGE, ARCHIVE, DOCUMENT, OTHER
}

/** bencode 解析出的种子文件条目（不含引擎侧的任务状态）。 */
data class ParsedTorrentFile(
    val index: Int,
    val path: String,
    val name: String,
    val size: Long,
)

data class TorrentMetaInfo(
    val infoHashHex: String,
    val name: String,
    val totalSize: Long,
    val multiFile: Boolean,
    val files: List<ParsedTorrentFile>,
    val trackers: List<String> = emptyList(),
    val isPrivate: Boolean = false,
    val creationDate: Long? = null,
    val comment: String? = null,
)

data class MagnetLinkInfo(
    val original: String,
    val infoHash: String?,
    val displayName: String?,
    val trackers: List<String>,
    val webSeeds: List<String>,
)

object TorrentParser {

    private val MAGNET_REGEX = Regex("""magnet:\?[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val THUNDER_REGEX = Regex("""thunder://[A-Za-z0-9+/=_-]+""", RegexOption.IGNORE_CASE)
    private val BTIH_ANY_REGEX = Regex("""(?:xt=urn:btih:|btih:)([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)

    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    // ============================ Magnet ============================

    fun isMagnet(text: String): Boolean = text.trim().startsWith("magnet:?", ignoreCase = true)

    fun isThunder(text: String): Boolean = text.trim().startsWith("thunder://", ignoreCase = true)

    fun isSupportedLink(text: String): Boolean = isMagnet(text) || isThunder(text)

    fun extractLink(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return MAGNET_REGEX.find(raw)?.value ?: THUNDER_REGEX.find(raw)?.value
    }

    fun parseMagnet(input: String): MagnetLinkInfo? {
        val trimmed = input.trim()
        if (!isMagnet(trimmed)) return null
        val query = trimmed.substringAfter("magnet:?", "")
        val params = (if (query.startsWith("?")) query.substring(1) else query)
            .split('&')
            .mapNotNull { p ->
                val k = p.substringBefore('=', "").trim().lowercase(Locale.US)
                val v = p.substringAfter('=', "").trim()
                if (k.isBlank()) null else k to v
            }

        val hashRaw = params.firstOrNull { it.first == "xt" && it.second.startsWith("urn:btih:", ignoreCase = true) }
            ?.second?.substringAfter("urn:btih:", "")?.takeIf { it.isNotBlank() }
            ?: BTIH_ANY_REGEX.find(trimmed)?.groupValues?.getOrNull(1)

        val displayName = params.firstOrNull { it.first == "dn" }?.second
            ?.let { raw -> runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) }
            ?.takeIf { it.isNotBlank() }

        val trackers = params.filter { it.first == "tr" }.mapNotNull { p ->
            runCatching { URLDecoder.decode(p.second, "UTF-8") }.getOrDefault(p.second)
        }.mapNotNull { runCatching { URI(it).toString() }.getOrNull() }.distinct()

        val webSeeds = params.filter { it.first == "ws" }.mapNotNull { p ->
            runCatching { URLDecoder.decode(p.second, "UTF-8") }.getOrDefault(p.second)
        }.distinct()

        return MagnetLinkInfo(
            original = trimmed,
            infoHash = hashRaw?.let { normalizeInfoHash(it) },
            displayName = displayName,
            trackers = trackers,
            webSeeds = webSeeds,
        )
    }

    /** 40 位 Hex 直接大写；32 位 Base32 转 40 位 Hex。 */
    fun normalizeInfoHash(raw: String): String? {
        val v = raw.trim()
        return when (v.length) {
            40 -> if (v.all { it in "0123456789abcdefABCDEF" }) v.uppercase(Locale.US) else null
            32 -> base32ToHex(v.uppercase(Locale.US))
            else -> null
        }
    }

    private fun base32ToHex(encoded: String): String? {
        var buffer = 0
        var bits = 0
        val out = StringBuilder(40)
        for (ch in encoded) {
            val idx = BASE32_ALPHABET.indexOf(ch)
            if (idx < 0) return null
            buffer = (buffer shl 5) or idx
            bits += 5
            while (bits >= 4) {
                bits -= 4
                out.append(((buffer shr bits) and 0x0F).toString(16))
            }
        }
        return if (out.length >= 40) out.substring(0, 40).uppercase(Locale.US) else null
    }

    fun infoHash(text: String): String? = parseMagnet(text)?.infoHash

    fun displayName(text: String): String? = parseMagnet(text)?.displayName

    fun decodeThunderUrl(thunderUrl: String): String? {
        if (!isThunder(thunderUrl)) return null
        val payload = thunderUrl.trim().substring("thunder://".length)
        return try {
            val bytes = decodeBase64(payload) ?: return null
            val text = String(bytes, Charsets.UTF_8)
            if (text.startsWith("AA") && text.endsWith("ZZ") && text.length >= 4) {
                text.substring(2, text.length - 2)
            } else text
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeBase64(input: String): ByteArray? {
        val clean = input.replace('-', '+').replace('_', '/').filter { !it.isWhitespace() }
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val table = IntArray(128) { -1 }
        alphabet.forEachIndexed { i, c -> table[c.code] = i }
        val out = ArrayList<Byte>(clean.length * 3 / 4)
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            if (ch.code >= 128 || table[ch.code] == -1) return null
            buffer = (buffer shl 6) or table[ch.code]
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    // ============================ 媒体分类 ============================

    private val VIDEO_EXTS = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "rmvb", "rm", "ts", "m2ts",
        "m4v", "3gp", "mpg", "mpeg", "mpe", "vob", "asf", "divx", "ogv", "mts", "f4v",
    )
    private val AUDIO_EXTS = setOf("mp3", "flac", "aac", "ogg", "wav", "m4a", "opus", "wma", "ape")
    private val SUBTITLE_EXTS = setOf("srt", "ass", "ssa", "vtt", "sub")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
    private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz")
    private val DOC_EXTS = setOf("txt", "nfo", "pdf", "doc", "docx", "epub")

    private val SAMPLE_HINTS = listOf("sample", "样例", "trailer", "预告")

    fun extensionOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase(Locale.US)

    fun mediaCategory(fileName: String): MediaCategory = when (extensionOf(fileName)) {
        in VIDEO_EXTS -> MediaCategory.VIDEO
        in AUDIO_EXTS -> MediaCategory.AUDIO
        in SUBTITLE_EXTS -> MediaCategory.SUBTITLE
        in IMAGE_EXTS -> MediaCategory.IMAGE
        in ARCHIVE_EXTS -> MediaCategory.ARCHIVE
        in DOC_EXTS -> MediaCategory.DOCUMENT
        else -> MediaCategory.OTHER
    }

    fun isPlayableMedia(fileName: String): Boolean {
        val cat = mediaCategory(fileName)
        return cat == MediaCategory.VIDEO || cat == MediaCategory.AUDIO
    }

    /** 默认主播放文件：优先最大的非 sample 视频。 */
    fun pickPrimaryPlayable(files: List<ParsedTorrentFile>): ParsedTorrentFile? {
        val videos = files.filter { mediaCategory(it.name) == MediaCategory.VIDEO }
        val nonSample = videos.filterNot { f -> SAMPLE_HINTS.any { f.name.contains(it, ignoreCase = true) } }
        return (nonSample.maxByOrNull { it.size } ?: videos.maxByOrNull { it.size })
    }

    // ============================ Torrent / Bencode ============================

    fun parseTorrentBytes(bytes: ByteArray): TorrentMetaInfo? {
        val root = Bencode.decode(bytes) as? Map<*, *> ?: return null
        val info = root["info"] as? Map<*, *> ?: return null

        val infoRange = findInfoValueRange(bytes)
        val infoBytes = if (infoRange != null) bytes.copyOfRange(infoRange.first, infoRange.last + 1) else ByteArray(0)
        val infoHashHex = sha1Hex(infoBytes)

        val name = info["name.utf-8"].asString() ?: info["name"].asString() ?: "torrent"
        val isPrivate = (info["private"] as? Number)?.toInt() == 1

        val trackers = buildList {
            root["announce"].asString()?.let { add(it) }
            (root["announce-list"] as? List<*>)?.forEach { tier ->
                (tier as? List<*>)?.forEach { tr -> tr.asString()?.let { add(it) } }
            }
        }.filter { it.isNotBlank() }.distinct()

        val filesRaw = info["files"] as? List<*>
        val files: List<ParsedTorrentFile> = if (filesRaw != null) {
            filesRaw.mapIndexedNotNull { idx, item ->
                val f = item as? Map<*, *> ?: return@mapIndexedNotNull null
                val size = (f["length"] as? Number)?.toLong() ?: 0L
                val pathParts = (f["path.utf-8"] as? List<*>) ?: (f["path"] as? List<*>)
                val parts = pathParts?.mapNotNull { it.asString() } ?: emptyList()
                if (parts.isEmpty()) return@mapIndexedNotNull null
                ParsedTorrentFile(
                    index = idx,
                    path = parts.joinToString("/"),
                    name = parts.last(),
                    size = size,
                )
            }
        } else {
            val size = (info["length"] as? Number)?.toLong() ?: 0L
            listOf(ParsedTorrentFile(0, name, name, size))
        }

        return TorrentMetaInfo(
            infoHashHex = infoHashHex,
            name = name,
            totalSize = files.sumOf { it.size },
            multiFile = filesRaw != null,
            files = files,
            trackers = trackers,
            isPrivate = isPrivate,
            creationDate = (root["creation date"] as? Number)?.toLong(),
            comment = root["comment"].asString(),
        )
    }

    fun parseTorrentFile(path: String): TorrentMetaInfo? =
        runCatching { parseTorrentBytes(java.io.File(path).readBytes()) }.getOrNull()

    private fun Any?.asString(): String? = when (this) {
        is ByteArray -> String(this, Charsets.UTF_8)
        is String -> this
        else -> null
    }

    private fun sha1Hex(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
        return digest.joinToString("") { String.format(Locale.US, "%02X", it) }
    }

    /**
     * 定位 info 字典的精确字节区间（含首尾），用于计算 BT infoHash。
     * 必须按 bencode 语法逐项跳过，避免把库外字节（如根字典收尾的 'e'）算进哈希。
     */
    private fun findInfoValueRange(bytes: ByteArray): IntRange? {
        val marker = "4:info".toByteArray(Charsets.US_ASCII)
        val start = indexOf(bytes, marker)
        if (start < 0) return null
        var i = start + marker.size
        if (i >= bytes.size || bytes[i].toInt().toChar() != 'd') return null
        val valueStart = i
        var depth = 0
        while (i < bytes.size) {
            when (bytes[i].toInt().toChar()) {
                'd', 'l' -> {
                    depth++
                    i++
                }
                'e' -> {
                    depth--
                    if (depth == 0) return valueStart..i
                    i++
                }
                'i' -> {
                    i++
                    while (i < bytes.size && bytes[i].toInt().toChar() != 'e') i++
                    i++
                }
                in '0'..'9' -> {
                    val numStart = i
                    while (i < bytes.size && bytes[i].toInt().toChar() in '0'..'9') i++
                    if (i >= bytes.size || bytes[i].toInt().toChar() != ':') return null
                    val len = String(bytes, numStart, i - numStart, Charsets.US_ASCII).toIntOrNull() ?: return null
                    i += 1 + len
                }
                else -> return null
            }
        }
        return null
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    /** Bencode 解码：int -> Long，byte string -> ByteArray，list -> List，dict -> Map<String, Any?>。 */
    object Bencode {
        fun decode(data: ByteArray): Any? = runCatching { Reader(data).readValue(0) }.getOrNull()

        private class Reader(private val data: ByteArray) {
            private var pos = 0

            fun readValue(depth: Int): Any? {
                if (depth > 32) return null
                return when (peek()) {
                    'i'.code -> readInt()
                    'l'.code -> readList(depth)
                    'd'.code -> readDict(depth)
                    in '0'.code..'9'.code -> readBytes()
                    else -> null
                }
            }

            private fun peek(): Int = if (pos < data.size) data[pos].toInt() and 0xFF else -1

            private fun skip(ch: Char) {
                if (peek() == ch.code) pos++
            }

            private fun readInt(): Long {
                skip('i')
                val start = pos
                while (pos < data.size && data[pos].toInt() != 'e'.code) pos++
                val raw = String(data, start, pos - start, Charsets.US_ASCII)
                pos++
                return raw.toLongOrNull() ?: 0L
            }

            private fun readBytes(): ByteArray {
                val start = pos
                while (pos < data.size && data[pos].toInt() != ':'.code) pos++
                val len = String(data, start, pos - start, Charsets.US_ASCII).toIntOrNull() ?: 0
                pos++
                val end = minOf(pos + len, data.size)
                val out = if (pos < data.size) data.copyOfRange(pos, end) else ByteArray(0)
                pos = end
                return out
            }

            private fun readList(depth: Int): List<Any?> {
                skip('l')
                val list = ArrayList<Any?>()
                while (pos < data.size && peek() != 'e'.code) list.add(readValue(depth + 1))
                skip('e')
                return list
            }

            private fun readDict(depth: Int): Map<String, Any?> {
                skip('d')
                val map = LinkedHashMap<String, Any?>()
                while (pos < data.size && peek() != 'e'.code) {
                    val key = String(readBytes(), Charsets.UTF_8)
                    map[key] = readValue(depth + 1)
                }
                skip('e')
                return map
            }
        }
    }
}
