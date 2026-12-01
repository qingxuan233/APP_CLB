package com.teaching.magnetplayer.engine

import android.content.pm.PackageManager

/**
 * 迅雷下载 SDK 的 AppKey 校验机制（教学研究向复刻）：
 * SDK 会向 PackageManager 查询固定包名 [SPOOFED_PACKAGE] 的 ApplicationInfo，
 * 并从其 metaData 中读取 [KEY_NAME] 作为 AppKey。
 * 原版 APK 通过在 Application 里拦截 getPackageManager()/getPackageName() 完成伪装；
 * 本工程用同样思路，但实现为可读的 Kotlin + 生成的委托骨架（DelegatingPackageManager）。
 *
 * 注意：该机制依赖 SDK 内部实现细节，属于逆向复刻，仅供实验环境使用。
 */
object SdkSpoof {

    const val SPOOFED_PACKAGE = "com.xunlei.downloadprovider"
    const val KEY_NAME = "com.xunlei.download.APP_KEY"

    /** 原版 APK 中硬编码的 AppKey（教学复刻用）。 */
    const val APP_KEY =
        "bpIzNjAxNTsxNTA0MDk0ODg4LjQyODAwMAOxNw==^a2cec7^10e7f1756b15519e20ffb6cf0fbf671f"

    private const val SDK_CLASS_PREFIX = "com.xunlei.downloadlib"

    @Volatile
    private var wrapper: PackageManager? = null

    /** 判断当前调用栈是否来自迅雷 SDK（SDK 内部调用时才伪装）。 */
    fun isSdkOnStack(): Boolean = try {
        Throwable().stackTrace.any { it.className.startsWith(SDK_CLASS_PREFIX) }
    } catch (_: Throwable) {
        false
    }

    @Synchronized
    fun wrap(base: PackageManager, realPackage: String): PackageManager =
        wrapper ?: DelegatingPackageManager(base, realPackage).also { wrapper = it }
}
