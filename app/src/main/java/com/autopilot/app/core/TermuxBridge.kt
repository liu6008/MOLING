package com.autopilot.app.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

object TermuxBridge {
    const val EXTRA_REQUEST_ID = "termux_request_id"
    private const val TERMUX_PKG = "com.termux"
    private const val RUN_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN = "com.termux.RUN_COMMAND"
    private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
    private const val EXTRA_RESULT_BUNDLE = "result"
    private const val TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash"
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"

    data class Result(
        val ok: Boolean,
        val stdout: String = "",
        val stderr: String = "",
        val exitCode: Int = -1,
        val error: String = ""
    )

    private val waiters = ConcurrentHashMap<Int, CompletableDeferred<Result>>()
    private val seq = AtomicInteger(100)

    fun isInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }

    fun hasPermission(ctx: Context): Boolean = try {
        ContextCompat.checkSelfPermission(ctx, PERMISSION_RUN_COMMAND) ==
            PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) {
        false
    }

    suspend fun run(
        ctx: Context,
        command: String,
        workdir: String = TERMUX_HOME,
        timeoutSec: Int = 30,
        background: Boolean = false
    ): Result {
        if (command.isBlank()) return Result(false, error = "命令不能为空")
        if (!isInstalled(ctx)) {
            return Result(false, error = "未安装 Termux（com.termux）。请先安装 Termux 后再用 termux.run。")
        }
        if (!hasPermission(ctx)) {
            return Result(false, error = "未授予 Termux 运行权限 com.termux.permission.RUN_COMMAND。\n" +
                "可在电脑执行：adb shell pm grant ${ctx.packageName} $PERMISSION_RUN_COMMAND\n" +
                "或 Shizuku 执行：pm grant ${ctx.packageName} $PERMISSION_RUN_COMMAND")
        }

        val id = seq.incrementAndGet()
        val deferred = CompletableDeferred<Result>()
        waiters[id] = deferred
        val cb = Intent(ctx, TermuxResultReceiver::class.java)
            .putExtra(EXTRA_REQUEST_ID, id)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(ctx, id, cb, pendingFlags)
        val intent = Intent().apply {
            setClassName(TERMUX_PKG, RUN_SERVICE)
            action = ACTION_RUN
            putExtra(EXTRA_PATH, TERMUX_BASH)
            putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", command))
            putExtra(EXTRA_WORKDIR, workdir.ifBlank { TERMUX_HOME })
            putExtra(EXTRA_BACKGROUND, background)
            putExtra(EXTRA_SESSION_ACTION, 0)
            putExtra(EXTRA_PENDING_INTENT, pending)
        }

        try {
            ctx.startService(intent)
        } catch (e: Exception) {
            waiters.remove(id)
            return Result(false, error = "无法启动 Termux RunCommandService：${e.message}\n" +
                "请确认 Termux 已安装且未被系统冻结；Android 12+ 后台调用可能被限制。")
        }

        if (background) {
            waiters.remove(id)
            return Result(true, stdout = "已提交到 Termux 后台执行（不等待输出）。")
        }

        val waitMs = timeoutSec.coerceIn(5, 600) * 1000L
        val got = withTimeoutOrNull(waitMs) { deferred.await() }
        waiters.remove(id)
        return got ?: Result(false, error = "等待 Termux 结果超时（${timeoutSec}s）。\n" +
            "常见原因：\n" +
            "1. Termux 的 allow-external-apps 未开启：在 ~/.termux/termux.properties 写 allow-external-apps=true，再执行 termux-reload-settings；\n" +
            "2. 未授予 com.termux.permission.RUN_COMMAND；\n" +
            "3. 命令在等交互输入/联网，或 Termux 被系统冻结。")
    }

    fun onResult(intent: Intent) {
        val id = intent.getIntExtra(EXTRA_REQUEST_ID, -1)
        if (id < 0) return
        val bundle: Bundle? = try { intent.getBundleExtra(EXTRA_RESULT_BUNDLE) } catch (_: Exception) { null }
        val src = bundle ?: intent.extras
        val stdout = src?.getString("stdout").orEmpty()
        val stderr = src?.getString("stderr").orEmpty()
        val exit = try { src?.getInt("exitCode", -1) ?: -1 } catch (_: Exception) { -1 }
        val err = try { src?.getBoolean("err", false) ?: false } catch (_: Exception) { false }
        val errmsg = src?.getString("errmsg").orEmpty()
        val result = Result(
            ok = !err && exit == 0,
            stdout = stdout,
            stderr = stderr,
            exitCode = exit,
            error = errmsg
        )
        waiters.remove(id)?.complete(result)
    }

    fun statusText(ctx: Context): String {
        val installed = isInstalled(ctx)
        val granted = hasPermission(ctx)
        return buildString {
            append("Termux：").append(if (installed) "已安装" else "未安装")
            append("；RUN_COMMAND 权限：").append(if (granted) "已授予" else "未授予")
            if (installed && !granted) append("（需 pm grant 或系统授权）")
            append("；还需 Termux 侧 allow-external-apps=true")
        }
    }

    fun format(r: Result): String = buildString {
        if (r.error.isNotBlank()) append("错误：").append(r.error).append('\n')
        appendOut("stdout", r.stdout)
        appendOut("stderr", r.stderr)
        append("exitCode=").append(r.exitCode)
    }

    private fun StringBuilder.appendOut(label: String, raw: String) {
        if (raw.isBlank()) return
        val limit = 20000
        val text = if (raw.length > limit)
            raw.take(limit) + "\n…（输出过长，已截断，原长 ${raw.length} 字符）"
        else raw
        append(label).append(":\n").append(text.trimEnd()).append('\n')
    }
}
