package com.teaching.magnetplayer.data

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.core.content.ContextCompat
import com.teaching.magnetplayer.engine.EngineHolder
import com.teaching.magnetplayer.engine.EngineMode
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.engine.TorrentEngine
import com.teaching.magnetplayer.engine.TorrentMeta
import com.teaching.magnetplayer.service.DownloadService
import com.teaching.magnetplayer.util.MagnetParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class TorrentPreview(
    val tempFile: File,
    val displayName: String,
    val meta: TorrentMeta,
)

data class PlaybackTarget(
    val url: String,
    val title: String,
    val historyId: Long,
    val resumePositionMs: Long,
    val taskId: Long,
)

sealed interface PlaybackPrepareResult {
    data class Ready(val target: PlaybackTarget) : PlaybackPrepareResult
    data class Error(val message: String) : PlaybackPrepareResult
}

data class BandwidthSample(
    val timestampMs: Long,
    val totalSpeed: Long,
    val p2pSpeed: Long,
    val p2sSpeed: Long,
    val originSpeed: Long,
    val dcdnSpeed: Long,
)

class TaskController(
    private val context: Context,
    private val engineHolder: EngineHolder,
    private val repo: TaskRepository,
    private val settingsRepo: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val promotingTaskIds = ConcurrentHashMap.newKeySet<Long>()

    private val _bandwidthSamples = MutableStateFlow<List<BandwidthSample>>(emptyList())
    val bandwidthSamples: StateFlow<List<BandwidthSample>> = _bandwidthSamples.asStateFlow()

    val activeEngine: StateFlow<TorrentEngine> get() = engineHolder.activeEngine
    val engineMode: StateFlow<EngineMode> get() = engineHolder.mode

    init {
        scope.launch {
            settingsRepo.settings.collectLatest { s ->
                engineHolder.setMode(s.engineMode)
                engineHolder.current().setSpeedLimit(s.maxDownloadSpeedKiB)
            }
        }
    }

    private fun engine(): TorrentEngine = engineHolder.current()

    fun observeTasks(): Flow<List<TaskEntity>> = repo.observeTasks()
    fun observeTaskFiles(taskId: Long): Flow<List<TaskFileEntity>> = repo.observeTaskFiles(taskId)
    fun observeHistory(): Flow<List<HistoryEntity>> = repo.observeHistory()

    fun downloadDir(): File =
        (context.getExternalFilesDir("downloads") ?: File(context.filesDir, "downloads")).apply { mkdirs() }

    private fun torrentMetaDir(): File =
        File(context.externalCacheDir ?: context.cacheDir, "torrents").apply { mkdirs() }

    private fun sanitizeFolder(raw: String): String =
        raw.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "task_${System.currentTimeMillis()}" }

    suspend fun initEngine(): Boolean = engine().init()

    fun isUsingMeteredNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** 先行解析 .torrent，供用户勾选子文件后再创建任务。 */
    suspend fun previewTorrent(uri: Uri): Result<TorrentPreview> = withContext(Dispatchers.IO) {
        try {
            val target = File(torrentMetaDir(), "import_${System.currentTimeMillis()}.torrent")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选种子文件"))
            val eng = engine()
            if (!eng.init()) {
                return@withContext Result.failure(
                    IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败")
                )
            }
            val meta = eng.resolveTorrent(target.absolutePath)
                ?: return@withContext Result.failure(IllegalStateException("种子解析失败（文件损坏或格式无效）"))
            Result.success(
                TorrentPreview(
                    tempFile = target,
                    displayName = meta.name ?: meta.baseFolder ?: target.nameWithoutExtension,
                    meta = meta,
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun createTorrentTask(preview: TorrentPreview, selectedIndexes: IntArray): Result<TaskEntity> =
        withContext(Dispatchers.IO) {
            try {
                val eng = engine()
                if (!eng.init()) {
                    return@withContext Result.failure(
                        IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败")
                    )
                }
                val folderName = sanitizeFolder(
                    preview.meta.baseFolder?.takeIf { preview.meta.multiFile && it.isNotBlank() }
                        ?: preview.meta.files.firstOrNull()?.name?.substringBeforeLast('.')
                        ?: preview.displayName
                )
                val taskSaveDir = File(downloadDir(), folderName).apply { mkdirs() }
                val indexes = if (selectedIndexes.isEmpty()) {
                    preview.meta.files.map { it.index }.toIntArray()
                } else {
                    selectedIndexes
                }
                val engineTaskId = eng.addTorrent(preview.tempFile.absolutePath, taskSaveDir.absolutePath + "/", indexes)
                if (engineTaskId <= 0) {
                    return@withContext Result.failure(IllegalStateException("创建种子任务失败（taskId=$engineTaskId）"))
                }
                val selectedSet = indexes.toSet()
                val selectedFiles = preview.meta.files.map { it.copy(isSelected = it.index in selectedSet) }
                val totalSelectedSize = selectedFiles.filter { it.isSelected }.sumOf { it.size }
                val primaryFile = selectedFiles.firstOrNull { it.isSelected && MagnetParser.isPlayableMedia(it.name) }
                    ?: selectedFiles.firstOrNull { it.isSelected }

                val entity = TaskEntity(
                    engineTaskId = engineTaskId,
                    engine = eng.id,
                    source = preview.tempFile.absolutePath,
                    torrentPath = preview.tempFile.absolutePath,
                    stage = "BT",
                    infoHash = preview.meta.infoHash.orEmpty(),
                    name = preview.displayName,
                    fileName = primaryFile?.name.orEmpty(),
                    saveDir = taskSaveDir.absolutePath,
                    state = TaskState.RUNNING.name,
                    downloaded = 0L,
                    total = totalSelectedSize,
                    speed = 0L,
                    createdAt = System.currentTimeMillis(),
                )
                val id = repo.insertTask(entity)
                repo.upsertFiles(id, selectedFiles)
                startService()
                Result.success(entity.copy(id = id))
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun createLinkTask(rawLink: String): Result<TaskEntity> = withContext(Dispatchers.IO) {
        try {
            val link = MagnetParser.extractLink(rawLink) ?: rawLink.trim()
            if (!MagnetParser.isSupportedLink(link)) {
                return@withContext Result.failure(IllegalArgumentException("请输入合法的 magnet:? 或 thunder:// 链接"))
            }
            val existing = repo.findTaskBySource(link)
            if (existing != null) {
                return@withContext Result.failure(IllegalStateException("任务已存在：${existing.name}"))
            }

            val eng = engine()
            if (!eng.init()) {
                return@withContext Result.failure(
                    IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败")
                )
            }
            val isThunder = MagnetParser.isThunder(link)
            val isRealMagnet = !isThunder && eng.id != "mock"
            val hash = MagnetParser.infoHash(link).orEmpty()
            val displayName = if (isThunder) {
                MagnetParser.decodeThunderUrl(link)?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "迅雷任务"
            } else {
                MagnetParser.displayName(link) ?: hash.take(16).takeIf { it.isNotBlank() }?.let { "磁力_$it" } ?: "磁力任务"
            }

            val metaDir = torrentMetaDir()
            val taskSaveDir = File(downloadDir(), sanitizeFolder(displayName)).apply { mkdirs() }
            val metaFileName = if (hash.isNotBlank()) "$hash.torrent" else "magnet_${System.currentTimeMillis()}.torrent"

            val engineTaskId = when {
                isThunder -> eng.addThunder(link, taskSaveDir.absolutePath + "/", displayName)
                isRealMagnet -> eng.addMagnet(link, metaDir.absolutePath + "/", metaFileName)
                else -> eng.addMagnet(link, taskSaveDir.absolutePath + "/", displayName)
            }
            if (engineTaskId <= 0) {
                return@withContext Result.failure(IllegalStateException("创建任务失败（${eng.displayName}）"))
            }

            val entity = TaskEntity(
                engineTaskId = engineTaskId,
                engine = eng.id,
                source = link,
                torrentPath = if (isRealMagnet) File(metaDir, metaFileName).absolutePath else "",
                stage = if (isRealMagnet) "MAGNET_META" else "BT",
                infoHash = hash,
                name = displayName,
                fileName = "",
                saveDir = taskSaveDir.absolutePath,
                state = if (isRealMagnet) TaskState.RESOLVING.name else TaskState.RUNNING.name,
                downloaded = 0L,
                total = 0L,
                speed = 0L,
                createdAt = System.currentTimeMillis(),
            )
            val id = repo.insertTask(entity)

            if (isRealMagnet) {
                launchMagnetPromotion(id)
            } else {
                val sub = eng.subFiles(engineTaskId)
                if (sub.isNotEmpty()) repo.upsertFiles(id, sub)
            }
            startService()
            Result.success(entity.copy(id = id))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun launchMagnetPromotion(taskId: Long) {
        if (!promotingTaskIds.add(taskId)) return
        scope.launch {
            try {
                for (attempt in 0 until 120) {
                    val task = repo.findTask(taskId) ?: break
                    if (task.stage != "MAGNET_META") break
                    if (tryPromoteMagnetTask(task)) break
                    delay(500L)
                }
            } finally {
                promotingTaskIds.remove(taskId)
            }
        }
    }

    /**
     * 迅雷磁力两段式核心逻辑（复刻原版 g/n.smali & f/f.smali）：
     * 1. 等待 addMagentTask 将 .torrent 下载至缓存目录（mTaskStatus == TASK_SUCCESS）；
     * 2. 用 getTorrentInfo 解析 .torrent 得到真实子文件列表；
     * 3. 创建子目录并调用 addTorrentTask 启动 BT 下载任务，接管 taskId。
     */
    private suspend fun tryPromoteMagnetTask(task: TaskEntity): Boolean {
        val eng = engineById(task.engine)
        val snap = eng.snapshot(task.engineTaskId)
        if (snap.state == TaskState.FAILED || snap.errorCode != 0) {
            repo.updateState(task.id, TaskState.FAILED.name, snap.errorCode)
            return true
        }
        val candidateBySnap = snap.fileName.takeIf { it.isNotBlank() }?.let { File(torrentMetaDir(), it) }
        val candidateByConfigured = task.torrentPath.takeIf { it.isNotBlank() }?.let { File(it) }
        val torrentFile = listOfNotNull(candidateBySnap, candidateByConfigured)
            .firstOrNull { it.exists() && it.length() > 0L }

        if (snap.state != TaskState.SUCCESS && torrentFile == null) {
            return false
        }
        val validTorrent = torrentFile ?: return false
        val meta = eng.resolveTorrent(validTorrent.absolutePath) ?: return false

        eng.pause(task.engineTaskId)

        val folderName = sanitizeFolder(
            meta.baseFolder?.takeIf { meta.multiFile && it.isNotBlank() }
                ?: meta.files.firstOrNull()?.name?.substringBeforeLast('.')
                ?: task.name
        )
        val taskSaveDir = File(downloadDir(), folderName).apply { mkdirs() }
        val mediaIndexes = meta.files.filter { MagnetParser.isPlayableMedia(it.name) }.map { it.index }.toIntArray()
        val selectedIndexes = if (mediaIndexes.isNotEmpty()) mediaIndexes else meta.files.map { it.index }.toIntArray()
        val selectedSet = selectedIndexes.toSet()
        val selectedFiles = meta.files.map { it.copy(isSelected = it.index in selectedSet) }

        val btTaskId = eng.addTorrent(validTorrent.absolutePath, taskSaveDir.absolutePath + "/", selectedIndexes)
        if (btTaskId <= 0L) {
            repo.updateState(task.id, TaskState.FAILED.name, -2)
            return true
        }

        val primary = selectedFiles.firstOrNull { it.isSelected && MagnetParser.isPlayableMedia(it.name) }
            ?: selectedFiles.firstOrNull { it.isSelected }
        val totalSize = selectedFiles.filter { it.isSelected }.sumOf { it.size }

        repo.promoteMagnetTask(
            id = task.id,
            engineTaskId = btTaskId,
            torrentPath = validTorrent.absolutePath,
            infoHash = meta.infoHash ?: task.infoHash,
            name = folderName,
            fileName = primary?.name.orEmpty(),
            saveDir = taskSaveDir.absolutePath,
            state = TaskState.RUNNING.name,
            total = totalSize,
        )
        repo.upsertFiles(task.id, selectedFiles)
        return true
    }

    /** 前台服务周期轮询调用；返回是否仍有活跃任务。 */
    suspend fun refreshAll(): Boolean = withContext(Dispatchers.IO) {
        val all = repo.allTasks()
        var activeCount = 0
        var sumTotal = 0L
        var sumP2p = 0L
        var sumP2s = 0L
        var sumOrigin = 0L
        var sumDcdn = 0L

        for (task in all) {
            val eng = engineById(task.engine)
            if (task.engineTaskId <= 0) continue

            if (task.stage == "MAGNET_META") {
                activeCount++
                launchMagnetPromotion(task.id)
                continue
            }

            val state = runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN)
            if (state.isActive || task.total == 0L) {
                val snap = eng.snapshot(task.engineTaskId)
                repo.updateProgressIfChanged(task, snap)
                val sub = eng.subFiles(task.engineTaskId)
                if (sub.isNotEmpty()) repo.upsertFiles(task.id, sub)
                if (snap.state.isActive) {
                    activeCount++
                    sumTotal += snap.speed
                    sumP2p += snap.p2pSpeed
                    sumP2s += snap.p2sSpeed
                    sumOrigin += snap.originSpeed
                    sumDcdn += snap.dcdnSpeed
                }
            }
        }
        if (activeCount > 0) {
            appendSample(BandwidthSample(System.currentTimeMillis(), sumTotal, sumP2p, sumP2s, sumOrigin, sumDcdn))
        }
        activeCount > 0
    }

    private fun appendSample(sample: BandwidthSample) {
        val next = (_bandwidthSamples.value + sample).takeLast(60)
        _bandwidthSamples.value = next
    }

    private fun engineById(id: String): TorrentEngine =
        if (id == "mock") engineHolder.mockEngine else engineHolder.xunleiEngine

    suspend fun pause(task: TaskEntity) = withContext(Dispatchers.IO) {
        engineById(task.engine).pause(task.engineTaskId)
        repo.updateState(task.id, TaskState.STOPPED.name)
    }

    suspend fun resume(task: TaskEntity) = withContext(Dispatchers.IO) {
        val eng = engineById(task.engine)
        eng.init()
        if (task.stage == "MAGNET_META") {
            repo.updateState(task.id, TaskState.RESOLVING.name)
            eng.resume(task.engineTaskId)
            launchMagnetPromotion(task.id)
        } else {
            eng.resume(task.engineTaskId)
            repo.updateState(task.id, TaskState.RUNNING.name)
        }
        startService()
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        repo.allTasks().forEach { task ->
            val state = runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN)
            if (state.isActive) pause(task)
        }
    }

    suspend fun resumeAll() = withContext(Dispatchers.IO) {
        repo.allTasks().forEach { task ->
            val state = runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN)
            if (state == TaskState.STOPPED || state == TaskState.FAILED) resume(task)
        }
    }

    suspend fun remove(task: TaskEntity) = withContext(Dispatchers.IO) {
        engineById(task.engine).remove(task.engineTaskId, task.saveDir)
        repo.deleteTask(task.id)
    }

    suspend fun clearCompleted() = withContext(Dispatchers.IO) {
        repo.allTasks().filter { it.state == TaskState.SUCCESS.name }.forEach {
            engineById(it.engine).remove(it.engineTaskId, null)
        }
        repo.deleteCompletedTasks()
    }

    fun injectMockFailure(task: TaskEntity) {
        if (task.engine == "mock") {
            engineHolder.mockEngine.injectFailure(task.engineTaskId)
        }
    }

    /**
     * 准备边下边播目标：
     * 1. 若任务仍在 MAGNET_META 阶段，最多等待 20s 等它自动转为 BT 任务；
     * 2. 高优调度目标文件（setSubTaskPrior + startDcdn）；
     * 3. 依次探测 subPath 路径与平铺路径，向 SDK 取本地代理流地址（或已完成本地 file://）。
     */
    suspend fun preparePlayback(
        task: TaskEntity,
        file: TaskFileEntity? = null,
        resumeEnabled: Boolean = true,
    ): PlaybackPrepareResult = withContext(Dispatchers.IO) {
        val eng = engineById(task.engine)
        if (!eng.init()) {
            return@withContext PlaybackPrepareResult.Error(
                eng.telemetry.value.lastInitError ?: "内核初始化失败，请在设置中切换演示内核验证播放器"
            )
        }

        var currentTask = repo.findTask(task.id) ?: task
        if (currentTask.stage == "MAGNET_META") {
            launchMagnetPromotion(currentTask.id)
            for (i in 0 until 40) {
                val updated = repo.findTask(currentTask.id) ?: break
                currentTask = updated
                if (updated.stage == "BT") break
                if (updated.state == TaskState.FAILED.name) {
                    return@withContext PlaybackPrepareResult.Error(
                        "磁力元数据解析失败（错误码 ${updated.errorCode}），请检查网络或切换演示内核"
                    )
                }
                delay(500L)
            }
            if (currentTask.stage == "MAGNET_META") {
                return@withContext PlaybackPrepareResult.Error("正在获取磁力种子元数据（连接 DHT/Tracker 较慢），请稍后再点播放")
            }
        }

        var files = repo.listTaskFiles(currentTask.id)
        if (files.isEmpty()) {
            val fresh = eng.subFiles(currentTask.engineTaskId)
            if (fresh.isNotEmpty()) {
                repo.upsertFiles(currentTask.id, fresh)
                files = repo.listTaskFiles(currentTask.id)
            }
        }

        val chosen = file
            ?: files.firstOrNull { it.isSelected && MagnetParser.isPlayableMedia(it.fileName) }
            ?: files.firstOrNull { it.isSelected }
            ?: files.firstOrNull()

        val targetIndex = chosen?.fileIndex ?: 0
        val targetName = chosen?.fileName?.takeIf { it.isNotBlank() } ?: currentTask.fileName
        if (targetName.isBlank() && currentTask.engine != "mock") {
            return@withContext PlaybackPrepareResult.Error("尚未获取到视频文件名，请等待元数据加载")
        }

        if (currentTask.state != TaskState.SUCCESS.name) {
            eng.resume(currentTask.engineTaskId)
        }
        eng.prioritizeSubTask(currentTask.engineTaskId, targetIndex)

        val candidates = buildList {
            if (chosen != null && chosen.subPath.isNotBlank()) {
                add(File(File(currentTask.saveDir, chosen.subPath), targetName))
            }
            if (targetName.isNotBlank()) {
                add(File(currentTask.saveDir, targetName))
            }
        }

        val completedFile = if (currentTask.state == TaskState.SUCCESS.name) {
            candidates.firstOrNull { it.exists() && it.length() > 0L }
        } else null

        var streamUrl: String? = completedFile?.let { Uri.fromFile(it).toString() }
        if (streamUrl == null) {
            for (cand in candidates) {
                val u = eng.localUrl(cand.absolutePath)
                if (!u.isNullOrBlank()) {
                    streamUrl = u
                    break
                }
            }
        }
        if (streamUrl == null && currentTask.engine == "mock") {
            streamUrl = eng.localUrl(targetName.ifBlank { "demo.mp4" })
        }

        if (streamUrl.isNullOrBlank()) {
            return@withContext PlaybackPrepareResult.Error(
                "内核未返回本地流地址（saveDir=${currentTask.saveDir}, file=$targetName），请先等待下载启动几秒"
            )
        }

        val pathKey = candidates.firstOrNull()?.absolutePath ?: streamUrl
        val existingHistory = repo.findHistoryByPath(pathKey)
        val historyId = repo.upsertHistory(
            taskId = currentTask.id,
            name = targetName.ifBlank { currentTask.name },
            source = currentTask.source,
            filePath = pathKey,
            fileIndex = targetIndex,
        )
        val resumePos = if (resumeEnabled && existingHistory != null &&
            existingHistory.durationMs > 0 &&
            existingHistory.positionMs < existingHistory.durationMs - 5_000L
        ) {
            existingHistory.positionMs
        } else {
            0L
        }

        PlaybackPrepareResult.Ready(
            PlaybackTarget(
                url = streamUrl,
                title = targetName.ifBlank { currentTask.name },
                historyId = historyId,
                resumePositionMs = resumePos,
                taskId = currentTask.id,
            )
        )
    }

    suspend fun savePlaybackPosition(historyId: Long, positionMs: Long, durationMs: Long) {
        if (historyId <= 0L) return
        repo.updatePlaybackPosition(historyId, positionMs, durationMs)
    }

    suspend fun deleteHistory(id: Long) = repo.deleteHistory(id)
    suspend fun clearHistory() = repo.clearHistory()

    fun buildTelemetryCsv(): String {
        val sb = StringBuilder()
        val tel = engine().telemetry.value
        sb.appendLine("# MagnetPlayer Telemetry Report")
        sb.appendLine("# Engine: ${tel.engineName} (${tel.engineId}), SDK: ${tel.sdkVersion}")
        sb.appendLine()
        sb.appendLine("[BandwidthSamples]")
        sb.appendLine("timestamp_ms,total_bps,p2p_bps,p2s_bps,origin_bps,dcdn_bps")
        for (s in _bandwidthSamples.value) {
            sb.appendLine("${s.timestampMs},${s.totalSpeed},${s.p2pSpeed},${s.p2sSpeed},${s.originSpeed},${s.dcdnSpeed}")
        }
        sb.appendLine()
        sb.appendLine("[SdkCallMetrics]")
        sb.appendLine("method,calls,total_ms,avg_ms,last_ms,last_ok,last_error")
        for (m in tel.metrics) {
            sb.appendLine("${m.methodName},${m.callCount},${m.totalDurationMs},${String.format(java.util.Locale.US, "%.2f", m.avgDurationMs)},${m.lastDurationMs},${m.lastSuccess},${m.lastError.orEmpty()}")
        }
        return sb.toString()
    }

    private fun startService() {
        val intent = Intent(context, DownloadService::class.java)
        ContextCompat.startForegroundService(context, intent)
    }
}
