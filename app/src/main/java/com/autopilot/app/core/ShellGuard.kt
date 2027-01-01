package com.autopilot.app.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 完全模式 Shell 命令护栏：
 * - 危险命令默认拦截，避免模型误执行删盘、卸载、改系统设置等操作；
 * - 所有 sys.shell / sys.shell_app 调用都会写入本地审计日志；
 * - 保护开关位于「设置 → 权限与自动化」，默认开启。
 */
object ShellGuard {

    private const val PREF = "moling_shell_guard"
    private const val KEY_PROTECT = "protect_enabled"
    private const val AUDIT_FILE = "shell_audit.log"
    private const val AUDIT_MAX_BYTES = 200_000L
    private const val AUDIT_KEEP_BYTES = 100_000L

    private val RULES: List<Pair<String, Regex>> = listOf(
        "递归/强制删除" to Regex("""(^|[;&|]\s*)rm\s+(-[^\s]*[rf][^\s]*\s+)+"""),
        "卸载应用或清除数据" to Regex("""\bpm\s+(uninstall|clear)\b"""),
        "修改系统设置" to Regex("""\bsettings\s+put\b"""),
        "磁盘直写" to Regex("""\bdd\s+if=|\bdd\s+of=/dev/"""),
        "格式化分区" to Regex("""\bmkfs(\.|\s)"""),
        "重启或关机" to Regex("""\b(reboot|shutdown|poweroff)\b"""),
        "切换 root" to Regex("""(^|[;&|]\s*)su(\s|$)"""),
        "下载内容直接交给 Shell 执行" to Regex("""\b(curl|wget)\b[^|;&]*\|\s*(sh|bash|zsh)\b"""),
        "修改系统目录权限" to Regex("""\bchmod\s+(-[^\s]*R[^\s]*\s+)?[0-7]{3,4}\s+/(\s|$)"""),
        "重新挂载系统分区" to Regex("""\bmount\s+.*\bremount\b"""),
        "Fastboot 命令" to Regex("""\bfastboot\b"""),
        "Fork 炸弹" to Regex(""":\(\)\s*\{.*:\|:&"""),
        "写入系统分区" to Regex("""(>|tee)\s*/(system|vendor)/""")
    )

    fun isEnabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getBoolean(KEY_PROTECT, true)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PROTECT, enabled).apply()
    }

    /**
     * 返回 null 表示放行；返回非空字符串表示已拦截并给出原因。
     * 无论放行还是拦截都会记录到审计日志。
     */
    fun check(ctx: Context, toolId: String, rawCmd: String): String? {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return null
        val matched = RULES.firstOrNull { it.second.containsMatchIn(cmd) }
        val enabled = isEnabled(ctx)
        if (matched != null && enabled) {
            audit(ctx, toolId, cmd, false, matched.first)
            return "已拦截危险 Shell 命令（${matched.first}）：${preview(cmd)}\n" +
                "「设置 → 权限与自动化 → Shell 危险命令保护」默认开启。如确实需要执行，" +
                "请由你在系统终端手动运行，或先临时关闭该保护再试。"
        }
        audit(ctx, toolId, cmd, true, if (matched != null) "保护已关闭" else "")
        return null
    }

    fun recent(ctx: Context, maxLines: Int = 200): List<String> {
        val f = File(ctx.applicationContext.filesDir, AUDIT_FILE)
        if (!f.isFile) return emptyList()
        return try {
            val lines = f.readLines(Charsets.UTF_8)
            if (maxLines > 0 && lines.size > maxLines) lines.takeLast(maxLines) else lines
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clear(ctx: Context) {
        try { File(ctx.applicationContext.filesDir, AUDIT_FILE).writeText("") } catch (_: Exception) {}
    }

    @Synchronized
    private fun audit(ctx: Context, toolId: String, cmd: String, allowed: Boolean, note: String) {
        try {
            val f = File(ctx.applicationContext.filesDir, AUDIT_FILE)
            if (f.parentFile?.exists() != true) f.parentFile?.mkdirs()
            if (f.length() > AUDIT_MAX_BYTES) {
                val lines = f.readLines(Charsets.UTF_8)
                var total = 0
                val kept = ArrayList<String>()
                for (i in lines.indices.reversed()) {
                    val line = lines[i]
                    total += line.length + 1
                    kept.add(line)
                    if (total >= AUDIT_KEEP_BYTES) break
                }
                f.writeText(kept.reversed().joinToString("\n") + "\n")
            }
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val flag = if (allowed) "放行" else "拦截"
            val notePart = if (note.isBlank()) "" else "（$note）"
            f.appendText("$ts [$flag] $toolId$notePart $cmd\n", Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun preview(cmd: String): String {
        val oneLine = cmd.replace("\r", "").replace("\n", "\\n")
        return if (oneLine.length > 300) oneLine.take(300) + "…" else oneLine
    }
}
