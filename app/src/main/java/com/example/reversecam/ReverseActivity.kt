package com.example.reversecam

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.jiangdg.ausbc.CameraClient
import com.jiangdg.ausbc.base.CameraActivity
import com.jiangdg.ausbc.callback.IPreviewDataCallBack
import com.jiangdg.ausbc.camera.CameraUvcStrategy
import com.jiangdg.ausbc.camera.bean.CameraRequest
import com.jiangdg.ausbc.render.effect.EffectBlackWhite
import com.jiangdg.ausbc.widget.AspectRatioTextureView
import com.jiangdg.ausbc.widget.IAspectRatio

/**
 * 倒车影像主界面：全屏横屏常驻，自动检测视频信号。
 * 有信号 -> 显示摄像头画面 + 停车辅助线
 * 无信号 -> 显示"等待倒车信号"待机提示
 *
 * 适配 AUSBC 3.2.10 API：
 *  - override getCameraClient() 配置相机（getCameraRequest 在库里是 private）
 *  - 帧回调 onPreviewData 只有 (data, format) 两个参数
 *  - 无 onCameraState 回调，直接在 initView 后注册帧回调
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

    // 与 getCameraRequest 中设置的分辨率一致，供 2 参数帧回调推导 Y 平面尺寸
    // 640x480 是 MS2107/MS2109 等 UVC 采集卡几乎都支持的分辨率，兼容性最好
    private val previewWidth = 640
    private val previewHeight = 480

    private var callbackRegistered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun getRootView(inflater: LayoutInflater): View {
        // 此方法由父类 onCreate() 内部调用，早于子类 onCreate()，配置读取必须放这里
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

    /**
     * 3.2.10 里 getCameraRequest() 是 private，不能 override。
     * 通过覆写 getCameraClient() 用 Builder 配置相机。
     */
    override fun getCameraClient(): CameraClient? {
        val request = CameraRequest.Builder()
            .setPreviewWidth(previewWidth)
            .setPreviewHeight(previewHeight)
            .setFrontCamera(false)
            .create()
        return CameraClient.newBuilder(this)
            .setEnableGLES(true)
            .setDefaultEffect(EffectBlackWhite(this))
            .setCameraStrategy(CameraUvcStrategy(this))
            .setCameraRequest(request)
            .openDebug(false)
            .build()
    }

    /**
     * 父类 initData() 会创建 mCameraClient 并打开相机。
     * 本方法在 onCreate 之后由父类调用；这里注册帧回调。
     */
    override fun onResume() {
        super.onResume()
        registerFrameCallback()
    }

    private fun registerFrameCallback() {
        if (callbackRegistered) return
        callbackRegistered = addPreviewCallbackSafe()
    }

    /** addPreviewDataCallBack 是 protected，只能通过反射或本类直接调用；此处直接调用 */
    private fun addPreviewCallbackSafe(): Boolean {
        return try {
            addPreviewDataCallBack(object : IPreviewDataCallBack {
                override fun onPreviewData(data: ByteArray?, format: IPreviewDataCallBack.DataFormat) {
                    val fmt = if (format == IPreviewDataCallBack.DataFormat.NV21)
                        SignalDetector.FORMAT_NV21 else SignalDetector.FORMAT_RGBA
                    val present = detector.feed(data, previewWidth, previewHeight, fmt, threshold, 5)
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
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun updateBySignal(present: Boolean) {
        if (present) {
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
