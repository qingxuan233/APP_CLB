package com.teaching.magnetplayer.p2p

import com.teaching.magnetplayer.util.TorrentParser
import java.io.File
import java.io.RandomAccessFile
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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
    /** BEP-19 web seed 地址（来自种子根字典的 url-list，可能为空）。 */
    val urlList: List<String> = emptyList(),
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

    /** 把 info 字典 + tracker 列表组装成完整 .torrent，便于重启后恢复任务与 peer 发现。 */
    fun buildTorrent(info: ByteArray, trackers: List<String>): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        bos.write("d".toByteArray())
        val first = trackers.firstOrNull()
        if (first != null) {
            bos.write("8:announce".toByteArray())
            bos.write(first.length.toString().toByteArray())
            bos.write(":".toByteArray())
            bos.write(first.toByteArray())
        }
        if (trackers.isNotEmpty()) {
            bos.write("13:announce-list".toByteArray())
            bos.write("l".toByteArray())
            trackers.forEach { t ->
                bos.write("l".toByteArray())
                bos.write(t.length.toString().toByteArray())
                bos.write(":".toByteArray())
                bos.write(t.toByteArray())
                bos.write("e".toByteArray())
            }
            bos.write("e".toByteArray())
        }
        bos.write("4:info".toByteArray())
        bos.write(info)
        bos.write("e".toByteArray())
        return bos.toByteArray()
    }

    /** 从完整 .torrent 中读取 tracker 列表（用于重启后继续找 peer）。 */
    fun trackersFrom(file: File): List<String> {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return emptyList()
        val decoded = TorrentParser.Bencode.decode(bytes) as? Map<*, *> ?: return emptyList()
        val out = mutableListOf<String>()
        (decoded["announce"] as? ByteArray)?.let { out += String(it, Charsets.UTF_8) }
        (decoded["announce-list"] as? List<*>)?.forEach { tier ->
            (tier as? List<*>)?.forEach { tr ->
                (tr as? ByteArray)?.let { out += String(it, Charsets.UTF_8) }
            }
        }
        return out.filter { it.startsWith("http", true) || it.startsWith("udp", true) }.distinct()
    }

    fun fromFile(file: File): TorrentPlan? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val decoded = TorrentParser.Bencode.decode(bytes) as? Map<*, *>
        if (decoded != null && decoded.containsKey("info")) {
            val range = findInfoRange(bytes) ?: return null
            val plan = fromInfoBytes(bytes.copyOfRange(range.first, range.last + 1)) ?: return null
            // url-list 在 torrent 根字典（不是 info 内），单独解析后附加
            val urls = mutableListOf<String>()
            when (val raw = decoded["url-list"]) {
                is ByteArray -> urls += String(raw, Charsets.UTF_8)
                is String -> urls += raw
                is List<*> -> raw.forEach { item ->
                    when (item) {
                        is ByteArray -> urls += String(item, Charsets.UTF_8)
                        is String -> urls += item
                    }
                }
            }
            return if (urls.isEmpty()) plan else plan.copy(urlList = urls)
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
    /** true = 边下边播的“纯内存模式”：数据只进内存缓存，不写磁盘（保护闪存寿命）。 */
    private val streamingOnly: Boolean = false,
    /** 内存流窗口上限（字节）：由引擎按设备可用堆动态计算，默认 192MB。 */
    private val streamCacheCapBytes: Long = DEFAULT_STREAM_CAP,
) {

    // ============================ 纯内存流缓存 ============================

    /** 块级部分可用：分片校验前，已收到的 16KB 块即可供播放器直接读取（大幅降低起播/拖动延迟）。 */
    private val partialBlocks = ConcurrentHashMap<Int, ConcurrentHashMap<Int, ByteArray>>()

    /** 校验失败的片：禁止用其部分块继续供流，等重新下载（避免花屏/坏帧）。 */
    private val quarantinedPieces = ConcurrentHashMap.newKeySet<Int>()

    private val streamCache = LinkedHashMap<Int, ByteArray>()
    private var streamCacheBytes = 0L

    private fun cachePiece(index: Int, data: ByteArray) {
        synchronized(lock) {
            streamCache[index] = data
            streamCacheBytes += data.size.toLong()
            evictOldCache()
        }
    }

    /** 播放结束/退出时主动释放内存窗口（用户要求：播放完就清理）。 */
    fun releaseCache() {
        partialBlocks.clear()
        quarantinedPieces.clear()
        synchronized(lock) {
            streamCache.clear()
            streamCacheBytes = 0L
            lock.notifyAll()
        }
    }

    /** 保持播放窗口内的数据；超出上限时按最久未用淘汰（不回写磁盘）。 */
    private fun evictOldCache() {
        val cap = streamCacheCapBytes
        if (streamCacheBytes <= cap) return
        val headPiece = plan.pieceForOffset(playheadOffset)
        val it = streamCache.entries.iterator()
        while (streamCacheBytes > cap * 3 / 4 && it.hasNext()) {
            val e = it.next()
            if (e.key == headPiece) continue          // 播放头所在片最后淘汰
            streamCacheBytes -= e.value.size.toLong()
            it.remove()
        }
    }

    fun bufferedBytes(): Long = synchronized(lock) { streamCacheBytes }

    private fun readFromCache(globalOffset: Long, length: Int): ByteArray? {
        val out = ByteArray(length)
        var filled = 0
        var cursor = globalOffset
        while (filled < length) {
            val pieceIndex = plan.pieceForOffset(cursor)
            val pieceStart = pieceIndex.toLong() * plan.pieceLength
            val inPiece = (cursor - pieceStart).toInt()
            val piece = synchronized(lock) { streamCache[pieceIndex] } ?: return null
            if (inPiece >= piece.size) return null
            val take = minOf(length - filled, piece.size - inPiece)
            System.arraycopy(piece, inPiece, out, filled, take)
            filled += take
            cursor += take
        }
        return out
    }

    companion object {
        const val WORKERS = 3
        private const val BLOCK = 16 * 1024
        private const val PEER_FANOUT = 6

        /** 每连接流水线深度（块数）；16 × 16KB ≈ 256KB 在途，显著提高单 peer 吞吐。 */
        private const val PIPELINE = 16

        /** 内存流窗口默认上限：192MB（多数手机可用堆 ≥512MB，播放完由 releaseCache 主动释放）。 */
        const val DEFAULT_STREAM_CAP = 192L * 1024 * 1024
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

    /** 限速（字节/秒），0 表示不限速。 */
    @Volatile
    private var limitBytesPerSec: Long = 0

    fun setSpeedLimit(bytesPerSec: Long) {
        limitBytesPerSec = bytesPerSec
    }

    private fun throttle(bytes: Int) {
        val limit = limitBytesPerSec
        if (limit <= 0L || bytes <= 0) return
        val needMs = bytes.toLong() * 1000L / limit
        if (needMs > 0L) runCatching { Thread.sleep(minOf(needMs, 2000L)) }
    }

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
        Thread({
            // 先做断点续传校验，再起下载 worker（参考 libtorrent 的 fastresume 流程）
            runCatching { verifyFromDisk() }
            synchronized(lock) { lock.notifyAll() }
            repeat(WORKERS) { n ->
                Thread({ workerLoop(n) }, "bt-worker-$n").apply { isDaemon = true }.start()
            }
        }, "bt-resume").apply { isDaemon = true }.start()
    }

    /** 读取磁盘已有数据，逐片校验 SHA-1；命中即视为已下载（断点续传）。 */
    internal fun verifyFromDisk() {
        if (streamingOnly) return   // 纯内存模式没有磁盘数据可校验
        val state = loadStateBits()
        var hits = 0
        for (index in selectedPieces) {
            if (state?.get(index) == true && pieceOnDisk(index)) {
                synchronized(lock) {
                    verified.set(index)
                    downloadedBytes += plan.pieceSize(index).toLong()
                }
                hits++
                continue
            }
            if (!pieceOnDisk(index)) continue
            val data = readGlobal(index.toLong() * plan.pieceLength, plan.pieceSize(index)) ?: continue
            val expected = plan.pieces.copyOfRange(index * 20, index * 20 + 20)
            if (data.size == plan.pieceSize(index) && sha1(data).contentEquals(expected)) {
                synchronized(lock) {
                    verified.set(index)
                    downloadedBytes += plan.pieceSize(index).toLong()
                }
                hits++
            }
        }
        if (hits > 0) traceResume(hits)
        synchronized(lock) {
            if (selectedPieces.all { verified.get(it) }) finished = true
        }
        persistState()
    }

    private fun traceResume(hits: Int) {
        lastError = null
        resumeHits = hits
    }

    @Volatile var resumeHits: Int = 0; private set
    private var verifyCounter = 0

    private fun stateFile(): File = File(saveDir, ".fastresume")

    private fun loadStateBits(): BitSet? {
        val f = stateFile()
        if (!f.exists()) return null
        return runCatching {
            val text = f.readText().trim()
            val parts = text.split('|')
            if (parts.size != 2) return null
            if (parts[0] != plan.infoHash.joinToString("") { String.format("%02X", it) }) return null
            val bytes = parts[1].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            BitSet.valueOf(bytes)
        }.getOrNull()
    }

    private fun persistState() {
        if (streamingOnly) return   // 纯内存模式不写 .fastresume，避免额外擦写
        runCatching {
            val bitBytes = synchronized(lock) { verified.toByteArray() }
            val hex = bitBytes.joinToString("") { String.format("%02X", it) }
            val hash = plan.infoHash.joinToString("") { String.format("%02X", it) }
            stateFile().writeText(hash + "|" + hex)
        }
    }

    /** 读取 torrent 全局区间（跨文件拼装），数据不存在返回 null。 */
    private fun readGlobal(globalOffset: Long, length: Int): ByteArray? {
        val out = ByteArray(length)
        var filled = 0
        var cursor = globalOffset
        for (file in plan.files) {
            if (filled >= length) break
            val fileStart = file.offset
            val fileEnd = file.offset + file.length
            if (cursor >= fileEnd || cursor + (length - filled) <= fileStart) continue
            val localStart = (cursor - fileStart).toInt().coerceAtLeast(0)
            val take = minOf((length - filled).toLong(), file.length - localStart).toInt()
            if (take <= 0) continue
            val target = File(saveDir, if (plan.files.size == 1) file.name else file.path)
            if (!target.exists()) return null
            val raf = synchronized(rafCache) {
                rafCache.getOrPut(file.index) { RandomAccessFile(target, "rw") }
            }
            runCatching {
                synchronized(raf) {
                    raf.seek(localStart.toLong())
                    var read = 0
                    while (read < take) {
                        val n = raf.read(out, filled + read, take - read)
                        if (n <= 0) return null
                        read += n
                    }
                }
            }.getOrElse { return null }
            filled += take
            cursor += take
        }
        return if (filled == length) out else null
    }

    private fun pieceOnDisk(index: Int): Boolean {
        val start = index.toLong() * plan.pieceLength
        val size = plan.pieceSize(index)
        // 该片覆盖的每个文件都必须存在，且对应片段已写入（用文件长度是否覆盖到片尾粗判）
        return plan.files.any { f ->
            val overlapStart = maxOf(f.offset, start)
            val overlapEnd = minOf(f.offset + f.length, start + size)
            if (overlapEnd <= overlapStart) return@any false
            val target = File(saveDir, if (plan.files.size == 1) f.name else f.path)
            target.exists() && target.length() >= (overlapEnd - f.offset)
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            closeSessions()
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
                val ok = if (streamingOnly) {
                    rangeCached(globalOffset, end) || rangePartial(globalOffset, end)
                } else {
                    rangeVerified(globalOffset, end) || rangePartial(globalOffset, end)
                }
                if (ok) return true
                if (finished) return rangeVerified(globalOffset, end)
                lock.wait(minOf(250L, (deadline - System.currentTimeMillis()).coerceAtLeast(1L)))
            }
            return rangeVerified(globalOffset, end)
        }
    }

    /** 纯内存模式：目标区间必须仍在缓存里（被淘汰则视为未就绪，触发重新下载）。 */
    /** 目标区间是否已被"部分到达的块"覆盖。 */
    private fun rangePartial(start: Long, endExclusive: Long): Boolean {
        var cursor = start
        while (cursor < endExclusive) {
            val pieceIndex = plan.pieceForOffset(cursor)
            val pieceStart = pieceIndex.toLong() * plan.pieceLength
            val blocks = partialBlocks[pieceIndex] ?: return false
            val blockStart = (((cursor - pieceStart) / BLOCK) * BLOCK).toInt()
            val block = blocks[blockStart] ?: return false
            cursor += block.size - ((cursor - pieceStart) % BLOCK)
        }
        return true
    }

    /** 用已到达的块拼出读取区间；任一块缺失返回 null。 */
    private fun readPartial(global: Long, length: Int): ByteArray? {
        if (length <= 0) return null
        val out = ByteArray(length)
        var filled = 0
        var cursor = global
        while (filled < length) {
            val pieceIndex = plan.pieceForOffset(cursor)
            val pieceStart = pieceIndex.toLong() * plan.pieceLength
            val inPiece = (cursor - pieceStart).toInt()
            val blockStart = (inPiece / BLOCK) * BLOCK
            if (pieceIndex in quarantinedPieces) return null
            val block = partialBlocks[pieceIndex]?.get(blockStart) ?: return null
            if (inPiece >= block.size) return null
            val take = minOf(length - filled, block.size - inPiece)
            System.arraycopy(block, inPiece, out, filled, take)
            filled += take
            cursor += take
        }
        return out
    }

    private fun rangeCached(start: Long, endExclusive: Long): Boolean {
        if (endExclusive <= start) return true
        val from = plan.pieceForOffset(start)
        val to = plan.pieceForOffset(endExclusive - 1)
        synchronized(lock) {
            for (i in from..to) if (streamCache[i] == null) return false
        }
        return true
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
            // 每轮顺便收 ut_pex 告知的 peer（来自已连 session）
            peerWires.values.forEach { w -> w.pollPexPeers().forEach { p -> pexExtraPeers[p.toString()] = p } }
            val available = usablePeers(peers())
            val ok = downloadPieceAny(available, piece)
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

    // ==================== Peer 调度 ====================

    private val webSeed = WebSeedFetcher(plan)

    private val pexExtraPeers = ConcurrentHashMap<String, PeerAddr>()

    private val peerFailures = ConcurrentHashMap<String, Int>()
    private val peerFailedAt = ConcurrentHashMap<String, Long>()

    /** 过滤近期连续失败的 peer，避免反复撞死节点（参考 libtorrent 的 peer 惩罚机制）。 */
    private fun usablePeers(all: List<PeerAddr>): List<PeerAddr> = (all + pexExtraPeers.values.take(120)).filter { p ->
        val fails = peerFailures[p.toString()] ?: 0
        val at = peerFailedAt[p.toString()] ?: 0L
        fails < 3 || System.currentTimeMillis() - at > 300_000L
    }

    private fun markPeerFailure(peer: PeerAddr) {
        peerFailures[peer.toString()] = (peerFailures[peer.toString()] ?: 0) + 1
        peerFailedAt[peer.toString()] = System.currentTimeMillis()
    }

    private fun markPeerSuccess(peer: PeerAddr) {
        peerFailures.remove(peer.toString())
    }

    /** 同片多 peer 分块并行 → 单片单 peer 回退。 */
    private fun downloadPieceAny(candidates: List<PeerAddr>, index: Int): Boolean {
        val size = plan.pieceSize(index)
        val expected = plan.pieces.copyOfRange(index * 20, index * 20 + 20)
        // 先试 Web Seed：自带 CDN 的种子可绕开找 peer 的漫长过程
        if (webSeed.available()) {
            val fromSeed = runCatching { webSeed.fetchPiece(index, size) }.getOrNull()
            if (fromSeed != null && fromSeed.size == size && sha1(fromSeed).contentEquals(expected)) {
                acceptPiece(index, fromSeed, size)
                return true
            }
        }
        if (candidates.size >= 2) {
            val multi = runCatching { fetchPieceMulti(candidates.take(PEER_FANOUT), index, size) }.getOrNull()
            if (multi != null && multi.size == size && sha1(multi).contentEquals(expected)) {
                acceptPiece(index, multi, size)
                return true
            }
            // 整片校验失败：隔离该片，丢弃已登记的块，防止播放器读到坏数据
            quarantinedPieces += index
            partialBlocks.remove(index)
        }
        for (peer in candidates.shuffled().take(8)) {
            val data = runCatching { fetchPiece(peer, index, size) }.getOrNull()
            if (data == null || data.size != size || !sha1(data).contentEquals(expected)) {
                markPeerFailure(peer)
                quarantinedPieces += index
                partialBlocks.remove(index)
                continue
            }
            markPeerSuccess(peer)
            acceptPiece(index, data, size)
            return true
        }
        return false
    }

    private fun acceptPiece(index: Int, data: ByteArray, size: Int) {
        partialBlocks.remove(index)   // 整片已校验，部分块表可释放
        quarantinedPieces.remove(index)
        if (streamingOnly) cachePiece(index, data) else writePiece(index, data)
        var shouldPersist = false
        synchronized(lock) {
            verified.set(index)
            downloadedBytes += size.toLong()
            verifyCounter++
            // 落盘模式减少 .fastresume 小写入次数：每 64 片或全部完成时落一次
            if (verifyCounter % 64 == 0 || selectedPieces.all { verified.get(it) }) shouldPersist = true
            if (!streamingOnly && selectedPieces.all { verified.get(it) }) {
                finished = true
                currentSpeed = 0L
            }
            lock.notifyAll()
        }
        if (shouldPersist) persistState()
        throttle(size)
    }

    // ==================== 分块并行 ====================

    internal fun splitBlocks(size: Int): List<Int> {
        if (size <= 0) return emptyList()
        val out = ArrayList<Int>((size + BLOCK - 1) / BLOCK)
        var offset = 0
        while (offset < size) {
            out += offset
            offset += BLOCK
        }
        return out
    }

    internal fun assembleBlocks(size: Int, blocks: Map<Int, ByteArray>): ByteArray? {
        if (size <= 0) return null
        val out = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val block = blocks[offset] ?: return null
            val expect = minOf(BLOCK, size - offset)
            if (block.size < expect) return null
            System.arraycopy(block, 0, out, offset, expect)
            offset += expect
        }
        return out
    }

    /**
     * 同片多 peer：把一片拆成 16KB 块，轮流分给多个 peer 并发拉取，
     * 全部到齐后交给调用方做 SHA-1 校验（与 qBittorrent / libtorrent 的 parallel piece download 同思路）。
     */
    private fun fetchPieceMulti(peers: List<PeerAddr>, index: Int, size: Int): ByteArray? {
        val blocks = splitBlocks(size)
        if (blocks.isEmpty()) return null
        val results = ConcurrentHashMap<Int, ByteArray>()
        val remaining = AtomicInteger(blocks.size)
        val deadline = System.currentTimeMillis() + 20_000L
        val succeeded = java.util.concurrent.atomic.AtomicInteger(0)

        val threads = peers.mapIndexed { peerIndex, peer ->
            Thread({
                // 关键优化：优先复用已握手/已 unchoke 的持久连接，
                // 避免“每片都重新 TCP + handshake + 等 unchoke”导致的零速度现象。
                val borrowed = borrowWire(peer) ?: return@Thread
                val lock = borrowed.first
                val wire = borrowed.second
                var healthy = false
                try {
                    val assigned = blocks.filterIndexed { i, _ -> i % peers.size == peerIndex }
                    var cursor = 0
                    val pending = HashSet<Int>()
                    fun pump() {
                        while (pending.size < PIPELINE && cursor < assigned.size) {
                            val off = assigned[cursor]
                            val len = minOf(BLOCK, size - off)
                            wire.sendRequest(index, off, len)
                            pending.add(off)
                            cursor++
                        }
                    }
                    pump()
                    while (pending.isNotEmpty() && System.currentTimeMillis() < deadline) {
                        val msg = wire.readMessage()
                        if (msg == null) {
                            healthy = false
                            return@Thread
                        }
                        if (msg.id != 7) continue
                        if (readIntBE(msg.payload, 0) != index) continue
                        val begin = readIntBE(msg.payload, 4)
                        val len = msg.payload.size - 8
                        if (begin < 0 || begin + len > size || len <= 0) continue
                        val chunk = msg.payload.copyOfRange(8, 8 + len)
                        if (results.putIfAbsent(begin, chunk) == null && index !in quarantinedPieces) {
                            // 立即登记为"部分可用"，播放器可以不等整片校验
                            partialBlocks.getOrPut(index) { ConcurrentHashMap<Int, ByteArray>() }[begin] = chunk
                            remaining.decrementAndGet()
                            pending.remove(begin)
                            pump()
                        }
                    }
                    healthy = remaining.get() <= 0
                } catch (_: Throwable) {
                    healthy = false
                } finally {
                    if (healthy) {
                        markPeerSuccess(peer)
                        succeeded.incrementAndGet()
                    } else {
                        markPeerFailure(peer)
                    }
                    returnWire(lock, peer, healthy)
                }
            }, "bt-piece-" + index + "-" + peerIndex).apply { isDaemon = true; start() }
        }
        threads.forEach { runCatching { it.join(maxOf(1L, deadline - System.currentTimeMillis())) } }
        if (remaining.get() > 0) {
            return null
        }
        return assembleBlocks(size, results)
    }

    // ==================== 持久 Peer 会话池 ====================

    private val peerLocks = ConcurrentHashMap<String, java.util.concurrent.locks.ReentrantLock>()
    private val peerWires = ConcurrentHashMap<String, BtWire>()

    private fun lockFor(peer: PeerAddr) =
        peerLocks.getOrPut(peer.toString()) { java.util.concurrent.locks.ReentrantLock() }

    /** 借出一个已握手、已 unchoke 的连接；没有则新建。持锁保证同一 peer 不被并发抢用。 */
    private fun borrowWire(peer: PeerAddr): Pair<java.util.concurrent.locks.ReentrantLock, BtWire>? {
        val lock = lockFor(peer)
        if (!lock.tryLock(400, java.util.concurrent.TimeUnit.MILLISECONDS)) return null
        try {
            peerWires[peer.toString()]?.let { return lock to it }
            val wire = BtWire(peer, plan.infoHash)
            if (!wire.connect(3500) || !wire.handshake()) {
                runCatching { wire.close() }
                lock.unlock()
                return null
            }
            wire.sendInterested()
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < 3500L) {
                val msg = wire.readMessage() ?: break
                if (msg.id == 1) {
                    peerWires[peer.toString()] = wire
                    return lock to wire
                }
            }
            runCatching { wire.close() }
            lock.unlock()
            return null
        } catch (_: Throwable) {
            if (lock.isHeldByCurrentThread) lock.unlock()
            return null
        }
    }

    private fun returnWire(lock: java.util.concurrent.locks.ReentrantLock, peer: PeerAddr, healthy: Boolean) {
        if (!healthy) peerWires.remove(peer.toString())?.let { runCatching { it.close() } }
        if (lock.isHeldByCurrentThread) lock.unlock()
    }

    /** 停止下载时释放所有持久连接。 */
    fun closeSessions() {
        peerWires.values.forEach { runCatching { it.close() } }
        peerWires.clear()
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
                // 先等 unchoke：多数客户端在 choke 状态下会丢弃 request
                var unchoked = false
                val chokeStart = System.currentTimeMillis()
                while (!unchoked && System.currentTimeMillis() - chokeStart < 8000L) {
                    val msg = wire.readMessage() ?: return null
                    if (msg.id == 1) unchoked = true
                }
                if (!unchoked) return null

                // 流水线请求：一次预发多个块，减少往返时延
                val pipeline = 8
                var nextRequest = 0
                val pending = HashSet<Int>()
                fun pump() {
                    while (pending.size < pipeline && nextRequest < size) {
                        val len = minOf(BLOCK, size - nextRequest)
                        wire.sendRequest(index, nextRequest, len)
                        pending.add(nextRequest)
                        nextRequest += len
                    }
                }
                pump()
                val deadline = System.currentTimeMillis() + 20_000L
                while (offset < size && System.currentTimeMillis() < deadline) {
                    val msg = wire.readMessage() ?: return null
                    if (msg.id != 7) continue
                    val pieceIndex = readIntBE(msg.payload, 0)
                    val begin = readIntBE(msg.payload, 4)
                    if (pieceIndex != index) continue
                    val dataLen = msg.payload.size - 8
                    if (begin < 0 || begin + dataLen > size) continue
                    pending.remove(begin)
                    if (begin >= offset) {
                        System.arraycopy(msg.payload, 8, out, begin, dataLen)
                        offset = maxOf(offset, begin + dataLen)
                    } else {
                        val delta = offset - begin
                        if (delta < dataLen) {
                            System.arraycopy(msg.payload, 8 + delta, out, offset, dataLen - delta)
                            offset += dataLen - delta
                        }
                    }
                    pump()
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
                    RandomAccessFile(target, "rw").also { r ->
                        // 一次性预分配（稀疏文件），减少文件反复增长带来的碎片与元数据写入
                        runCatching { if (r.length() != file.length) r.setLength(file.length) }
                    }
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
        // 整片未校验时，先尝试用已到达的块拼出这段数据（边下边播的关键优化）
        if (!synchronized(lock) { rangeVerified(global, global + length) }) return readPartial(global, length)
        if (streamingOnly) return readFromCache(global, length)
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
