package com.teaching.magnetplayer.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 可在运行时动态切换真实迅雷内核与本地流演示内核的持有器。
 */
class EngineHolder(context: Context) {

    val xunleiEngine = XunleiEngine(context)
    val pureEngine = PureEngine(context)
    val mockEngine = MockEngine(context)

    private val _mode = MutableStateFlow(EngineMode.AUTO)
    val mode: StateFlow<EngineMode> = _mode.asStateFlow()

    private val _activeEngine = MutableStateFlow(resolve(EngineMode.AUTO))
    val activeEngine: StateFlow<TorrentEngine> = _activeEngine.asStateFlow()

    fun current(): TorrentEngine = _activeEngine.value

    fun setMode(mode: EngineMode) {
        _mode.value = mode
        _activeEngine.value = resolve(mode)
    }

    private fun resolve(mode: EngineMode): TorrentEngine = when (mode) {
        EngineMode.AUTO -> if (xunleiEngine.isAvailable()) xunleiEngine else pureEngine
        EngineMode.PURE -> pureEngine
        EngineMode.XUNLEI -> xunleiEngine
        EngineMode.MOCK -> mockEngine
    }
}
