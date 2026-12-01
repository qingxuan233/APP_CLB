package com.teaching.magnetplayer.data

import com.teaching.magnetplayer.engine.TaskSnapshot
import com.teaching.magnetplayer.engine.TorrentFileEntry
import kotlinx.coroutines.flow.Flow

class TaskRepository(
    private val taskDao: TaskDao,
    private val taskFileDao: TaskFileDao,
    private val historyDao: HistoryDao,
) {
    fun observeTasks(): Flow<List<TaskEntity>> = taskDao.observeAll()
    fun observeTaskFiles(taskId: Long): Flow<List<TaskFileEntity>> = taskFileDao.observeForTask(taskId)
    fun observeHistory(): Flow<List<HistoryEntity>> = historyDao.observeAll()

    suspend fun allTasks(): List<TaskEntity> = taskDao.all()
    suspend fun findTask(id: Long): TaskEntity? = taskDao.find(id)
    suspend fun findTaskBySource(source: String): TaskEntity? = taskDao.findBySource(source)

    suspend fun insertTask(task: TaskEntity): Long = taskDao.insert(task)

    suspend fun promoteMagnetTask(
        id: Long,
        engineTaskId: Long,
        torrentPath: String,
        infoHash: String,
        name: String,
        fileName: String,
        saveDir: String,
        state: String,
        total: Long,
    ) {
        taskDao.promoteMagnetTask(
            id = id,
            engineTaskId = engineTaskId,
            torrentPath = torrentPath,
            stage = "BT",
            infoHash = infoHash,
            name = name,
            fileName = fileName,
            saveDir = saveDir,
            state = state,
            total = total,
            errorCode = 0,
        )
    }

    suspend fun upsertFiles(taskId: Long, files: List<TorrentFileEntry>) {
        if (files.isEmpty()) return
        val existing = taskFileDao.listForTask(taskId).associateBy { it.fileIndex }
        val entities = files.map { f ->
            val prev = existing[f.index]
            TaskFileEntity(
                id = prev?.id ?: 0L,
                taskId = taskId,
                fileIndex = f.index,
                fileName = f.name,
                subPath = f.subPath.ifBlank { prev?.subPath.orEmpty() },
                fileSize = f.size,
                downloaded = f.downloaded,
                state = f.state.name,
                isSelected = f.isSelected,
            )
        }
        taskFileDao.upsertAll(entities)
    }

    suspend fun listTaskFiles(taskId: Long): List<TaskFileEntity> = taskFileDao.listForTask(taskId)

    suspend fun updateProgressIfChanged(task: TaskEntity, s: TaskSnapshot) {
        val nextState = if (s.state.name == "UNKNOWN") task.state else s.state.name
        val changed = task.state != nextState ||
            task.downloaded != s.downloaded ||
            task.total != s.total ||
            task.speed != s.speed ||
            task.p2pSpeed != s.p2pSpeed ||
            task.p2sSpeed != s.p2sSpeed ||
            task.originSpeed != s.originSpeed ||
            task.dcdnSpeed != s.dcdnSpeed ||
            task.errorCode != s.errorCode
        if (!changed) return
        taskDao.updateProgress(
            id = task.id,
            state = nextState,
            downloaded = s.downloaded,
            total = s.total,
            speed = s.speed,
            p2pSpeed = s.p2pSpeed,
            p2sSpeed = s.p2sSpeed,
            originSpeed = s.originSpeed,
            dcdnSpeed = s.dcdnSpeed,
            resourceCount = s.resourceCount,
            errorCode = s.errorCode,
        )
    }

    suspend fun updateState(id: Long, state: String, errorCode: Int = 0) =
        taskDao.updateState(id, state, errorCode)

    suspend fun deleteTask(id: Long) = taskDao.delete(id)
    suspend fun deleteCompletedTasks() = taskDao.deleteCompleted()

    suspend fun upsertHistory(
        taskId: Long,
        name: String,
        source: String,
        filePath: String,
        fileIndex: Int,
    ): Long {
        val existing = historyDao.findByPath(filePath)
        val now = System.currentTimeMillis()
        return if (existing != null) {
            historyDao.insert(existing.copy(taskId = taskId, name = name, playedAt = now))
        } else {
            historyDao.insert(
                HistoryEntity(
                    taskId = taskId,
                    name = name,
                    source = source,
                    filePath = filePath,
                    fileIndex = fileIndex,
                    playedAt = now,
                )
            )
        }
    }

    suspend fun findHistoryByPath(filePath: String): HistoryEntity? = historyDao.findByPath(filePath)

    suspend fun updatePlaybackPosition(historyId: Long, positionMs: Long, durationMs: Long) {
        historyDao.updatePosition(historyId, positionMs, durationMs, System.currentTimeMillis())
    }

    suspend fun deleteHistory(id: Long) = historyDao.delete(id)
    suspend fun clearHistory() = historyDao.clear()
}
