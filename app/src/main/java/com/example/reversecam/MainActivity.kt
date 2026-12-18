package com.example.reversecam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/** 设置 / 控制入口：调阈值、开关辅助线、开关调试、开机自启、进入倒车界面 */
class MainActivity : AppCompatActivity() {

    private lateinit var etThreshold: EditText
    private lateinit var cbGuide: CheckBox
    private lateinit var cbDebug: CheckBox
    private lateinit var cbAutostart: CheckBox
    private lateinit var tvStatus: TextView
    private lateinit var cbGpioEnable: CheckBox
    private lateinit var etGpio: EditText
    private lateinit var cbActiveLow: CheckBox
    private lateinit var tvGpioLevel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Prefs.init(this)

        etThreshold = findViewById(R.id.et_threshold)
        cbGuide = findViewById(R.id.cb_guide)
        cbDebug = findViewById(R.id.cb_debug)
        cbAutostart = findViewById(R.id.cb_autostart)
        tvStatus = findViewById(R.id.tv_status)
        cbGpioEnable = findViewById(R.id.cb_gpio_enable)
        etGpio = findViewById(R.id.et_gpio)
        cbActiveLow = findViewById(R.id.cb_active_low)
        tvGpioLevel = findViewById(R.id.tv_gpio_level)

        etThreshold.setText(Prefs.threshold().toString())
        cbGuide.isChecked = Prefs.showGuide()
        cbDebug.isChecked = Prefs.showDebug()
        cbAutostart.isChecked = Prefs.autoStart()
        cbGpioEnable.isChecked = Prefs.gpioTriggerEnabled()
        etGpio.setText(Prefs.reverseGpio().toString())
        cbActiveLow.isChecked = Prefs.activeLow()

        tvStatus.text = "采集卡：UVC（MS2107/MS2109 等）\n" +
                "USB Host：${packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)}\n" +
                "信号判定：画面亮度离散度 > 阈值\n" +
                "倒档触发：J30 GPIO${Prefs.reverseGpio()}（${if (Prefs.activeLow()) "低电平" else "高电平"}有效）"

        findViewById<android.widget.Button>(R.id.btn_read_gpio).setOnClickListener { readGpioOnce() }

        findViewById<Button>(R.id.btn_apply).setOnClickListener { apply() }
        findViewById<Button>(R.id.btn_start).setOnClickListener {
            apply()
            if (Prefs.gpioTriggerEnabled()) {
                ReverseTriggerService.start(this)
                Toast.makeText(this, "已启动倒档监听：挂倒档自动显示", Toast.LENGTH_LONG).show()
            } else {
                KeepAliveService.start(this)
                startActivity(Intent(this, ReverseActivity::class.java))
            }
        }
        findViewById<Button>(R.id.btn_test).setOnClickListener {
            startActivity(Intent(this, ReverseActivity::class.java))
        }

        requestCameraPermissionIfNeeded()
        requestNotificationPermissionIfNeeded()
    }

    /** 读取一次 GPIO 原始电平，用于接线调试：确认挂/不挂倒档时电平是否变化 */
    private fun readGpioOnce() {
        val gpio = etGpio.text.toString().toIntOrNull() ?: 148
        val activeLow = cbActiveLow.isChecked
        Thread {
            val pin = GpioPin(gpio, activeLow)
            pin.ensureExported()
            val ok = pin.startShell()
            val raw = if (ok) pin.readRaw() else null
            pin.stopShell()
            runOnUiThread {
                if (raw == null) {
                    tvGpioLevel.text = "GPIO$gpio 读取失败（检查 root/编号）"
                } else {
                    val active = if (activeLow) raw == 0 else raw == 1
                    tvGpioLevel.text = "GPIO$gpio 电平=$raw  →  ${if (active) "【挂倒档/触发】" else "未挂倒档"}"
                }
            }
        }.start()
    }

    /**
     * UVC 摄像头在 Android 上需要 CAMERA 运行时权限。
     * 没有它，UsbUserPermissionManager 会一直拒绝，AUSBC 打不开摄像头，画面永远不出。
     */
    private fun requestCameraPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.CAMERA), 2002
            )
        }
    }

    private fun apply() {
        val v = etThreshold.text.toString().toDoubleOrNull() ?: 6.0
        if (v <= 0) {
            Toast.makeText(this, "阈值必须大于 0", Toast.LENGTH_SHORT).show()
            return
        }
        val gpio = etGpio.text.toString().toIntOrNull() ?: 148
        Prefs.setThreshold(v)
        Prefs.setShowGuide(cbGuide.isChecked)
        Prefs.setShowDebug(cbDebug.isChecked)
        Prefs.setAutoStart(cbAutostart.isChecked)
        Prefs.setGpioTriggerEnabled(cbGpioEnable.isChecked)
        Prefs.setReverseGpio(gpio)
        Prefs.setActiveLow(cbActiveLow.isChecked)
        // 重启监听服务让新配置生效
        stopService(Intent(this, ReverseTriggerService::class.java))
        if (cbGpioEnable.isChecked) {
            ReverseTriggerService.start(this)
        }
        tvStatus.text = "采集卡：UVC（MS2107/MS2109 等）\n" +
                "USB Host：${packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)}\n" +
                "信号判定：画面亮度离散度 > 阈值\n" +
                "倒档触发：J30 GPIO${gpio}（${if (cbActiveLow.isChecked) "低电平" else "高电平"}有效）"
        Toast.makeText(this, "已保存并重启倒档监听", Toast.LENGTH_SHORT).show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2001
            )
        }
    }
}
