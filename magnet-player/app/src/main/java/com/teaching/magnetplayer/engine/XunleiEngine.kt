package com.teaching.magnetplayer.engine

import android.content.Context
import android.util.Log
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 迅雷 P2P SDK 反射桥接实现：
 * - 完整适配磁力两段式解析（addMagentTask 下载 .torrent -> getTorrentInfo -> addTorrentTask）
 * - 自动保证传给原生 SDK 的保存目录带尾部 '/'
 * - 在 Android 14+/HyperOS 4 上通过 App.registerReceiver 兼容层解决 RECEIVER_EXPORTED 限制
 */
class XunleiEngine(private val context: Context) : TorrentEngine {

    override val id: String = "xunlei"
    override val displayName: String = "迅雷 P2P 内核"

    private val lock = Any()
    private var loader: DexClassLoader? = null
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

    override fun isAvailable(): Boolean = nativeLibPresent() && dexAssetPresent()

    private fun ensureDexFile(): File {
        val out = File(context.filesDir, SDK_DEX_ASSET)
        if (out.exists() && out.length() > 0) return out
        context.assets.open(SDK_DEX_ASSET).use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        return out
    }

    private fun ensureTrailingSlash(dir: String): String =
        if (dir.endsWith("/")) dir else "$dir/"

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
                val dex = ensureDexFile()
                val classLoader = DexClassLoader(
                    dex.absolutePath,
                    context.codeCacheDir.absolutePath,
                    context.applicationInfo.nativeLibraryDir,
                    context.classLoader,
                )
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

    private fun queryLibVersion(cl: DexClassLoader, mCls: Class<*>, mInst: Any?): String = try {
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

    override suspend fun resolveTorrent(torrentPath: String): TorrentMeta? = withContext(Dispatchers.IO) {
        if (!init()) return@withContext null
        val info = invokeHelper("getTorrentInfo", torrentPath) ?: return@withContext null
        @Suppress("UNCHECKED_CAST")
        val subs = field(info, "mSubFileInfo") as? Array<Any>
        val files = subs?.mapNotNull { sub ->
            TorrentFileEntry(
                index = intField(sub, "mFileIndex"),
                name = strField(sub, "mFileName") ?: "file",
                size = longField(sub, "mFileSize"),
                subPath = strField(sub, "mSubPath").orEmpty(),
                playUrl = strField(sub, "playUrl")?.takeIf { it.isNotBlank() },
            )
        } ?: emptyList()
        if (files.isEmpty()) return@withContext null
        TorrentMeta(
            infoHash = strField(info, "mInfoHash"),
            name = strField(info, "mMultiFileBaseFolder")?.takeIf { it.isNotBlank() } ?: files.firstOrNull()?.name,
            multiFile = (field(info, "mIsMultiFiles") as? Boolean) ?: (files.size > 1),
            baseFolder = strField(info, "mMultiFileBaseFolder"),
            files = files,
        )
    }

    override suspend fun addTorrent(torrentPath: String, saveDir: String, fileIndexes: IntArray?): Long =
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
        for (index in 0 until 256) {
            val detail = invokeHelper("getBtSubTaskInfo", taskId, index)
            if (detail == null) {
                if (++misses >= 6) break
                continue
            }
            misses = 0
            val taskInfo = field(detail, "mTaskInfo") ?: continue
            val name = strField(taskInfo, "mFileName")
            val size = longField(taskInfo, "mFileSize")
            if (name.isNullOrBlank() && size <= 0L) {
                if (++misses >= 6) break
                continue
            }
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
        private val SILENT_TRACE_METHODS = setOf("getTaskInfo", "getBtSubTaskInfo")
        const val SDK_DEX_ASSET = "xunlei-sdk.dex"
    }
}
