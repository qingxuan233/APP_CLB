package com.teaching.magnetplayer.p2p

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 边下边播服务（参考 webtorrent / peerflix 的流式思路）：
 * - 每个请求按 Range 解析，Content-Length = **文件总长**（不是已下载长度），方便播放器 seek；
 * - 读到的每个块都通过 [StreamSource.read] 阻塞等待“已校验落盘”，未就绪最多等 20s；
 * - 播放器 seek 到未下载区域时，通过 [StreamSource.seek] 让下载器把播放头移过去。
 */
class RangeStreamServer(private val resolver: (Long, Int) -> StreamSource?) {

    interface StreamSource {
        val length: Long
        fun read(offset: Long, length: Int): ByteArray?
        fun seek(offset: Long)
    }

    private val pool = Executors.newCachedThreadPool()
    private val clientSeq = AtomicInteger(0)
    private var serverSocket: ServerSocket? = null

    @Volatile private var port: Int = -1

    fun ensureStarted(): Int {
        if (port > 0) return port
        synchronized(this) {
            if (port > 0) return port
            val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            port = socket.localPort
            Thread({ acceptLoop(socket) }, "bt-stream-accept").apply { isDaemon = true }.start()
        }
        return port
    }

    fun streamUrl(taskId: Long, fileIndex: Int): String = "http://127.0.0.1:${ensureStarted()}/stream/$taskId/$fileIndex"

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        port = -1
        runCatching { pool.shutdownNow() }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: break
            pool.execute { runCatching { handle(client) } }
        }
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = DataInputStream(BufferedInputStream(s.getInputStream()))
            val requestLine = readLine(input) ?: return
            var rangeHeader: String? = null
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) rangeHeader = line.substringAfter(':').trim()
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].trimStart('/')
            val segs = path.split('/')
            if (segs.size < 3 || segs[0] != "stream") {
                writeResponse(s, 404, "Not Found", ByteArray(0), null)
                return
            }
            val taskId = segs[1].toLongOrNull() ?: return
            val fileIndex = segs[2].toIntOrNull() ?: return
            val source = resolver(taskId, fileIndex)
            if (source == null) {
                writeResponse(s, 404, "No Such File", ByteArray(0), null)
                return
            }

            val total = source.length
            var start = 0L
            var end = total - 1L
            var partial = false
            if (!rangeHeader.isNullOrBlank()) {
                val spec = rangeHeader.substringAfter("bytes=", "").substringBefore(',')
                val from = spec.substringBefore('-').trim().toLongOrNull()
                val to = spec.substringAfter('-', "").trim().toLongOrNull()
                if (from != null) {
                    start = from
                    end = if (to != null) minOf(to, total - 1) else total - 1
                    partial = true
                } else if (to != null) {
                    start = maxOf(0L, total - to)
                    partial = true
                }
            }
            if (start > end || start >= total) {
                val head = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nConnection: close\r\n\r\n"
                s.getOutputStream().write(head.toByteArray())
                return
            }
            source.seek(start.coerceAtLeast(0))

            val out = s.getOutputStream()
            val header = buildString {
                append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: ").append(end - start + 1L).append("\r\n")
                if (partial) append("Content-Range: bytes $start-$end/$total\r\n")
                append("Connection: close\r\n\r\n")
            }
            if (method == "HEAD") {
                out.write(header.toByteArray())
                out.flush()
                return
            }
            out.write(header.toByteArray())

            var offset = start
            val chunk = 128 * 1024
            while (offset <= end) {
                val want = minOf(chunk.toLong(), end - offset + 1L).toInt()
                val data = source.read(offset, want)
                if (data == null || data.isEmpty()) {
                    // 单次未就绪不再直接断流：再等两轮，避免播放器被判 EOF 而卡顿
                    var retried = false
                    for (attempt in 0 until 2) {
                        Thread.sleep(1200L)
                        val retry = source.read(offset, want)
                        if (retry != null && retry.isNotEmpty()) {
                            retried = true
                            out.write(retry)
                            out.flush()
                            offset += retry.size
                            break
                        }
                    }
                    if (!retried) break
                    continue
                }
                out.write(data)
                out.flush()
                offset += data.size
                // 关键：让下载器的播放头跟着实际读取位置前进（长连接内也持续对齐）
                source.seek(offset)
            }
        }
    }

    private fun writeResponse(socket: Socket, code: Int, message: String, body: ByteArray, extra: String?) {
        val head = "HTTP/1.1 $code $message\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        runCatching {
            socket.getOutputStream().let {
                it.write(head.toByteArray())
                if (body.isNotEmpty()) it.write(body)
                it.flush()
            }
        }
    }

    private fun readLine(input: DataInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = runCatching { input.readUnsignedByte() }.getOrNull() ?: return null
            if (b == '\r'.code) continue
            if (b == '\n'.code) break
            sb.append(b.toChar())
            if (sb.length > 4096) break
        }
        return sb.toString()
    }
}
