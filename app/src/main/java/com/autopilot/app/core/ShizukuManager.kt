package com.autopilot.app.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

object ShizukuManager {
    const val PERMISSION_REQUEST_CODE = 10001

    private val executor: ExecutorService = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val permissionListeners = mutableListOf<(Boolean) -> Unit>()

    private val logBuffer = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private const val LOG_CAP = 300
    private val logTime = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())

    private fun log(s: String) {
        val line = "[${logTime.format(java.util.Date())}] $s"
        logBuffer.add(line)
        while (logBuffer.size > LOG_CAP) logBuffer.poll()
        try { AppLogger.log("Shizuku", s) } catch (_: Exception) {}
    }

    fun logs(): List<String> = logBuffer.toList().asReversed()

    fun clearLogs() { logBuffer.clear() }

    fun statusText(): String = buildString {
        append("Shizuku 服务: ").append(if (isServerAvailable()) "在线" else "离线").append("\n")
        append("授权状态: ").append(if (isGranted()) "已授权" else "未授权").append("\n")
        append("执行模式: ").append("可配超时（sys.shell 传 timeout 秒，默认 300；不传则无限等待）").append("\n")
        append("线程池: ").append("fixed(2)").append("\n")
    }

    private val newProcessMethod: Method by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        ).apply { isAccessible = true }
    }

    private fun createProcess(cmd: String): ShizukuRemoteProcess? = try {

        newProcessMethod.invoke(null, arrayOf("sh", "-c", cmd), null, null) as ShizukuRemoteProcess
    } catch (e: Exception) {
        null
    }

    fun isServerAvailable(): Boolean = try { Shizuku.pingBinder() } catch (e: Exception) { false }

    fun isGranted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) { false }

    fun isReady(): Boolean = isServerAvailable() && isGranted()

    fun requestPermission(context: Context) {
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (e: Exception) {
            val pkg = "moe.shizuku.privileged.api"
            try {
                context.startActivity(Intent("android.intent.action.VIEW", android.net.Uri.parse("market://details?id=$pkg")))
            } catch (e2: Exception) {
                context.startActivity(Intent("android.intent.action.VIEW", android.net.Uri.parse("https://shizuku.rikka.app/download")))
            }
        }
    }

    fun addPermissionListener(l: (Boolean) -> Unit) { permissionListeners.add(l) }

    fun notifyPermissionResult(granted: Boolean) {
        if (granted) log("授权成功")
        else log("授权被拒绝")
        main.post { permissionListeners.forEach { it(granted) } }
    }

    fun registerBinderCallbacks(onDeath: () -> Unit) {
        try {
            Shizuku.addBinderDeadListener { main.post { onDeath() } }
        } catch (e: Exception) { }
    }

    fun registerRequestResultListener() {
        try {
            Shizuku.addRequestPermissionResultListener { requestCode, grantResult ->
                if (requestCode == PERMISSION_REQUEST_CODE) {
                    notifyPermissionResult(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            }
        } catch (e: Exception) { }
    }

    private fun runShell(cmd: String, holder: java.util.concurrent.atomic.AtomicReference<ShizukuRemoteProcess>? = null): ShellResult {
        val startMs = System.currentTimeMillis()
        val cost = { "${System.currentTimeMillis() - startMs}ms" }
        val process = createProcess(cmd)
            ?: return ShellResult(false, "", "无法创建 Shell 进程（Shizuku 版本兼容问题）")
        holder?.set(process)
        log("▶ $cmd")
        try {
            val sb = StringBuilder()
            val t1 = Thread { try { process.inputStream.bufferedReader().use { sb.append(it.readText()) } } catch (_: Exception) {} }
            val t2 = Thread { try { process.errorStream.bufferedReader().use { sb.append(it.readText()) } } catch (_: Exception) {} }
            t1.start(); t2.start()

            process.waitFor()
            t1.join(3000); t2.join(3000)
            val exitCode = try { process.exitValue() } catch (_: Exception) { -1 }
            log("✔ 完成(${cost()}, exit=$exitCode): $cmd")
            return ShellResult(true, sb.toString().trim(), "")
        } catch (e: Exception) {
            log("✖ 异常(${cost()}): ${e.message} | $cmd")
            return ShellResult(false, "", "执行失败: ${e.message}")
        } finally {

            try { if (process.isAlive) process.destroyForcibly() } catch (_: Exception) {}
            try { process.destroy() } catch (_: Exception) {}
        }
    }

    fun exec(cmd: String, timeoutSec: Long? = null): ShellResult {
        if (!isReady()) {
            log("Shizuku 未就绪: $cmd")
            return ShellResult(false, "", "Shizuku 未就绪")
        }

        val holder = java.util.concurrent.atomic.AtomicReference<ShizukuRemoteProcess>()
        val task = executor.submit(java.util.concurrent.Callable { runShell(cmd, holder) })
        return try {
            if (timeoutSec != null && timeoutSec > 0)
                task.get(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
            else
                task.get()
        } catch (e: java.util.concurrent.TimeoutException) {
            task.cancel(true)
            try { holder.get()?.destroyForcibly() } catch (_: Exception) {}
            try { holder.get()?.destroy() } catch (_: Exception) {}
            log("✖ 超时(>${timeoutSec}s)已强杀: $cmd")
            ShellResult(false, "", "Shizuku 命令执行超时（超过 ${timeoutSec} 秒），已强制终止")
        } catch (e: Exception) {

            task.cancel(true)
            try { holder.get()?.destroyForcibly() } catch (_: Exception) {}
            log("✖ 执行异常: ${e.message} | $cmd")
            ShellResult(false, "", "执行失败: ${e.message}")
        }
    }

    fun execAsync(cmd: String, timeoutSec: Long? = null, onResult: (ShellResult) -> Unit) {
        if (!isReady()) {
            log("Shizuku 未就绪: $cmd")
            main.post { onResult(ShellResult(false, "", "Shizuku 未就绪")) }
            return
        }
        executor.submit {
            val r = runShell(cmd)
            main.post { onResult(r) }
        }
    }

    fun openProcess(cmd: String): Process? {
        if (!isReady()) return null
        return try { createProcess(cmd) } catch (e: Exception) { null }
    }
}

data class ShellResult(val ok: Boolean, val out: String, val err: String)
