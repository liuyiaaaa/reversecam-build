package com.example.reversecam

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "reversecam_prefs"
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        if (!this::sp.isInitialized) {
            sp = ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        }
    }

    fun threshold(): Double = sp.getFloat("threshold", 6.0f).toDouble()
    fun setThreshold(v: Double) = sp.edit().putFloat("threshold", v.toFloat()).apply()

    fun showGuide(): Boolean = sp.getBoolean("show_guide", true)
    fun setShowGuide(v: Boolean) = sp.edit().putBoolean("show_guide", v).apply()

    fun showDebug(): Boolean = sp.getBoolean("show_debug", false)
    fun setShowDebug(v: Boolean) = sp.edit().putBoolean("show_debug", v).apply()

    fun autoStart(): Boolean = sp.getBoolean("autostart", true)
    fun setAutoStart(v: Boolean) = sp.edit().putBoolean("autostart", v).apply()

    // ---- 倒档 GPIO 触发 ----
    /** 检测倒档信号的 GPIO 编号，默认 148（J30 Pin8 / GPIO4_C4） */
    fun reverseGpio(): Int = sp.getInt("reverse_gpio", 148)
    fun setReverseGpio(v: Int) = sp.edit().putInt("reverse_gpio", v).apply()

    /** 触发极性：true=低电平触发(active-low，默认)，false=高电平触发 */
    fun activeLow(): Boolean = sp.getBoolean("active_low", true)
    fun setActiveLow(v: Boolean) = sp.edit().putBoolean("active_low", v).apply()

    /** 是否启用 GPIO 倒档触发。关闭时退回旧的"常驻预览+视频信号检测"模式 */
    fun gpioTriggerEnabled(): Boolean = sp.getBoolean("gpio_trigger_enabled", true)
    fun setGpioTriggerEnabled(v: Boolean) = sp.edit().putBoolean("gpio_trigger_enabled", v).apply()
}
