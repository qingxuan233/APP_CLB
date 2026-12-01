package com.teaching.magnetplayer.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sin

/**
 * 演示/离线内核：
 * - 使用内嵌 LocalStreamServer 提供 127.0.0.1 HTTP Range 本地视频流（asset demo.mp4），
 *   在无网或 64 位设备上也能完整验证边下边播、快进/快退与倍速播放；
 * - 完整仿真磁力解析、多文件种子与分流带宽构成。
 */
class MockEngine(private val context: Context? = null) : TorrentEngine {

    override val id: String = "mock"
    override val displayName: String = "演示内核（本地流）"

    private val localServer: LocalStreamServer? = context?.let { ctx ->
        LocalStreamServer { runCatching { LocalStreamServer.prepareAssetDemoFile(ctx) }.getOrNull() }
    }

    private data class MockTask(
        val id: Long,
        val totalSize: Long,
        val files: List<TorrentFileEntry>,
        var downloaded: Long = 0L,
        var state: TaskState = TaskState.RUNNING,
        var lastTickMs: Long = System.currentTimeMillis(),
        var errorCode: Int = 0,
        var priorityIndex: Int = 0,
    )

    private val counter = AtomicLong(1000)
    private val tasks = ConcurrentHashMap<Long, MockTask>()
    private val metricsMap = ConcurrentHashMap<String, SdkCallMetric>()
    private val traceRing = ArrayDeque<String>(24)

    @Volatile
    private var speedLimitKiB: Int = 0

    private val _telemetry = MutableStateFlow(buildTelemetry())
    override val telemetry: StateFlow<EngineTelemetry> = _telemetry.asStateFlow()

    override fun isAvailable(): Boolean = true

    override suspend fun selfCheck(): List<SelfCheckItem> = listOf(
        SelfCheckItem("演示内核可用", true, "本地流 + 内置 demo 片段"),
        SelfCheckItem("本地流服务器", true, localUrl("demo.mp4").orEmpty().ifBlank { "未启动（首次播放时启动）" }),
    )

    override suspend fun init(): Boolean {
        context?.let { ctx ->
            runCatching {
                LocalStreamServer.prepareAssetDemoFile(ctx)
                localServer?.ensureStarted()
            }
        }
        recordCall("init", 2, true, "MockEngine + 本地 Range 服务器就绪")
        return true
    }

    override suspend fun resolveTorrent(torrentPath: String): TorrentMeta {
        recordCall("getTorrentInfo", 10, true, "解析演示种子: ${File(torrentPath).name}")
        return TorrentMeta(
            infoHash = "7B5E8A9C3D1F2048E6A1C4B9D0F8E7A65C4B3A21",
            name = "BigBuckBunny_720p_演示合集",
            multiFile = true,
            baseFolder = "BigBuckBunny_Collection",
            files = defaultMockFiles(),
        )
    }

    override suspend fun resolveMagnet(
        magnet: String,
        metaDir: String,
        progress: ((String) -> Unit)?,
    ): Result<TorrentResolveResult> {
        progress?.invoke("演示内核：正在生成示例种子元数据…")
        val parsed = com.teaching.magnetplayer.util.TorrentParser.parseMagnet(magnet)
        val name = parsed?.displayName?.takeIf { it.isNotBlank() }
            ?: parsed?.infoHash?.take(12)?.takeIf { it.isNotBlank() }
            ?: "Demo_Stream"
        val files = listOf(
            TorrentFileEntry(0, "${name}_1080p.mp4", 42_000_000L),
            TorrentFileEntry(1, "${name}_720p.mkv", 18_500_000L),
            TorrentFileEntry(2, "README_Metadata.txt", 2_048L),
        )
        recordCall("getTorrentInfo", 8, true, "演示磁力解析：$name")
        val meta = TorrentMeta(
            infoHash = parsed?.infoHash ?: "MOCKINFO",
            name = name,
            multiFile = true,
            baseFolder = name,
            files = files,
        )
        return Result.success(
            TorrentResolveResult(meta = meta, torrentPath = File(metaDir, "$name.torrent").absolutePath, displayName = name)
        )
    }

    override suspend fun addTorrent(torrentPath: String, saveDir: String, fileIndexes: IntArray?, streamingOnly: Boolean): Long {
        val selected = fileIndexes?.toSet()
        val files = defaultMockFiles().map {
            if (selected == null || selected.isEmpty()) it else it.copy(isSelected = it.index in selected)
        }
        return createMockTask("addTorrentTask", files)
    }

    override suspend fun addMagnet(magnet: String, saveDir: String, fileName: String?): Long {
        val base = fileName?.takeIf { it.isNotBlank() } ?: "Demo_Stream"
        val files = listOf(
            TorrentFileEntry(0, "${base}_720p.mp4", 42_000_000L),
            TorrentFileEntry(1, "${base}_花絮.mkv", 18_500_000L),
            TorrentFileEntry(2, "README_Metadata.txt", 2_048L),
        )
        return createMockTask("addMagentTask", files)
    }

    override suspend fun addThunder(thunderUrl: String, saveDir: String, fileName: String?): Long =
        createMockTask("addThunderTask", defaultMockFiles())

    private fun createMockTask(method: String, files: List<TorrentFileEntry>): Long {
        val id = counter.incrementAndGet()
        val total = files.filter { it.isSelected }.sumOf { it.size }.coerceAtLeast(42_000_000L)
        tasks[id] = MockTask(id = id, totalSize = total, files = files)
        recordCall(method, 6, true, "新建演示任务 #$id")
        return id
    }

    override fun snapshot(taskId: Long): TaskSnapshot {
        val task = tasks[taskId] ?: return TaskSnapshot(taskId, TaskState.UNKNOWN, 0, 0, 0, -1)
        val now = System.currentTimeMillis()
        val dtSec = ((now - task.lastTickMs).coerceIn(0L, 5000L)) / 1000.0
        task.lastTickMs = now

        if (task.state == TaskState.IDLE) task.state = TaskState.RUNNING
        if (task.state != TaskState.RUNNING) {
            return TaskSnapshot(taskId, task.state, task.downloaded, task.totalSize, 0L, task.errorCode)
        }

        val phase = (now / 1000.0) * 0.45
        val rawP2p = (2_100_000 + 850_000 * sin(phase)).toLong().coerceAtLeast(400_000L)
        val rawDcdn = (950_000 + 350_000 * sin(phase + 1.3)).toLong().coerceAtLeast(200_000L)
        val rawOrigin = 420_000L
        val rawP2s = 280_000L
        val rawTotalSpeed = rawP2p + rawDcdn + rawOrigin + rawP2s

        val capBytes = if (speedLimitKiB > 0) speedLimitKiB.toLong() * 1024L else Long.MAX_VALUE
        val scale = if (rawTotalSpeed > capBytes) capBytes.toDouble() / rawTotalSpeed else 1.0

        val totalSpeed = (rawTotalSpeed * scale).toLong()
        val p2p = (rawP2p * scale).toLong()
        val dcdn = (rawDcdn * scale).toLong()
        val origin = (rawOrigin * scale).toLong()
        val p2s = (totalSpeed - p2p - dcdn - origin).coerceAtLeast(0L)

        task.downloaded = (task.downloaded + (totalSpeed * dtSec).toLong()).coerceAtMost(task.totalSize)
        if (task.downloaded >= task.totalSize) {
            task.state = TaskState.SUCCESS
            return TaskSnapshot(taskId, TaskState.SUCCESS, task.totalSize, task.totalSize, 0L, 0, resourceCount = 12)
        }
        recordCall("getTaskInfo", 1, true, null)
        return TaskSnapshot(
            taskId = taskId,
            state = TaskState.RUNNING,
            downloaded = task.downloaded,
            total = task.totalSize,
            speed = totalSpeed,
            errorCode = 0,
            p2pSpeed = p2p,
            p2sSpeed = p2s,
            originSpeed = origin,
            dcdnSpeed = dcdn,
            vipSpeed = 0L,
            resourceCount = 14,
        )
    }

    override fun subFiles(taskId: Long): List<TorrentFileEntry> {
        val task = tasks[taskId] ?: return defaultMockFiles()
        val ratio = if (task.totalSize <= 0) 0.0 else task.downloaded.toDouble() / task.totalSize
        return task.files.map { f ->
            val fileDone = if (f.isSelected) (f.size * ratio).toLong().coerceAtMost(f.size) else 0L
            val fileState = when {
                !f.isSelected -> TaskState.STOPPED
                fileDone >= f.size -> TaskState.SUCCESS
                else -> task.state
            }
            f.copy(downloaded = fileDone, state = fileState)
        }
    }

    override fun localUrl(filePath: String): String {
        val name = File(filePath).name.ifBlank { "demo.mp4" }
        val url = localServer?.streamUrl(name) ?: "http://127.0.0.1:0/demo.mp4"
        recordCall("getLoclUrl", 2, true, "本地 HTTP Range 流: $url")
        return url
    }

    override fun prioritizeSubTask(taskId: Long, fileIndex: Int) {
        tasks[taskId]?.priorityIndex = fileIndex
        recordCall("setSubTaskPrior", 1, true, "任务 #$taskId 子文件 #$fileIndex 设为高优")
    }

    override fun setSpeedLimit(downloadKiB: Int) {
        speedLimitKiB = downloadKiB.coerceAtLeast(0)
        recordCall("setSpeedLimit", 1, true, if (speedLimitKiB == 0) "解除限速" else "限速 $speedLimitKiB KB/s")
    }

    override fun pause(taskId: Long) {
        tasks[taskId]?.let { it.state = TaskState.STOPPED }
        recordCall("stopTask", 1, true, "暂停任务 #$taskId")
    }

    override fun resume(taskId: Long) {
        tasks[taskId]?.let {
            it.errorCode = 0
            it.lastTickMs = System.currentTimeMillis()
            it.state = if (it.downloaded >= it.totalSize) TaskState.SUCCESS else TaskState.RUNNING
        }
        recordCall("startTask", 1, true, "继续任务 #$taskId")
    }

    override fun remove(taskId: Long, saveDir: String?) {
        tasks.remove(taskId)
        recordCall("deleteTask", 1, true, "删除任务 #$taskId")
    }

    fun injectFailure(taskId: Long, code: Int = 9001) {
        tasks[taskId]?.let {
            it.state = TaskState.FAILED
            it.errorCode = code
        }
        recordCall("injectFailure", 0, false, "任务 #$taskId 模拟失败 (code=$code)")
    }

    private fun recordCall(name: String, costMs: Long, ok: Boolean, trace: String?) {
        val now = System.currentTimeMillis()
        metricsMap.compute(name) { _, prev ->
            if (prev == null) SdkCallMetric(name, 1, costMs, costMs, ok, null, now)
            else prev.copy(
                callCount = prev.callCount + 1,
                totalDurationMs = prev.totalDurationMs + costMs,
                lastDurationMs = costMs,
                lastSuccess = ok,
                lastTimestamp = now,
            )
        }
        if (trace != null) {
            synchronized(traceRing) {
                if (traceRing.size >= 24) traceRing.removeFirst()
                traceRing.addLast(trace)
            }
        }
        _telemetry.value = buildTelemetry()
    }

    private fun buildTelemetry(): EngineTelemetry = EngineTelemetry(
        engineId = id,
        engineName = displayName,
        sdkVersion = "LocalRange-2.2",
        nativeAvailable = false,
        dexAvailable = true,
        initialized = true,
        speedLimitKiB = speedLimitKiB,
        metrics = metricsMap.values.sortedByDescending { it.callCount },
        recentTraces = synchronized(traceRing) { traceRing.toList().reversed() },
    )

    private fun defaultMockFiles(): List<TorrentFileEntry> = listOf(
        TorrentFileEntry(0, "Demo_720p_H264.mp4", 42_000_000L),
        TorrentFileEntry(1, "Director_Commentary.mkv", 18_500_000L),
        TorrentFileEntry(2, "Soundtrack_OST.flac", 12_900_000L),
        TorrentFileEntry(3, "README_Metadata.txt", 2_048L),
    )
}
