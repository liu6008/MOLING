package com.autopilot.app.tools

import com.autopilot.app.core.AppRuntimeStatus
import com.autopilot.app.data.ToolResult
import org.json.JSONObject

/** MT 管理器状态查询工具。工具名会由 AppRuntimeStatus 动态附加当前状态。 */
object ManagerTools {

    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "mt.status"
            override val name = "MT 管理器状态"
            override val category = "系统与应用管理"
            override val desc = "查看 MT 管理器是否已安装、进程是否存活、当前是否可用/有授权。只读取状态，不会对 MT 管理器做任何操作。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val st = AppRuntimeStatus.mt(ctx.app)
                return ToolResult.ok(AppRuntimeStatus.describe("MT 管理器", st))
            }
        })
    }
}