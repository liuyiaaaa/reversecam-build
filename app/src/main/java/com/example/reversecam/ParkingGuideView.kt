package com.example.reversecam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * 倒车辅助线：画在摄像头画面上的绿/黄/红三段弧线与水平线。
 * 纯装饰，可按你的车型在 onDraw 里调整比例。
 */
class ParkingGuideView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    // 不能命名 enabled：会与 android.view.View.setEnabled(Boolean) 产生 JVM 签名冲突
    var guidesVisible = true
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!guidesVisible) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        val cx = w / 2f
        val baseY = h * 0.72f

        // 三条由近到远的弧线：绿（安全） 黄（注意） 红（危险）
        drawArc(canvas, cx, baseY, h * 0.10f, Color.rgb(40, 220, 90))
        drawArc(canvas, cx, baseY, h * 0.18f, Color.rgb(250, 210, 40))
        drawArc(canvas, cx, baseY, h * 0.28f, Color.rgb(240, 60, 60))

        // 两侧导向直线
        paint.color = Color.rgb(40, 220, 90)
        canvas.drawLine(cx - w * 0.20f, h, cx - w * 0.10f, baseY, paint)
        canvas.drawLine(cx + w * 0.20f, h, cx + w * 0.10f, baseY, paint)
    }

    private fun drawArc(canvas: Canvas, cx: Float, baseY: Float, radius: Float, color: Int) {
        paint.color = color
        val left = cx - radius
        val top = baseY - radius
        val right = cx + radius
        val bottom = baseY + radius
        // 只画下半部分 0°~180° 中的一段，模拟倒车轨迹弧
        canvas.drawArc(left, top, right, bottom, 0f, 180f, false, paint)
    }
}
