package com.autopilot.app.tools

import com.autopilot.app.core.TermuxBridge
import com.autopilot.app.data.ToolResult
import org.json.JSONObject

object TermuxTools {
    fun registerAll() {
        ToolRegistry.register(status())
        ToolRegistry.register(run())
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
            ToolParam("workdir", "工作目录", ParamType.TEXT, "默认 /data/data/com.termux/files/home", required = false),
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
            if (r.ok) return ToolResult.ok(TermuxBridge.format(r))
            return ToolResult.fail(TermuxBridge.format(r))
        }
    }
}
