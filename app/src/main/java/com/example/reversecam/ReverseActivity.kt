package com.example.reversecam

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * 倒车影像主界面：全屏横屏常驻，使用 Android 原生 Camera2 API 打开外置 UVC 摄像头。
 *
 * 为什么不用 AUSBC 第三方库：
 *  - 在本项目板子（RK3568 / Android 12）+ PLX Camera (f007:a999) 上，
 *    AUSBC 3.2.7 能打开 USB 节点但取不到视频帧，一直无画面；
 *  - 而系统相机用标准 Camera2 (external/109 -> /dev/video9) 能正常出画面。
 *  因此改为原生 Camera2，走系统已验证可用的通路，兼容性最好。
 *
 * 有信号 -> 显示摄像头画面 + 停车辅助线
 * 无信号 -> 显示"等待倒车信号"待机提示
 */
class ReverseActivity : AppCompatActivity() {

    companion object {
        /** 由 GPIO 倒档信号拉起时带此标记 */
        const val EXTRA_FROM_GPIO = "from_gpio"
    }

    /** 收到服务发出的"松开倒档"广播时自动关闭本界面 */
    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ReverseTriggerService.ACTION_REVERSE_OFF) {
                Log.d("ReverseActivity", "received REVERSE_OFF, finish")
                finish()
            }
        }
    }

    private lateinit var root: FrameLayout
    private lateinit var cameraContainer: FrameLayout
    private lateinit var textureView: TextureView
    private lateinit var standbyText: TextView
    private lateinit var debugText: TextView
    private lateinit var guideView: ParkingGuideView

    private val detector = SignalDetector()
    private var threshold = 6.0
    private var showGuide = true
    private var showDebug = false

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private val executor = Executors.newSingleThreadExecutor()

    // 代次计数：每次 openCamera/closeCamera 递增，用于忽略过期的异步回调。
    // 快速插拔时会出现"旧相机的 onConfigured 回调晚到"，此时相机已关闭，
    // 若仍执行 createCaptureRequest 会抛 IllegalStateException 导致进程崩溃。
    @Volatile
    private var cameraGeneration = 0
    @Volatile
    private var cameraReleased = false

    // 采集卡原生可输出 1920x1080；用 1280x720 匹配屏幕比例，减少放大模糊
    private val previewWidth = 1280
    private val previewHeight = 720

    private val surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            openCamera()
        }

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            configureTransform(width, height)
        }

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            closeCamera()
            return true
        }

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Prefs.init(this)
        threshold = Prefs.threshold()
        showGuide = Prefs.showGuide()
        showDebug = Prefs.showDebug()

        setContentView(R.layout.activity_reverse)
        root = findViewById(R.id.root)
        cameraContainer = findViewById(R.id.camera_container)
        textureView = findViewById(R.id.texture_view)
        standbyText = findViewById(R.id.standby_text)
        debugText = findViewById(R.id.debug_text)
        guideView = findViewById(R.id.guide_view)
        guideView.guidesVisible = showGuide
        debugText.visibility = if (showDebug) View.VISIBLE else View.GONE

        // 关键：cameraContainer 必须始终 VISIBLE，否则 TextureView 的 Surface 不会创建，
        // onSurfaceTextureAvailable 不触发，openCamera 永远不会被调用。
        // 摄像头持续预览，待机文字/辅助线作为覆盖层按信号状态显示。
        cameraContainer.visibility = View.VISIBLE
        textureView.surfaceTextureListener = surfaceTextureListener
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(closeReceiver, IntentFilter(ReverseTriggerService.ACTION_REVERSE_OFF))
        if (textureView.isAvailable && cameraDevice == null) {
            openCamera()
        }
    }

    override fun onPause() {
        try {
            unregisterReceiver(closeReceiver)
        } catch (_: Exception) {
        }
        closeCamera()
        super.onPause()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun configureTransform(viewWidth: Int, viewHeight: Int) {
        // 保持预览居中裁切；采集卡输出 16:9(1280x720)，与屏幕比例接近，
        // TextureView 直接拉伸即可，倒车影像对比例要求不高，不额外做矩阵变换。
    }

    private fun openCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 2002)
            return
        }

        // 新一轮打开：递增代次、清除释放标记。之前所有异步回调携带旧代次，会被忽略。
        cameraGeneration++
        val myGen = cameraGeneration
        cameraReleased = false

        if (cameraThread == null) {
            cameraThread = HandlerThread("Camera2Thread").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }

        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = pickExternalCameraId(manager) ?: run {
            debugText.visibility = View.VISIBLE
            debugText.text = "未找到摄像头"
            return
        }

        try {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    // 若这轮打开已过期（界面已关闭/又重新打开），直接关掉这个相机，不走后续预览
                    if (myGen != cameraGeneration || cameraReleased || isFinishing || isDestroyed) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    createCaptureSession(camera, myGen)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (myGen == cameraGeneration) cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (myGen == cameraGeneration) cameraDevice = null
                    if (myGen != cameraGeneration || cameraReleased) return
                    runOnUiThread {
                        debugText.visibility = View.VISIBLE
                        debugText.text = "相机打开失败 error=$error"
                    }
                }
            }, cameraHandler)
        } catch (e: Exception) {
            debugText.visibility = View.VISIBLE
            debugText.text = "openCamera异常: ${e.message}"
        }
    }

    /** 选择外置 UVC 摄像头：优先 lens.facing == EXTERNAL，否则用第一个可用摄像头 */
    private fun pickExternalCameraId(manager: CameraManager): String? {
        val ids = manager.cameraIdList
        if (ids.isEmpty()) return null
        for (id in ids) {
            try {
                val chars = manager.getCameraCharacteristics(id)
                val facing = chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                if (facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_EXTERNAL) {
                    return id
                }
            } catch (e: Exception) {
                // 忽略，继续找
            }
        }
        return ids[0]
    }

    private fun createCaptureSession(camera: CameraDevice, myGen: Int) {
        // 进入前先确认这一代仍然有效
        if (myGen != cameraGeneration || cameraReleased) {
            camera.close()
            return
        }
        closeImageReader()

        imageReader = ImageReader.newInstance(
            previewWidth, previewHeight, ImageFormat.YUV_420_888, 3
        ).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    processFrame(image)
                } finally {
                    image.close()
                }
            }, cameraHandler)
        }

        val surface = textureView.surfaceTexture?.let { Surface(it) } ?: return
        val surfaces = listOf(surface, imageReader!!.surface)

        try {
            camera.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    // 关键：这个回调是异步的。快速插拔时界面可能已 finish、相机已 close，
                    // 此时若继续 startPreview 调用 createCaptureRequest 会抛异常使进程崩溃。
                    if (myGen != cameraGeneration || cameraReleased || isFinishing || isDestroyed) {
                        try { session.close() } catch (_: Exception) {}
                        return
                    }
                    captureSession = session
                    startPreview(camera, session, myGen)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    try { session.close() } catch (_: Exception) {}
                    if (myGen != cameraGeneration || cameraReleased) return
                    runOnUiThread {
                        debugText.visibility = View.VISIBLE
                        debugText.text = "预览配置失败"
                    }
                }
            }, cameraHandler)
        } catch (e: Exception) {
            if (myGen != cameraGeneration || cameraReleased) return
            runOnUiThread {
                debugText.visibility = View.VISIBLE
                debugText.text = "createSession异常: ${e.message}"
            }
        }
    }

    private fun startPreview(camera: CameraDevice, session: CameraCaptureSession, myGen: Int) {
        if (myGen != cameraGeneration || cameraReleased || isFinishing || isDestroyed) return
        // 整个流程包进 try-catch：createCaptureRequest 在相机已关闭时会抛
        // IllegalStateException("CameraDevice was already closed")，必须吞掉，绝不能让它冲出
        // Camera2Thread 线程——否则会触发 FATAL EXCEPTION 使整个进程（含监听服务）崩溃。
        try {
            val surface = textureView.surfaceTexture?.let { Surface(it) } ?: return
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                imageReader?.surface?.let { addTarget(it) }
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                // 外置 UVC 摄像头通常是固定焦点、固定曝光，关闭自动对焦区域可以避免部分 HAL 报错
            }
            session.setRepeatingRequest(request.build(), null, cameraHandler)
        } catch (e: Exception) {
            Log.w("ReverseActivity", "startPreview ignored: ${e.message}")
        }
    }

    /** 从 YUV_420_888 的 Y 平面取亮度数据，喂给信号检测器 */
    private fun processFrame(image: Image) {
        if (image.planes.isEmpty()) return
        val yPlane = image.planes[0]
        val buffer = yPlane.buffer
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride

        // 组装紧凑的 NV21 风格 Y 平面（前 width*height 字节），供 SignalDetector 使用
        val yData = ByteArray(previewWidth * previewHeight)
        val row = ByteArray(previewWidth)
        var dst = 0
        for (rowIdx in 0 until previewHeight) {
            buffer.position(rowIdx * rowStride)
            if (pixelStride == 1) {
                buffer.get(yData, dst, previewWidth)
                dst += previewWidth
            } else {
                buffer.get(row, 0, previewWidth * pixelStride)
                for (col in 0 until previewWidth) {
                    yData[dst++] = row[col * pixelStride]
                }
            }
        }

        val present = detector.feed(yData, previewWidth, previewHeight, SignalDetector.FORMAT_NV21, threshold, 5)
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

    private fun updateBySignal(present: Boolean) {
        if (present) {
            // 有信号：显示画面和辅助线，隐藏待机文字
            guideView.visibility = if (showGuide) View.VISIBLE else View.GONE
            standbyText.visibility = View.GONE
        } else {
            // 无信号：画面继续预览（黑屏），覆盖待机提示
            guideView.visibility = View.GONE
            standbyText.visibility = View.VISIBLE
            standbyText.text = "无视频信号"
        }
    }

    private fun showStandby(hard: Boolean) {
        // cameraContainer 始终保持 VISIBLE，保证 TextureView Surface 正常创建
        guideView.visibility = View.GONE
        standbyText.visibility = View.VISIBLE
        standbyText.text = if (hard)
            "等待倒车信号…\n挂入倒挡后自动显示画面"
        else
            "无视频信号"
    }

    private fun closeImageReader() {
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
    }

    private fun closeCamera() {
        // 先让所有在途异步回调失效，再真正关闭相机资源
        cameraGeneration++
        cameraReleased = true
        try {
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            closeImageReader()
            detector.reset()
        } catch (e: Exception) {
            // ignore
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2002 && grantResults.isNotEmpty()
            && grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            openCamera()
        }
    }
}
