package com.teaching.magnetplayer.engine

import android.content.Context
import android.os.Build
import android.util.Log
import com.teaching.magnetplayer.util.TorrentMetaInfo
import com.teaching.magnetplayer.util.TorrentParser
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 迅雷 P2P SDK 反射桥接实现。
 *
 * 磁力的正确流程（与原版 g/n.smali、f/f.smali 一致）：
 *  1. [resolveMagnet] 调用 addMagentTask，让 SDK 先把 .torrent 元数据下载到缓存目录；
 *  2. 轮询 getTaskInfo 直到 TASK_SUCCESS（或磁盘上出现可解析的 .torrent）；
 *  3. 用 getTorrentInfo / 内置 Bencode 解析器得到文件列表，供用户勾选；
 *  4. 用户确认后，[addTorrent] 以选中的文件索引创建真正的 BT 下载任务；
 *  5. 边下边播时 [localUrl] 用 getLoclUrl 换取本地 HTTP 代理地址。
 */
class XunleiEngine(private val context: Context) : TorrentEngine {

    override val id: String = "xunlei"
    override val displayName: String = "迅雷 P2P 内核"

    private val lock = Any()
    private var loader: ClassLoader? = null
    private var helperClass: Class<*>? = null
    private var managerClass: Class<*>? = null
    private var helper: Any? = null
    private var manager: Any? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var sdkVersion: String = "未初始化"

    @Volatile
    private var lastInitError: String? = null

    @Volatile
    private var currentSpeedLimitKiB: Int = 0

    private val metricsMap = ConcurrentHashMap<String, SdkCallMetric>()
    private val traceRing = ArrayDeque<String>(MAX_TRACES)

    private val _telemetry = MutableStateFlow(buildTelemetry())
    override val telemetry: StateFlow<EngineTelemetry> = _telemetry.asStateFlow()

    private fun nativeLibPresent(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, "libxl_thunder_sdk.so").exists()

    private fun dexAssetPresent(): Boolean = try {
        context.assets.open(SDK_DEX_ASSET).close()
        true
    } catch (_: Throwable) {
        false
    }

    @Volatile
    private var libraryProbe: Boolean? = null

    /** 真实探测：解压到 nativeLibraryDir 或直接 System.loadLibrary 成功，两者满足其一即可。 */
    private fun libraryLoadable(): Boolean {
        libraryProbe?.let { return it }
        val ok = runCatching { System.loadLibrary("xl_thunder_sdk"); true }.getOrDefault(false)
        libraryProbe = ok
        return ok
    }

    override fun isAvailable(): Boolean = dexAssetPresent() && (nativeLibPresent() || libraryLoadable())

    private fun ensureDexFile(): File {
        val out = File(context.filesDir, SDK_DEX_ASSET)
        if (out.exists() && out.length() > 0) return out
        context.assets.open(SDK_DEX_ASSET).use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        return out
    }

    /** dex 必须是只读文件，否则 Android 14+ 会拒绝加载（可为任意 API）。 */
    private fun ensureReadOnlyDexFile(): File {
        val out = ensureDexFile()
        runCatching {
            if (out.canWrite()) {
                out.setReadable(true, false)
                out.setWritable(false, false)
                out.setExecutable(false, false)
            }
        }
        recordTrace("dex 文件: ${out.absolutePath} 只读=${!out.canWrite()} size=${out.length()}")
        return out
    }

    /** 按绝对路径预加载 SDK 依赖的原生库（部分 Android 14 ROM 只允许这种加载方式）。 */
    private fun preloadNativeLibraries() {
        val dir = File(context.applicationInfo.nativeLibraryDir)
        listOf("libxl_thunder_sdk.so", "libxl_stat.so", "libxluagc.so").forEach { name ->
            val f = File(dir, name)
            if (!f.exists()) return@forEach
            runCatching { System.load(f.absolutePath) }
                .onFailure { recordTrace("预加载失败 $name: ${it.message}") }
                .onSuccess { recordTrace("预加载成功 $name") }
        }
    }

    private fun ensureTrailingSlash(dir: String): String = if (dir.endsWith("/")) dir else "$dir/"

    override suspend fun init(): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (initialized) return@synchronized true
            if (!isAvailable()) {
                val reason = "缺少 armeabi-v7a 原生库或 dex 资产（nativeDir=${context.applicationInfo.nativeLibraryDir}）"
                lastInitError = reason
                recordTrace("init 跳过：$reason")
                return@synchronized false
            }
            val start = System.currentTimeMillis()
            try {
                // Android 14（targetSdk 34+）禁止从“可写文件”加载 DEX。
                // 注意：InMemoryDexClassLoader 没有 nativeLibraryDirectories 参数，
                // SDK 内部 loadLibrary("xl_stat") 会直接 UnsatisfiedLinkError，
                // 所以正确做法是「dex 置为只读 + DexClassLoader 并显式传入 nativeLibraryDir」。
                val dex = ensureReadOnlyDexFile()
                val classLoader: ClassLoader = runCatching {
                    DexClassLoader(
                        dex.absolutePath,
                        context.codeCacheDir.absolutePath,
                        context.applicationInfo.nativeLibraryDir,
                        context.classLoader,
                    )
                }.getOrElse { denied ->
                    recordTrace("DexClassLoader 被拒: ${denied.message}")
                    // 兜底：先按绝对路径预加载全部原生库，再退回内存加载
                    preloadNativeLibraries()
                    val bytes = context.assets.open(SDK_DEX_ASSET).use { it.readBytes() }
                    dalvik.system.InMemoryDexClassLoader(java.nio.ByteBuffer.wrap(bytes), context.classLoader)
                }
                val hCls = classLoader.loadClass("com.xunlei.downloadlib.XLTaskHelper")
                hCls.getDeclaredMethod("init", Context::class.java).invoke(null, context)
                val hInstance = hCls.getDeclaredMethod("instance", Context::class.java).invoke(null, context)

                val mCls = classLoader.loadClass("com.xunlei.downloadlib.XLDownloadManager")
                val mInstance = mCls.getDeclaredMethod("getInstance").invoke(null)

                this@XunleiEngine.loader = classLoader
                this@XunleiEngine.helperClass = hCls
                this@XunleiEngine.managerClass = mCls
                this@XunleiEngine.helper = hInstance
                this@XunleiEngine.manager = mInstance
                initialized = hInstance != null
                lastInitError = null
                sdkVersion = queryLibVersion(classLoader, mCls, mInstance)
                recordMetric("init", System.currentTimeMillis() - start, initialized, null)
                recordTrace("XLTaskHelper.init 成功（SDK $sdkVersion）")
            } catch (t: Throwable) {
                val root = t.cause ?: t
                val msg = "${root.javaClass.simpleName}: ${root.message.orEmpty()}"
                lastInitError = msg
                recordMetric("init", System.currentTimeMillis() - start, false, msg)
                recordTrace("XLTaskHelper.init 失败: $msg")
                Log.e(TAG, "Xunlei SDK init failed: " + Log.getStackTraceString(t))
                initialized = false
            }
            initialized
        }
    }

    private fun queryLibVersion(cl: ClassLoader, mCls: Class<*>, mInst: Any?): String = try {
        if (mInst == null) "未知" else {
            val verCls = cl.loadClass("com.xunlei.downloadlib.parameter.GetDownloadLibVersion")
            val verObj = verCls.getDeclaredConstructor().newInstance()
            mCls.getDeclaredMethod("getDownloadLibVersion", verCls).invoke(mInst, verObj)
            (verCls.getField("mVersion").get(verObj) as? String)?.takeIf { it.isNotBlank() } ?: "4.x"
        }
    } catch (_: Throwable) {
        "未知"
    }

    private fun invokeHelper(name: String, vararg args: Any?): Any? {
        if (!initialized) return null
        val h = helper ?: return null
        val cls = helperClass ?: return null
        return timedInvoke(cls, h, name, *args)
    }

    private fun invokeManager(name: String, vararg args: Any?): Any? {
        if (!initialized) return null
        val m = manager ?: return null
        val cls = managerClass ?: return null
        return timedInvoke(cls, m, name, *args)
    }

    private fun timedInvoke(cls: Class<*>, target: Any, name: String, vararg args: Any?): Any? {
        val start = System.currentTimeMillis()
        val types = Array<Class<*>>(args.size) { i ->
            when (val arg = args[i]) {
                null -> Any::class.java
                is Int -> Integer.TYPE
                is Long -> java.lang.Long.TYPE
                is Boolean -> java.lang.Boolean.TYPE
                is IntArray -> IntArray::class.java
                else -> arg.javaClass
            }
        }
        val method = try {
            cls.getDeclaredMethod(name, *types)
        } catch (_: Throwable) {
            cls.declaredMethods.firstOrNull { it.name == name && it.parameterCount == args.size }
        }
        if (method == null) {
            recordMetric(name, System.currentTimeMillis() - start, false, "NoSuchMethod")
            return null
        }
        return try {
            val res = method.invoke(target, *args)
            val cost = System.currentTimeMillis() - start
            recordMetric(name, cost, true, null)
            res
        } catch (t: Throwable) {
            val cost = System.currentTimeMillis() - start
            val root = t.cause ?: t
            val msg = "${root.javaClass.simpleName}: ${root.message.orEmpty()}"
            recordMetric(name, cost, false, msg)
            Log.w(TAG, "invoke $name failed: $msg")
            null
        }
    }

    private fun recordMetric(name: String, costMs: Long, ok: Boolean, err: String?) {
        val now = System.currentTimeMillis()
        metricsMap.compute(name) { _, prev ->
            if (prev == null) {
                SdkCallMetric(name, 1, costMs, costMs, ok, err, now)
            } else {
                prev.copy(
                    callCount = prev.callCount + 1,
                    totalDurationMs = prev.totalDurationMs + costMs,
                    lastDurationMs = costMs,
                    lastSuccess = ok,
                    lastError = err ?: prev.lastError,
                    lastTimestamp = now,
                )
            }
        }
        if (!ok || name !in SILENT_TRACE_METHODS) {
            recordTrace("$name -> ${if (ok) "OK" else "ERR($err)"} [${costMs}ms]")
        } else {
            _telemetry.value = buildTelemetry()
        }
    }

    private fun recordTrace(line: String) {
        synchronized(traceRing) {
            if (traceRing.size >= MAX_TRACES) traceRing.removeFirst()
            traceRing.addLast(line)
        }
        _telemetry.value = buildTelemetry()
    }

    private fun buildTelemetry(): EngineTelemetry = EngineTelemetry(
        engineId = id,
        engineName = displayName,
        sdkVersion = sdkVersion,
        nativeAvailable = nativeLibPresent(),
        dexAvailable = dexAssetPresent(),
        initialized = initialized,
        lastInitError = lastInitError,
        speedLimitKiB = currentSpeedLimitKiB,
        metrics = metricsMap.values.sortedByDescending { it.callCount },
        recentTraces = synchronized(traceRing) { traceRing.toList().reversed() },
    )

    private fun field(obj: Any?, name: String): Any? = try {
        obj?.javaClass?.getField(name)?.get(obj)
    } catch (_: Throwable) {
        null
    }

    private fun longField(obj: Any?, name: String): Long = (field(obj, name) as? Number)?.toLong() ?: 0L
    private fun intField(obj: Any?, name: String): Int = (field(obj, name) as? Number)?.toInt() ?: 0
    private fun strField(obj: Any?, name: String): String? = field(obj, name) as? String

    override suspend fun selfCheck(): List<SelfCheckItem> = withContext(Dispatchers.IO) {
        val nativePath = File(context.applicationInfo.nativeLibraryDir, "libxl_thunder_sdk.so")
        val items = mutableListOf<SelfCheckItem>()
        val process64 = android.os.Process.is64Bit()
        val deviceAbis = Build.SUPPORTED_ABIS.joinToString("/")
        items += SelfCheckItem(
            "进程/设备 ABI",
            !process64,
            "进程=${if (process64) "64 位" else "32 位"}; 设备=$deviceAbis" +
                if (process64) "（64 位进程无法加载 armeabi-v7a 的迅雷原生库）" else "",
        )
        val extracted = nativeLibPresent()
        val loadable = libraryLoadable()
        items += SelfCheckItem(
            "原生库 libxl_thunder_sdk.so",
            extracted || loadable,
            if (extracted) nativePath.absolutePath else if (loadable) "从 APK 内直接映射加载成功" else "缺失且无法加载（设备可能仅支持 64 位）",
        )
        items += SelfCheckItem("SDK dex 资产", dexAssetPresent(), SDK_DEX_ASSET)
        val dexFile = File(context.filesDir, SDK_DEX_ASSET)
        items += SelfCheckItem(
            "dex 可加载性",
            true,
            if (dexFile.exists()) "${dexFile.absolutePath} 只读=${!dexFile.canWrite()}" else "未落盘（首次 init 时生成）",
        )
        val initOk = init()
        items += SelfCheckItem("XLTaskHelper.init", initOk, lastInitError ?: "SDK $sdkVersion 已就绪")
        if (initOk) {
            val probe = runCatching {
                invokeHelper("getFileName", "magnet:?xt=urn:btih:7306cee4e4145438a5523fbdea309b241ad1a3df") as? String
            }.getOrNull()
            items += SelfCheckItem("getFileName 探针", !probe.isNullOrBlank(), probe?.take(40) ?: "返回空")
            val info = runCatching { invokeHelper("getTaskInfo", 0L) }.getOrNull()
            items += SelfCheckItem("getTaskInfo 探针", info != null, if (info != null) "可调用" else "返回 null（通常表示内核未启动）")
        }
        recordTrace("selfCheck: " + items.joinToString { "${it.step}=${it.ok}" })
        items
    }

    // ==================== 种子 / 磁力 解析 ====================

    override suspend fun resolveTorrent(torrentPath: String): TorrentMeta? = withContext(Dispatchers.IO) {
        if (!init()) return@withContext null
        buildMetaFromTorrentFile(torrentPath)
    }

    /** 由 .torrent 文件构建 [TorrentMeta]：优先用 SDK 索引（含 mSubPath），失败回退内置 bencode 解析。 */
    private fun buildMetaFromTorrentFile(torrentPath: String): TorrentMeta? {
        val file = File(torrentPath)
        if (!file.exists() || file.length() <= 0L) return null

        val sdkInfo = invokeHelper("getTorrentInfo", torrentPath)
        @Suppress("UNCHECKED_CAST")
        val subs = field(sdkInfo, "mSubFileInfo") as? Array<Any>
        val sdkFiles = subs?.mapNotNull { sub ->
            TorrentFileEntry(
                index = intField(sub, "mFileIndex"),
                name = strField(sub, "mFileName") ?: return@mapNotNull null,
                size = longField(sub, "mFileSize"),
                subPath = strField(sub, "mSubPath").orEmpty(),
                playUrl = strField(sub, "playUrl")?.takeIf { it.isNotBlank() },
            )
        } ?: emptyList()

        val local: TorrentMetaInfo? = TorrentParser.parseTorrentBytes(file.readBytes())

        val files = when {
            sdkFiles.isNotEmpty() -> sdkFiles
            local != null -> local.files.map { f ->
                TorrentFileEntry(
                    index = f.index,
                    name = f.name,
                    size = f.size,
                    subPath = f.path.substringBeforeLast('/', ""),
                )
            }
            else -> return null
        }
        if (files.isEmpty()) return null

        val baseFolder = strField(sdkInfo, "mMultiFileBaseFolder")?.takeIf { it.isNotBlank() }
            ?: local?.name?.takeIf { local.multiFile }

        return TorrentMeta(
            infoHash = strField(sdkInfo, "mInfoHash")?.takeIf { it.isNotBlank() } ?: local?.infoHashHex,
            name = baseFolder ?: files.firstOrNull()?.name,
            multiFile = (field(sdkInfo, "mIsMultiFiles") as? Boolean) ?: (local?.multiFile ?: (files.size > 1)),
            baseFolder = baseFolder,
            files = files,
        )
    }

    override suspend fun resolveMagnet(
        magnet: String,
        metaDir: String,
        progress: ((String) -> Unit)?,
    ): Result<TorrentResolveResult> = withContext(Dispatchers.IO) {
        try {
            if (!init()) {
                return@withContext Result.failure(IllegalStateException(lastInitError ?: "迅雷内核初始化失败"))
            }
            val parsed = TorrentParser.parseMagnet(magnet)
                ?: return@withContext Result.failure(IllegalArgumentException("不是合法的磁力链接"))
            val hash = parsed.infoHash
                ?: return@withContext Result.failure(IllegalArgumentException("磁力链接缺少有效的 btih infoHash"))

            val dir = File(metaDir).apply { mkdirs() }
            // 与原版一致：先让 SDK 自己算出种子文件名，再交给 addMagentTask
            val sdkFileName = (invokeHelper("getFileName", parsed.original) as? String)?.takeIf { it.isNotBlank() }
            val metaName = sdkFileName ?: "$hash.torrent"
            val metaFile = File(dir, metaName)
            if (metaFile.exists()) metaFile.delete()
            dir.listFiles()?.filter { it.isFile && it.extension.equals("torrent", true) }?.forEach { it.delete() }

            progress?.invoke("正在通过 DHT / Tracker 获取种子元数据…")
            val taskId = (invokeHelper("addMagentTask", parsed.original, ensureTrailingSlash(dir.absolutePath), metaName) as? Number)?.toLong() ?: -1L
            if (taskId <= 0L) {
                return@withContext Result.failure(IllegalStateException("创建元数据任务失败（taskId=$taskId）"))
            }

            var lastStatus = TaskState.UNKNOWN
            var lastError = 0
            val deadline = System.currentTimeMillis() + META_TIMEOUT_MS
            var resolved: TorrentMeta? = null
            var resolvedPath: String? = null

            while (System.currentTimeMillis() < deadline && resolved == null) {
                val info = invokeHelper("getTaskInfo", taskId)
                if (info != null) {
                    lastStatus = TaskState.fromCode(intField(info, "mTaskStatus"))
                    val err = intField(info, "mErrorCode")
                    if (err != 0) {
                        lastError = err
                        break
                    }
                    val sdkName = strField(info, "mFileName")?.takeIf { it.isNotBlank() }
                    val candidates = buildList {
                        sdkName?.let { add(File(dir, it)) }
                        add(metaFile)
                    }.filter { it.exists() && it.length() > 0L }

                    val ready = candidates.firstOrNull { f ->
                        TorrentParser.parseTorrentBytes(runCatching { f.readBytes() }.getOrDefault(ByteArray(0))) != null
                    }
                    if (ready != null) {
                        resolvedPath = ready.absolutePath
                        resolved = buildMetaFromTorrentFile(ready.absolutePath)
                    } else if (lastStatus == TaskState.SUCCESS) {
                        // 任务成功但文件不可解析：等待一次落盘
                        progress?.invoke("种子下载完成，正在解析文件列表…")
                    }
                }
                if (resolved == null) {
                    progress?.invoke(
                        when (lastStatus) {
                            TaskState.RUNNING -> "正在下载种子元数据…"
                            TaskState.SUCCESS -> "正在解析种子文件…"
                            else -> "正在连接 DHT / Tracker…"
                        }
                    )
                    delay(POLL_INTERVAL_MS)
                }
            }

            // 元数据任务到此不再需要（避免其继续占用下载通道）
            runCatching { invokeHelper("stopTask", taskId) }

            val meta = resolved
            val torrentPath = resolvedPath
            if (meta == null || torrentPath == null) {
                // 保底：有些资源 SDK 已把 .torrent 落盘但任务状态没到 SUCCESS，最后扫一遍目录
                val scanned = dir.listFiles()
                    ?.filter { it.isFile && it.extension.equals("torrent", true) && it.length() > 0 }
                    ?.maxByOrNull { it.lastModified() }
                val scannedMeta = scanned?.let { buildMetaFromTorrentFile(it.absolutePath) }
                if (scannedMeta != null && scanned != null) {
                    recordTrace("resolveMagnet 回退扫描成功: ${scanned.name}")
                    return@withContext Result.success(
                        TorrentResolveResult(
                            meta = scannedMeta,
                            torrentPath = scanned.absolutePath,
                            displayName = scannedMeta.name ?: hash.take(12),
                        )
                    )
                }
                val reason = when {
                    lastError != 0 -> "获取种子失败（错误码 $lastError，最后状态 ${lastStatus.label}）"
                    else -> "获取种子超时（${META_TIMEOUT_MS / 1000} 秒，最后状态 ${lastStatus.label}）：可能是无人做种、端口被封或网络受限"
                }
                recordTrace("resolveMagnet 失败: $reason")
                return@withContext Result.failure(IllegalStateException(reason))
            }

            recordTrace("resolveMagnet 成功: ${meta.files.size} 个文件, hash=$hash")
            Result.success(
                TorrentResolveResult(
                    meta = meta,
                    torrentPath = torrentPath,
                    displayName = meta.name ?: parsed.displayName ?: meta.files.firstOrNull()?.name ?: hash.take(12),
                )
            )
        } catch (t: Throwable) {
            recordTrace("resolveMagnet 异常: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
            Result.failure(t)
        }
    }

    // ==================== 任务创建与控制 ====================

    override suspend fun addTorrent(torrentPath: String, saveDir: String, fileIndexes: IntArray?, streamingOnly: Boolean): Long =
        withContext(Dispatchers.IO) {
            if (!init()) return@withContext -1L
            val dir = ensureTrailingSlash(saveDir)
            File(dir).mkdirs()
            val indexes = fileIndexes ?: IntArray(0)
            (invokeHelper("addTorrentTask", torrentPath, dir, indexes) as? Number)?.toLong() ?: -1L
        }

    override suspend fun addMagnet(magnet: String, saveDir: String, fileName: String?): Long =
        withContext(Dispatchers.IO) {
            if (!init()) return@withContext -1L
            val dir = ensureTrailingSlash(saveDir)
            File(dir).mkdirs()
            val resolvedName = fileName?.takeIf { it.isNotBlank() }
                ?: (invokeHelper("getFileName", magnet) as? String)?.takeIf { it.isNotBlank() }
                ?: "meta_${System.currentTimeMillis()}.torrent"
            (invokeHelper("addMagentTask", magnet, dir, resolvedName) as? Number)?.toLong() ?: -1L
        }

    override suspend fun addThunder(thunderUrl: String, saveDir: String, fileName: String?): Long =
        withContext(Dispatchers.IO) {
            if (!init()) return@withContext -1L
            val dir = ensureTrailingSlash(saveDir)
            File(dir).mkdirs()
            val resolvedName = fileName?.takeIf { it.isNotBlank() }
                ?: (invokeHelper("getFileName", thunderUrl) as? String).orEmpty()
            (invokeHelper("addThunderTask", thunderUrl, dir, resolvedName) as? Number)?.toLong() ?: -1L
        }

    override fun snapshot(taskId: Long): TaskSnapshot {
        val info = invokeHelper("getTaskInfo", taskId)
        if (info == null) return TaskSnapshot(taskId, TaskState.UNKNOWN, 0, 0, 0, -1)
        return TaskSnapshot(
            taskId = (field(info, "mTaskId") as? Number)?.toLong() ?: taskId,
            state = TaskState.fromCode(intField(info, "mTaskStatus")),
            downloaded = longField(info, "mDownloadSize"),
            total = longField(info, "mFileSize"),
            speed = longField(info, "mDownloadSpeed"),
            errorCode = intField(info, "mErrorCode"),
            fileName = strField(info, "mFileName").orEmpty(),
            p2pSpeed = longField(info, "mP2PSpeed"),
            p2sSpeed = longField(info, "mP2SSpeed"),
            originSpeed = longField(info, "mOriginSpeed"),
            dcdnSpeed = longField(info, "mAdditionalResDCDNSpeed"),
            vipSpeed = longField(info, "mAdditionalResVipSpeed"),
            resourceCount = intField(info, "mAdditionalResCount"),
        )
    }

    override fun subFiles(taskId: Long): List<TorrentFileEntry> {
        val result = mutableListOf<TorrentFileEntry>()
        var misses = 0
        for (index in 0 until 512) {
            val detail = invokeHelper("getBtSubTaskInfo", taskId, index)
            if (detail == null) {
                if (++misses >= 8) break
                continue
            }
            val taskInfo = field(detail, "mTaskInfo")
            val name = strField(taskInfo, "mFileName")
            val size = longField(taskInfo, "mFileSize")
            if (name.isNullOrBlank() && size <= 0L) {
                if (++misses >= 8) break
                continue
            }
            misses = 0
            result += TorrentFileEntry(
                index = intField(detail, "mFileIndex"),
                name = name ?: "file_$index",
                size = size,
                downloaded = longField(taskInfo, "mDownloadSize"),
                state = TaskState.fromCode(intField(taskInfo, "mTaskStatus")),
                isSelected = (field(detail, "mIsSelect") as? Boolean) ?: true,
            )
        }
        return result
    }

    override fun localUrl(filePath: String): String? {
        val url = invokeHelper("getLoclUrl", filePath) as? String
        recordTrace("getLoclUrl($filePath) -> ${url ?: "null"}")
        return url?.takeIf { it.isNotBlank() }
    }

    override fun prioritizeSubTask(taskId: Long, fileIndex: Int) {
        invokeHelper("setSubTaskPrior", taskId, fileIndex)
        invokeHelper("startDcdn", taskId, fileIndex)
    }

    override fun setSpeedLimit(downloadKiB: Int) {
        currentSpeedLimitKiB = downloadKiB.coerceAtLeast(0)
        val limit = if (currentSpeedLimitKiB == 0) -1L else currentSpeedLimitKiB.toLong()
        invokeManager("setSpeedLimit", limit, -1L)
        _telemetry.value = buildTelemetry()
    }

    override fun pause(taskId: Long) {
        invokeHelper("stopTask", taskId)
    }

    override fun resume(taskId: Long) {
        invokeHelper("startTask", taskId)
    }

    override fun remove(taskId: Long, saveDir: String?) {
        invokeHelper("deleteTask", taskId, saveDir ?: "")
    }

    companion object {
        private const val TAG = "XunleiEngine"
        private const val MAX_TRACES = 30
        private const val META_TIMEOUT_MS = 150_000L
        private const val POLL_INTERVAL_MS = 700L
        private val SILENT_TRACE_METHODS = setOf("getTaskInfo", "getBtSubTaskInfo")
        const val SDK_DEX_ASSET = "xunlei-sdk.dex"
    }
}
