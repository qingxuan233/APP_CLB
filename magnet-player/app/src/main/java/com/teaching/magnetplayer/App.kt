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
        container = AppContainer(this)
    }

    override fun getPackageManager(): PackageManager {
        val base = super.getPackageManager()
        return if (SdkSpoof.isSdkOnStack()) {
            SdkSpoof.wrap(base, super.getPackageName())
        } else {
            base
        }
    }

    override fun getPackageName(): String =
        if (SdkSpoof.isSdkOnStack()) SdkSpoof.SPOOFED_PACKAGE else super.getPackageName()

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
