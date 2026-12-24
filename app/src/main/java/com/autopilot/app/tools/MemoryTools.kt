package com.autopilot.app.tools

import android.content.Context
import com.autopilot.app.data.MemoryStore
import com.autopilot.app.data.ToolResult
import org.json.JSONObject

object MemoryTools {

    fun registerAll() {

        ToolRegistry.register(object : Tool {
            override val id = "memory.read"
            override val name = "读取记忆"
            override val category = "长期记忆"
            override val desc = "读取应用记忆库中指定文件的全部内容（仅 8 个固定文件：01_用户性格 / 02_重要事件 / 03_偏好与底线 / 04_项目架构 / 05_人际关系 / 06_工作与学习 / 07_生活与健康 / 08_兴趣与创作）。需要了解用户性格、重要决定、偏好底线、项目架构、人际关系、工作学习、生活健康或兴趣创作时调用"
            override val params = listOf(
                ToolParam("name", "记忆文件名", ParamType.SELECT, "如：01_用户性格", true, options = MemoryStore.FILE_NAMES.map { "$it.md" })
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val name = ctx.substitute(p.optStr("name")).trim()
                val content = MemoryStore.read(ctx.app, name)
                    ?: return ToolResult.fail("文件名不合法，仅允许：${MemoryStore.FILE_NAMES.joinToString(" / ")}")
                val lines = content.trim().lines().filter { it.isNotBlank() }
                if (lines.isEmpty()) return ToolResult.ok("「$name」目前为空，还没有记忆")
                return ToolResult.ok("「$name」共 ${lines.size} 条记忆：\n$content")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "memory.delete"
            override val name = "删除记忆"
            override val category = "长期记忆"
            override val desc = "删除记忆库中的旧记忆。每个文件最多 30 条，满了时先用 memory.read 查看现有条目，判断哪条最不重要，用 record_id（数字序号或原记忆内容）删除后再 memory.save 写入新记忆；record_id 留空则清空整个文件"
            override val params = listOf(
                ToolParam("name", "记忆文件名", ParamType.SELECT, "如：01_用户性格", true, options = MemoryStore.FILE_NAMES.map { "$it.md" }),
                ToolParam("record_id", "要删除的记忆（序号或内容，留空=清空文件）", ParamType.TEXT, "如：3 或 用户喜欢科幻风", false)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val name = ctx.substitute(p.optStr("name")).trim()
                val recordId = ctx.substitute(p.optStr("record_id"))
                val (ok, msg) = MemoryStore.delete(ctx.app, name, recordId)
                return if (ok) ToolResult.ok(msg) else ToolResult.fail(msg)
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "memory.save"
            override val name = "写入记忆"
            override val category = "长期记忆"
            override val desc = "把值得长期记住的信息（用户性格、重要决定、偏好底线、项目架构、人际关系、工作学习、生活健康、兴趣创作）写入记忆库。每个文件最多 30 条；超限时先用 remove 参数删除最不重要的一条再写入"
            override val params = listOf(
                ToolParam("name", "记忆文件名", ParamType.SELECT, "如：01_用户性格", true, options = MemoryStore.FILE_NAMES.map { "$it.md" }),
                ToolParam("content", "要记住的内容", ParamType.TEXTAREA, "一句话描述值得长期记住的信息", true),
                ToolParam("remove", "要删除的旧记忆（超限时必填）", ParamType.TEXT, "从工具返回的条目中挑选一条最不重要的原样填入", false)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val name = ctx.substitute(p.optStr("name")).trim()
                val content = ctx.substitute(p.optStr("content"))
                val remove = ctx.substitute(p.optStr("remove"))
                val (ok, msg) = MemoryStore.add(ctx.app, name, content, remove)
                return if (ok) ToolResult.ok(msg) else ToolResult.fail(msg)
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "memory.temp"
            override val name = "临时记忆"
            override val category = "长期记忆"
            override val desc = "临时记忆（备忘录）：save 保存一条备忘（7 天后自动删除）；list 查看全部未过期备忘（含时间）；delete 删除（传序号删单条，不传则清空全部）。用于记下临时事项、待办、用户随口提的要求等"
            override val params = listOf(
                ToolParam("action", "操作", ParamType.SELECT, "save=保存 / list=查看 / delete=删除", true, options = listOf("save", "list", "delete")),
                ToolParam("content", "备忘内容", ParamType.TEXT, "action=save 时必填；其余留空", false),
                ToolParam("index", "序号", ParamType.TEXT, "action=delete 时传要删除的序号（不传=清空全部）", false)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val action = ctx.substitute(p.optStr("action")).trim().lowercase()
                return when (action) {
                    "save" -> {
                        val content = ctx.substitute(p.optStr("content"))
                        if (content.isBlank()) ToolResult.fail("save 需要 content 参数（要记下的内容）")
                        else ToolResult.ok(MemoryStore.tempAdd(ctx.app, content))
                    }
                    "delete" -> ToolResult.ok(MemoryStore.tempDelete(ctx.app, ctx.substitute(p.optStr("index"))))
                    else -> ToolResult.ok(MemoryStore.tempList(ctx.app))
                }
            }
        })
    }
}
