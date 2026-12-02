package com.teaching.magnetplayer.ui.player

import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.media3.exoplayer.ExoPlayer
import com.teaching.magnetplayer.util.Format
import kotlin.math.abs

/**
 * 手势输入层（P1-1 4b）：点按显隐控件、双击快进快退、长按 2x、拖拽调亮度/音量或拖动进度。
 * 只做输入，不参与布局；状态全部读写 [PlayerUiState]。
 */
internal fun Modifier.playerGestures(
    ui: PlayerUiState,
    player: ExoPlayer,
    audioManager: AudioManager,
    activity: ComponentActivity?,
): Modifier =
    this
                    .pointerInput(ui.locked) {
                        detectTapGestures(
                            onPress = {
                                val wasPlaying = player.isPlaying
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (ui.isLongPressBoost) {
                                        ui.isLongPressBoost = false
                                        player.setPlaybackSpeed(ui.playbackSpeed)
                                        if (!wasPlaying) player.pause()
                                    }
                                }
                            },
                            onTap = { ui.showControls = !ui.showControls },
                            onDoubleTap = { offset ->
                                if (ui.locked) return@detectTapGestures
                                val w = ui.viewportSize.width.coerceAtLeast(1)
                                when {
                                    offset.x < w * 0.33f -> {
                                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                                        player.seekTo(target)
                                        ui.gestureBadge = "快退 10 秒"
                                    }
                                    offset.x > w * 0.67f -> {
                                        val max = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                                        val target = (player.currentPosition + 10_000L).coerceAtMost(max)
                                        player.seekTo(target)
                                        ui.gestureBadge = "快进 10 秒"
                                    }
                                    else -> {
                                        if (player.isPlaying) player.pause() else player.play()
                                        ui.gestureBadge = if (player.isPlaying) "继续播放" else "已暂停"
                                    }
                                }
                            },
                            onLongPress = {
                                if (ui.locked) return@detectTapGestures
                                ui.isLongPressBoost = true
                                player.setPlaybackSpeed(2.0f)
                            },
                        )
                    }
                    .pointerInput(ui.locked, ui.duration) {
                        var mode = 0
                        var startPos = 0L
                        var startBrightness = 0.5f
                        var startVol = 0
                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

                        detectDragGestures(
                            onDragStart = {
                                if (ui.locked) return@detectDragGestures
                                mode = 0
                                startPos = player.currentPosition.coerceAtLeast(0L)
                                val lp = activity?.window?.attributes
                                startBrightness = (lp?.screenBrightness ?: 0.5f).let { if (it < 0f) 0.5f else it }
                                startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            },
                            onDrag = { change, dragAmount ->
                                if (ui.locked) return@detectDragGestures
                                change.consume()
                                val w = ui.viewportSize.width.coerceAtLeast(1).toFloat()
                                val h = ui.viewportSize.height.coerceAtLeast(1).toFloat()
                                if (mode == 0) {
                                    mode = if (abs(dragAmount.x) > abs(dragAmount.y)) 1
                                    else if (change.position.x < w * 0.5f) 2 else 3
                                }
                                when (mode) {
                                    1 -> if (ui.duration > 0L) {
                                        ui.isDraggingSeek = true
                                        val deltaMs = ((dragAmount.x / w) * 90_000L).toLong()
                                        val base = if (ui.dragSeekPos > 0L) ui.dragSeekPos else startPos
                                        ui.dragSeekPos = (base + deltaMs).coerceIn(0L, ui.duration)
                                        ui.gestureBadge = "${Format.duration(ui.dragSeekPos)} / ${Format.duration(ui.duration)}"
                                    }
                                    2 -> {
                                        startBrightness = (startBrightness - dragAmount.y / h).coerceIn(0.05f, 1.0f)
                                        activity?.window?.let { win ->
                                            val lp = win.attributes
                                            lp.screenBrightness = startBrightness
                                            win.attributes = lp
                                        }
                                        ui.gestureBadge = "亮度 ${(startBrightness * 100).toInt()}%"
                                    }
                                    3 -> {
                                        val deltaSteps = ((-dragAmount.y / h) * maxVol * 1.5f)
                                        val nextVol = (startVol + deltaSteps).toInt().coerceIn(0, maxVol)
                                        if (nextVol != startVol) {
                                            startVol = nextVol
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                        }
                                        ui.gestureBadge = "音量 ${(nextVol * 100) / maxVol}%"
                                    }
                                }
                            },
                            onDragEnd = {
                                if (mode == 1 && ui.isDraggingSeek) {
                                    player.seekTo(ui.dragSeekPos)
                                    ui.isDraggingSeek = false
                                    ui.dragSeekPos = 0L
                                }
                                mode = 0
                            },
                            onDragCancel = {
                                ui.isDraggingSeek = false
                                ui.dragSeekPos = 0L
                                mode = 0
                            },
                        )
                    }
