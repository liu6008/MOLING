package com.autopilot.app.core

import android.app.PendingIntent
import android.util.Base64
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.autopilot.app.data.ToolResult
import org.json.JSONArray
import org.json.JSONObject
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
        val error: String = "",
        val jobId: String = ""
    )

    data class JobRecord(
        val id: String,
        val command: String,
        val workdir: String,
        val startedAt: Long
    )

    data class JobStatus(
        val id: String,
        val state: String,
        val exitCode: Int? = null,
        val stdout: String = "",
        val stderr: String = ""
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
        workdir: String = "",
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

        val wd = workdir.trim().ifBlank { WorkdirStore.termuxDefault(ctx) }
        if (background) return runBackground(ctx, command, wd)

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
            putExtra(EXTRA_WORKDIR, wd)
            putExtra(EXTRA_BACKGROUND, false)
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

        val waitMs = timeoutSec.coerceIn(5, 600) * 1000L
        val got = withTimeoutOrNull(waitMs) { deferred.await() }
        waiters.remove(id)
        return got ?: Result(false, error = "等待 Termux 结果超时（${timeoutSec}s）。\n" +
            "常见原因：\n" +
            "1. Termux 的 allow-external-apps 未开启：在 ~/.termux/termux.properties 写 allow-external-apps=true，再执行 termux-reload-settings；\n" +
            "2. 未授予 com.termux.permission.RUN_COMMAND；\n" +
            "3. 命令在等交互输入/联网，或 Termux 被系统冻结。")
    }

    private fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun jobPrefs(ctx: Context) = ctx.applicationContext
        .getSharedPreferences("autopilot_store", Context.MODE_PRIVATE)

    fun listJobs(ctx: Context): List<JobRecord> {
        val raw = jobPrefs(ctx).getString("termux_jobs", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<JobRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isNotBlank()) out.add(JobRecord(id, o.optString("command"), o.optString("workdir"),
                    o.optLong("startedAt", 0L)))
            }
            out
        } catch (_: Exception) { emptyList() }
    }

    private fun saveJobs(ctx: Context, jobs: List<JobRecord>) {
        val arr = JSONArray()
        for (j in jobs.takeLast(30)) {
            arr.put(JSONObject().put("id", j.id).put("command", j.command)
                .put("workdir", j.workdir).put("startedAt", j.startedAt))
        }
        jobPrefs(ctx).edit().putString("termux_jobs", arr.toString()).apply()
    }

    private fun runBackground(ctx: Context, command: String, workdir: String): Result {
        val jobId = "j" + System.currentTimeMillis().toString(36) + "_" + seq.incrementAndGet()
        val wd = workdir.ifBlank { TERMUX_HOME }
        val rec = JobRecord(jobId, command.take(1000), wd, System.currentTimeMillis())
        saveJobs(ctx, listJobs(ctx) + rec)

        val script = buildString {
            append("#!/data/data/com.termux/files/usr/bin/bash\n")
            append("J=\"\$HOME/.moling/jobs/").append(jobId).append("\"\n")
            append("rm -f \"\$J.exit\"\n")
            append("cd ").append(q(wd)).append(" || { echo ").append(q("工作目录不存在: $wd"))
                .append(" > \"\$J.err\"; echo 127 > \"\$J.exit\"; exit 127; }\n")
            append("bash -lc \"\$(cat \"\$J.cmd\")\" > \"\$J.out\" 2> \"\$J.err\"\n")
            append("code=\$?\n")
            append("echo \$code > \"\$J.exit\"\n")
            append("exit \$code\n")
        }
        val b64Cmd = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val b64Script = Base64.encodeToString(script.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val wrapper = "mkdir -p \"\$HOME/.moling/jobs\" && J=\"\$HOME/.moling/jobs/$jobId\" && " +
            "echo ${q(b64Cmd)} | base64 -d > \"\$J.cmd\" && " +
            "echo ${q(b64Script)} | base64 -d > \"\$J.sh\" && chmod 700 \"\$J.sh\" && " +
            "( nohup bash \"\$J.sh\" > /dev/null 2>&1 & echo \$! > \"\$J.pid\" )"

        val reqId = seq.incrementAndGet()
        val cb = Intent(ctx, TermuxResultReceiver::class.java).putExtra(EXTRA_REQUEST_ID, reqId)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(ctx, reqId, cb, pendingFlags)
        val intent = Intent().apply {
            setClassName(TERMUX_PKG, RUN_SERVICE)
            action = ACTION_RUN
            putExtra(EXTRA_PATH, TERMUX_BASH)
            putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", wrapper))
            putExtra(EXTRA_WORKDIR, TERMUX_HOME)
            putExtra(EXTRA_BACKGROUND, true)
            putExtra(EXTRA_SESSION_ACTION, 0)
            putExtra(EXTRA_PENDING_INTENT, pending)
        }
        return try {
            ctx.startService(intent)
            Result(true, stdout = "后台任务已提交，job_id=$jobId", jobId = jobId)
        } catch (e: Exception) {
            Result(false, error = "无法提交 Termux 后台任务：${e.message}", jobId = jobId)
        }
    }

    private fun queryJobsShell(ids: List<String>, withOutput: Boolean): String {
        val safeIds = ids.filter { it.matches(Regex("[A-Za-z0-9_]+")) }
        if (safeIds.isEmpty()) return ""
        val sb = StringBuilder()
        for (id in safeIds) {
            sb.append("J=\"\$HOME/.moling/jobs/").append(id).append("\"; ")
            sb.append("echo \"==MOLING_JOB==$id\"; ")
            sb.append("if [ -f \"\$J.exit\" ]; then echo \"STATE=DONE\"; echo \"EXIT=\$(cat \"\$J.exit\")\"; ")
            sb.append("else p=\$(cat \"\$J.pid\" 2>/dev/null); ")
            sb.append("if [ -n \"\$p\" ] && kill -0 \"\$p\" 2>/dev/null; then echo \"STATE=RUNNING\"; ")
            sb.append("else echo \"STATE=UNKNOWN\"; fi; fi; ")
            if (withOutput) {
                sb.append("echo \"==MOLING_OUT==\"; tail -c 12000 \"\$J.out\" 2>/dev/null; echo; ")
                sb.append("echo \"==MOLING_ERR==\"; tail -c 6000 \"\$J.err\" 2>/dev/null; echo; ")
            }
        }
        return sb.toString()
    }

    private fun parseJobStatuses(raw: String, ids: List<String>): List<JobStatus> {
        val out = LinkedHashMap<String, JobStatus>()
        for (id in ids) out[id] = JobStatus(id, "UNKNOWN")
        val blocks = raw.split("==MOLING_JOB==").drop(1)
        for (block in blocks) {
            val lines = block.lines()
            val id = lines.firstOrNull()?.trim().orEmpty()
            if (id.isEmpty()) continue
            val state = lines.firstOrNull { it.startsWith("STATE=") }?.substringAfter("STATE=")?.trim() ?: "UNKNOWN"
            val exit = lines.firstOrNull { it.startsWith("EXIT=") }?.substringAfter("EXIT=")?.trim()?.toIntOrNull()
            val outPart = if (block.contains("==MOLING_OUT==")) block.substringAfter("==MOLING_OUT==").substringBefore("==MOLING_ERR==") else ""
            val errPart = if (block.contains("==MOLING_ERR==")) block.substringAfter("==MOLING_ERR==") else ""
            out[id] = JobStatus(id, state, exit, outPart.trimEnd(), errPart.trimEnd())
        }
        return ids.map { out[it] ?: JobStatus(it, "UNKNOWN") }
    }

    suspend fun queryJobs(ctx: Context, ids: List<String>, withOutput: Boolean = false): Result {
        if (ids.isEmpty()) return Result(true)
        val r = run(ctx, queryJobsShell(ids, withOutput), timeoutSec = 20, background = false)
        if (!r.ok) return r
        val statuses = parseJobStatuses(r.stdout, ids)
        val encoded = JSONArray()
        for (s in statuses) {
            encoded.put(JSONObject().put("id", s.id).put("state", s.state)
                .put("exitCode", s.exitCode ?: JSONObject.NULL)
                .put("stdout", s.stdout).put("stderr", s.stderr))
        }
        return Result(true, stdout = encoded.toString())
    }

    suspend fun killJob(ctx: Context, id: String): Result {
        if (!id.matches(Regex("[A-Za-z0-9_]+"))) return Result(false, error = "非法任务 ID")
        val cmd = "J=\"\$HOME/.moling/jobs/$id\"; " +
            "if [ -f \"\$J.exit\" ]; then echo ALREADY_DONE; echo \$(cat \"\$J.exit\"); exit 0; fi; " +
            "p=\$(cat \"\$J.pid\" 2>/dev/null); " +
            "if [ -z \"\$p\" ]; then echo NO_PID; echo 1 > \"\$J.exit\"; exit 0; fi; " +
            "pkill -TERM -P \"\$p\" 2>/dev/null; kill -TERM \"\$p\" 2>/dev/null; sleep 0.3; " +
            "pkill -KILL -P \"\$p\" 2>/dev/null; kill -KILL \"\$p\" 2>/dev/null; " +
            "echo 143 > \"\$J.exit\"; echo KILLED"
        return run(ctx, cmd, timeoutSec = 15, background = false)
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
        if (r.jobId.isNotBlank()) append("job_id=").append(r.jobId).append('\n')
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
