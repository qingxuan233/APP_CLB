package com.teaching.magnetplayer.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teaching.magnetplayer.data.TaskEntity
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.ui.MainViewModel
import com.teaching.magnetplayer.ui.components.EmptyStateView
import com.teaching.magnetplayer.ui.components.StatusBadge
import com.teaching.magnetplayer.util.Format

private data class QuickSample(val title: String, val link: String)

private val QUICK_SAMPLES = listOf(
    QuickSample(
        "示例磁力（BigBuckBunny）",
        "magnet:?xt=urn:btih:DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C&dn=Big+Buck+Bunny",
    ),
    QuickSample(
        "迅雷链接示例",
        "thunder://QUFodHRwczovL2NvbW1vbmRhdGFzdG9yYWdlLmdvb2dsZWFwaXMuY29tL2d0di12aWRlb3MtYnVja2V0L3NhbXBsZS9CaWdCdWNrQnVubnkubXA0Wlo=",
    ),
)

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun HomeScreen(
    vm: MainViewModel,
    incomingLink: String?,
    onIncomingConsumed: () -> Unit,
    onNavigateTasks: () -> Unit,
) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val resolveProgress by vm.resolveProgress.collectAsStateWithLifecycle()
    val engineName by vm.engineName.collectAsStateWithLifecycle()
    val errorText by vm.errorText.collectAsStateWithLifecycle()
    val selfCheck by vm.selfCheck.collectAsStateWithLifecycle()
    val clipboardCandidate by vm.clipboardCandidate.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    var linkInput by rememberSaveable { mutableStateOf("") }

    val torrentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) vm.previewTorrent(uri)
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) vm.playLocalVideo(uri)
    }

    LaunchedEffect(incomingLink) {
        val link = incomingLink ?: return@LaunchedEffect
        linkInput = link
        onIncomingConsumed()
        vm.createLinkTask(link, autoPlay = false, onSuccess = onNavigateTasks)
    }

    val latestHistory = history.firstOrNull { it.durationMs > 0L && it.positionMs > 0L }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. 剪贴板自动识别卡片
        item {
            AnimatedVisibility(visible = clipboardCandidate != null) {
                clipboardCandidate?.let { candidate ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Text("发现剪贴板链接", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            Text(candidate, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { vm.dismissClipboardCandidate() }) { Text("忽略") }
                                Spacer(modifier = Modifier.width(6.dp))
                                FilledTonalButton(onClick = {
                                    linkInput = candidate
                                    vm.createLinkTask(candidate, autoPlay = false, onSuccess = onNavigateTasks)
                                }) { Text("加入下载") }
                                Spacer(modifier = Modifier.width(6.dp))
                                Button(onClick = {
                                    linkInput = candidate
                                    vm.createLinkTask(candidate, autoPlay = true)
                                }) { Text("立即播放") }
                            }
                        }
                    }
                }
            }
        }

        // 解析进度（磁力元数据获取阶段）
        item {
            AnimatedVisibility(visible = resolveProgress != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            resolveProgress ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }
        }

        if (selfCheck != null) {
            item {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { vm.dismissSelfCheck() },
                    title = { Text("引擎自检") },
                    text = {
                        Column(
                            modifier = Modifier
                                .heightIn(max = 420.dp)
                                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            selfCheck!!.forEach { item ->
                                Text(
                                    (if (item.ok) "✓ " else "✗ ") + item.step,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (item.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                                Text(item.detail, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            val text = selfCheck!!.joinToString("\n") { "${if (it.ok) "OK" else "FAIL"} ${it.step}: ${it.detail}" }
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                        }) { Text("复制") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { vm.dismissSelfCheck() }) { Text("关闭") }
                    },
                )
            }
        }

        if (errorText != null) {
            item {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { vm.dismissError() },
                    title = { Text("解析失败") },
                    text = { Text(errorText ?: "", style = MaterialTheme.typography.bodySmall) },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(errorText ?: ""))
                        }) { Text("复制") }
                    },
                    dismissButton = {
                        Row {
                            androidx.compose.material3.TextButton(onClick = {
                                vm.dismissError()
                                vm.retryLastParse()
                            }) { Text("重试") }
                            androidx.compose.material3.TextButton(onClick = { vm.dismissError() }) { Text("关闭") }
                        }
                    },
                )
            }
        }

        // 主输入卡片（面向一般用户的简洁操作流）
        item {
            ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("添加磁力 / 种子", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = linkInput,
                        onValueChange = { linkInput = it },
                        placeholder = { Text("粘贴 magnet:? 或 thunder:// 链接") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
                        trailingIcon = {
                            if (linkInput.isNotEmpty()) {
                                IconButton(onClick = { linkInput = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "清空")
                                }
                            } else {
                                IconButton(onClick = {
                                    clipboard.getText()?.text?.let { linkInput = it }
                                }) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "粘贴")
                                }
                            }
                        },
                    )
                    // 主操作独占一行，避免窄屏时文字被挤成竖排
                    Button(
                        enabled = !busy && linkInput.isNotBlank(),
                        onClick = { vm.createLinkTask(linkInput) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("解析磁力", fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            enabled = !busy && linkInput.isNotBlank(),
                            onClick = { vm.createLinkTask(linkInput, autoPlay = false, onSuccess = onNavigateTasks) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.AddLink, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("加入下载", maxLines = 1)
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("种子", maxLines = 1)
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { videoPicker.launch(arrayOf("video/*")) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.VideoFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("本地视频", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        enabled = !busy && linkInput.trim().startsWith("magnet:"),
                        onClick = { vm.quickPlay(linkInput.trim()) },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("不占存储播放（内存流 · 自动选最大的视频）", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }

        // 3. 快速体验样例
        item {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AssistChip(
                    onClick = { vm.runSelfCheck() },
                    label = { Text("引擎自检") },
                )
                AssistChip(
                    onClick = { vm.runSelfCheck() },
                    label = { Text("内核：$engineName", maxLines = 1) },
                )
                QUICK_SAMPLES.forEach { sample ->
                    AssistChip(
                        onClick = { linkInput = sample.link },
                        label = { Text(sample.title) },
                    )
                }
            }
        }

        // 4. 继续观看（如有最近播放记录）
        if (latestHistory != null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { vm.resumeFromHistory(latestHistory) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                Icons.Rounded.PlayCircleOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("继续观看", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            Text(latestHistory.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${Format.duration(latestHistory.positionMs)} / ${Format.duration(latestHistory.durationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "继续播放", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // 5. 最近任务
        item {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("最近任务", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (tasks.isNotEmpty()) {
                    TextButton(onClick = onNavigateTasks) { Text("查看全部 (${tasks.size})") }
                }
            }
        }

        if (tasks.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Rounded.Speed,
                    title = "还没有下载任务",
                    subtitle = "粘贴磁力链接或选择本地 .torrent 种子文件，即可高速下载并边下边播。",
                )
            }
        } else {
            items(tasks.take(5), key = { it.id }) { task ->
                RecentTaskCard(
                    task = task,
                    onClick = { vm.openTaskDetail(task.id) },
                    onPlay = { vm.requestPlay(task) },
                )
            }
        }
    }
}

@Composable
private fun RecentTaskCard(
    task: TaskEntity,
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    val pct = Format.percent(task.downloaded, task.total)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                StatusBadge(task.state)
            }
            if (task.state == TaskState.RESOLVING.name) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(5.dp))
            } else {
                LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().height(5.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (task.state == TaskState.RESOLVING.name) "正在获取种子元数据…"
                    else "${Format.size(task.downloaded)} / ${Format.size(task.total)} · ${Format.speed(task.speed)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onPlay, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("播放", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
