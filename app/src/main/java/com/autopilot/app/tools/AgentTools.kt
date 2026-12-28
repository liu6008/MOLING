package com.autopilot.app.tools

import android.content.Context
import com.autopilot.app.agent.AgentRuntime
import com.autopilot.app.agent.AgentWorkspace
import com.autopilot.app.agent.AgentSearch
import com.autopilot.app.data.AgentDb
import com.autopilot.app.data.AgentRecord
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.AgentStatus
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AgentTools {

    fun registerAll() {
        ToolRegistry.register(create())
        ToolRegistry.register(createSession())
        ToolRegistry.register(send())
        ToolRegistry.register(ask())
        ToolRegistry.register(wake())
        ToolRegistry.register(stop())
        ToolRegistry.register(pause())
        ToolRegistry.register(resume())
        ToolRegistry.register(status())
        ToolRegistry.register(list())
        ToolRegistry.register(rename())
        ToolRegistry.register(delete())
        ToolRegistry.register(setModel())
        ToolRegistry.register(setTools())
        ToolRegistry.register(setWakePolicy())
        ToolRegistry.register(report())
        ToolRegistry.register(message())
        ToolRegistry.register(search())
        ToolRegistry.register(searchChats())
        ToolRegistry.register(lineage())
    }

    private fun tool(
        toolId: String, toolName: String, toolDesc: String, toolParams: List<ToolParam>,
        block: suspend (ToolContext, JSONObject) -> ToolResult
    ) = object : Tool {
        override val id = toolId
        override val name = toolName
        override val category = "智能体"
        override val desc = toolDesc
        override val params = toolParams
        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
            AgentRuntime.init(ctx.app)
            block(ctx, p)
        } catch (e: AgentRuntime.AgentError) {
            ToolResult.fail("${e.code}: ${e.detail}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult.fail("E_INTERNAL: ${e.message}")
        }
    }

    private fun resolve(ctx: ToolContext, target: String): AgentRecord? {
        val t = target.trim()
        if (t.isBlank()) return null
        return AgentRepo.findById(ctx.app, t)
            ?: AgentRepo.findByName(ctx.app, t)
            ?: AgentRepo.findBySession(ctx.app, t)
    }

    private fun agentJson(ctx: ToolContext, a: AgentRecord): JSONObject =
        AgentRuntime.statusJson(ctx.app, a)

    private fun purgeAgent(ctx: Context, a: AgentRecord, deleteFiles: Boolean): String {
        val sid = a.sessionId
        val db = AgentDb.db(ctx)
        try { db.delete("agent_links", "from_session=? OR to_session=?", arrayOf(sid, sid)) } catch (_: Exception) {}
        try { db.delete("messages", "session_id=?", arrayOf(sid)) } catch (_: Exception) {}
        try { db.delete("turns", "agent_id=?", arrayOf(a.id)) } catch (_: Exception) {}
        try { db.delete("call_chains", "session_id=?", arrayOf(sid)) } catch (_: Exception) {}
        try { db.delete("agent_rename_log", "agent_id=?", arrayOf(a.id)) } catch (_: Exception) {}
        try { db.delete("group_members", "agent_id=?", arrayOf(a.id)) } catch (_: Exception) {}
        try { db.delete("sessions", "id=?", arrayOf(sid)) } catch (_: Exception) {}
        try { db.delete("search_fts", "session_id=?", arrayOf(sid)) } catch (_: Exception) {}
        try { db.delete("search_meta", "session_id=?", arrayOf(sid)) } catch (_: Exception) {}
        try { AgentRepo.deleteAgent(ctx, a.id) } catch (_: Exception) {}
        try { ChatStore.delete(ctx, sid) } catch (_: Exception) {}

        val dir = AgentWorkspace.agentDir(ctx, a.agentNo)
        if (!dir.exists()) return "none"
        if (deleteFiles) {
            return try {
                if (dir.deleteRecursively()) "deleted" else "delete_failed:${dir.absolutePath}"
            } catch (_: Exception) { "delete_failed:${dir.absolutePath}" }
        }
        return try {
            val archiveRoot = File(AgentWorkspace.root(ctx), "_deleted").apply { mkdirs() }
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            var dest = File(archiveRoot, String.format(Locale.US, "%04d_%s", a.agentNo, ts))
            var i = 2
            while (dest.exists()) {
                dest = File(archiveRoot, String.format(Locale.US, "%04d_%s_%d", a.agentNo, ts, i))
                i++
            }
            if (dir.renameTo(dest)) "archived:${dest.absolutePath}" else "kept:${dir.absolutePath}"
        } catch (_: Exception) { "kept:${dir.absolutePath}" }
    }

    private fun create() = tool(
        "agent.create", "创建智能体",
        "创建一个独立智能体（最多两层）。必须指定 max_rounds（1-50，创建后不可修改）。子代理不能调用本工具。",
        listOf(
            ToolParam("name", "名称", required = false, placeholder = "不填自动编号"),
            ToolParam("task", "任务", ParamType.TEXTAREA, required = true, placeholder = "要它做什么，越具体越好"),
            ToolParam("model", "模型 id", required = false, placeholder = "不填继承父级/默认模型"),
            ToolParam("max_rounds", "最大回合", ParamType.NUMBER, required = true, placeholder = "例如 10"),
            ToolParam("tools", "工具白名单", ParamType.TEXTAREA, required = false, placeholder = "逗号分隔，留空=除 agent.* 外全部"),
            ToolParam("run_now", "立即运行", ParamType.BOOLEAN, required = false, placeholder = "true")
        )
    ) { ctx, p ->
        if (ctx.agentId != null && ctx.depth >= 1)
            return@tool ToolResult.fail("E_NO_NESTED_SPAWN: 子代理不能再创建子代理（系统最多两层）")
        val parent = ctx.agentId?.let { AgentRepo.findById(ctx.app, it) }
        val tools = p.optString("tools").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
        val a = AgentRuntime.createAgent(
            ctx.app, p.optString("name").ifBlank { null }, p.optString("model").ifBlank { null },
            p.optString("task"), p.optInt("max_rounds", -1).takeIf { it > 0 },
            tools.takeIf { it.isNotEmpty() }, parent,
            runNow = p.optBoolean("run_now", true),
            ownerSessionId = ctx.sessionId ?: ChatStore.activeId(ctx.app)
        )
        ToolResult.ok("已创建并启动：\n${agentJson(ctx, a).toString(2)}\n会话 ID：${a.sessionId}\n文件目录：${a.agentNo.toString().padStart(4, '0')}")
    }

    private fun createSession() = tool(
        "agent.create_session", "创建会话",
        "创建一条独立会话（可继承当前上下文）。as_agent=true 时同时创建可运行的智能体（需 max_rounds）。",
        listOf(
            ToolParam("title", "标题", required = true),
            ToolParam("model", "模型 id", required = false),
            ToolParam("inherit_current", "继承当前上下文", ParamType.BOOLEAN, required = false, placeholder = "true"),
            ToolParam("initial_message", "首条消息", ParamType.TEXTAREA, required = false),
            ToolParam("as_agent", "创建为智能体", ParamType.BOOLEAN, required = false, placeholder = "false"),
            ToolParam("max_rounds", "最大回合（as_agent 时必填）", ParamType.NUMBER, required = false),
            ToolParam("tools", "工具白名单", ParamType.TEXTAREA, required = false)
        )
    ) { ctx, p ->
        val asAgent = p.optBoolean("as_agent", false)
        val inherit = if (p.optBoolean("inherit_current", false))
            (ctx.sessionId ?: ChatStore.activeId(ctx.app)) else null
        val tools = p.optString("tools").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
        val (sid, agent) = AgentRuntime.createSession(
            ctx.app, p.optString("title"), p.optString("model").ifBlank { null }, inherit,
            p.optString("initial_message").ifBlank { null }, asAgent,
            p.optInt("max_rounds", -1).takeIf { it > 0 }, tools.takeIf { it.isNotEmpty() },
            ownerSessionId = ctx.sessionId ?: ChatStore.activeId(ctx.app)
        )
        ToolResult.ok(JSONObject().apply {
            put("session_id", sid)
            if (agent != null) put("agent", agentJson(ctx, agent))
        }.toString(2))
    }

    private fun send() = tool(
        "agent.send", "向智能体发送消息",
        "向指定智能体发送消息。wake=true 时若它没在运行则启动它执行。",
        listOf(
            ToolParam("target", "目标（id/名称/会话ID）", required = true),
            ToolParam("message", "消息", ParamType.TEXTAREA, required = true),
            ToolParam("wake", "顺便唤醒", ParamType.BOOLEAN, required = false, placeholder = "true")
        )
    ) { ctx, p ->
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 ${p.optString("target")}")
        val updated = AgentRuntime.send(ctx.app, a.id, p.optString("message"),
            p.optBoolean("wake", true), callerIsAgent = ctx.agentId != null)
        ToolResult.ok(agentJson(ctx, updated).toString(2))
    }

    private fun ask() = tool(
        "agent.ask", "向智能体提问",
        "向智能体发一条消息并同步等待它本轮回复（默认 120 秒，最长 300 秒）。与 agent.send 的区别：send 只投递不等待，ask 会阻塞到拿到结果或超时。仅主控/用户可用。",
        listOf(
            ToolParam("target", "目标（id/名称/会话ID）", required = true),
            ToolParam("question", "问题", ParamType.TEXTAREA, required = true),
            ToolParam("timeout_sec", "超时秒数", ParamType.NUMBER, required = false, placeholder = "120")
        )
    ) { ctx, p ->
        if (ctx.agentId != null)
            return@tool ToolResult.fail("E_PRIVILEGE_ESCALATION: 子代理不能同步阻塞其他智能体（会拖垮调用链）")
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 ${p.optString("target")}")
        val q = p.optString("question")
        if (q.isBlank()) return@tool ToolResult.fail("E_EMPTY_QUESTION: 问题不能为空")
        val sid = a.sessionId
        val beforeId = AgentRepo.maxMessageId(ctx.app, sid)
        AgentRuntime.send(ctx.app, a.id, q, wake = true)
        val timeoutMs = p.optInt("timeout_sec", 120).coerceIn(10, 300) * 1000L
        val deadline = System.currentTimeMillis() + timeoutMs
        var reply: String? = null
        var lastStatus = "RUNNING"
        while (System.currentTimeMillis() < deadline) {
            delay(500)
            lastStatus = AgentRepo.findById(ctx.app, a.id)?.status ?: "UNKNOWN"
            val got = AgentRepo.assistantAfter(ctx.app, sid, beforeId)
            if (got != null) reply = got.second
            if (reply != null && (lastStatus == AgentStatus.DONE || lastStatus == AgentStatus.PAUSED ||
                    lastStatus == AgentStatus.STOPPED || lastStatus == AgentStatus.FAILED)) break
            if (reply == null && (lastStatus == AgentStatus.FAILED || lastStatus == AgentStatus.STOPPED)) break
        }
        val r = reply
        if (r.isNullOrBlank()) {
            return@tool ToolResult.fail(
                "E_ASK_TIMEOUT: ${timeoutMs / 1000} 秒内没有拿到回复（状态=$lastStatus）。" +
                    "可稍后用 agent.status 查看，或改用 agent.send 异步投递")
        }
        ToolResult.ok(JSONObject().apply {
            put("agent", a.name); put("agent_id", a.id); put("status", lastStatus)
            put("reply", r.take(20000))
            put("truncated", r.length > 20000)
        }.toString(2))
    }

    private fun wake() = tool(
        "agent.wake", "唤醒智能体",
        "跨会话唤醒另一个智能体执行任务。自动做环路/深度/权限校验。",
        listOf(
            ToolParam("target", "目标（id/名称/会话ID）", required = true),
            ToolParam("message", "要它做的事", ParamType.TEXTAREA, required = false)
        )
    ) { ctx, p ->
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 ${p.optString("target")}")
        val from = ctx.sessionId ?: ChatStore.activeId(ctx.app)
        val chain = AgentRuntime.buildChain(ctx.app, from)
        val updated = AgentRuntime.wake(ctx.app, a.id, p.optString("message"), chain, ctx.agentId != null)
        ToolResult.ok(agentJson(ctx, updated).toString(2))
    }

    private fun stop() = tool(
        "agent.stop", "停止智能体",
        "立即停止（协作式取消，1 秒内生效），状态置 STOPPED。",
        listOf(ToolParam("target", "目标", required = true))
    ) { ctx, p ->
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 ${p.optString("target")}")
        if (ctx.depth >= 1 && a.parentId != ctx.agentId)
            return@tool ToolResult.fail("E_WAKE_DENIED: 子代理只能停止自己的直接子级")
        AgentRuntime.stop(ctx.app, a.id)
        ToolResult.ok("已停止 ${a.name}（状态已落库）")
    }

    private fun pause() = tool(
        "agent.pause", "暂停智能体",
        "暂停在当前回合结束后，不丢上下文；resume 后继续。",
        listOf(ToolParam("target", "目标", required = true))
    ) { ctx, p ->
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        val r = AgentRuntime.pause(ctx.app, a.id)
        ToolResult.ok(r?.let { agentJson(ctx, it).toString(2) } ?: "已暂停")
    }

    private fun resume() = tool(
        "agent.resume", "恢复智能体",
        "恢复被暂停/停止的智能体，沿用原会话与剩余回合。",
        listOf(ToolParam("target", "目标", required = true))
    ) { ctx, p ->
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        ToolResult.ok(AgentRuntime.resume(ctx.app, a.id)?.let { agentJson(ctx, it).toString(2) } ?: "已恢复")
    }

    private fun status() = tool(
        "agent.status", "智能体状态",
        "查询一个或全部智能体的真实运行状态（含回合、排队数）。",
        listOf(ToolParam("target", "目标（留空=全部）", required = false))
    ) { ctx, p ->
        val t = p.optString("target")
        if (t.isBlank()) {
            ToolResult.ok(AgentRuntime.listJson(ctx.app).toString(2))
        } else {
            val a = resolve(ctx, t) ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 $t")
            ToolResult.ok(agentJson(ctx, a).toString(2))
        }
    }

    private fun list() = tool(
        "agent.list", "列出智能体",
        "列出全部智能体（only_active=true 只看运行中/暂停的）。",
        listOf(ToolParam("only_active", "只看活跃", ParamType.BOOLEAN, required = false))
    ) { ctx, p ->
        ToolResult.ok(AgentRuntime.listJson(ctx.app, p.optBoolean("only_active", false)).toString(2))
    }

    private fun rename() = tool(
        "agent.rename", "重命名智能体",
        "重命名并记录改名历史。",
        listOf(
            ToolParam("target", "目标", required = true),
            ToolParam("new_name", "新名称", required = true)
        )
    ) { ctx, p ->
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        val nn = p.optString("new_name").trim()
        if (nn.isBlank() || nn.length > 20) return@tool ToolResult.fail("E_BAD_NAME: 名称需 1-20 字")
        if (AgentRepo.findByName(ctx.app, nn) != null) return@tool ToolResult.fail("E_NAME_TAKEN: 名字已存在")
        AgentRepo.rename(ctx.app, a.id, nn)
        ToolResult.ok("已重命名为 $nn")
    }

    private fun setModel() = tool(
        "agent.set_model", "设置智能体模型",
        "仅允许主控/父级修改子代理模型；子代理不能给自己换模型（防自我提权）。",
        listOf(
            ToolParam("target", "目标", required = true),
            ToolParam("model_id", "模型 id", required = true)
        )
    ) { ctx, p ->
        if (ctx.agentId != null) return@tool ToolResult.fail("E_PRIVILEGE_ESCALATION: 子代理不能修改模型")
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        val mid = p.optString("model_id")
        if (Store.getModel(mid) == null) return@tool ToolResult.fail("E_MODEL_NOT_FOUND: $mid")

        val last = ChatStore.load(ctx.app, a.sessionId)?.messages?.lastOrNull()
        if (last?.role == "assistant" && !last.toolCalls.isNullOrEmpty()) {
            return@tool ToolResult.fail(
                "E_PENDING_TOOLCALL: 该会话上一回合还有未回填的工具调用，等本回合结束后再切换模型")
        }
        AgentRepo.updateModel(ctx.app, a.id, mid)
        ToolResult.ok("已切换到 $mid")
    }

    private fun setTools() = tool(
        "agent.set_tools", "设置工具白名单",
        "仅主控可改；子代理不能扩大自己的工具权限（E_PRIVILEGE_ESCALATION）。留空=恢复全部业务工具。",
        listOf(
            ToolParam("target", "目标", required = true),
            ToolParam("tools", "逗号分隔工具 id", ParamType.TEXTAREA, required = false)
        )
    ) { ctx, p ->
        if (ctx.agentId != null) return@tool ToolResult.fail("E_PRIVILEGE_ESCALATION: 子代理不能改工具权限")
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        val list = p.optString("tools").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
        AgentRepo.updateToolScope(ctx.app, a.id, list.takeIf { it.isNotEmpty() }?.toSet())
        ToolResult.ok("已更新工具白名单：${if (list.isEmpty()) "全部" else list.joinToString()}")
    }

    private fun setWakePolicy() = tool(
        "agent.set_wake_policy", "设置唤醒权限",
        "ALL=任何智能体可唤醒；PARENT_ONLY=只有父级；NONE=禁止任何智能体唤醒。",
        listOf(
            ToolParam("target", "目标", required = true),
            ToolParam("policy", "策略", ParamType.SELECT, required = true, options = listOf("ALL", "PARENT_ONLY", "NONE"))
        )
    ) { ctx, p ->
        if (ctx.agentId != null) return@tool ToolResult.fail("E_PRIVILEGE_ESCALATION: 子代理不能改唤醒策略")
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        val policy = p.optString("policy", "ALL")
        Store.setAllowWakeBy(a.sessionId, policy)
        ToolResult.ok("已将 ${a.name} 的唤醒策略设为 $policy")
    }

    private fun report() = tool(
        "agent.report", "向父智能体汇报",
        "子代理向父级汇报进度/结果；主控调用等价于写一条系统消息。",
        listOf(
            ToolParam("target", "父级（子代理留空=自动找父级）", required = false),
            ToolParam("content", "汇报内容", ParamType.TEXTAREA, required = true)
        )
    ) { ctx, p ->
        val content = p.optString("content")
        val target = p.optString("target").takeIf { it.isNotBlank() }
            ?: ctx.agentId?.let { AgentRepo.findById(ctx.app, it)?.parentId }
                ?.let { AgentRepo.findById(ctx.app, it)?.name }
        val parent = target?.let { resolve(ctx, it) }
            ?: return@tool ToolResult.fail("E_NO_PARENT: 没有可汇报的父级")
        val meName = ctx.agentId?.let { AgentRepo.findById(ctx.app, it)?.name } ?: "子代理"
        AgentRepo.appendMessage(ctx.app, parent.sessionId, "system", "【$meName 汇报】$content")

        if (ctx.agentId != null) {
            for (gid in com.autopilot.app.data.GroupRepo.groupsOfAgent(ctx.app, ctx.agentId)) {

                com.autopilot.app.agent.GroupMessenger.send(
                    ctx.app, gid, ctx.agentId, "AGENT",
                    content, asReport = true, senderSession = ctx.sessionId
                )
            }
        }
        ToolResult.ok("已汇报给 ${parent.name}")
    }

    private fun message() = tool(
        "agent.message", "智能体群内发言",
        "在群聊中发言并点名：正文写 @名字 会唤醒对方，可 @ 多人；不 @ 则全群可见并唤醒全体。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("content", "内容", ParamType.TEXTAREA, required = true),
            ToolParam("mentions", "提及（名称，逗号分隔）", required = false),
            ToolParam("private", "（已废弃，忽略）是否私聊；现在只看正文 @ 了几个人", ParamType.BOOLEAN, required = false)
        )
    ) { ctx, p ->

        val gid = p.optString("group_id")
        val names = p.optString("mentions").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
        val extraIds = names.mapNotNull { AgentRepo.findByName(ctx.app, it)?.id }
        if (names.isNotEmpty() && extraIds.isEmpty())
            return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 提到的成员都不存在")
        val me = ctx.agentId
        val r = com.autopilot.app.agent.GroupMessenger.send(
            ctx.app, gid, me ?: com.autopilot.app.agent.GroupMessenger.MAIN_ID, "AGENT",
            p.optString("content"), asReport = false,
            senderSession = ctx.sessionId, extraMentionIds = extraIds
        )
        if (!r.ok) ToolResult.fail(r.error)
        else ToolResult.ok(com.autopilot.app.agent.GroupMessenger.describe(r))
    }

    private fun delete() = tool(
        "agent.delete", "删除智能体",
        "停止并删除指定智能体（可按 id/名称/会话 ID）。模型可用它删除自己创建的子智能体。默认有子智能体时拒绝，cascade=true 递归删除；默认把工作区文件归档保留，delete_files=true 才彻底删除文件。",
        listOf(
            ToolParam("target", "目标（id/名称/会话 ID）", required = true),
            ToolParam("cascade", "同时删除子智能体", ParamType.BOOLEAN, required = false, placeholder = "false"),
            ToolParam("delete_files", "删除工作区文件", ParamType.BOOLEAN, required = false, placeholder = "false")
        )
    ) { ctx, p ->
        val raw = p.optString("target").trim()
        if (raw.isBlank()) return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 请提供要删除的智能体 id、名称或会话 ID")
        val a = resolve(ctx, raw)
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 $raw")
        if (ctx.agentId == a.id) return@tool ToolResult.fail("E_DELETE_SELF: 不能删除自己")
        if (ctx.agentId != null && a.parentId != ctx.agentId) {
            return@tool ToolResult.fail("E_DELETE_DENIED: 子代理只能删除自己的直接子智能体")
        }
        val cascade = p.optBoolean("cascade", false)
        val deleteFiles = p.optBoolean("delete_files", false)
        val byParent = AgentRepo.listAgents(ctx.app).groupBy { it.parentId }
        val targets = ArrayList<AgentRecord>()
        val seen = HashSet<String>()
        fun collect(x: AgentRecord) {
            if (!seen.add(x.id)) return
            for (c in byParent[x.id].orEmpty()) collect(c)
            targets.add(x)
        }
        collect(a)
        if (targets.size > 1 && !cascade) {
            val kids = targets.filter { it.id != a.id }.joinToString("、") { "${it.name}(${it.id})" }
            return@tool ToolResult.fail(
                "E_HAS_CHILDREN: ${a.name} 仍有 ${targets.size - 1} 个子智能体：$kids。如确认一起删除，请传 cascade=true"
            )
        }
        var stopped = 0
        for (t in targets) {
            val active = AgentRuntime.isRunning(t.id) || t.status in setOf("RUNNING", "PAUSED", "QUEUED")
            if (active) {
                try { AgentRuntime.stop(ctx.app, t.id); stopped++ } catch (_: Exception) {}
            }
        }
        if (stopped > 0) delay(350)
        val done = JSONArray()
        for (t in targets) {
            val ws = purgeAgent(ctx.app, t, deleteFiles)
            done.put(JSONObject().apply {
                put("id", t.id); put("name", t.name); put("session_id", t.sessionId)
                put("agent_no", t.agentNo); put("workspace", ws)
            })
        }
        val out = JSONObject().apply {
            put("deleted", done.length()); put("stopped", stopped)
            put("delete_files", deleteFiles); put("items", done)
        }
        ToolResult.ok(out.toString(2), mapOf(
            "deleted_count" to done.length().toString(),
            "agent_id" to a.id
        ))
    }

    private fun search() = tool(
        "agent.search", "检索会话消息",
        "检索所有会话与子代理消息，返回命中的会话、片段和 agent 名称。支持中文 2-gram。",
        listOf(
            ToolParam("query", "关键词", required = true),
            ToolParam("limit", "条数", ParamType.NUMBER, required = false, placeholder = "20")
        )
    ) { ctx, p ->
        val q = p.optString("query").trim()
        if (q.isBlank()) return@tool ToolResult.fail("E_EMPTY_QUERY: 关键词为空")
        ToolResult.ok(AgentSearch.search(ctx.app, q, p.optInt("limit", 20)).toString(2))
    }

    private fun searchChats() = tool(
        "memory.search_chats", "跨聊天记忆检索",
        "按关键词检索所有历史聊天与子代理消息，返回命中的会话标题、消息片段、时间、agent 名称和 session_id。" +
            "当用户提到“以前/上次/之前聊过/继续那个话题/你记得吗”，或需要跨会话回忆上下文时，先调用本工具搜索关键词。",
        listOf(
            ToolParam("query", "关键词", required = true, placeholder = "例如：路由器 配置"),
            ToolParam("limit", "最多返回条数", ParamType.NUMBER, required = false, placeholder = "20")
        )
    ) { ctx, p ->
        val q = p.optString("query").trim()
        if (q.isBlank()) return@tool ToolResult.fail("E_EMPTY_QUERY: 关键词为空")
        ToolResult.ok(AgentSearch.search(ctx.app, q, p.optInt("limit", 20)).toString(2))
    }

    private fun lineage() = tool(
        "agent.lineage", "血缘关系树",
        "查看主智能体 → 子代理的血缘树（包含父子关系、层级、状态、回合数）。不传参数时返回当前主会话的血缘树；" +
            "传 agent 时返回该子代理所属的整棵树。",
        listOf(ToolParam("agent", "智能体 id / 名称（可选）", required = false))
    ) { ctx, p ->
        val key = p.optString("agent").trim()
        val target = if (key.isNotBlank()) {
            AgentRepo.findById(ctx.app, key) ?: AgentRepo.findByName(ctx.app, key)
                ?: AgentRepo.listAgents(ctx.app).firstOrNull { it.id == key || it.name == key || it.sessionId == key }
        } else null
        val tree = if (target != null) AgentRepo.lineageForAgent(ctx.app, target.id)
        else AgentRepo.lineageForSession(ctx.app, ctx.sessionId ?: ChatStore.activeId(ctx.app))
        ToolResult.ok(tree.toString(2))
    }
}
