package com.teaching.magnetplayer.ui.screens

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
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teaching.magnetplayer.data.TaskEntity
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.ui.MainViewModel
import com.teaching.magnetplayer.ui.TaskFilter
import com.teaching.magnetplayer.ui.components.BandwidthBreakdownBar
import com.teaching.magnetplayer.ui.components.EmptyStateView
import com.teaching.magnetplayer.ui.components.StatusBadge
import com.teaching.magnetplayer.util.Format

@Composable
fun TasksScreen(
    vm: MainViewModel,
    onNavigateHome: () -> Unit,
) {
    val allTasks by vm.tasks.collectAsStateWithLifecycle()
    val filtered by vm.filteredTasks.collectAsStateWithLifecycle()
    val filter by vm.taskFilter.collectAsStateWithLifecycle()
    val query by vm.taskQuery.collectAsStateWithLifecycle()

    var pendingDelete by remember { mutableStateOf<TaskEntity?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { vm.setTaskQuery(it) },
                placeholder = { Text("搜索任务名称或 InfoHash") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { vm.setTaskQuery("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                items(TaskFilter.entries) { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { vm.setTaskFilter(f) },
                        label = { Text(f.label) },
                    )
                }
            }
            if (allTasks.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { vm.resumeAll() }) { Text("全部开始") }
                    TextButton(onClick = { vm.pauseAll() }) { Text("全部暂停") }
                    TextButton(onClick = { vm.clearCompleted() }) { Text("清理已完成") }
                }
            }
        }

        if (filtered.isEmpty()) {
            EmptyStateView(
                icon = Icons.Rounded.Download,
                title = if (allTasks.isEmpty()) "下载列表为空" else "无匹配任务",
                subtitle = if (allTasks.isEmpty()) "前往首页解析磁力链接或选择种子文件" else "试试切换筛选条件或清除搜索关键词",
                actionLabel = if (allTasks.isEmpty()) "去新建任务" else null,
                onAction = if (allTasks.isEmpty()) onNavigateHome else null,
                modifier = Modifier.padding(top = 32.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        onOpenDetail = { vm.openTaskDetail(task.id) },
                        onPlay = { vm.requestPlay(task) },
                        onPause = { vm.pause(task) },
                        onResume = { vm.resume(task) },
                        onDelete = { pendingDelete = task },
                    )
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除任务") },
            text = { Text("“${target.name}”：只移除任务记录，还是把已下载的文件一并删除？") },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeWithFiles(target)
                    pendingDelete = null
                }) { Text("任务和文件") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        vm.remove(target)
                        pendingDelete = null
                    }) { Text("仅任务") }
                    TextButton(onClick = { pendingDelete = null }) { Text("取消") }
                }
            },
        )
    }
}

@Composable
private fun TaskCard(
    task: TaskEntity,
    onOpenDetail: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val pct = Format.percent(task.downloaded, task.total)
    val state = runCatching { TaskState.valueOf(task.state) }.getOrDefault(TaskState.UNKNOWN)
    val remaining = (task.total - task.downloaded).coerceAtLeast(0L)
    val eta = if (state == TaskState.RUNNING) Format.eta(remaining, task.speed) else "--"

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDetail),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                StatusBadge(task.state)
            }

            if (state == TaskState.RESOLVING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp))
            } else {
                LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp))
            }

            if (state == TaskState.RUNNING && (task.p2pSpeed > 0 || task.dcdnSpeed > 0 || task.originSpeed > 0)) {
                BandwidthBreakdownBar(task.p2pSpeed, task.dcdnSpeed, task.p2sSpeed, task.originSpeed)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (state == TaskState.RESOLVING) "正在获取种子元数据…"
                    else "${Format.size(task.downloaded)} / ${Format.size(task.total)} ($pct%)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    (when (task.engine) {
                        "xunlei" -> "迅雷 · "
                        "pure" -> "内置 · "
                        else -> "演示 · "
                    }) + (if (task.storageMode == "MEMORY") "内存流 · " else "") + if (state == TaskState.RUNNING) "${Format.speed(task.speed)} · 剩余 $eta" else Format.relativeTime(task.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalButton(
                    onClick = onPlay,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("边下边播")
                }

                if (state.isActive) {
                    TextButton(onClick = onPause) {
                        Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("暂停")
                    }
                } else if (state != TaskState.SUCCESS) {
                    TextButton(onClick = onResume) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("继续")
                    }
                }

                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onOpenDetail, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Info, contentDescription = "详情", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
