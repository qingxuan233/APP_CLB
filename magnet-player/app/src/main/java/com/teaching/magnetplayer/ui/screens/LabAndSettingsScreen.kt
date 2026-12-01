package com.teaching.magnetplayer.ui.screens

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teaching.magnetplayer.BuildConfig
import com.teaching.magnetplayer.data.BandwidthSample
import com.teaching.magnetplayer.data.ThemeMode
import com.teaching.magnetplayer.engine.EngineMode
import com.teaching.magnetplayer.engine.SdkSpoof
import com.teaching.magnetplayer.ui.MainViewModel
import com.teaching.magnetplayer.ui.components.LegendDot
import com.teaching.magnetplayer.ui.theme.LabColors
import com.teaching.magnetplayer.util.Format
import java.util.Locale

private val SPEED_LIMIT_PRESETS = listOf(0, 512, 1024, 2048, 5120)
private val PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    onOpenLab: () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. 常规下载设置
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("下载设置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                    Text("全局下载限速", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(SPEED_LIMIT_PRESETS) { kib ->
                            val label = if (kib == 0) "不限速" else if (kib >= 1024) "${kib / 1024} MB/s" else "${kib} KB/s"
                            FilterChip(
                                selected = settings.maxDownloadSpeedKiB == kib,
                                onClick = { vm.setMaxSpeedKiB(kib) },
                                label = { Text(label) },
                            )
                        }
                    }

                    Text("保存目录", style = MaterialTheme.typography.labelMedium)
                    Text(vm.controller.downloadDir().absolutePath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 2. 播放与交互偏好
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("播放与外观", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                    Text("主题风格", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { vm.setThemeMode(mode) },
                                label = { Text(mode.label) },
                            )
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingSwitchRow("Material You 动态取色", "跟随系统壁纸主题色", settings.dynamicColor) { vm.setDynamicColor(it) }
                    }

                    Text("默认播放倍速", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PLAYBACK_SPEEDS) { spd ->
                            FilterChip(
                                selected = settings.defaultPlaybackSpeed == spd,
                                onClick = { vm.setDefaultPlaybackSpeed(spd) },
                                label = { Text("${spd}x") },
                            )
                        }
                    }

                    SettingSwitchRow("自动断点续播", "记忆每个视频的观看进度", settings.resumePlayback) { vm.setResumePlayback(it) }
                    SettingSwitchRow("移动网络播放提醒", "使用蜂窝流量边下边播前弹窗确认", settings.warnMobileData) { vm.setWarnMobileData(it) }
                    SettingSwitchRow("剪贴板链接识别", "打开首页时自动识别磁力/迅雷链接", settings.clipboardWatch) { vm.setClipboardWatch(it) }
                }
            }
        }

        // 3. 科研观测台与内核切换入口（独立模块，不干扰常规用户）
        item {
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onOpenLab() },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.Science, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("科研观测台与内核实验室", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "当前内核：${telemetry.engineName}（点击切换模式、查看分流带宽曲线、SDK 耗时与导出 CSV）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                }
            }
        }

        // 4. 版本信息
        item {
            Text(
                "磁力播 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabInspectorDialog(
    vm: MainViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val samples by vm.bandwidthSamples.collectAsStateWithLifecycle()
    var spoofTestResult by remember { mutableStateOf<String?>(null) }

    val errorLogExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(com.teaching.magnetplayer.util.ErrorSink.tail(context).toByteArray(Charsets.UTF_8))
            }
        }
    }

    val csvExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(vm.buildTelemetryCsv().toByteArray(Charsets.UTF_8))
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("科研观测台") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        IconButton(onClick = { errorLogExporter.launch("errors.log") }) {
                            Icon(Icons.Rounded.BugReport, contentDescription = "导出错误日志")
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("内核状态与硬件兼容", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "内核：${telemetry.engineName} | SDK：${telemetry.sdkVersion}\n" +
                                    "设备 ABI：${Build.SUPPORTED_ABIS.joinToString()} | 32位原生库：${if (telemetry.nativeAvailable) "已就绪" else "未检测到"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            telemetry.lastInitError?.let { err ->
                                Text("最近初始化异常：$err", style = MaterialTheme.typography.labelSmall, color = LabColors.Error)
                            }

                            Text("运行内核模式", style = MaterialTheme.typography.labelMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(EngineMode.entries) { mode ->
                                    FilterChip(
                                        selected = settings.engineMode == mode,
                                        onClick = { vm.setEngineMode(mode) },
                                        label = { Text(mode.label) },
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("60s 实时带宽构成", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            BandwidthChart(samples = samples, modifier = Modifier.fillMaxWidth().height(120.dp))
                            val latest = samples.lastOrNull()
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                LegendDot(LabColors.P2p, "P2P", Format.speed(latest?.p2pSpeed ?: 0L))
                                LegendDot(LabColors.Dcdn, "DCDN", Format.speed(latest?.dcdnSpeed ?: 0L))
                                LegendDot(LabColors.Origin, "源站", Format.speed(latest?.originSpeed ?: 0L))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { csvExporter.launch("magnet_telemetry_${System.currentTimeMillis()}.csv") }) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("导出 CSV")
                                }
                                OutlinedButton(onClick = {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "MagnetPlayer 观测报告")
                                        putExtra(Intent.EXTRA_TEXT, vm.buildTelemetryCsv())
                                    }
                                    context.startActivity(Intent.createChooser(send, "分享观测数据"))
                                }) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("分享")
                                }
                            }
                        }
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SDK 反射调用探针", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (telemetry.metrics.isEmpty()) {
                                Text("尚无调用记录，创建一个任务即可实时记录方法频次与耗时。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                telemetry.metrics.take(10).forEach { m ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(m.methodName, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                        Text(
                                            "${m.callCount} 次 · avg ${String.format(Locale.US, "%.1f", m.avgDurationMs)}ms",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (m.lastSuccess) MaterialTheme.colorScheme.onSurfaceVariant else LabColors.Error,
                                        )
                                    }
                                }
                            }
                            if (telemetry.recentTraces.isNotEmpty()) {
                                HorizontalDivider()
                                Text("最近事件与地址追踪", style = MaterialTheme.typography.labelMedium)
                                Surface(color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(8.dp)) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        telemetry.recentTraces.take(10).forEach { line ->
                                            Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                                Text("AppKey 伪装与栈检测机理", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                "仅当调用栈包含 com.xunlei.downloadlib 时才返回伪造包名 ${SdkSpoof.SPOOFED_PACKAGE} 与 APP_KEY，并对 Android 14+ 自动补全 RECEIVER_EXPORTED。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = {
                                val onStack = SdkSpoof.isSdkOnStack()
                                spoofTestResult = "UI 线程栈检测 isSdkOnStack() = $onStack；当前 getPackageName() = ${context.packageName}"
                            }) { Text("运行栈检测实验") }
                            spoofTestResult?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun BandwidthChart(samples: List<BandwidthSample>, modifier: Modifier = Modifier) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    Surface(color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(10.dp), modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
            val w = size.width
            val h = size.height
            drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)
            drawLine(gridColor, Offset(0f, h), Offset(w, h), strokeWidth = 1f)
            if (samples.size < 2) return@Canvas

            val maxSpeed = samples.maxOf { it.totalSpeed }.coerceAtLeast(1024L).toFloat()
            val stepX = w / (samples.size - 1).coerceAtLeast(1)

            fun drawSeries(selector: (BandwidthSample) -> Long, color: androidx.compose.ui.graphics.Color) {
                val path = Path()
                samples.forEachIndexed { idx, s ->
                    val x = idx * stepX
                    val y = h - (selector(s) / maxSpeed).coerceIn(0f, 1f) * (h - 6f)
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = color, style = Stroke(width = 4f, cap = StrokeCap.Round))
            }

            drawSeries({ it.totalSpeed }, LabColors.P2s)
            drawSeries({ it.p2pSpeed }, LabColors.P2p)
            drawSeries({ it.dcdnSpeed }, LabColors.Dcdn)
        }
    }
}
