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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Prefs.init(this)

        etThreshold = findViewById(R.id.et_threshold)
        cbGuide = findViewById(R.id.cb_guide)
        cbDebug = findViewById(R.id.cb_debug)
        cbAutostart = findViewById(R.id.cb_autostart)
        tvStatus = findViewById(R.id.tv_status)

        etThreshold.setText(Prefs.threshold().toString())
        cbGuide.isChecked = Prefs.showGuide()
        cbDebug.isChecked = Prefs.showDebug()
        cbAutostart.isChecked = Prefs.autoStart()

        tvStatus.text = "采集卡：UVC（MS2107/MS2109 等）\n" +
                "USB Host：${packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)}\n" +
                "信号判定：画面亮度离散度 > 阈值"

        findViewById<Button>(R.id.btn_apply).setOnClickListener { apply() }
        findViewById<Button>(R.id.btn_start).setOnClickListener {
            apply()
            KeepAliveService.start(this)
            startActivity(Intent(this, ReverseActivity::class.java))
        }
        findViewById<Button>(R.id.btn_test).setOnClickListener {
            startActivity(Intent(this, ReverseActivity::class.java))
        }

        requestCameraPermissionIfNeeded()
        requestNotificationPermissionIfNeeded()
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
        Prefs.setThreshold(v)
        Prefs.setShowGuide(cbGuide.isChecked)
        Prefs.setShowDebug(cbDebug.isChecked)
        Prefs.setAutoStart(cbAutostart.isChecked)
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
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
