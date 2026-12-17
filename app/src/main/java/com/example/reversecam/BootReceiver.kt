package com.example.reversecam

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机自启：收到 BOOT_COMPLETED 后拉起主界面与保活服务 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action) {
            Prefs.init(context)
            if (Prefs.autoStart()) {
                KeepAliveService.start(context)
                val i = Intent(context, ReverseActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(i)
            }
        }
    }
}
