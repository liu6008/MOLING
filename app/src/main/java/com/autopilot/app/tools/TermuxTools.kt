package com.autopilot.app.tools

import com.autopilot.app.core.TermuxBridge
import com.autopilot.app.data.ToolResult
import org.json.JSONObject

object TermuxTools {
    fun registerAll() {
        ToolRegistry.register(status())
        ToolRegistry.register(run())
        ToolRegistry.register(jobList())
        ToolRegistry.register(jobOutput())
        ToolRegistry.register(jobKill())
    }

    private fun status() = object : Tool {
        override val id = "termux.status"
        override val name = "Termux 状态"
        override val category = "Termux"
        override val desc = "检查 Termux 是否安装、RUN_COMMAND 权限是否授予，并返回使用前置条件。"
        override val params = emptyList<ToolParam>()

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            val st = com.autopilot.app.core.AppRuntimeStatus.termux(ctx.app)
            val text = com.autopilot.app.core.AppRuntimeStatus.describe("Termux", st) +
                    "\n" + TermuxBridge.statusText(ctx.app).removePrefix("Termux：")
            return ToolResult.ok(text + "\n前置条件：Termux 侧 ~/.termux/termux.properties 需要 allow-external-apps=true，并执行 termux-reload-settings。")
        }
    }

    private fun run() = object : Tool {
        override val id = "termux.run"
        override val name = "Termux 执行命令"
        override val category = "Termux"
        override val desc = "在 Termux 的 bash 中执行命令，返回 stdout/stderr/exitCode。适用于 pkg/apt、python、git、ssh、ffmpeg 等 Termux 内工具。需要 Termux 已安装、allow-external-apps=true 且已授予 RUN_COMMAND 权限。"
        override val params = listOf(
            ToolParam("command", "命令", ParamType.TEXTAREA, "例如：pkg list-installed | head", required = true),
            ToolParam("workdir", "工作目录", ParamType.TEXT, "留空=fs.workdir 或 Termux home", required = false),
            ToolParam("timeout", "超时秒数", ParamType.NUMBER, "5~600，默认 30", required = false),
            ToolParam("background", "只提交不等待", ParamType.BOOLEAN, "true=后台启动常驻命令，不等待输出", required = false)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            val command = p.optStr("command").trim()
            if (command.isBlank()) return ToolResult.fail("E_BAD_PARAM: command 不能为空")
            val workdir = p.optStr("workdir").trim()
            val timeout = p.optInt("timeout", 30).coerceIn(5, 600)
            val background = p.optBoolean("background", false)
            val r = TermuxBridge.run(ctx.app, command, workdir, timeout, background)
            if (r.ok) {
                return ToolResult.ok(
                    TermuxBridge.format(r),
                    if (r.jobId.isNotBlank()) mapOf("job_id" to r.jobId) else emptyMap()
                )
            }
            return ToolResult.fail(TermuxBridge.format(r))
        }
    }

    private fun jobList() = object : Tool {
        override val id = "termux.job_list"
        override val name = "获取后台任务列表"
        override val category = "Termux"
        override val desc = "列出通过 termux.run(background=true) 提交的后台任务，并实时查询 Termux 中的运行状态、退出码和启动时间。"
        override val params = emptyList<ToolParam>()

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            val jobs = TermuxBridge.listJobs(ctx.app)
            if (jobs.isEmpty()) return ToolResult.ok("暂无后台任务")
            val recent = jobs.takeLast(30)
            val qr = TermuxBridge.queryJobs(ctx.app, recent.map { it.id }, withOutput = false)
            if (!qr.ok) return ToolResult.fail(TermuxBridge.format(qr))
            val arr = try { org.json.JSONArray(qr.stdout) } catch (_: Exception) { org.json.JSONArray() }
            val map = HashMap<String, JSONObject>()
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { map[it.optString("id")] = it }
            val sb = StringBuilder("后台任务（${recent.size} 个，最多保留最近 30 个）：\n")
            for (j in recent.reversed()) {
                val st = map[j.id] ?: JSONObject()
                val state = st.optString("state", "UNKNOWN")
                val exit = if (st.has("exitCode") && !st.isNull("exitCode")) st.opt("exitCode")?.toString() ?: "?" else "?"
                val stateText = when (state) {
                    "RUNNING" -> "运行中"
                    "DONE" -> "已完成（exitCode=$exit）"
                    else -> "状态未知（Termux 可能被杀或任务记录已丢失）"
                }
                sb.append(j.id).append(" | ").append(stateText).append(" | ")
                    .append(j.workdir).append(" | ").append(j.command.replace("\n", " ").take(120)).append('\n')
            }
            return ToolResult.ok(sb.toString().trim(), mapOf("count" to recent.size.toString()))
        }
    }

    private fun jobOutput() = object : Tool {
        override val id = "termux.job_output"
        override val name = "读取后台任务输出"
        override val category = "Termux"
        override val desc = "按 job_id 读取后台任务的运行状态、stdout、stderr 和退出码（输出只保留末尾 12000 字符）。"
        override val params = listOf(
            ToolParam("id", "任务 ID", ParamType.TEXT, "来自 termux.run 的 job_id 或 termux.job_list", required = true)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            val id = p.optStr("id").trim()
            if (id.isBlank()) return ToolResult.fail("id 不能为空")
            if (TermuxBridge.listJobs(ctx.app).none { it.id == id }) {
                return ToolResult.fail("未找到后台任务 id=$id，请先用 termux.job_list 查看")
            }
            val qr = TermuxBridge.queryJobs(ctx.app, listOf(id), withOutput = true)
            if (!qr.ok) return ToolResult.fail(TermuxBridge.format(qr))
            val arr = try { org.json.JSONArray(qr.stdout) } catch (_: Exception) { org.json.JSONArray() }
            val st = arr.optJSONObject(0) ?: return ToolResult.fail("读取任务状态失败")
            val state = st.optString("state", "UNKNOWN")
            val exit = if (st.has("exitCode") && !st.isNull("exitCode")) st.opt("exitCode")?.toString() ?: "?" else "?"
            val stdout = st.optString("stdout")
            val stderr = st.optString("stderr")
            val sb = StringBuilder()
            sb.append("job_id=").append(id).append('\n')
            sb.append("state=").append(state).append('\n')
            sb.append("exitCode=").append(exit).append('\n')
            sb.append("--- stdout ---\n").append(if (stdout.isBlank()) "（空）" else stdout).append('\n')
            sb.append("--- stderr ---\n").append(if (stderr.isBlank()) "（空）" else stderr)
            return ToolResult.ok(sb.toString(), mapOf("job_id" to id, "state" to state))
        }
    }

    private fun jobKill() = object : Tool {
        override val id = "termux.job_kill"
        override val name = "停止后台任务"
        override val category = "Termux"
        override val desc = "按 job_id 终止 MOLING 创建的后台任务进程（先 TERM 子进程与主进程，再 KILL），并记录退出码 143。"
        override val params = listOf(
            ToolParam("id", "任务 ID", ParamType.TEXT, "来自 termux.run 的 job_id 或 termux.job_list", required = true)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            val id = p.optStr("id").trim()
            if (id.isBlank()) return ToolResult.fail("id 不能为空")
            if (TermuxBridge.listJobs(ctx.app).none { it.id == id }) {
                return ToolResult.fail("未找到后台任务 id=$id，请先用 termux.job_list 查看")
            }
            val r = TermuxBridge.killJob(ctx.app, id)
            if (!r.ok) return ToolResult.fail(TermuxBridge.format(r))
            val text = r.stdout.trim()
            val msg = when {
                text.startsWith("ALREADY_DONE") -> "任务已结束，无需停止。\n${TermuxBridge.format(r)}"
                text.startsWith("KILLED") -> "已停止后台任务 $id（exitCode=143）"
                text.startsWith("NO_PID") -> "任务没有记录到进程号，已标记为结束"
                else -> TermuxBridge.format(r)
            }
            return ToolResult.ok(msg, mapOf("job_id" to id, "state" to "DONE"))
        }
    }
}
