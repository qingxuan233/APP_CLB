package com.teaching.magnetplayer.data

import com.teaching.magnetplayer.engine.EngineTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 带宽采样与遥测导出（P0-1：从 TaskController 抽出的独立职责）。
 * 只负责“收集 + 序列化”，不参与任务编排。
 */
class TelemetryRecorder(private val engineTelemetry: () -> EngineTelemetry) {

    private val _samples = MutableStateFlow<List<BandwidthSample>>(emptyList())
    val samples: StateFlow<List<BandwidthSample>> = _samples.asStateFlow()

    fun append(sample: BandwidthSample) {
        _samples.value = (_samples.value + sample).takeLast(MAX_SAMPLES)
    }

    fun toCsv(): String {
        val sb = StringBuilder()
        val tel = engineTelemetry()
        sb.appendLine("# MagnetPlayer Telemetry Report")
        sb.appendLine("# Engine: ${tel.engineName} (${tel.engineId}), SDK: ${tel.sdkVersion}")
        sb.appendLine()
        sb.appendLine("[BandwidthSamples]")
        sb.appendLine("timestamp_ms,total_bps,p2p_bps,p2s_bps,origin_bps,dcdn_bps")
        for (s in _samples.value) {
            sb.appendLine("${s.timestampMs},${s.totalSpeed},${s.p2pSpeed},${s.p2sSpeed},${s.originSpeed},${s.dcdnSpeed}")
        }
        sb.appendLine()
        sb.appendLine("[SdkCallMetrics]")
        sb.appendLine("method,calls,total_ms,avg_ms,last_ms,last_ok,last_error")
        for (m in tel.metrics) {
            sb.appendLine(
                "${m.methodName},${m.callCount},${m.totalDurationMs}," +
                    String.format(java.util.Locale.US, "%.2f", m.avgDurationMs) +
                    ",${m.lastDurationMs},${m.lastSuccess},${m.lastError.orEmpty()}"
            )
        }
        return sb.toString()
    }

    companion object {
        private const val MAX_SAMPLES = 60
    }
}
