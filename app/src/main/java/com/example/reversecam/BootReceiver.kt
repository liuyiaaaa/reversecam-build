package com.example.reversecam

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机自启。
 *
 * GPIO 触发模式（默认）：只启动 ReverseTriggerService，由它监听倒档信号，
 *   挂倒档时才弹出 ReverseActivity——平时不显示、不开摄像头。
 * 旧模式（GPIO触发关闭）：保活服务 + 直接拉起 ReverseActivity 常驻预览。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action) {
            Prefs.init(context)
            if (!Prefs.autoStart()) return

            if (Prefs.gpioTriggerEnabled()) {
                // 新逻辑：服务监听 GPIO，信号来了才弹界面
                ReverseTriggerService.start(context)
            } else {
                // 兼容旧逻辑：常驻预览
                KeepAliveService.start(context)
                val i = Intent(context, ReverseActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(i)
            }
        }
    }
}
