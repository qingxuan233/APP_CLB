package com.teaching.magnetplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.teaching.magnetplayer.data.TaskEntity
import com.teaching.magnetplayer.data.TaskFileEntity
import com.teaching.magnetplayer.data.TorrentPreview
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.ui.theme.LabColors
import com.teaching.magnetplayer.util.Format
import com.teaching.magnetplayer.util.MagnetParser
import com.teaching.magnetplayer.util.MediaCategory

@Composable
fun StatusBadge(stateName: String, modifier: Modifier = Modifier) {
    val state = runCatching { TaskState.valueOf(stateName) }.getOrDefault(TaskState.UNKNOWN)
    val (bg, fg, icon) = when (state) {
        TaskState.RESOLVING -> Triple(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, Icons.Rounded.HourglassTop)
        TaskState.RUNNING -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Icons.Rounded.Download)
        TaskState.SUCCESS -> Triple(LabColors.Success.copy(alpha = 0.16f), LabColors.Success, Icons.Rounded.CheckCircle)
        TaskState.STOPPED -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, Icons.Rounded.PauseCircle)
        TaskState.FAILED -> Triple(LabColors.Error.copy(alpha = 0.16f), LabColors.Error, Icons.Rounded.ErrorOutline)
        else -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Icons.Rounded.Schedule)
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
            Text(state.label, style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun BandwidthBreakdownBar(
    p2p: Long,
    dcdn: Long,
    p2s: Long,
    origin: Long,
    modifier: Modifier = Modifier,
) {
    val total = (p2p + dcdn + p2s + origin).coerceAtLeast(1L).toFloat()
    val segments = listOf(
        p2p to LabColors.P2p,
        dcdn to LabColors.Dcdn,
        p2s to LabColors.P2s,
        origin to LabColors.Origin,
    ).filter { it.first > 0L }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (segments.isEmpty()) return@Row
        segments.forEach { (value, color) ->
            Box(
                modifier = Modifier
                    .weight((value / total).coerceAtLeast(0.02f))
                    .height(6.dp)
                    .background(color),
            )
        }
    }
}

@Composable
fun LegendDot(color: Color, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text("$label $value", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EmptyStateView(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = CircleShape,
            modifier = Modifier.size(64.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

fun fileCategoryIcon(fileName: String): ImageVector = when (MagnetParser.mediaCategory(fileName)) {
    MediaCategory.VIDEO -> Icons.Rounded.Movie
    MediaCategory.AUDIO -> Icons.Rounded.AudioFile
    MediaCategory.SUBTITLE -> Icons.Rounded.Subtitles
    MediaCategory.IMAGE -> Icons.Rounded.Image
    MediaCategory.ARCHIVE -> Icons.Rounded.FolderZip
    MediaCategory.DOCUMENT -> Icons.Rounded.Description
    else -> Icons.Rounded.Description
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentPreviewSheet(
    preview: TorrentPreview,
    onDismiss: () -> Unit,
    onConfirm: (IntArray, Boolean) -> Unit,
    /** 不落盘播放：只下选中文件到内存窗口，边下边播，退出即释放。 */
    onMemoryPlay: (IntArray) -> Unit,
) {
    val selected = remember(preview) {
        mutableStateMapOf<Int, Boolean>().apply {
            val hasMedia = preview.meta.files.any { MagnetParser.isPlayableMedia(it.name) }
            preview.meta.files.forEach { f ->
                put(f.index, if (hasMedia) MagnetParser.isPlayableMedia(f.name) else true)
            }
        }
    }
    var mediaOnly by remember { mutableStateOf(false) }
    val visibleFiles = remember(preview, mediaOnly) {
        if (!mediaOnly) preview.meta.files
        else preview.meta.files.filter { MagnetParser.isPlayableMedia(it.name) }
    }
    val selectedList = preview.meta.files.filter { selected[it.index] == true }
    val selectedBytes = selectedList.sumOf { it.size }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(preview.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            preview.meta.infoHash?.takeIf { it.isNotBlank() }?.let { hash ->
                Text("Hash: $hash", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = mediaOnly,
                    onClick = { mediaOnly = !mediaOnly },
                    label = { Text("仅看媒体") },
                )
                TextButton(onClick = { preview.meta.files.forEach { selected[it.index] = true } }) { Text("全选") }
                TextButton(onClick = {
                    preview.meta.files.forEach { selected[it.index] = MagnetParser.isPlayableMedia(it.name) }
                }) { Text("仅选视频") }
                Spacer(modifier = Modifier.weight(1f))
                Text("已选 ${selectedList.size} 项 (${Format.size(selectedBytes)})", style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider()
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(visibleFiles, key = { it.index }) { entry ->
                    val checked = selected[entry.index] == true
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected[entry.index] = !checked }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = { selected[entry.index] = it })
                        Icon(fileCategoryIcon(entry.name), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Format.size(entry.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    enabled = selectedList.isNotEmpty(),
                    onClick = { onConfirm(selectedList.map { it.index }.toIntArray(), false) },
                    modifier = Modifier.weight(1f),
                ) { Text("加入下载") }
                OutlinedButton(
                    enabled = selectedList.isNotEmpty(),
                    onClick = { onConfirm(selectedList.map { it.index }.toIntArray(), true) },
                    modifier = Modifier.weight(1f),
                ) { Text("边下边播") }
            }
            Button(
                enabled = selectedList.isNotEmpty(),
                onClick = { onMemoryPlay(selectedList.map { it.index }.toIntArray()) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("不占存储播放（内存流）")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailSheet(
    task: TaskEntity,
    files: List<TaskFileEntity>,
    onDismiss: () -> Unit,
    onPlayFile: (TaskFileEntity?) -> Unit,
    onInjectFailure: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                StatusBadge(task.state)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "来源：${task.source}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { clipboard.setText(AnnotatedString(task.source)) }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "复制来源", modifier = Modifier.size(18.dp))
                }
            }

            if (task.speed > 0 || task.p2pSpeed > 0 || task.dcdnSpeed > 0) {
                BandwidthBreakdownBar(task.p2pSpeed, task.dcdnSpeed, task.p2sSpeed, task.originSpeed)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LegendDot(LabColors.P2p, "P2P", Format.speed(task.p2pSpeed))
                    LegendDot(LabColors.Dcdn, "DCDN", Format.speed(task.dcdnSpeed))
                    LegendDot(LabColors.Origin, "源站", Format.speed(task.originSpeed))
                }
            }

            if (task.errorCode != 0) {
                Text("错误码：${task.errorCode}", style = MaterialTheme.typography.labelMedium, color = LabColors.Error)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("文件列表（点击视频即可边下边播）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (task.engine == "mock") {
                    TextButton(onClick = onInjectFailure) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("模拟异常")
                    }
                }
            }
            HorizontalDivider()

            if (files.isEmpty()) {
                Text(
                    if (task.stage == "MAGNET_META") "正在获取磁力种子元数据，解析完成后将自动列出文件…" else "正在准备文件列表…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { onPlayFile(null) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("直接边下边播")
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(files, key = { it.fileIndex }) { f ->
                        val playable = MagnetParser.isPlayableMedia(f.fileName)
                        val pct = Format.percent(f.downloaded, f.fileSize)
                        Surface(
                            tonalElevation = 2.dp,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable(enabled = playable) { onPlayFile(f) },
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(fileCategoryIcon(f.fileName), contentDescription = null, modifier = Modifier.size(18.dp), tint = if (playable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(f.fileName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (playable) {
                                        IconButton(onClick = { onPlayFile(f) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = "播放", tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                                LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().height(4.dp))
                                Text("${Format.size(f.downloaded)} / ${Format.size(f.fileSize)} ($pct%)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
