package com.teaching.magnetplayer.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.util.TorrentParser
import com.teaching.magnetplayer.engine.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 播放准备（P0-1）：把「文件从哪来、用哪个地址播、写哪条观看记录」从 TaskController 拆出来。
 * 控制器只保留任务编排（预览 / 建任务 / 控制 / 恢复）。
 */
class PlaybackResolver(
    private val context: Context,
    private val repo: TaskRepository,
    private val engineById: (String) -> TorrentEngine,
) {

    /** 本地视频（SAF）：直接交给播放器，并写入观看记录以支持续播。 */
    suspend fun prepareLocal(uri: Uri): PlaybackPrepareResult = withContext(Dispatchers.IO) {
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
            PlaybackPrepareResult.Error("无法打开本地视频：" + t.message.orEmpty())
        }
    }

    /** 文件列表为空时向内核补拉一次（部分内核要等任务启动后才拿得到种子信息）。 */
    suspend fun ensureTaskFiles(task: TaskEntity, eng: TorrentEngine): List<TaskFileEntity> {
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


    /** 完整播放准备：选文件 → 对齐播放头 → 解析取流地址 → 写观看记录。 */
    suspend fun prepare(
        task: TaskEntity,
        file: TaskFileEntity?,
        resumeEnabled: Boolean,
    ): PlaybackPrepareResult = withContext(Dispatchers.IO) {
        val engines = engineById(task.engine)
        if (!engines.init()) {
            return@withContext PlaybackPrepareResult.Error(
                engines.telemetry.value.lastInitError ?: "内核初始化失败，请在设置中切换演示内核验证播放器"
            )
        }
        val currentTask = repo.findTask(task.id) ?: task
        val files = ensureTaskFiles(currentTask, engines)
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
        if (currentTask.state != TaskState.SUCCESS.name) engines.resume(currentTask.engineTaskId)
        engines.prioritizeSubTask(currentTask.engineTaskId, targetIndex)

        val choice = resolveStream(currentTask, chosen, engines)
            ?: return@withContext PlaybackPrepareResult.Error(
                "内核未返回可播放地址（保存目录：" + currentTask.saveDir + "，文件：" + targetName + "）。请确认任务已开始下载后重试。"
            )

        val existingHistory = repo.findHistoryByPath(choice.pathKey)
        val historyId = repo.upsertHistory(
            taskId = currentTask.id,
            name = targetName,
            source = currentTask.source,
            filePath = choice.pathKey,
            fileIndex = targetIndex,
        )
        val resumePos = if (resumeEnabled && existingHistory != null &&
            existingHistory.durationMs > 0 &&
            existingHistory.positionMs < existingHistory.durationMs - 5_000L
        ) existingHistory.positionMs else 0L

        PlaybackPrepareResult.Ready(
            PlaybackTarget(
                url = choice.url,
                title = targetName,
                historyId = historyId,
                resumePositionMs = resumePos,
                taskId = currentTask.id,
            )
        )
    }

    /** 取流结果：url 给播放器，pathKey 作为观看记录的稳定键。 */
    data class StreamChoice(val url: String, val pathKey: String)

    private fun resolveStream(
        task: TaskEntity,
        taskFile: TaskFileEntity,
        engines: TorrentEngine,
    ): StreamChoice? {
        val targetName = taskFile.fileName.takeIf { it.isNotBlank() } ?: task.fileName
        val candidates = buildList {
            if (taskFile.subPath.isNotBlank()) {
                add(File(File(task.saveDir, taskFile.subPath), targetName))
            }
            add(File(task.saveDir, targetName))
        }
        if (task.state == TaskState.SUCCESS.name) {
            candidates.firstOrNull { it.exists() && it.length() > 0L }?.let {
                return StreamChoice(Uri.fromFile(it).toString(), it.absolutePath)
            }
        }
        for (cand in candidates) {
            val url = engines.localUrl(cand.absolutePath)
            if (!url.isNullOrBlank()) return StreamChoice(url, candidates.first().absolutePath)
        }
        if (task.engine == "mock") {
            val url = engines.localUrl(targetName) ?: return null
            return StreamChoice(url, candidates.first().absolutePath)
        }
        return null
    }

    /** 已完成任务直接读本地文件；未完成走内核的本地流地址。 */
    fun resolveStreamUrl(
        task: TaskEntity,
        taskFile: TaskFileEntity,
        engines: TorrentEngine,
    ): String? {
        val targetName = taskFile.fileName.takeIf { it.isNotBlank() } ?: task.fileName
        val candidates = buildList {
            if (taskFile.subPath.isNotBlank()) {
                add(File(File(task.saveDir, taskFile.subPath), targetName))
            }
            add(File(task.saveDir, targetName))
        }
        if (task.state == TaskState.SUCCESS.name) {
            candidates.firstOrNull { it.exists() && it.length() > 0L }
                ?.let { return Uri.fromFile(it).toString() }
        }
        for (cand in candidates) {
            val url = engines.localUrl(cand.absolutePath)
            if (!url.isNullOrBlank()) return url
        }
        if (task.engine == "mock") {
            return engines.localUrl(targetName)
        }
        return null
    }
}
