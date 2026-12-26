package com.autopilot.app.tools

import android.content.Context
import com.autopilot.app.data.DiaryStore
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object DiaryTools {

    private fun store(ctx: Context) = DiaryStore(ctx)

    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "diary.write"
            override val name = "新建日记"
            override val category = "日记本"
            override val desc = "写一篇日记（第一人称），自动记录当前时间，用户与 AI 均不可自定义时间。正文 1~2000 字，超过或为空会被拒绝；最多 100 篇，满了先删一篇。返回新日记的 id。"
            override val params = listOf(
                ToolParam("content", "日记正文", ParamType.TEXTAREA, "要写入的日记内容（第一人称，不超过 2000 字）", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val c = ctx.substitute(p.optStr("content"))
                val r = store(ctx.app).write(c)
                r.fold(
                    onSuccess = { ToolResult.ok("已写入日记（id=$it）。时间已自动记录。") },
                    onFailure = { ToolResult.fail(it.message ?: "写入失败") }
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "diary.list"
            override val name = "获取日记列表"
            override val category = "日记本"
            override val desc = "按时间倒序（最新在前）返回日记列表：每条含 id、正文摘要、书写时间。limit 限制条数（默认全部），offset 跳过前 N 条。"
            override val params = listOf(
                ToolParam("limit", "返回条数上限", ParamType.NUMBER, "可选：默认全部"),
                ToolParam("offset", "跳过条数", ParamType.NUMBER, "可选：默认 0")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val limit = ctx.substitute(p.optStr("limit")).trim().toIntOrNull() ?: 0
                val offset = ctx.substitute(p.optStr("offset")).trim().toIntOrNull() ?: 0
                store(ctx.app).list().fold(
                    onSuccess = { list ->
                        if (list.isEmpty()) ToolResult.ok("日记本还是空的，还没有写过日记。")
                        else {
                            val slice = if (limit > 0) list.drop(offset).take(limit) else list.drop(offset)
                            if (slice.isEmpty()) ToolResult.ok("（该范围内没有更多日记，共 ${list.size} 篇）")
                            else ToolResult.ok("共 ${list.size} 篇，返回 ${slice.size} 篇：\n" + slice.joinToString("\n") {
                                val st = store(ctx.app)
                                "[${it.id}] ${st.formatTime(it.createdAt)} ${it.content.replace("\n", " ").take(40)}${if (it.content.length > 40) "…" else ""}"
                            })
                        }
                    },
                    onFailure = { ToolResult.fail(it.message ?: "读取失败") }
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "diary.read"
            override val name = "读取日记"
            override val category = "日记本"
            override val desc = "按 id 读取某篇日记的完整正文与书写时间。"
            override val params = listOf(
                ToolParam("id", "日记 id", ParamType.TEXT, "日记的唯一标识（diary.list 返回的 id）", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val id = ctx.substitute(p.optStr("id")).trim()
                if (id.isEmpty()) return@withContext ToolResult.fail("参数 id 缺失")
                store(ctx.app).read(id).fold(
                    onSuccess = { e ->
                        val st = store(ctx.app)
                        val edited = if (e.updatedAt != e.createdAt) "\n（最后修改于 ${st.formatFull(e.updatedAt)}）" else ""
                        ToolResult.ok("书写于 ${st.formatFull(e.createdAt)}$edited\n${e.content}")
                    },
                    onFailure = { ToolResult.fail(it.message ?: "读取失败") }
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "diary.update"
            override val name = "编辑日记"
            override val category = "日记本"
            override val desc = "编辑某篇日记的正文：created_at 不变（书写时间保持原样），updated_at 更新为当前时间。正文为空或超 2000 字被拒绝；id 不存在返回错误。"
            override val params = listOf(
                ToolParam("id", "日记 id", ParamType.TEXT, "要编辑的日记 id", true),
                ToolParam("content", "新正文", ParamType.TEXTAREA, "编辑后的日记内容（1~2000 字）", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val id = ctx.substitute(p.optStr("id")).trim()
                val c = ctx.substitute(p.optStr("content"))
                if (id.isEmpty()) return@withContext ToolResult.fail("参数 id 缺失")
                store(ctx.app).update(id, c).fold(
                    onSuccess = { ToolResult.ok("已更新日记（id=$id），书写时间不变。") },
                    onFailure = { ToolResult.fail(it.message ?: "更新失败") }
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "diary.delete"
            override val name = "删除日记"
            override val category = "日记本"
            override val desc = "按 id 删除某篇日记。id 不存在返回「日记不存在」。"
            override val params = listOf(
                ToolParam("id", "日记 id", ParamType.TEXT, "要删除的日记 id", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val id = ctx.substitute(p.optStr("id")).trim()
                if (id.isEmpty()) return@withContext ToolResult.fail("参数 id 缺失")
                store(ctx.app).delete(id).fold(
                    onSuccess = { ok -> if (ok) ToolResult.ok("已删除日记（id=$id）。") else ToolResult.fail("日记不存在") },
                    onFailure = { ToolResult.fail(it.message ?: "删除失败") }
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "diary.clear"
            override val name = "清空日记"
            override val category = "日记本"
            override val desc = "清空全部日记。危险操作：只在用户明确要求全部删除时调用。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                store(ctx.app).clear().fold(
                    onSuccess = { ToolResult.ok("已清空全部日记。") },
                    onFailure = { ToolResult.fail(it.message ?: "清空失败") }
                )
            }
        })
    }
}
