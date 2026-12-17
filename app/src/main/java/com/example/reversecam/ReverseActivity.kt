package com.example.reversecam

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.jiangdg.ausbc.MultiCameraClient
import com.jiangdg.ausbc.base.CameraActivity
import com.jiangdg.ausbc.callback.ICameraStateCallBack
import com.jiangdg.ausbc.callback.IPreviewDataCallBack
import com.jiangdg.ausbc.camera.bean.CameraRequest
import com.jiangdg.ausbc.render.env.RotateType
import com.jiangdg.ausbc.widget.AspectRatioTextureView
import com.jiangdg.ausbc.widget.IAspectRatio

/**
 * 倒车影像主界面：全屏横屏常驻，自动检测视频信号。
 * 有信号 -> 显示摄像头画面 + 停车辅助线
 * 无信号 -> 显示"等待倒车信号"待机提示
 */
class ReverseActivity : CameraActivity() {

    private lateinit var root: FrameLayout
    private lateinit var cameraContainer: FrameLayout
    private lateinit var standbyText: TextView
    private lateinit var debugText: TextView
    private lateinit var guideView: ParkingGuideView

    private val detector = SignalDetector()
    private var threshold = 6.0
    private var showGuide = true
    private var showDebug = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 全屏 + 常亮（BaseActivity.onCreate 会 setContentView(getRootView())）
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun getRootView(inflater: LayoutInflater): View {
        // 注意：此方法由父类 onCreate() 内部调用，早于子类 onCreate()，
        // 因此配置读取必须放在这里，否则拿到的是字段默认值。
        Prefs.init(this)
        threshold = Prefs.threshold()
        showGuide = Prefs.showGuide()
        showDebug = Prefs.showDebug()
        root = inflater.inflate(R.layout.activity_reverse, null) as FrameLayout
        cameraContainer = root.findViewById(R.id.camera_container)
        standbyText = root.findViewById(R.id.standby_text)
        debugText = root.findViewById(R.id.debug_text)
        guideView = root.findViewById(R.id.guide_view)
        guideView.enabled = showGuide
        debugText.visibility = if (showDebug) View.VISIBLE else View.GONE
        showStandby(true)
        return root
    }

    override fun getCameraView(): IAspectRatio {
        return AspectRatioTextureView(this)
    }

    override fun getCameraViewContainer(): ViewGroup = cameraContainer

    override fun getCameraRequest(): CameraRequest {
        return CameraRequest.Builder()
            .setPreviewWidth(1280)
            .setPreviewHeight(720)
            .setRenderMode(CameraRequest.RenderMode.OPENGL)
            .setDefaultRotateType(RotateType.ANGLE_0)
            .setAudioSource(CameraRequest.AudioSource.NONE) // 倒车摄像头无音频，避免打开失败
            .setPreviewFormat(CameraRequest.PreviewFormat.FORMAT_MJPEG)
            .setAspectRatioShow(true)
            .setRawPreviewData(true) // 关键：让帧回调拿到 NV21 原始数据用于信号检测
            .create()
    }

    override fun onCameraState(
        self: MultiCameraClient.ICamera,
        code: ICameraStateCallBack.State,
        msg: String?
    ) {
        when (code) {
            ICameraStateCallBack.State.OPENED -> {
                // 相机打开后注册帧回调
                addPreviewDataCallBack(object : IPreviewDataCallBack {
                    override fun onPreviewData(
                        data: ByteArray?,
                        width: Int,
                        height: Int,
                        format: IPreviewDataCallBack.DataFormat
                    ) {
                        val fmt = if (format == IPreviewDataCallBack.DataFormat.NV21)
                            SignalDetector.FORMAT_NV21 else SignalDetector.FORMAT_RGBA
                        val present = detector.feed(data, width, height, fmt, threshold, 5)
                        runOnUiThread {
                            updateBySignal(present)
                            if (showDebug) {
                                debugText.text = String.format(
                                    "score=%.2f mean=%.1f th=%.1f %s",
                                    detector.lastScore, detector.lastMean, threshold,
                                    if (present) "SIGNAL" else "no signal"
                                )
                            }
                        }
                    }
                })
            }
            ICameraStateCallBack.State.CLOSED -> showStandby(true)
            ICameraStateCallBack.State.ERROR -> {
                standbyText.text = "摄像头打开失败：$msg\n请检查采集卡是否插好"
                showStandby(true)
            }
            else -> {}
        }
    }

    private fun updateBySignal(present: Boolean) {
        if (present) {
            // 有信号：显示画面、辅助线，隐藏待机提示
            cameraContainer.visibility = View.VISIBLE
            guideView.visibility = if (showGuide) View.VISIBLE else View.GONE
            standbyText.visibility = View.GONE
        } else {
            showStandby(false)
        }
    }

    private fun showStandby(hard: Boolean) {
        cameraContainer.visibility = View.GONE
        guideView.visibility = View.GONE
        standbyText.visibility = View.VISIBLE
        standbyText.text = if (hard)
            "等待倒车信号…\n挂入倒挡后自动显示画面"
        else
            "无视频信号"
    }
}
