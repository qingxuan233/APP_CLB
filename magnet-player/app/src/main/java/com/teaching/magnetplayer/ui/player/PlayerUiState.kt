package com.teaching.magnetplayer.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 播放页 UI 状态容器（P1-1 第 5 步）。
 *
 * 目标：把散落在 PlayerScreen 中的 remember 状态收敛到单一持有者，
 * 让 PlayerScreen 只做编排、手势/控件组件只依赖参数。
 *
 * 本批（进度类）：currentPos / duration / isDraggingSeek / dragSeekPos
 */
class PlayerUiState {
    var currentPos by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var isDraggingSeek by mutableStateOf(false)
    var dragSeekPos by mutableLongStateOf(0L)

    // 第二批（播放状态类）
    var isPlaying by mutableStateOf(false)
    var isBuffering by mutableStateOf(false)
    var playbackSpeed by mutableFloatStateOf(1.0f)
    var isLongPressBoost by mutableStateOf(false)
}

@Composable
fun rememberPlayerUiState(): PlayerUiState = remember { PlayerUiState() }
