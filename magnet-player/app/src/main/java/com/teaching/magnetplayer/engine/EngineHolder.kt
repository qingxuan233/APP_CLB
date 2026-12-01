package com.teaching.magnetplayer.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 可在运行时动态切换真实迅雷内核与本地流演示内核的持有器。
 */
class EngineHolder(context: Context) {

    // 三个内核都延迟创建：任一内核构造异常都不应该拖垮 App 启动
    val xunleiEngine: XunleiEngine by lazy { XunleiEngine(context) }
    val pureEngine: PureEngine by lazy { PureEngine(context) }
    val mockEngine: MockEngine by lazy { MockEngine(context) }

    private val _mode = MutableStateFlow(EngineMode.AUTO)
    val mode: StateFlow<EngineMode> = _mode.asStateFlow()

    private val _activeEngine = MutableStateFlow(resolve(EngineMode.AUTO))
    val activeEngine: StateFlow<TorrentEngine> = _activeEngine.asStateFlow()

    fun current(): TorrentEngine = _activeEngine.value

    /**
     * 按持久化的 engine id 取回内核实例。
     * 仓储层只存字符串，避免持久化/UI 直接依赖具体实现（新增内核时只需改这里）。
     */
    fun byId(id: String): TorrentEngine = when (id) {
        "mock" -> mockEngine
        "pure" -> pureEngine
        "xunlei" -> xunleiEngine
        else -> current()
    }

    /** AUTO 模式下的“另一个内核”，用于一键起播失败后自动换内核重试。 */
    fun alternativeTo(engine: TorrentEngine): TorrentEngine =
        if (engine.id == "pure") xunleiEngine else pureEngine

    fun setMode(mode: EngineMode) {
        _mode.value = mode
        _activeEngine.value = resolve(mode)
    }

    private fun resolve(mode: EngineMode): TorrentEngine = runCatching {
        when (mode) {
            EngineMode.AUTO -> if (xunleiEngine.isAvailable()) xunleiEngine else pureEngine
            EngineMode.PURE -> pureEngine
            EngineMode.XUNLEI -> xunleiEngine
            EngineMode.MOCK -> mockEngine
        }
    }.getOrElse { mockEngine }
}
