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
import com.teaching.magnetplayer.util.TorrentParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class TorrentPreview(
    val tempFile: File,
    val displayName: String,
    val meta: TorrentMeta,
    val infoHash: String? = null,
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
        // 冷启动时重建未完成任务（复用磁盘已有分片）
        scope.launch {
            runCatching { kotlinx.coroutines.delay(1200L) }
            runCatching { restoreRuntimeTasks() }
        }
    }

    private fun engine(): TorrentEngine = engineHolder.current()

    fun observeTasks(): Flow<List<TaskEntity>> = repo.observeTasks()
    fun observeTaskFiles(taskId: Long): Flow<List<TaskFileEntity>> = repo.observeTaskFiles(taskId)
    fun observeHistory(): Flow<List<HistoryEntity>> = repo.observeHistory()

    fun downloadDir(): File =
        (context.getExternalFilesDir("downloads") ?: File(context.filesDir, "downloads")).apply { mkdirs() }

    fun torrentMetaDir(): File =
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

    // ==================== 预览（先识别，再选择） ====================

    /** SAF 导入 .torrent：先解析出文件列表供勾选。 */
    suspend fun previewTorrent(uri: Uri): Result<TorrentPreview> = withContext(Dispatchers.IO) {
        try {
            val target = File(torrentMetaDir(), "import_${System.currentTimeMillis()}.torrent")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选种子文件"))

            val eng = engine()
            if (!eng.init()) {
                return@withContext Result.failure(IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败"))
            }
            val local = TorrentParser.parseTorrentBytes(target.readBytes())
            val meta = eng.resolveTorrent(target.absolutePath) ?: local?.let { info ->
                TorrentMeta(
                    infoHash = info.infoHashHex,
                    name = info.name,
                    multiFile = info.multiFile,
                    baseFolder = if (info.multiFile) info.name else null,
                    files = info.files.map { f ->
                        com.teaching.magnetplayer.engine.TorrentFileEntry(
                            index = f.index,
                            name = f.name,
                            size = f.size,
                            subPath = f.path.substringBeforeLast('/', ""),
                        )
                    },
                )
            } ?: return@withContext Result.failure(IllegalStateException("种子解析失败（文件损坏或格式无效）"))

            Result.success(
                TorrentPreview(
                    tempFile = target,
                    displayName = meta.name ?: meta.baseFolder ?: target.nameWithoutExtension,
                    meta = meta,
                    infoHash = meta.infoHash ?: local?.infoHashHex,
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * 磁力链接：先让内核把 .torrent 元数据下载并解析出来（不下载视频本体），
     * 返回可用文件列表，由用户选择后再创建真正下载任务。这是“先识别种子、再选视频播放”的关键一步。
     */
    suspend fun previewMagnet(
        magnet: String,
        progress: ((String) -> Unit)? = null,
    ): Result<TorrentPreview> = withContext(Dispatchers.IO) {
        try {
            val link = TorrentParser.extractLink(magnet) ?: magnet.trim()
            if (!TorrentParser.isMagnet(link)) {
                return@withContext Result.failure(IllegalArgumentException("不是合法的磁力链接，请检查 magnet:?xt=urn:btih:..."))
            }
            val parsed = TorrentParser.parseMagnet(link)
                ?: return@withContext Result.failure(IllegalArgumentException("磁力链接格式无法识别"))
            if (parsed.infoHash == null) {
                return@withContext Result.failure(
                    IllegalArgumentException("磁力链接缺少有效的 infoHash（需 40 位 Hex 或 32 位 Base32）")
                )
            }

            val eng = engine()
            if (!eng.init()) {
                return@withContext Result.failure(IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败"))
            }

            fun toPreview(r: com.teaching.magnetplayer.engine.TorrentResolveResult) = TorrentPreview(
                tempFile = File(r.torrentPath),
                displayName = r.displayName,
                meta = r.meta,
                infoHash = r.meta.infoHash ?: parsed.infoHash,
            )

            val resolved = eng.resolveMagnet(link, torrentMetaDir().absolutePath, progress)
            resolved.fold(
                onSuccess = { r -> Result.success(toPreview(r)) },
                onFailure = { first ->
                    // AUTO 模式下自动换另一个内核重试：迅雷内核擅长私网/热门资源，内置内核擅长公网 DHT
                    val alt = engineHolder.alternativeTo(eng)
                    if (engineHolder.mode.value == EngineMode.AUTO && alt.isAvailable() && alt.id != eng.id) {
                        progress?.invoke("${eng.displayName} 未成功，改用 ${alt.displayName} 重试…")
                        val second = runCatching {
                            if (alt.init()) alt.resolveMagnet(link, torrentMetaDir().absolutePath, progress)
                            else Result.failure(IllegalStateException(alt.telemetry.value.lastInitError ?: "内核初始化失败"))
                        }.getOrElse { Result.failure(it) }
                        second.fold(
                            onSuccess = { r -> Result.success(toPreview(r)) },
                            onFailure = { e2 ->
                                Result.failure(
                                    IllegalStateException("${eng.displayName}：" + (first.message ?: "") + "\n" + "${alt.displayName}：" + (e2.message ?: ""))
                                )
                            },
                        )
                    } else {
                        Result.failure(first)
                    }
                },
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** 用户勾选文件后真正创建下载任务。 */
    suspend fun createTorrentTask(
        preview: TorrentPreview,
        selectedIndexes: IntArray,
        streamingOnly: Boolean = false,
    ): Result<TaskEntity> =
        withContext(Dispatchers.IO) {
            try {
                val eng = engine()
                if (!eng.init()) {
                    return@withContext Result.failure(IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败"))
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
                val engineTaskId = eng.addTorrent(preview.tempFile.absolutePath, taskSaveDir.absolutePath + "/", indexes, streamingOnly)
                if (engineTaskId <= 0) {
                    return@withContext Result.failure(IllegalStateException("创建下载任务失败（taskId=$engineTaskId）"))
                }

                val selectedSet = indexes.toSet()
                val selectedFiles = preview.meta.files.map { it.copy(isSelected = it.index in selectedSet) }
                val totalSelectedSize = selectedFiles.filter { it.isSelected }.sumOf { it.size }
                val primaryName = TorrentParser.pickPrimaryPlayable(
                    selectedFiles.map { f ->
                        com.teaching.magnetplayer.util.ParsedTorrentFile(
                            index = f.index,
                            path = f.subPath.ifBlank { f.name },
                            name = f.name,
                            size = f.size,
                        )
                    }
                )?.name ?: selectedFiles.firstOrNull { it.isSelected }?.name ?: ""

                val entity = TaskEntity(
                    engineTaskId = engineTaskId,
                    engine = eng.id,
                    source = preview.infoHash?.let { "magnet:?xt=urn:btih:$it" } ?: preview.tempFile.absolutePath,
                    torrentPath = preview.tempFile.absolutePath,
                    stage = "BT",
                    infoHash = preview.infoHash.orEmpty(),
                    name = preview.displayName,
                    fileName = primaryName,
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

    /**
     * 一键起播（参考 webtorrent 的 "play immediately"）：
     * 解析磁力 → 自动挑最大视频文件 → 只下该文件 → 播放头设到文件起点 → 直接进入播放器。
     */
    suspend fun quickPlay(
        magnet: String,
        progress: ((String) -> Unit)? = null,
    ): PlaybackPrepareResult = withContext(Dispatchers.IO) {
        val preview = previewMagnet(magnet, progress).getOrElse {
            return@withContext PlaybackPrepareResult.Error(it.message ?: "磁力解析失败")
        }
        val primary = preview.meta.files
            .filter { TorrentParser.isPlayableMedia(it.name) }
            .maxByOrNull { it.size }
            ?: return@withContext PlaybackPrepareResult.Error("该种子没有可播放的视频文件")
        val created = createTorrentTask(preview, intArrayOf(primary.index), streamingOnly = true).getOrElse {
            return@withContext PlaybackPrepareResult.Error(it.message ?: "创建任务失败")
        }
        // 预热：立刻把播放头对准该文件，避免从第 0 片白下
        engineById(created.engine).prioritizeSubTask(created.engineTaskId, primary.index)
        val entity = repo.findTask(created.id) ?: created
        val files = repo.listTaskFiles(entity.id)
        preparePlayback(entity, files.firstOrNull { it.fileIndex == primary.index })
    }

    /** 迅雷专用链接：直接创建下载任务（无需二次解析）。 */
    suspend fun createLinkTask(rawLink: String): Result<TaskEntity> = withContext(Dispatchers.IO) {
        try {
            val link = TorrentParser.extractLink(rawLink) ?: rawLink.trim()
            if (TorrentParser.isMagnet(link)) {
                return@withContext Result.failure(
                    IllegalArgumentException("磁力链接请先解析元数据并选择文件")
                )
            }
            if (!TorrentParser.isThunder(link)) {
                return@withContext Result.failure(IllegalArgumentException("请输入合法的 thunder:// 链接，或使用磁力解析"))
            }
            val existing = repo.findTaskBySource(link)
            if (existing != null) {
                return@withContext Result.failure(IllegalStateException("任务已存在：${existing.name}"))
            }

            val eng = engine()
            if (!eng.init()) {
                return@withContext Result.failure(IllegalStateException(eng.telemetry.value.lastInitError ?: "下载内核初始化失败"))
            }
            val decoded = TorrentParser.decodeThunderUrl(link)
            val displayName = decoded?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "迅雷任务"
            val taskSaveDir = File(downloadDir(), sanitizeFolder(displayName)).apply { mkdirs() }

            val engineTaskId = eng.addThunder(link, taskSaveDir.absolutePath + "/", displayName)
            if (engineTaskId <= 0) {
                return@withContext Result.failure(IllegalStateException("创建任务失败（${eng.displayName}）"))
            }

            val entity = TaskEntity(
                engineTaskId = engineTaskId,
                engine = eng.id,
                source = link,
                torrentPath = "",
                stage = "BT",
                infoHash = "",
                name = displayName,
                fileName = displayName,
                saveDir = taskSaveDir.absolutePath,
                state = TaskState.RUNNING.name,
                downloaded = 0L,
                total = 0L,
                speed = 0L,
                createdAt = System.currentTimeMillis(),
            )
            val id = repo.insertTask(entity)
            startService()
            Result.success(entity.copy(id = id))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** 本地视频（SAF）：直接交给播放器，并写入观看记录以支持续播。 */
    suspend fun prepareLocalPlayback(uri: Uri): PlaybackPrepareResult = withContext(Dispatchers.IO) {
        try {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "本地视频"
            val historyId = repo.upsertHistory(
                taskId = -1L,
                name = name,
                source = "local",
                filePath = uri.toString(),
                fileIndex = -1,
            )
            val existing = repo.findHistoryByPath(uri.toString())
            val resume = existing?.takeIf { it.durationMs > 0L && it.positionMs < it.durationMs - 5_000L }?.positionMs ?: 0L
            PlaybackPrepareResult.Ready(
                PlaybackTarget(url = uri.toString(), title = name, historyId = historyId, resumePositionMs = resume, taskId = -1L)
            )
        } catch (t: Throwable) {
            PlaybackPrepareResult.Error("无法打开本地视频：${t.message.orEmpty()}")
        }
    }

    /**
     * 进程重启后重建未完成任务（目前针对内置 BT 内核）：
     * 复用已有 torrent 与保存目录，磁盘上已校验的分片不会被重下。
     */
    suspend fun restoreRuntimeTasks() = withContext(Dispatchers.IO) {
        val pure = engineHolder.pureEngine
        val restorable = repo.allTasks().filter { task ->
            task.engine == "pure" && task.torrentPath.isNotBlank() &&
                task.state != TaskState.SUCCESS.name && task.state != TaskState.FAILED.name
        }
        var restored = 0
        restorable.forEach { task ->
            val files = repo.listTaskFiles(task.id)
            val indexes = files.filter { it.isSelected }.map { it.fileIndex }.toIntArray()
            val ok = pure.restore(
                taskId = task.engineTaskId,
                torrentPath = task.torrentPath,
                saveDir = task.saveDir,
                fileIndexes = indexes.takeIf { it.isNotEmpty() },
            )
            if (ok) {
                restored++
                repo.updateState(task.id, TaskState.RUNNING.name)
            }
        }
        if (restored > 0) startService()
        restored
    }

    /** 引擎自检（供设置页与排障使用）。 */
    suspend fun runSelfCheck(): List<com.teaching.magnetplayer.engine.SelfCheckItem> = withContext(Dispatchers.IO) {
        engine().selfCheck()
    }

    // ==================== 进度跟踪 ====================

    suspend fun refreshAll(): Boolean = withContext(Dispatchers.IO) {
        val all = repo.allTasks()
        var activeCount = 0
        var sumTotal = 0L
        var sumP2p = 0L
        var sumP2s = 0L
        var sumOrigin = 0L
        var sumDcdn = 0L

        for (task in all) {
            if (task.engineTaskId <= 0) continue
            val eng = engineById(task.engine)
            val state = runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN)
            if (!state.isActive && task.total > 0L) continue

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
        if (activeCount > 0) {
            appendSample(BandwidthSample(System.currentTimeMillis(), sumTotal, sumP2p, sumP2s, sumOrigin, sumDcdn))
        }
        activeCount > 0
    }

    private fun appendSample(sample: BandwidthSample) {
        _bandwidthSamples.value = (_bandwidthSamples.value + sample).takeLast(60)
    }

    // 统一由 EngineHolder 解析，避免“持久化字符串 → 实现类”的映射散落在多处
    private fun engineById(id: String): TorrentEngine = engineHolder.byId(id)

    // ==================== 任务控制 ====================

    suspend fun pause(task: TaskEntity) = withContext(Dispatchers.IO) {
        engineById(task.engine).pause(task.engineTaskId)
        repo.updateState(task.id, TaskState.STOPPED.name)
    }

    suspend fun resume(task: TaskEntity) = withContext(Dispatchers.IO) {
        val eng = engineById(task.engine)
        eng.init()
        eng.resume(task.engineTaskId)
        repo.updateState(task.id, TaskState.RUNNING.name)
        startService()
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        repo.allTasks().forEach { task ->
            if (runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN).isActive) pause(task)
        }
    }

    suspend fun resumeAll() = withContext(Dispatchers.IO) {
        repo.allTasks().forEach { task ->
            val st = runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN)
            if (st == TaskState.STOPPED || st == TaskState.FAILED) resume(task)
        }
    }

    /** 删除任务；deleteFiles=true 时同时删除已下载文件（对齐 qBittorrent 的两种删除语义）。 */
    suspend fun remove(task: TaskEntity, deleteFiles: Boolean = false) = withContext(Dispatchers.IO) {
        engineById(task.engine).remove(task.engineTaskId, if (deleteFiles) task.saveDir else null)
        if (deleteFiles && task.saveDir.isNotBlank()) {
            runCatching { File(task.saveDir).deleteRecursively() }
        }
        repo.deleteTask(task.id)
    }

    suspend fun clearCompleted() = withContext(Dispatchers.IO) {
        repo.allTasks().filter { it.state == TaskState.SUCCESS.name }.forEach {
            engineById(it.engine).remove(it.engineTaskId, null)
        }
        repo.deleteCompletedTasks()
    }

    fun injectMockFailure(task: TaskEntity) {
        if (task.engine == "mock") engineHolder.mockEngine.injectFailure(task.engineTaskId)
    }

    // ==================== 播放准备 ====================

    private suspend fun ensureTaskFiles(task: TaskEntity, eng: TorrentEngine): List<TaskFileEntity> {
        var files = repo.listTaskFiles(task.id)
        if (files.isEmpty()) {
            val fresh = eng.subFiles(task.engineTaskId)
            if (fresh.isNotEmpty()) {
                repo.upsertFiles(task.id, fresh)
                files = repo.listTaskFiles(task.id)
            }
        }
        if (files.isEmpty() && task.torrentPath.isNotBlank()) {
            val meta = eng.resolveTorrent(task.torrentPath)
            if (meta != null && meta.files.isNotEmpty()) {
                repo.upsertFiles(task.id, meta.files)
                files = repo.listTaskFiles(task.id)
            }
        }
        return files
    }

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
        val files = ensureTaskFiles(currentTask, eng)
        if (files.isEmpty()) {
            return@withContext PlaybackPrepareResult.Error("尚未获取文件列表，请等待下载任务开始几秒后重试")
        }

        val chosen = file
            ?: files.firstOrNull { it.isSelected && TorrentParser.isPlayableMedia(it.fileName) }
            ?: files.firstOrNull { it.isSelected }
            ?: files.firstOrNull()
            ?: return@withContext PlaybackPrepareResult.Error("该任务没有可用文件")

        val targetIndex = chosen.fileIndex
        val targetName = chosen.fileName.takeIf { it.isNotBlank() } ?: currentTask.fileName
        if (targetName.isBlank()) {
            return@withContext PlaybackPrepareResult.Error("尚未获取到视频文件名，请稍后重试")
        }

        if (currentTask.state != TaskState.SUCCESS.name) eng.resume(currentTask.engineTaskId)
        eng.prioritizeSubTask(currentTask.engineTaskId, targetIndex)

        val candidates = buildList {
            if (chosen.subPath.isNotBlank()) {
                add(File(File(currentTask.saveDir, chosen.subPath), targetName))
            }
            add(File(currentTask.saveDir, targetName))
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
            streamUrl = eng.localUrl(targetName)
        }

        if (streamUrl.isNullOrBlank()) {
            return@withContext PlaybackPrepareResult.Error(
                "内核未返回可播放地址（保存目录：${currentTask.saveDir}，文件：$targetName）。请确认任务已开始下载后重试。"
            )
        }

        val pathKey = candidates.firstOrNull()?.absolutePath ?: streamUrl
        val existingHistory = repo.findHistoryByPath(pathKey)
        val historyId = repo.upsertHistory(
            taskId = currentTask.id,
            name = targetName,
            source = currentTask.source,
            filePath = pathKey,
            fileIndex = targetIndex,
        )
        val resumePos = if (resumeEnabled && existingHistory != null &&
            existingHistory.durationMs > 0 &&
            existingHistory.positionMs < existingHistory.durationMs - 5_000L
        ) existingHistory.positionMs else 0L

        PlaybackPrepareResult.Ready(
            PlaybackTarget(
                url = streamUrl,
                title = targetName,
                historyId = historyId,
                resumePositionMs = resumePos,
                taskId = currentTask.id,
            )
        )
    }

    /** 播放器退出时释放该任务的内存流缓存（避免常驻内存）。 */
    fun releasePlaybackTask(taskId: Long) {
        if (taskId <= 0L) return
        engineHolder.pureEngine.releaseStreaming(taskId)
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
        // Android 12+ 在后台启动前台服务会抛 ForegroundServiceStartNotAllowedException，
        // 这里必须兜住，否则会让整个 App 闪退。
        runCatching {
            val intent = Intent(context, DownloadService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }.onFailure { t ->
            com.teaching.magnetplayer.util.CrashReporter.record(context, "startForegroundService", t)
        }
    }
}
