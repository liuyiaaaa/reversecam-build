package com.example.reversecam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * 倒档信号监听服务（常驻前台）。
 *
 * 逻辑：
 *  - 后台线程每 POLL_MS 读一次 J30 GPIO 电平。
 *  - 只在电平状态"变化"时动作（边沿触发），避免持续拉起 Activity。
 *  - 挂倒档（信号有效）→ 启动 ReverseActivity 显示画面。
 *  - 松开倒档（信号无效）→ 发关闭广播，ReverseActivity 自动 finish 退回后台。
 *
 * 为什么用服务而不是 Activity 自己轮询：
 *  - 未挂倒档时 App 不该显示画面、不该开摄像头（省电、避免挡住车机桌面）；
 *  - 服务常驻后台，随时监听信号，信号来了才弹出界面。
 *
 * 这里用纯 Thread + Handler，避免引入 coroutines 依赖导致编译风险。
 */
class ReverseTriggerService : Service() {

    private var gpioPin: GpioPin? = null
    private var watchThread: Thread? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    @Volatile
    private var lastActive: Boolean? = null   // 上一次倒档状态，用于边沿检测

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTI_ID, buildNotification("倒车影像待命 · 挂倒档自动显示"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        if (!Prefs.gpioTriggerEnabled()) {
            updateNotification("倒车影像后台运行（GPIO触发已关闭）")
            return START_STICKY
        }
        startWatching()
        return START_STICKY
    }

    private fun startWatching() {
        stopWatching()
        val gpio = Prefs.reverseGpio()
        val activeLow = Prefs.activeLow()
        Log.d(TAG, "startWatching gpio=$gpio activeLow=$activeLow")

        running = true
        watchThread = Thread {
            val pin = GpioPin(gpio, activeLow)
            gpioPin = pin
            pin.ensureExported()
            if (!pin.startShell()) {
                mainHandler.post { updateNotification("无法获取root权限读取GPIO") }
                return@Thread
            }

            var consecutiveFail = 0
            // 消抖：读到的新状态先记为 pending，只有连续稳定 DEBOUNCE_MS 才真正提交。
            // 防止快速断开/接入或点火抖动产生高频 ON/OFF 反复拉起/关闭相机引发竞态崩溃。
            var pendingState: Boolean? = null
            var pendingSinceMs = 0L
            while (running) {
                val active = pin.isReverseActive()
                if (active == null) {
                    consecutiveFail++
                    if (consecutiveFail > 20) {
                        Log.w(TAG, "read failed ${consecutiveFail}x, restart shell")
                        pin.stopShell()
                        pin.ensureExported()
                        pin.startShell()
                        consecutiveFail = 0
                    }
                    sleepQuietly(POLL_MS)
                    continue
                }
                consecutiveFail = 0

                // 电平和待确认状态不同 -> 重新开始计时
                if (pendingState == null || active != pendingState) {
                    pendingState = active
                    pendingSinceMs = System.currentTimeMillis()
                }

                // 只有稳定持续超过消抖时间，且与已提交状态不同，才动作
                val stable = System.currentTimeMillis() - pendingSinceMs >= DEBOUNCE_MS
                if (stable && active != lastActive) {
                    lastActive = active
                    if (active) {
                        Log.d(TAG, "REVERSE ON -> launch ReverseActivity")
                        mainHandler.post {
                            updateNotification("倒车中 · 显示后方画面")
                            val i = Intent(this@ReverseTriggerService, ReverseActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(ReverseActivity.EXTRA_FROM_GPIO, true)
                            }
                            startActivity(i)
                        }
                    } else {
                        Log.d(TAG, "REVERSE OFF -> close ReverseActivity")
                        mainHandler.post {
                            updateNotification("倒车影像待命 · 挂倒档自动显示")
                            sendBroadcast(Intent(ACTION_REVERSE_OFF))
                        }
                    }
                }
                sleepQuietly(POLL_MS)
            }
            pin.stopShell()
        }.apply { isDaemon = true; start() }
    }

    private fun stopWatching() {
        running = false
        watchThread?.interrupt()
        watchThread = null
        gpioPin?.stopShell()
        gpioPin = null
        lastActive = null
    }

    /** 可被 interrupt 安全打断的 sleep，绝不把 InterruptedException 抛出去 */
    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            // 线程被打断是正常的停止流程，忽略
        }
    }

    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "倒车影像", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID)
        else
            Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("倒车影像")
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTI_ID, buildNotification(text))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        stopWatching()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ReverseTrigger"
        private const val CHANNEL_ID = "reversecam_trigger"
        private const val NOTI_ID = 1002
        private const val POLL_MS = 100L
        // 消抖时间：电平需连续稳定这么久才认账。太短防不住抖动，太长挂挡反应迟钝。
        // 400ms 足够过滤快速插拔和点火干扰，体感上几乎无延迟。
        private const val DEBOUNCE_MS = 400L
        const val ACTION_REVERSE_OFF = "com.example.reversecam.REVERSE_OFF"

        fun start(ctx: Context) {
            val intent = Intent(ctx, ReverseTriggerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }
    }
}
