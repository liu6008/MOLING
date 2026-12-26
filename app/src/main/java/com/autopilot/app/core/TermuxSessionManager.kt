package com.autopilot.app.core

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Termux 持久会话：在 Termux 侧运行一个常驻 bash 工作者，通过 FIFO 接收单行命令，
 * 输出追加到会话日志。无真实 PTY，交互式全屏程序（vim/top 等）不适用。
 */
object TermuxSessionManager {
    private const val PREFS = "autopilot_store"
    private const val KEY = "termux_sessions"
    private const val MAX_SESSIONS = 20
    private val seq = AtomicInteger(0)

    data class SessionRecord(val id: String, val workdir: String, val openedAt: Long, val offset: Long = 0L)
    data class SessionRead(val id: String, val state: String, val output: String, val offset: Long, val more: Boolean, val size: Long)

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun prefs(ctx: Context) = ctx.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(ctx: Context): List<SessionRecord> {
        val raw = prefs(ctx).getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<SessionRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isNotBlank()) out.add(SessionRecord(
                    id, o.optString("workdir"), o.optLong("openedAt", 0L), o.optLong("offset", 0L)
                ))
            }
            out
        } catch (_: Exception) { emptyList() }
    }

    private fun save(ctx: Context, items: List<SessionRecord>) {
        val arr = JSONArray()
        for (s in items.takeLast(MAX_SESSIONS)) {
            arr.put(JSONObject().put("id", s.id).put("workdir", s.workdir)
                .put("openedAt", s.openedAt).put("offset", s.offset))
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    private fun find(ctx: Context, id: String): SessionRecord? = list(ctx).firstOrNull { it.id == id }

    private fun updateOffset(ctx: Context, id: String, offset: Long) {
        val items = list(ctx).map { if (it.id == id) it.copy(offset = offset) else it }
        save(ctx, items)
    }

    private fun validId(id: String): Boolean = id.matches(Regex("[A-Za-z0-9_]+"))

    private fun sessionResultError(r: TermuxBridge.Result): String =
        r.error.ifBlank { "Termux 执行失败" } + if (r.stdout.isNotBlank()) "\n${r.stdout.take(1000)}" else ""

    private fun buildWorker(id: String, workdir: String): String = buildString {
        append("#!/data/data/com.termux/files/usr/bin/bash\n")
        append("J=\"\$HOME/.moling/sessions/").append(id).append("\"\n")
        append("echo \$\$ > \"\$J.pid\"\n")
        append("cleanup() { echo \"closed\" > \"\$J.closed\"; echo 143 > \"\$J.exit\"; exit 0; }\n")
        append("trap cleanup TERM HUP INT\n")
        append("cd ").append(q(workdir)).append(" || { echo ")
            .append(q("会话启动失败：工作目录不存在或不可访问: $workdir"))
            .append(" > \"\$J.out\"; echo 127 > \"\$J.exit\"; echo closed > \"\$J.closed\"; exit 127; }\n")
        append("exec 3<> \"\$J.in\"\n")
        append("echo \"__MOLING_READY__\" >> \"\$J.out\"\n")
        append("while IFS= read -r -u 3 line; do\n")
        append("  if [ \"\$line\" = \"__MOLING_CLOSE__\" ]; then break; fi\n")
        append("  echo \"__MOLING_BEGIN__\" >> \"\$J.out\"\n")
        append("  ( eval \"\$line\" ) >> \"\$J.out\" 2>&1 &\n")
        append("  child=\$!\n")
        append("  echo \"\$child\" > \"\$J.child\"\n")
        append("  wait \"\$child\"\n")
        append("  code=\$?\n")
        append("  rm -f \"\$J.child\"\n")
        append("  echo \"__MOLING_END__\$code\" >> \"\$J.out\"\n")
        append("done\n")
        append("echo \"closed\" > \"\$J.closed\"\n")
        append("echo 143 > \"\$J.exit\"\n")
        append("exit 0\n")
    }

    suspend fun openSession(ctx: Context, workdir: String = ""): TermuxBridge.Result {
        val wd = workdir.trim().ifBlank { WorkdirStore.termuxDefault(ctx) }
        val id = "s" + System.currentTimeMillis().toString(36) + "_" + seq.incrementAndGet()
        val worker = buildWorker(id, wd)
        val b64 = Base64.encodeToString(worker.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val wrapper = buildString {
            append("set -e; ")
            append("mkdir -p \"\$HOME/.moling/sessions\"; ")
            append("J=\"\$HOME/.moling/sessions/").append(id).append("\"; ")
            append("rm -rf \"\$J\"; mkdir -p \"\$J\"; ")
            append("mkfifo \"\$J.in\"; ")
            append("echo ").append(q(b64)).append(" | base64 -d > \"\$J/worker.sh\"; ")
            append("chmod 700 \"\$J/worker.sh\"; ")
            append("( nohup bash \"\$J/worker.sh\" > /dev/null 2>&1 & echo \$! > \"\$J.pid\" ); ")
            append("sleep 0.3; ")
            append("if [ -f \"\$J.closed\" ]; then cat \"\$J.out\" 2>/dev/null || true; exit 1; fi; ")
            append("echo SESSION_OPENED")
        }
        val r = TermuxBridge.run(ctx, wrapper, workdir = WorkdirStore.DEFAULT_TERMUX_DIR, timeoutSec = 15)
        if (!r.ok || !r.stdout.contains("SESSION_OPENED")) {
            return TermuxBridge.Result(false, stdout = r.stdout, stderr = r.stderr, error = sessionResultError(r), jobId = id)
        }
        val rec = SessionRecord(id, wd, System.currentTimeMillis(), 0L)
        save(ctx, list(ctx) + rec)
        return r.copy(ok = true, stdout = "会话已打开。", jobId = id)
    }

    private fun stateQuery(id: String): String {
        return "J=\"\$HOME/.moling/sessions/$id\"; " +
            "if [ -f \"\$J.closed\" ]; then echo CLOSED; " +
            "elif p=\$(cat \"\$J.pid\" 2>/dev/null) && [ -n \"\$p\" ] && kill -0 \"\$p\" 2>/dev/null; then echo OPEN; " +
            "else echo STOPPED; fi"
    }

    suspend fun states(ctx: Context, ids: List<String>): Pair<Boolean, Map<String, String>> {
        val safe = ids.filter { validId(it) }
        if (safe.isEmpty()) return true to emptyMap()
        val sb = StringBuilder()
        for (id in safe) {
            sb.append("echo \"==MOLING_SESSION==$id\"; ").append(stateQuery(id)).append("; ")
        }
        val r = TermuxBridge.run(ctx, sb.toString(), workdir = WorkdirStore.DEFAULT_TERMUX_DIR, timeoutSec = 20)
        if (!r.ok) return false to emptyMap()
        val map = LinkedHashMap<String, String>()
        val blocks = r.stdout.split("==MOLING_SESSION==").drop(1)
        for (b in blocks) {
            val lines = b.lines()
            val id = lines.firstOrNull()?.trim().orEmpty()
            if (id.isEmpty()) continue
            map[id] = lines.drop(1).firstOrNull { it.isNotBlank() }?.trim() ?: "UNKNOWN"
        }
        for (id in safe) if (!map.containsKey(id)) map[id] = "UNKNOWN"
        return true to map
    }

    suspend fun send(ctx: Context, id: String, input: String): TermuxBridge.Result {
        if (!validId(id)) return TermuxBridge.Result(false, error = "非法会话 ID")
        if (input.isBlank()) return TermuxBridge.Result(false, error = "输入不能为空")
        if (input.toByteArray(Charsets.UTF_8).size > 32_000) {
            return TermuxBridge.Result(false, error = "输入过长（上限约 32000 字节），请拆成多条命令发送")
        }
        val rec = find(ctx, id) ?: return TermuxBridge.Result(false, error = "会话不存在：$id")
        val b64 = Base64.encodeToString(input.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val cmd = "J=\"\$HOME/.moling/sessions/$id\"; " +
            "p=\$(cat \"\$J.pid\" 2>/dev/null); " +
            "if [ -f \"\$J.closed\" ] || [ -z \"\$p\" ] || ! kill -0 \"\$p\" 2>/dev/null; then echo __NOT_OPEN__; exit 3; fi; " +
            "{ echo ${q(b64)} | base64 -d; echo; } >> \"\$J.in\" && echo __SENT__"
        val r = TermuxBridge.run(ctx, cmd, workdir = WorkdirStore.DEFAULT_TERMUX_DIR, timeoutSec = 15)
        if (!r.ok || !r.stdout.contains("__SENT__")) {
            val msg = if (r.stdout.contains("__NOT_OPEN__")) "会话未运行：${rec.id}" else sessionResultError(r)
            return TermuxBridge.Result(false, stdout = r.stdout, stderr = r.stderr, error = msg)
        }
        return TermuxBridge.Result(true, stdout = "已发送。", jobId = rec.id)
    }

    private suspend fun readOnce(ctx: Context, id: String, offset: Long, maxBytes: Int): TermuxBridge.Result {
        val cmd = "J=\"\$HOME/.moling/sessions/$id\"; " +
            "echo \"==META==\"; ${stateQuery(id)}; " +
            "echo \"==SIZE==\"; wc -c < \"\$J.out\" 2>/dev/null || echo 0; " +
            "echo \"==OUT==\"; tail -c +${offset + 1} \"\$J.out\" 2>/dev/null | head -c $maxBytes; " +
            "echo; echo \"==END==\""
        return TermuxBridge.run(ctx, cmd, workdir = WorkdirStore.DEFAULT_TERMUX_DIR, timeoutSec = 20)
    }

    fun parseRead(id: String, raw: String, offset: Long): SessionRead {
        val state = raw.substringAfter("==META==", "").substringBefore("==SIZE==").trim().ifEmpty { "UNKNOWN" }
        val size = raw.substringAfter("==SIZE==", "").substringBefore("==OUT==").trim().toLongOrNull() ?: 0L
        val outPart = raw.substringAfter("==OUT==", "").substringBefore("==END==")
        val output = outPart.removePrefix("\r\n").removePrefix("\n")
        val bytes = output.toByteArray(Charsets.UTF_8).size.toLong()
        val newOffset = if (offset + bytes >= size) size else offset + bytes
        return SessionRead(id, state, output, newOffset, newOffset < size, size)
    }

    suspend fun read(ctx: Context, id: String, maxBytes: Int = 12000): Pair<TermuxBridge.Result, SessionRead?> {
        if (!validId(id)) return TermuxBridge.Result(false, error = "非法会话 ID") to null
        val rec = find(ctx, id) ?: return TermuxBridge.Result(false, error = "会话不存在：$id") to null
        val limit = maxBytes.coerceIn(1024, 30000)
        var offset = rec.offset
        var r = readOnce(ctx, id, offset, limit)
        if (!r.ok) return r to null
        var parsed = parseRead(id, r.stdout, offset)
        if (parsed.size < offset && offset > 0) {
            // 日志被重建/轮转，回到开头重读
            r = readOnce(ctx, id, 0L, limit)
            if (!r.ok) return r to null
            parsed = parseRead(id, r.stdout, 0L)
        }
        updateOffset(ctx, id, parsed.offset)
        return TermuxBridge.Result(true) to parsed
    }

    suspend fun signal(ctx: Context, id: String, sigRaw: String): TermuxBridge.Result {
        if (!validId(id)) return TermuxBridge.Result(false, error = "非法会话 ID")
        val sig = sigRaw.trim().uppercase().removePrefix("SIG")
        if (sig !in setOf("INT", "TERM", "KILL", "HUP", "QUIT")) {
            return TermuxBridge.Result(false, error = "不支持的信号：$sigRaw（可用 INT/TERM/KILL/HUP/QUIT）")
        }
        val cmd = "J=\"\$HOME/.moling/sessions/$id\"; " +
            "p=\$(cat \"\$J.child\" 2>/dev/null); " +
            "if [ -z \"\$p\" ] || ! kill -0 \"\$p\" 2>/dev/null; then echo __NO_CHILD__; else kill -$sig \"\$p\" 2>/dev/null && echo __SIGNALED__ || echo __NO_CHILD__; fi"
        val r = TermuxBridge.run(ctx, cmd, workdir = WorkdirStore.DEFAULT_TERMUX_DIR, timeoutSec = 12)
        if (!r.ok) return r
        return if (r.stdout.contains("__SIGNALED__")) {
            TermuxBridge.Result(true, stdout = "已向会话当前子进程发送 SIG$sig。")
        } else {
            TermuxBridge.Result(false, error = "会话当前没有正在运行的子进程。")
        }
    }

    suspend fun close(ctx: Context, id: String): TermuxBridge.Result {
        if (!validId(id)) return TermuxBridge.Result(false, error = "非法会话 ID")
        val rec = find(ctx, id) ?: return TermuxBridge.Result(false, error = "会话不存在：$id")
        val cmd = "J=\"\$HOME/.moling/sessions/$id\"; " +
            "if [ -f \"\$J.closed\" ]; then echo __ALREADY_CLOSED__; exit 0; fi; " +
            "c=\$(cat \"\$J.child\" 2>/dev/null); [ -n \"\$c\" ] && kill -TERM \"\$c\" 2>/dev/null || true; " +
            "p=\$(cat \"\$J.pid\" 2>/dev/null); " +
            "if [ -n \"\$p\" ] && kill -0 \"\$p\" 2>/dev/null; then kill -TERM \"\$p\" 2>/dev/null; sleep 0.2; kill -KILL \"\$p\" 2>/dev/null || true; fi; " +
            "echo closed > \"\$J.closed\"; echo 143 > \"\$J.exit\"; echo __CLOSED__"
        val r = TermuxBridge.run(ctx, cmd, workdir = WorkdirStore.DEFAULT_TERMUX_DIR, timeoutSec = 15)
        if (!r.ok) return r
        return TermuxBridge.Result(true, stdout = if (r.stdout.contains("__ALREADY_CLOSED__")) "会话已关闭。" else "会话已关闭。", jobId = rec.id)
    }
}