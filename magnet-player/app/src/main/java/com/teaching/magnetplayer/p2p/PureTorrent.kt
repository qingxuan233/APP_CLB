package com.teaching.magnetplayer.p2p

import com.teaching.magnetplayer.util.TorrentParser
import java.io.File
import java.io.RandomAccessFile

data class PlanFile(
    val index: Int,
    val path: String,
    val name: String,
    val length: Long,
    val offset: Long,
)

/** 由 info 字典构建的下载计划。 */
data class TorrentPlan(
    val infoHash: ByteArray,
    val name: String,
    val pieceLength: Int,
    val pieces: ByteArray,
    val files: List<PlanFile>,
    val raw: ByteArray,
) {
    val pieceCount: Int get() = pieces.size / 20
    val totalLength: Long = files.lastOrNull()?.let { it.offset + it.length } ?: 0L

    fun pieceSize(index: Int): Int {
        val start = index.toLong() * pieceLength
        return (totalLength - start).coerceAtMost(pieceLength.toLong()).toInt()
    }

    fun filesCovering(pieceIndex: Int): List<IntRange> {
        val start = pieceIndex.toLong() * pieceLength
        val end = start + pieceSize(pieceIndex) - 1
        val ranges = mutableListOf<IntRange>()
        files.forEach { f ->
            val fStart = f.offset
            val fEnd = f.offset + f.length - 1
            if (fEnd >= start && fStart <= end) {
                val s = maxOf(fStart, start)
                val e = minOf(fEnd, end)
                ranges += ((s - fStart).toInt())..((e - fStart).toInt())
            }
        }
        return ranges
    }
}

object PlanParser {

    fun fromInfoBytes(info: ByteArray): TorrentPlan? {
        val decoded = TorrentParser.Bencode.decode(info) as? Map<*, *> ?: return null
        val name = (decoded["name.utf-8"] ?: decoded["name"]) as? ByteArray ?: return null
        val pieceLength = (decoded["piece length"] as? Number)?.toInt() ?: return null
        val pieces = decoded["pieces"] as? ByteArray ?: return null
        if (pieceLength <= 0 || pieces.isEmpty()) return null

        val filesRaw = decoded["files"] as? List<*>
        val files: List<PlanFile>
        var offset = 0L
        if (filesRaw != null) {
            val tmp = mutableListOf<PlanFile>()
            filesRaw.forEachIndexed { idx, item ->
                val m = item as? Map<*, *> ?: return@forEachIndexed
                val len = (m["length"] as? Number)?.toLong() ?: return@forEachIndexed
                val pathRaw = (m["path.utf-8"] as? List<*>) ?: (m["path"] as? List<*>)
                val parts = pathRaw?.mapNotNull { (it as? ByteArray)?.let { b -> String(b, Charsets.UTF_8) } } ?: return@forEachIndexed
                if (parts.isEmpty()) return@forEachIndexed
                tmp += PlanFile(idx, parts.joinToString("/"), parts.last(), len, offset)
                offset += len
            }
            files = tmp
        } else {
            val len = (decoded["length"] as? Number)?.toLong() ?: return null
            files = listOf(PlanFile(0, String(name, Charsets.UTF_8), String(name, Charsets.UTF_8), len, 0L))
        }
        if (files.isEmpty()) return null

        return TorrentPlan(
            infoHash = sha1(info),
            name = String(name, Charsets.UTF_8),
            pieceLength = pieceLength,
            pieces = pieces,
            files = files,
            raw = info,
        )
    }

    /** 读取 .torrent（完整）或已缓存的 info 字典字节。 */
    fun fromFile(file: File): TorrentPlan? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val decoded = TorrentParser.Bencode.decode(bytes) as? Map<*, *>
        if (decoded != null && decoded.containsKey("info")) {
            val info = decoded["info"] as? Map<*, *> ?: return null
            val range = findInfoRange(bytes) ?: return null
            return fromInfoBytes(bytes.copyOfRange(range.first, range.last + 1))
        }
        return fromInfoBytes(bytes)
    }

    private fun findInfoRange(bytes: ByteArray): IntRange? {
        val marker = "4:info".toByteArray(Charsets.US_ASCII)
        var start = -1
        outer@ for (i in 0..(bytes.size - marker.size)) {
            for (j in marker.indices) if (bytes[i + j] != marker[j]) continue@outer
            start = i
            break
        }
        if (start < 0) return null
        var i = start + marker.size
        if (i >= bytes.size || bytes[i].toInt().toChar() != 'd') return null
        val valueStart = i
        var depth = 0
        while (i < bytes.size) {
            when (bytes[i].toInt().toChar()) {
                'd', 'l' -> { depth++; i++ }
                'e' -> { depth--; i++; if (depth == 0) return valueStart..(i - 1) }
                'i' -> { i++; while (i < bytes.size && bytes[i].toInt().toChar() != 'e') i++; i++ }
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
}

/** 顺序下载器：按 piece 索引递增请求，校验 SHA-1 后落盘。 */
internal class PieceDownloader(
    private val plan: TorrentPlan,
    private val saveDir: File,
    private val selectedIndexes: Set<Int>,
    private val peers: () -> List<PeerAddr>,
) {

    @Volatile
    private var running = false
    private val files = HashMap<Int, RandomAccessFile>()
    private val verified = HashMap<Int, Boolean>()

    @Volatile
    var downloadedBytes: Long = 0L
        private set

    @Volatile
    var currentSpeed: Long = 0L

    @Volatile
    var lastError: String? = null

    @Volatile
    var finished = false

    val pieceTargets: List<Int> by lazy {
        plan.files.filter { it.index in selectedIndexes }.map { file ->
            val first = (file.offset / plan.pieceLength).toInt()
            val last = ((file.offset + file.length - 1) / plan.pieceLength).toInt()
            first..last
        }.flatMap { it.toList() }.distinct().sorted()
    }

    fun start() {
        if (running) return
        running = true
        Thread({ loop() }, "pure-bt-downloader").apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        synchronized(files) {
            files.values.forEach { runCatching { it.close() } }
            files.clear()
        }
    }

    private fun loop() {
        var speedWindowStart = System.currentTimeMillis()
        var speedWindowBytes = 0L
        while (running) {
            val list = peers()
            if (list.isEmpty()) {
                Thread.sleep(3000)
                continue
            }
            for (pieceIndex in pieceTargets) {
                if (!running) break
                if (verified[pieceIndex] == true) continue
                val ok = downloadPiece(pieceIndex, list)
                if (!ok) continue
                speedWindowBytes += plan.pieceSize(pieceIndex).toLong()
                val now = System.currentTimeMillis()
                if (now - speedWindowStart >= 1000) {
                    currentSpeed = speedWindowBytes * 1000 / (now - speedWindowStart)
                    speedWindowStart = now
                    speedWindowBytes = 0L
                }
            }
            if (pieceTargets.all { verified[it] == true }) {
                finished = true
                currentSpeed = 0
                running = false
                break
            }
            Thread.sleep(500)
        }
    }

    private fun downloadPiece(index: Int, peers: List<PeerAddr>): Boolean {
        val size = plan.pieceSize(index)
        val expected = plan.pieces.copyOfRange(index * 20, index * 20 + 20)
        for (peer in peers.shuffled().take(12)) {
            if (!running) return false
            val data = runCatching { fetchPiece(peer, index, size) }.getOrNull() ?: continue
            if (data.size != size) continue
            val digest = sha1(data)
            if (!digest.contentEquals(expected)) continue
            writePiece(index, data)
            verified[index] = true
            downloadedBytes += size.toLong()
            return true
        }
        return false
    }

    private fun fetchPiece(peer: PeerAddr, index: Int, size: Int): ByteArray? {
        BtWire(peer, plan.infoHash).use { wire ->
            if (!wire.connect(6000)) return null
            if (!wire.handshake()) return null
            wire.sendInterested()
            val out = ByteArray(size)
            var offset = 0
            val started = System.currentTimeMillis()
            while (offset < size) {
                if (System.currentTimeMillis() - started > 20_000L) return null
                val blockLen = minOf(16384, size - offset)
                wire.sendRequest(index, offset, blockLen)
                var attempts = 0
                while (attempts++ < 6) {
                    val msg = wire.readMessage() ?: return null
                    if (msg.id != 7) continue
                    val pieceIndex = readIntBE(msg.payload, 0)
                    val begin = readIntBE(msg.payload, 4)
                    if (pieceIndex != index) continue
                    val dataLen = msg.payload.size - 8
                    if (begin < offset || begin + dataLen > size) continue
                    val src = 8
                    if (begin == offset) {
                        System.arraycopy(msg.payload, src, out, offset, dataLen)
                        offset += dataLen
                        break
                    } else {
                        val delta = offset - begin
                        if (delta < dataLen) {
                            System.arraycopy(msg.payload, src + delta, out, offset, dataLen - delta)
                            offset += dataLen - delta
                            break
                        }
                    }
                }
            }
            return out
        }
    }

    private fun readIntBE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun writePiece(index: Int, data: ByteArray) {
        val pieceStart = index.toLong() * plan.pieceLength
        var remaining = data
        var globalOffset = pieceStart
        for (file in plan.files) {
            if (remaining.isEmpty()) break
            val fileStart = file.offset
            val fileEnd = file.offset + file.length
            if (globalOffset >= fileEnd || globalOffset + remaining.size <= fileStart) continue
            val localStart = (globalOffset - fileStart).toInt().coerceAtLeast(0)
            val take = minOf(remaining.size.toLong(), file.length - localStart).toInt()
            if (take <= 0) continue
            val raf = synchronized(files) {
                files.getOrPut(file.index) {
                    val target = File(saveDir, if (plan.files.size == 1) file.name else file.path)
                    target.parentFile?.mkdirs()
                    RandomAccessFile(target, "rw")
                }
            }
            raf.seek(localStart.toLong())
            raf.write(remaining, 0, take)
            remaining = remaining.copyOfRange(take, remaining.size)
            globalOffset += take
        }
    }
}
