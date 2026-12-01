package com.teaching.magnetplayer.p2p

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Web Seed（BEP-19）：种子里的 url-list 提供 HTTP 直连地址。
 * 对自带 CDN 的种子，比纯 P2P 稳得多（相当于"HTTP 镜像 + P2P"混合下载）。
 */
internal class WebSeedFetcher(private val plan: TorrentPlan) {

    private val bases: List<String> = plan.urlList.mapNotNull { raw ->
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else null
    }.take(4)

    fun available(): Boolean = bases.isNotEmpty()

    /** 拉取某一片；只处理"整片落在单个文件内"的情况（多文件跨片交给 P2P）。 */
    fun fetchPiece(index: Int, size: Int): ByteArray? {
        if (bases.isEmpty() || size <= 0) return null
        val pieceStart = index.toLong() * plan.pieceLength
        val pieceEnd = pieceStart + size - 1L
        val file = plan.files.firstOrNull { pieceStart >= it.offset && pieceEnd <= it.offset + it.length - 1L }
            ?: return null
        val inFileStart = pieceStart - file.offset
        val relPath = when {
            plan.files.size == 1 -> ""
            else -> "/" + file.path.trim('/')
        }
        for (base in bases) {
            val url = base + relPath
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 15000
                    setRequestProperty("Range", "bytes=" + inFileStart + "-" + (inFileStart + size - 1L))
                    setRequestProperty("User-Agent", "MagnetPlayer/2.25")
                }
                try {
                    val code = conn.responseCode
                    if (code != 200 && code != 206) return@runCatching null
                    conn.inputStream.use { input ->
                        val out = ByteArray(size)
                        var filled = 0
                        while (filled < size) {
                            val read = input.read(out, filled, size - filled)
                            if (read <= 0) break
                            filled += read
                        }
                        if (filled == size) out else null
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()?.let { return it }
        }
        return null
    }
}
