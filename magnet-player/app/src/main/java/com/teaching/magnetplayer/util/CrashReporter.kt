package com.teaching.magnetplayer.util

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃捕获：把未捕获异常写入 filesDir/last-crash.txt，
 * 并在下次启动时展示首行摘要，便于没有 adb 的用户反馈问题。
 */
object CrashReporter {

    private const val TAG = "CrashReporter"
    private const val FILE_NAME = "last-crash.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(context: Context, label: String, error: Throwable) {
        runCatching { write(context.applicationContext, Thread.currentThread(), error, label) }
    }

    private fun write(context: Context, thread: Thread, error: Throwable, label: String = "") {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val text = buildString {
            appendLine("time=$stamp")
            if (label.isNotBlank()) appendLine("label=$label")
            appendLine("thread=${thread.name}")
            appendLine("device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.SDK_INT} (${android.os.Build.VERSION.RELEASE})")
            appendLine("---")
            appendLine(sw.toString())
        }
        File(context.filesDir, FILE_NAME).writeText(text)
        Log.e(TAG, text)
    }

    fun lastCrash(context: Context): String? = runCatching {
        val f = File(context.filesDir, FILE_NAME)
        if (!f.exists()) null else f.readText()
    }.getOrNull()

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }

    /** 取首行摘要（时间 + 异常类型）用于提示。 */
    fun lastCrashSummary(context: Context): String? = lastCrash(context)?.lines()
        ?.firstOrNull { it.contains("Exception") || it.contains("Error") || it.startsWith("label") }
        ?.take(220)
}
