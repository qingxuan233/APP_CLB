package com.teaching.magnetplayer.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.teaching.magnetplayer.AppContainer
import com.teaching.magnetplayer.data.BandwidthSample
import com.teaching.magnetplayer.data.HistoryEntity
import com.teaching.magnetplayer.data.PlaybackPrepareResult
import com.teaching.magnetplayer.data.PlaybackTarget
import com.teaching.magnetplayer.data.SettingsRepository
import com.teaching.magnetplayer.data.TaskController
import com.teaching.magnetplayer.data.TaskEntity
import com.teaching.magnetplayer.data.TaskFileEntity
import com.teaching.magnetplayer.data.ThemeMode
import com.teaching.magnetplayer.data.TorrentPreview
import com.teaching.magnetplayer.data.UserSettings
import com.teaching.magnetplayer.engine.EngineMode
import com.teaching.magnetplayer.engine.EngineTelemetry
import com.teaching.magnetplayer.engine.TaskState
import com.teaching.magnetplayer.util.MagnetParser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal fun String.shortLabel(): String = when (this) {
    "xunlei" -> "迅雷 P2P"
    "pure" -> "内置 BT"
    else -> "演示内核"
}

enum class TaskFilter(val label: String) {
    ALL("全部"),
    ACTIVE("下载中"),
    COMPLETED("已完成"),
    PAUSED("已暂停"),
}

sealed interface UiEvent {
    data class Toast(val message: String) : UiEvent
    data class LaunchPlayer(val target: PlaybackTarget, val defaultSpeed: Float) : UiEvent
}

data class PendingPlayRequest(
    val task: TaskEntity,
    val file: TaskFileEntity? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    val controller: TaskController,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {

    val settings: StateFlow<UserSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val tasks: StateFlow<List<TaskEntity>> = controller.observeTasks()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val history: StateFlow<List<HistoryEntity>> = controller.observeHistory()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val telemetry: StateFlow<EngineTelemetry> = controller.activeEngine
        .flatMapLatest { it.telemetry }
        .stateIn(viewModelScope, SharingStarted.Eagerly, controller.activeEngine.value.telemetry.value)

    val bandwidthSamples: StateFlow<List<BandwidthSample>> = controller.bandwidthSamples

    private val _taskFilter = MutableStateFlow(TaskFilter.ALL)
    val taskFilter: StateFlow<TaskFilter> = _taskFilter.asStateFlow()

    private val _taskQuery = MutableStateFlow("")
    val taskQuery: StateFlow<String> = _taskQuery.asStateFlow()

    val filteredTasks: StateFlow<List<TaskEntity>> = combine(tasks, _taskFilter, _taskQuery) { list, filter, query ->
        list.filter { t ->
            val matchFilter = when (filter) {
                TaskFilter.ALL -> true
                TaskFilter.ACTIVE -> t.state == TaskState.RUNNING.name ||
                    t.state == TaskState.IDLE.name ||
                    t.state == TaskState.RESOLVING.name
                TaskFilter.COMPLETED -> t.state == TaskState.SUCCESS.name
                TaskFilter.PAUSED -> t.state == TaskState.STOPPED.name || t.state == TaskState.FAILED.name
            }
            val q = query.trim()
            val matchQuery = q.isEmpty() || t.name.contains(q, ignoreCase = true) || t.infoHash.contains(q, ignoreCase = true)
            matchFilter && matchQuery
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _historyQuery = MutableStateFlow("")
    val historyQuery: StateFlow<String> = _historyQuery.asStateFlow()

    val filteredHistory: StateFlow<List<HistoryEntity>> = combine(history, _historyQuery) { list, query ->
        val q = query.trim()
        if (q.isEmpty()) list else list.filter { it.name.contains(q, ignoreCase = true) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 磁力元数据解析进度文案（“正在连接 DHT…”等），null 表示未在解析。 */
    private val _resolveProgress = MutableStateFlow<String?>(null)
    val resolveProgress: StateFlow<String?> = _resolveProgress.asStateFlow()

    private val _preparingPlay = MutableStateFlow(false)
    val preparingPlay: StateFlow<Boolean> = _preparingPlay.asStateFlow()

    private val _torrentPreview = MutableStateFlow<TorrentPreview?>(null)
    val torrentPreview: StateFlow<TorrentPreview?> = _torrentPreview.asStateFlow()

    private val _detailTaskId = MutableStateFlow<Long?>(null)
    val detailTask: StateFlow<TaskEntity?> = combine(tasks, _detailTaskId) { list, id ->
        if (id == null) null else list.firstOrNull { it.id == id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val detailFiles: StateFlow<List<TaskFileEntity>> = _detailTaskId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else controller.observeTaskFiles(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _clipboardCandidate = MutableStateFlow<String?>(null)
    val clipboardCandidate: StateFlow<String?> = _clipboardCandidate.asStateFlow()

    private var dismissedClipboardValue: String? = null

    private val _pendingMobilePlay = MutableStateFlow<PendingPlayRequest?>(null)
    val pendingMobilePlay: StateFlow<PendingPlayRequest?> = _pendingMobilePlay.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: Flow<UiEvent> = _events.asSharedFlow()

    fun setTaskFilter(filter: TaskFilter) { _taskFilter.value = filter }
    fun setTaskQuery(q: String) { _taskQuery.value = q }
    fun setHistoryQuery(q: String) { _historyQuery.value = q }

    fun openTaskDetail(taskId: Long) { _detailTaskId.value = taskId }
    fun closeTaskDetail() { _detailTaskId.value = null }

    fun onClipboardText(raw: String?) {
        if (!settings.value.clipboardWatch) return
        val extracted = MagnetParser.extractLink(raw) ?: return
        if (extracted == dismissedClipboardValue) return
        _clipboardCandidate.value = extracted
    }

    fun dismissClipboardCandidate() {
        dismissedClipboardValue = _clipboardCandidate.value
        _clipboardCandidate.value = null
    }

    /**
     * 统一入口：
     * - 磁力链接 → 先解析元数据，弹出文件选择面板（[torrentPreview]），用户勾选后再下载/播放；
     * - 迅雷链接 → 直接创建任务。
     */
    fun createLinkTask(rawLink: String, autoPlay: Boolean = false, onSuccess: (() -> Unit)? = null) {
        val link = com.teaching.magnetplayer.util.TorrentParser.extractLink(rawLink) ?: rawLink.trim()
        if (com.teaching.magnetplayer.util.TorrentParser.isMagnet(link)) {
            previewMagnet(link)
            return
        }
        viewModelScope.launch {
            _busy.value = true
            controller.createLinkTask(link)
                .onSuccess { task ->
                    _clipboardCandidate.value = null
                    _events.tryEmit(UiEvent.Toast("已添加：${task.name}"))
                    onSuccess?.invoke()
                    if (autoPlay) requestPlay(task)
                }
                .onFailure {
                    _events.tryEmit(UiEvent.Toast(it.message ?: "解析失败"))
                }
            _busy.value = false
        }
    }

    /** 本地视频播放（不依赖任何下载内核）。 */
    fun playLocalVideo(uri: Uri) {
        viewModelScope.launch {
            when (val r = controller.prepareLocalPlayback(uri)) {
                is PlaybackPrepareResult.Ready ->
                    _events.tryEmit(UiEvent.LaunchPlayer(r.target, settings.value.defaultPlaybackSpeed))
                is PlaybackPrepareResult.Error -> _events.tryEmit(UiEvent.Toast(r.message))
            }
        }
    }

    /** 当前生效内核名称（用于首页标识 + 排障）。 */
    val engineName: StateFlow<String> = controller.activeEngine
        .map { engine ->
            when (engine.id) {
                "xunlei" -> "迅雷 P2P"
                "pure" -> "内置 BT"
                else -> "演示内核"
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, controller.activeEngine.value.id.shortLabel())

    /** 长文本错误（可复制），用于替代 Toast 展示真正的失败原因。 */
    private val _errorText = MutableStateFlow<String?>(null)
    val errorText: StateFlow<String?> = _errorText.asStateFlow()

    fun dismissError() { _errorText.value = null }

    /** 统一错误出口：UI 提示 + 本地日志（用户可直接复制发送）。 */
    private fun reportError(message: String, throwable: Throwable? = null) {
        _errorText.value = message
        com.teaching.magnetplayer.util.ErrorSink.record(message, throwable)
    }

    /** 最近一次解析失败的链接，供错误框“重试”使用。 */
    private var lastFailedLink: String? = null

    fun retryLastParse() {
        val link = lastFailedLink ?: return
        _errorText.value = null
        previewMagnet(link)
    }

    // ==================== 磁力搜索 ====================

    /** 每次搜索都按当前设置构建（新增/修改 Torznab 索引器后立即生效）。 */
    private fun searchRepo() = com.teaching.magnetplayer.search.MagnetSearchRepository.fromConfig(
        settings.value.torznabUrl,
        settings.value.torznabKey,
    )

    /** 保存自定义索引器（Jackett / Prowlarr 的 Torznab 地址 + API Key）。 */
    fun saveTorznab(url: String, key: String) {
        viewModelScope.launch {
            settingsRepo.setTorznab(url, key)
            _events.tryEmit(UiEvent.Toast(if (url.isBlank()) "已清除自定义索引器" else "已保存自定义索引器"))
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<com.teaching.magnetplayer.search.MagnetSearchResult>>(emptyList())
    val searchResults: StateFlow<List<com.teaching.magnetplayer.search.MagnetSearchResult>> = _searchResults.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _searchInfo = MutableStateFlow<String?>(null)
    val searchInfo: StateFlow<String?> = _searchInfo.asStateFlow()

    fun setSearchQuery(q: String) { _searchQuery.value = q }

    /** 一键起播：解析 → 自动选最大视频 → 只下该文件 → 直接进播放器。 */
    fun quickPlay(magnet: String) {
        viewModelScope.launch {
            _busy.value = true
            _resolveProgress.value = "正在准备边下边播…"
            when (val r = controller.quickPlay(magnet) { msg -> _resolveProgress.value = msg }) {
                is PlaybackPrepareResult.Ready ->
                    _events.tryEmit(UiEvent.LaunchPlayer(r.target, settings.value.defaultPlaybackSpeed))
                is PlaybackPrepareResult.Error -> reportError(r.message)
            }
            _resolveProgress.value = null
            _busy.value = false
        }
    }

    /** 点击搜索结果时构造带 dn 的磁力链接（便于解析后显示片名）。 */
    fun magnetFor(result: com.teaching.magnetplayer.search.MagnetSearchResult): String =
        com.teaching.magnetplayer.search.magnetLinkOf(result)

    fun runSearch() {
        val q = _searchQuery.value.trim()
        if (q.isEmpty() || _searching.value) return
        viewModelScope.launch {
            _searching.value = true
            _searchInfo.value = null
            val outcome = runCatching { searchRepo().search(q) }.getOrDefault(
                com.teaching.magnetplayer.search.SearchOutcome(emptyList(), emptyList())
            )
            _searchResults.value = outcome.results
            _searchInfo.value = buildString {
                append("共 ${outcome.results.size} 条结果")
                if (outcome.failedProviders.isNotEmpty()) {
                    append("；无响应：")
                    append(outcome.failedProviders.joinToString("、"))
                    append("（可能被网络屏蔽）")
                }
            }
            if (outcome.results.isEmpty()) _events.tryEmit(UiEvent.Toast("没有搜索到结果"))
            _searching.value = false
        }
    }
    fun dismissSelfCheck() { _selfCheck.value = null }

    private val _selfCheck = MutableStateFlow<List<com.teaching.magnetplayer.engine.SelfCheckItem>?>(null)
    val selfCheck: StateFlow<List<com.teaching.magnetplayer.engine.SelfCheckItem>?> = _selfCheck.asStateFlow()

    /** 运行内核自检，失败项直接以 Toast 汇总提示。 */
    fun runSelfCheck() {
        viewModelScope.launch {
            _busy.value = true
            val items = runCatching { controller.runSelfCheck() }.getOrDefault(emptyList())
            _selfCheck.value = items
            // 结果交给弹窗展示（长文本 Toast 会遮住底部导航）
            val failed = items.count { !it.ok }
            _events.tryEmit(UiEvent.Toast(if (failed == 0) "自检通过（${items.size} 项）" else "自检有 $failed 项异常，点开查看"))
            _busy.value = false
        }
    }

    /** 解析磁力链接的种子元数据，成功后打开文件选择面板。 */
    fun previewMagnet(link: String) {
        viewModelScope.launch {
            _busy.value = true
            _resolveProgress.value = "正在解析磁力链接…"
            val result = controller.previewMagnet(link) { msg -> _resolveProgress.value = msg }
            result
                .onSuccess { preview ->
                    _clipboardCandidate.value = null
                    _torrentPreview.value = preview
                    _events.tryEmit(UiEvent.Toast("已识别种子：${preview.meta.files.size} 个文件"))
                }
                .onFailure { e ->
                    lastFailedLink = link
                    val msg = e.message ?: "磁力解析失败"
                    if (msg.length > 60) reportError(msg)
                    else _events.tryEmit(UiEvent.Toast(msg))
                }
            _resolveProgress.value = null
            _busy.value = false
        }
    }

    fun previewTorrent(uri: Uri) {
        viewModelScope.launch {
            _busy.value = true
            controller.previewTorrent(uri)
                .onSuccess { _torrentPreview.value = it }
                .onFailure { _events.tryEmit(UiEvent.Toast(it.message ?: "种子解析失败")) }
            _busy.value = false
        }
    }

    fun dismissTorrentPreview() { _torrentPreview.value = null }

    fun confirmCreateTorrent(
        preview: TorrentPreview,
        selectedIndexes: IntArray,
        autoPlay: Boolean,
        streamingOnly: Boolean = false,
    ) {
        viewModelScope.launch {
            _busy.value = true
            controller.createTorrentTask(preview, selectedIndexes, streamingOnly)
                .onSuccess { task ->
                    _torrentPreview.value = null
                    _events.tryEmit(UiEvent.Toast("已创建任务：${task.name}"))
                    if (autoPlay) requestPlay(task)
                }
                .onFailure {
                    _events.tryEmit(UiEvent.Toast(it.message ?: "创建失败"))
                }
            _busy.value = false
        }
    }

    fun requestPlay(task: TaskEntity, file: TaskFileEntity? = null) {
        val warn = settings.value.warnMobileData && task.engine != "mock" && controller.isUsingMeteredNetwork()
        if (warn) {
            _pendingMobilePlay.value = PendingPlayRequest(task, file)
        } else {
            executePlay(task, file)
        }
    }

    fun confirmMobilePlay() {
        val req = _pendingMobilePlay.value ?: return
        _pendingMobilePlay.value = null
        executePlay(req.task, req.file)
    }

    fun dismissMobilePlay() { _pendingMobilePlay.value = null }

    private fun executePlay(task: TaskEntity, file: TaskFileEntity?) {
        viewModelScope.launch {
            _preparingPlay.value = true
            try {
                when (val result = controller.preparePlayback(task, file, settings.value.resumePlayback)) {
                    is PlaybackPrepareResult.Ready ->
                        _events.tryEmit(UiEvent.LaunchPlayer(result.target, settings.value.defaultPlaybackSpeed))
                    is PlaybackPrepareResult.Error ->
                        _events.tryEmit(UiEvent.Toast(result.message))
                }
            } finally {
                _preparingPlay.value = false
            }
        }
    }

    fun resumeFromHistory(item: HistoryEntity) {
        viewModelScope.launch {
            val existingTask = if (item.taskId > 0L) tasks.value.firstOrNull { it.id == item.taskId } else null
            if (existingTask != null) {
                executePlay(existingTask, null)
                return@launch
            }
            val resumePos = if (settings.value.resumePlayback && item.durationMs > 0 && item.positionMs < item.durationMs - 5_000L) {
                item.positionMs
            } else {
                0L
            }
            val url = if (item.filePath.startsWith("http")) item.filePath else "file://" + item.filePath
            _events.tryEmit(
                UiEvent.LaunchPlayer(
                    PlaybackTarget(url, item.name, item.id, resumePos, item.taskId),
                    settings.value.defaultPlaybackSpeed,
                )
            )
        }
    }

    fun pause(task: TaskEntity) { viewModelScope.launch { controller.pause(task) } }
    fun resume(task: TaskEntity) { viewModelScope.launch { controller.resume(task) } }
    fun pauseAll() { viewModelScope.launch { controller.pauseAll() } }
    fun resumeAll() { viewModelScope.launch { controller.resumeAll() } }
    fun removeWithFiles(task: TaskEntity) {
        viewModelScope.launch { controller.remove(task, deleteFiles = true) }
    }

    fun remove(task: TaskEntity) {
        viewModelScope.launch {
            if (_detailTaskId.value == task.id) _detailTaskId.value = null
            controller.remove(task)
            _events.tryEmit(UiEvent.Toast("已删除：${task.name}"))
        }
    }
    fun clearCompleted() {
        viewModelScope.launch {
            controller.clearCompleted()
            _events.tryEmit(UiEvent.Toast("已清理已完成任务"))
        }
    }
    fun injectMockFailure(task: TaskEntity) { controller.injectMockFailure(task) }
    fun deleteHistory(id: Long) { viewModelScope.launch { controller.deleteHistory(id) } }
    fun clearHistory() { viewModelScope.launch { controller.clearHistory() } }

    fun setThemeMode(mode: ThemeMode) { viewModelScope.launch { settingsRepo.setThemeMode(mode) } }
    fun setDynamicColor(v: Boolean) { viewModelScope.launch { settingsRepo.setDynamicColor(v) } }
    fun setEngineMode(mode: EngineMode) { viewModelScope.launch { settingsRepo.setEngineMode(mode) } }
    fun setMaxSpeedKiB(kib: Int) { viewModelScope.launch { settingsRepo.setMaxDownloadSpeedKiB(kib) } }
    fun setDefaultPlaybackSpeed(speed: Float) { viewModelScope.launch { settingsRepo.setDefaultPlaybackSpeed(speed) } }
    fun setResumePlayback(v: Boolean) { viewModelScope.launch { settingsRepo.setResumePlayback(v) } }
    fun setWarnMobileData(v: Boolean) { viewModelScope.launch { settingsRepo.setWarnMobileData(v) } }
    fun setClipboardWatch(v: Boolean) { viewModelScope.launch { settingsRepo.setClipboardWatch(v) } }

    fun buildTelemetryCsv(): String = controller.buildTelemetryCsv()

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(container.controller, container.settingsRepository) as T
        }
    }
}
