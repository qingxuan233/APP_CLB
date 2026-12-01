package com.teaching.magnetplayer.engine

import kotlinx.coroutines.flow.StateFlow

enum class TaskState(val label: String) {
    RESOLVING("解析元数据"),
    IDLE("等待中"),
    RUNNING("下载中"),
    SUCCESS("已完成"),
    FAILED("失败"),
    STOPPED("已暂停"),
    UNKNOWN("未知");

    val isActive: Boolean get() = this == RESOLVING || this == IDLE || this == RUNNING

    companion object {
        /** XLConstant.XLTaskStatus: 0 IDLE / 1 RUNNING / 2 SUCCESS / 3 FAILED / 4 STOPPED */
        fun fromCode(code: Int): TaskState = when (code) {
            0 -> IDLE
            1 -> RUNNING
            2 -> SUCCESS
            3 -> FAILED
            4 -> STOPPED
            else -> UNKNOWN
        }
    }
}

enum class EngineMode(val label: String) {
    AUTO("自动（优先迅雷）"),
    PURE("内置 BT 内核（全 ABI）"),
    XUNLEI("强制迅雷 SDK"),
    MOCK("演示内核（本地流）"),
}

data class TorrentFileEntry(
    val index: Int,
    val name: String,
    val size: Long,
    val downloaded: Long = 0L,
    val state: TaskState = TaskState.IDLE,
    val isSelected: Boolean = true,
    /** 种子内的相对子路径（多文件种子可能位于子目录）。 */
    val subPath: String = "",
    val playUrl: String? = null,
)

data class TorrentMeta(
    val infoHash: String?,
    val name: String?,
    val multiFile: Boolean,
    val baseFolder: String?,
    val files: List<TorrentFileEntry>,
)

/** 磁力/种子元数据解析结果（用于“先选文件再下载/播放”的预览流程）。 */
data class TorrentResolveResult(
    val meta: TorrentMeta,
    val torrentPath: String,
    val displayName: String,
)

data class TaskSnapshot(
    val taskId: Long,
    val state: TaskState,
    val downloaded: Long,
    val total: Long,
    val speed: Long,
    val errorCode: Int,
    val fileName: String = "",
    val p2pSpeed: Long = 0L,
    val p2sSpeed: Long = 0L,
    val originSpeed: Long = 0L,
    val dcdnSpeed: Long = 0L,
    val vipSpeed: Long = 0L,
    val resourceCount: Int = 0,
)

data class SdkCallMetric(
    val methodName: String,
    val callCount: Long,
    val totalDurationMs: Long,
    val lastDurationMs: Long,
    val lastSuccess: Boolean,
    val lastError: String? = null,
    val lastTimestamp: Long = 0L,
) {
    val avgDurationMs: Double get() = if (callCount <= 0) 0.0 else totalDurationMs.toDouble() / callCount
}

data class EngineTelemetry(
    val engineId: String,
    val engineName: String,
    val sdkVersion: String,
    val nativeAvailable: Boolean,
    val dexAvailable: Boolean,
    val initialized: Boolean,
    val lastInitError: String? = null,
    val speedLimitKiB: Int,
    val metrics: List<SdkCallMetric>,
    val recentTraces: List<String>,
)

/** 自检项：用于把“为什么用不了”直接讲清楚。 */
data class SelfCheckItem(
    val step: String,
    val ok: Boolean,
    val detail: String = "",
)

/** 下载/串流内核抽象：UI 与业务只依赖此接口。 */
interface TorrentEngine {
    val id: String
    val displayName: String
    val telemetry: StateFlow<EngineTelemetry>

    fun isAvailable(): Boolean
    suspend fun init(): Boolean

    /** 逐项自检：ABI / 原生库 / dex / 初始化 / 接口探针，返回可直接展示的结果列表。 */
    suspend fun selfCheck(): List<SelfCheckItem> = emptyList()

    /** 进程重启后按既有任务重建（磁盘已有数据应复用，不得重下）。返回是否恢复成功。 */
    suspend fun restore(taskId: Long, torrentPath: String, saveDir: String, fileIndexes: IntArray?): Boolean = false

    /** 解析本地 .torrent 文件（SAF 导入场景）。 */
    suspend fun resolveTorrent(torrentPath: String): TorrentMeta?

    /**
     * 解析磁力链接的种子元数据（先下载 .torrent 再解析），
     * 返回失败时给出可读原因，便于 UI 提示。
     */
    suspend fun resolveMagnet(magnet: String, metaDir: String, progress: ((String) -> Unit)? = null): Result<TorrentResolveResult>

    /** streamingOnly = true 时内核应尽量不落盘，只做边下边播（保护闪存寿命）。 */
    suspend fun addTorrent(torrentPath: String, saveDir: String, fileIndexes: IntArray?, streamingOnly: Boolean = false): Long
    suspend fun addMagnet(magnet: String, saveDir: String, fileName: String?): Long
    suspend fun addThunder(thunderUrl: String, saveDir: String, fileName: String?): Long

    fun snapshot(taskId: Long): TaskSnapshot
    fun subFiles(taskId: Long): List<TorrentFileEntry>

    /** 取文件级本地流地址（边下边播）。filePath 必须是种子内文件的完整落盘路径。 */
    fun localUrl(filePath: String): String?

    /** 边下边播优先级：将当前正在播放的文件索引设为高优并触发 DCDN 加速。 */
    fun prioritizeSubTask(taskId: Long, fileIndex: Int)

    /** 限速设置：0 表示不限速，单位 KiB/s。 */
    fun setSpeedLimit(downloadKiB: Int)

    /** 播放结束释放内存缓存（纯内存边下边播模式用；其它内核忽略）。 */
    fun releaseStreaming(taskId: Long) = Unit

    fun pause(taskId: Long)
    fun resume(taskId: Long)
    fun remove(taskId: Long, saveDir: String?)
}
