package com.autopilot.app.tools

import com.autopilot.app.ai.ChatOnlySupport
import com.autopilot.app.ai.PromptManager
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import org.json.JSONObject

object ContextTools {

    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.list_available_tools"
            override val name = "获取可用工具列表"
            override val category = "高级工具"
            override val desc = "查看当前模式下 AI 可用的全部工具清单（含名称、分类、用途）。用户问“你现在有什么工具/你会做什么”时调用；对话模式、工作模式、完全模式分别只列出该模式允许的工具。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val mode = Store.interactionMode()
                val tools = if (mode == com.autopilot.app.data.InteractionMode.CHAT) ChatOnlySupport.allowedTools()
                    else PromptManager.agentTools(com.autopilot.app.ai.ToolPolicy.allowedIds(mode))
                if (tools.isEmpty()) return ToolResult.ok("当前模式没有可用工具。")

                return ToolResult.ok(
                    "当前可用工具（${tools.size} 个，按功能域/具体功能分组）：\n" +
                        com.autopilot.app.ai.ToolTaxonomy.catalog(tools, withDesc = true)
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.compress_history"
            override val name = "压缩历史记忆"
            override val category = "高级工具"
            override val desc = "立即把旧对话历史压缩成摘要以节省字符。压缩完成后旧对话原文被摘要替换（真删除+摘要插回原位置），回执含压缩前后字符数与删除条数；仅在历史很长、或用户要求省流量/省费用时调用。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {

                val now = System.currentTimeMillis()
                val last = com.autopilot.app.data.Store.lastCompressTime()
                if (last > 0 && now - last < 60_000L) {
                    val left = (60_000L - (now - last)) / 1000 + 1
                    return ToolResult.fail("距上次压缩不足 60 秒（还需 ${left} 秒），已跳过。压缩结果已保存在上下文里，不需要连续压缩。")
                }

                val r = com.autopilot.app.ai.AgentLoop.compressNow(ctx.app)
                if (r.startsWith("已压缩")) com.autopilot.app.data.Store.setLastCompressTime(now)
                return if (r.startsWith("已压缩")) ToolResult.ok(r) else ToolResult.fail(r)
            }
        })
    }
}
