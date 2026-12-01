package com.teaching.magnetplayer.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teaching.magnetplayer.App
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.ui.components.TaskDetailSheet
import com.teaching.magnetplayer.ui.components.TorrentPreviewSheet
import com.teaching.magnetplayer.ui.screens.HistoryScreen
import com.teaching.magnetplayer.ui.screens.HomeScreen
import com.teaching.magnetplayer.ui.screens.SearchScreen
import com.teaching.magnetplayer.ui.screens.LabInspectorDialog
import com.teaching.magnetplayer.ui.screens.SettingsScreen
import com.teaching.magnetplayer.ui.screens.TasksScreen
import com.teaching.magnetplayer.ui.theme.MagnetTheme
import com.teaching.magnetplayer.util.MagnetParser
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels {
        MainViewModel.Factory((application as App).container)
    }

    private val incomingLink = mutableStateOf<String?>(null)

    private val notifyLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        readIncomingIntent(intent)
        requestNotificationPermissionIfNeeded()

        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            MagnetTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                MagnetAppShell(
                    vm = vm,
                    incomingLink = incomingLink.value,
                    onIncomingConsumed = { incomingLink.value = null },
                )
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                val crashLog = androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(com.teaching.magnetplayer.util.CrashReporter.lastCrash(this@MainActivity))
                }
                val current = crashLog.value
                if (current != null) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { crashLog.value = null },
                        title = { androidx.compose.material3.Text("上次启动崩溃") },
                        text = {
                            androidx.compose.material3.Text(
                                current.take(4000),
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                            )
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(current))
                            }) { androidx.compose.material3.Text("复制") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                com.teaching.magnetplayer.util.CrashReporter.clear(this@MainActivity)
                                crashLog.value = null
                            }) { androidx.compose.material3.Text("关闭并清除") }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()
        vm.onClipboardText(clip)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIncomingIntent(intent)
    }

    private fun readIncomingIntent(intent: Intent?) {
        val data = intent?.dataString ?: return
        if (MagnetParser.isSupportedLink(data)) {
            incomingLink.value = data
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private enum class NavDest(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Rounded.Home),
    SEARCH("搜索", Icons.Rounded.Search),
    TASKS("任务", Icons.Rounded.Download),
    HISTORY("记录", Icons.Rounded.History),
    SETTINGS("设置", Icons.Rounded.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MagnetAppShell(
    vm: MainViewModel,
    incomingLink: String?,
    onIncomingConsumed: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    var showLab by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val preparingPlay by vm.preparingPlay.collectAsStateWithLifecycle()
    val torrentPreview by vm.torrentPreview.collectAsStateWithLifecycle()
    val detailTask by vm.detailTask.collectAsStateWithLifecycle()
    val detailFiles by vm.detailFiles.collectAsStateWithLifecycle()
    val pendingMobilePlay by vm.pendingMobilePlay.collectAsStateWithLifecycle()

    val activeCount = tasks.count {
        it.state == TaskState.RUNNING.name ||
            it.state == TaskState.IDLE.name ||
            it.state == TaskState.RESOLVING.name
    }

    LaunchedEffect(Unit) {
        vm.events.collectLatest { ev ->
            when (ev) {
                is UiEvent.Toast -> snackbar.showSnackbar(ev.message)
                is UiEvent.LaunchPlayer -> {
                    PlayerActivity.start(
                        context = context,
                        url = ev.target.url,
                        title = ev.target.title,
                        historyId = ev.target.historyId,
                        resumeMs = ev.target.resumePositionMs,
                        taskId = ev.target.taskId,
                        defaultSpeed = ev.defaultSpeed,
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(NavDest.entries[selectedIndex].let { if (it == NavDest.HOME) "磁力播" else it.label }) },
                actions = {
                    IconButton(onClick = { showLab = true }) {
                        Icon(Icons.Rounded.Science, contentDescription = "科研观测台")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavDest.entries.forEachIndexed { idx, dest ->
                    NavigationBarItem(
                        selected = selectedIndex == idx,
                        onClick = { selectedIndex = idx },
                        label = { Text(dest.label) },
                        icon = {
                            if (dest == NavDest.TASKS && activeCount > 0) {
                                BadgedBox(badge = { Badge { Text(activeCount.toString()) } }) {
                                    Icon(dest.icon, contentDescription = dest.label, modifier = Modifier.size(22.dp))
                                }
                            } else {
                                Icon(dest.icon, contentDescription = dest.label, modifier = Modifier.size(22.dp))
                            }
                        },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (NavDest.entries[selectedIndex]) {
                NavDest.HOME -> HomeScreen(
                    vm = vm,
                    incomingLink = incomingLink,
                    onIncomingConsumed = onIncomingConsumed,
                    onNavigateTasks = { selectedIndex = NavDest.TASKS.ordinal },
                )
                NavDest.SEARCH -> SearchScreen(vm = vm)

            NavDest.TASKS -> TasksScreen(
                    vm = vm,
                    onNavigateHome = { selectedIndex = NavDest.HOME.ordinal },
                )
                NavDest.HISTORY -> HistoryScreen(vm = vm)
                NavDest.SETTINGS -> SettingsScreen(
                    vm = vm,
                    onOpenLab = { showLab = true },
                )
            }
        }
    }

    if (showLab) {
        LabInspectorDialog(vm = vm, onDismiss = { showLab = false })
    }

    if (preparingPlay) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("准备播放") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    Text("正在解析种子元数据并建立边下边播流…")
                }
            },
            confirmButton = { },
        )
    }

    torrentPreview?.let { preview ->
        TorrentPreviewSheet(
            preview = preview,
            onDismiss = { vm.dismissTorrentPreview() },
            onConfirm = { indexes, autoPlay -> vm.confirmCreateTorrent(preview, indexes, autoPlay) },
            onMemoryPlay = { indexes ->
                vm.confirmCreateTorrent(preview, indexes, autoPlay = true, streamingOnly = true)
            },
        )
    }

    detailTask?.let { task ->
        TaskDetailSheet(
            task = task,
            files = detailFiles,
            onDismiss = { vm.closeTaskDetail() },
            onPlayFile = { file ->
                vm.closeTaskDetail()
                vm.requestPlay(task, file)
            },
            onInjectFailure = { vm.injectMockFailure(task) },
        )
    }

    pendingMobilePlay?.let { req ->
        AlertDialog(
            onDismissRequest = { vm.dismissMobilePlay() },
            title = { Text("正在使用移动网络") },
            text = { Text("当前处于计量网络，继续边下边播“${req.task.name}”将消耗移动流量。") },
            confirmButton = {
                TextButton(onClick = { vm.confirmMobilePlay() }) { Text("继续播放") }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissMobilePlay() }) { Text("取消") }
            },
        )
    }
}
