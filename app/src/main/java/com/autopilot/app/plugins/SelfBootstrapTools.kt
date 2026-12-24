package com.autopilot.app.plugins

import com.autopilot.app.core.AppLogger
import com.autopilot.app.data.ToolResult
import com.autopilot.app.tools.ParamType
import com.autopilot.app.tools.Tool
import com.autopilot.app.tools.ToolContext
import com.autopilot.app.tools.ToolParam
import com.autopilot.app.tools.ToolRegistry
import com.autopilot.app.tools.optStr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object SelfBootstrapTools {
    @Volatile private var registered = false

    fun registerOnce() {
        if (registered) return
        registered = true
        ToolRegistry.register(object : Tool {
            override val id = "sys.write_plugin"
            override val name = "自创工具·写插件"
            override val category = "高级工具"
            override val desc =
                "当现有工具确实无法完成任务时，把你自己写的 JS 插件【完整源码】写入并提交用户审核。" +
                "源码必须含 ==MOPlugin== 头，写法严格照系统提示词《插件自创（仅首轮展示）》的最小示范；" +
                "禁止使用任何 Java 原生类，系统能力只能用 api.callTool('内置工具编码名', {参数})。" +
                "本工具只落盘不生效（新插件或覆盖修改已启用插件均需审核），成功后必须紧接着调用 sys.reload_plugins；用户允许后下一轮才能调用新工具。"
            override val params = listOf(
                ToolParam("code", "插件完整源码", ParamType.TEXTAREA,
                    "// ==MOPlugin==\\n// @id xxx.yyy\\n// @name 名称\\n// @version 1.0\\n// @grant host.callTool\\n// ==/MOPlugin==\\n(function(api){ api.registerTool({...}); })(__MO__);",
                    true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val code = ctx.substitute(p.optStr("code"))
                if (code.isBlank()) return ToolResult.fail("缺少 code（插件完整源码）")
                return try {
                    val err = withContext(Dispatchers.IO) { PluginManager.writeBootstrapPlugin(ctx.app, code) }
                    if (err != null) ToolResult.fail(err)
                    else ToolResult.ok(
                        "插件已写入应用私有目录并进入待审核状态。请立即调用 sys.reload_plugins：" +
                        "系统会向用户弹出确认框，用户点“允许”后新工具才会注册；注册成功后你在下一轮直接调用该工具即可。"
                    )
                } catch (e: Exception) {
                    AppLogger.log("Plugin", "sys.write_plugin 异常: ${e.message}")
                    ToolResult.fail("写入插件异常：${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.reload_plugins"
            override val name = "自创工具·生效重载"
            override val category = "高级工具"
            override val desc =
                "在 sys.write_plugin 成功后调用：向用户弹出确认框审核你刚写的插件（新插件或覆盖修改已启用插件都需确认），" +
                "允许后新工具立即注册并可用，随后会告诉你新工具的编码名；你在下一轮直接调用即可。无参数。用户拒绝时不得再尝试启用。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val summary = withContext(Dispatchers.IO) { PluginManager.reloadForBootstrap(ctx.app) }
                    ToolResult.ok(summary)
                } catch (e: Exception) {
                    AppLogger.log("Plugin", "sys.reload_plugins 异常: ${e.message}")
                    ToolResult.fail("重载插件异常：${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.list_plugins"
            override val name = "自创工具·查看插件列表"
            override val category = "高级工具"
            override val desc =
                "列出当前所有已存在的插件（含其他对话创建的、用户导入的）：每条给出 @id、名称、启用状态和工具数。" +
                "要修改或删除某个插件前，先用本工具查到它的准确 @id（sys.delete_plugin / 覆盖写入 sys.write_plugin 都用这个 @id）。无参数。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val lines = withContext(Dispatchers.IO) {
                        val files = PluginStore.listFiles(ctx.app)
                        if (files.isEmpty()) return@withContext "（插件目录为空，没有任何插件）"
                        val sb = StringBuilder("当前共 ${files.size} 个插件：\n")
                        for (f in files) {
                            val mf = PluginStore.loadManifest(ctx.app, f)
                            val id = mf?.id ?: f.name.removeSuffix(".mo.js")
                            val name = mf?.name ?: "(清单损坏)"
                            val enabled = PluginStore.isEnabled(ctx.app, id)
                            val tools = ToolRegistry.pluginToolIds(id).size
                            sb.append("- @id=$id ｜ $name ｜ ${if (enabled) "已启用" else "未启用"} ｜ $tools 个工具\n")
                        }
                        sb.toString()
                    }
                    ToolResult.ok(lines)
                } catch (e: Exception) {
                    AppLogger.log("Plugin", "sys.list_plugins 异常: ${e.message}")
                    ToolResult.fail("查看插件列表异常：${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.delete_plugin"
            override val name = "自创工具·删除插件"
            override val category = "高级工具"
            override val desc =
                "删除任意一个插件（含其他对话创建的、用户导入的），参数 plugin_id 为插件清单中的 @id（先用 sys.list_plugins 查到准确 @id）。" +
                "删除后该插件的全部工具立即卸载、文件与数据目录一起清除、无法再调用；想恢复只能重新用 sys.write_plugin 写入。删除是不可逆操作，请确认用户已同意。"
            override val params = listOf(
                ToolParam("plugin_id", "要删除的插件 @id", ParamType.TEXT, "先用 sys.list_plugins 查看，例如 mytools.helper", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val pid = p.optString("plugin_id", "").trim()
                if (pid.isBlank()) return ToolResult.fail("缺少 plugin_id（插件 @id）")
                if (!pid.matches(Regex("[a-z][a-z0-9_.]*")))
                    return ToolResult.fail("plugin_id 格式非法：$pid（仅允许小写字母/数字/点/下划线）")
                return try {
                    withContext(Dispatchers.IO) {
                        val f = PluginStore.fileFor(ctx.app, pid)
                        if (!f.exists()) {
                            "插件 $pid 不存在，无需删除"
                        } else {
                            ToolRegistry.unregisterPluginTools(pid)
                            PluginStore.delete(ctx.app, pid)
                            AppLogger.log("Plugin", "AI 删除插件 $pid")
                            "插件 $pid 已删除：其工具已卸载、文件与数据目录已清除。"
                        }
                    }.let { ToolResult.ok(it) }
                } catch (e: Exception) {
                    AppLogger.log("Plugin", "sys.delete_plugin 异常: ${e.message}")
                    ToolResult.fail("删除插件异常：${e.message}")
                }
            }
        })
    }
}
