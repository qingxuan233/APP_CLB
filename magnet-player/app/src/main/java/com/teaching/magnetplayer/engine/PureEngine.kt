package com.teaching.magnetplayer.engine

import android.content.Context
import com.teaching.magnetplayer.p2p.MagnetMetadata
import com.teaching.magnetplayer.p2p.PeerAddr
import com.teaching.magnetplayer.p2p.PieceDownloader
import com.teaching.magnetplayer.p2p.PlanFile
import com.teaching.magnetplayer.p2p.PlanParser
import com.teaching.magnetplayer.p2p.RangeStreamServer
import com.teaching.magnetplayer.p2p.TorrentPlan
import com.teaching.magnetplayer.util.TorrentParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 内置开源 BT 内核：Tracker + DHT 解析磁力，按播放头优先级顺序下载，
 * 通过本机 HTTP 206 服务实现**边下边播**（不依赖迅雷 SDK 与原生库，覆盖全部 ABI）。
 */
class PureEngine(private val context: Context) : TorrentEngine {

    override val id: String = "pure"
    override val displayName: String = "内置 BT 内核（开源）"

    // 注意：Kotlin 按声明顺序初始化属性，被 buildTelemetry() 读取的字段必须先声明，
    // 否则构造期会拿到 null 并直接崩溃（v2.3.0~v2.8.0 启动闪退的根因）。
    private val traces = ArrayDeque<String>()

    private val _telemetry = MutableStateFlow(buildTelemetry())
    override val telemetry: StateFlow<EngineTelemetry> = _telemetry.asStateFlow()

    private val taskSeq = AtomicLong(1000L)
    private val runtimes = ConcurrentHashMap<Long, Runtime>()
    private val peerCache = ConcurrentHashMap<String, List<PeerAddr>>()
    private val lastPeerFetch = ConcurrentHashMap<String, Long>()
    private val trackerCache = ConcurrentHashMap<String, List<String>>()

    private class Runtime(
        val plan: TorrentPlan,
        val downloader: PieceDownloader,
        val saveDir: File,
    )

    private val streamServer = RangeStreamServer { taskId, fileIndex ->
        val rt = runtimes[taskId] ?: return@RangeStreamServer null
        val file = rt.plan.files.firstOrNull { it.index == fileIndex } ?: return@RangeStreamServer null
        object : RangeStreamServer.StreamSource {
            override val length: Long = file.length
            override fun read(offset: Long, length: Int): ByteArray? {
                val global = rt.downloader.fileToGlobal(file, offset)
                if (!rt.downloader.awaitReady(global, length.toLong(), 20_000L)) return null
                return rt.downloader.readVerified(file, offset, length)
            }
            override fun seek(offset: Long) {
                rt.downloader.setPlayhead(rt.downloader.fileToGlobal(file, offset.coerceAtLeast(0L)))
            }
        }
    }

    private fun trace(line: String) {
        synchronized(traces) {
            if (traces.size >= 30) traces.removeFirst()
            traces.addLast(line)
        }
        _telemetry.value = buildTelemetry()
    }

    private fun buildTelemetry(): EngineTelemetry {
        val t = runCatching { synchronized(traces) { traces.toList().reversed() } }.getOrDefault(emptyList())
        return EngineTelemetry(
            engineId = id,
            engineName = displayName,
            sdkVersion = "builtin-bt/1.1(streaming)",
            nativeAvailable = true,
            dexAvailable = true,
            initialized = true,
            lastInitError = null,
            speedLimitKiB = 0,
            metrics = emptyList(),
            recentTraces = t,
        )
    }

    override fun isAvailable(): Boolean = true
    override suspend fun init(): Boolean = true

    override suspend fun selfCheck(): List<SelfCheckItem> = listOf(
        SelfCheckItem("内置 BT 内核（全 ABI）", true, "无需原生库"),
        SelfCheckItem("磁力元数据（BEP-9）", true, "Tracker + DHT + ut_metadata，SHA-1 校验"),
        SelfCheckItem("播放头优先调度", true, "按播放位置优先下载前方 24 片"),
        SelfCheckItem("边下边播（HTTP 206）", true, "本机流服务，未就绪时阻塞等待"),
    )

    override suspend fun resolveTorrent(torrentPath: String): TorrentMeta? = withContext(Dispatchers.IO) {
        val plan = PlanParser.fromFile(File(torrentPath)) ?: return@withContext null
        toMeta(plan)
    }

    private fun toMeta(plan: TorrentPlan): TorrentMeta = TorrentMeta(
        infoHash = plan.infoHash.joinToString("") { String.format("%02X", it) },
        name = plan.name,
        multiFile = plan.files.size > 1,
        baseFolder = if (plan.files.size > 1) plan.name else null,
        files = plan.files.map { f ->
            TorrentFileEntry(
                index = f.index,
                name = f.name,
                size = f.length,
                subPath = f.path.substringBeforeLast('/', ""),
            )
        },
    )

    override suspend fun resolveMagnet(
        magnet: String,
        metaDir: String,
        progress: ((String) -> Unit)?,
    ): Result<TorrentResolveResult> = withContext(Dispatchers.IO) {
        try {
            val parsed = TorrentParser.parseMagnet(magnet)
                ?: return@withContext Result.failure(IllegalArgumentException("不是合法的磁力链接"))
            val hashHex = parsed.infoHash
                ?: return@withContext Result.failure(IllegalArgumentException("磁力链接缺少有效的 infoHash"))
            val infoHash = hexToBytes(hashHex)

            // 无 tracker 的磁力（只有 btih）必须补公共 tracker，否则只能靠 DHT
            val effectiveTrackers = com.teaching.magnetplayer.p2p.PublicTrackers.merge(parsed.trackers)
            progress?.invoke("内置内核：正在通过 Tracker / DHT 寻找 Peer（${effectiveTrackers.size} 个 tracker）…")
            val info = MagnetMetadata.resolve(infoHash, effectiveTrackers, 90_000L) { msg -> progress?.invoke(msg) }
                ?: return@withContext Result.failure(
                    IllegalStateException("90 秒内未获取种子元数据：Tracker 与 DHT 均无可用 Peer（可能无人做种或网络阻断）")
                )
            val plan = PlanParser.fromInfoBytes(info)
                ?: return@withContext Result.failure(IllegalStateException("种子元数据结构无效"))

            val dir = File(metaDir).apply { mkdirs() }
            val target = File(dir, "$hashHex.torrent")
            // 写入完整 torrent（含 announce-list）：重启后仍能找到 peer
            target.writeBytes(PlanParser.buildTorrent(info, parsed.trackers))
            trackerCache[hashHex] = effectiveTrackers
            peerCache[hashHex] = MagnetMetadata.gatherPeers(infoHash, effectiveTrackers, 8_000L)
            trace("resolveMagnet OK: ${plan.files.size} files, peers=${peerCache[hashHex]?.size}")
            Result.success(TorrentResolveResult(meta = toMeta(plan), torrentPath = target.absolutePath, displayName = plan.name))
        } catch (t: Throwable) {
            trace("resolveMagnet ERR: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
            Result.failure(t)
        }
    }

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** 按设备堆上限自适应：取堆的 1/4，限制在 48MB~256MB。 */
    private fun streamCapBytes(): Long {
        val maxHeap = java.lang.Runtime.getRuntime().maxMemory()   // 注意：本类内有嵌套 Runtime 类，需全限定名
        return (maxHeap / 4).coerceIn(48L * 1024 * 1024, 256L * 1024 * 1024)
    }

    /** 播放结束时释放内存缓存（播放完即清理）。 */
    override fun releaseStreaming(taskId: Long) {
        runtimes[taskId]?.downloader?.releaseCache()
        trace("releaseStreaming taskId=$taskId")
    }

    override suspend fun addTorrent(torrentPath: String, saveDir: String, fileIndexes: IntArray?, streamingOnly: Boolean): Long =
        withContext(Dispatchers.IO) {
            val plan = PlanParser.fromFile(File(torrentPath)) ?: return@withContext -1L
            val selected = fileIndexes?.filter { it >= 0 }?.toSet() ?: plan.files.map { it.index }.toSet()
            val dir = File(saveDir).apply { mkdirs() }
            val hashHex = plan.infoHash.joinToString("") { String.format("%02X", it) }
            val downloader = PieceDownloader(plan, dir, selected, { refreshPeers(hashHex, plan) }, streamingOnly, streamCapBytes())
            val taskId = taskSeq.incrementAndGet()
            runtimes[taskId] = Runtime(plan, downloader, dir)
            downloader.setSpeedLimit(speedLimitBytesPerSec)
            downloader.start()
            streamServer.ensureStarted()
            trace("addTorrent taskId=$taskId files=${selected.size}/${plan.files.size} stream=ready")
            taskId
        }

    /** 进程重启后重建任务：按已有 torrent 与保存目录恢复，磁盘数据由 verifyFromDisk 复用。 */
    override suspend fun restore(taskId: Long, torrentPath: String, saveDir: String, fileIndexes: IntArray?): Boolean =
        withContext(Dispatchers.IO) {
            if (runtimes.containsKey(taskId)) return@withContext true
            val file = File(torrentPath)
            if (!file.exists()) return@withContext false
            val plan = PlanParser.fromFile(file) ?: return@withContext false
            val selected = fileIndexes?.filter { it >= 0 }?.toSet() ?: plan.files.map { it.index }.toSet()
            val dir = File(saveDir).apply { mkdirs() }
            val hashHex = plan.infoHash.joinToString("") { String.format("%02X", it) }
            val trackers = PlanParser.trackersFrom(file)
            trackerCache[hashHex] = com.teaching.magnetplayer.p2p.PublicTrackers.merge(trackers)
            val downloader = PieceDownloader(plan, dir, selected, { refreshPeers(hashHex, plan) }, false)
            runtimes[taskId] = Runtime(plan, downloader, dir)
            downloader.start()
            streamServer.ensureStarted()
            trace("restore taskId=$taskId files=${selected.size}/${plan.files.size} trackers=${trackers.size}")
            true
        }

    override suspend fun addMagnet(magnet: String, saveDir: String, fileName: String?): Long = -1L

    override suspend fun addThunder(thunderUrl: String, saveDir: String, fileName: String?): Long = -1L

    private fun refreshPeers(hashHex: String, plan: TorrentPlan): List<PeerAddr> {
        val cached = peerCache[hashHex].orEmpty()
        val last = lastPeerFetch[hashHex] ?: 0L
        if (System.currentTimeMillis() - last < 45_000L) return cached
        val fresh = runCatching { MagnetMetadata.gatherPeers(plan.infoHash, trackerCache[hashHex].orEmpty(), 10_000L) }
            .getOrDefault(emptyList())
        // 无论成功与否都记录时间，避免 worker 反复触发 DHT 查询（参考 libtorrent 的 peer 重连节流）
        lastPeerFetch[hashHex] = System.currentTimeMillis()
        if (fresh.isNotEmpty()) {
            peerCache[hashHex] = fresh
            trace("peer refill $hashHex -> ${fresh.size}")
        }
        return fresh.ifEmpty { cached }
    }

    override fun snapshot(taskId: Long): TaskSnapshot {
        val rt = runtimes[taskId] ?: return TaskSnapshot(taskId, TaskState.UNKNOWN, 0, 0, 0, -1)
        val d = rt.downloader
        val total = rt.plan.files.filter { it.index in selectedFilesOf(rt) }.sumOf { it.length }
        val state = when {
            d.finished -> TaskState.SUCCESS
            d.lastError != null -> TaskState.FAILED
            else -> TaskState.RUNNING
        }
        return TaskSnapshot(
            taskId = taskId,
            state = state,
            downloaded = d.downloadedBytes,
            total = total,
            speed = d.currentSpeed,
            errorCode = if (state == TaskState.FAILED) -1 else 0,
        )
    }

    private fun selectedFilesOf(rt: Runtime): Set<Int> {
        val pieces = rt.downloader.pieceTargets
        if (pieces.isEmpty()) return rt.plan.files.map { it.index }.toSet()
        return rt.plan.files.filter { f ->
            val first = (f.offset / rt.plan.pieceLength).toInt()
            val last = ((f.offset + f.length - 1) / rt.plan.pieceLength).toInt()
            pieces.any { it in first..last }
        }.map { it.index }.toSet()
    }

    override fun subFiles(taskId: Long): List<TorrentFileEntry> {
        val rt = runtimes[taskId] ?: return emptyList()
        return rt.plan.files.map {
            TorrentFileEntry(index = it.index, name = it.name, size = it.length, subPath = it.path.substringBeforeLast('/', ""))
        }
    }

    /** 把本地文件路径映射到某个任务的具体文件，返回边下边播地址。 */
    override fun localUrl(filePath: String): String? {
        val normalized = runCatching { File(filePath).absolutePath }.getOrDefault(filePath)
        for ((taskId, rt) in runtimes) {
            val file = rt.plan.files.firstOrNull { f ->
                val candidate = File(rt.saveDir, if (rt.plan.files.size == 1) f.name else f.path)
                runCatching { candidate.absolutePath }.getOrDefault(candidate.path) == normalized || candidate.name == File(normalized).name
            } ?: continue
            val url = streamServer.streamUrl(taskId, file.index)
            trace("localUrl -> $url (${file.name})")
            return url
        }
        return null
    }

    override fun prioritizeSubTask(taskId: Long, fileIndex: Int) {
        val rt = runtimes[taskId] ?: return
        val file = rt.plan.files.firstOrNull { it.index == fileIndex } ?: return
        rt.downloader.setPlayhead(file.offset)
        rt.downloader.start()
    }

    @Volatile
    private var speedLimitBytesPerSec: Long = 0L

    override fun setSpeedLimit(downloadKiB: Int) {
        speedLimitBytesPerSec = downloadKiB.toLong().coerceAtLeast(0L) * 1024L
        runtimes.values.forEach { it.downloader.setSpeedLimit(speedLimitBytesPerSec) }
        trace("speedLimit = ${if (downloadKiB <= 0) "不限速" else "${downloadKiB} KiB/s"}")
    }

    override fun pause(taskId: Long) {
        runtimes[taskId]?.downloader?.stop()
    }

    override fun resume(taskId: Long) {
        runtimes[taskId]?.downloader?.start()
    }

    override fun remove(taskId: Long, saveDir: String?) {
        runtimes.remove(taskId)?.downloader?.stop()
    }

    companion object { const val ID = "pure" }
}
