package com.teaching.magnetplayer.engine

import android.content.Context
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * 轻量本地 HTTP/1.1 Range 流媒体服务器（仅绑定 127.0.0.1）：
 * - 在演示内核（MockEngine）或离线教学环境下，直接通过本地回环 HTTP 206 Partial Content
 *   为 Media3 ExoPlayer 提供可拖拽、可倍速的本地视频流，彻底摆脱对境外外链的依赖。
 */
class LocalStreamServer(private val mediaFileProvider: () -> File?) {

    private val executor = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = -1

    @Volatile
    private var running = false

    @Synchronized
    fun ensureStarted(): Int {
        if (running && port > 0) return port
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort
        running = true
        executor.execute { acceptLoop(socket) }
        return port
    }

    fun streamUrl(fileName: String = "demo.mp4"): String? {
        return runCatching {
            val p = ensureStarted()
            "http://127.0.0.1:$p/$fileName"
        }.getOrNull()
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        port = -1
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running && !server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: break
            executor.execute { handleClient(client) }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 15_000
                val input = BufferedInputStream(s.getInputStream())
                val requestText = readHeaders(input)
                if (requestText.isBlank()) return
                val lines = requestText.split("\r\n")
                val method = lines.firstOrNull()?.substringBefore(' ')?.uppercase() ?: "GET"
                val rangeHeader = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()

                val file = mediaFileProvider()
                val out = s.getOutputStream()
                if (file == null || !file.exists()) {
                    val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    out.write(notFound.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }

                val total = file.length()
                val parsedRange = parseRange(rangeHeader, total)
                val start = parsedRange?.first ?: 0L
                val end = parsedRange?.second ?: (total - 1L).coerceAtLeast(0L)
                val contentLength = (end - start + 1L).coerceAtLeast(0L)

                val headerBuilder = StringBuilder()
                if (parsedRange != null) {
                    headerBuilder.append("HTTP/1.1 206 Partial Content\r\n")
                    headerBuilder.append("Content-Range: bytes $start-$end/$total\r\n")
                } else {
                    headerBuilder.append("HTTP/1.1 200 OK\r\n")
                }
                headerBuilder.append("Content-Type: video/mp4\r\n")
                headerBuilder.append("Accept-Ranges: bytes\r\n")
                headerBuilder.append("Content-Length: $contentLength\r\n")
                headerBuilder.append("Connection: close\r\n\r\n")
                out.write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))

                if (method != "HEAD" && contentLength > 0L) {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(start)
                        val buf = ByteArray(32 * 1024)
                        var remaining = contentLength
                        while (remaining > 0L) {
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val n = raf.read(buf, 0, toRead)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            remaining -= n
                        }
                    }
                }
                out.flush()
            }
        }
    }

    private fun readHeaders(input: BufferedInputStream): String {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (baos.size() < 8192) {
            val b = input.read()
            if (b < 0) break
            baos.write(b)
            state = when {
                state == 0 && b == 13 -> 1
                state == 1 && b == 10 -> 2
                state == 2 && b == 13 -> 3
                state == 3 && b == 10 -> break
                else -> 0
            }
        }
        return baos.toString(Charsets.UTF_8.name())
    }

    private fun parseRange(header: String?, total: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || total <= 0L) return null
        if (!header.startsWith("bytes=", ignoreCase = true)) return null
        val spec = header.substringAfter('=').substringBefore(',').trim()
        val parts = spec.split('-', limit = 2)
        if (parts.size != 2) return null
        val startStr = parts[0].trim()
        val endStr = parts[1].trim()
        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            val start = (total - suffix).coerceAtLeast(0L)
            start to (total - 1L)
        } else {
            val start = startStr.toLongOrNull()?.coerceIn(0L, total - 1L) ?: return null
            val end = (endStr.toLongOrNull() ?: (total - 1L)).coerceIn(start, total - 1L)
            start to end
        }
    }

    companion object {
        fun prepareAssetDemoFile(context: Context): File {
            val out = File(context.cacheDir, "demo_stream.mp4")
            if (out.exists() && out.length() > 10_000L) return out
            context.assets.open("demo.mp4").use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            return out
        }
    }
}
