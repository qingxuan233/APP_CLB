package com.teaching.magnetplayer

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import com.teaching.magnetplayer.engine.SdkSpoof
import com.teaching.magnetplayer.util.CrashReporter

/**
 * 宿主 Application：
 * 1. 为旧版迅雷 SDK 提供 PackageManager/包名伪装（仅当调用栈来自 com.xunlei.downloadlib 时触发）；
 * 2. 兼容 Android 14+/HyperOS 4（targetSdk 35）：当迅雷 SDK 内部调用无 flag 的 registerReceiver()
 *    监听网络变化时，自动补全 Context.RECEIVER_EXPORTED，防止抛出 SecurityException 导致内核初始化失败。
 */
class App : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        com.teaching.magnetplayer.util.ErrorSink.install(this)
        container = try {
            AppContainer(this)
        } catch (t: Throwable) {
            // 启动阶段任何意外都不应该直接闪退：记录下来，交由 UI 展示
            CrashReporter.record(this, "AppContainer.init", t)
            AppContainer(this)
        }
    }

    override fun getPackageManager(): PackageManager {
        val base = super.getPackageManager()
        return try {
            if (SdkSpoof.isSdkOnStack()) SdkSpoof.wrap(base, super.getPackageName()) else base
        } catch (t: Throwable) {
            // 伪装层任何异常都不能影响宿主：直接回退真实 PackageManager
            CrashReporter.record(this, "getPackageManager", t)
            base
        }
    }

    override fun getPackageName(): String = try {
        if (SdkSpoof.isSdkOnStack()) SdkSpoof.SPOOFED_PACKAGE else super.getPackageName()
    } catch (t: Throwable) {
        super.getPackageName()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SdkSpoof.isSdkOnStack()) {
            super.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            super.registerReceiver(receiver, filter)
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?,
    ): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SdkSpoof.isSdkOnStack()) {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler, Context.RECEIVER_EXPORTED)
        } else {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler)
        }
    }
}
