package com.teaching.magnetplayer.engine

import android.content.Context
import com.teaching.magnetplayer.p2p.MagnetMetadata
import com.teaching.magnetplayer.p2p.PeerAddr
import com.teaching.magnetplayer.p2p.PlanParser
import com.teaching.magnetplayer.p2p.PieceDownloader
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
 * 内置开源 BT 内核：不依赖任何闭源 SDK 与原生库，覆盖全部 ABI。
 *
 * 能力边界（如实说明）：
 * - 磁力元数据：Tracker + DHT + ut_metadata(BEP-9) 获取，并以 SHA-1 校验 infoHash；
 * - 下载：按 piece 顺序串行请求、逐片 SHA-1 校验后落盘（单连接，速度不追求极致）；
 * - 播放：下载完成后由播放器直接读取本地文件（不做边下边播）。
 */
class PureEngine(private val context: Context) : TorrentEngine {

    override val id: String = "pure"
    override val displayName: String = "内置 BT 内核（开源）"

    private val _telemetry = MutableStateFlow(buildTelemetry())
    override val telemetry: StateFlow<EngineTelemetry> = _telemetry.asStateFlow()

    private val nextTaskId = AtomicLong(1000L)
    private val runtimes = ConcurrentHashMap<Long, Runtime>()
    private val peerCache = ConcurrentHashMap<String, List<PeerAddr>>()
    private val trackerCache = ConcurrentHashMap<String, List<String>>()
    private val traces = ArrayDeque<String>()

    private class Runtime(
        val plan: com.teaching.magnetplayer.p2p.TorrentPlan,
        val downloader: PieceDownloader,
    )

    private fun trace(line: String) {
        synchronized(traces) {
            if (traces.size >= 30) traces.removeFirst()
            traces.addLast(line)
        }
        _telemetry.value = buildTelemetry()
    }

    private fun buildTelemetry(): EngineTelemetry {
        val t = synchronized(traces) { traces.toList().reversed() }
        return EngineTelemetry(
            engineId = id,
            engineName = displayName,
            sdkVersion = "builtin-bt/1.0",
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
        SelfCheckItem("内置 BT 内核（全 ABI）", true, "无需原生库，可替代迅雷 SDK"),
        SelfCheckItem("磁力元数据（BEP-9）", true, "Tracker + DHT 获取 info 字典并校验 SHA-1"),
        SelfCheckItem("顺序下载与校验", true, "逐 piece SHA-1 校验后落盘"),
        SelfCheckItem("边下边播", false, "当前版本需下载完成后播放"),
    )

    // ==================== 元数据解析 ====================

    override suspend fun resolveTorrent(torrentPath: String): TorrentMeta? = withContext(Dispatchers.IO) {
        val plan = PlanParser.fromFile(File(torrentPath)) ?: return@withContext null
        toMeta(plan)
    }

    private fun toMeta(plan: com.teaching.magnetplayer.p2p.TorrentPlan): TorrentMeta = TorrentMeta(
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

            progress?.invoke("内置内核：正在通过 Tracker / DHT 寻找 Peer…")
            val info = MagnetMetadata.resolve(infoHash, parsed.trackers, 90_000L) { msg ->
                progress?.invoke(msg)
            } ?: return@withContext Result.failure(
                IllegalStateException("未能在 90 秒内获取种子元数据：Tracker 与 DHT 均无可用 Peer（可能无人做种或网络阻断 UDP/HTTP）")
            )

            val plan = PlanParser.fromInfoBytes(info)
                ?: return@withContext Result.failure(IllegalStateException("种子元数据结构无效"))

            val dir = File(metaDir).apply { mkdirs() }
            val target = File(dir, "$hashHex.torrent")
            target.writeBytes(info)
            trackerCache[hashHex] = parsed.trackers

            trace("resolveMagnet OK: ${plan.files.size} files, hash=$hashHex")
            Result.success(
                TorrentResolveResult(
                    meta = toMeta(plan),
                    torrentPath = target.absolutePath,
                    displayName = plan.name,
                )
            )
        } catch (t: Throwable) {
            trace("resolveMagnet ERR: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
            Result.failure(t)
        }
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // ==================== 任务 ====================

    override suspend fun addTorrent(torrentPath: String, saveDir: String, fileIndexes: IntArray?): Long =
        withContext(Dispatchers.IO) {
            val plan = PlanParser.fromFile(File(torrentPath)) ?: return@withContext -1L
            val selected = fileIndexes?.filter { it >= 0 }?.toSet() ?: plan.files.map { it.index }.toSet()
            val dir = File(saveDir).apply { mkdirs() }
            val hashHex = plan.infoHash.joinToString("") { String.format("%02X", it) }
            val downloader = PieceDownloader(plan, dir, selected) { refreshPeers(hashHex, plan) }
            val taskId = nextTaskId.incrementAndGet()
            runtimes[taskId] = Runtime(plan, downloader)
            downloader.start()
            trace("addTorrent taskId=$taskId selected=${selected.size}/${plan.files.size}")
            taskId
        }

    override suspend fun addMagnet(magnet: String, saveDir: String, fileName: String?): Long = -1L

    override suspend fun addThunder(thunderUrl: String, saveDir: String, fileName: String?): Long = -1L

    private fun refreshPeers(hashHex: String, plan: com.teaching.magnetplayer.p2p.TorrentPlan): List<PeerAddr> {
        val cached = peerCache[hashHex]
        if (!cached.isNullOrEmpty() && System.currentTimeMillis() - lastPeerFetch[hashHex].let { it ?: 0L } < 60_000L) {
            return cached
        }
        val trackers = trackerCache[hashHex].orEmpty()
        val fresh = runCatching { MagnetMetadata.gatherPeers(plan.infoHash, trackers, 20_000L) }.getOrDefault(emptyList())
        if (fresh.isNotEmpty()) {
            peerCache[hashHex] = fresh
            lastPeerFetch[hashHex] = System.currentTimeMillis()
            trace("peer refill $hashHex -> ${fresh.size}")
        }
        return fresh
    }

    private val lastPeerFetch = ConcurrentHashMap<String, Long>()

    override fun snapshot(taskId: Long): TaskSnapshot {
        val rt = runtimes[taskId] ?: return TaskSnapshot(taskId, TaskState.UNKNOWN, 0, 0, 0, -1)
        val d = rt.downloader
        val total = rt.plan.files.filter { it.index in selectedFor(taskId) }.sumOf { it.length }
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

    private fun selectedFor(taskId: Long): Set<Int> {
        val rt = runtimes[taskId] ?: return emptySet()
        return rt.downloader.pieceTargets.map { idx ->
            rt.plan.files.firstOrNull { f ->
                val pieceStart = idx.toLong() * rt.plan.pieceLength
                f.offset <= pieceStart + rt.plan.pieceLength - 1 && f.offset + f.length - 1 >= pieceStart
            }?.index
        }.filterNotNull().toSet()
    }

    override fun subFiles(taskId: Long): List<TorrentFileEntry> {
        val rt = runtimes[taskId] ?: return emptyList()
        return rt.plan.files.map { f ->
            TorrentFileEntry(index = f.index, name = f.name, size = f.length, subPath = f.path.substringBeforeLast('/', ""))
        }
    }

    override fun localUrl(filePath: String): String? = null

    override fun prioritizeSubTask(taskId: Long, fileIndex: Int) = Unit

    override fun setSpeedLimit(downloadKiB: Int) = Unit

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
