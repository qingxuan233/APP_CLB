package com.teaching.magnetplayer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.teaching.magnetplayer.App
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.ui.MainActivity
import com.teaching.magnetplayer.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 智能前台下载服务：
 * - 实时汇总活动任务总速度与数量，更新通知栏进度；
 * - 提供“全部暂停”快捷通知动作；
 * - 无活跃任务时自动 stopSelf()，避免空转耗电。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pollJob: Job? = null

    private val controller get() = (application as App).container.controller
    private val repo get() = (application as App).container.repository

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_ALL) {
            scope.launch {
                controller.pauseAll()
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val initial = buildNotification("正在同步任务状态…", 0L, 0)
        val promoted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, initial)
            }
        }.isSuccess
        if (!promoted) {
            // 无法进入前台（通常是系统限制），直接退出，避免 ANR / 崩溃
            stopSelf()
            return START_NOT_STICKY
        }

        if (pollJob?.isActive != true) {
            pollJob = scope.launch {
                var idleRounds = 0
                while (isActive) {
                    val hasActive = runCatching { controller.refreshAll() }.getOrDefault(false)
                    updateProgressNotification()
                    if (!hasActive) {
                        if (++idleRounds >= 3) {
                            stopSelf()
                            break
                        }
                    } else {
                        idleRounds = 0
                    }
                    delay(POLL_INTERVAL_MS)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun updateProgressNotification() {
        val tasks = runCatching { repo.allTasks() }.getOrDefault(emptyList())
        val active = tasks.filter { it.state == TaskState.RUNNING.name || it.state == TaskState.IDLE.name }
        val totalSpeed = active.sumOf { it.speed }
        val text = if (active.isEmpty()) {
            "所有任务已暂停或完成"
        } else {
            "${active.size} 个任务下载中 · ${Format.speed(totalSpeed)}"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text, totalSpeed, active.size))
    }

    private fun buildNotification(content: String, speed: Long, activeCount: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (activeCount > 0) "磁力播 · ${Format.speed(speed)}" else "磁力播")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(activeCount > 0)

        if (activeCount > 0) {
            builder.addAction(android.R.drawable.ic_media_pause, "全部暂停", pauseIntent)
        }
        return builder.build()
    }

    override fun onDestroy() {
        pollJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "下载任务", NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        private const val CHANNEL_ID = "magnet-player-download"
        private const val NOTIFICATION_ID = 1001
        private const val POLL_INTERVAL_MS = 1000L
        const val ACTION_PAUSE_ALL = "com.teaching.magnetplayer.ACTION_PAUSE_ALL"
    }
}
