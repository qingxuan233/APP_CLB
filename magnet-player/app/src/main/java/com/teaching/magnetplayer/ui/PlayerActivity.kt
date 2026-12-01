package com.teaching.magnetplayer.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.teaching.magnetplayer.App
import com.teaching.magnetplayer.data.TaskEntity
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.ui.theme.MagnetTheme
import com.teaching.magnetplayer.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var historyId: Long = 0L
    private var taskId: Long = 0L
    private val inPipMode = mutableStateOf(false)

    private val controller get() = (application as App).container.controller

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        hideSystemBars()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val url = intent.getStringExtra(EXTRA_URL) ?: run {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        historyId = intent.getLongExtra(EXTRA_HISTORY_ID, 0L)
        taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
        val resumeMs = intent.getLongExtra(EXTRA_RESUME_MS, 0L)
        val defaultSpeed = intent.getFloatExtra(EXTRA_DEFAULT_SPEED, 1.0f).coerceIn(0.5f, 3.0f)

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("MagnetPlayer/2.2")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)

        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

        // 边下边播容错策略：当本地 P2P 代理尚未缓冲出首片数据时耐心重试，不立即失败
        val loadPolicy = object : DefaultLoadErrorHandlingPolicy(10) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long = 1000L
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                8_000,  // minBufferMs（边下边播：降低起播门槛，减少长时间转圈）
                90_000, // maxBufferMs（允许更长的抗抖动缓冲）
                1_000,  // bufferForPlaybackMs（边下边播快速起播）
                2_000,  // bufferForPlaybackAfterRebufferMs
            )
            .build()

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(dataSourceFactory).setLoadErrorHandlingPolicy(loadPolicy)
            )
            .setLoadControl(loadControl)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(url))
                if (resumeMs > 0L) seekTo(resumeMs)
                setPlaybackSpeed(defaultSpeed)
                prepare()
                playWhenReady = true
            }
        player = exo

        setContent {
            MagnetTheme {
                val tasks by controller.observeTasks().collectAsStateWithLifecycle(initialValue = emptyList())
                val liveTask = tasks.firstOrNull { it.id == taskId }
                PlayerScreen(
                    title = title,
                    streamUrl = url,
                    player = exo,
                    liveTask = liveTask,
                    initialSpeed = defaultSpeed,
                    isInPip = inPipMode.value,
                    onBack = { finish() },
                    onToggleOrientation = { toggleOrientation() },
                    onEnterPip = { enterPipIfSupported() },
                    onSavePosition = { pos, dur ->
                        CoroutineScope(Dispatchers.IO).launch {
                            controller.savePlaybackPosition(historyId, pos, dur)
                        }
                    },
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipMode.value = isInPictureInPictureMode
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        enterPictureInPictureMode(params)
    }

    private fun toggleOrientation() {
        val current = resources.configuration.orientation
        requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStop() {
        super.onStop()
        persistNow()
        if (!inPipMode.value) player?.pause()
    }

    override fun onDestroy() {
        persistNow()
        player?.release()
        player = null
        // 播放结束立即释放纯内存流缓存，避免常驻内存
        runCatching { controller.releasePlaybackTask(taskId) }
        super.onDestroy()
    }

    private fun persistNow() {
        val exo = player ?: return
        val pos = exo.currentPosition.coerceAtLeast(0L)
        val dur = exo.duration.coerceAtLeast(0L)
        if (historyId > 0L && dur > 0L) {
            CoroutineScope(Dispatchers.IO).launch {
                controller.savePlaybackPosition(historyId, pos, dur)
            }
        }
    }

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_HISTORY_ID = "extra_history_id"
        private const val EXTRA_RESUME_MS = "extra_resume_ms"
        private const val EXTRA_TASK_ID = "extra_task_id"
        private const val EXTRA_DEFAULT_SPEED = "extra_default_speed"

        fun start(
            context: Context,
            url: String,
            title: String,
            historyId: Long = 0L,
            resumeMs: Long = 0L,
            taskId: Long = 0L,
            defaultSpeed: Float = 1.0f,
        ) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java)
                    .putExtra(EXTRA_URL, url)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_HISTORY_ID, historyId)
                    .putExtra(EXTRA_RESUME_MS, resumeMs)
                    .putExtra(EXTRA_TASK_ID, taskId)
                    .putExtra(EXTRA_DEFAULT_SPEED, defaultSpeed)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

private enum class ResizePreset(val mode: Int, val label: String) {
    FIT(AspectRatioFrameLayout.RESIZE_MODE_FIT, "适应"),
    FILL(AspectRatioFrameLayout.RESIZE_MODE_FILL, "填充"),
    ZOOM(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "裁剪"),
    FIXED_WIDTH(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH, "铺宽"),
}

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

@OptIn(UnstableApi::class)
@Composable
private fun PlayerScreen(
    title: String,
    streamUrl: String,
    player: ExoPlayer,
    liveTask: TaskEntity?,
    initialSpeed: Float,
    isInPip: Boolean,
    onBack: () -> Unit,
    onToggleOrientation: () -> Unit,
    onEnterPip: () -> Unit,
    onSavePosition: (Long, Long) -> Unit,
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val activity = context as? ComponentActivity

    var showControls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var isBuffering by remember { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var retryAttempt by remember { mutableIntStateOf(0) }
    var retryingStream by remember { mutableStateOf(false) }
    var showDiag by remember { mutableStateOf(false) }

    var currentPos by remember { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var duration by remember { mutableLongStateOf(player.duration.coerceAtLeast(0L)) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragSeekPos by remember { mutableLongStateOf(0L) }

    var playbackSpeed by remember { mutableFloatStateOf(initialSpeed) }
    var isLongPressBoost by remember { mutableStateOf(false) }
    var resizeIndex by remember { mutableIntStateOf(0) }
    var tracks by remember { mutableStateOf(player.currentTracks) }

    var gestureBadge by remember { mutableStateOf<String?>(null) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showTrackDialog by remember { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    errorMsg = null
                    retryingStream = false
                    retryAttempt = 0
                    duration = player.duration.coerceAtLeast(0L)
                }
            }
            override fun onTracksChanged(newTracks: Tracks) { tracks = newTracks }
            override fun onPlayerError(error: PlaybackException) {
                val isLocalHttp = streamUrl.startsWith("http://127.0.0.1")
                if (isLocalHttp && retryAttempt < 4) {
                    retryAttempt++
                    retryingStream = true
                } else {
                    retryingStream = false
                    errorMsg = "${error.errorCodeName}: ${error.cause?.message ?: error.localizedMessage ?: "无法解析媒体流"}"
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(retryingStream, retryAttempt) {
        if (retryingStream) {
            delay(1500L)
            player.prepare()
            player.play()
        }
    }

    LaunchedEffect(player) {
        var tick = 0
        while (true) {
            if (!isDraggingSeek) {
                currentPos = player.currentPosition.coerceAtLeast(0L)
                duration = player.duration.coerceAtLeast(0L)
            }
            if (++tick % 10 == 0 && duration > 0L) {
                onSavePosition(currentPos, duration)
            }
            delay(500L)
        }
    }

    LaunchedEffect(showControls, isPlaying, locked) {
        if (showControls && isPlaying && !locked) {
            delay(3500L)
            showControls = false
        }
    }

    LaunchedEffect(gestureBadge) {
        if (gestureBadge != null) {
            delay(1000L)
            gestureBadge = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewportSize = it },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = ResizePreset.entries[resizeIndex].mode
                }
            },
            update = { view ->
                view.resizeMode = ResizePreset.entries[resizeIndex].mode
            },
            modifier = Modifier.fillMaxSize(),
        )

        // 缓冲 HUD：只读取播放器状态，不触发任何下载/磁盘 IO
        val bufferAhead = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0L) }
        androidx.compose.runtime.LaunchedEffect(player) {
            while (true) {
                bufferAhead.value = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L)
                kotlinx.coroutines.delay(500L)
            }
        }
        if (bufferAhead.value > 0L) {
            androidx.compose.material3.Surface(
                color = Color.Black.copy(alpha = 0.5f),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.TopStart)
                    .padding(12.dp),
            ) {
                androidx.compose.material3.Text(
                    "缓冲 " + (bufferAhead.value / 1000L) + "s",
                    color = Color.White,
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        if (!isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(locked) {
                        detectTapGestures(
                            onPress = {
                                val wasPlaying = player.isPlaying
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (isLongPressBoost) {
                                        isLongPressBoost = false
                                        player.setPlaybackSpeed(playbackSpeed)
                                        if (!wasPlaying) player.pause()
                                    }
                                }
                            },
                            onTap = { showControls = !showControls },
                            onDoubleTap = { offset ->
                                if (locked) return@detectTapGestures
                                val w = viewportSize.width.coerceAtLeast(1)
                                when {
                                    offset.x < w * 0.33f -> {
                                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                                        player.seekTo(target)
                                        gestureBadge = "快退 10 秒"
                                    }
                                    offset.x > w * 0.67f -> {
                                        val max = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                                        val target = (player.currentPosition + 10_000L).coerceAtMost(max)
                                        player.seekTo(target)
                                        gestureBadge = "快进 10 秒"
                                    }
                                    else -> {
                                        if (player.isPlaying) player.pause() else player.play()
                                        gestureBadge = if (player.isPlaying) "继续播放" else "已暂停"
                                    }
                                }
                            },
                            onLongPress = {
                                if (locked) return@detectTapGestures
                                isLongPressBoost = true
                                player.setPlaybackSpeed(2.0f)
                            },
                        )
                    }
                    .pointerInput(locked, duration) {
                        var mode = 0
                        var startPos = 0L
                        var startBrightness = 0.5f
                        var startVol = 0
                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

                        detectDragGestures(
                            onDragStart = {
                                if (locked) return@detectDragGestures
                                mode = 0
                                startPos = player.currentPosition.coerceAtLeast(0L)
                                val lp = activity?.window?.attributes
                                startBrightness = (lp?.screenBrightness ?: 0.5f).let { if (it < 0f) 0.5f else it }
                                startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            },
                            onDrag = { change, dragAmount ->
                                if (locked) return@detectDragGestures
                                change.consume()
                                val w = viewportSize.width.coerceAtLeast(1).toFloat()
                                val h = viewportSize.height.coerceAtLeast(1).toFloat()
                                if (mode == 0) {
                                    mode = if (abs(dragAmount.x) > abs(dragAmount.y)) 1
                                    else if (change.position.x < w * 0.5f) 2 else 3
                                }
                                when (mode) {
                                    1 -> if (duration > 0L) {
                                        isDraggingSeek = true
                                        val deltaMs = ((dragAmount.x / w) * 90_000L).toLong()
                                        val base = if (dragSeekPos > 0L) dragSeekPos else startPos
                                        dragSeekPos = (base + deltaMs).coerceIn(0L, duration)
                                        gestureBadge = "${Format.duration(dragSeekPos)} / ${Format.duration(duration)}"
                                    }
                                    2 -> {
                                        startBrightness = (startBrightness - dragAmount.y / h).coerceIn(0.05f, 1.0f)
                                        activity?.window?.let { win ->
                                            val lp = win.attributes
                                            lp.screenBrightness = startBrightness
                                            win.attributes = lp
                                        }
                                        gestureBadge = "亮度 ${(startBrightness * 100).toInt()}%"
                                    }
                                    3 -> {
                                        val deltaSteps = ((-dragAmount.y / h) * maxVol * 1.5f)
                                        val nextVol = (startVol + deltaSteps).toInt().coerceIn(0, maxVol)
                                        if (nextVol != startVol) {
                                            startVol = nextVol
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                        }
                                        gestureBadge = "音量 ${(nextVol * 100) / maxVol}%"
                                    }
                                }
                            },
                            onDragEnd = {
                                if (mode == 1 && isDraggingSeek) {
                                    player.seekTo(dragSeekPos)
                                    isDraggingSeek = false
                                    dragSeekPos = 0L
                                }
                                mode = 0
                            },
                            onDragCancel = {
                                isDraggingSeek = false
                                dragSeekPos = 0L
                                mode = 0
                            },
                        )
                    },
            )
        }

        if ((isBuffering || retryingStream) && errorMsg == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = Color.White)
                if (retryingStream) {
                    Text(
                        "正在等待 P2P 缓冲头部数据（第 $retryAttempt/4 次）…",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        if (isLongPressBoost) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp),
            ) {
                Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.FastForward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("2.0x 倍速快进中", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        gestureBadge?.let { badge ->
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val icon = when {
                        badge.startsWith("亮度") -> Icons.Rounded.BrightnessHigh
                        badge.startsWith("音量") -> Icons.AutoMirrored.Rounded.VolumeUp
                        else -> null
                    }
                    if (icon != null) {
                        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(badge, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                }
            }
        }

        errorMsg?.let { err ->
            Surface(
                color = Color.Black.copy(alpha = 0.88f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("视频暂时无法加载", color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("可能是磁力节点尚在缓冲头部数据，或该媒体封装格式不受支持。", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                    if (showDiag) {
                        Text("URL: $streamUrl\nERR: $err", color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = { showDiag = !showDiag }) {
                            Text(if (showDiag) "隐藏详情" else "诊断详情")
                        }
                        TextButton(onClick = {
                            errorMsg = null
                            retryAttempt = 0
                            player.prepare()
                            player.play()
                        }) { Text("重试播放") }
                    }
                }
            }
        }

        if (!isInPip) {
            AnimatedVisibility(visible = showControls, enter = fadeIn(), exit = fadeOut()) {
                if (locked) {
                    Box(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.6f),
                            shape = CircleShape,
                            modifier = Modifier.align(Alignment.CenterStart),
                        ) {
                            IconButton(onClick = { locked = false }) {
                                Icon(Icons.Rounded.Lock, contentDescription = "解锁屏幕", tint = Color.White)
                            }
                        }
                    }
                } else {
                    PlayerHudOverlay(
                        title = title,
                        liveTask = liveTask,
                        isPlaying = isPlaying,
                        currentPos = if (isDraggingSeek) dragSeekPos else currentPos,
                        duration = duration,
                        playbackSpeed = playbackSpeed,
                        resizeLabel = ResizePreset.entries[resizeIndex].label,
                        onBack = onBack,
                        onLock = { locked = true },
                        onTogglePlay = { if (player.isPlaying) player.pause() else player.play() },
                        onSeekBy = { delta ->
                            val max = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                            player.seekTo((player.currentPosition + delta).coerceIn(0L, max))
                        },
                        onScrub = { newPos ->
                            isDraggingSeek = true
                            dragSeekPos = newPos
                        },
                        onScrubFinish = {
                            player.seekTo(dragSeekPos)
                            isDraggingSeek = false
                        },
                        onCycleResize = { resizeIndex = (resizeIndex + 1) % ResizePreset.entries.size },
                        onOpenSpeed = { showSpeedDialog = true },
                        onOpenTracks = { showTrackDialog = true },
                        onToggleOrientation = onToggleOrientation,
                        onEnterPip = onEnterPip,
                    )
                }
            }
        }
    }

    if (showSpeedDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text("播放倍速") },
            text = {
                Column {
                    SPEED_OPTIONS.forEach { spd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    playbackSpeed = spd
                                    player.setPlaybackSpeed(spd)
                                    showSpeedDialog = false
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${spd}x",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (spd == playbackSpeed) FontWeight.Bold else FontWeight.Normal,
                                color = if (spd == playbackSpeed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSpeedDialog = false }) { Text("关闭") } },
        )
    }

    if (showTrackDialog) {
        TrackPickerDialog(
            tracks = tracks,
            onSelectTrack = { group, index ->
                player.trackSelectionParameters = player.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(group.type, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
                    .build()
                showTrackDialog = false
            },
            onDisableSubtitles = {
                player.trackSelectionParameters = player.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                showTrackDialog = false
            },
            onDismiss = { showTrackDialog = false },
        )
    }
}

@Composable
private fun PlayerHudOverlay(
    title: String,
    liveTask: TaskEntity?,
    isPlaying: Boolean,
    currentPos: Long,
    duration: Long,
    playbackSpeed: Float,
    resizeLabel: String,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onScrub: (Long) -> Unit,
    onScrubFinish: () -> Unit,
    onCycleResize: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenTracks: () -> Unit,
    onToggleOrientation: () -> Unit,
    onEnterPip: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (liveTask != null && liveTask.state == TaskState.RUNNING.name) {
                    Text(
                        "边下边播 · ${Format.speed(liveTask.speed)} (${Format.percent(liveTask.downloaded, liveTask.total)}%)",
                        color = Color(0xFF38BDF8),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            IconButton(onClick = onOpenTracks) {
                Icon(Icons.Rounded.Subtitles, contentDescription = "音轨与字幕", tint = Color.White)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                IconButton(onClick = onEnterPip) {
                    Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "画中画", tint = Color.White)
                }
            }
            IconButton(onClick = onToggleOrientation) {
                Icon(Icons.Rounded.ScreenRotation, contentDescription = "旋转", tint = Color.White)
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Format.duration(currentPos), color = Color.White, style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = if (duration > 0L) (currentPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { frac -> if (duration > 0L) onScrub((frac * duration).toLong()) },
                    onValueChangeFinished = onScrubFinish,
                    colors = SliderDefaults.colors(thumbColor = Color(0xFF38BDF8), activeTrackColor = Color(0xFF38BDF8)),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text(Format.duration(duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onLock) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = "锁屏", tint = Color.White)
                    }
                    IconButton(onClick = { onSeekBy(-10_000L) }) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "后退10秒", tint = Color.White)
                    }
                    IconButton(onClick = onTogglePlay) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "播放/暂停",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(onClick = { onSeekBy(10_000L) }) {
                        Icon(Icons.Rounded.Forward10, contentDescription = "前进10秒", tint = Color.White)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onOpenSpeed) {
                        Icon(Icons.Rounded.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("${playbackSpeed}x", color = Color.White)
                    }
                    TextButton(onClick = onCycleResize) {
                        Icon(Icons.Rounded.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(resizeLabel, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackPickerDialog(
    tracks: Tracks,
    onSelectTrack: (Tracks.Group, Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("音轨与字幕") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("音轨", style = MaterialTheme.typography.titleSmall)
                if (audioGroups.isEmpty()) {
                    Text("无可选音轨", style = MaterialTheme.typography.bodySmall)
                } else {
                    audioGroups.forEach { group ->
                        for (i in 0 until group.length) {
                            val fmt = group.getTrackFormat(i)
                            val label = fmt.label ?: fmt.language ?: "音轨 #${i + 1}"
                            val selected = group.isTrackSelected(i)
                            Text(
                                text = (if (selected) "✓ " else "   ") + label,
                                modifier = Modifier.fillMaxWidth().clickable { onSelectTrack(group, i) }.padding(vertical = 6.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text("字幕", style = MaterialTheme.typography.titleSmall)
                Text(
                    "关闭字幕",
                    modifier = Modifier.fillMaxWidth().clickable { onDisableSubtitles() }.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.secondary,
                )
                textGroups.forEach { group ->
                    for (i in 0 until group.length) {
                        val fmt = group.getTrackFormat(i)
                        val label = fmt.label ?: fmt.language ?: "字幕 #${i + 1}"
                        val selected = group.isTrackSelected(i)
                        Text(
                            text = (if (selected) "✓ " else "   ") + label,
                            modifier = Modifier.fillMaxWidth().clickable { onSelectTrack(group, i) }.padding(vertical = 6.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
