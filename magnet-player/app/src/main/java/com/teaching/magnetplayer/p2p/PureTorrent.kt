package com.teaching.magnetplayer.p2p

import com.teaching.magnetplayer.util.TorrentParser
import java.io.File
import java.io.RandomAccessFile
import java.util.BitSet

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
        return (totalLength - start).coerceAtMost(pieceLength.toLong()).coerceAtLeast(0L).toInt()
    }

    fun pieceForOffset(globalOffset: Long): Int =
        (globalOffset / pieceLength).toInt().coerceIn(0, (pieceCount - 1).coerceAtLeast(0))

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
        val nameBytes = (decoded["name.utf-8"] ?: decoded["name"]) as? ByteArray ?: return null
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
            val name = String(nameBytes, Charsets.UTF_8)
            files = listOf(PlanFile(0, name, name, len, 0L))
        }
        if (files.isEmpty()) return null

        return TorrentPlan(
            infoHash = sha1(info),
            name = String(nameBytes, Charsets.UTF_8),
            pieceLength = pieceLength,
            pieces = pieces,
            files = files,
            raw = info,
        )
    }

    fun fromFile(file: File): TorrentPlan? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val decoded = TorrentParser.Bencode.decode(bytes) as? Map<*, *>
        if (decoded != null && decoded.containsKey("info")) {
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

/**
 * 边下边播下载器：
 * 1. **播放头优先**：以当前播放位置为中心，先取播放头所在 piece，再取前方读取窗口；
 * 2. **多连接并行**：N 个 worker 各自持有一个 peer 连接，从共享优先队列取下一片；
 * 3. **就绪等待**：流服务可用 [awaitReady] 阻塞等待目标字节区间落盘（参考 webtorrent / libtorrent 的 streaming 模式）。
 */
internal class PieceDownloader(
    val plan: TorrentPlan,
    val saveDir: File,
    private val selectedIndexes: Set<Int>,
    private val peers: () -> List<PeerAddr>,
) {

    companion object {
        const val WORKERS = 3
        private const val BLOCK = 16 * 1024
        private const val READ_AHEAD_PIECES = 24
    }

    private val lock = Object()
    private val verified = BitSet(plan.pieceCount)
    private val inFlight = BitSet(plan.pieceCount)
    private val rafCache = HashMap<Int, RandomAccessFile>()

    @Volatile private var running = false
    @Volatile var downloadedBytes: Long = 0L; private set
    @Volatile var currentSpeed: Long = 0L; private set
    @Volatile var finished = false; private set
    @Volatile var lastError: String? = null

    /** 当前播放位置（torrent 全局字节偏移）。 */
    @Volatile var playheadOffset: Long = 0L; private set

    private val selectedPieces: List<Int> by lazy {
        val list = mutableListOf<Int>()
        if (selectedIndexes.isEmpty()) {
            for (i in 0 until plan.pieceCount) list += i
        } else {
            val covered = HashSet<Int>()
            plan.files.filter { it.index in selectedIndexes }.forEach { f ->
                val first = (f.offset / plan.pieceLength).toInt()
                val last = ((f.offset + f.length - 1) / plan.pieceLength).toInt()
                for (i in first..last) if (covered.add(i)) list += i
            }
        }
        list.sorted()
    }

    val pieceTargets: List<Int> get() = selectedPieces

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
        }
        repeat(WORKERS) { n ->
            Thread({ workerLoop(n) }, "bt-worker-$n").apply { isDaemon = true }.start()
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            lock.notifyAll()
        }
        synchronized(rafCache) {
            rafCache.values.forEach { runCatching { it.close() } }
            rafCache.clear()
        }
    }

    /** 播放器 seek 时调用：立即把调度中心移到新的播放位置。 */
    fun setPlayhead(globalOffset: Long) {
        playheadOffset = globalOffset.coerceAtLeast(0L)
        synchronized(lock) { lock.notifyAll() }
    }

    fun isPieceVerified(index: Int): Boolean = synchronized(lock) { verified.get(index) }

    fun fileToGlobal(file: PlanFile, localOffset: Long): Long = file.offset + localOffset

    /**
     * 等待 torrent 全局区间 [globalOffset, globalOffset+length) 全部落盘。
     * 返回 false 表示超时（通常是还没找到 peer 或下载速度过低）。
     */
    fun awaitReady(globalOffset: Long, length: Long, timeoutMs: Long): Boolean {
        if (length <= 0L) return true
        val end = globalOffset + length
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (System.currentTimeMillis() < deadline) {
                if (rangeVerified(globalOffset, end)) return true
                if (finished) return rangeVerified(globalOffset, end)
                lock.wait(minOf(250L, (deadline - System.currentTimeMillis()).coerceAtLeast(1L)))
            }
            return rangeVerified(globalOffset, end)
        }
    }

    private fun rangeVerified(start: Long, endExclusive: Long): Boolean {
        if (endExclusive <= start) return true
        val from = plan.pieceForOffset(start)
        val to = plan.pieceForOffset(endExclusive - 1)
        for (i in from..to) if (!verified.get(i)) return false
        return true
    }

    private fun nextPiece(): Int? = synchronized(lock) {
        if (!running) return null
        val head = plan.pieceForOffset(playheadOffset)
        if (isCandidate(head)) return head
        for (i in head until minOf(head + READ_AHEAD_PIECES, plan.pieceCount)) {
            if (isCandidate(i)) return i
        }
        for (i in head downTo 0) if (isCandidate(i)) return i
        for (i in head until plan.pieceCount) if (isCandidate(i)) return i
        null
    }

    private fun isCandidate(index: Int): Boolean {
        if (index !in selectedPieces) return false
        if (verified.get(index)) return false
        if (inFlight.get(index)) return false
        inFlight.set(index)
        return true
    }

    private fun workerLoop(id: Int) {
        var windowStart = System.currentTimeMillis()
        var windowBytes = 0L
        while (true) {
            synchronized(lock) { if (!running) return }
            val piece = nextPiece() ?: break
            val available = peers()
            var ok = false
            for (peer in available.shuffled().take(8)) {
                if (downloadPiece(peer, piece)) { ok = true; break }
            }
            synchronized(lock) {
                inFlight.clear(piece)
                if (!ok) lock.notifyAll()
            }
            if (ok) {
                windowBytes += plan.pieceSize(piece).toLong()
                val now = System.currentTimeMillis()
                if (now - windowStart >= 1000) {
                    currentSpeed = windowBytes * 1000 / (now - windowStart)
                    windowStart = now
                    windowBytes = 0L
                }
            }
        }
    }

    private fun downloadPiece(peer: PeerAddr, index: Int): Boolean {
        val size = plan.pieceSize(index)
        val expected = plan.pieces.copyOfRange(index * 20, index * 20 + 20)
        val data = runCatching { fetchPiece(peer, index, size) }.getOrNull() ?: return false
        if (data.size != size) return false
        if (!sha1(data).contentEquals(expected)) return false
        writePiece(index, data)
        synchronized(lock) {
            verified.set(index)
            downloadedBytes += size.toLong()
            if (selectedPieces.all { verified.get(it) }) {
                finished = true
                currentSpeed = 0L
                lock.notifyAll()
            } else {
                lock.notifyAll()
            }
        }
        return true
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
                val blockLen = minOf(BLOCK, size - offset)
                wire.sendRequest(index, offset, blockLen)
                var attempts = 0
                while (attempts++ < 8) {
                    val msg = wire.readMessage() ?: return null
                    if (msg.id != 7) continue
                    val pieceIndex = readIntBE(msg.payload, 0)
                    val begin = readIntBE(msg.payload, 4)
                    if (pieceIndex != index) continue
                    val dataLen = msg.payload.size - 8
                    if (begin < offset || begin + dataLen > size) continue
                    val delta = offset - begin
                    if (delta < dataLen) {
                        System.arraycopy(msg.payload, 8 + delta, out, offset, dataLen - delta)
                        offset += dataLen - delta
                        break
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
        var remaining = data
        var globalOffset = index.toLong() * plan.pieceLength
        for (file in plan.files) {
            if (remaining.isEmpty()) break
            val fileStart = file.offset
            val fileEnd = file.offset + file.length
            if (globalOffset >= fileEnd || globalOffset + remaining.size <= fileStart) continue
            val localStart = (globalOffset - fileStart).toInt().coerceAtLeast(0)
            val take = minOf(remaining.size.toLong(), file.length - localStart).toInt()
            if (take <= 0) continue
            val raf = synchronized(rafCache) {
                rafCache.getOrPut(file.index) {
                    val target = File(saveDir, if (plan.files.size == 1) file.name else file.path)
                    target.parentFile?.mkdirs()
                    RandomAccessFile(target, "rw")
                }
            }
            runCatching {
                raf.seek(localStart.toLong())
                raf.write(remaining, 0, take)
            }.onFailure { lastError = it.message }
            remaining = remaining.copyOfRange(take, remaining.size)
            globalOffset += take
        }
    }

    /** 只读读取已校验数据（供流服务使用），未就绪返回 null。 */
    fun readVerified(file: PlanFile, localOffset: Long, length: Int): ByteArray? {
        val global = file.offset + localOffset
        if (!synchronized(lock) { rangeVerified(global, global + length) }) return null
        val raf = synchronized(rafCache) {
            rafCache.getOrPut(file.index) {
                val target = File(saveDir, if (plan.files.size == 1) file.name else file.path)
                target.parentFile?.mkdirs()
                RandomAccessFile(target, "rw")
            }
        }
        return runCatching {
            val buf = ByteArray(length)
            synchronized(raf) {
                raf.seek(localOffset)
                var read = 0
                while (read < length) {
                    val n = raf.read(buf, read, length - read)
                    if (n <= 0) break
                    read += n
                }
            }
            buf
        }.getOrNull()
    }
}
