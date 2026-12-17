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
}
