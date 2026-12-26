package com.autopilot.app.tools

import com.autopilot.app.core.AppLogger
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import org.json.JSONObject

object EngineTools {
    @Volatile private var registered = false

    fun registerOnce() {
        if (registered) return
        registered = true
        ToolRegistry.register(object : Tool {
            override val id = "sys.js_engine"
            override val name = "设置 JavaScript 引擎"
            override val category = "高级工具"
            override val desc =
                "切换 JS 脚本的执行引擎（仅当用户在「实验室 → JS 引擎设置」里开启了「让 AI 自己选择引擎」时才可调用）。" +
                "engine 取值：rhino（标准，稳定默认，可中断死循环）/ quickjs（现代，轻量快速，但死循环无法软中断）。" +
                "切换后无需重启，下次执行 JS 脚本自动生效。"
            override val params = listOf(
                ToolParam("engine", "目标引擎", ParamType.TEXT, "rhino 或 quickjs", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val engine = p.optString("engine", "").trim().lowercase()
                if (engine != "rhino" && engine != "quickjs")
                    return ToolResult.fail("engine 参数只能为 rhino 或 quickjs，收到：$engine")
                if (!Store.jsEngineAuto()) {

                    return ToolResult.fail("当前引擎由用户手动控制（未开启「让 AI 自己选择引擎」）。请告诉用户：如需 AI 自主切换引擎，请在「实验室 → JS 引擎设置」打开「让 AI 自己选择引擎」。")
                }
                return try {
                    Store.setJsEngineChoice(engine)
                    val name = if (engine == "quickjs") "QuickJS（现代）" else "Rhino（标准）"
                    AppLogger.log("Agent", "AI 自选引擎 → $engine")
                    ToolResult.ok("JS 执行引擎已切换为 $name。下次执行 JS 脚本时自动生效，无需重启。")
                } catch (e: Exception) {
                    AppLogger.log("Agent", "sys.js_engine 异常: ${e.message}")
                    ToolResult.fail("切换引擎异常：${e.message}")
                }
            }
        })
    }
}
