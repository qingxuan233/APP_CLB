package com.teaching.magnetplayer.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 统一错误出口（P2-1）：所有面向用户的失败信息同时落一份本地日志，
 * 便于用户直接把日志发出来定位问题（无需 adb）。
 * 只写小文件（每行一条，自动截断），不影响主流程。
 */
object ErrorSink {

    @Volatile
    private var appContext: android.content.Context? = null

    fun install(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /** 无 Context 场景（ViewModel/内核）也可记录：依赖 App.onCreate 注入的 appContext。 */
    fun record(message: String, throwable: Throwable? = null) {
        appContext?.let { record(it, message, throwable) }
    }

    private const val FILE_NAME = "errors.log"
    private const val MAX_LINES = 400

    fun record(context: Context, message: String, throwable: Throwable? = null) {
        runCatching {
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val detail = throwable?.let { " | " + it.javaClass.simpleName + ": " + it.message.orEmpty() } ?: ""
            val line = "[" + ts + "] " + message.replace('\n', ' ') + detail
            val file = File(context.filesDir, FILE_NAME)
            file.appendText(line + "\n")
            trim(file)
        }
    }

    fun tail(context: Context, maxLines: Int = MAX_LINES): String = runCatching {
        File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readLines()?.takeLast(maxLines)?.joinToString("\n") ?: ""
    }.getOrDefault("")

    private fun trim(file: File) {
        runCatching {
            if (file.length() > 64 * 1024) {
                val lines = file.readLines()
                file.writeText(lines.takeLast(MAX_LINES).joinToString("\n"))
            }
        }
    }
}
