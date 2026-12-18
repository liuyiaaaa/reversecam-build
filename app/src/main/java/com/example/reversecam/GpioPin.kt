package com.example.reversecam

import android.util.Log
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader

/**
 * 通过 su 读取 sysfs GPIO 电平。
 *
 * 背景：
 *  - 倒车灯是 12V，经电平转换模块降到 3.3V 接到开发板 J30 的某个 GPIO。
 *  - 该 GPIO 已被系统以 bootinit-gpio 导出，value 文件是 666，
 *    但普通 app 进程读 sysfs 仍受 SELinux 限制，所以用 su 开一个持久 root shell 读取。
 *  - 用持久 shell（而不是每次 exec）避免频繁 fork 进程导致的抖动和延迟。
 *
 * 触发电平：
 *  - activeLow=true ：读到 0 视为"挂倒档"（低电平触发，抗悬空干扰，推荐）
 *  - activeLow=false：读到 1 视为"挂倒档"（高电平触发）
 */
class GpioPin(private val gpio: Int, private val activeLow: Boolean) {

    private val valuePath = "/sys/class/gpio/gpio$gpio/value"
    private val directionPath = "/sys/class/gpio/gpio$gpio/direction"
    private var process: Process? = null
    private var writer: DataOutputStream? = null
    private var reader: BufferedReader? = null
    private var errorThread: Thread? = null

    @Volatile
    private var running = false

    /** 确保 GPIO 已 export 且方向为 in（root 下执行，一次性） */
    fun ensureExported() {
        execRoot("if [ ! -d /sys/class/gpio/gpio$gpio ]; then echo $gpio > /sys/class/gpio/export; fi")
        execRoot("echo in > $directionPath")
    }

    /** 启动持久 su shell */
    fun startShell(): Boolean {
        return try {
            if (process != null) return true
            process = Runtime.getRuntime().exec(arrayOf("su"))
            writer = DataOutputStream(process!!.outputStream)
            reader = BufferedReader(InputStreamReader(process!!.inputStream))
            // 抽干 stderr，避免缓冲区满导致 shell 阻塞
            errorThread = Thread {
                try {
                    val er = BufferedReader(InputStreamReader(process!!.errorStream))
                    while (true) er.readLine() ?: break
                } catch (_: Exception) {
                }
            }.apply { isDaemon = true; start() }
            // 设置方向为输入（无 stdout 输出）
            writer!!.writeBytes("echo in > $directionPath\n")
            writer!!.flush()
            running = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "startShell failed: ${e.message}")
            false
        }
    }

    /** 读一次原始电平（0/1），失败返回 null */
    fun readRaw(): Int? {
        if (!running || writer == null || reader == null) return null
        return try {
            writer!!.writeBytes("cat $valuePath\n")
            writer!!.flush()
            reader!!.readLine()?.trim()?.toIntOrNull()
        } catch (e: Exception) {
            Log.e(TAG, "readRaw failed: ${e.message}")
            null
        }
    }

    /** 读一次并转换成"是否挂倒档" */
    fun isReverseActive(): Boolean? {
        val raw = readRaw() ?: return null
        return if (activeLow) raw == 0 else raw == 1
    }

    fun stopShell() {
        running = false
        try {
            writer?.writeBytes("exit\n")
            writer?.flush()
            writer?.close()
            reader?.close()
            process?.destroy()
        } catch (_: Exception) {
        }
        writer = null
        reader = null
        process = null
    }

    /** 执行一次 root 命令（短命令，用完即弃） */
    private fun execRoot(cmd: String) {
        try {
            val p = Runtime.getRuntime().exec(arrayOf("su"))
            val dw = DataOutputStream(p.outputStream)
            dw.writeBytes("$cmd\nexit\n")
            dw.flush()
            p.waitFor()
        } catch (e: Exception) {
            Log.e(TAG, "execRoot failed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "GpioPin"
    }
}
