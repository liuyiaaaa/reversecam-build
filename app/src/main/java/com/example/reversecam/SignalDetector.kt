package com.example.reversecam

import kotlin.math.abs

/**
 * 视频信号检测器。
 *
 * 原理：采集卡无信号时，通常输出纯色（蓝屏/黑屏/灰屏）或稳定彩条，
 * 画面亮度方差极低；有真实摄像头画面时，明暗细节丰富，方差明显升高。
 * 所以对 NV21 的 Y（亮度）平面采样算"平均绝对偏差"来判断有无信号。
 *
 * 相比算方差，MAD（平均绝对偏差）整数运算更快，且抗单点噪声。
 */
class SignalDetector {

    companion object {
        const val FORMAT_NV21 = 0
        const val FORMAT_RGBA = 1
    }

    // 滑动统计：连续多少帧判定为有/无信号，避免瞬时抖动来回跳
    private var presentStreak = 0
    private var absentStreak = 0

    /** 当前判定：是否检测到有效视频信号 */
    var signalPresent = false
        private set

    /** 最近一次亮度离散度得分（用于界面调试显示） */
    @Volatile
    var lastScore = 0.0
        private set

    @Volatile
    var lastMean = 0.0
        private set

    /**
     * 喂入一帧数据做检测。
     * @param data NV21 或 RGBA 字节数组
     * @param width 宽
     * @param height 高
     * @param format FORMAT_NV21 / FORMAT_RGBA
     * @param threshold 判定阈值，越大越严格（默认 6.0）
     * @param neededFrames 连续多少帧确认状态（默认 5）
     * @return 当前是否判定为"有信号"
     */
    fun feed(
        data: ByteArray?,
        width: Int,
        height: Int,
        format: Int,
        threshold: Double = 6.0,
        neededFrames: Int = 5
    ): Boolean {
        if (data == null || width <= 0 || height <= 0) return signalPresent

        val score = when (format) {
            FORMAT_NV21 -> madOfLuma(data, width, height)
            FORMAT_RGBA -> madOfRgbaLuma(data, width, height)
            else -> return signalPresent
        }
        lastScore = score

        if (score >= threshold) {
            presentStreak++
            absentStreak = 0
        } else {
            absentStreak++
            presentStreak = 0
        }

        // 状态翻转需要连续多帧确认
        if (!signalPresent && presentStreak >= neededFrames) {
            signalPresent = true
        } else if (signalPresent && absentStreak >= neededFrames) {
            signalPresent = false
        }
        return signalPresent
    }

    fun reset() {
        presentStreak = 0
        absentStreak = 0
        signalPresent = false
        lastScore = 0.0
    }

    /** NV21: 前 width*height 字节是 Y 平面 */
    private fun madOfLuma(data: ByteArray, width: Int, height: Int): Double {
        val total = width * height
        if (data.size < total) return 0.0
        val step = (total / 4096).coerceAtLeast(1) // 最多采样约 4096 点，够用且快
        var sum = 0L
        var count = 0
        var i = 0
        while (i < total) {
            sum += (data[i].toInt() and 0xFF)
            count++
            i += step
        }
        if (count == 0) return 0.0
        val mean = sum.toDouble() / count
        lastMean = mean
        var dev = 0L
        i = 0
        while (i < total) {
            dev += abs((data[i].toInt() and 0xFF) - mean).toLong()
            i += step
        }
        return dev.toDouble() / count
    }

    /** RGBA: 每 4 字节一个像素，取亮度 Y = 0.299R+0.587G+0.114B */
    private fun madOfRgbaLuma(data: ByteArray, width: Int, height: Int): Double {
        val pixels = width * height
        if (data.size < pixels * 4) return 0.0
        val step = (pixels / 4096).coerceAtLeast(1)
        val lumas = DoubleArray(4096)
        var count = 0
        var p = 0
        while (p < pixels && count < lumas.size) {
            val off = p * 4
            val r = data[off].toInt() and 0xFF
            val g = data[off + 1].toInt() and 0xFF
            val b = data[off + 2].toInt() and 0xFF
            lumas[count] = 0.299 * r + 0.587 * g + 0.114 * b
            count++
            p += step
        }
        if (count == 0) return 0.0
        var sum = 0.0
        for (j in 0 until count) sum += lumas[j]
        val mean = sum / count
        lastMean = mean
        var dev = 0.0
        for (j in 0 until count) dev += abs(lumas[j] - mean)
        return dev / count
    }
}
